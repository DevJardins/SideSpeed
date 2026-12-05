package io.github.devjardins.sidespeed.ui.about

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.tv.material3.Text
import io.github.devjardins.sidespeed.R
import io.github.devjardins.sidespeed.ui.text.UiText
import io.github.devjardins.sidespeed.ui.text.resolve
import io.github.devjardins.sidespeed.ui.text.uiText
import io.github.devjardins.sidespeed.ui.theme.SsColors
import io.github.devjardins.sidespeed.ui.theme.SsType

private val SHARE_HOST = UiText.Ltr("api.sidespeed.app")
private val RESULTS_SITE = UiText.Ltr("sidespeed.app/results")

/**
 * Shared opt-in disclosure for daily launch sharing: short why, what is sent as
 * bullets, what is not, where results appear. Used on About and the first-open ask.
 */
@Composable
fun LaunchShareDisclosure(
    modifier: Modifier = Modifier,
    style: TextStyle = SsType.Caption,
    emphasizeWhy: Boolean = false,
    showChangeInAbout: Boolean = false,
) {
    Column(modifier, verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Text(
            stringResource(R.string.launch_share_why),
            style = if (emphasizeWhy) style.copy(fontWeight = FontWeight.Bold) else style,
            color = if (emphasizeWhy) SsColors.TextPrimary else SsColors.TextBody,
        )
        Text(
            uiText(R.string.launch_share_sends_to, SHARE_HOST).resolve(),
            style = style,
            color = SsColors.TextBody,
        )
        for (line in listOf(
            R.string.launch_share_send_tv,
            R.string.launch_share_send_app,
            R.string.launch_share_send_id,
        )) {
            Text(
                stringResource(R.string.launch_share_bullet, stringResource(line)),
                style = style,
                color = SsColors.TextBody,
            )
        }
        Text(stringResource(R.string.launch_share_not_sent), style = style, color = SsColors.TextBody)
        Text(
            uiText(R.string.launch_share_results, RESULTS_SITE).resolve(),
            style = style,
            color = SsColors.TextBody,
        )
        Text(stringResource(R.string.launch_share_ip), style = style, color = SsColors.TextBody)
        if (showChangeInAbout) {
            Text(stringResource(R.string.launch_share_change_about), style = style, color = SsColors.TextBody)
        }
    }
}
