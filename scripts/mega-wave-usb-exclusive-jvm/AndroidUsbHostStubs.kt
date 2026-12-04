package android.hardware.usb

/** Compile-time Android API signatures; JVM TEST-ONLY, not a replacement for SDK verification. */
object UsbConstants {
    const val USB_DIR_OUT = 0
    const val USB_DIR_IN = 0x80
    const val USB_ENDPOINT_XFER_ISOC = 1
}
open class UsbEndpoint(val address: Int, val direction: Int, val type: Int,
    val attributes: Int = 0, val maxPacketSize: Int = 4, val interval: Int = 1)
open class UsbInterface(val id: Int, val alternateSetting: Int,
    val interfaceClass: Int = 1, val interfaceSubclass: Int = 2, val interfaceProtocol: Int = 0x20,
    val endpoints: List<UsbEndpoint> = if (alternateSetting == 0) emptyList() else listOf(UsbEndpoint(1,0,1))) {
    val endpointCount: Int get() = endpoints.size
    fun getEndpoint(i: Int): UsbEndpoint = endpoints[i]
}
open class UsbConfiguration(val id: Int, val interfaces: List<UsbInterface>) {
    val interfaceCount: Int get() = interfaces.size
    fun getInterface(i: Int): UsbInterface = interfaces[i]
}
open class UsbDevice(
    val deviceName: String, val deviceId: Int, val vendorId: Int, val productId: Int,
    val configurations: List<UsbConfiguration>,
) {
    val configurationCount: Int get() = configurations.size
    val interfaceCount: Int get() = configurations.sumOf { it.interfaceCount }
    fun getInterface(i: Int): UsbInterface = configurations.flatMap { it.interfaces }[i]
    fun getConfiguration(i: Int): UsbConfiguration = configurations[i]
}
/** Explicit feedback UAC2 descriptor fixture (not hardware evidence). */
fun uac2HostFixture(subslot: Int = 2, bits: Int = 16, clock: Int = 4): ByteArray {
    fun d(vararg v: Int) = ByteArray(v.size) { v[it].toByte() }
    return d(9,2,0,0,2,1,0,128,50) + d(9,4,0,0,0,1,1,32,0) +
        d(9,36,1,0,2,0,0,0,0) + d(8,36,10,clock,1,3,0,0) +
        d(17,36,2,3,1,1,0,clock,2,3,0,0,0,0,0,0,0) + d(9,4,1,0,0,1,2,32,0) +
        d(9,4,1,1,2,1,2,32,0) + d(16,36,1,3,0,1,1,0,0,0,2,3,0,0,0,0) +
        d(6,36,2,1,subslot,bits) + d(7,5,1,5,0,1,1) + d(7,5,129,17,4,0,1)
}
open class UsbDeviceConnection {
    var rawDescriptors: ByteArray? = uac2HostFixture()
    open val fileDescriptor: Int get() = if (closed) -1 else 41
    var claimAllowed = true
    var setAllowed = true
    var forcedClaim = false
    var closed = false
    var released = 0
    open fun claimInterface(intf: UsbInterface, force: Boolean): Boolean {
        forcedClaim = force
        return claimAllowed
    }
    open fun setInterface(intf: UsbInterface) = setAllowed
    open fun releaseInterface(intf: UsbInterface): Boolean { released++; return true }
    open fun close() { closed = true }
    open fun controlTransfer(requestType: Int, request: Int, value: Int, index: Int,
        buffer: ByteArray, length: Int, timeout: Int): Int = -1
}
open class UsbManager {
    open var deviceList: Map<String,UsbDevice> = emptyMap()
    open var permission = true
    open var connectionFactory: () -> UsbDeviceConnection? = { UsbDeviceConnection() }
    open fun hasPermission(device: UsbDevice): Boolean = permission
    open fun openDevice(device: UsbDevice): UsbDeviceConnection? = connectionFactory()
}
