package io.github.devjardins.sidespeed.maintenance

import android.app.job.JobInfo
import android.app.job.JobParameters
import android.app.job.JobScheduler
import android.app.job.JobService
import android.content.ComponentName
import android.content.Context
import io.github.devjardins.sidespeed.SideSpeedApp
import kotlinx.coroutines.CoroutineExceptionHandler
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.TimeUnit

/**
 * Daily source check: rechecks due sources, then notifies once per new update version.
 * Scheduled only while at least one source exists.
 */
class SourceCheckJob : JobService() {
    private val scope = CoroutineScope(
        SupervisorJob() + Dispatchers.Default + CoroutineExceptionHandler { _, _ -> },
    )
    private val running = ConcurrentHashMap<Int, Job>()

    override fun onStartJob(params: JobParameters): Boolean {
        val container = (application as SideSpeedApp).container
        val job = scope.launch {
            try {
                container.sourceUpdatesRunner.runDaily()
            } finally {
                running.remove(params.jobId)
                jobFinished(params, false)
            }
        }
        running.put(params.jobId, job)?.cancel()
        return true
    }

    override fun onStopJob(params: JobParameters): Boolean {
        running.remove(params.jobId)?.cancel()
        return false
    }

    override fun onDestroy() {
        scope.cancel()
        super.onDestroy()
    }

    companion object {
        // 4103 is RemoteCompileJob's; this is the next free id in the range.
        const val JOB_ID_SOURCES = 4104

        fun ensureScheduled(context: Context) {
            val scheduler = context.getSystemService(JobScheduler::class.java) ?: return
            if (scheduler.getPendingJob(JOB_ID_SOURCES) != null) return
            val info = JobInfo.Builder(JOB_ID_SOURCES, ComponentName(context, SourceCheckJob::class.java))
                .setPeriodic(TimeUnit.HOURS.toMillis(24), TimeUnit.HOURS.toMillis(6))
                .setRequiredNetworkType(JobInfo.NETWORK_TYPE_ANY)
                .setPersisted(true)
                .build()
            scheduler.schedule(info)
        }

        fun cancel(context: Context) {
            context.getSystemService(JobScheduler::class.java)?.cancel(JOB_ID_SOURCES)
        }
    }
}
