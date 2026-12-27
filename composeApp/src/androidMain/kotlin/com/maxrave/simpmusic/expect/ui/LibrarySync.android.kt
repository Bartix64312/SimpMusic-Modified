package com.maxrave.simpmusic.expect.ui

import android.Manifest
import android.content.Intent
import android.content.pm.PackageManager
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LocalContentColor
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import androidx.core.content.ContextCompat
import androidx.lifecycle.compose.LifecycleResumeEffect
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.google.zxing.BarcodeFormat
import com.google.zxing.EncodeHintType
import com.google.zxing.qrcode.QRCodeWriter
import com.google.zxing.qrcode.decoder.ErrorCorrectionLevel
import com.maxrave.domain.data.model.librarysync.LibrarySyncPairingState
import com.maxrave.domain.data.model.librarysync.LibrarySyncProblem
import com.maxrave.domain.data.model.librarysync.LibrarySyncState
import com.maxrave.domain.repository.LibrarySyncHostRepository
import com.maxrave.simpmusic.expect.isTvDevice
import com.maxrave.simpmusic.extension.KeepScreenOn
import com.maxrave.simpmusic.extension.findActivity
import com.maxrave.simpmusic.ui.component.QrScanner
import com.maxrave.simpmusic.ui.component.rememberSurfaceDarkColors
import com.maxrave.simpmusic.ui.component.tvFocusRing
import com.maxrave.simpmusic.ui.icon.Close
import com.maxrave.simpmusic.ui.icon.SimpIcons
import com.maxrave.simpmusic.ui.theme.LocalTvFocusColor
import com.maxrave.simpmusic.ui.theme.typo
import com.maxrave.simpmusic.viewModel.LibrarySyncHostViewModel
import com.maxrave.simpmusic.viewModel.LibrarySyncPhoneViewModel
import com.maxrave.simpmusic.viewModel.LibrarySyncPhoneViewModel.Step
import com.maxrave.simpmusic.viewModel.SettingsViewModel
import kotlinx.coroutines.launch
import org.jetbrains.compose.resources.stringResource
import org.koin.compose.koinInject
import org.koin.compose.viewmodel.koinViewModel
import org.koin.mp.KoinPlatform.getKoin
import simpmusic.composeapp.generated.resources.Res
import simpmusic.composeapp.generated.resources.cancel
import simpmusic.composeapp.generated.resources.library_sync_allow
import simpmusic.composeapp.generated.resources.library_sync_computer
import simpmusic.composeapp.generated.resources.library_sync_failed
import simpmusic.composeapp.generated.resources.library_sync_first_sync_phone
import simpmusic.composeapp.generated.resources.library_sync_last_synced
import simpmusic.composeapp.generated.resources.library_sync_needs_nearby
import simpmusic.composeapp.generated.resources.library_sync_pair
import simpmusic.composeapp.generated.resources.library_sync_pair_again
import simpmusic.composeapp.generated.resources.library_sync_pair_message
import simpmusic.composeapp.generated.resources.library_sync_pair_title
import simpmusic.composeapp.generated.resources.library_sync_pairing
import simpmusic.composeapp.generated.resources.library_sync_revoked
import simpmusic.composeapp.generated.resources.library_sync_scan_hint
import simpmusic.composeapp.generated.resources.library_sync_settings_differ_android
import simpmusic.composeapp.generated.resources.library_sync_sync_now
import simpmusic.composeapp.generated.resources.library_sync_syncing
import simpmusic.composeapp.generated.resources.library_sync_syncs
import simpmusic.composeapp.generated.resources.library_sync_syncs_value
import simpmusic.composeapp.generated.resources.library_sync_title
import simpmusic.composeapp.generated.resources.library_sync_unpair
import simpmusic.composeapp.generated.resources.library_sync_unpair_message
import simpmusic.composeapp.generated.resources.library_sync_unpair_title
import simpmusic.composeapp.generated.resources.library_sync_unreachable
import simpmusic.composeapp.generated.resources.login_sync_allow_camera
import simpmusic.composeapp.generated.resources.login_sync_camera_blocked
import simpmusic.composeapp.generated.resources.login_sync_camera_needed
import simpmusic.composeapp.generated.resources.login_sync_connecting
import simpmusic.composeapp.generated.resources.login_sync_no_camera
import simpmusic.composeapp.generated.resources.login_sync_open_settings
import simpmusic.composeapp.generated.resources.retry

