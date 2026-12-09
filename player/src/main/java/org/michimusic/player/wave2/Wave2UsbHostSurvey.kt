package org.michimusic.player.wave2

import android.content.Context
import android.hardware.usb.UsbConstants
import android.hardware.usb.UsbManager

/**
 * Bounded, read-only inspection of Android USB Host descriptors.
 * It does not open a device, prompt for permission, claim an interface, or send PCM.
 * This is not a certified USB Audio Class 1/2 driver.
 */
class Wave2UsbHostSurvey(private val context: Context) {
    fun inspect(stillRequested: () -> Boolean = { true }): Wave2UsbHostSnapshot {
        val manager = context.getSystemService(Context.USB_SERVICE) as? UsbManager
            ?: return Wave2UsbHostSnapshot(hostApiAvailable = false)
        return try {
            fun stale() = Wave2UsbHostSnapshot(hostApiAvailable = true,
                error = "Inventario USB revocado o topología cambió durante la lectura")
            if (!stillRequested()) return stale()
            // Compare bounded descriptor facts including alternate/endpoint identity;
            // no open/claim and no persistence of device names.
            fun signature(device: android.hardware.usb.UsbDevice): List<Int> = buildList {
                add(device.deviceId); add(device.vendorId); add(device.productId); add(device.interfaceCount)
                for (i in 0 until minOf(device.interfaceCount, 64)) {
                    val intf = device.getInterface(i)
                    add(intf.id); add(intf.alternateSetting); add(intf.interfaceClass)
                    add(intf.interfaceSubclass); add(intf.interfaceProtocol); add(intf.endpointCount)
                    for (j in 0 until minOf(intf.endpointCount, 32)) {
                        val e = intf.getEndpoint(j)
                        add(e.address); add(e.attributes); add(e.maxPacketSize); add(e.interval)
                    }
                }
            }
            val before = manager.deviceList
            val selected = before.values.take(32)
            val signatures = selected.associate { it.deviceName to signature(it) }
            var limitsReached = before.size > selected.size
            val devices = selected.map { device ->
                if (!stillRequested()) return stale()
                if (device.interfaceCount > 64) limitsReached = true
                val facts = buildList {
                    for (i in 0 until minOf(device.interfaceCount, 64)) {
                        val intf = device.getInterface(i)
                        if (intf.endpointCount > 32) limitsReached = true
                        val endpoints = buildList {
                            for (j in 0 until minOf(intf.endpointCount, 32)) {
                                val endpoint = intf.getEndpoint(j)
                                add(Wave2UsbHostEndpointFacts(
                                    transferType = if (endpoint.type == UsbConstants.USB_ENDPOINT_XFER_ISOC) 1 else 0,
                                    direction = if (endpoint.direction == UsbConstants.USB_DIR_OUT) 0 else 1,
                                ))
                            }
                        }
                        add(Wave2UsbHostInterfaceFacts(
                            interfaceClass = intf.interfaceClass,
                            interfaceSubclass = intf.interfaceSubclass,
                            interfaceProtocol = intf.interfaceProtocol,
                            alternateSetting = intf.alternateSetting,
                            endpoints = endpoints,
                        ))
                    }
                }
                Wave2UsbHostDeviceEvidence(
                    vendorId = device.vendorId,
                    productId = device.productId,
                    permissionGranted = manager.hasPermission(device),
                    classification = Wave2UsbHostClassifier.classify(facts),
                )
            }
            val after = manager.deviceList
            if (!stillRequested() || before.keys != after.keys || selected.any { device ->
                    val current = after[device.deviceName]
                    current == null || signature(current) != signatures[device.deviceName]
                } || selected.indices.any { i -> manager.hasPermission(selected[i]) != devices[i].permissionGranted }) return stale()
            Wave2UsbHostSnapshot(hostApiAvailable = true,
                devices = devices.sortedWith(compareBy({ it.vendorId }, { it.productId })), limitsReached = limitsReached)
        } catch (_: SecurityException) {
            Wave2UsbHostSnapshot(hostApiAvailable = true, error = "Acceso USB restringido por Android")
        } catch (_: RuntimeException) {
            Wave2UsbHostSnapshot(hostApiAvailable = true, error = "Inventario USB no disponible")
        }
    }
}
