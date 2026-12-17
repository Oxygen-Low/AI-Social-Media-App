package com.example.data.local

import android.content.Context
import androidx.datastore.core.DataStore
import androidx.datastore.core.handlers.ReplaceFileCorruptionHandler
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.booleanPreferencesKey
import androidx.datastore.preferences.core.emptyPreferences
import androidx.datastore.preferences.core.floatPreferencesKey
import androidx.datastore.preferences.core.intPreferencesKey
import androidx.datastore.preferences.core.longPreferencesKey
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.core.stringSetPreferencesKey
import androidx.datastore.preferences.preferencesDataStore
import com.example.ui.theme.AppThemeOption
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.io.IOException

private val Context.aiSocialMediaDataStore: DataStore<Preferences> by preferencesDataStore(
    name = "ai_social_media_prefs",
    // A corrupt preferences file must not brick settings (or the API keys
    // inside them): fall back to defaults instead of throwing on every read.
    corruptionHandler = ReplaceFileCorruptionHandler { emptyPreferences() }
)

/**
 * Before the rebrand the app stored preferences as `persona_prefs`. Copy the
 * old file to the new name once so upgrading installs keep their settings,
 * API keys and active save slot.
 */
private fun migrateLegacyPreferencesFile(context: Context) {
    val dir = File(context.filesDir, "datastore")
    val target = File(dir, "ai_social_media_prefs.preferences_pb")
    val legacy = File(dir, "persona_prefs.preferences_pb")
    if (!target.exists() && legacy.exists()) {
        // Copy via a temp file + rename: a kill mid-copy must not leave a
        // partial target that blocks the migration forever.
        val temp = File(dir, "ai_social_media_prefs.preferences_pb.migrating")
        runCatching {
            legacy.copyTo(temp, overwrite = true)
            if (!temp.renameTo(target)) throw IOException("Could not finalize prefs migration")
        }.onFailure {
            temp.delete()
        }
    }
}

enum class PhotoGenMode(
    val title: String,
    val subtitle: String
) {
    BALANCED("Smart Random", "Randomly generates character photos when post text fits a visual scene"),
    FREQUENT("Photo Heavy", "Generates character photos for most visual posts"),
    TEXT_ONLY("Text Only", "Faster text-only pulses without automatic photo generation")
}

/**
 * The cached daily post suggestions: three AI-written post texts generated for
 * one save slot on one simulation day (and one calendar day, so they refresh
 * when either rolls over). Cleared on regenerate or when the universe changes.
 */
data class StoredPostSuggestions(
    val slotId: String,
    val dayIndex: Int,
    val calendarDay: Long,
    val suggestions: List<String>
)

private fun encodePostSuggestions(stored: StoredPostSuggestions): String {
    val arr = JSONArray()
    stored.suggestions.forEach { arr.put(it) }
    return JSONObject().apply {
        put("slotId", stored.slotId)
        put("dayIndex", stored.dayIndex)
        put("calendarDay", stored.calendarDay)
        put("suggestions", arr)
    }.toString()
}

private fun decodePostSuggestions(raw: String?): StoredPostSuggestions? {
    if (raw.isNullOrBlank()) return null
    return try {
        val obj = JSONObject(raw)
        val arr = obj.optJSONArray("suggestions") ?: return null
        val suggestions = buildList {
            for (i in 0 until arr.length()) {
                val text = arr.optString(i, "").trim()
                if (text.isNotEmpty()) add(text)
            }
        }
        if (suggestions.isEmpty()) return null
        StoredPostSuggestions(
            slotId = obj.optString("slotId", ""),
            dayIndex = obj.optInt("dayIndex", 1),
            calendarDay = obj.optLong("calendarDay", -1L),
            suggestions = suggestions
        )
    } catch (e: Exception) {
        null
    }
}

