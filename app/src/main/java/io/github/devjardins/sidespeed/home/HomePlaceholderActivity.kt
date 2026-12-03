package io.github.devjardins.sidespeed.home

import android.content.Context
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.BackHandler
import androidx.activity.compose.setContent
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.tv.material3.Text
import io.github.devjardins.sidespeed.R
import io.github.devjardins.sidespeed.SideSpeedApp
import io.github.devjardins.sidespeed.l10n.AppLanguage
import io.github.devjardins.sidespeed.ui.home.exitToSystemHome
import io.github.devjardins.sidespeed.ui.home.homeExitIntent
import io.github.devjardins.sidespeed.ui.text.resolve
import io.github.devjardins.sidespeed.ui.theme.SideSpeedTheme
import io.github.devjardins.sidespeed.ui.theme.SsButton
import io.github.devjardins.sidespeed.ui.theme.SsCard
import io.github.devjardins.sidespeed.ui.theme.SsColors
import io.github.devjardins.sidespeed.ui.theme.SsScreen
import io.github.devjardins.sidespeed.ui.theme.SsSpinner
import io.github.devjardins.sidespeed.ui.theme.SsType
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/**
 * Temporary Home placeholder activity enabled only while Try speed compiles the current home
 * screen app. Always shows a single safeguard button to cancel/restore and return to the real
 * Home; Back does nothing because this activity is Home.
 */
class HomePlaceholderActivity : ComponentActivity() {
    override fun attachBaseContext(base: Context) = super.attachBaseContext(AppLanguage.wrap(base))

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val container = (application as SideSpeedApp).container
        setContent {
            SideSpeedTheme {
                val measuring by container.homeCompileRunner.measuring.collectAsState()
                val progress by container.homeCompileRunner.progress.collectAsState()
                var reverting by remember { mutableStateOf(false) }
                var failed by remember { mutableStateOf(false) }
                val revertFocus = remember { FocusRequester() }
                val scope = rememberCoroutineScope()

                fun runRevert(fromUser: Boolean) {
                    if (reverting) return
                    reverting = true
                    failed = false
                    scope.launch {
                        val ok = withContext(Dispatchers.IO) {
                            container.homeCompileRunner.revertNow()
                        }
                        if (ok) {
                            val inForeground = fromUser || lifecycle.currentState.isAtLeast(Lifecycle.State.RESUMED)
                            if (inForeground) {
                                exitToSystemHome({ startActivity(homeExitIntent()) }, ::finish)
                            } else {
                                finish()
                            }
                        } else {
                            reverting = false
                            failed = true
                            runCatching { revertFocus.requestFocus() }
                        }
                    }
                }

                LaunchedEffect(Unit) {
                    runCatching { revertFocus.requestFocus() }
                }

                // If the run ends naturally while this screen is up (or this opens after a crash
                // with no run active), restore and hand control back to the real Home.
                LaunchedEffect(measuring) {
                    if (measuring == null && !reverting) {
                        runRevert(fromUser = false)
                    }
                }

                // Back does nothing: this activity is Home, so the button is the only way out.
                BackHandler(enabled = true) {}

                SsScreen {
                    SsCard(
                        modifier = Modifier
                            .align(Alignment.Center)
                            .widthIn(max = 560.dp)
                            .fillMaxWidth(),
                    ) {
                        Column(
                            modifier = Modifier.padding(28.dp),
                            verticalArrangement = Arrangement.spacedBy(12.dp),
                        ) {
                            Text(
                                stringResource(R.string.home_placeholder_title),
                                style = SsType.Title,
                                color = SsColors.TextPrimary,
                            )
                            Text(
                                stringResource(R.string.home_placeholder_body),
                                style = SsType.Body,
                                color = SsColors.TextBody,
                            )
                            // The same step line the Compile screen shows while Try speed runs.
                            val step = measuring?.let { progress[it]?.busy }
                            if (step != null && !reverting) {
                                Row(
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(12.dp),
                                ) {
                                    SsSpinner(20.dp)
                                    Text(step.resolve(), style = SsType.Body, color = SsColors.TextBody)
                                }
                            }
                            SsButton(
                                stringResource(R.string.home_placeholder_revert),
                                onClick = { runRevert(fromUser = true) },
                                modifier = Modifier
                                    .padding(top = 4.dp)
                                    .focusRequester(revertFocus),
                            )
                            if (reverting) {
                                Row(
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(12.dp),
                                ) {
                                    SsSpinner(20.dp)
                                    Text(
                                        stringResource(R.string.compile_home_busy_restoring),
                                        style = SsType.Body,
                                        color = SsColors.TextBody,
                                    )
                                }
                            }
                            if (failed) {
                                Text(
                                    stringResource(R.string.home_placeholder_failed),
                                    style = SsType.Body,
                                    color = SsColors.DangerCardText,
                                )
                            }
                        }
                    }
                }
            }
        }
    }
}
