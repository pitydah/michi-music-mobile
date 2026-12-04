package android.media
import java.util.concurrent.Executor
class AudioAttributes(val usage:Int) {
 class Builder { private var usage=0; fun setUsage(x:Int)=apply{usage=x}; fun setContentType(x:Int)=this; fun setSpatializationBehavior(x:Int)=this; fun build()=AudioAttributes(usage) }
 companion object { const val USAGE_MEDIA=1; const val CONTENT_TYPE_MUSIC=2; const val SPATIALIZATION_BEHAVIOR_NEVER=1 }
}
class AudioDeviceInfo(val id:Int,val type:Int,val address:String) { companion object { const val TYPE_USB_DEVICE=11; const val TYPE_USB_HEADSET=22 } }
class AudioFormat(val sampleRate:Int,val encoding:Int,val channelMask:Int,val channelIndexMask:Int=0)
class AudioMixerAttributes(val format:AudioFormat,val mixerBehavior:Int) { companion object { const val MIXER_BEHAVIOR_BIT_PERFECT=1 } }
class AudioManager {
 companion object { const val GET_DEVICES_OUTPUTS=2 }
 fun interface OnPreferredMixerAttributesChangedListener { fun changed(attrs:AudioAttributes,dev:AudioDeviceInfo,profile:AudioMixerAttributes?) }
 var devices=arrayOf(AudioDeviceInfo(9,11,"usb:a")); val profile=AudioMixerAttributes(AudioFormat(96000,21,12),1)
 var current:AudioMixerAttributes?=null; var clearOk=true; var clearLeavesProfile=false; var throwSet=false; var rejectSet=false; var rejectInstalls=false; var rejectForeign=false; var readFailsAfterReject=false; var throwRead=false; var sets=0; var clears=0
 var listener:OnPreferredMixerAttributesChangedListener?=null
 var duplicateProfiles=false; var changeIdentityOnSupported=false; var changeIdentityOnRead=false
 var duringSet:(()->Unit)?=null
 fun getDevices(flags:Int)=devices
 fun getSupportedMixerAttributes(dev:AudioDeviceInfo):List<AudioMixerAttributes>{if(changeIdentityOnSupported){changeIdentityOnSupported=false;devices=arrayOf(AudioDeviceInfo(dev.id,dev.type,"usb:replacement"))};return if(duplicateProfiles) listOf(profile,profile) else listOf(profile)}
 fun getPreferredMixerAttributes(attrs:AudioAttributes,dev:AudioDeviceInfo):AudioMixerAttributes? { if(throwRead)error("read uncertain");if(changeIdentityOnRead){changeIdentityOnRead=false;devices=arrayOf(AudioDeviceInfo(dev.id,dev.type,"usb:replacement"))};return current }
 fun setPreferredMixerAttributes(attrs:AudioAttributes,dev:AudioDeviceInfo,mixer:AudioMixerAttributes):Boolean { sets++;if(rejectSet){if(rejectInstalls)current=mixer;if(rejectForeign)current=AudioMixerAttributes(AudioFormat(48000,21,12),0);if(readFailsAfterReject)throwRead=true;return false};current=mixer;duringSet?.invoke();if(throwSet)error("set partially failed");return true }
 fun clearPreferredMixerAttributes(attrs:AudioAttributes,dev:AudioDeviceInfo):Boolean {clears++; if(clearOk&&!clearLeavesProfile)current=null;return clearOk}
 fun addOnPreferredMixerAttributesChangedListener(executor:Executor,l:OnPreferredMixerAttributesChangedListener){listener=l}
 fun removeOnPreferredMixerAttributesChangedListener(l:OnPreferredMixerAttributesChangedListener){if(listener===l)listener=null}
}