data class GlobalSettings(
    val activeTheme: AppThemeOption = AppThemeOption.MIDNIGHT,
    val photoGenMode: PhotoGenMode = PhotoGenMode.BALANCED,
    val autoReactionsEnabled: Boolean = true,
    val proactiveDmsEnabled: Boolean = true,
    val confirmBeforeSwitchingSaves: Boolean = true,
    val showTrendingTags: Boolean = true,
    val autoCheckForUpdates: Boolean = true,
    /** BeaverNet key for all AI text generation. Required; blank blocks text gen with a Settings prompt. */
    val beaverNetApiKey: String = "",
    /** AI Horde key for image generation. Optional; blank uses the anonymous (slow) queue. */
    val hordeApiKey: String = ""
)

class PreferencesRepository(private val context: Context) {
    init {
        migrateLegacyPreferencesFile(context.applicationContext)
    }

    private object Keys {
        val THEME = stringPreferencesKey("app_theme")
        val ONBOARDED = booleanPreferencesKey("has_completed_onboarding")
        val ACTIVE_SLOT_ID = stringPreferencesKey("active_slot_id")
        val PHOTO_GEN_MODE = stringPreferencesKey("photo_gen_mode")
        val AUTO_REACTIONS = booleanPreferencesKey("auto_reactions_enabled")
        val PROACTIVE_DMS = booleanPreferencesKey("proactive_dms_enabled")
        val CONFIRM_SWITCH_SAVE = booleanPreferencesKey("confirm_switch_save")
        val SHOW_TRENDING_TAGS = booleanPreferencesKey("show_trending_tags")
        val AUTO_CHECK_UPDATES = booleanPreferencesKey("auto_check_updates")
        val DISMISSED_UPDATE_VERSION_CODE = intPreferencesKey("dismissed_update_version_code")
        val BEAVERNET_API_KEY = stringPreferencesKey("beavernet_api_key")
        val HORDE_API_KEY = stringPreferencesKey("horde_api_key")
        val LAST_INTERNAL_BACKUP_AT = longPreferencesKey("last_internal_backup_at")
        val POST_SUGGESTIONS = stringPreferencesKey("post_suggestions")
    }

    /** Expected value type for every known key ("s"/"b"/"i"/"l"/"f"/"set").
     *  Backup restore only accepts these keys with these types: a crafted or
     *  corrupt backup must not be able to write e.g. an Int into the theme key
     *  (which would make every typed read throw forever). */
    private val knownKeyTypes: Map<String, String> = mapOf(
        Keys.THEME.name to "s",
        Keys.ONBOARDED.name to "b",
        Keys.ACTIVE_SLOT_ID.name to "s",
        Keys.PHOTO_GEN_MODE.name to "s",
        Keys.AUTO_REACTIONS.name to "b",
        Keys.PROACTIVE_DMS.name to "b",
        Keys.CONFIRM_SWITCH_SAVE.name to "b",
        Keys.SHOW_TRENDING_TAGS.name to "b",
        Keys.AUTO_CHECK_UPDATES.name to "b",
        Keys.DISMISSED_UPDATE_VERSION_CODE.name to "i",
        Keys.BEAVERNET_API_KEY.name to "s",
        Keys.HORDE_API_KEY.name to "s",
        Keys.LAST_INTERNAL_BACKUP_AT.name to "l",
        Keys.POST_SUGGESTIONS.name to "s"
    )

    private fun BackupPreferenceValue.typeCode(): String = when (this) {
        is BackupPreferenceValue.Str -> "s"
        is BackupPreferenceValue.Bool -> "b"
        is BackupPreferenceValue.IntVal -> "i"
        is BackupPreferenceValue.LongVal -> "l"
        is BackupPreferenceValue.FloatVal -> "f"
        is BackupPreferenceValue.StringSetVal -> "set"
    }

    /** [aiSocialMediaDataStore] with IO failures mapped to defaults. */
    private val preferencesData: Flow<Preferences> = context.aiSocialMediaDataStore.data
        .catch { e ->
            if (e is IOException) emit(emptyPreferences()) else throw e
        }

