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
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.util.concurrent.TimeUnit

/** One active execution, accessed on the JobService callback thread. */
internal class SourceCheckRuns {
    private var active: Job? = null

    fun start(job: Job) {
        val previous = active
        active = job
        previous?.cancel()
    }

    fun stop() {
        val previous = active
        active = null
        previous?.cancel()
    }

    fun finish(job: Job): Boolean {
        if (active !== job) return false
        active = null
        return true
    }
}

/**
 * Daily source check: rechecks due sources, then notifies once per new update version.
 * Scheduled only while at least one source exists.
 */
class SourceCheckJob : JobService() {
    private val scope = CoroutineScope(
        SupervisorJob() + Dispatchers.Main.immediate + CoroutineExceptionHandler { _, _ -> },
    )
    private val running = SourceCheckRuns()

    override fun onStartJob(params: JobParameters): Boolean {
        val container = (application as SideSpeedApp).container
        val job = scope.launch(start = CoroutineStart.LAZY) {
            val self = checkNotNull(coroutineContext[Job])
            try {
                withContext(Dispatchers.Default) { container.sourceUpdatesRunner.runDaily() }
            } finally {
                if (running.finish(self)) jobFinished(params, false)
            }
        }
        running.start(job)
        job.start()
        return true
    }

    override fun onStopJob(params: JobParameters): Boolean {
        running.stop()
        return false
    }

    override fun onDestroy() {
        running.stop()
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
