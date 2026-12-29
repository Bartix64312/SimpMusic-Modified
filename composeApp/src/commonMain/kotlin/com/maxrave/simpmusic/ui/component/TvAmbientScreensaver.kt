package com.maxrave.simpmusic.ui.component

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.focusable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.blur
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import coil3.compose.AsyncImage
import com.maxrave.domain.mediaservice.handler.LockScreenLyricsBridge
import com.maxrave.simpmusic.ui.theme.LocalTvFocusColor
import kotlinx.coroutines.delay
import kotlinx.datetime.TimeZone
import kotlinx.datetime.toLocalDateTime
import kotlin.math.cos
import kotlin.math.roundToInt
import kotlin.math.sin
import kotlin.time.Clock
import kotlin.time.ExperimentalTime

const val TV_SCREENSAVER_PREF_KEY = "tv_ambient_screensaver_enabled"

/**
 * Fullscreen OLED-safe ambient Now Playing screensaver for Android TV.
 * Displays clock, large cover art, title/artist, active synced lyric line, and a thin progress
 * bar with gentle pixel-shift drift to prevent burn-in. Any key press or tap dismisses it.
 */
@OptIn(ExperimentalTime::class)
@Composable
fun TvAmbientScreensaver(
    visible: Boolean,
    title: String,
    artist: String,
    thumbnailUrl: String?,
    positionMs: Long,
    durationMs: Long,
    onDismiss: () -> Unit,
) {
    val focusRequester = remember { FocusRequester() }
    val accent = LocalTvFocusColor.current
    var tick by remember { mutableLongStateOf(0L) }
    var clockText by remember { mutableStateOf("") }
    val activeLyric = LockScreenLyricsBridge.current.value?.line.orEmpty()

    LaunchedEffect(visible) {
        if (!visible) return@LaunchedEffect
        runCatching { focusRequester.requestFocus() }
        while (true) {
            val now = Clock.System.now().toLocalDateTime(TimeZone.currentSystemDefault())
            clockText = "${now.hour.toString().padStart(2, '0')}:${now.minute.toString().padStart(2, '0')}"
            tick++
            delay(1_000L)
        }
    }

    AnimatedVisibility(
        visible = visible,
        enter = fadeIn(),
        exit = fadeOut(),
    ) {
        // Gentle pixel-shift (±14px X, ±10px Y over ~120s cycle) for OLED safety.
        val angle = (tick % 120L) * (2.0 * kotlin.math.PI / 120.0)
        val driftX = (sin(angle) * 14.0).roundToInt()
        val driftY = (cos(angle) * 10.0).roundToInt()

        Box(
            modifier =
                Modifier
                    .fillMaxSize()
                    .background(Color(0xFF050507))
                    .focusRequester(focusRequester)
                    .focusable()
                    .onPreviewKeyEvent { ev ->
                        if (ev.type == KeyEventType.KeyDown) {
                            onDismiss()
                            true
                        } else {
                            false
                        }
                    }.clickable { onDismiss() },
        ) {
            if (!thumbnailUrl.isNullOrBlank()) {
                AsyncImage(
                    model = thumbnailUrl,
                    contentDescription = null,
                    contentScale = ContentScale.Crop,
                    modifier =
                        Modifier
                            .fillMaxSize()
                            .blur(64.dp)
                            .alpha(0.32f),
                )
            }
            Box(
                modifier =
                    Modifier
                        .fillMaxSize()
                        .background(
                            Brush.verticalGradient(
                                listOf(Color(0xAA050507), Color(0xCC050507), Color(0xEE050507)),
                            ),
                        ),
            )
            // Clock top-right with drift
            Text(
                text = clockText,
                color = Color.White.copy(alpha = 0.72f),
                fontSize = 36.sp,
                fontWeight = FontWeight.Light,
                modifier =
                    Modifier
                        .align(Alignment.TopEnd)
                        .padding(44.dp)
                        .offset { IntOffset(-driftX / 2, driftY / 2) },
            )
            Row(
                modifier =
                    Modifier
                        .fillMaxSize()
                        .padding(horizontal = 72.dp, vertical = 64.dp)
                        .offset { IntOffset(driftX, driftY) },
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(56.dp),
            ) {
                AsyncImage(
                    model = thumbnailUrl,
                    contentDescription = title,
                    contentScale = ContentScale.Crop,
                    modifier =
                        Modifier
                            .size(300.dp)
                            .clip(RoundedCornerShape(24.dp))
                            .background(Color(0xFF1A1A22)),
                )
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = title.ifBlank { "SimpMusic" },
                        color = Color.White,
                        fontSize = 44.sp,
                        fontWeight = FontWeight.Bold,
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis,
                    )
                    if (artist.isNotBlank()) {
                        Spacer(Modifier.height(10.dp))
                        Text(
                            text = artist,
                            color = Color.White.copy(alpha = 0.72f),
                            fontSize = 26.sp,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                    if (activeLyric.isNotBlank()) {
                        Spacer(Modifier.height(28.dp))
                        Text(
                            text = activeLyric,
                            color = accent.copy(alpha = 0.95f),
                            fontSize = 28.sp,
                            fontWeight = FontWeight.Medium,
                            maxLines = 2,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                    if (durationMs > 0L) {
                        Spacer(Modifier.height(32.dp))
                        val progress = (positionMs.toFloat() / durationMs.toFloat()).coerceIn(0f, 1f)
                        LinearProgressIndicator(
                            progress = { progress },
                            color = accent,
                            trackColor = Color.White.copy(alpha = 0.16f),
                            modifier =
                                Modifier
                                    .fillMaxWidth()
                                    .height(5.dp)
                                    .clip(RoundedCornerShape(999.dp)),
                        )
                    }
                }
            }
            Text(
                text = "Naciśnij dowolny przycisk na pilocie, aby wrócić",
                color = Color.White.copy(alpha = 0.35f),
                fontSize = 14.sp,
                modifier =
                    Modifier
                        .align(Alignment.BottomCenter)
                        .padding(bottom = 24.dp),
            )
        }
    }
}
