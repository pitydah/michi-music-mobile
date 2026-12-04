package org.michimusic.player.wave2

import android.hardware.usb.UsbDevice
import android.hardware.usb.UsbDeviceConnection
import android.hardware.usb.UsbInterface
import android.hardware.usb.UsbManager
import android.hardware.usb.UsbConstants

/**
 * Actual Android USB Host adapter for the R11 negotiation contract.
 * Unlike Wave2UsbHostSurvey this is NOT called by a refresh/scan: the caller must
 * first obtain explicit user consent and UsbManager permission, on a worker thread.
 * The default instance is inspection-only: no claim without a live lab authorization.
 * A native USBFS writer must separately satisfy its transport and physical gates.
 */
class Wave2AndroidUsbExclusiveHostPort(
    private val manager: UsbManager,
    private val device: UsbDevice,
    private val registry: ProcessUsbReclamationRegistry = ProcessUsbReclamationRegistry.shared,
    // Snapshot-only caller; default NO-GO even when Android permission exists.
    private val labAuthorization: () -> UsbLabClaimAuthorization? = { null },
) : Wave2UsbExclusiveHostPort {
    private var connection: UsbDeviceConnection? = null
    private var claimed: UsbInterface? = null
    private var claimedControl: UsbInterface? = null
    private var claimedConfiguration: Int? = null
    private var claimedMasterTarget: Wave2Uac2MasterVolumeTarget? = null
    private var zeroAlternate: UsbInterface? = null
    private var claimedIn: UsbInterface? = null
    private var zeroIn: UsbInterface? = null
    private var implicitCadence: Wave2UsbImplicitCadenceSpec? = null
    private var lease: UsbReclamationLease? = null
    private var nativeInProgress = false
    private var nativeCleaned = false
    private var cleanupUnconfirmed = false
    private var claiming = false
    private var monitorReading = false
    private var releaseRequested = false
    private var activeAuthorization: UsbLabClaimAuthorization? = null

    private fun currentAuthorization(deviceKey: String): UsbLabClaimAuthorization? =
        runCatching { labAuthorization()?.takeIf { it.validFor(deviceKey) } }.getOrNull()

    /** Sticky revocation within a claim. Returning to the same context cannot revive it. */
    private fun authorizationStillCurrent(): Boolean {
        val expected = activeAuthorization ?: return false
        if (releaseRequested || currentAuthorization(device.deviceName) != expected ||
            !hasPermission(device.deviceName) || !attached(device.deviceName)) {
            releaseRequested = true
            return false
        }
        return true
    }

    override fun hasPermission(deviceKey: String): Boolean =
        deviceKey == device.deviceName && runCatching { manager.hasPermission(device) }.getOrDefault(false)

    override fun attached(deviceKey: String): Boolean = runCatching {
        val observed = manager.deviceList[deviceKey] ?: return@runCatching false
        observed.deviceId == device.deviceId && observed.vendorId == device.vendorId &&
            observed.productId == device.productId && deviceKey == device.deviceName
    }.getOrDefault(false)

    /** One short-lived handle, no claim, no control transfer, no permission prompt. */
    data class DeclaredTopologies(val uac2: Wave2Uac2Topology.Result, val uac1: Wave2Uac1Topology.Result,
        val descriptorSha256: String? = null, val observedSpeed: Int? = null)
    fun inspectTopologiesWithExistingPermission(includeNativeSpeed: Boolean = false): DeclaredTopologies? {
        if (!hasPermission(device.deviceName) || !attached(device.deviceName)) return null
        // Even a descriptor-only inspection must not open another handle while
        // the process owns an exclusive or mixer mutation lease.
        val reservation = registry.tryAcquire(device.deviceName, UsbAudioOutputTier.TIER_3A_ANDROID_DEFAULT) ?: return null
        var probe: UsbDeviceConnection? = null
        return try {
            if (!hasPermission(device.deviceName) || !attached(device.deviceName)) return null
            val opened = manager.openDevice(device) ?: return null
            probe = opened
            val raw = opened.rawDescriptors ?: return null
            if (!hasPermission(device.deviceName) || !attached(device.deviceName) || !registry.isCurrentOwner(reservation)) return null
            val hash = java.security.MessageDigest.getInstance("SHA-256").digest(raw)
                .joinToString("") { "%02x".format(it.toInt() and 0xff) }
            val speed = if (includeNativeSpeed) Wave2UsbFsNative.observedSpeed(opened.fileDescriptor) else null
            if (includeNativeSpeed && speed !in setOf(2, 3, 5, 6)) return null
            if (!hasPermission(device.deviceName) || !attached(device.deviceName) || !registry.isCurrentOwner(reservation)) return null
            DeclaredTopologies(Wave2Uac2Topology.inspect(raw), Wave2Uac1Topology.inspect(raw), hash, speed)
        } catch (_: Exception) { null } finally {
            // If close throws, retain process quarantine rather than allowing competing claims.
            if (runCatching { probe?.close() }.isSuccess) registry.releaseIfOwned(reservation)
        }
    }
    fun inspectWithExistingPermission(): Wave2Uac2Topology.Result? = inspectTopologiesWithExistingPermission()?.uac2
    fun inspectUac1WithExistingPermission(): Wave2Uac1Topology.Result? = inspectTopologiesWithExistingPermission()?.uac1

    /** Register readback is available only through a live, explicit Tier 1 claim.
     * Linux usbfs check_ctrlrecip/checkintf may implicitly claim an interface even
     * for GET_CUR. An ordinary diagnostic must never trigger that operation. */
    data class MasterVolumeReadback(val spec: UacSpecVersion, val rawQ88: Int) {
        val db: Double get() = Wave2UacVolumeCodec.rawToDb(rawQ88)
    }

    @Suppress("UNUSED_PARAMETER")
    fun inspectMasterVolumeWithExistingPermission(stillRequested: () -> Boolean): MasterVolumeReadback? = null

    // The unbound legacy interface is deliberately unavailable on the real host.
    // Only the engine's request-bound calls can mutate a USB interface.
    override fun claimUac1(deviceKey: String, alternate: Wave2Uac1Topology.Alternate): Boolean = false
    override fun claim(deviceKey: String, configuration: Int, interfaceNumber: Int, alternate: Int,
        endpointAddress: Int): Boolean = false

    private fun requestMatches(a: UsbLabClaimAuthorization, r: Wave2UsbExclusiveRequest): Boolean =
        r.localPlaybackAuthority && r.userConsented && a.queueEpoch == r.queueEpoch &&
            a.request.sourceChannelCount == r.channels && a.pcm == UsbLabPcmSpec(r.sampleRateHz,
                r.subslotBytes, r.validBits, r.serviceIntervalMicros)

    @Synchronized override fun claimForRequest(request: Wave2UsbExclusiveRequest, configuration: Int,
        interfaceNumber: Int, alternate: Int, endpointAddress: Int): Boolean =
        false // no topology identity: the engine must use claimUac2ForRequest

    @Synchronized override fun claimUac2ForRequest(request: Wave2UsbExclusiveRequest,
        topology: Wave2Uac2Topology.Result, alternate: Wave2Uac2Topology.IsoOutAlternate): Boolean {
        if (!topology.valid || !topology.declaredUac2 || topology.alternates.count { it == alternate } != 1 ||
            topology.controlInterfaceNumber == null || topology.clocks[alternate.clockSourceId] == null ||
            alternate.channelCount != request.channels || alternate.subslotBytes != request.subslotBytes ||
            alternate.validBits != request.validBits || !(when (alternate.endpointSyncType) {
                1 -> (alternate.feedbackEndpointAddress != null && alternate.feedbackPacketBytes in 3..4 && alternate.implicitFeedback == null) ||
                    (alternate.feedbackEndpointAddress == null && alternate.feedbackPacketBytes == null && alternate.implicitFeedback != null)
                2,3 -> alternate.feedbackEndpointAddress == null && alternate.feedbackPacketBytes == null && alternate.implicitFeedback == null
                else -> false
            })) return false
        return claimProtocol(request.deviceKey, alternate.configurationValue, alternate.interfaceNumber,
            alternate.alternateSetting, alternate.endpointAddress, 0x20, engineRequest = request,
            expectedUac2 = topology)
    }

    @Synchronized override fun claimUac1ForRequest(request: Wave2UsbExclusiveRequest, alternate: Wave2Uac1Topology.Alternate): Boolean =
        claimProtocol(request.deviceKey, alternate.configuration, alternate.interfaceNumber, alternate.alternate,
            alternate.endpoint, 0, alternate, request)

    private fun claimProtocol(deviceKey: String, configuration: Int, interfaceNumber: Int, alternate: Int,
        endpointAddress: Int, protocol: Int, expectedUac1: Wave2Uac1Topology.Alternate? = null,
        engineRequest: Wave2UsbExclusiveRequest, expectedUac2: Wave2Uac2Topology.Result? = null): Boolean {
        if (claiming || lease != null || connection != null || claimed != null || !hasPermission(deviceKey) || !attached(deviceKey)) return false
        val authorization = currentAuthorization(deviceKey) ?: return false
        if (!requestMatches(authorization, engineRequest)) return false
        val outDescriptor = expectedUac2?.alternates?.singleOrNull {
            it.configurationValue == configuration && it.interfaceNumber == interfaceNumber &&
                it.alternateSetting == alternate && it.endpointAddress == endpointAddress
        }
        val implicit = outDescriptor?.implicitFeedback
        if (implicit != null && !authorization.allowImplicitFeedbackCapture) return false
        if (expectedUac1 != null && (expectedUac1.channels != engineRequest.channels ||
            expectedUac1.subslot != engineRequest.subslotBytes || expectedUac1.bits != engineRequest.validBits ||
            !expectedUac1.rates.supports(engineRequest.sampleRateHz) || !(when (expectedUac1.sync) {
                1 -> expectedUac1.feedback != null
                2,3 -> expectedUac1.feedback == null
                else -> false
            }) || engineRequest.serviceIntervalMicros != 1000)) return false
        // Never force-detach Android's kernel audio driver. A failed claim is a safe failure.
        val found = try {
            (0 until minOf(device.configurationCount, 8)).asSequence()
                .map { device.getConfiguration(it) }
                .firstOrNull { it.id == configuration }
                ?.let { config ->
                    (0 until minOf(config.interfaceCount, 64)).asSequence()
                        .map { config.getInterface(it) }
                        .firstOrNull { it.id == interfaceNumber && it.alternateSetting == alternate }
                }
        } catch (_: Exception) { null } ?: return false
        if (found.interfaceClass != 1 || found.interfaceSubclass != 2 || found.interfaceProtocol != protocol ||
            (0 until minOf(found.endpointCount, 16)).none { i ->
                val ep = found.getEndpoint(i)
                ep.address == endpointAddress && ep.direction == UsbConstants.USB_DIR_OUT &&
                    ep.type == UsbConstants.USB_ENDPOINT_XFER_ISOC
            }) return false
        // Fixed cadence is allowed only for the exact OUT-only Android alternate.
        val fixedSync = expectedUac1?.sync ?: expectedUac2?.alternates?.singleOrNull {
            it.configurationValue == configuration && it.interfaceNumber == interfaceNumber && it.alternateSetting == alternate
        }?.endpointSyncType
        if (fixedSync in 2..3) {
            if (found.endpointCount != 1) return false
            val ep = found.getEndpoint(0)
            if (ep.address != endpointAddress || ((ep.attributes ushr 2) and 3) != fixedSync ||
                ((ep.attributes ushr 4) and 3) != 0) return false
        }
        if (alternate <= 0) return false
        val zero = try {
            (0 until minOf(device.configurationCount, 8)).asSequence()
                .map { device.getConfiguration(it) }.firstOrNull { it.id == configuration }
                ?.let { cfg -> (0 until minOf(cfg.interfaceCount, 64)).asSequence()
                    .map { cfg.getInterface(it) }.singleOrNull { it.id == interfaceNumber && it.alternateSetting == 0 } }
        } catch (_: Exception) { null } ?: return false
        if (zero.interfaceClass != 1 || zero.interfaceSubclass != 2 || zero.interfaceProtocol != protocol || zero.endpointCount != 0) return false
        // A second interface is admitted only for the unique UAC2 implicit DATA IN descriptor.
        // Never claim ordinary microphone/HID endpoints by clock similarity alone.
        val inAlternate: UsbInterface?
        val inZero: UsbInterface?
        if (implicit != null) {
            val cfg = runCatching { (0 until minOf(device.configurationCount, 8)).map { device.getConfiguration(it) }
                .singleOrNull { it.id == configuration } }.getOrNull() ?: return false
            val interfaces = runCatching { (0 until minOf(cfg.interfaceCount, 64)).map { cfg.getInterface(it) } }.getOrNull() ?: return false
            inAlternate = interfaces.singleOrNull { it.id == implicit.interfaceNumber && it.alternateSetting == implicit.alternateSetting } ?: return false
            inZero = interfaces.singleOrNull { it.id == implicit.interfaceNumber && it.alternateSetting == 0 } ?: return false
            fun streaming(i: UsbInterface) = i.interfaceClass == 1 && i.interfaceSubclass == 2 && i.interfaceProtocol == 0x20
            if (!streaming(inAlternate) || !streaming(inZero) || inZero.endpointCount != 0 ||
                inAlternate.endpointCount != 1 || found.endpointCount != 1 || implicit.interfaceNumber == interfaceNumber) return false
            val inEp = inAlternate.getEndpoint(0); val outEp = found.getEndpoint(0)
            if (inEp.address != implicit.endpointAddress || inEp.direction != UsbConstants.USB_DIR_IN ||
                inEp.type != UsbConstants.USB_ENDPOINT_XFER_ISOC || (inEp.attributes ushr 4 and 3) != 2 ||
                (inEp.attributes ushr 2 and 3) != 1 || inEp.maxPacketSize != implicit.maxPayloadBytes ||
                inEp.interval != implicit.intervalExponent || outEp.address != endpointAddress ||
                (outEp.attributes ushr 2 and 3) != 1 || (outEp.attributes ushr 4 and 3) != 0 ||
                outEp.maxPacketSize != outDescriptor.maxPayloadBytes || outEp.interval != outDescriptor.intervalExponent) return false
        } else { inAlternate = null; inZero = null }
        // AC is independently owned by the kernel. Require an explicit non-forced
        // claim for UAC2 clock control and UAC1 Feature Unit access. Never claim HID.
        val controlNumber = expectedUac2?.controlInterfaceNumber ?: expectedUac1?.masterVolume?.controlInterface
        val controlAlternate = if (controlNumber != null) {
            val cfg = runCatching { (0 until minOf(device.configurationCount, 8)).map { device.getConfiguration(it) }
                .singleOrNull { it.id == configuration } }.getOrNull() ?: return false
            val ac = runCatching { (0 until minOf(cfg.interfaceCount, 64)).map { cfg.getInterface(it) }
                .singleOrNull { it.id == controlNumber && it.alternateSetting == 0 } }.getOrNull() ?: return false
            if (ac.interfaceClass != 1 || ac.interfaceSubclass != 1 || ac.interfaceProtocol != protocol ||
                ac.endpointCount != 0 || ac.id == interfaceNumber || ac.id == inAlternate?.id) return false
            ac
        } else null
        if (currentAuthorization(deviceKey) != authorization) return false
        val acquired = registry.tryAcquire(deviceKey, UsbAudioOutputTier.TIER_1_USBFS_EXCLUSIVE_LAB_ONLY)
            ?: return false
        lease = acquired
        activeAuthorization = authorization
        claiming = true
        var success = false
        try {
            if (!authorizationStillCurrent() || !hasPermission(deviceKey) || !attached(deviceKey)) return false
            val conn = manager.openDevice(device) ?: return false
            connection = conn
            // Check the signed characterization against THIS opened handle, not
            // merely VID/PID or the earlier inspector result. No claim on mismatch.
            authorization.expectedDescriptorSha256?.let { expected ->
                val raw = conn.rawDescriptors ?: return false
                val actual = java.security.MessageDigest.getInstance("SHA-256").digest(raw)
                    .joinToString("") { "%02x".format(it.toInt() and 255) }
                if (actual != expected) return false
            }
            if (!authorizationStillCurrent() || !hasPermission(deviceKey) || !attached(deviceKey)) return false
            if (expectedUac1 != null) {
                val raw = conn.rawDescriptors ?: return false
                val live = Wave2Uac1Topology.inspect(raw)
                if (!live.valid || live.alternates.singleOrNull { it == expectedUac1 } == null ||
                    !hasPermission(deviceKey) || !attached(deviceKey)) return false
            }
            if (expectedUac2 != null) {
                val raw = conn.rawDescriptors ?: return false
                val live = Wave2Uac2Topology.inspect(raw)
                // Equality includes clocks, control interface, all alternates and volume entity.
                // Never negotiate using stale clock/feature IDs from a previous enumeration.
                if (!live.valid || live != expectedUac2) return false
            }
            if (!authorizationStillCurrent()) return false
            if (controlAlternate != null) {
                claimedControl = controlAlternate
                if (!conn.claimInterface(controlAlternate, false)) { claimedControl = null; return false }
                if (!authorizationStillCurrent()) return false
            }
            claimedConfiguration = configuration
            claimedMasterTarget = expectedUac1?.masterVolume ?: outDescriptor?.let { expectedUac2?.masterVolumeByTerminal?.get(it.terminalLink) }
            zeroAlternate = zero
            // If claim throws, the kernel outcome is uncertain: attempt cleanup conservatively.
            claimed = found
            if (!conn.claimInterface(found, false)) { claimed = null; return false }
            if (!authorizationStillCurrent() || !hasPermission(deviceKey) || !attached(deviceKey)) return false
            if (inAlternate != null && implicit != null) {
                zeroIn = inZero
                claimedIn = inAlternate
                if (!conn.claimInterface(inAlternate, false)) { claimedIn = null; return false }
                if (!authorizationStillCurrent() || !conn.setInterface(inAlternate) || !authorizationStillCurrent()) return false
                implicitCadence = Wave2UsbImplicitCadenceSpec(implicit.interfaceNumber, implicit.endpointAddress,
                    implicit.maxPayloadBytes, implicit.bytesPerPcmFrame, engineRequest.sampleRateHz, engineRequest.serviceIntervalMicros)
            }
            success = conn.setInterface(found) && authorizationStillCurrent() && hasPermission(deviceKey) && attached(deviceKey)
            return success
        } catch (_: Exception) {
            return false
        } finally {
            claiming = false
            if (!success) release()
        }
    }

    @Synchronized
    override fun claimedFeedbackEndpointMatches(endpointIn: Int, wordBytes: Int): Boolean {
        val intf = claimed ?: return false
        if (authorizedFileDescriptor() == null ||
            endpointIn !in 0x81..0x8f || wordBytes !in 3..4) return false
        return runCatching {
            (0 until minOf(intf.endpointCount, 16)).any { i ->
                val ep = intf.getEndpoint(i)
                ep.address == endpointIn && ep.direction == UsbConstants.USB_DIR_IN &&
                    ep.type == UsbConstants.USB_ENDPOINT_XFER_ISOC &&
                    ((ep.attributes ushr 4) and 3) == 1 &&
                    ep.maxPacketSize == wordBytes
            }
        }.getOrDefault(false)
    }

    @Synchronized
    override fun claimedImplicitCadence(): Wave2UsbImplicitCadenceSpec? =
        implicitCadence?.takeIf { claimedIn != null && activeAuthorization?.allowImplicitFeedbackCapture == true && authorizedFileDescriptor() != null }

    @Synchronized
    override fun authorizedFileDescriptor(): Int? {
        val conn = connection ?: return null
        if (claiming || releaseRequested || nativeCleaned || cleanupUnconfirmed || !authorizationStillCurrent() || lease?.let(registry::isCurrentOwner) != true || claimed == null || !hasPermission(device.deviceName) || !attached(device.deviceName)) return null
        return runCatching { conn.fileDescriptor }.getOrNull()?.takeIf { it >= 0 }
    }

    @Synchronized
    override fun claimedStreamingInterfaceNumber(): Int? =
        claimed?.id?.takeIf { it in 0..255 && authorizedFileDescriptor() != null }

    @Synchronized
    override fun control(): Wave2Uac2ControlPort? {
        val conn = connection ?: return null
        val generation = claimGeneration() ?: return null
        return Wave2Uac2ControlPort { requestType, request, value, index, buffer, timeoutMs ->
            synchronized(this) {
                if (monitorReading || connection !== conn || claimGeneration() != generation || authorizedFileDescriptor() == null) -1
                // Do not let usbfs auto-claim an arbitrary interface/endpoint.
                else if (!when (requestType) {
                    0xA1, 0x21 -> claimedControl?.id == (index and 255) && index ushr 8 in 1..255
                    0xA2, 0x22 -> index in 1..15 && claimed?.let { intf ->
                        (0 until intf.endpointCount).any { intf.getEndpoint(it).address == index }
                    } == true
                    else -> false
                }) -1
                else try {
                    val count = conn.controlTransfer(requestType, request, value, index, buffer, buffer.size, timeoutMs)
                    if (authorizedFileDescriptor() != null && claimGeneration() == generation) count else -1
                } catch (_: Exception) { -1 }
            }
        }
    }

    /** The monitor owns a short IO reservation, not the host lock. Playback can
     * check authority while GET_CUR is blocked. Release defers handle destruction
     * until this reservation exits; no other control operation can interleave. */
    internal fun readClaimedMasterVolume(target: Wave2Uac2MasterVolumeTarget, expectedGeneration: Long): MasterVolumeReadback? {
        val (conn, configuration) = synchronized(this) {
            val c = connection ?: return null
            val cfg = claimedConfiguration ?: return null
            if (monitorReading || claimedMasterTarget != target || claimedControl?.id != target.controlInterface ||
                target.featureId !in 1..255 || claimGeneration() != expectedGeneration) return null
            monitorReading = true
            c to cfg
        }
        fun current(): Boolean = synchronized(this) { connection === conn && claimGeneration() == expectedGeneration }
        fun read(type: Int, request: Int, value: Int, index: Int, count: Int): ByteArray? {
            if (!current()) return null
            val bytes = ByteArray(count)
            if (conn.controlTransfer(type, request, value, index, bytes, count, if (target.stereoChannels) 75 else 100) != count || !current()) return null
            return bytes
        }
        fun config() = read(0x80, 8, 0, 0, 1)?.get(0)?.toInt()?.and(255)
        fun volume(channel: Int): Int? {
            val bytes = read(0xA1, if (target.specVersion == UacSpecVersion.UAC1) 0x81 else 1,
                0x0200 or channel, target.featureId shl 8 or target.controlInterface, 2) ?: return null
            return ((bytes[0].toInt() and 255) or (bytes[1].toInt() shl 8)).toShort().toInt()
        }
        return try {
            if (config() != configuration) return null
            val first = target.volumeChannels.map { volume(it) ?: return null }
            val second = target.volumeChannels.map { volume(it) ?: return null }
            if (first != second || first.distinct().size != 1 || config() != configuration || !current()) return null
            MasterVolumeReadback(target.specVersion, first.singleOrNull() ?: first.first())
        } catch (_: Exception) { null } finally {
            synchronized(this) {
                monitorReading = false
                if (releaseRequested && !nativeInProgress) release()
            }
        }
    }

    /** Single control-worker reservation shared with GET_CUR monitoring. Never
     * hold the host monitor during a USB transfer; release defers destruction. */
    internal fun applyClaimedVolume(target: Wave2Uac2MasterVolumeTarget, generation: Long,
        command: Wave2UacActiveVolume.Command, ceilingDb: Double,
        authorized: () -> Boolean): Wave2UacActiveVolume.Receipt? {
        val (conn, configuration) = synchronized(this) {
            val c = connection ?: return null
            val cfg = claimedConfiguration ?: return null
            if (monitorReading || claimedMasterTarget != target || claimedControl?.id != target.controlInterface ||
                claimGeneration() != generation) return null
            monitorReading = true
            c to cfg
        }
        val started = System.nanoTime()
        fun current() = authorized() && System.nanoTime() - started < 400_000_000L &&
            synchronized(this) { connection === conn && claimGeneration() == generation }
        fun config(): Boolean {
            val b = ByteArray(1)
            return current() && conn.controlTransfer(0x80, 8, 0, 0, b, 1, 40) == 1 &&
                current() && (b[0].toInt() and 255) == configuration
        }
        val port = Wave2Uac2ControlPort { type, request, value, index, bytes, timeout ->
            val selector = value ushr 8
            val channel = value and 255
            val exact = index == (target.featureId shl 8 or target.controlInterface) &&
                ((selector == 2 && channel in target.volumeChannels) ||
                    (selector == 1 && channel == 0 && target.writableMute)) &&
                (type == 0xA1 || (type == 0x21 && request == 1))
            if (!exact || !current()) -1 else {
                val n = conn.controlTransfer(type, request, value, index, bytes, bytes.size, timeout.coerceIn(1, 40))
                if (current()) n else -1
            }
        }
        return try {
            if (!config()) null else Wave2UacActiveVolume.apply(port, target, command, ceilingDb, ::current)
                ?.takeIf { config() && current() }
        } catch (_: Exception) { null } finally {
            synchronized(this) {
                monitorReading = false
                if (releaseRequested && !nativeInProgress) release()
            }
        }
    }

    @Synchronized
    override fun claimGeneration(): Long? = lease?.takeIf { registry.isCurrentOwner(it) &&
        !claiming && !releaseRequested && !nativeCleaned && !cleanupUnconfirmed && authorizationStillCurrent() && connection != null && claimed != null }?.sessionGeneration

    @Synchronized
    override fun beginNativeClaim(generation: Long?): Boolean {
        if (generation == null || claimGeneration() != generation || nativeInProgress || nativeCleaned ||
            authorizedFileDescriptor() == null) return false
        nativeInProgress = true
        return true
    }

    @Synchronized
    override fun endNativeClaim(generation: Long?, cleaned: Boolean?) {
        if (generation == null || lease?.sessionGeneration != generation || !nativeInProgress) return
        nativeInProgress = false
        nativeCleaned = cleaned == true
        if (cleaned == false) cleanupUnconfirmed = true
        if (releaseRequested) release()
    }

    @Synchronized
    override fun cleanupOutstanding(): Boolean = lease != null || cleanupUnconfirmed

    @Synchronized
    override fun release() {
        if (claiming || nativeInProgress || monitorReading) { releaseRequested = true; return }
        val conn = connection
        val intf = claimed
        val zero = zeroAlternate
        val input = claimedIn
        val inputZero = zeroIn
        val control = claimedControl
        claimedControl = null; claimedConfiguration = null; claimedMasterTarget = null
        claimedIn = null; zeroIn = null; implicitCadence = null
        connection = null
        claimed = null
        zeroAlternate = null
        var clean = !cleanupUnconfirmed && !nativeInProgress
        if (conn != null) {
            // Only the native ring may reset alt-0 while URBs might still be owned by kernel.
            if (clean) {
                val confirmedAbsent = nativeCleaned && runCatching {
                    !manager.deviceList.containsKey(device.deviceName)
                }.getOrDefault(false)
                fun releaseOne(i: UsbInterface?, z: UsbInterface?, nativeReset: Boolean): Boolean {
                    if (i == null) return true
                    if (!nativeReset && !confirmedAbsent && (z == null || !runCatching { conn.setInterface(z) }.getOrDefault(false))) return false
                    val released = runCatching { conn.releaseInterface(i) }.getOrNull()
                    return released == true || (released == false && confirmedAbsent)
                }
                // IN may have been claimed but never armed (e.g. no first Play). Always
                // confirm its alt0 after native cleanup, which proves no pending URBs.
                val inClean = releaseOne(input, inputZero, false)
                val outClean = releaseOne(intf, zero, nativeCleaned)
                // AC has no streaming alt to reset. Do not release on uncertain
                // streaming cleanup; close and retain process quarantine instead.
                val acClean = if (control == null) true else if (!inClean || !outClean) false else {
                    val released = runCatching { conn.releaseInterface(control) }.getOrNull()
                    released == true || (released == false && confirmedAbsent)
                }
                clean = inClean && outClean && acClean
            }
            if (runCatching { conn.close() }.isFailure) clean = false
        }
        if (clean) {
            lease?.let(registry::releaseIfOwned)
            lease = null
            activeAuthorization = null
            nativeCleaned = false
            releaseRequested = false
        } else cleanupUnconfirmed = true // keep global lease until process death
    }
}
