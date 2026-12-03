package dev.slimevr.hardware.usb

import java.util.logging.Logger
import kotlin.synchronized

class USBDmesgWatcher(
    private val notifyUSB: USBNotify
): Thread("USB Map Dmesg watcher") {

    val logger: Logger = Logger.getLogger("USBDmesgWatcher")
    private val usbSerialAttachedRegexes = arrayOf(
        "\\[ *\\d+\\.\\d+] .*usb ([^:]+): .* now attached to (ttyUSB\\d+)".toRegex(),
        "\\[ *\\d+\\.\\d+] cdc_acm ([^:]+):[^:]+: (ttyACM\\d+).*".toRegex()
    )
    private val usbSerialDetachedRegexes = arrayOf(
        "\\[ *\\d+\\.\\d+] .* now disconnected from (ttyUSB\\d+)".toRegex()
    )
    private val usbDetachedRegexes = arrayOf(
        "\\[ *\\d+\\.\\d+] usb ([^:]+): USB disconnect.*".toRegex()
    )
    private val usbDeviceFoundRegex = arrayOf(
        "\\[ *\\d+\\.\\d+] usb ([^:]+): New USB device found, idVendor=([0-9A-Fa-f]+), idProduct=([0-9A-Fa-f]+), .*".toRegex()
    )
    private val usbDeviceStringRegexes = arrayOf(
        "\\[ *\\d+\\.\\d+] usb ([^:]+): (Manufacturer|Product|SerialNumber): (.*)".toRegex()
    )

    private val usbHubRegex = arrayOf(
        "\\[ *\\d+\\.\\d+] hub ([^:]+):([0-9\\.]+:)? USB hub found".toRegex()
    )

    private val deviceMap = mutableMapOf<String, USBNotify.USBDevice>() // addr
    private val ttyReverseMap = mutableMapOf<String, String>() // tty -> addr

    override fun run() {
        val processBuilder = ProcessBuilder("dmesg","-W","--color=never").redirectErrorStream(true).redirectOutput(
            ProcessBuilder.Redirect.PIPE
        )
        val process = processBuilder.start()
        val inputReader = process.inputReader()
        while(true) {
            val line = inputReader.readLine() ?: break
            logger.info("[DMESG] $line")
            for(regex in usbDeviceFoundRegex) {
                regex.matchEntire(line)?.run {
                    val addr = groupValues[1]
                    val vid = groupValues[2].toInt(radix = 16)
                    val pid = groupValues[3].toInt(radix = 16)
                    val device = USBNotify.USBDevice(vid, pid)
                    synchronized(this) {
                        deviceMap[addr] = device
                    }
                    notifyUSB.setUsbDevice(addr, device)
                }
            }
            for(regex in usbSerialAttachedRegexes) {
                regex.matchEntire(line)?.run {
                    val addr = groupValues[1]
                    val tty = groupValues[2]
                    //val device =
                    synchronized(this) {
                        ttyReverseMap[tty] = addr
                        deviceMap[addr]?.run {
                            serialTTY = tty
                            this // return
                        }
                    }
                    notifyUSB.setSerialUSB(addr, tty)
                    // if(device != null) {
                    //     notifyUSB.setUsbDevice(addr, device)
                }
            }
            for(regex in usbSerialDetachedRegexes) {
                regex.matchEntire(line)?.run {
                    val tty = groupValues[1]
                    val addr = synchronized(this) {
                        ttyReverseMap[tty]?.let {
                            deviceMap[it]?.serialTTY = ""
                            ttyReverseMap.remove(tty) // return
                        }
                    }
                    if(addr != null) {
                        notifyUSB.setSerialUSB(addr, "")
                    } else {
                        logger.warning("Disconnected usb: $line")
                    }
                }
            }
            for(regex in usbDeviceStringRegexes) {
                regex.matchEntire(line)?.run {
                    val addr = groupValues[1]
                    val prop = groupValues[2]
                    val str = groupValues[3]
                    val device = synchronized(this) {
                        deviceMap[addr]?.run {
                            when(prop) {
                                "Manufacturer" -> manufacturer = str
                                "Product" -> product = str
                                "SerialNumber" -> serialNumber = str
                            }
                            this // return
                        }
                    }
                    if(device != null) {
                        notifyUSB.setUsbDevice(addr, device)
                    } else {
                        logger.warning("Disconnected usb: $line")
                    }
                }
            }
            for(regex in usbHubRegex) {
                regex.matchEntire(line)?.run {
                    val addr = groupValues[1]
                    val device = synchronized(this) {
                        deviceMap[addr]?.run {
                            isHub = true
                            this // return
                        }
                    }
                    if(device != null) {
                        notifyUSB.setUsbDevice(addr, device)
                    } else {
                        logger.warning("Disconnected usb: $line")
                    }
                }
            }
            for(regex in usbDetachedRegexes) {
                regex.matchEntire(line)?.run {
                    val addr = groupValues[1]
                    val device = synchronized(this) {
                        deviceMap[addr]?.let {
                            ttyReverseMap.remove(it.serialTTY)
                            deviceMap.remove(addr) // return
                        }
                    }
                    if(device != null) {
                        notifyUSB.setSerialUSB(addr, "")
                        notifyUSB.setUsbDevice(addr, USBNotify.DISCONNECTED)
                    } else {
                        logger.warning("Disconnected usb: $line")
                    }
                }
            }
        }
    }

    fun getDevice(addr: String) = synchronized(this) { deviceMap[addr] }
}
