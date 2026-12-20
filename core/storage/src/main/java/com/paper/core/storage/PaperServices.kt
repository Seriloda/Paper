package com.paper.core.storage

import android.content.Context
import androidx.work.CoroutineWorker
import androidx.work.ExistingPeriodicWorkPolicy
import androidx.work.PeriodicWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.WorkerParameters
import com.paper.core.database.PaperDatabase
import java.io.File
import java.util.concurrent.TimeUnit

/**
 * Minimal service locator (manual DI). Created once in Application.onCreate; ViewModels pull
 * their dependencies from here so feature modules stay decoupled from the app module.
 */
class PaperServices private constructor(val context: Context) {
    val db: PaperDatabase = PaperDatabase.create(context)
    val settings = SettingsRepository(context)
    val files = FileRepository(context, db)
    val external = ExternalFileManager(context, db)

    /** Crash-recovery drafts for editors (never inside the user's folders). */
    val draftsDir: File get() = File(context.filesDir, "drafts").apply { mkdirs() }

    /** Scratch space for conversions / temp renders; cleaned on start. */
    val tempDir: File get() = File(context.cacheDir, "work").apply { mkdirs() }

    companion object {
        @Volatile private var instance: PaperServices? = null
        fun init(context: Context): PaperServices = instance ?: synchronized(this) {
            instance ?: PaperServices(context.applicationContext).also { instance = it }
        }
        fun get(): PaperServices = instance ?: error("PaperServices not initialised")
    }
}

/** Purges recycle-bin entries older than 30 days and stale temp files. Runs locally only. */
class MaintenanceWorker(ctx: Context, params: WorkerParameters) : CoroutineWorker(ctx, params) {
    override suspend fun doWork(): Result {
        val s = PaperServices.init(applicationContext)
        runCatching { s.files.purgeTrashOlderThan(30) }
        runCatching { s.external.cleanup() }
        runCatching {
            val cutoff = System.currentTimeMillis() - 86_400_000L
            s.tempDir.listFiles()?.filter { it.lastModified() < cutoff }?.forEach { it.deleteRecursively() }
        }
        return Result.success()
    }

    companion object {
        fun schedule(context: Context) {
            WorkManager.getInstance(context).enqueueUniquePeriodicWork(
                "paper-maintenance", ExistingPeriodicWorkPolicy.KEEP,
                PeriodicWorkRequestBuilder<MaintenanceWorker>(1, TimeUnit.DAYS).build(),
            )
        }
    }
}
