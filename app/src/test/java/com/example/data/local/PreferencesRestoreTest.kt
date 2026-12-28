package com.example.data.local

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import com.example.ui.theme.AppThemeOption
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.Assert.assertEquals
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/**
 * Backup restore must never poison the preference store: a crafted or
 * corrupt backup can name unknown keys or give a known key the wrong type,
 * which would make every typed read throw from then on.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class PreferencesRestoreTest {

    @Test
    fun darkThemesRoundTripThroughPreferences() = runBlocking {
        val context: Context = ApplicationProvider.getApplicationContext()
        val prefs = PreferencesRepository(context)
        for (theme in AppThemeOption.entries.filter { it.isDark }) {
            prefs.setTheme(theme)
            val restored = withTimeout(5_000) { PreferencesRepository(context).activeTheme.first() }
            assertEquals(theme, restored)
        }
    }

    @Test
    fun restoreAllDropsUnknownKeysAndTypeMismatches() = runBlocking {
        val context: Context = ApplicationProvider.getApplicationContext()
        val prefs = PreferencesRepository(context)

        prefs.restoreAll(
            mapOf(
                // Known key, wrong type: must be ignored, not written.
                "app_theme" to BackupPreferenceValue.IntVal(3),
                // Unknown key: must be ignored.
                "not_a_real_key" to BackupPreferenceValue.Str("x"),
                // Valid key/type: must be applied.
                "auto_reactions_enabled" to BackupPreferenceValue.Bool(false)
            )
        )

        val settings = withTimeout(5_000) { prefs.globalSettings.first() }
        assertEquals(AppThemeOption.MIDNIGHT, settings.activeTheme)
        assertEquals(false, settings.autoReactionsEnabled)
    }
}
