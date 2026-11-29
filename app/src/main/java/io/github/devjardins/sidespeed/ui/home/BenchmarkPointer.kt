package io.github.devjardins.sidespeed.ui.home

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.tv.material3.Text
import io.github.devjardins.sidespeed.R
import io.github.devjardins.sidespeed.maintenance.JobRecord
import io.github.devjardins.sidespeed.tools.LaunchResult
import io.github.devjardins.sidespeed.ui.theme.SsButton
import io.github.devjardins.sidespeed.ui.theme.SsCard
import io.github.devjardins.sidespeed.ui.theme.SsColors
import io.github.devjardins.sidespeed.ui.theme.SsType

/**
 * Shows once ever, after a bulk run with no measured launch yet. Neither
 * button takes initial focus: the Home tiles keep it.
 */
fun shouldShowBenchmarkPointer(
    history: List<JobRecord>,
    results: Map<String, LaunchResult>,
    done: Boolean,
): Boolean = !done && history.any { it.success } && results.values.none { it.benchmarkMode != null }

@Composable
fun BenchmarkPointer(
    onOpenMyApps: () -> Unit,
    onDismiss: () -> Unit,
    modifier: Modifier = Modifier,
) {
    SsCard(modifier.fillMaxWidth()) {
        Column(Modifier.padding(horizontal = 20.dp, vertical = 16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Text(
                stringResource(R.string.home_benchmark_pointer),
                style = SsType.Body,
                color = SsColors.TextBody,
            )
            Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                SsButton(stringResource(R.string.home_benchmark_pointer_open), onClick = onOpenMyApps)
                SsButton(stringResource(R.string.home_benchmark_pointer_dismiss), onClick = onDismiss)
            }
        }
    }
}