private const val ACCESS_LOCAL_NETWORK = "android.permission.ACCESS_LOCAL_NETWORK"

private enum class TvLibrarySyncMode {
    HOST_FOR_PHONE,
    PAIR_WITH_DESKTOP,
    QR_LOGINS,
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
actual fun LibrarySyncDialog(onDismiss: () -> Unit) {
    val context = LocalContext.current
    val viewModel: LibrarySyncPhoneViewModel = koinViewModel()
    val state by viewModel.state.collectAsStateWithLifecycle()
    val step by viewModel.step.collectAsStateWithLifecycle()
    val pending by viewModel.pendingSettings.collectAsStateWithLifecycle()
    val isTv = isTvDevice()

    if (isTv) {
        val hostViewModel: LibrarySyncHostViewModel = koinViewModel()
        val hostRepo: LibrarySyncHostRepository = koinInject()
        val hostState by hostViewModel.state.collectAsStateWithLifecycle()
        val pairingState by hostViewModel.pairing.collectAsStateWithLifecycle()
        val pendingLogins by hostRepo.pendingLogins.collectAsStateWithLifecycle()
        var mode by remember { mutableStateOf(TvLibrarySyncMode.HOST_FOR_PHONE) }

        LaunchedEffect(hostViewModel) {
            hostRepo.start()
            hostViewModel.open()
        }
        DisposableEffect(hostViewModel) { onDispose { hostViewModel.close() } }

        Dialog(
            onDismissRequest = onDismiss,
            properties = DialogProperties(usePlatformDefaultWidth = false),
        ) {
            Card(
                modifier = Modifier.fillMaxSize().padding(32.dp),
                shape = RoundedCornerShape(24.dp),
                colors = CardDefaults.cardColors(containerColor = Color(0xFF121216)),
            ) {
                Column(Modifier.fillMaxSize()) {
                    Row(
                        modifier = Modifier.fillMaxWidth().padding(start = 24.dp, end = 12.dp, top = 12.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Text(
                            text = stringResource(Res.string.library_sync_title),
                            style = typo().titleMedium,
                            color = Color.White,
                            modifier = Modifier.weight(1f),
                        )
                        IconButton(
                            onClick = onDismiss,
                            modifier = Modifier.tvFocusRing(shape = RoundedCornerShape(20.dp)),
                        ) {
                            Icon(imageVector = SimpIcons.Close, contentDescription = stringResource(Res.string.cancel), tint = Color.White)
                        }
                    }

                    when (mode) {
                        TvLibrarySyncMode.QR_LOGINS -> {
                            val settingsViewModel: SettingsViewModel = koinViewModel()
                            TvQrLoginContent(
                                onCookieReceived = { cookie -> settingsViewModel.addAccount(cookie) },
                                onLoginSuccess = { mode = TvLibrarySyncMode.HOST_FOR_PHONE },
                                onSwitchToWebView = { mode = TvLibrarySyncMode.HOST_FOR_PHONE },
                                modifier = Modifier.weight(1f).fillMaxWidth(),
                            )
                        }

                        TvLibrarySyncMode.PAIR_WITH_DESKTOP -> {
                            LaunchedEffect(viewModel) { viewModel.open(hasPermissions = true) }
                            when {
                                state.isPaired -> {
                                    val pullState by viewModel.pullLoginsState.collectAsStateWithLifecycle()
                                    Box(Modifier.weight(1f).fillMaxWidth().verticalScroll(rememberScrollState())) {
                                        PairedStatus(
                                            state = state,
                                            pullState = pullState,
                                            onAllowNearby = { viewModel.syncNow() },
                                            onSyncNow = viewModel::syncNow,
                                            onSyncPeer = viewModel::syncPeer,
                                            onPullLogins = { peer -> viewModel.pullLoginsFromHost(peer?.id, peer?.name.orEmpty()) },
                                            onAddDevice = { viewModel.startAddingDevice(hasPermissions = true) },
                                            onUnpairPeer = { peer -> viewModel.unpairPeer(peer.id, hasPermissions = true) },
                                            onUnpair = { viewModel.unpair(hasPermissions = true) },
                                        )
                                    }
                                }

                                step is Step.Confirm -> {
                                    val confirm = step as Step.Confirm
                                    Column(
                                        Modifier.weight(1f).fillMaxWidth().padding(32.dp),
                                        horizontalAlignment = Alignment.CenterHorizontally,
                                        verticalArrangement = Arrangement.Center,
                                    ) {
                                        Text(
                                            text = stringResource(Res.string.library_sync_pair_message, confirm.desktop.name, confirm.desktop.os),
                                            style = typo().bodyLarge,
                                            color = Color.White,
                                        )
                                        Spacer(Modifier.height(20.dp))
                                        Box(Modifier.widthIn(max = 320.dp)) {
                                            SheetButton(stringResource(Res.string.library_sync_pair), viewModel::pair)
                                        }
                                    }
                                }

                                else -> {
                                    Box(Modifier.weight(1f).fillMaxWidth(), contentAlignment = Alignment.Center) {
                                        TvLibraryPairContent(
                                            onInviteReceived = { invite ->
                                                viewModel.open(hasPermissions = true)
                                                viewModel.onScanned(invite)
                                                viewModel.step.value != Step.Scanning
                                            },
                                            onOpenQrLogin = { mode = TvLibrarySyncMode.QR_LOGINS },
                                            onClose = { mode = TvLibrarySyncMode.HOST_FOR_PHONE },
                                        )
                                    }
                                }
                            }
                        }

                        TvLibrarySyncMode.HOST_FOR_PHONE -> {
                            TvHostLibrarySyncContent(
                                hostState = hostState,
                                pairingState = pairingState,
                                onStartPairing = hostViewModel::startPairing,
                                onRemovePhone = hostViewModel::removePhone,
                                onOpenQrLogins = { mode = TvLibrarySyncMode.QR_LOGINS },
                                onOpenPairDesktop = { mode = TvLibrarySyncMode.PAIR_WITH_DESKTOP },
                                modifier = Modifier.weight(1f).fillMaxWidth(),
                            )
                        }
                    }
                }
            }
        }

        pendingLogins?.let { incoming ->
            AlertDialog(
                onDismissRequest = { hostRepo.answerLogins(false) },
                title = { Text("Konta z telefonu ${incoming.fromName}", style = typo().titleSmall) },
                text = {
                    Text(
                        "Telefon chce przesłać: ${incoming.services.joinToString { it.label }}. Zapisać je na tym telewizorze?",
                        style = typo().bodyMedium,
                    )
                },
                confirmButton = {
                    TextButton(onClick = { hostRepo.answerLogins(true) }) {
                        Text("Akceptuj", color = LocalContentColor.current)
                    }
                },
                dismissButton = {
                    TextButton(onClick = { hostRepo.answerLogins(false) }) {
                        Text(stringResource(Res.string.cancel), color = LocalContentColor.current)
                    }
                },
            )
        }
        return
    }

    val scope = rememberCoroutineScope()
    val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
    val colors = rememberSurfaceDarkColors()
    var confirmUnpair by remember { mutableStateOf(false) }
    var peerToUnpair by remember { mutableStateOf<com.maxrave.domain.data.model.librarysync.SyncPeer?>(null) }
    val addingDevice by viewModel.addingDevice.collectAsStateWithLifecycle()

    val permissions = remember { loginSyncPermissions() }

    fun hasPermissions() = permissions.all { ContextCompat.checkSelfPermission(context, it) == PackageManager.PERMISSION_GRANTED }

    val permissionLauncher =
        rememberLauncherForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) { result ->
            val granted = result.isNotEmpty() && result.values.all { it }
            val blocked = !granted && !context.findActivity().shouldShowRequestPermissionRationale(Manifest.permission.CAMERA)
            viewModel.onPermission(granted, blocked)
        }
    val nearbyLauncher =
        rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
            if (granted) viewModel.syncNow() else context.openAppSettings()
        }

