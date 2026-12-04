package org.michimusic.player.wave2

import java.util.concurrent.Executors

/** Process-lifetime cleanup worker; does not own or resume playback. */
internal object Wave2UsbMixerWorker : java.util.concurrent.Executor {
    private val executor = Executors.newSingleThreadExecutor { work ->
        Thread(work, "Michi:UsbMixerCleanup").apply { isDaemon = true }
    }
    override fun execute(command: Runnable) { executor.execute(command) }
}