    val globalSettings: Flow<GlobalSettings> = preferencesData.map { prefs ->
        val theme = AppThemeOption.entries.firstOrNull { it.name == prefs[Keys.THEME] }
            ?: AppThemeOption.MIDNIGHT
        val photoMode = PhotoGenMode.entries.firstOrNull { it.name == prefs[Keys.PHOTO_GEN_MODE] }
            ?: PhotoGenMode.BALANCED
        GlobalSettings(
            activeTheme = theme,
            photoGenMode = photoMode,
            autoReactionsEnabled = prefs[Keys.AUTO_REACTIONS] ?: true,
            proactiveDmsEnabled = prefs[Keys.PROACTIVE_DMS] ?: true,
            confirmBeforeSwitchingSaves = prefs[Keys.CONFIRM_SWITCH_SAVE] ?: true,
            showTrendingTags = prefs[Keys.SHOW_TRENDING_TAGS] ?: true,
            autoCheckForUpdates = prefs[Keys.AUTO_CHECK_UPDATES] ?: true,
            beaverNetApiKey = prefs[Keys.BEAVERNET_API_KEY].orEmpty(),
            hordeApiKey = prefs[Keys.HORDE_API_KEY].orEmpty()
        )
    }

    /** Current BeaverNet key (read per AI request by SocialAiService). */
    val beaverNetApiKey: Flow<String> = preferencesData.map { prefs ->
        prefs[Keys.BEAVERNET_API_KEY].orEmpty()
    }

    /** Current AI Horde key (read per image request by SocialAiService). */
    val hordeApiKey: Flow<String> = preferencesData.map { prefs ->
        prefs[Keys.HORDE_API_KEY].orEmpty()
    }

    /** Version code of an update the user tapped "Later" on, so startup checks stay quiet about it. */
    val lastDismissedUpdateVersionCode: Flow<Int> = preferencesData.map { prefs ->
        prefs[Keys.DISMISSED_UPDATE_VERSION_CODE] ?: 0
    }

    val activeTheme: Flow<AppThemeOption> = globalSettings.map { it.activeTheme }

    val hasCompletedOnboarding: Flow<Boolean> = preferencesData.map { prefs ->
        prefs[Keys.ONBOARDED] ?: false
    }

    val activeSlotId: Flow<String?> = preferencesData.map { prefs ->
        prefs[Keys.ACTIVE_SLOT_ID]
    }

    suspend fun setTheme(theme: AppThemeOption) {
        context.aiSocialMediaDataStore.edit { prefs ->
            prefs[Keys.THEME] = theme.name
        }
    }

    suspend fun setPhotoGenMode(mode: PhotoGenMode) {
        context.aiSocialMediaDataStore.edit { prefs ->
            prefs[Keys.PHOTO_GEN_MODE] = mode.name
        }
    }

    suspend fun setAutoReactionsEnabled(enabled: Boolean) {
        context.aiSocialMediaDataStore.edit { prefs ->
            prefs[Keys.AUTO_REACTIONS] = enabled
        }
    }

    suspend fun setProactiveDmsEnabled(enabled: Boolean) {
        context.aiSocialMediaDataStore.edit { prefs ->
            prefs[Keys.PROACTIVE_DMS] = enabled
        }
    }

    suspend fun setConfirmBeforeSwitchingSaves(enabled: Boolean) {
        context.aiSocialMediaDataStore.edit { prefs ->
            prefs[Keys.CONFIRM_SWITCH_SAVE] = enabled
        }
    }

    suspend fun setShowTrendingTags(enabled: Boolean) {
        context.aiSocialMediaDataStore.edit { prefs ->
            prefs[Keys.SHOW_TRENDING_TAGS] = enabled
        }
    }

    suspend fun setAutoCheckForUpdates(enabled: Boolean) {
        context.aiSocialMediaDataStore.edit { prefs ->
            prefs[Keys.AUTO_CHECK_UPDATES] = enabled
        }
    }

