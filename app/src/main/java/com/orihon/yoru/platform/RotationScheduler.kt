package com.orihon.yoru.platform

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import androidx.work.BackoffPolicy
import androidx.work.CoroutineWorker
import androidx.work.ExistingWorkPolicy
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.WorkerParameters
import com.orihon.yoru.YoruApplication
import com.orihon.yoru.core.nextLocalMidnight
import java.io.IOException
import java.time.Duration
import java.time.ZonedDateTime
import java.util.concurrent.TimeUnit
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.launch

/** Persistent, inexact background work. Doze/OEM restrictions may delay the requested change. */
object RotationScheduler {
    private const val WORK = "yoru.daily.rotation"

    /** Application startup must not replace/cancel the worker that started this process. */
    fun ensureScheduled(context: Context, enabled: Boolean) {
        val manager = WorkManager.getInstance(context)
        if (!enabled) manager.cancelUniqueWork(WORK)
        else manager.enqueueUniqueWork(WORK, ExistingWorkPolicy.KEEP, request(true))
    }

    fun reschedule(context: Context, enabled: Boolean, immediate: Boolean = false) {
        val manager = WorkManager.getInstance(context)
        if (!enabled) manager.cancelUniqueWork(WORK)
        else manager.enqueueUniqueWork(WORK, ExistingWorkPolicy.REPLACE, request(immediate))
    }

    internal fun enqueueNext(context: Context) {
        WorkManager.getInstance(context).enqueueUniqueWork(WORK, ExistingWorkPolicy.APPEND_OR_REPLACE, request(false))
    }

    private fun request(immediate: Boolean) = OneTimeWorkRequestBuilder<RotationWorker>()
        .setInitialDelay(if (immediate) 0L else delayUntilMidnight(), TimeUnit.MILLISECONDS)
        .setBackoffCriteria(BackoffPolicy.EXPONENTIAL, 1, TimeUnit.MINUTES)
        .build()

    private fun delayUntilMidnight(): Long {
        val now = ZonedDateTime.now()
        return Duration.between(now.toInstant(), nextLocalMidnight(now).toInstant()).toMillis().coerceAtLeast(1L)
    }
}

class RotationWorker(context: Context, params: WorkerParameters) : CoroutineWorker(context, params) {
    override suspend fun doWork(): Result {
        val repository = (applicationContext as YoruApplication).repository
        val outcome = repository.runAutomaticRotation()
        currentCoroutineContext().ensureActive()
        // Retry a transient read failure twice. Missing content/permission failures are visible
        // in the app and checked on the next date, not retried in a battery-draining loop.
        if (outcome.exceptionOrNull() is IOException && runAttemptCount < 2 && repository.schedulingRequired()) {
            return Result.retry()
        }
        if (repository.schedulingRequired()) RotationScheduler.enqueueNext(applicationContext)
        return Result.success()
    }
}

/** Reconciles the current date after reboot, update, manual clock changes and timezone travel. */
class RotationReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        if (intent.action !in setOf(Intent.ACTION_BOOT_COMPLETED, Intent.ACTION_MY_PACKAGE_REPLACED,
                Intent.ACTION_TIME_CHANGED, Intent.ACTION_TIMEZONE_CHANGED, Intent.ACTION_DATE_CHANGED)) return
        val pending = goAsync()
        scope.launch {
            try {
                val repository = (context.applicationContext as YoruApplication).repository
                repository.refresh()
                RotationScheduler.reschedule(context.applicationContext, repository.schedulingRequired(), immediate = true)
                YoruWallpaperService.refresh(context)
            } finally {
                pending.finish()
            }
        }
    }

    companion object {
        private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    }
}
