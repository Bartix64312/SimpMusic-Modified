package com.maxrave.simpmusic.ui.component

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.SwipeToDismissBox
import androidx.compose.material3.SwipeToDismissBoxValue
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.rememberSwipeToDismissBoxState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.maxrave.domain.data.model.browse.album.Track
import com.maxrave.domain.mediaservice.handler.MediaPlayerHandler
import com.maxrave.simpmusic.expect.isTvDevice
import com.maxrave.simpmusic.ui.icon.Check
import com.maxrave.simpmusic.ui.icon.Close
import com.maxrave.simpmusic.ui.icon.Delete
import com.maxrave.simpmusic.ui.icon.Done
import com.maxrave.simpmusic.ui.icon.Edit
import com.maxrave.simpmusic.ui.icon.SelectAll
import com.maxrave.simpmusic.ui.icon.SimpIcons
import com.maxrave.simpmusic.ui.icon.SkipNext
import com.maxrave.simpmusic.ui.theme.typo
import kotlinx.coroutines.delay

/** A track removed from the queue together with its original position for Undo. */
data class RemovedQueueEntry(
    val index: Int,
    val track: Track,
)

/** Undo banner payload for one or more removed queue tracks. */
data class QueueUndoState(
    val entries: List<RemovedQueueEntry>,
    val id: Long,
) {
    fun message(): String =
        if (entries.size == 1) {
            "Usunięto: ${entries.first().track.title}"
        } else {
            "Usunięto ${entries.size} utworów"
        }
}

private val QueueAccentPink = Color(0xFFFF4081)

/** Formats queue size and total duration (e.g. "51 • 2h 48m" or "12 • 42m"). */
fun formatQueueSummary(tracks: List<Track>): String {
    if (tracks.isEmpty()) return ""
    val totalSec = tracks.sumOf { (it.durationSeconds ?: 0).coerceAtLeast(0).toLong() }
    if (totalSec <= 0L) return "${tracks.size}"
    val hours = totalSec / 3600L
    val mins = (totalSec % 3600L) / 60L
    val duration = if (hours > 0L) "${hours}h ${mins}m" else "${mins.coerceAtLeast(1L)}m"
    return "${tracks.size} • $duration"
}

/** Removes [entries] safely (descending index order so earlier positions never shift). */
suspend fun removeQueueEntries(
    handler: MediaPlayerHandler,
    entries: List<RemovedQueueEntry>,
): List<RemovedQueueEntry> {
    val snapshot =
        entries
            .distinctBy { it.index }
            .sortedBy { it.index }
    snapshot.asReversed().forEach { entry ->
        handler.removeMediaItem(entry.index)
    }
    return snapshot
}

/** Restores previously removed [entries] back at their exact original positions (ascending order). */
suspend fun restoreRemovedQueueEntries(
    handler: MediaPlayerHandler,
    entries: List<RemovedQueueEntry>,
) {
    entries
        .sortedBy { it.index }
        .forEach { entry ->
            handler.restoreTrackAt(entry.track, entry.index)
        }
}

/** Moves [selected] tracks to play right after the currently playing track, preserving their order. */
suspend fun moveQueueEntriesToPlayNext(
    handler: MediaPlayerHandler,
    selected: List<RemovedQueueEntry>,
) {
    var currentIdx = handler.currentOrderIndex()
    if (currentIdx < 0) return
    val remaining =
        selected
            .map { it.index }
            .distinct()
            .sorted()
            .filter { it != currentIdx }
            .toMutableList()
    if (remaining.isEmpty()) return
    var insertAt = currentIdx + 1
    for (i in remaining.indices) {
        val from = remaining[i]
        val to = if (from < insertAt) insertAt - 1 else insertAt
        if (from != to) {
            handler.swap(from, to)
            val deltaRange = if (from < to) (from + 1)..to else to until from
            val shift = if (from < to) -1 else 1
            if (currentIdx in deltaRange) currentIdx += shift
            for (j in i + 1 until remaining.size) {
                if (remaining[j] in deltaRange) remaining[j] += shift
            }
        }
        insertAt = currentIdx + 1 + (i + 1)
    }
}