    suspend fun setDismissedUpdateVersionCode(versionCode: Int) {
        context.aiSocialMediaDataStore.edit { prefs ->
            prefs[Keys.DISMISSED_UPDATE_VERSION_CODE] = versionCode
        }
    }

    suspend fun setBeaverNetApiKey(apiKey: String) {
        context.aiSocialMediaDataStore.edit { prefs ->
            prefs[Keys.BEAVERNET_API_KEY] = apiKey.trim()
        }
    }

    suspend fun setHordeApiKey(apiKey: String) {
        context.aiSocialMediaDataStore.edit { prefs ->
            prefs[Keys.HORDE_API_KEY] = apiKey.trim()
        }
    }

    suspend fun setOnboardingCompleted(completed: Boolean) {
        context.aiSocialMediaDataStore.edit { prefs ->
            prefs[Keys.ONBOARDED] = completed
        }
    }

    suspend fun setActiveSlotId(slotId: String?) {
        context.aiSocialMediaDataStore.edit { prefs ->
            if (slotId == null) prefs.remove(Keys.ACTIVE_SLOT_ID)
            else prefs[Keys.ACTIVE_SLOT_ID] = slotId
        }
    }

    /** When the last on-device safety backup was made (0 = never). */
    val lastInternalBackupAt: Flow<Long> = preferencesData.map { prefs ->
        prefs[Keys.LAST_INTERNAL_BACKUP_AT] ?: 0L
    }

    suspend fun setLastInternalBackupAt(epochMs: Long) {
        context.aiSocialMediaDataStore.edit { prefs ->
            prefs[Keys.LAST_INTERNAL_BACKUP_AT] = epochMs
        }
    }

    /** Cached daily post suggestions for the current slot/day (null when none). */
    val postSuggestions: Flow<StoredPostSuggestions?> = preferencesData.map { prefs ->
        decodePostSuggestions(prefs[Keys.POST_SUGGESTIONS])
    }

    suspend fun setPostSuggestions(stored: StoredPostSuggestions) {
        context.aiSocialMediaDataStore.edit { prefs ->
            prefs[Keys.POST_SUGGESTIONS] = encodePostSuggestions(stored)
        }
    }

    suspend fun clearPostSuggestions() {
        context.aiSocialMediaDataStore.edit { prefs ->
            prefs.remove(Keys.POST_SUGGESTIONS)
        }
    }

    /** Every stored preference as typed values, for inclusion in a backup
     *  archive (theme, settings, API keys, active slot, onboarding state). */
    suspend fun snapshotAll(): Map<String, BackupPreferenceValue> =
        preferencesData.first().asMap().mapNotNull { (key, value) ->
            BackupPreferenceValue.fromAny(value)?.let { key.name to it }
        }.toMap()

    /** Replaces all preferences with [values] (backup restore). Keys absent
     *  from the backup are cleared, so restored settings match the backup
     *  exactly and fall back to defaults where the backup predates a key. */
    suspend fun restoreAll(values: Map<String, BackupPreferenceValue>) {
        context.aiSocialMediaDataStore.edit { prefs ->
            prefs.clear()
            values.forEach { (name, value) ->
                // Drop unknown keys and type mismatches instead of poisoning
                // the store (see knownKeyTypes).
                if (knownKeyTypes[name] != value.typeCode()) return@forEach
                when (value) {
                    is BackupPreferenceValue.Str ->
                        prefs[stringPreferencesKey(name)] = value.value
                    is BackupPreferenceValue.Bool ->
                        prefs[booleanPreferencesKey(name)] = value.value
                    is BackupPreferenceValue.IntVal ->
                        prefs[intPreferencesKey(name)] = value.value
                    is BackupPreferenceValue.LongVal ->
                        prefs[longPreferencesKey(name)] = value.value
                    is BackupPreferenceValue.FloatVal ->
                        prefs[floatPreferencesKey(name)] = value.value
                    is BackupPreferenceValue.StringSetVal ->
                        prefs[stringSetPreferencesKey(name)] = value.value
                }
            }
        }
    }
}
