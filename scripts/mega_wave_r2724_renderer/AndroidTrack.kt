package android.media
class AudioTrack(val sampleRate:Int=96000,val format:AudioFormat=AudioFormat(96000,21,12),var state:Int=1) {
 val audioFormat:Int get()=format.encoding
 val channelCount=2
 var routedDevice:AudioDeviceInfo?=AudioDeviceInfo(9,11,"usb:a")
 var routedDevices:List<AudioDeviceInfo> = listOfNotNull(routedDevice)
 companion object { const val STATE_INITIALIZED=1; const val STATE_UNINITIALIZED=0 }
}
