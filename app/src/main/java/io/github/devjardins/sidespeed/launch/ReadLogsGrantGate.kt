package io.github.devjardins.sidespeed.launch

import android.app.Activity
import android.app.Application
import android.os.Bundle
import java.util.concurrent.atomic.AtomicInteger

/**
 * Granting READ_LOGS changes SideSpeed's groups, and Android then kills the app at once.
 * On screen that drops the person into whatever app was behind SideSpeed, and during a
 * launch sequence or remote job it cuts the run short. So the grant waits until none is true.
 */
internal fun mayGrantReadLogs(
    activitiesOnScreen: Int,
    measuring: String?,
    remoteRunning: Boolean = false,
): Boolean = activitiesOnScreen <= 0 && measuring == null && !remoteRunning

/** Counts SideSpeed's started activities (the placeholder home screen included). */
class OnScreenTracker : Application.ActivityLifecycleCallbacks {
    private val started = AtomicInteger()

    val count: Int get() = started.get()

    override fun onActivityStarted(activity: Activity) {
        started.incrementAndGet()
    }

    override fun onActivityStopped(activity: Activity) {
        started.updateAndGet { maxOf(0, it - 1) }
    }

    override fun onActivityCreated(activity: Activity, savedInstanceState: Bundle?) {}
    override fun onActivityResumed(activity: Activity) {}
    override fun onActivityPaused(activity: Activity) {}
    override fun onActivitySaveInstanceState(activity: Activity, outState: Bundle) {}
    override fun onActivityDestroyed(activity: Activity) {}
}