/**
 * Wraps a queue row with swipe-left-to-remove on touch/desktop devices.
 * Automatically disabled on Android TV (D-pad navigation), during drag-reorder, and in multi-select mode.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun SwipeToRemoveQueueRow(
    enabled: Boolean,
    onRemove: () -> Unit,
    modifier: Modifier = Modifier,
    content: @Composable () -> Unit,
) {
    val isTv = isTvDevice()
    if (!enabled || isTv) {
        Box(modifier = modifier) { content() }
        return
    }
    val currentOnRemove by rememberUpdatedState(onRemove)
    val dismissState = rememberSwipeToDismissBoxState()
    LaunchedEffect(dismissState.currentValue) {
        if (dismissState.currentValue == SwipeToDismissBoxValue.EndToStart) {
            currentOnRemove()
        }
    }
    SwipeToDismissBox(
        state = dismissState,
        modifier = modifier,
        enableDismissFromStartToEnd = false,
        enableDismissFromEndToStart = true,
        backgroundContent = {
            val isTriggered =
                dismissState.targetValue == SwipeToDismissBoxValue.EndToStart ||
                    dismissState.currentValue == SwipeToDismissBoxValue.EndToStart
            val bgColor by animateColorAsState(
                targetValue = if (isTriggered) Color(0xFFD32F2F) else Color(0xFF4A1A1A),
                label = "swipeRemoveBg",
            )
            Box(
                modifier =
                    Modifier
                        .fillMaxSize()
                        .background(bgColor)
                        .padding(horizontal = 24.dp),
                contentAlignment = Alignment.CenterEnd,
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                    Text(
                        text = "Usuń",
                        style = typo().labelSmall,
                        color = Color.White,
                        fontWeight = FontWeight.SemiBold,
                    )
                    Icon(
                        imageVector = SimpIcons.Delete,
                        contentDescription = "Usuń z kolejki",
                        tint = Color.White,
                        modifier = Modifier.size(20.dp),
                    )
                }
            }
        },
        content = { content() },
    )
}

/** Compact checkbox indicator shown on the left of a queue row during multi-select mode. */
@Composable
fun QueueSelectCheckbox(
    selected: Boolean,
    modifier: Modifier = Modifier,
) {
    Box(
        modifier =
            modifier
                .size(24.dp)
                .clip(CircleShape)
                .background(if (selected) QueueAccentPink else Color.Transparent)
                .border(
                    width = 2.dp,
                    color = if (selected) QueueAccentPink else Color.White.copy(alpha = 0.55f),
                    shape = CircleShape,
                ),
        contentAlignment = Alignment.Center,
    ) {
        if (selected) {
            Icon(
                imageVector = SimpIcons.Check,
                contentDescription = null,
                tint = Color.White,
                modifier = Modifier.size(16.dp),
            )
        }
    }
}

