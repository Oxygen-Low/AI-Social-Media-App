package com.example.update

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class AppUpdateVersionTest {

    @Test
    fun `newer versionCode is an update, equal or older is not`() {
        assertTrue(AppUpdateRepository.isNewer(remoteVersionCode = 2, localVersionCode = 1))
        assertFalse(AppUpdateRepository.isNewer(remoteVersionCode = 1, localVersionCode = 1))
        assertFalse(AppUpdateRepository.isNewer(remoteVersionCode = 1, localVersionCode = 2))
    }

    @Test
    fun `version names compare numerically per component`() {
        assertTrue(AppUpdateRepository.compareVersionNames("1.10.0", "1.9.9") > 0)
        assertTrue(AppUpdateRepository.compareVersionNames("2.0.0", "1.99.99") > 0)
        assertTrue(AppUpdateRepository.compareVersionNames("1.0.1", "1.0.0") > 0)
        assertTrue(AppUpdateRepository.compareVersionNames("1.0.0", "1.0.1") < 0)
    }

    @Test
    fun `version names treat missing components as zero and ignore leading v`() {
        assertEquals(0, AppUpdateRepository.compareVersionNames("1.2", "1.2.0"))
        assertEquals(0, AppUpdateRepository.compareVersionNames("v1.2.3", "1.2.3"))
        assertEquals(0, AppUpdateRepository.compareVersionNames("1.0.0", "1.0.0"))
    }

    @Test
    fun `apk names are sanitized to a plain apk filename`() {
        assertEquals(
            "AI-Social-Media-1.2.3.apk",
            AppUpdateRepository.sanitizeApkName("AI-Social-Media-1.2.3.apk", "https://example.invalid/x")
        )
        assertEquals(
            "AI-Social-Media-update.apk",
            AppUpdateRepository.sanitizeApkName("../evil.sh", "https://example.invalid/x")
        )
        assertEquals(
            "AI-Social-Media-9.9.9.apk",
            AppUpdateRepository.sanitizeApkName("", "https://example.invalid/dl/AI-Social-Media-9.9.9.apk?token=1")
        )
    }
}
