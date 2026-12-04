package org.michimusic.player

import android.content.Context
import androidx.core.content.edit
import androidx.media3.common.Player
import org.json.JSONArray
import org.json.JSONObject
import org.michimusic.player.wave2.Wave2CuePersistencePolicy

class PlaybackStateStore(private val context: Context) {

    private val prefs = context.getSharedPreferences("playback_state", Context.MODE_PRIVATE)

    data class SavedState(
        val mediaIds: List<String> = emptyList(),
        val startIndex: Int = 0,
        val positionMs: Long = 0L,
        val repeatMode: Int = Player.REPEAT_MODE_OFF,
        val shuffleMode: Boolean = false,
    )

    fun save(state: SavedState) {
        // A CUE clip is not a saved library row. Purge the whole queue rather
        // than reviving an old physical playlist or serializing a fake track.
        val safeState = if (Wave2CuePersistencePolicy.containsTransientId(state.mediaIds))
            SavedState() else state
        val json = JSONObject().apply {
            put("mediaIds", JSONArray(safeState.mediaIds))
            put("startIndex", safeState.startIndex)
            put("positionMs", safeState.positionMs)
            put("repeatMode", safeState.repeatMode)
            put("shuffleMode", safeState.shuffleMode)
        }
        prefs.edit { putString(KEY_STATE, json.toString()) }
    }

    fun restore(): SavedState {
        val raw = prefs.getString(KEY_STATE, null) ?: return SavedState()
        return try {
            val json = JSONObject(raw)
            val idsArr = json.optJSONArray("mediaIds")
            val ids = if (idsArr != null) {
                (0 until idsArr.length()).map { idsArr.getString(it) }
            } else emptyList()
            // Historical R5/R6 builds may already have written virtual IDs.
            // Never attempt to resume a partially resolvable mixed playlist.
            if (Wave2CuePersistencePolicy.containsTransientId(ids)) {
                clear()
                return SavedState()
            }
            SavedState(
                mediaIds = ids,
                startIndex = json.optInt("startIndex", 0),
                positionMs = json.optLong("positionMs", 0L),
                repeatMode = json.optInt("repeatMode", Player.REPEAT_MODE_OFF),
                shuffleMode = json.optBoolean("shuffleMode", false),
            )
        } catch (_: Exception) {
            SavedState()
        }
    }

    fun clear() {
        prefs.edit { remove(KEY_STATE) }
    }

    companion object {
        private const val KEY_STATE = "saved_playback_state"
    }
}
