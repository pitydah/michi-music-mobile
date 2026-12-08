package org.michimusic.player

import android.content.Context
import androidx.core.content.edit
import androidx.media3.common.Player
import org.json.JSONArray
import org.json.JSONObject

class PlaybackStateStore(private val context: Context) {

    private val prefs = context.getSharedPreferences("playback_state", Context.MODE_PRIVATE)

    data class SavedTrackIdentity(
        val trackId: String,
        val sourceId: String,
        val origin: String,
        val uri: String,
    )

    data class SavedState(
        val mediaIds: List<String> = emptyList(),
        val startIndex: Int = 0,
        val positionMs: Long = 0L,
        val repeatMode: Int = Player.REPEAT_MODE_OFF,
        val shuffleMode: Boolean = false,
        val identities: List<SavedTrackIdentity> = emptyList(),
        val catalogRevisionKey: String? = null,
        val catalogRevisions: List<String> = emptyList(),
        val indexRevisions: List<Long> = emptyList(),
    ) {
        // Do not leak the verifier key, file paths or track IDs through debug logging.
        override fun toString(): String = "SavedState(count=${mediaIds.size}, startIndex=$startIndex, " +
            "positionMs=$positionMs, repeatMode=$repeatMode, shuffleMode=$shuffleMode, " +
            "identityCount=${identities.size}, revisionCount=${catalogRevisions.size})"
    }

    fun save(state: SavedState) {
        val json = JSONObject().apply {
            put("mediaIds", JSONArray(state.mediaIds))
            put("startIndex", state.startIndex)
            put("positionMs", state.positionMs)
            put("repeatMode", state.repeatMode)
            put("shuffleMode", state.shuffleMode)
            put("catalogRevisionKey", state.catalogRevisionKey)
            put("catalogRevisions", JSONArray(state.catalogRevisions))
            put("indexRevisions", JSONArray(state.indexRevisions))
            put("identities", JSONArray().apply {
                state.identities.forEach { identity ->
                    put(JSONObject().apply {
                        put("trackId", identity.trackId)
                        put("sourceId", identity.sourceId)
                        put("origin", identity.origin)
                        put("uri", identity.uri)
                    })
                }
            })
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
            val revisionArray = json.optJSONArray("catalogRevisions")
            val revisions = if (revisionArray != null) {
                (0 until revisionArray.length()).map { revisionArray.getString(it) }
            } else emptyList()
            val indexArray = json.optJSONArray("indexRevisions")
            val indexRevisions = if (indexArray != null) (0 until indexArray.length()).map { i ->
                val value = indexArray.get(i)
                when (value) {
                    is Int -> value.toLong()
                    is Long -> value
                    else -> Long.MIN_VALUE // reject malformed/rounded values at restoration
                }
            } else emptyList()
            val identityArray = json.optJSONArray("identities")
            val identities = if (identityArray != null) {
                (0 until identityArray.length()).map { index ->
                    val entry = identityArray.getJSONObject(index)
                    SavedTrackIdentity(entry.getString("trackId"), entry.getString("sourceId"),
                        entry.getString("origin"), entry.getString("uri"))
                }
            } else emptyList()
            SavedState(
                mediaIds = ids,
                startIndex = json.optInt("startIndex", 0),
                positionMs = json.optLong("positionMs", 0L),
                repeatMode = json.optInt("repeatMode", Player.REPEAT_MODE_OFF),
                shuffleMode = json.optBoolean("shuffleMode", false),
                identities = identities,
                catalogRevisionKey = json.optString("catalogRevisionKey", "").takeIf(::ui9ValidCatalogToken),
                catalogRevisions = revisions,
                indexRevisions = indexRevisions,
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
