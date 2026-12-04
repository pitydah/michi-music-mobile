package android.media
import android.os.Handler
/** Test-only: public API method names; no synthetic public device/track constructor. */
open class AudioDeviceInfo protected constructor() {
    open val id:Int=0
    open val type:Int=0
    open val productName:CharSequence?=null
    open val sampleRates:IntArray=intArrayOf()
    open val channelCounts:IntArray=intArrayOf()
    open val encodings:IntArray=intArrayOf()
    companion object { const val TYPE_USB_DEVICE=11 }
}
interface AudioRouting {
    val routedDevice:AudioDeviceInfo?
    fun interface OnRoutingChangedListener { fun onRoutingChanged(routing:AudioRouting) }
}
open class AudioTrack protected constructor():AudioRouting {
    override open val routedDevice:AudioDeviceInfo?=null
    open val routedDevices:List<AudioDeviceInfo> = emptyList()
    open val playState:Int=0
    open val state:Int=0
    open val format:AudioFormat=AudioFormat()
    open val bufferSizeInFrames:Int=0
    open val bufferCapacityInFrames:Int=0
    open val underrunCount:Int=0
    open fun addOnRoutingChangedListener(listener:AudioRouting.OnRoutingChangedListener?,handler:Handler?) {}
    open fun removeOnRoutingChangedListener(listener:AudioRouting.OnRoutingChangedListener?) {}
    companion object { const val PLAYSTATE_PLAYING=3; const val STATE_INITIALIZED=1 }
}

class AudioFormat(val sampleRate:Int=0,val encoding:Int=0,val channelCount:Int=0,val channelMask:Int=0,val channelIndexMask:Int=0)
