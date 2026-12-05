package io.github.devjardins.sidespeed.companion.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import io.github.devjardins.sidespeed.theme.SsButtonStyle
import io.github.devjardins.sidespeed.theme.SsSignalTone
import org.jetbrains.skia.EncodedImageFormat
import java.io.File
import kotlin.math.min
import kotlin.test.Test
import kotlin.test.assertTrue

class DesignSystemPreviewTest {
    private fun renderPreview(filename: String, direction: LayoutDirection) {
        val scene = androidx.compose.ui.ImageComposeScene(
            width = 960,
            height = 820,
            density = Density(1f),
        ) {
            CompositionLocalProvider(LocalLayoutDirection provides direction) {
                SideSpeedCompanionTheme {
                    Box(
                        Modifier
                            .fillMaxSize()
                            .background(Ss.background)
                            .drawBehind {
                                val minDim = min(size.width, size.height)
                                drawRect(
                                    brush = Brush.radialGradient(
                                        colors = listOf(Ss.ambientEmerald, Color.Transparent),
                                        center = Offset(size.width * 0.22f, size.height * 0.14f),
                                        radius = minDim * 0.85f,
                                    ),
                                )
                                drawRect(
                                    brush = Brush.radialGradient(
                                        colors = listOf(Ss.ambientCyan, Color.Transparent),
                                        center = Offset(size.width * 0.84f, size.height * 0.86f),
                                        radius = minDim * 0.8f,
                                    ),
                                )
                            }
                            .padding(24.dp),
                    ) {
                        Column(verticalArrangement = Arrangement.spacedBy(18.dp)) {
                            // Brand lockup + vector mark + pill badges
                            Row(
                                Modifier.fillMaxWidth(),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(14.dp),
                            ) {
                                SsLogoMark(44.dp)
                                Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                                    SsText("SIDESPEED REVISION 5", Ss.eyebrow.copy(color = Ss.accent))
                                    SsText("Obsidian & Emerald Design System", Ss.display)
                                }
                                SsSignalBadge("Lightning 2026", SsSignalTone.GREEN, icon = SsIconKind.BOLT)
                                SsSignalBadge("Tailnet", SsSignalTone.CYAN, icon = SsIconKind.TAILNET)
                            }

                            // 5 Button hierarchy styles
                            SsCard {
                                SsText("BUTTON HIERARCHY", Ss.eyebrow)
                                Row(
                                    Modifier.fillMaxWidth(),
                                    horizontalArrangement = Arrangement.spacedBy(10.dp),
                                    verticalAlignment = Alignment.CenterVertically,
                                ) {
                                    SsButton("Primary", onClick = {}, style = SsButtonStyle.PRIMARY)
                                    SsButton("Secondary", onClick = {}, style = SsButtonStyle.SECONDARY)
                                    SsButton("Selected", onClick = {}, selected = true)
                                    SsButton("Subtle", onClick = {}, style = SsButtonStyle.SUBTLE)
                                    SsButton("Danger", onClick = {}, style = SsButtonStyle.DANGER)
                                    SsButton("Ghost", onClick = {}, style = SsButtonStyle.GHOST)
                                }
                            }

                            // Uniform perimeter signal cards (no thick left edge)
                            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                                SsText("UNIFORM SIGNAL BORDERS & CONTEXTUAL ICONS", Ss.eyebrow)
                                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                                    SsSignalCard(
                                        tone = SsSignalTone.GREEN,
                                        title = "Living Room TV",
                                        subtitle = "Connected on Trusted Network (192.168.5.50)",
                                        badgeLabel = "Safe / Live",
                                        icon = SsIconKind.CHECK_CIRCLE,
                                        modifier = Modifier.weight(1f),
                                    )
                                    SsSignalCard(
                                        tone = SsSignalTone.CYAN,
                                        title = "Bedroom TV",
                                        subtitle = "Reachable over Tailscale mesh relay",
                                        badgeLabel = "Tailnet",
                                        icon = SsIconKind.TAILNET,
                                        modifier = Modifier.weight(1f),
                                    )
                                }
                                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                                    SsSignalCard(
                                        tone = SsSignalTone.AMBER,
                                        title = "Ambient Mode Extras",
                                        subtitle = "Caution: used by default screensaver services",
                                        badgeLabel = "Caution",
                                        icon = SsIconKind.WARNING,
                                        modifier = Modifier.weight(1f),
                                    )
                                    SsSignalCard(
                                        tone = SsSignalTone.ORANGE,
                                        title = "Guest Network TV",
                                        subtitle = "Waiting to trust this network before connecting",
                                        badgeLabel = "Trust needed",
                                        icon = SsIconKind.LOCK,
                                        modifier = Modifier.weight(1f),
                                    )
                                }
                                SsSignalCard(
                                    tone = SsSignalTone.RED,
                                    title = "System WebView & Core Services",
                                    subtitle = "Warning: protected core package; turning off may break apps",
                                    badgeLabel = "Protected",
                                    icon = SsIconKind.SHIELD_ALERT,
                                )
                            }

                            // Metrics + speed comparison + segmented + switches
                            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(14.dp)) {
                                SsCard(Modifier.weight(1f)) {
                                    SsText("LAUNCH SPEED & CAPACITY", Ss.eyebrow)
                                    SsSpeedComparison(
                                        beforeLabel = "Before compiling",
                                        beforeValue = "1,420 ms",
                                        beforeFraction = 0.88f,
                                        afterLabel = "After speed profile",
                                        afterValue = "890 ms",
                                        afterFraction = 0.55f,
                                        tone = SsSignalTone.GREEN,
                                    )
                                    SsText("Free storage (18.4 GB / 32.0 GB)", Ss.caption.tabular())
                                    SsMeterBar(fraction = 0.58f, tone = SsSignalTone.CYAN)
                                }

                                SsCard(Modifier.weight(1f)) {
                                    SsText("FILTERS & CONTROLS", Ss.eyebrow)
                                    SsSegmented(listOf("All", "Turned off"), selectedIndex = 0, onSelect = {})
                                    SsSwitchRow("Keep optimized automatically", checked = true, onChange = {})
                                    SsCheckRow("Apply on next idle", checked = true, onChange = {})
                                    Row(
                                        verticalAlignment = Alignment.CenterVertically,
                                        horizontalArrangement = Arrangement.spacedBy(10.dp),
                                    ) {
                                        SsCheckBox(checked = true, onCheckedChange = {})
                                        SsCheckBox(checked = false, onCheckedChange = {})
                                        SsStatusDot(StatusKind.GOOD, pulsing = false)
                                        SsSpinner(size = 18.dp)
                                        SsIcon(SsIconKind.TOOLS, tint = Ss.textSecondary, size = 18.dp)
                                        SsIcon(SsIconKind.SETTINGS, tint = Ss.textSecondary, size = 18.dp)
                                        SsIcon(SsIconKind.INSTALL, tint = Ss.accent, size = 18.dp)
                                        SsIcon(SsIconKind.TV, tint = Ss.cyan, size = 18.dp)
                                    }
                                }
                            }
                        }
                    }
                }
            }
        }
        try {
            val png = scene.render().encodeToData(EncodedImageFormat.PNG)!!.bytes
            val out = File(System.getProperty("sidespeed.previewDir") ?: "build/previews", filename)
            out.parentFile.mkdirs()
            out.writeBytes(png)
            assertTrue(out.length() > 0, "preview written to ${out.path}")
        } finally {
            scene.close()
        }
    }

    @Test
    fun renderDesignSystemLtrAndRtl() {
        renderPreview("design-system-ltr.png", LayoutDirection.Ltr)
        renderPreview("design-system-rtl.png", LayoutDirection.Rtl)
    }
}
