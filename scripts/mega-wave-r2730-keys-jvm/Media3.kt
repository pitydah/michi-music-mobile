package androidx.media3.common
interface Player {
    val isPlaying:Boolean; val playWhenReady:Boolean; val mediaItemCount:Int
    fun play(); fun setPlayWhenReady(playWhenReady:Boolean); fun pause(); fun stop(); fun isCommandAvailable(command:Int):Boolean
    companion object { const val COMMAND_PLAY_PAUSE=1 }
}
open class ForwardingPlayer(private val delegate:Player):Player by delegate {
    override fun play()=delegate.play(); override fun setPlayWhenReady(playWhenReady:Boolean)=delegate.setPlayWhenReady(playWhenReady)
    override fun pause()=delegate.pause(); override fun stop()=delegate.stop()
}
