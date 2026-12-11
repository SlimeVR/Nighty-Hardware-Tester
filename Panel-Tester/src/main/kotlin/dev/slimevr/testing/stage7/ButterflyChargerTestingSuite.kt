package dev.slimevr.testing.stage7

import com.fazecast.jSerialComm.SerialPort
import dev.slimevr.database.TestedDevicesLocalCache
import dev.slimevr.database.TestingDatabase
import dev.slimevr.hardware.serial.ButterflyTrackerPortFilter
import dev.slimevr.hardware.serial.SerialManager
import dev.slimevr.hardware.usb.USBNotify
import dev.slimevr.hardware.swd.ProgrammerService
import dev.slimevr.hardware.usb.USBDmesgWatcher
import dev.slimevr.logger.LogManager
import dev.slimevr.testing.DeviceTest
import dev.slimevr.testing.TestResult
import dev.slimevr.testing.TestStatus
import dev.slimevr.testing.actions.SerialMatchingAction
import dev.slimevr.testing.actions.VoltageTestAction
import dev.slimevr.testing.actions.SuccessAction
import dev.slimevr.testing.actions.ExecuteCommandAction
import dev.slimevr.testing.actions.FailedAction
import dev.slimevr.ui.stage7.TesterButterflyChargerUI
import java.util.logging.Level
import java.util.logging.Logger
import java.rmi.UnexpectedException

