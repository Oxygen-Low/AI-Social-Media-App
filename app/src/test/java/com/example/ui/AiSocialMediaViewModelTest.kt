package com.example.ui

import android.app.Application
import androidx.test.core.app.ApplicationProvider
import com.example.data.local.DatabaseSnapshots
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.setMain
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.io.File
import java.util.concurrent.CopyOnWriteArrayList

/**
 * Regression test for the cold-start crash introduced by "add backup menu"
 * (17d5050): the ViewModel's init block collects `internalBackupsRevision`,
 * whose collector calls `refreshInternalBackupInfo()`. On a device,
 * `viewModelScope` is Dispatchers.Main.immediate, so that launch runs inline
 * during construction and StateFlow emits its current value synchronously —
 * before properties declared after init are assigned. `_internalBackups`
 * was declared ~400 lines below init, so the first emission dereferenced
 * null and crashed every launch.
 *
 * A plain Robolectric construction does NOT reproduce this (the paused
 * main looper merely queues the launch), so Main is replaced with an
 * unconfined dispatcher: coroutines then also run inline until their first
 * suspension, matching Main.immediate's on-device behaviour.
 */
@OptIn(ExperimentalCoroutinesApi::class)
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class AiSocialMediaViewModelTest {

    private val uncaught = CopyOnWriteArrayList<Throwable>()
    private var previousHandler: Thread.UncaughtExceptionHandler? = null

    @Before
    fun setUp() {
        Dispatchers.setMain(UnconfinedTestDispatcher())
        previousHandler = Thread.getDefaultUncaughtExceptionHandler()
        Thread.setDefaultUncaughtExceptionHandler { _, e -> uncaught.add(e) }
    }

    @After
    fun tearDown() {
        previousHandler?.let { Thread.setDefaultUncaughtExceptionHandler(it) }
        Dispatchers.resetMain()
    }

    @Test
    fun constructingViewModelDoesNotCrashAndPublishesBackups() {
        val app = ApplicationProvider.getApplicationContext<Application>()

        // One pre-existing on-device backup, so the init-time refresh has
        // something to publish (listInternalBackups only stats files).
        val backupsDir = DatabaseSnapshots.backupDir(app)
        backupsDir.listFiles()?.forEach { it.delete() }
        val seeded = File(backupsDir, "backup-manual-20261215-120000-000.zip")
            .apply { writeBytes(byteArrayOf(1, 2, 3)) }

        val viewModel = try {
            AiSocialMediaViewModel(app)
        } catch (e: Throwable) {
            fail("ViewModel construction threw: $e")
            throw e
        }

        if (uncaught.isNotEmpty()) {
            uncaught.forEach { it.printStackTrace() }
            fail("ViewModel construction raised uncaught: ${uncaught.first()}")
        }

        assertEquals(1, viewModel.internalBackups.value.size)
        assertEquals(seeded, viewModel.internalBackups.value.single().file)
        assertEquals("manual", viewModel.internalBackups.value.single().reason)
        assertEquals(seeded, viewModel.internalBackupInfo.value?.file)
        assertTrue(viewModel.backupStatusMessage.value == null)
        // Nothing is generating at startup, so no wake lock / screen-on flag
        // should be held (isGenerating drives both).
        assertFalse(viewModel.isGenerating.value)
    }
}
