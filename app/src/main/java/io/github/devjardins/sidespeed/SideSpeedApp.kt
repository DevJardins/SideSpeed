package io.github.devjardins.sidespeed

import android.app.Application
import android.content.Context
import io.github.devjardins.sidespeed.l10n.AppLanguage
import kotlinx.coroutines.launch
import org.conscrypt.Conscrypt
import java.security.Security

class SideSpeedApp : Application() {
    lateinit var container: AppContainer
        private set

    override fun attachBaseContext(base: Context) = super.attachBaseContext(AppLanguage.wrap(base))

    override fun onCreate() {
        super.onCreate()
        Security.insertProviderAt(Conscrypt.newProvider(), 1)
        container = AppContainer(this)
        registerActivityLifecycleCallbacks(container.onScreen)
        container.appScope.launch { container.rebootRecoveryController.retryPendingRevokes() }
        // A killed update (or a crash mid-download) leaves files behind; never install those.
        container.appScope.launch { container.selfUpdater.clearStaleFiles() }
        // Starts the 15-minute launch-time poll: through the helper, or the app itself when it is down.
        container.launchPoller
        // Sends launch-time summaries at most once a day, when sharing is on.
        container.startLaunchUploads()
        // Schedules the daily source check while at least one source exists.
        container.startSourceJobScheduling()
    }
}