class ButterflyChargerTestingSuite(
    private val dbs: List<TestingDatabase>,
    private val ui: TesterButterflyChargerUI,
    private val deviceLoggers: Array<Logger>,
    val logger: Logger
    ) : Thread("Testing suit thread"), USBNotify {

    private val serialEnumTimeMS = 2000L
    private val serialEnumTimeoutMS = 5000L
    private val serialOpenTimeMS = 500L
    private val SERIAL_RETRIES = 3

    private val devices = 10
    private val hubsDeviceIdx = 11
    private val SUBMIT_RESULTS = false // XXX
    private val RETEST_RETRY = false // XXX

    private val HUB_DEFAULT_VID = 0x1A86
    private val HUB_DEFAULT_PID = 0x8091
    private val HUB_DEFAULT_PRODUCT = "USB HUB"

    private val HUB_SLIME_VID = 0x1209
    private val HUB_SLIME_PID = 0x7694
    private val HUB_SLIME_PRODUCT = "SlimeVR Morpho Charger" // "SlimeVR Butterfly Dock"

    private var mainHubLocation = "1-1.x" // Default location
    private var deviceLocations = arrayOf("2.1", "2.2", "3.2", "3.3", "4.2", "2.4", "2.3", "3.1", "3.4", "4.3", "1")
    private var hubsLocations = arrayOf("", "2", "3", "4")

    private val serialManager = SerialManager(ButterflyTrackerPortFilter(), sendReset = false)
    private val dmesgWatcher = USBDmesgWatcher(this)
    private val actionHubFound = SuccessAction("Search Hub")
    private val actionSerialFound = SuccessAction("Search USB")
    private val failSerialOpened = FailedAction("Fail open serial port")
    private val failSendInfoCommand = FailedAction("Fail send INFO command")

    private val hubTests = mutableListOf<DeviceTest>()
    private val deviceTests = mutableListOf<DeviceTest>()
    private var testStart = 0L
    private var isTesting = false
    private var startTest: Boolean = false
    private var isReady = false
    private var testRepeat = false
    private var firstRun = true

    init {
        logger.setLevel(Level.CONFIG)
        //Logger.getLogger("devices").setLevel(Level.WARNING)
        for (deviceLogger in deviceLoggers)
            deviceLogger.setLevel(Level.CONFIG)
    }

    override fun run() {
        dmesgWatcher.start()
        try {
            selfTest()
        } catch (ex: Throwable) {
            logger.log(Level.SEVERE, "Self-test failed", ex)
            LogManager.exceptionsLogger.log(Level.SEVERE, "Self-test error ${ex.message}", ex)
            return
        }
        startTest = true // Auto-start
        isReady = true
        while (true) {
            try {
                waitTestStart()
                testStart()
            } catch (ex: Throwable) {
                logger.log(Level.SEVERE, "Standby error, can't continue", ex)
                LogManager.exceptionsLogger.log(Level.SEVERE, "Standby error ${ex.message}", ex)
                return
            }
            synchronized(this) {
                isTesting = true
            }
            try {
                enumerateAndTestDevices()

                checkTestResults()
                commitTestResults()
                showTestErrors()

                testEnd()
            } catch (exception: Throwable) {
                logger.log(Level.SEVERE, "Tester error", exception)
            }
            synchronized(this) {
                isTesting = false
            }
            repeatTestForFailedDevices()
        }
    }

    fun isReady() = isReady

    private fun waitTestStart() {
        logger.info("=== Ready ===")
        while (!startTest) {
            sleep(10)
        }
        startTest = false
    }

    fun startTest() {
        synchronized(this) {
            if (isTesting)
                return
        }
        startTest = true
    }

    fun repeatTestForFailedDevices() {
        if (RETEST_RETRY && !testRepeat) {
            var failed = getFailedDevices()
            if (failed.isNotEmpty()) {
                logger.info("Repeating test for ${failed.size} devices...")
                testRepeat = true
                startTest()
            }
        } else {
            testRepeat = false
        }
    }

    private fun testEnd() {
        startTest = false
        val testEnd = System.currentTimeMillis()
        logger.info("Done in ${(testEnd - testStart) / 1000}s")
        sleep(300)
    }

    fun Int.toHexString(): String = String.format("%02x", this)

    private fun selfTest() {
        logger.info("=== Self-test ===")

        var hasUSB = false
        SerialPort.getCommPorts().forEach {
            if(!hasUSB) {
                logger.info("USB connected:")
                hasUSB = true
            }
            logger.warning("${it.portLocation} | ${it.systemPortName} | ${it.vendorID.toHexString()}:${it.productID.toHexString()}:${it.serialNumber} | ${it.descriptivePortName}")
        }
        if(hasUSB) {
            logger.severe("Disconect USB devices to start the test")
        }
    }

    private fun testStart() {
        if(firstRun) {
            firstRun = false
        } else {
            ui.fullLogHandler.clear()
        }
        ui.clearAll()

        if(deviceTests.isEmpty()) {
            for (i in 0..devices) { // 11 ports
                val device = DeviceTest(i)
                deviceTests.add(device)
            }
        }
        for (d in deviceTests) {
            ui.setStatus(d.deviceNum, TestStatus.DISCONNECTED)
            ui.setID(d.deviceNum, "")
        }

        if(hubTests.isEmpty()) {
            for(i in 0 until 4) {
                val hub = DeviceTest(i)
                hubTests.add(hub)
            }
        }
        ui.setStatus(hubsDeviceIdx, TestStatus.DISCONNECTED)
        ui.setID(hubsDeviceIdx, "")

        logger.info("Testing...")
        testStart = System.currentTimeMillis()
    }

    private fun hubPortLookup(portLocation: String): DeviceTest? {
        if (!portLocation.startsWith(mainHubLocation))
            return null
        val locationSuffix: String = portLocation.drop(mainHubLocation.length + 1)
        var hubNum = hubsLocations.indexOfFirst { it.contentEquals(locationSuffix) }
        //logger.config("HUB: $mainHubLocation + $locationSuffix = $hubNum")
        if (hubNum == -1)
            return null
        return hubTests[hubNum]
    }

    private fun devicePortLookup(portLocation: String): DeviceTest? {
        if (!portLocation.startsWith(mainHubLocation))
            return null
        val locationSuffix: String = portLocation.drop(mainHubLocation.length + 1)
        var deviceNum = deviceLocations.indexOfFirst { it.contentEquals(locationSuffix) }
        //logger.config("USB: $mainHubLocation + $locationSuffix = $deviceNum")
        if (deviceNum == -1)
            return null
        return deviceTests[deviceNum]
    }

    // Dmesg callback
    override fun setSerialUSB(addr: String, tty: String) {
        //logger.info("Dmesg: $addr = $tty")
        val device = devicePortLookup(addr) ?: return
        if(tty.isNotEmpty()) {
            device.deviceId = addr
            device.testStatus = TestStatus.TESTING
            showStatus(device, if(isTesting) TestStatus.TESTING else TestStatus.DISCONNECTED)
        } else {
            showStatus(device, TestStatus.DISCONNECTED)
        }
        ui.setUSB(device.deviceNum, tty)
    }

    // Dmesg callback
    override fun setUsbDevice(addr: String, device: USBNotify.USBDevice) {
        //logger.info("Dmesg: $addr = $device")
        if(device.isHub) {
            if (!addr.startsWith(mainHubLocation)) {
                mainHubLocation = addr
                LogManager.global.info("Charger hub location: $mainHubLocation")
            }
            val hub = hubPortLookup(addr) ?: return
            hub.deviceId = addr
        }
        if(device == USBNotify.DISCONNECTED) {
            val hub = hubPortLookup(addr) ?: return
            hub.deviceId = ""

            var foundHubs = hubTests.count {it.deviceId.isNotEmpty()}
            if(foundHubs == 0) {
                startTest = true // Auto-start
            }
        }
    }

    private fun enumerateAndTestDevices() {

        // Do not start before first hub is connected
        enumFirst@ do {
            var foundHubs = hubTests.count {it.deviceId.isNotEmpty()}
            if(foundHubs > 0) {
                ui.setStatus(hubsDeviceIdx, TestStatus.TESTING)
                break@enumFirst
            }
            sleep(200)
        } while (true)

        // Wait hubs and device connected
        var endWait = System.currentTimeMillis() + serialEnumTimeoutMS
        enumHubs@ do {
            var foundHubs = hubTests.count {it.deviceId.isNotEmpty()}
            if(foundHubs == 4)
                break@enumHubs
            sleep(200)
        } while (System.currentTimeMillis() < endWait)

        if(hubTests[0].deviceId.isNotEmpty() &&
                hubTests[1].deviceId.isEmpty() &&
                hubTests[2].deviceId.isEmpty() &&
                hubTests[3].deviceId.isEmpty()) {
            logger.warning("Nested hubs are not found. Toggle switch to enable.")
        }

        var allHubsFound = true
        val startTime = System.currentTimeMillis()
        for(hub in hubTests) {
            val device = dmesgWatcher.getDevice(hub.deviceId)
            if(device != null) {
                val product: String? = when {
                    device.vid == HUB_DEFAULT_VID && device.pid == HUB_DEFAULT_PID -> HUB_DEFAULT_PRODUCT
                    device.vid == HUB_SLIME_VID && device.pid == HUB_SLIME_PID -> HUB_SLIME_PRODUCT
                    else -> null
                }
                if (hub.deviceNum == 0) {
                    ui.setID(hubsDeviceIdx, device.serialNumber ?: "N/A")
                }

                //deviceLoggers[hubsDeviceIdx].info(device.toString())

                val findResult = actionHubFound.action(product != null && product.contentEquals(device.product), "", startTime)
                findResult.endValue = device.toString()
                hub.addTestResult(findResult)
                val msg = "[H${hub.deviceNum + 1}] $findResult"
                if(findResult.status == TestStatus.PASS) {
                    deviceLoggers[hubsDeviceIdx].config(msg)
                    LogManager.global.config(msg)
                } else {
                    allHubsFound = false
                    deviceLoggers[hubsDeviceIdx].severe(msg)
                    LogManager.global.severe(msg)
                }
            } else {
                allHubsFound = false
                val findResult = actionHubFound.action(false, "", startTime)
                findResult.endValue = "Not found"
                hub.addTestResult(findResult)
                val msg = "[H${hub.deviceNum + 1}] $findResult"
                deviceLoggers[hubsDeviceIdx].severe(msg)
                LogManager.global.severe(msg)
            }
        }
        if(allHubsFound) {
            val msg = "<< TEST PASS >>"
            deviceLoggers[hubsDeviceIdx].config(msg)
            LogManager.global.config(msg)
        } else {
            val msg = "<< FAILED >>"
            deviceLoggers[hubsDeviceIdx].severe(msg)
            LogManager.global.severe(msg)
        }

        val portsCount = devices + 1
        var foundSerials = 0
        var ports: Array<SerialPort>
        endWait = System.currentTimeMillis() + serialEnumTimeoutMS
        //var portsFound = 0
        enumSerials@ do {
            ports = SerialPort.getCommPorts()
            //if(portsFound != ports.size) {
            //  logger.warning("Found $portsFound ports")
            //  portsFound = ports.size
            //}
            if (ports.size == portsCount)
                break@enumSerials
            sleep(200)
        } while (System.currentTimeMillis() < endWait)

        sleep(200)

        ports.forEach {
            //logger.warning("${it.portLocation} | ${it.systemPortName} | ${it.vendorID.toHexString()}:${it.productID.toHexString()}:${it.serialNumber} | ${it.descriptivePortName}")
            val device = devicePortLookup(it.portLocation) ?: return@forEach
            device.serialPort = it
            foundSerials++
            //logger.info("[${device.deviceNum + 1}/$devices] Device used: ${it.descriptivePortName} ${it.systemPortPath}")
            ui.setUSB(device.deviceNum, it.systemPortName)
            ui.setID(device.deviceNum, it.serialNumber)
        }
        logger.info("Found $foundSerials/$portsCount serial devices")

        // TODO Check device Ids, Serials
        for(d in deviceTests) {
            val usbDevice = dmesgWatcher.getDevice(d.deviceId)
            if(usbDevice != null) {
                d.logger.info(usbDevice.toString())
            }
        }
        sleep(serialEnumTimeMS)

        for (device in deviceTests) {
            if(device.serialPort == null) {
                device.testStatus = TestStatus.ERROR
                showStatus(device, TestStatus.ERROR)
            }
        }

        clearSerial()
    }

    fun enumerateAndTestDevices2() {
        for(i in 1..SERIAL_RETRIES) {
            if(i > 1) {
                logger.warning("Retry...${i - 1}")
                // Power cycle
                // TODO
            }
            if (!enumerateSerialDevices(i))
                break
            if (!hasUnfailedDevicesOnChannel())
                return

            logger.info("Testing devices...")
            for (device in deviceTests) {
                if (!isDeviceInTesting(device) || device.serialPort == null) {
                    if (device.testStatus == TestStatus.ERROR || device.serialPort == null) {
                        LogManager.global.warning("[${device.deviceNum + 1}] Skipped due to previous error")
                    }
                    continue
                }
                testDevice(device, device.serialPort!!, i)
            }
            clearSerial()
        }
    }

    private fun enumerateSerialDevices(retry: Int): Boolean {
        var portsCount = 0
        for (device in deviceTests) {
            if (!isDeviceInTesting(device))
                continue
            if(device.deviceId.isEmpty()) {
                showStatus(device, TestStatus.NOT_UPDATED)
                portsCount++
            }
        }
        if (portsCount == 0)
            return false

        logger.info("Waiting for serial devices...")
        val startTime = System.currentTimeMillis()
        sleep(serialEnumTimeMS) // Devices booting + Host is enumerating USB devices

        var foundSerials = 0
        var ports: List<SerialPort>
        //val knownPorts = mutableListOf<SerialPort>()
        val endWait = System.currentTimeMillis() + serialEnumTimeoutMS
        //var portsFound = 0
        do {
            ports = serialManager.findNewPorts()
            //if(portsFound != ports.size) {
            //  logger.warning("Found $portsFound ports")
            //  portsFound = ports.size
            //}
            if (ports.size == portsCount)
                break
            sleep(200)
        } while (System.currentTimeMillis() < endWait)

        //logger.info("USB connected:")
        //SerialPort.getCommPorts().forEach {
        //    logger.info("${it.portLocation} | ${it.systemPortName} | ${it.vendorID.toHexString()}:${it.productID.toHexString()}:${it.serialNumber} | ${it.descriptivePortName}")
        //}

        //sleep(500)
        ports.forEach {
            //logger.warning("${it.portLocation} | ${it.systemPortName} | ${it.vendorID.toHexString()}:${it.productID.toHexString()}:${it.serialNumber} | ${it.descriptivePortName}")
            val device = devicePortLookup(it.portLocation) ?: return@forEach
            device.serialPort = it
            //knownPorts.add(it)
            serialManager.markAsKnown(it)
            foundSerials++
            //logger.info("[${device.deviceNum + 1}/$devices] Device used: ${it.descriptivePortName} ${it.systemPortPath}")
            ui.setUSB(device.deviceNum, it.systemPortName)
        }
        deviceTests.forEach {
            if (!isDeviceInTesting(it))
                return@forEach
            val connectTest = if (it.serialPort == null) {
                actionSerialFound.action(false, "Serial port not found", startTime)
            } else {
                val port = it.serialPort!!
                actionSerialFound.action(true, "Serial port found: ${port.descriptivePortName} ${port.systemPortPath}", startTime)
            }
            connectTest.setOkOnPass()
            addResult(it, connectTest)
            if(connectTest.status == TestStatus.ERROR) {
                if(retry < SERIAL_RETRIES) {
                    it.logger.warning("Retry...$retry")
                    LogManager.global.warning("[${it.deviceNum + 1}] Port not found. Retry...$retry")
                    it.testStatus = TestStatus.TESTING
                    showStatus(it, TestStatus.PORT_ERROR)
                }
            }
        }
        logger.info("Found $foundSerials/$portsCount serial devices")
        //knownPorts.forEach { serialManager.removePort(it) }
        return true
    }

    fun testDevice(device: DeviceTest, port: SerialPort, retry: Int) {
        //device.logger.info("[${device.deviceNum + 1}] Access ${port.systemPortName}")
        showStatus(device, TestStatus.NOT_UPDATED)
        device.flushSerialIO = false // Prevent Rpi3 freeze
        val startTime = System.currentTimeMillis()
        if(serialManager.openPort(port, device)) {
            //device.logger.info("[${device.deviceNum + 1}] Port opened")
            sleep(serialOpenTimeMS)

            //device.logger.info("[${device.deviceNum + 1}] Sending info command...")
            if (device.sendSerialCommand("info    ")) {
                getDeviceInfo(device, retry)

                if(device.serialDisconnected) {
                    serialManager.closePort(port)
                    if(retry < SERIAL_RETRIES) {
                        LogManager.global.warning("[${device.deviceNum + 1}] Port disconnected. Retry...$retry")
                        device.testStatus = TestStatus.TESTING
                        showStatus(device, TestStatus.PORT_ERROR)
                        return
                    }
                }
                serialManager.closePort(port)
            } else {
                // Failed to send command means either device is disconnected
                // or native exception (example SerialPortTimeoutException) that
                // means port is not operable and we need to reopen it again
                serialManager.closePort(port)
                if(retry < SERIAL_RETRIES) {
                    LogManager.global.warning("[${device.deviceNum + 1}] Can't send serial command. Retry...$retry")
                    device.testStatus = TestStatus.TESTING
                    showStatus(device, TestStatus.PORT_ERROR)
                    return
                }
                val result = failSendInfoCommand.action("Serial command error", startTime)
                addResult(device, result)
            }
        } else {
            serialManager.closePort(port)
            if(retry < SERIAL_RETRIES) {
                LogManager.global.warning("[${device.deviceNum + 1}] Can't open port. Retry...$retry")
                device.testStatus = TestStatus.TESTING
                showStatus(device, TestStatus.PORT_ERROR)
                return
            }
            val flashResult = failSerialOpened.action("Can't open port. Error ${port.lastErrorCode}", startTime)
            addResult(device, flashResult)
        }
    }

    val infoResultSuccess = arrayOf("Channel frequency:.*".toRegex())
    val infoResultFail = arrayOf("Unknown command".toRegex())

    fun getDeviceInfo(device: DeviceTest, retry: Int) {
        device.logger.info("[${device.deviceNum + 1}] -=Testing=-")
        // Wait for the command output
        val getInfoResult = SerialMatchingAction("Device info", infoResultSuccess, infoResultFail, device, 2000) // TODO: Minimize logs (trim lines before the command)
        val startTime = System.currentTimeMillis()
        val infoResult = getInfoResult.action("", "", startTime)
        infoResult.setOkOnPass()
        addResult(device, infoResult)
        if (infoResult.status == TestStatus.PASS) {
            // Data lookup
            //logger.warning(log)
            //val buildMatch = infoResult.matchLog("Commit: ([a-zA-Z0-9-.]+)")

            device.deviceId = infoResult.matchLog("Device address: ([a-zA-Z0-9:]+)")?.get(1)?.uppercase() ?: ""
            ui.setID(device.deviceNum, device.deviceId)

            // TODO ??
        } else {
            if(retry < SERIAL_RETRIES) {
                LogManager.global.warning(infoResult.log)
                LogManager.global.warning("[${device.deviceNum + 1}] Serial response failed. Retry...$retry")
                device.testStatus = TestStatus.TESTING
                showStatus(device, TestStatus.PORT_ERROR)
                return // to external retry loop
            }
        }
    }

    private fun clearSerial() {
        serialManager.closeAllPorts()
        for (device in deviceTests) {
            device.serialPort = null
            ui.setUSB(device.deviceNum, "")
        }
    }

    private fun checkTestResults(): Boolean {
        var ok = true

        // For devices without ID generate panel location info
        val panelName: String by lazy {
            // TODO
            deviceTests.joinToString(transform = {
            "%02d:".format(it.deviceNum + 1) + when {
                it.testStatus == TestStatus.DISCONNECTED -> "NA"
                it.deviceId.isBlank() -> "ERR"
                else -> it.deviceId
                }
            })
        }
        for (device in deviceTests) {
            if (device.testStatus == TestStatus.DISCONNECTED)
                continue
            device.endTime = System.currentTimeMillis()
            if (device.testStatus == TestStatus.ERROR) {
                if(device.deviceId.isBlank()) {
                    // Add a placeholder for failed devices
                    device.addTestResult(TestResult("Panel info", TestStatus.PASS, device.endTime, device.endTime, panelName, ""))
                    device.deviceId = "%02d".format(device.deviceNum + 1)
                    ui.setID(device.deviceNum, device.deviceId)
                    LogManager.global.warning(panelName)
                }
                ok = false
            } else if (device.testStatus != TestStatus.RETESTED) {
                device.testStatus = TestStatus.PASS
                ui.setStatus(device.deviceNum, TestStatus.PASS)
            }
            device.serialPort?.let { serialManager.closePort(it) }
        }
        return ok
    }

    private fun showTestErrors() {
        LogManager.global.info("=== Test results ===")
        for (device in deviceTests) {
            //val deviceId = if(device.deviceId.isEmpty()) "" else " ${device.deviceId}:"
            //val msgPrefix = "[${device.deviceNum + 1}]$deviceId"
            when(device.testStatus) {
                TestStatus.PASS -> {
                    logger.config("[${device.deviceNum + 1}] TEST PASS")
                }
                TestStatus.ERROR -> {
                    logger.severe("[${device.deviceNum + 1}] FAILED")
                    for (test in device.testsList) {
                        if (test.status == TestStatus.ERROR) {
                            var msg = "[${device.deviceNum + 1}] $test"
                            if(test.log.isNotEmpty())
                                msg = msg + "\n" + test.log
                            LogManager.global.severe(msg)
                            //logger.severe("[${device.deviceNum + 1}] ${test.testName}: ${test.endValue}")
                        }
                    }
                }
                TestStatus.DISCONNECTED -> {} // Skip
                else -> {
                    logger.severe("[${device.deviceNum + 1}] Unexpected status {$device.testStatus}")
                }
            }
        }
    }

    private fun commitTestResults() {
        if(SUBMIT_RESULTS) {
            logger.info("Committing the test results to database...")
        } else {
            logger.warning("Skip committing test results")
            return
        }
        for (device in deviceTests) {
            if (device.testStatus == TestStatus.DISCONNECTED)
                continue
            val msgPrefix = "[${device.deviceNum + 1}]"
            if (device.deviceId.isBlank()) {
                logger.info("$msgPrefix Skipping, no ID")
                continue
            }
            for (db in dbs) {
                val response = db.sendTestData(device)
                logger.config("$msgPrefix ${device.deviceId}: $response")
            }
        }
    }

    private fun hasUnfailedDevicesOnChannel(): Boolean {
        for (d in 0 until devices) {
            if (!isDeviceInTesting(deviceTests[d]))
                continue
            if (deviceTests[d].testStatus != TestStatus.ERROR)
                return true
        }
        return false
    }

    private fun isDeviceInTesting(device: DeviceTest): Boolean = (device.testStatus != TestStatus.ERROR && device.testStatus != TestStatus.DISCONNECTED)

    fun getFailedDevices(): List<Int> {
        return deviceTests.filter { it.testStatus == TestStatus.ERROR }.map { it.deviceNum }
    }

    private fun addResult(device: DeviceTest, result: TestResult) {
        device.addTestResult(result)
        logger.log(
            if (result.status == TestStatus.ERROR) Level.SEVERE else Level.CONFIG,
            "[${device.deviceNum + 1}] $result")
        if(result.status == TestStatus.DISCONNECTED)
            device.testStatus = result.status
        ui.setStatus(device.deviceNum, device.testStatus)
    }

    private fun showStatus(device: DeviceTest, status: TestStatus) {
        ui.setStatus(device.deviceNum, status)
    }
}
