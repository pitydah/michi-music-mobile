package android.view
class KeyEvent(val keyCode:Int,val deviceId:Int=1,val downTime:Long=1000L,val eventTime:Long=downTime,val action:Int=0,val repeatCount:Int=0,val isCanceled:Boolean=false) { companion object { const val ACTION_DOWN=0 } }