/** Compact pill button to enter/exit queue multi-select edit mode. */
@Composable
fun QueueEditHeaderButton(
    isSelectionMode: Boolean,
    onToggle: () -> Unit,
    modifier: Modifier = Modifier,
) {
    Row(
        modifier =
            modifier
                .heightIn(min = 36.dp)
                .clip(RoundedCornerShape(18.dp))
                .tvFocusRing(shape = RoundedCornerShape(18.dp))
                .background(if (isSelectionMode) QueueAccentPink.copy(alpha = 0.22f) else Color.White.copy(alpha = 0.12f))
                .clickable(onClick = onToggle)
                .padding(horizontal = 12.dp, vertical = 6.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        Icon(
            imageVector = if (isSelectionMode) SimpIcons.Done else SimpIcons.Edit,
            contentDescription = if (isSelectionMode) "Gotowe" else "Edytuj",
            tint = if (isSelectionMode) QueueAccentPink else Color.White,
            modifier = Modifier.size(16.dp),
        )
        Text(
            text = if (isSelectionMode) "Gotowe" else "Edytuj",
            style = typo().labelSmall,
            color = if (isSelectionMode) QueueAccentPink else Color.White,
            fontWeight = FontWeight.Medium,
        )
    }
}

/** Batch action toolbar shown while multi-select editing the queue. */
@Composable
fun QueueMultiSelectBar(
    selectedCount: Int,
    allSelected: Boolean,
    onToggleSelectAll: () -> Unit,
    onPlayNextSelected: () -> Unit,
    onRemoveSelected: () -> Unit,
    onCancel: () -> Unit,
    modifier: Modifier = Modifier,
) {
    Row(
        modifier =
            modifier
                .fillMaxWidth()
                .padding(horizontal = 12.dp, vertical = 6.dp)
                .clip(RoundedCornerShape(14.dp))
                .background(Color(0xFF1F1F26))
                .border(1.dp, QueueAccentPink.copy(alpha = 0.35f), RoundedCornerShape(14.dp))
                .padding(horizontal = 10.dp, vertical = 6.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(
            text = "Zaznaczono: $selectedCount",
            style = typo().labelSmall,
            color = Color.White,
            fontWeight = FontWeight.SemiBold,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.weight(1f),
        )
        QueueBatchIconButton(
            icon = SimpIcons.SelectAll,
            label = if (allSelected) "Odznacz" else "Wszystkie",
            tint = if (allSelected) QueueAccentPink else Color.White,
            enabled = true,
            onClick = onToggleSelectAll,
        )
        QueueBatchIconButton(
            icon = SimpIcons.SkipNext,
            label = "Następne",
            tint = Color.White,
            enabled = selectedCount > 0,
            onClick = onPlayNextSelected,
        )
        QueueBatchIconButton(
            icon = SimpIcons.Delete,
            label = "Usuń",
            tint = Color(0xFFFF6B6B),
            enabled = selectedCount > 0,
            onClick = onRemoveSelected,
        )
        QueueBatchIconButton(
            icon = SimpIcons.Close,
            label = "Zamknij",
            tint = Color.White.copy(alpha = 0.8f),
            enabled = true,
            onClick = onCancel,
        )
    }
}

@Composable
private fun QueueBatchIconButton(
    icon: androidx.compose.ui.graphics.vector.ImageVector,
    label: String,
    tint: Color,
    enabled: Boolean,
    onClick: () -> Unit,
) {
    Box(
        modifier =
            Modifier
                .size(48.dp)
                .clip(RoundedCornerShape(10.dp))
                .tvFocusRing(shape = RoundedCornerShape(10.dp))
                .clickable(enabled = enabled, onClick = onClick),
        contentAlignment = Alignment.Center,
    ) {
        Icon(
            imageVector = icon,
            contentDescription = label,
            tint = if (enabled) tint else tint.copy(alpha = 0.35f),
            modifier = Modifier.size(20.dp),
        )
    }
}

/** Floating Undo snackbar displayed after removing one or more tracks from the queue. */
@Composable
fun QueueUndoBanner(
    undoState: QueueUndoState?,
    onUndo: () -> Unit,
    onDismiss: () -> Unit,
    modifier: Modifier = Modifier,
) {
    LaunchedEffect(undoState?.id) {
        if (undoState != null) {
            delay(5000)
            onDismiss()
        }
    }
    AnimatedVisibility(
        visible = undoState != null,
        enter = fadeIn() + slideInVertically { it / 2 },
        exit = fadeOut() + slideOutVertically { it / 2 },
        modifier = modifier,
    ) {
        val state = undoState ?: return@AnimatedVisibility
        Row(
            modifier =
                Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 16.dp, vertical = 10.dp)
                    .clip(RoundedCornerShape(14.dp))
                    .background(Color(0xF0252530))
                    .border(1.dp, Color.White.copy(alpha = 0.14f), RoundedCornerShape(14.dp))
                    .padding(start = 16.dp, end = 8.dp, top = 4.dp, bottom = 4.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(
                text = state.message(),
                style = typo().bodySmall,
                color = Color.White,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.weight(1f),
            )
            Spacer(Modifier.width(8.dp))
            TextButton(
                onClick = onUndo,
                modifier =
                    Modifier
                        .heightIn(min = 44.dp)
                        .tvFocusRing(shape = RoundedCornerShape(10.dp)),
            ) {
                Text(
                    text = "Cofnij",
                    color = QueueAccentPink,
                    fontWeight = FontWeight.Bold,
                    style = typo().labelSmall,
                )
            }
        }
    }
}
