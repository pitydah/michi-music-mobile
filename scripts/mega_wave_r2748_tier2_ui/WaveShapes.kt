package org.michimusic.player.wave2
enum class Tier2HalQualification { REJECTED, READBACK_AND_CLEAR_CONFIRMED, CLEANUP_UNCERTAIN }
data class Tier2MixerProfileSpec(val sampleRateHz: Int, val encoding: Int, val channelMask: Int, val isBitPerfectBehavior: Boolean, val channelIndexMask: Int = 0)
internal class Wave2Tier2OwnerRuntime { data class Context(val ownerRevision: Long, val serviceSessionId: String, val mediaEpoch: Long, val routeGeneration: Long, val deviceId: Int, val deviceAddress: String) { fun valid() = serviceSessionId.isNotBlank() && deviceAddress.isNotBlank() } }
internal data class UsbLabPcmSpec(val sampleRateHz:Int,val subslotBytes:Int,val validBits:Int,val serviceIntervalMicros:Int) {
    fun valid() = sampleRateHz in 8000..384000 && subslotBytes in 2..4 && validBits in 1..(subslotBytes*8) && serviceIntervalMicros in 125..16000 && serviceIntervalMicros%125==0
}

data class Wave2UsbExclusiveRequest(val deviceKey:String,val queueEpoch:Long,val localPlaybackAuthority:Boolean,val userConsented:Boolean,val sampleRateHz:Int,val channels:Int,val subslotBytes:Int,val validBits:Int,val serviceIntervalMicros:Int)

fun interface Wave2Uac2ControlPort { fun transfer(requestType: Int, request: Int, value: Int, index: Int, buffer: ByteArray, timeoutMs: Int): Int }

// Shape-only stubs; no USB transport or terminal accounting is simulated here.
object Wave2UsbExclusiveProfilePolicy { enum class Cadence { EXPLICIT, IMPLICIT, SYNCHRONOUS, ADAPTIVE } }
class Wave2UsbTerminalPcmReceipt
