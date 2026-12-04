package org.michimusic.player

import android.media.AudioDeviceInfo

data class OutputDescriptor(
    val androidDeviceId: Int,
    val name: String = "Device",
    val androidType: Int = 2,
    val announcedSampleRates: List<Int> = emptyList(),
    val announcedChannelCounts: List<Int> = emptyList(),
    val announcedEncodings: List<Int> = emptyList(),
)
enum class RouteFailure { DISCONNECTED, DEVICE_NOT_FOUND, ROUTING_REJECTED }
sealed class AudioRouteStatus {
    object NoDevice: AudioRouteStatus()
    data class Detected(val device: OutputDescriptor): AudioRouteStatus()
    data class Requested(val device: OutputDescriptor): AudioRouteStatus()
    data class Failed(val id:Int?, val failure: RouteFailure): AudioRouteStatus()
    data class LastObserved(val device: OutputDescriptor, val observedAtMs:Long): AudioRouteStatus()
    data class Confirmed(val device: OutputDescriptor, val observedAtMs:Long): AudioRouteStatus()
    data class RoutedElsewhere(val requested:OutputDescriptor, val actual:OutputDescriptor, val observedAtMs:Long): AudioRouteStatus()
    data class Unknown(val reason:String): AudioRouteStatus()
}
class PlaybackRouteEvidenceGate {
    private var isPlaying = false
    fun onPlaybackChanged(playing:Boolean){isPlaying=playing}
    fun isCurrent(trackPlaying:Boolean) = isPlaying && trackPlaying
    fun reset(){isPlaying=false}
}
fun classifyObservedAudioRoute(requested:OutputDescriptor?, actual:OutputDescriptor, observedAtMs:Long):AudioRouteStatus =
    if(requested != null && requested.androidDeviceId != actual.androidDeviceId)
        AudioRouteStatus.RoutedElsewhere(requested,actual,observedAtMs)
    else AudioRouteStatus.Confirmed(actual,observedAtMs)
