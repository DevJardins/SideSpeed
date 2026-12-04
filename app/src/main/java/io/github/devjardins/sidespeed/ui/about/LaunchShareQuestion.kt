package io.github.devjardins.sidespeed.ui.about

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.tv.material3.Text
import io.github.devjardins.sidespeed.R
import io.github.devjardins.sidespeed.ui.text.UiText
import io.github.devjardins.sidespeed.ui.text.resolve
import io.github.devjardins.sidespeed.ui.text.uiText
import io.github.devjardins.sidespeed.ui.theme.SsButton
import io.github.devjardins.sidespeed.ui.theme.SsCard
import io.github.devjardins.sidespeed.ui.theme.SsColors
import io.github.devjardins.sidespeed.ui.theme.SsScreen
import io.github.devjardins.sidespeed.ui.theme.SsType

/** First-open question asking whether to share launch times. Nothing is sent until the answer is Share. */
@Composable
fun LaunchShareQuestion(
    onShare: () -> Unit,
    onDontShare: () -> Unit,
) {
    BackHandler(onBack = onDontShare)
    val shareFocus = remember { FocusRequester() }
    LaunchedEffect(Unit) { runCatching { shareFocus.requestFocus() } }
    SsScreen {
        Column(verticalArrangement = Arrangement.spacedBy(20.dp)) {
            Text(
                stringResource(R.string.launch_share_ask_title),
                style = SsType.Headline,
                color = SsColors.TextPrimary,
            )
            SsCard(Modifier.fillMaxWidth()) {
                Column(
                    modifier = Modifier.padding(24.dp),
                    verticalArrangement = Arrangement.spacedBy(12.dp),
                ) {
                    Text(
                        stringResource(R.string.launch_share_ask_lead),
                        style = SsType.Body,
                        fontWeight = FontWeight.Bold,
                        color = SsColors.TextPrimary,
                    )
                    Text(
                        uiText(R.string.launch_share_ask_body_site, UiText.Ltr("api.sidespeed.app"), UiText.Ltr("sidespeed.app/results")).resolve(),
                        style = SsType.Body,
                        color = SsColors.TextBody,
                    )
                }
            }
            Row(horizontalArrangement = Arrangement.spacedBy(16.dp)) {
                SsButton(
                    label = stringResource(R.string.launch_share_ask_yes),
                    onClick = onShare,
                    modifier = Modifier.focusRequester(shareFocus),
                )
                SsButton(
                    label = stringResource(R.string.launch_share_ask_no),
                    onClick = onDontShare,
                )
            }
        }
    }
}
