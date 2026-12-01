package com.toriwords.app

import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.longPreferencesKey
import androidx.datastore.preferences.core.stringPreferencesKey
import kotlinx.coroutines.flow.first
import kotlinx.serialization.json.Json

/**
 * The last source title and tags of the capture sheet (DataStore `capture_sticky`, data-model.md §8.3), offered again
 * for 30 minutes after the last Save. Written and read only by the capture sheet; not synced, not backed up.
 */
class CaptureSticky(private val store: DataStore<Preferences>) {
    data class Offered(val sourceTitle: String? = null, val tags: List<String> = emptyList())

    suspend fun offered(now: Long): Offered {
        val p = store.data.first()
        val at = p[UPDATED_AT] ?: return Offered()
        if (now - at !in 0 until WINDOW_MS) return Offered()
        return Offered(p[SOURCE_TITLE], p[TAGS]?.let { Json.decodeFromString<List<String>>(it) }.orEmpty())
    }

    suspend fun save(now: Long, sourceTitle: String?, tags: List<String>) {
        store.edit { p ->
            p[UPDATED_AT] = now
            if (sourceTitle != null) p[SOURCE_TITLE] = sourceTitle else p.remove(SOURCE_TITLE)
            p[TAGS] = Json.encodeToString(tags)
        }
    }

    companion object {
        const val FILE = "capture_sticky"
        const val WINDOW_MS = 30 * 60 * 1000L
        private val UPDATED_AT = longPreferencesKey("updatedAt")
        private val SOURCE_TITLE = stringPreferencesKey("sourceTitle")
        private val TAGS = stringPreferencesKey("tags")
    }
}
