package org.michimusic.player
import kotlinx.coroutines.flow.MutableStateFlow
class MichiAudioEffects { var isBypassedByMode = false }
data class ModeDevice(val androidType: Int)
sealed class AudioRouteStatus {
    object NoDevice : AudioRouteStatus()
    data class Detected(val device: ModeDevice) : AudioRouteStatus()
    data class Confirmed(val device: ModeDevice) : AudioRouteStatus()
}
fun currentlyObservedOutput(route: AudioRouteStatus?): ModeDevice? = (route as? AudioRouteStatus.Confirmed)?.device
class UsbDacManager { fun scheduleOwnedMixerReconciliation() {}
    val routeStatus = MutableStateFlow<AudioRouteStatus>(AudioRouteStatus.NoDevice) }
