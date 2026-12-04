package org.michimusic.player
import android.media.AudioTrack
interface AudioRouteObserver {
 fun attachAudioTrack(audioTrack:AudioTrack,generation:Long)
 fun detachAudioTrack(audioTrack:AudioTrack?,generation:Long?)
 fun onPlaybackStateChanged(isPlaying:Boolean)
 fun onTrackPlaybackStateChanged(audioTrack:AudioTrack,generation:Long,isPlaying:Boolean)=onPlaybackStateChanged(isPlaying)
}
class SignalTruthTracker {
 fun onAudioTrackInitialized(sampleRate:Int,channelCount:Int,encoding:Int,generation:Long){}
 fun onAudioTrackReleased(generation:Long){}
}
