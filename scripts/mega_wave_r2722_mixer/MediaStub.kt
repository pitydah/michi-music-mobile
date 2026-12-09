package android.media
class AudioAttributes(val usage:Int=1) {
 class Builder { fun setUsage(x:Int)=this; fun setContentType(x:Int)=this; fun setSpatializationBehavior(x:Int)=this; fun build()=AudioAttributes() }
 companion object { const val USAGE_MEDIA=1;const val CONTENT_TYPE_MUSIC=2;const val SPATIALIZATION_BEHAVIOR_NEVER=1 }
}
class AudioDeviceInfo(val id:Int, val type:Int, val productName:String="DAC",val address:String="usb:a") { companion object { const val TYPE_USB_DEVICE=11;const val TYPE_USB_HEADSET=22 } }
data class AudioFormat(val sampleRate:Int,val encoding:Int,val channelMask:Int,val channelIndexMask:Int=0)
data class AudioMixerAttributes(val format:AudioFormat,val mixerBehavior:Int) { companion object { const val MIXER_BEHAVIOR_DEFAULT=0; const val MIXER_BEHAVIOR_BIT_PERFECT=1 } }
class AudioManager {
    companion object { const val GET_DEVICES_OUTPUTS=2 }
    fun interface OnPreferredMixerAttributesChangedListener { fun changed(attrs:AudioAttributes,dev:AudioDeviceInfo,profile:AudioMixerAttributes?) }
    private var listener:OnPreferredMixerAttributesChangedListener?=null
    fun addOnPreferredMixerAttributesChangedListener(executor:java.util.concurrent.Executor,l:OnPreferredMixerAttributesChangedListener){listener=l}
    fun removeOnPreferredMixerAttributesChangedListener(l:OnPreferredMixerAttributesChangedListener){if(listener===l)listener=null}
    var devices=arrayOf(AudioDeviceInfo(9,11)); var current:AudioMixerAttributes?=null
    val profile=AudioMixerAttributes(AudioFormat(96000,21,12),0)
    var supported=listOf(profile); var wrongReadback:AudioMixerAttributes?=null
    var setOk=true; var clearOk=true; var retainOnClear=false; var throwRead=false
    var afterSet:(()->Unit)?=null; var writes=0; var isMusicActive=false
    fun getDevices(flags:Int)=devices
    fun getSupportedMixerAttributes(device:AudioDeviceInfo)=supported
    fun getPreferredMixerAttributes(attrs:AudioAttributes,device:AudioDeviceInfo):AudioMixerAttributes? { if(throwRead) error("read failed"); return wrongReadback?:current }
    fun setPreferredMixerAttributes(attrs:AudioAttributes,device:AudioDeviceInfo,profile:AudioMixerAttributes):Boolean { writes++; if(setOk)current=profile;afterSet?.invoke();return setOk }
    fun clearPreferredMixerAttributes(attrs:AudioAttributes,device:AudioDeviceInfo):Boolean { writes++;if(clearOk&&!retainOnClear)current=null;afterSet?.invoke();return clearOk }
}