    fun close() {
        scope.launch { sheetState.hide() }.invokeOnCompletion { onDismiss() }
    }

    LaunchedEffect(viewModel) { viewModel.open(hasPermissions()) }
    DisposableEffect(viewModel) { onDispose { viewModel.close() } }
    LifecycleResumeEffect(step) {
        if (step is Step.NeedsPermission && hasPermissions()) viewModel.onPermission(granted = true, blocked = false)
        onPauseOrDispose { }
    }

    ModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = sheetState,
        containerColor = Color.Transparent,
        contentColor = Color.Transparent,
        dragHandle = null,
        scrimColor = Color.Black.copy(alpha = .5f),
        contentWindowInsets = { WindowInsets(0, 0, 0, 0) },
    ) {
        Card(
            modifier = Modifier.fillMaxWidth(),
            shape = RoundedCornerShape(topStart = 16.dp, topEnd = 16.dp),
            colors = CardDefaults.cardColors().copy(containerColor = colors.container),
        ) {
            Column(
                modifier =
                    Modifier
                        .fillMaxWidth()
                        .verticalScroll(rememberScrollState())
                        .navigationBarsPadding()
                        .padding(bottom = 24.dp),
                horizontalAlignment = Alignment.CenterHorizontally,
            ) {
                Spacer(Modifier.height(8.dp))
                Box(
                    Modifier
                        .width(60.dp)
                        .height(4.dp)
                        .clip(RoundedCornerShape(50))
                        .background(colors.handle),
                )
                Row(
                    modifier = Modifier.fillMaxWidth().padding(start = 24.dp, end = 8.dp, top = 8.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text(
                        text = stringResource(Res.string.library_sync_title),
                        style = typo().titleMedium,
                        color = colors.content,
                        modifier = Modifier.weight(1f),
                    )
                    IconButton(onClick = ::close) {
                        Icon(imageVector = SimpIcons.Close, contentDescription = stringResource(Res.string.cancel), tint = colors.content)
                    }
                }
                if (state.isPaired && !addingDevice) {
                    val pullState by viewModel.pullLoginsState.collectAsStateWithLifecycle()
                    PairedStatus(
                        state = state,
                        pullState = pullState,
                        onAllowNearby = { nearbyLauncher.launch(ACCESS_LOCAL_NETWORK) },
                        onSyncNow = viewModel::syncNow,
                        onSyncPeer = viewModel::syncPeer,
                        onPullLogins = { peer -> viewModel.pullLoginsFromHost(peer?.id, peer?.name.orEmpty()) },
                        onAddDevice = { viewModel.startAddingDevice(hasPermissions()) },
                        onUnpairPeer = { peer -> peerToUnpair = peer },
                        onUnpair = { confirmUnpair = true },
                    )
                    pending?.let {
                        Box(Modifier.padding(horizontal = 24.dp, vertical = 8.dp)) {
                            PendingSettingsCard(
                                pending = it,
                                differ = stringResource(Res.string.library_sync_settings_differ_android),
                                onNotNow = viewModel::dismissSettings,
                                onApply = { viewModel.applySettings(::restartAfterSyncedSettings) },
                            )
                        }
                    }
                } else {
                    if (addingDevice && state.isPaired) {
                        Row(
                            modifier = Modifier.fillMaxWidth().padding(horizontal = 24.dp, vertical = 4.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.SpaceBetween,
                        ) {
                            Text(
                                text = "Dodaj kolejne urządzenie (QR)",
                                style = typo().labelLarge,
                                color = LocalTvFocusColor.current,
                            )
                            TextButton(onClick = viewModel::cancelAddingDevice) {
                                Text("Wróć do listy", color = colors.content)
                            }
                        }
                    }
                    Text(
                        text = stringResource(Res.string.library_sync_scan_hint),
                        style = typo().bodySmall,
                        color = colors.subtitle,
                        modifier = Modifier.fillMaxWidth().padding(horizontal = 24.dp),
                    )
                    Spacer(Modifier.height(20.dp))
                    Box(
                        modifier =
                            Modifier
                                .padding(horizontal = 24.dp)
                                .widthIn(max = 340.dp)
                                .fillMaxWidth()
                                .aspectRatio(1f)
                                .clip(RoundedCornerShape(24.dp))
                                .background(if (step == Step.Scanning) Color.Black else colors.disabled.copy(alpha = 0.15f)),
                        contentAlignment = Alignment.Center,
                    ) {
                        when (val s = step) {
                            Step.Scanning -> {
                                QrScanner(
                                    onResult = viewModel::onScanned,
                                    onCameraUnavailable = viewModel::onCameraUnavailable,
                                    modifier = Modifier.fillMaxSize(),
                                )
                                ViewfinderCorners(Modifier.fillMaxSize().padding(20.dp))
                            }

                            Step.Reaching -> {
                                Status(stringResource(Res.string.login_sync_connecting), progress = true)
                            }

                            Step.Pairing -> {
                                Status(stringResource(Res.string.library_sync_pairing), progress = true)
                            }

                            is Step.Confirm -> {
                                Status("${s.desktop.name} · ${s.desktop.os}", progress = false)
                            }

                            is Step.NeedsPermission -> {
                                if (s.blocked) {
                                    Status(stringResource(Res.string.login_sync_camera_blocked), progress = false) {
                                        SheetButton(stringResource(Res.string.login_sync_open_settings)) { context.openAppSettings() }
                                    }
                                } else {
                                    Status(stringResource(Res.string.login_sync_camera_needed), progress = false) {
                                        SheetButton(stringResource(Res.string.login_sync_allow_camera)) {
                                            permissionLauncher.launch(permissions.toTypedArray())
                                        }
                                    }
                                }
                            }

                            Step.NoCamera -> {
                                Status(stringResource(Res.string.login_sync_no_camera), progress = false)
                            }

                            Step.Revoked -> {
                                Status(stringResource(Res.string.library_sync_revoked), progress = false) {
                                    SheetButton(stringResource(Res.string.library_sync_pair_again)) { viewModel.scan(hasPermissions()) }
                                }
                            }

                            is Step.Failed -> {
                                Status(problemText(s.problem, s.detail, null), progress = false) {
                                    SheetButton(stringResource(Res.string.retry)) { viewModel.scan(hasPermissions()) }
                                }
                            }
                        }
                    }
                }
            }
        }
    }

    (step as? Step.Confirm)?.let { confirm ->
        if (!state.isPaired || addingDevice) {
            AlertDialog(
                onDismissRequest = { viewModel.cancelConfirm(hasPermissions()) },
                title = { Text(text = stringResource(Res.string.library_sync_pair_title), style = typo().titleSmall) },
                text = { Text(text = stringResource(Res.string.library_sync_pair_message, confirm.desktop.name, confirm.desktop.os)) },
                confirmButton = {
                    TextButton(onClick = viewModel::pair) {
                        Text(text = stringResource(Res.string.library_sync_pair), color = LocalContentColor.current)
                    }
                },
                dismissButton = {
                    TextButton(onClick = { viewModel.cancelConfirm(hasPermissions()) }) {
                        Text(text = stringResource(Res.string.cancel), color = LocalContentColor.current)
                    }
                },
            )
        }
    }

    peerToUnpair?.let { targetPeer ->
        AlertDialog(
            onDismissRequest = { peerToUnpair = null },
            title = { Text(text = "Rozłączyć ${targetPeer.name}?", style = typo().titleSmall) },
            text = { Text(text = "Usunie tylko to urządzenie (${targetPeer.os}). Pozostałe sparowane urządzenia zostają.") },
            confirmButton = {
                TextButton(onClick = {
                    peerToUnpair = null
                    viewModel.unpairPeer(targetPeer.id, hasPermissions())
                }) { Text(text = "Rozłącz", color = LocalContentColor.current) }
            },
            dismissButton = {
                TextButton(onClick = { peerToUnpair = null }) { Text(text = stringResource(Res.string.cancel), color = LocalContentColor.current) }
            },
        )
    }

    if (confirmUnpair) {
        val name =
            if (state.peers.size > 1) {
                "wszystkie urządzenia (${state.peers.size})"
            } else {
                state.peers.firstOrNull()?.name.orEmpty()
            }
        AlertDialog(
            onDismissRequest = { confirmUnpair = false },
            title = { Text(text = stringResource(Res.string.library_sync_unpair_title, name), style = typo().titleSmall) },
            text = { Text(text = stringResource(Res.string.library_sync_unpair_message, name)) },
            confirmButton = {
                TextButton(onClick = {
                    confirmUnpair = false
                    viewModel.unpair(hasPermissions())
                }) { Text(text = stringResource(Res.string.library_sync_unpair), color = LocalContentColor.current) }
            },
            dismissButton = {
                TextButton(onClick = { confirmUnpair = false }) { Text(text = stringResource(Res.string.cancel), color = LocalContentColor.current) }
            },
        )
    }
}

@Composable
private fun TvHostLibrarySyncContent(
    hostState: LibrarySyncState,
    pairingState: LibrarySyncPairingState,
    onStartPairing: () -> Unit,
    onRemovePhone: (String) -> Unit,
    onOpenQrLogins: () -> Unit,
    onOpenPairDesktop: () -> Unit,
    modifier: Modifier = Modifier,
) {
    KeepScreenOn()
    val focusColor = LocalTvFocusColor.current

    Row(
        modifier = modifier.padding(horizontal = 36.dp, vertical = 16.dp),
        horizontalArrangement = Arrangement.spacedBy(36.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        // Left: QR code for phone's Library Sync scanner
        Box(
            modifier = Modifier.weight(0.45f).fillMaxSize(),
            contentAlignment = Alignment.Center,
        ) {
            when (pairingState) {
                LibrarySyncPairingState.Starting -> {
                    Column(horizontalAlignment = Alignment.CenterHorizontally) {
                        CircularProgressIndicator(color = focusColor)
                        Spacer(Modifier.height(12.dp))
                        Text("Uruchamiam serwer synchronizacji...", style = typo().bodyMedium, color = Color.White)
                    }
                }

                is LibrarySyncPairingState.Waiting -> {
                    val matrix =
                        remember(pairingState.invite) {
                            QRCodeWriter().encode(
                                pairingState.invite,
                                BarcodeFormat.QR_CODE,
                                0,
                                0,
                                mapOf(EncodeHintType.MARGIN to 2, EncodeHintType.ERROR_CORRECTION to ErrorCorrectionLevel.M),
                            )
                        }
                    Column(horizontalAlignment = Alignment.CenterHorizontally) {
                        Canvas(
                            Modifier
                                .size(256.dp)
                                .clip(RoundedCornerShape(16.dp))
                                .background(Color.White)
                                .padding(12.dp),
                        ) {
                            val cell = size.minDimension / matrix.width
                            for (y in 0 until matrix.height) {
                                for (x in 0 until matrix.width) {
                                    if (matrix[x, y]) {
                                        drawRect(Color.Black, Offset(x * cell, y * cell), Size(cell + 0.5f, cell + 0.5f))
                                    }
                                }
                            }
                        }
                        Spacer(Modifier.height(10.dp))
                        Text(
                            text = "${pairingState.selected.ip}:48517",
                            style = typo().labelMedium.copy(fontFamily = FontFamily.Monospace),
                            color = Color.White.copy(alpha = 0.8f),
                        )
                    }
                }

                is LibrarySyncPairingState.Paired -> {
                    Column(horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(12.dp)) {
                        Text("✓ Sparowano!", style = typo().headlineMedium, color = focusColor)
                        Text("${pairingState.peer.name} (${pairingState.peer.os})", style = typo().bodyMedium, color = Color.White)
                    }
                }

                LibrarySyncPairingState.NoNetwork -> {
                    Text(
                        "Brak sieci Wi-Fi/LAN na TV.",
                        style = typo().bodyMedium,
                        color = Color(0xFFFF6E96),
                        textAlign = TextAlign.Center,
                    )
                }

                is LibrarySyncPairingState.Failed -> {
                    Text(
                        "Nie udało się uruchomić serwera synchronizacji: ${pairingState.detail ?: pairingState.problem}",
                        style = typo().bodyMedium,
                        color = Color(0xFFFF6E96),
                        textAlign = TextAlign.Center,
                    )
                }

                LibrarySyncPairingState.Idle -> {
                    Button(
                        onClick = onStartPairing,
                        colors = ButtonDefaults.buttonColors(containerColor = focusColor, contentColor = Color(0xFF101012)),
                        modifier = Modifier.tvFocusRing(shape = RoundedCornerShape(24.dp)),
                    ) {
                        Text("Pokaż kod QR parowania", style = typo().labelLarge)
                    }
                }
            }
        }

        // Right: Instructions, paired devices, actions
        Column(
            modifier = Modifier.weight(0.55f).verticalScroll(rememberScrollState()),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Text("Synchronizacja biblioteki (Telefon ↔ TV)", style = typo().headlineMedium, color = Color.White)
            Text(
                "1. Otwórz SimpMusic na telefonie (ta sama sieć Wi-Fi).\n" +
                    "2. Wejdź w Ustawienia → Library sync.\n" +
                    "3. Zeskanuj ten kod QR, aby sparować telefon z TV (polubione, playlisty, artyści, albumy i historia).",
                style = typo().bodyMedium,
                color = Color.White.copy(alpha = 0.85f),
            )

            if (hostState.peers.isNotEmpty()) {
                Column(
                    modifier =
                        Modifier
                            .fillMaxWidth()
                            .clip(RoundedCornerShape(12.dp))
                            .background(Color.White.copy(alpha = 0.08f))
                            .border(1.dp, focusColor.copy(alpha = 0.35f), RoundedCornerShape(12.dp))
                            .padding(12.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    Text("Sparowane urządzenia:", style = typo().labelMedium, color = focusColor)
                    hostState.peers.forEach { peer ->
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.SpaceBetween,
                        ) {
                            Column(Modifier.weight(1f)) {
                                Text(peer.name, style = typo().bodyMedium, color = Color.White)
                                Text(
                                    peer.lastSyncAt?.let { syncedAgo(it) } ?: "Oczekuje na pierwszą synchronizację",
                                    style = typo().bodySmall,
                                    color = Color.White.copy(alpha = 0.65f),
                                )
                            }
                            TextButton(
                                onClick = { onRemovePhone(peer.id) },
                                modifier = Modifier.tvFocusRing(shape = RoundedCornerShape(16.dp)),
                            ) {
                                Text("Usuń", color = Color(0xFFFF6E96), style = typo().labelMedium)
                            }
                        }
                    }
                }
            }

            Spacer(Modifier.height(4.dp))
            Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                Button(
                    onClick = onStartPairing,
                    colors = ButtonDefaults.buttonColors(containerColor = focusColor, contentColor = Color(0xFF101012)),
                    modifier = Modifier.tvFocusRing(shape = RoundedCornerShape(24.dp)),
                ) {
                    Text(if (pairingState is LibrarySyncPairingState.Waiting) "Nowy kod" else "Paruj telefon", style = typo().labelLarge)
                }
                OutlinedButton(
                    onClick = onOpenQrLogins,
                    modifier = Modifier.tvFocusRing(shape = RoundedCornerShape(24.dp)),
                ) {
                    Text("YT / Spotify (QR)", color = Color.White, style = typo().labelLarge)
                }
                OutlinedButton(
                    onClick = onOpenPairDesktop,
                    modifier = Modifier.tvFocusRing(shape = RoundedCornerShape(24.dp)),
                ) {
                    Text("Komputer (PC)", color = Color.White, style = typo().labelLarge)
                }
            }
        }
    }
}

@Composable
private fun PairedStatus(
    state: LibrarySyncState,
    pullState: LibrarySyncPhoneViewModel.PullLoginsState,
    onAllowNearby: () -> Unit,
    onSyncNow: () -> Unit,
    onSyncPeer: (String) -> Unit,
    onPullLogins: (com.maxrave.domain.data.model.librarysync.SyncPeer?) -> Unit,
    onAddDevice: () -> Unit,
    onUnpairPeer: (com.maxrave.domain.data.model.librarysync.SyncPeer) -> Unit,
    onUnpair: () -> Unit,
) {
    val colors = rememberSurfaceDarkColors()
    val accent = LocalTvFocusColor.current
    val firstPeerName = state.problemDetail ?: state.peers.firstOrNull()?.name ?: "TV / PC"
    Column(
        modifier = Modifier.fillMaxWidth().padding(horizontal = 24.dp, vertical = 8.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        state.problem?.let { problem ->
            if (problem == LibrarySyncProblem.NEEDS_LOCAL_NETWORK_PERMISSION) {
                SyncProblemBox(stringResource(Res.string.library_sync_needs_nearby), stringResource(Res.string.library_sync_allow), onAllowNearby)
            } else {
                SyncProblemBox(problemText(problem, state.problemDetail, firstPeerName))
            }
        }
        Text(
            text = "Sparowane urządzenia (${state.peers.size})",
            style = typo().labelLarge,
            color = colors.subtitle,
        )
        Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
            state.peers.forEach { peer ->
                val isActive = peer.id == state.activePeerId || (state.activePeerId == null && peer == state.peers.firstOrNull())
                val isPullingThis = pullState is LibrarySyncPhoneViewModel.PullLoginsState.Loading && (pullState.peerId == peer.id || (pullState.peerId == null && isActive))
                Column(
                    modifier =
                        Modifier
                            .fillMaxWidth()
                            .clip(RoundedCornerShape(14.dp))
                            .background(Color.White.copy(alpha = 0.06f))
                            .border(
                                width = 1.dp,
                                color = if (isActive) accent.copy(alpha = 0.65f) else Color.White.copy(alpha = 0.14f),
                                shape = RoundedCornerShape(14.dp),
                            ).padding(12.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.SpaceBetween,
                    ) {
                        Column(Modifier.weight(1f)) {
                            Text(text = peer.name, style = typo().bodyMedium, color = colors.content)
                            Text(
                                text =
                                    buildString {
                                        append(peer.os)
                                        peer.lastSyncAt?.let { append(" · ").append(syncedAgo(it)) } ?: append(" · czeka na sync")
                                    },
                                style = typo().bodySmall,
                                color = colors.subtitle,
                            )
                        }
                        if (isActive && state.peers.size > 1) {
                            Text(
                                text = "Aktywne",
                                style = typo().labelSmall,
                                color = accent,
                                modifier =
                                    Modifier
                                        .clip(RoundedCornerShape(999.dp))
                                        .background(accent.copy(alpha = 0.16f))
                                        .padding(horizontal = 8.dp, vertical = 3.dp),
                            )
                        }
                    }
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        OutlinedButton(
                            onClick = { onSyncPeer(peer.id) },
                            enabled = !state.syncing,
                            modifier = Modifier.weight(1f),
                        ) {
                            Text("Sync", color = colors.content, maxLines = 1)
                        }
                        OutlinedButton(
                            onClick = { onPullLogins(peer) },
                            enabled = pullState !is LibrarySyncPhoneViewModel.PullLoginsState.Loading,
                            modifier = Modifier.weight(1.4f),
                        ) {
                            if (isPullingThis) {
                                CircularProgressIndicator(Modifier.size(14.dp), strokeWidth = 2.dp, color = colors.content)
                                Spacer(Modifier.width(6.dp))
                                Text("Pobieram...", color = colors.content, maxLines = 1)
                            } else {
                                Text("Pobierz konta", color = colors.content, maxLines = 1)
                            }
                        }
                        TextButton(onClick = { onUnpairPeer(peer) }) {
                            Text("Usuń", color = Color(0xFFFF6E96), maxLines = 1)
                        }
                    }
                }
            }
        }
        Column {
            Text(text = stringResource(Res.string.library_sync_syncs), style = typo().bodySmall, color = colors.subtitle)
            Text(text = stringResource(Res.string.library_sync_syncs_value), style = typo().bodyMedium, color = colors.content)
        }
        if (state.syncing) {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                CircularProgressIndicator(Modifier.width(16.dp).height(16.dp), strokeWidth = 2.dp)
                Text(text = stringResource(Res.string.library_sync_syncing), style = typo().bodySmall, color = colors.subtitle)
            }
        }
        when (pullState) {
            is LibrarySyncPhoneViewModel.PullLoginsState.Done -> {
                val from = pullState.peerName.ifEmpty { "TV / PC" }
                val msg =
                    if (pullState.items.isEmpty()) {
                        "Brak kont ani klucza AI do pobrania z $from."
                    } else {
                        "✓ Pobrano z $from: ${pullState.items.joinToString(", ")}"
                    }
                Text(text = msg, style = typo().bodySmall, color = accent)
            }

            is LibrarySyncPhoneViewModel.PullLoginsState.Error -> {
                Text(
                    text = "Nie udało się pobrać kont: ${pullState.message}",
                    style = typo().bodySmall,
                    color = Color(0xFFFF6E96),
                )
            }

            else -> {
                Unit
            }
        }
        SheetButton(
            if (state.peers.size > 1) "Synchronizuj wszystkie (${state.peers.size})" else stringResource(Res.string.library_sync_sync_now),
            onSyncNow,
        )
        OutlinedButton(
            onClick = onAddDevice,
            modifier = Modifier.fillMaxWidth(),
        ) {
            Text("+ Dodaj kolejne urządzenie (QR)", color = accent)
        }
        TextButton(onClick = onUnpair, modifier = Modifier.align(Alignment.CenterHorizontally)) {
            Text(
                text = if (state.peers.size > 1) "Rozłącz wszystkie urządzenia" else stringResource(Res.string.library_sync_unpair),
                color = colors.content,
            )
        }
    }
}

@Composable
private fun problemText(
    problem: LibrarySyncProblem,
    detail: String?,
    desktopName: String?,
): String =
    when (problem) {
        LibrarySyncProblem.UNREACHABLE -> stringResource(Res.string.library_sync_unreachable, desktopName ?: "your computer")
        LibrarySyncProblem.NEEDS_LOCAL_NETWORK_PERMISSION -> stringResource(Res.string.library_sync_needs_nearby)
        LibrarySyncProblem.REVOKED -> stringResource(Res.string.library_sync_revoked)
        else -> stringResource(Res.string.library_sync_failed, detail.orEmpty())
    }

actual fun restartAfterSyncedSettings() {
    val context: android.content.Context = getKoin().get()
    val launch = context.packageManager.getLaunchIntentForPackage(context.packageName)
    context.startActivity(Intent.makeRestartActivityTask(launch?.component))
    Runtime.getRuntime().exit(0)
}
