package com.maxrave.simpmusic.ui.component

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Slider
import androidx.compose.material3.Text
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.maxrave.simpmusic.expect.ui.LanHandoffDevice
import com.maxrave.simpmusic.expect.ui.LanQueueSnapshot
import com.maxrave.simpmusic.expect.ui.fetchLanDeviceQueue
import com.maxrave.simpmusic.expect.ui.getSavedLanPeerPin
import com.maxrave.simpmusic.expect.ui.mutateLanDeviceQueue
import com.maxrave.simpmusic.expect.ui.setLanDeviceVolume
import com.maxrave.simpmusic.expect.ui.setSavedLanPeerPin
import com.maxrave.simpmusic.ui.icon.KeyboardDoubleArrowDown
import com.maxrave.simpmusic.ui.icon.KeyboardDoubleArrowUp
import com.maxrave.simpmusic.ui.icon.Close
import com.maxrave.simpmusic.ui.icon.Refresh
import com.maxrave.simpmusic.ui.icon.SimpIcons
import com.maxrave.simpmusic.ui.icon.VolumeUp
import com.maxrave.simpmusic.ui.theme.typo
import kotlinx.coroutines.launch

/**
 * Remote volume + queue viewer/editor sheet for another SimpMusic device on the same LAN.
 * Supports optional PIN authentication if enabled on the target device.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun RemoteLanQueueSheet(
    device: LanHandoffDevice,
    onDismiss: () -> Unit,
    onToast: (String) -> Unit = {},
) {
    val scope = rememberCoroutineScope()
    val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
    var snapshot by remember(device.id) { mutableStateOf<LanQueueSnapshot?>(null) }
    var loading by remember(device.id) { mutableStateOf(true) }
    var volumeSlider by remember(device.id) {
        mutableFloatStateOf(if (device.volumePercent in 0..100) device.volumePercent.toFloat() else 50f)
    }
    var pinInput by remember(device.id) { mutableStateOf(getSavedLanPeerPin(device.id)) }
    var showPinPrompt by remember(device.id) { mutableStateOf(false) }

    suspend fun reload() {
        loading = true
        val res = fetchLanDeviceQueue(device)
        snapshot = res
        if (res != null) {
            if (res.volumePercent in 0..100) volumeSlider = res.volumePercent.toFloat()
            showPinPrompt = res.pinRequired && getSavedLanPeerPin(device.id).isBlank()
        }
        loading = false
    }

    LaunchedEffect(device.id) {
        reload()
    }

    ModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = sheetState,
    ) {
        Column(
            modifier =
                Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 20.dp)
                    .padding(bottom = 24.dp),
        ) {
            Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.fillMaxWidth()) {
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = device.name,
                        style = typo().titleMedium,
                        fontWeight = FontWeight.Bold,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                    Text(
                        text = "Kolejka i głośność w sieci lokalnej",
                        style = typo().bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
                IconButton(
                    onClick = { scope.launch { reload() } },
                    modifier = Modifier.size(48.dp).tvFocusRing(shape = CircleShape),
                ) {
                    Icon(SimpIcons.Refresh, contentDescription = "Odśwież")
                }
            }

            if (showPinPrompt || device.pinRequired && getSavedLanPeerPin(device.id).isBlank()) {
                Spacer(Modifier.height(10.dp))
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    OutlinedTextField(
                        value = pinInput,
                        onValueChange = { pinInput = it.take(16) },
                        label = { Text("PIN urządzenia") },
                        singleLine = true,
                        visualTransformation = PasswordVisualTransformation(),
                        modifier = Modifier.weight(1f),
                    )
                    Button(
                        onClick = {
                            setSavedLanPeerPin(device.id, pinInput.trim())
                            showPinPrompt = false
                            scope.launch {
                                reload()
                                onToast("Zapisano PIN dla ${device.name}")
                            }
                        },
                        modifier = Modifier.tvFocusRing(shape = RoundedCornerShape(10.dp)),
                    ) {
                        Text("Zapisz")
                    }
                }
            }

            Spacer(Modifier.height(12.dp))
            Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.fillMaxWidth()) {
                Icon(
                    imageVector = SimpIcons.VolumeUp,
                    contentDescription = "Głośność",
                    tint = MaterialTheme.colorScheme.primary,
                    modifier = Modifier.size(22.dp),
                )
                Spacer(Modifier.width(10.dp))
                Slider(
                    value = volumeSlider,
                    onValueChange = { volumeSlider = it },
                    onValueChangeFinished = {
                        val target = volumeSlider.toInt().coerceIn(0, 100)
                        scope.launch {
                            val ok = setLanDeviceVolume(device, target)
                            if (!ok) {
                                showPinPrompt = device.pinRequired
                                onToast(
                                    if (device.pinRequired) {
                                        "Wymagany poprawny PIN dla ${device.name}"
                                    } else {
                                        "Nie udało się zmienić głośności na ${device.name}"
                                    },
                                )
                            }
                        }
                    },
                    valueRange = 0f..100f,
                    modifier = Modifier.weight(1f),
                )
                Spacer(Modifier.width(8.dp))
                Text(
                    text = "${volumeSlider.toInt()}%",
                    style = typo().labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }

            HorizontalDivider(modifier = Modifier.padding(vertical = 10.dp))

            when {
                loading -> {
                    Row(
                        modifier = Modifier.fillMaxWidth().padding(vertical = 24.dp),
                        horizontalArrangement = Arrangement.Center,
                    ) {
                        CircularProgressIndicator(color = MaterialTheme.colorScheme.primary)
                    }
                }

                snapshot == null -> {
                    Text(
                        text = "Nie udało się pobrać kolejki z ${device.name}. Sprawdź, czy aplikacja jest otwarta w tej samej sieci Wi-Fi.",
                        style = typo().bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.padding(vertical = 16.dp),
                    )
                }

                snapshot!!.items.isEmpty() -> {
                    Text(
                        text = "Kolejka na ${device.name} jest pusta.",
                        style = typo().bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.padding(vertical = 16.dp),
                    )
                }

                else -> {
                    val items = snapshot!!.items
                    LazyColumn(
                        modifier =
                            Modifier
                                .fillMaxWidth()
                                .heightIn(max = 360.dp),
                    ) {
                        itemsIndexed(items, key = { _, it -> "${it.index}:${it.videoId}" }) { pos, item ->
                            Row(
                                modifier =
                                    Modifier
                                        .fillMaxWidth()
                                        .clip(RoundedCornerShape(10.dp))
                                        .background(
                                            if (item.isCurrent) {
                                                MaterialTheme.colorScheme.primary.copy(alpha = 0.14f)
                                            } else {
                                                Color.Transparent
                                            },
                                        ).padding(vertical = 2.dp, horizontal = 4.dp),
                                verticalAlignment = Alignment.CenterVertically,
                            ) {
                                Column(
                                    modifier =
                                        Modifier
                                            .weight(1f)
                                            .clip(RoundedCornerShape(8.dp))
                                            .tvFocusRing()
                                            .clickable {
                                                scope.launch {
                                                    val ok = mutateLanDeviceQueue(device, "play", item.index, item.videoId)
                                                    if (ok) reload() else {
                                                        showPinPrompt = device.pinRequired
                                                        onToast("Nie udało się przełączyć utworu")
                                                    }
                                                }
                                            }.padding(horizontal = 8.dp, vertical = 8.dp),
                                ) {
                                    Text(
                                        text = item.title.ifBlank { item.videoId },
                                        style = typo().labelSmall,
                                        color =
                                            if (item.isCurrent) {
                                                MaterialTheme.colorScheme.primary
                                            } else {
                                                MaterialTheme.colorScheme.onSurface
                                            },
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis,
                                    )
                                    if (item.artist.isNotBlank()) {
                                        Text(
                                            text = item.artist,
                                            style = typo().bodySmall,
                                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                                            maxLines = 1,
                                            overflow = TextOverflow.Ellipsis,
                                        )
                                    }
                                }
                                if (pos > 0 && !item.isCurrent) {
                                    val prev = items[pos - 1]
                                    if (!prev.isCurrent) {
                                        IconButton(
                                            onClick = {
                                                scope.launch {
                                                    val ok = mutateLanDeviceQueue(device, "move", item.index, item.videoId, prev.index)
                                                    if (ok) reload() else showPinPrompt = device.pinRequired
                                                }
                                            },
                                            modifier = Modifier.size(36.dp).tvFocusRing(shape = CircleShape),
                                        ) {
                                            Icon(SimpIcons.KeyboardDoubleArrowUp, contentDescription = "W górę")
                                        }
                                    }
                                }
                                if (pos < items.lastIndex && !item.isCurrent) {
                                    val next = items[pos + 1]
                                    IconButton(
                                        onClick = {
                                            scope.launch {
                                                val ok = mutateLanDeviceQueue(device, "move", item.index, item.videoId, next.index)
                                                if (ok) reload() else showPinPrompt = device.pinRequired
                                            }
                                        },
                                        modifier = Modifier.size(36.dp).tvFocusRing(shape = CircleShape),
                                    ) {
                                        Icon(SimpIcons.KeyboardDoubleArrowDown, contentDescription = "W dół")
                                    }
                                }
                                if (!item.isCurrent) {
                                    IconButton(
                                        onClick = {
                                            scope.launch {
                                                val ok = mutateLanDeviceQueue(device, "remove", item.index, item.videoId)
                                                if (ok) reload() else {
                                                    showPinPrompt = device.pinRequired
                                                    onToast("Nie udało się usunąć z kolejki")
                                                }
                                            }
                                        },
                                        modifier = Modifier.size(36.dp).tvFocusRing(shape = CircleShape),
                                    ) {
                                        Icon(
                                            SimpIcons.Close,
                                            contentDescription = "Usuń",
                                            tint = MaterialTheme.colorScheme.onSurfaceVariant,
                                            modifier = Modifier.size(18.dp),
                                        )
                                    }
                                }
                            }
                        }
                    }
                }
            }
        }
    }
}
