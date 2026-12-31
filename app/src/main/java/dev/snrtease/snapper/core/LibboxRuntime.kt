package dev.snrtease.snapper.core

import android.content.Context
import io.nekohasekai.libbox.Libbox
import io.nekohasekai.libbox.SetupOptions
import java.io.File
import java.util.concurrent.atomic.AtomicBoolean

/**
 * Ensures [Libbox.setup] is invoked exactly once per process using private app storage.
 */
object LibboxRuntime {
    private val initialized = AtomicBoolean(false)

    fun ensureSetup(context: Context) {
        if (initialized.get()) return
        synchronized(this) {
            if (initialized.get()) return
            val appContext = context.applicationContext
            val baseDir = File(appContext.filesDir, "libbox").apply { mkdirs() }
            val tempDir = File(appContext.cacheDir, "libbox").apply { mkdirs() }
            val options = SetupOptions().apply {
                basePath = baseDir.absolutePath
                workingPath = baseDir.absolutePath
                tempPath = tempDir.absolutePath
                fixAndroidStack = true
                commandServerListenPort = 0
                logMaxLines = DEFAULT_LOG_MAX_LINES
                debug = false
                crashReportSource = "Snapper"
            }
            Libbox.setup(options)
            initialized.set(true)
        }
    }

    private const val DEFAULT_LOG_MAX_LINES = 200L
}
