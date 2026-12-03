package dev.slimevr.hardware.usb

interface USBNotify {

    class USBDevice(
        var vid: Int,
        var pid: Int
    ) {
        var isHub = false
        var manufacturer: String? = null
        var product: String? = null
        var serialNumber: String? = null
        var serialTTY: String = ""

        override fun toString(): String =
            usbFuncStr() + idsToStr() +
            (if(serialTTY.isNotEmpty()) String.format(" TTY='%s'", serialTTY) else "") +
            (if(manufacturer != null) String.format(" Mfr='%s'", manufacturer) else "") +
            (if(product != null) String.format(" Prd='%s'", product) else "") +
            (if(serialNumber != null) String.format(" SN='%s'", serialNumber) else "")

        private fun usbFuncStr(): String {
            return when {
                serialTTY.isNotEmpty() -> "TTY"
                isHub -> "HUB"
                else -> "USB"
            }
        }

        private fun idsToStr() = String.format("[%04x:%04x]", vid, pid)
    }

    companion object {
        val DISCONNECTED = USBDevice(0, 0)
    }

    /**
     * Dmesg callback on attach/detach and device info
     * NOTE: Can be called multiple times while collecting device info
     *
     * addr - usb location
     * device - device info or USBNotify.DISCONNECTED (when usb device is detached)
     */
    fun setUsbDevice(addr: String, device: USBDevice) = Unit

    /**
     * Dmesg callback on Serial port attach/detach events
     *
     * addr - usb location
     * tty - tty/acm path or empty string (when device is detached)
     */
    fun setSerialUSB(addr: String, tty: String) = Unit
}
