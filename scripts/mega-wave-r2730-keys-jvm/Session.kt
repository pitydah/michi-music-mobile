package androidx.media3.session
import androidx.media3.common.Player
class MediaSession(val player:Player) {
    data class ControllerInfo(val packageName:String,val isTrusted:Boolean=true,val notification:Boolean=false)
    var controllerForCurrentRequest:ControllerInfo?=null
    fun isMediaNotificationController(c:ControllerInfo)=c.notification
}
