package com.triage.player

import androidx.annotation.OptIn
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.media3.common.util.UnstableApi
import androidx.media3.ui.AspectRatioFrameLayout
import androidx.media3.ui.PlayerView

@OptIn(UnstableApi::class)
@Composable
fun VideoPaneCard(
    controller: PanePlayerController,
    isActive: Boolean,
    onSelectPane: () -> Unit,
    onLoadUrl: (String) -> Unit,
    modifier: Modifier = Modifier
) {
    val state by controller.state.collectAsState()
    val clipboard = LocalClipboardManager.current
    var urlInput by remember { mutableStateOf("") }

    Surface(
        modifier = modifier
            .fillMaxWidth()
            .clickable { onSelectPane() },
        shape = RoundedCornerShape(8.dp),
        color = Color(0xFF121214),
        border = BorderStroke(
            width = if (isActive) 2.dp else 1.dp,
            color = if (isActive) Color(0xFFFF3B30) else Color(0xFF2C2C2E)
        )
    ) {
        Column(modifier = Modifier.fillMaxSize()) {
            // Compact Top Strip: Pane #, Title, Resolution/Source, Quick Controls
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .background(Color(0xFF1C1C1E))
                    .padding(horizontal = 8.dp, vertical = 4.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(6.dp)
            ) {
                Text(
                    text = "P${state.paneIndex + 1}",
                    color = if (isActive) Color(0xFFFF3B30) else Color.LightGray,
                    fontWeight = FontWeight.Bold,
                    fontSize = 12.sp
                )

                Text(
                    text = state.stream?.title ?: "Empty Slot",
                    color = Color.White,
                    fontSize = 12.sp,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f)
                )

                state.stream?.let { stream ->
                    Text(
                        text = "${stream.resolutionLabel}·${stream.source.take(2)}",
                        color = Color(0xFF00E5FF),
                        fontSize = 11.sp
                    )
                }

                // Speed cycle pill (1x -> 2x -> 4x -> 8x -> 16x)
                HudPill(
                    label = "${formatSpeed(state.speed)}x",
                    onClick = {
                        onSelectPane()
                        val next = when {
                            state.speed < 1.5f -> 2.0f
                            state.speed < 3.0f -> 4.0f
                            state.speed < 6.0f -> 8.0f
                            state.speed < 12.0f -> 16.0f
                            else -> 1.0f
                        }
                        controller.setSpeed(next)
                    }
                )

                // Mute toggle
                HudPill(
                    label = if (state.isMuted) "MUTE" else "VOL",
                    highlight = state.isMuted,
                    onClick = {
                        onSelectPane()
                        controller.toggleMute()
                    }
                )

                // Jump to highest "Most Replayed" heatmap peak
                if (!state.stream?.heatmap.isNullOrEmpty()) {
                    HudPill(
                        label = "PEAK",
                        onClick = {
                            onSelectPane()
                            val peak = state.stream?.heatmap?.maxByOrNull { it.intensity }
                            if (peak != null) controller.seekTo(peak.startMs)
                        }
                    )
                }
            }

            // Main Video Viewport or Empty Paste Prompt
            Box(
                modifier = Modifier
                    .weight(1f)
                    .fillMaxWidth()
                    .background(Color.Black),
                contentAlignment = Alignment.Center
            ) {
                if (state.stream != null) {
                    AndroidView(
                        factory = { ctx ->
                            PlayerView(ctx).apply {
                                player = controller.player
                                useController = false
                                resizeMode = AspectRatioFrameLayout.RESIZE_MODE_FIT
                                setKeepContentOnPlayerReset(true)
                            }
                        },
                        update = { view ->
                            if (view.player !== controller.player) {
                                view.player = controller.player
                            }
                        },
                        modifier = Modifier
                            .fillMaxSize()
                            .clickable {
                                onSelectPane()
                                controller.togglePlayPause()
                            }
                    )

                    if (state.isLoading) {
                        CircularProgressIndicator(
                            modifier = Modifier.size(28.dp),
                            color = Color(0xFF00E5FF),
                            strokeWidth = 2.5.dp
                        )
                    }
                } else {
                    // Quick URL Input + Paste Button for empty pane
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 10.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(6.dp)
                    ) {
                        OutlinedTextField(
                            value = urlInput,
                            onValueChange = { urlInput = it },
                            placeholder = { Text("YouTube URL or ID", fontSize = 12.sp) },
                            singleLine = true,
                            textStyle = LocalTextStyle.current.copy(fontSize = 12.sp, color = Color.White),
                            modifier = Modifier.weight(1f)
                        )
                        Button(
                            onClick = {
                                val pasted = clipboard.getText()?.text.orEmpty()
                                val target = urlInput.ifBlank { pasted }
                                if (target.isNotBlank()) {
                                    urlInput = target
                                    onSelectPane()
                                    onLoadUrl(target)
                                }
                            },
                            contentPadding = PaddingValues(horizontal = 10.dp, vertical = 6.dp)
                        ) {
                            Text(if (urlInput.isBlank()) "Paste" else "Load", fontSize = 12.sp)
                        }
                    }
                }

                state.errorMessage?.let { err ->
                    Text(
                        text = "Error: $err",
                        color = Color(0xFFFF5252),
                        fontSize = 11.sp,
                        modifier = Modifier
                            .align(Alignment.BottomStart)
                            .background(Color.Black.copy(alpha = 0.75f))
                            .padding(horizontal = 6.dp, vertical = 2.dp)
                    )
                }
            }

            // Per-Pane Heatmap + Buffer Scrub Bar
            TriageTimelineBar(
                positionMs = state.positionMs,
                bufferedPositionMs = state.bufferedPositionMs,
                durationMs = state.durationMs,
                heatmap = state.stream?.heatmap.orEmpty(),
                isActivePane = isActive,
                onSeekTo = { ms ->
                    onSelectPane()
                    controller.seekTo(ms)
                },
                modifier = Modifier.padding(horizontal = 6.dp, vertical = 2.dp)
            )
        }
    }
}

@Composable
private fun HudPill(
    label: String,
    highlight: Boolean = false,
    onClick: () -> Unit
) {
    Surface(
        onClick = onClick,
        shape = RoundedCornerShape(4.dp),
        color = if (highlight) Color(0xFFFF3B30) else Color(0xFF2C2C2E)
    ) {
        Text(
            text = label,
            color = Color.White,
            fontSize = 10.sp,
            fontWeight = FontWeight.SemiBold,
            modifier = Modifier.padding(horizontal = 6.dp, vertical = 2.dp)
        )
    }
}

private fun formatSpeed(speed: Float): String =
    if (speed % 1.0f == 0f) speed.toInt().toString() else String.format("%.2f", speed)
