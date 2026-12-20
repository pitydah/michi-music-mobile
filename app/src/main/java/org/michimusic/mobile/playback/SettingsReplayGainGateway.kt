package org.michimusic.mobile.playback

import android.content.Context
import android.content.SharedPreferences
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.channels.awaitClose
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.callbackFlow
import kotlinx.coroutines.flow.conflate
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.withContext
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import org.michimusic.player.ReplayGainAudioProcessor
import org.michimusic.player.PlayerDependencies
import org.michimusic.player.ReplayGainMode
import org.michimusic.player.ReplayGainPreAmp

internal data class SettingsReplayGainReadback(
    val processor: ReplayGainAudioProcessor, val revision: Long,
    val edit: SettingsReplayGainEdit? = null,
)

/** The original michi_settings preferences remain the only persistence authority.
 * No service, polling loop or DSP engine is created by opening Settings.
 */
internal class SettingsReplayGainGateway(context: Context) {
    companion object {
        @Volatile private var instance: SettingsReplayGainGateway? = null
        fun shared(context: Context): SettingsReplayGainGateway =
            instance ?: synchronized(this) {
                instance ?: SettingsReplayGainGateway(context.applicationContext).also { instance = it }
            }
    }

    private val prefs = context.applicationContext.getSharedPreferences("michi_settings", Context.MODE_PRIVATE)
    private val keys = setOf(
        "replaygain_mode",
        "replaygain_last_enabled_mode",
        "replaygain_preamp_with",
        "replaygain_preamp_without",
    )

    // Serialize the save and its PCM revision receipt together, including saves from Settings.
    private val saveMutex = Mutex()
    private var configuredReadback: SettingsReplayGainReadback? = null

    private val adapter = object : SettingsReplayGainTransactionPort {
        override suspend fun read(): SettingsReplayGainSnapshot = withContext(Dispatchers.IO) {
            readSnapshot()
        }

        override suspend fun persist(edit: SettingsReplayGainEdit): Boolean = withContext(Dispatchers.IO) {
            val editor = prefs.edit()
            when (edit) {
                is SettingsReplayGainEdit.Mode -> {
                    editor.putString("replaygain_mode", edit.value.name)
                    when {
                        edit.lastEnabledMode != null && edit.lastEnabledMode != ReplayGainMode.OFF ->
                            editor.putString("replaygain_last_enabled_mode", edit.lastEnabledMode.name)
                        edit.clearLastEnabledOnNull ->
                            editor.remove("replaygain_last_enabled_mode")
                        edit.value != ReplayGainMode.OFF ->
                            editor.putString("replaygain_last_enabled_mode", edit.value.name)
                    }
                }
                is SettingsReplayGainEdit.WithTags -> editor.putFloat("replaygain_preamp_with", edit.value)
                is SettingsReplayGainEdit.WithoutTags -> editor.putFloat("replaygain_preamp_without", edit.value)
            }
            // commit confirms the on-disk write; never block the Compose/UI thread.
            editor.commit()
        }

        override suspend fun configure(value: SettingsReplayGainSnapshot): Boolean? =
            withContext(Dispatchers.Main.immediate) {
                val authority = PlayerDependencies.outputAuthority.value
                if (!authority.isLocal || authority.endpointId != "local_phone" ||
                    PlayerDependencies.replayGainProcessor == null) return@withContext null
                val processor = PlayerDependencies.replayGainProcessor ?: return@withContext null
                configuredReadback = null
                val revision = processor.configureWithReceiptRevision(value.mode,
                    ReplayGainPreAmp(with = value.withTagsDb, without = value.withoutTagsDb))
                val observed = PlayerDependencies.replayGainPreAmp
                val configured = PlayerDependencies.replayGainMode == value.mode &&
                    kotlin.math.abs(observed.with - value.withTagsDb) < .01f &&
                    kotlin.math.abs(observed.without - value.withoutTagsDb) < .01f
                if (configured) {
                    if (PlayerDependencies.replayGainProcessor === processor &&
                        PlayerDependencies.outputAuthority.value == authority) {
                        configuredReadback = SettingsReplayGainReadback(processor, revision)
                    }
                    PlayerDependencies.signalTruthTracker?.recompute()
                }
                configured
            }
    }
    private val transaction = SettingsReplayGainTransaction(adapter)

    /** Notifications are coalesced; file reads happen on IO while view is visible. */
    fun observe(): Flow<SettingsReplayGainSnapshot> = callbackFlow {
        val listener = SharedPreferences.OnSharedPreferenceChangeListener { _, changed ->
            if (changed in keys) trySend(Unit)
        }
        prefs.registerOnSharedPreferenceChangeListener(listener)
        trySend(Unit)
        awaitClose { prefs.unregisterOnSharedPreferenceChangeListener(listener) }
    }.conflate().map { readSnapshot() }.distinctUntilChanged().flowOn(Dispatchers.IO)

    private fun readSnapshot(): SettingsReplayGainSnapshot {
        val mode = settingsReplayGainMode(prefs.all["replaygain_mode"])
        val rawLast = prefs.all["replaygain_last_enabled_mode"]
        val storedLast = if (rawLast != null) {
            settingsReplayGainMode(rawLast).takeIf { it != ReplayGainMode.OFF }
        } else null
        val lastEnabled = if (mode != ReplayGainMode.OFF) mode else (storedLast ?: ReplayGainMode.TRACK)
        return SettingsReplayGainSnapshot(
            mode = mode,
            withTagsDb = prefs.getFloat("replaygain_preamp_with", 0f),
            withoutTagsDb = prefs.getFloat("replaygain_preamp_without", 0f),
            lastEnabledMode = lastEnabled,
            storedLastEnabledMode = storedLast,
        )
    }

    /** One bounded critical save. If the view is dismissed mid-commit, finish
     * the atomic update rather than leaving a preference ahead of the processor.
     */
    suspend fun save(edit: SettingsReplayGainEdit): SettingsReplayGainReceipt =
        saveWithReadback(edit).first

    suspend fun saveWithReadback(edit: SettingsReplayGainEdit):
        Pair<SettingsReplayGainReceipt, SettingsReplayGainReadback?> = withContext(NonCancellable) {
        saveMutex.withLock {
            configuredReadback = null
            val receipt = transaction.save(edit)
            val proof = configuredReadback.takeIf { receipt.status == SettingsReplayGainSaveStatus.CONFIGURED }
            configuredReadback = null
            receipt to proof?.copy(edit = edit)
        }
    }
}
