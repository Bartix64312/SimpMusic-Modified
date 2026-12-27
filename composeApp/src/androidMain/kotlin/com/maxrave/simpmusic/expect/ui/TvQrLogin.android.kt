package com.maxrave.simpmusic.expect.ui

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.google.zxing.BarcodeFormat
import com.google.zxing.EncodeHintType
import com.google.zxing.qrcode.QRCodeWriter
import com.google.zxing.qrcode.decoder.ErrorCorrectionLevel
import com.maxrave.domain.data.entities.GoogleAccountEntity
import com.maxrave.domain.manager.DataStoreManager
import com.maxrave.domain.repository.AccountRepository
import com.maxrave.domain.repository.CommonRepository
import com.maxrave.logger.Logger
import com.maxrave.simpmusic.extension.KeepScreenOn
import com.maxrave.simpmusic.ui.component.tvFocusRing
import com.maxrave.simpmusic.ui.theme.LocalTvFocusColor
import com.maxrave.simpmusic.ui.theme.typo
import com.maxrave.simpmusic.viewModel.SettingsViewModel
import com.maxrave.simpmusic.viewModel.getFileDir
import io.ktor.http.ContentType
import io.ktor.http.HttpHeaders
import io.ktor.http.HttpMethod
import io.ktor.http.HttpStatusCode
import io.ktor.server.application.ApplicationCall
import io.ktor.server.cio.CIO
import io.ktor.server.engine.EmbeddedServer
import io.ktor.server.engine.embeddedServer
import io.ktor.server.request.contentType
import io.ktor.server.request.receive
import io.ktor.server.request.receiveText
import io.ktor.server.response.header
import io.ktor.server.response.respond
import io.ktor.server.response.respondBytes
import io.ktor.server.response.respondText
import io.ktor.server.routing.get
import io.ktor.server.routing.options
import io.ktor.server.routing.post
import io.ktor.server.routing.routing
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.firstOrNull
import kotlinx.coroutines.flow.singleOrNull
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonPrimitive
import org.json.JSONArray
import org.json.JSONObject
import org.koin.compose.koinInject
import org.koin.compose.viewmodel.koinViewModel
import java.net.Inet4Address
import java.net.NetworkInterface
import java.net.URLDecoder
import java.security.GeneralSecurityException
import java.security.MessageDigest
import java.security.SecureRandom
import javax.crypto.Cipher
import javax.crypto.spec.GCMParameterSpec
import javax.crypto.spec.SecretKeySpec
import kotlin.io.encoding.Base64

private const val TAG = "TvQrLogin"
private const val PREFERRED_PORT = 48520
private const val CODE_ALPHABET = "ABCDEFGHJKLMNPQRSTUVWXYZ23456789"
private const val LOGIN_SYNC_KEY_BYTES = 32
private const val LOGIN_SYNC_NONCE_BYTES = 12
private const val LOGIN_SYNC_TAG_BITS = 128
private val HOST_ONLY_NIC_PREFIXES = listOf("docker", "br-", "veth", "virbr", "vboxnet", "vmnet", "podman", "cni")

private data class TvLanAddress(
    val label: String,
    val ip: String,
)

private enum class TvQrMode {
    /** Native `simpmusic://login-sync` encrypted QR — scanned directly by the SimpMusic phone app. */
    SIMPMUSIC_APP,

    /** Standard `http://<ip>:<port>/login?token=...` QR — scanned by any phone camera/browser. */
    PHONE_BROWSER,
}

private sealed interface TvQrState {
    data object Starting : TvQrState

    data class Waiting(
        val addresses: List<TvLanAddress>,
        val port: Int,
        val token: String,
        val keyBase64: String,
    ) : TvQrState {
        fun nativeUri(host: String): String = "simpmusic://login-sync?h=$host&p=$port&k=$keyBase64"
    }

    data object Connected : TvQrState

    data object Verifying : TvQrState

    data class Success(
        val summary: String,
    ) : TvQrState

    data class Error(
        val message: String,
    ) : TvQrState
}

@Composable
actual fun TvQrLoginContent(
    onCookieReceived: suspend (cookie: String) -> Boolean,
    onLoginSuccess: () -> Unit,
    onSwitchToWebView: () -> Unit,
    modifier: Modifier,
) {
    KeepScreenOn()

    val dataStoreManager: DataStoreManager = koinInject()
    val accountRepository: AccountRepository = koinInject()
    val commonRepository: CommonRepository = koinInject()
    val settingsViewModel: SettingsViewModel = koinViewModel()

    val scope = rememberCoroutineScope()
    val focusColor = LocalTvFocusColor.current
    var mode by remember { mutableStateOf(TvQrMode.SIMPMUSIC_APP) }
    var state by remember { mutableStateOf<TvQrState>(TvQrState.Starting) }
    var selectedIpIndex by remember { mutableIntStateOf(0) }
    var restartSignal by remember { mutableIntStateOf(0) }
    var statusNote by remember { mutableStateOf<String?>(null) }

    val serverHolder = remember { TvQrLoginServer() }
    val primaryButtonFocus = remember { FocusRequester() }

    LaunchedEffect(restartSignal) {
        val current = state
        if (current is TvQrState.Waiting) {
            val rotated = serverHolder.rotateCredentials()
            statusNote = "Wygenerowano nowy kod."
            state = current.copy(token = rotated.token, keyBase64 = rotated.keyBase64)
            return@LaunchedEffect
        }

        state = TvQrState.Starting
        statusNote = null
        val addresses = withContext(Dispatchers.IO) { findReachableIpv4Addresses() }
        if (addresses.isEmpty()) {
            state = TvQrState.Error("Nie wykryto sieci lokalnej Wi-Fi/LAN. Połącz telewizor z siecią lub użyj WebView.")
            return@LaunchedEffect
        }
        selectedIpIndex = selectedIpIndex.coerceIn(0, addresses.lastIndex)
        try {
            val session =
                serverHolder.start(
                    onNativeHello = {
                        scope.launch(Dispatchers.Main) {
                            state = TvQrState.Connected
                            statusNote = "Telefon połączony! Wybierz konta (YouTube, Spotify, Last.fm) i zatwierdź na telefonie."
                        }
                    },
                    onNativeCancel = {
                        scope.launch(Dispatchers.Main) {
                            state =
                                TvQrState.Waiting(
                                    addresses = addresses,
                                    port = serverHolder.currentPort,
                                    token = serverHolder.currentToken,
                                    keyBase64 = serverHolder.currentKeyBase64,
                                )
                            statusNote = null
                        }
                    },
                    onNativeBundleSubmitted = { bundleJson ->
                        withContext(Dispatchers.Main) {
                            state = TvQrState.Verifying
                            statusNote = "Zapisuję przesłane konta..."
                        }
                        val restored =
                            withContext(NonCancellable + Dispatchers.IO) {
                                try {
                                    restoreLoginSyncBundle(
                                        bundleJson = bundleJson,
                                        dataStoreManager = dataStoreManager,
                                        accountRepository = accountRepository,
                                        commonRepository = commonRepository,
                                        onFallbackYouTubeCookie = onCookieReceived,
                                    )
                                } catch (e: Throwable) {
                                    Logger.e(TAG, "Failed restoring LoginSync bundle", e)
                                    emptyList()
                                }
                            }
                        if (restored.isNotEmpty()) {
                            withContext(Dispatchers.Main) {
                                if ("YOUTUBE" in restored) {
                                    settingsViewModel.getAllGoogleAccount()
                                    settingsViewModel.getLoggedIn()
                                }
                                if ("SPOTIFY" in restored) {
                                    settingsViewModel.getSpotifyLogIn()
                                }
                                val label = formatRestoredServices(restored)
                                state = TvQrState.Success(label)
                                statusNote = "Zsynchronizowano: $label!"
                            }
                        } else {
                            withContext(Dispatchers.Main) {
                                state =
                                    TvQrState.Waiting(
                                        addresses = addresses,
                                        port = serverHolder.currentPort,
                                        token = serverHolder.currentToken,
                                        keyBase64 = serverHolder.currentKeyBase64,
                                    )
                                statusNote = "Nie udało się zapisać przesłanych kont — sprawdź logowanie na telefonie."
                            }
                        }
                        restored
                    },
                    onBrowserSubmitted = { rawYtCookie, rawSpotifySpDc ->
                        val normalizedYt = normalizeCookieInput(rawYtCookie)
                        val extractedSpDc = extractSpotifySpDc(rawSpotifySpDc)
                        if (normalizedYt.isBlank() && extractedSpDc.isBlank()) {
                            withContext(Dispatchers.Main) {
                                statusNote = "Wklej cookies YouTube Music i/lub Spotify sp_dc."
                            }
                            return@start Triple(false, "Wklej cookies YouTube Music i/lub Spotify sp_dc.", emptyList())
                        }
                        withContext(Dispatchers.Main) {
                            state = TvQrState.Verifying
                            statusNote = "Weryfikuję i zapisuję przesłane konta..."
                        }
                        val saved = mutableListOf<String>()
                        var ytFailed = false
                        // NonCancellable prevents DataStore writes inside addAccount() from aborting
                        // the HTTP response coroutine and causing "TypeError: Failed to fetch" on phone.
                        withContext(NonCancellable + Dispatchers.IO) {
                            if (normalizedYt.isNotBlank()) {
                                val ok =
                                    try {
                                        onCookieReceived(normalizedYt)
                                    } catch (e: Throwable) {
                                        Logger.e(TAG, "addAccount failed or aborted", e)
                                        false
                                    }
                                if (ok) saved += "YOUTUBE" else ytFailed = true
                            }
                            if (extractedSpDc.isNotBlank()) {
                                try {
                                    dataStoreManager.setSpdc(extractedSpDc)
                                    dataStoreManager.setSpotifyPersonalToken("")
                                    dataStoreManager.setSpotifyPersonalTokenExpires(0)
                                    Logger.i(TAG, "Spotify sp_dc saved via browser QR login")
                                    saved += "SPOTIFY"
                                } catch (e: Throwable) {
                                    Logger.e(TAG, "Failed saving Spotify sp_dc", e)
                                }
                            }
                        }
                        if (saved.isNotEmpty()) {
                            val label = formatRestoredServices(saved)
                            val msg =
                                if (ytFailed) {
                                    "Zapisano: $label. (Cookies YouTube Music zostały odrzucone.)"
                                } else {
                                    "Zalogowano na TV: $label! Możesz zamknąć tę stronę."
                                }
                            withContext(Dispatchers.Main) {
                                if ("SPOTIFY" in saved) settingsViewModel.getSpotifyLogIn()
                                if ("YOUTUBE" in saved) {
                                    settingsViewModel.getAllGoogleAccount()
                                    settingsViewModel.getLoggedIn()
                                }
                                state = TvQrState.Success(label)
                                statusNote = msg
                            }
                            Triple(true, msg, saved)
                        } else {
                            val err = "YouTube Music nie zaakceptował tej sesji. Sprawdź cookies z music.youtube.com."
                            withContext(Dispatchers.Main) {
                                state =
                                    TvQrState.Waiting(
                                        addresses = addresses,
                                        port = serverHolder.currentPort,
                                        token = serverHolder.currentToken,
                                        keyBase64 = serverHolder.currentKeyBase64,
                                    )
                                statusNote = err
                            }
                            Triple(false, err, emptyList())
                        }
                    },
                )
            state =
                TvQrState.Waiting(
                    addresses = addresses,
                    port = session.port,
                    token = session.token,
                    keyBase64 = session.keyBase64,
                )
        } catch (e: CancellationException) {
            throw e
        } catch (e: Throwable) {
            Logger.e(TAG, "Failed to start QR login server", e)
            state = TvQrState.Error("Nie udało się uruchomić lokalnego serwera: ${e.message ?: "błąd"}")
        }
    }

    LaunchedEffect(state) {
        if (state is TvQrState.Success) {
            delay(1100)
            onLoginSuccess()
        }
    }

    LaunchedEffect(Unit) {
        withFrameNanos { }
        runCatching { primaryButtonFocus.requestFocus() }
    }

    DisposableEffect(Unit) {
        onDispose {
            scope.launch(Dispatchers.IO + NonCancellable) {
                serverHolder.stop()
            }
        }
    }

    Box(
        modifier =
            modifier
                .fillMaxSize()
                .background(Color.Transparent)
                .padding(horizontal = 36.dp, vertical = 16.dp),
        contentAlignment = Alignment.Center,
    ) {
        Row(
            modifier = Modifier.fillMaxSize(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(36.dp),
        ) {
            // Left: QR code panel
            Box(
                modifier =
                    Modifier
                        .weight(0.45f)
                        .fillMaxSize(),
                contentAlignment = Alignment.Center,
            ) {
                when (val s = state) {
                    TvQrState.Starting -> {
                        Column(horizontalAlignment = Alignment.CenterHorizontally) {
                            CircularProgressIndicator(color = focusColor)
                            Spacer(Modifier.height(16.dp))
                            Text(
                                "Uruchamiam lokalny serwer logowania...",
                                style = typo().bodyMedium,
                                color = Color.White,
                                textAlign = TextAlign.Center,
                            )
                        }
                    }

                    is TvQrState.Waiting -> {
                        val activeAddress = s.addresses.getOrElse(selectedIpIndex) { s.addresses.first() }
                        val qrPayload =
                            if (mode == TvQrMode.SIMPMUSIC_APP) {
                                s.nativeUri(activeAddress.ip)
                            } else {
                                "http://${activeAddress.ip}:${s.port}/login?token=${s.token}"
                            }
                        Column(horizontalAlignment = Alignment.CenterHorizontally) {
                            TvQrCodeCanvas(
                                text = qrPayload,
                                modifier = Modifier.size(256.dp),
                            )
                            Spacer(Modifier.height(12.dp))
                            Text(
                                text =
                                    if (mode == TvQrMode.SIMPMUSIC_APP) {
                                        "Skanuj w aplikacji SimpMusic na telefonie"
                                    } else {
                                        "http://${activeAddress.ip}:${s.port}"
                                    },
                                style = typo().titleSmall.copy(fontFamily = if (mode == TvQrMode.PHONE_BROWSER) FontFamily.Monospace else FontFamily.Default),
                                color = Color.White,
                                textAlign = TextAlign.Center,
                            )
                        }
                    }

                    TvQrState.Connected -> {
                        Column(horizontalAlignment = Alignment.CenterHorizontally) {
                            CircularProgressIndicator(
                                modifier = Modifier.size(56.dp),
                                color = focusColor,
                            )
                            Spacer(Modifier.height(16.dp))
                            Text(
                                "Telefon połączony...",
                                style = typo().titleSmall,
                                color = Color.White,
                            )
                        }
                    }

                    TvQrState.Verifying -> {
                        Column(horizontalAlignment = Alignment.CenterHorizontally) {
                            CircularProgressIndicator(
                                modifier = Modifier.size(56.dp),
                                color = focusColor,
                            )
                            Spacer(Modifier.height(16.dp))
                            Text(
                                "Zapisuję konta...",
                                style = typo().titleSmall,
                                color = Color.White,
                            )
                        }
                    }

                    is TvQrState.Success -> {
                        Column(horizontalAlignment = Alignment.CenterHorizontally) {
                            Box(
                                modifier =
                                    Modifier
                                        .size(120.dp)
                                        .clip(RoundedCornerShape(60.dp))
                                        .background(focusColor.copy(alpha = 0.2f))
                                        .border(3.dp, focusColor, RoundedCornerShape(60.dp)),
                                contentAlignment = Alignment.Center,
                            ) {
                                Text("✓", fontSize = 56.sp, color = focusColor, fontWeight = FontWeight.Bold)
                            }
                            Spacer(Modifier.height(16.dp))
                            Text(
                                "Zsynchronizowano!",
                                style = typo().titleMedium,
                                color = Color.White,
                            )
                            if (s.summary.isNotBlank()) {
                                Spacer(Modifier.height(4.dp))
                                Text(
                                    s.summary,
                                    style = typo().bodyMedium,
                                    color = Color.White.copy(alpha = 0.85f),
                                    textAlign = TextAlign.Center,
                                )
                            }
                        }
                    }

                    is TvQrState.Error -> {
                        Text(
                            text = s.message,
                            style = typo().bodyMedium,
                            color = MaterialTheme.colorScheme.error,
                            textAlign = TextAlign.Center,
                        )
                    }
                }
            }

            // Right: Mode switch, instructions, code & buttons
            Column(
                modifier =
                    Modifier
                        .weight(0.55f)
                        .verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                Text(
                    text =
                        if (mode == TvQrMode.SIMPMUSIC_APP) {
                            "Prześlij YouTube, Spotify i Last.fm"
                        } else {
                            "Zaloguj przez przeglądarkę (QR)"
                        },
                    style = typo().headlineMedium,
                    color = Color.White,
                )

                Text(
                    text =
                        if (mode == TvQrMode.SIMPMUSIC_APP) {
                            "1. Otwórz SimpMusic na telefonie (ta sama sieć Wi-Fi).\n" +
                                "2. Wejdź w Ustawienia → Send sign-ins to desktop.\n" +
                                "3. Zeskanuj ten kod QR i wybierz YouTube Music, Spotify i/lub Last.fm."
                        } else {
                            "1. Zeskanuj kod QR aparatem telefonu (ta sama sieć Wi-Fi).\n" +
                                "2. Otwórz stronę i wklej cookies YouTube Music i/lub Spotify sp_dc.\n" +
                                "3. Zatwierdź przyciskiem „Zaloguj na TV”."
                        },
                    style = typo().bodyMedium,
                    color = Color.White.copy(alpha = 0.85f),
                )

                val waiting = state as? TvQrState.Waiting
                if (waiting != null && mode == TvQrMode.PHONE_BROWSER) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(12.dp),
                        modifier =
                            Modifier
                                .clip(RoundedCornerShape(12.dp))
                                .background(Color.White.copy(alpha = 0.08f))
                                .border(1.5.dp, focusColor.copy(alpha = 0.6f), RoundedCornerShape(12.dp))
                                .padding(horizontal = 16.dp, vertical = 10.dp),
                    ) {
                        Text("KOD:", style = typo().labelMedium, color = Color.White.copy(alpha = 0.7f))
                        Text(
                            text = waiting.token,
                            style =
                                typo().headlineMedium.copy(
                                    fontFamily = FontFamily.Monospace,
                                    letterSpacing = 4.sp,
                                    fontWeight = FontWeight.Bold,
                                ),
                            color = focusColor,
                        )
                    }
                }

                statusNote?.let { note ->
                    Text(
                        text = note,
                        style = typo().bodySmall,
                        color = if (state is TvQrState.Success) Color(0xFF81C784) else focusColor,
                    )
                }

                Spacer(Modifier.height(4.dp))

                Row(
                    horizontalArrangement = Arrangement.spacedBy(12.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Button(
                        onClick = {
                            mode =
                                if (mode == TvQrMode.SIMPMUSIC_APP) {
                                    TvQrMode.PHONE_BROWSER
                                } else {
                                    TvQrMode.SIMPMUSIC_APP
                                }
                        },
                        colors = ButtonDefaults.buttonColors(containerColor = focusColor, contentColor = Color(0xFF101012)),
                        modifier = Modifier.focusRequester(primaryButtonFocus).tvFocusRing(shape = RoundedCornerShape(24.dp)),
                    ) {
                        Text(
                            if (mode == TvQrMode.SIMPMUSIC_APP) "Tryb przeglądarki" else "Tryb aplikacji",
                            style = typo().labelLarge,
                        )
                    }

                    OutlinedButton(
                        onClick = { restartSignal++ },
                        modifier = Modifier.tvFocusRing(shape = RoundedCornerShape(24.dp)),
                    ) {
                        Text("Nowy kod", color = Color.White, style = typo().labelLarge)
                    }

                    OutlinedButton(
                        onClick = onSwitchToWebView,
                        modifier = Modifier.tvFocusRing(shape = RoundedCornerShape(24.dp)),
                    ) {
                        Text("WebView", color = Color.White, style = typo().labelLarge)
                    }
                }
            }
        }
    }
}

private fun formatRestoredServices(services: List<String>): String =
    services.joinToString(", ") {
        when (it) {
            "YOUTUBE" -> "YouTube Music"
            "SPOTIFY" -> "Spotify"
            "LASTFM" -> "Last.fm"
            else -> it
        }
    }

private suspend fun restoreLoginSyncBundle(
    bundleJson: String,
    dataStoreManager: DataStoreManager,
    accountRepository: AccountRepository,
    commonRepository: CommonRepository,
    onFallbackYouTubeCookie: suspend (String) -> Boolean,
): List<String> {
    val bundle = JSONObject(bundleJson)
    val restored = mutableListOf<String>()

    val ytObj = if (bundle.has("youtube") && !bundle.isNull("youtube")) bundle.optJSONObject("youtube") else null
    if (ytObj != null) {
        val cookie = ytObj.optNonNullString("cookie").orEmpty()
        val accountsArr = ytObj.optJSONArray("accounts")
        if (accountsArr != null && accountsArr.length() > 0 && cookie.isNotBlank()) {
            // Mirrors LoginSyncStore.restoreYouTube: account rows go in BEFORE setCookie so
            // CommonRepositoryImpl writes the right yt-dlp cookie file when the cookie changes.
            accountRepository.getGoogleAccounts().firstOrNull()?.forEach { existing ->
                accountRepository.updateGoogleAccountUsed(existing.email, false).singleOrNull()
            }
            val parsedAccounts = parseGoogleAccounts(accountsArr)
            parsedAccounts.forEach { entity ->
                accountRepository.insertGoogleAccount(entity).firstOrNull()
            }
            val used = parsedAccounts.firstOrNull { it.isUsed } ?: parsedAccounts.firstOrNull()
            dataStoreManager.putString("AccountName", used?.name.orEmpty())
            dataStoreManager.putString("AccountThumbUrl", used?.thumbnailUrl.orEmpty())
            used?.netscapeCookie?.let { netscape ->
                commonRepository.writeTextToFile(netscape, "${getFileDir()}/ytdlp-cookie.txt")
            }
            ytObj.optNonNullString("dataSyncId")?.let { dataStoreManager.setDataSyncId(it) }
            val pageId = ytObj.optNonNullString("pageId")
            val authUser = ytObj.optInt("authUser", 0)
            dataStoreManager.setCookie(cookie, pageId, authUser)
            dataStoreManager.setLoggedIn(true)
            Logger.i("Auth", "YouTube: signed in through TV QR Login Sync, ${parsedAccounts.size} account(s)")
            restored += "YOUTUBE"
        } else if (cookie.isNotBlank()) {
            val normalized = normalizeCookieInput(cookie)
            if (normalized.isNotBlank() && onFallbackYouTubeCookie(normalized)) {
                restored += "YOUTUBE"
            }
        }
    }

    val spotifySpDc = bundle.optNonNullString("spotifySpDc")?.let { extractSpotifySpDc(it) }.orEmpty()
    if (spotifySpDc.isNotBlank()) {
        dataStoreManager.setSpdc(spotifySpDc)
        dataStoreManager.setSpotifyPersonalToken("")
        dataStoreManager.setSpotifyPersonalTokenExpires(0)
        Logger.i("Auth", "Spotify: signed in through TV QR Login Sync")
        restored += "SPOTIFY"
    }

    val lastfmObj = if (bundle.has("lastfm") && !bundle.isNull("lastfm")) bundle.optJSONObject("lastfm") else null
    val lastfmKey = lastfmObj?.optNonNullString("sessionKey").orEmpty()
    if (lastfmKey.isNotBlank()) {
        val username = lastfmObj?.optNonNullString("username").orEmpty()
        dataStoreManager.setLastfmSession(sessionKey = lastfmKey, username = username)
        Logger.i("Auth", "Last.fm: signed in through TV QR Login Sync")
        restored += "LASTFM"
    }

    return restored
}

private fun parseGoogleAccounts(array: JSONArray): List<GoogleAccountEntity> =
    buildList {
        for (i in 0 until array.length()) {
            val obj = array.optJSONObject(i) ?: continue
            val email = obj.optNonNullString("email") ?: continue
            add(
                GoogleAccountEntity(
                    email = email,
                    name = obj.optNonNullString("name").orEmpty(),
                    thumbnailUrl = obj.optNonNullString("thumbnailUrl").orEmpty(),
                    pageId = obj.optNonNullString("pageId"),
                    authUser = obj.optInt("authUser", 0),
                    cache = obj.optNonNullString("cache"),
                    isUsed = obj.optBoolean("isUsed", false),
                    netscapeCookie = obj.optNonNullString("netscapeCookie"),
                ),
            )
        }
    }

private fun JSONObject.optNonNullString(key: String): String? =
    if (!has(key) || isNull(key)) null else optString(key).takeIf { it.isNotEmpty() }

@Composable
private fun TvQrCodeCanvas(
    text: String,
    modifier: Modifier = Modifier,
) {
    val matrix =
        remember(text) {
            QRCodeWriter().encode(
                text,
                BarcodeFormat.QR_CODE,
                0,
                0,
                mapOf(
                    EncodeHintType.MARGIN to 2,
                    EncodeHintType.ERROR_CORRECTION to ErrorCorrectionLevel.M,
                ),
            )
        }
    Canvas(
        modifier
            .clip(RoundedCornerShape(16.dp))
            .background(Color.White)
            .padding(12.dp),
    ) {
        val cell = size.minDimension / matrix.width
        for (y in 0 until matrix.height) {
            for (x in 0 until matrix.width) {
                if (matrix[x, y]) {
                    drawRect(
                        color = Color.Black,
                        topLeft = Offset(x * cell, y * cell),
                        size = Size(cell + 0.5f, cell + 0.5f),
                    )
                }
            }
        }
    }
}

private class TvQrLoginServer {
    data class SessionCredentials(
        val token: String,
        val keyBase64: String,
    )

    data class SessionInfo(
        val port: Int,
        val token: String,
        val keyBase64: String,
    )

    private val random = SecureRandom()
    private var server: EmbeddedServer<*, *>? = null

    @Volatile
    var currentPort: Int = 0
        private set

    @Volatile
    var currentToken: String = ""
        private set

    @Volatile
    private var currentKey: ByteArray = ByteArray(0)

    @Volatile
    var currentKeyBase64: String = ""
        private set

    @Volatile
    private var completed: Boolean = false

    @Volatile
    private var failedAttempts: Int = 0

    @Volatile
    private var lockedUntilMs: Long = 0L

    fun rotateCredentials(): SessionCredentials {
        val token = generateShortToken(random)
        val key = ByteArray(LOGIN_SYNC_KEY_BYTES).also(random::nextBytes)
        val b64 = Base64.UrlSafe.encode(key)
        currentToken = token
        currentKey = key
        currentKeyBase64 = b64
        completed = false
        failedAttempts = 0
        lockedUntilMs = 0L
        return SessionCredentials(token, b64)
    }

    suspend fun start(
        onNativeHello: () -> Unit,
        onNativeCancel: () -> Unit,
        onNativeBundleSubmitted: suspend (bundleJson: String) -> List<String>,
        onBrowserSubmitted: suspend (youtubeCookie: String, spotifySpDc: String) -> Triple<Boolean, String, List<String>>,
    ): SessionInfo {
        stop()
        val creds = rotateCredentials()
        val http =
            try {
                buildServer(PREFERRED_PORT, onNativeHello, onNativeCancel, onNativeBundleSubmitted, onBrowserSubmitted).also { it.startSuspend(wait = false) }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Throwable) {
                Logger.w(TAG, "Preferred port $PREFERRED_PORT unavailable (${e.message}), falling back to ephemeral port")
                buildServer(0, onNativeHello, onNativeCancel, onNativeBundleSubmitted, onBrowserSubmitted).also { it.startSuspend(wait = false) }
            }
        server = http
        val port = http.engine.resolvedConnectors().first().port
        currentPort = port
        Logger.i(TAG, "Started TV QR login server on port $port (native LoginSync YT/Spotify/Last.fm + browser HTTP)")
        return SessionInfo(port = port, token = creds.token, keyBase64 = creds.keyBase64)
    }

    private fun buildServer(
        port: Int,
        onNativeHello: () -> Unit,
        onNativeCancel: () -> Unit,
        onNativeBundleSubmitted: suspend (bundleJson: String) -> List<String>,
        onBrowserSubmitted: suspend (youtubeCookie: String, spotifySpDc: String) -> Triple<Boolean, String, List<String>>,
    ): EmbeddedServer<*, *> =
        embeddedServer(CIO, port = port, host = "0.0.0.0") {
            routing {
                // === Native SimpMusic encrypted LoginSync v1 endpoints (YouTube, Spotify, Last.fm) ===
                post("/v1/hello") {
                    if (completed) {
                        call.respond(HttpStatusCode.Gone)
                        return@post
                    }
                    val plain = openAesGcm(currentKey, loginSyncAad("hello", reply = false), call.receive<ByteArray>())
                    if (plain == null) {
                        Logger.w(TAG, "Rejected /v1/hello: key mismatch")
                        call.respond(HttpStatusCode.Forbidden)
                        return@post
                    }
                    Logger.i(TAG, "Native /v1/hello accepted")
                    onNativeHello()
                    val deviceJson = """{"name":"SimpMusic TV","os":"Android TV"}""".encodeToByteArray()
                    call.respondBytes(
                        sealAesGcm(currentKey, loginSyncAad("hello", reply = true), deviceJson),
                        ContentType.Application.OctetStream,
                    )
                }

                post("/v1/cancel") {
                    val plain = openAesGcm(currentKey, loginSyncAad("cancel", reply = false), call.receive<ByteArray>())
                    if (plain == null) {
                        call.respond(HttpStatusCode.Forbidden)
                        return@post
                    }
                    onNativeCancel()
                    call.respondBytes(
                        sealAesGcm(currentKey, loginSyncAad("cancel", reply = true), "{}".encodeToByteArray()),
                        ContentType.Application.OctetStream,
                    )
                }

                post("/v1/logins") {
                    if (completed) {
                        call.respond(HttpStatusCode.Gone)
                        return@post
                    }
                    val plain = openAesGcm(currentKey, loginSyncAad("logins", reply = false), call.receive<ByteArray>())
                    if (plain == null) {
                        Logger.w(TAG, "Rejected /v1/logins: key mismatch")
                        call.respond(HttpStatusCode.Forbidden)
                        return@post
                    }
                    Logger.i(TAG, "Native /v1/logins payload received (${plain.size} bytes)")
                    try {
                        val restored = onNativeBundleSubmitted(plain.decodeToString())
                        if (restored.isNotEmpty()) {
                            completed = true
                            val servicesJson = JSONArray(restored).toString()
                            val ack = """{"services":$servicesJson}""".encodeToByteArray()
                            Logger.i(TAG, "Native /v1/logins restored services: $servicesJson")
                            call.respondBytes(
                                sealAesGcm(currentKey, loginSyncAad("logins", reply = true), ack),
                                ContentType.Application.OctetStream,
                            )
                        } else {
                            call.respond(HttpStatusCode.BadRequest)
                        }
                    } catch (e: CancellationException) {
                        throw e
                    } catch (e: Throwable) {
                        Logger.e(TAG, "Failed handling /v1/logins", e)
                        call.respond(HttpStatusCode.InternalServerError)
                    }
                }

                // === Phone browser fallback endpoints (same-origin only — no wildcard CORS) ===
                get("/ping") {
                    call.addSecurityHeaders()
                    call.respondText(
                        JSONObject().put("ok", true).put("completed", completed).toString(),
                        ContentType.Application.Json,
                        HttpStatusCode.OK,
                    )
                }
                get("/") {
                    call.addSecurityHeaders()
                    val lang = call.request.queryParameters["lang"].orEmpty().ifBlank { "pl" }
                    call.respondText(
                        text = buildLoginPageHtml(prefillToken = call.request.queryParameters["token"].orEmpty(), lang = lang),
                        contentType = ContentType.Text.Html.withParameter("charset", "utf-8"),
                    )
                }
                get("/login") {
                    call.addSecurityHeaders()
                    val lang = call.request.queryParameters["lang"].orEmpty().ifBlank { "pl" }
                    call.respondText(
                        text = buildLoginPageHtml(prefillToken = call.request.queryParameters["token"].orEmpty(), lang = lang),
                        contentType = ContentType.Text.Html.withParameter("charset", "utf-8"),
                    )
                }
                post("/submit") {
                    call.addSecurityHeaders()
                    try {
                        Logger.i(TAG, "POST /submit received from browser")
                        val now = System.currentTimeMillis()
                        if (now < lockedUntilMs) {
                            call.respondText(
                                JSONObject().put("ok", false).put("error", "Zbyt wiele błędnych prób. Odczekaj minutę lub wygeneruj nowy kod na TV.").toString(),
                                ContentType.Application.Json,
                                HttpStatusCode.TooManyRequests,
                            )
                            return@post
                        }
                        if (completed) {
                            call.respondText(
                                JSONObject().put("ok", false).put("error", "Sesja już została zakończona. Otwórz ekran logowania na TV ponownie.").toString(),
                                ContentType.Application.Json,
                                HttpStatusCode.Gone,
                            )
                            return@post
                        }
                        val body = call.receiveText()
                        val ct = call.request.contentType()
                        val (providedToken, ytCookie, spotifySpDc) =
                            if (ct.match(ContentType.Application.FormUrlEncoded)) {
                                parseFormBody(body)
                            } else {
                                val json =
                                    runCatching { JSONObject(body) }.getOrNull()
                                        ?: run {
                                            call.respondText(
                                                JSONObject().put("ok", false).put("error", "Nieprawidłowe żądanie JSON.").toString(),
                                                ContentType.Application.Json,
                                                HttpStatusCode.BadRequest,
                                            )
                                            return@post
                                        }
                                Triple(
                                    json.optString("token").trim().uppercase(),
                                    json.optString("cookie").trim(),
                                    json.optString("spotifySpDc").trim(),
                                )
                            }
                        if (!MessageDigest.isEqual(providedToken.encodeToByteArray(), currentToken.encodeToByteArray())) {
                            failedAttempts++
                            if (failedAttempts >= 5) {
                                lockedUntilMs = System.currentTimeMillis() + 60_000L
                                failedAttempts = 0
                            }
                            Logger.w(TAG, "Rejected /submit: token mismatch")
                            call.respondText(
                                JSONObject().put("ok", false).put("error", "Nieprawidłowy kod parowania. Sprawdź aktualny kod na ekranie TV.").toString(),
                                ContentType.Application.Json,
                                HttpStatusCode.Forbidden,
                            )
                            return@post
                        }
                        failedAttempts = 0
                        val (ok, message, saved) = onBrowserSubmitted(ytCookie, spotifySpDc)
                        if (ok) {
                            completed = true
                            Logger.i(TAG, "Browser QR login succeeded: $saved")
                            call.respondText(
                                JSONObject().put("ok", true).put("message", message).put("services", JSONArray(saved)).toString(),
                                ContentType.Application.Json,
                                HttpStatusCode.OK,
                            )
                        } else {
                            Logger.w(TAG, "Browser QR login rejected: $message")
                            call.respondText(
                                JSONObject().put("ok", false).put("error", message).toString(),
                                ContentType.Application.Json,
                                HttpStatusCode.BadRequest,
                            )
                        }
                    } catch (e: CancellationException) {
                        throw e
                    } catch (e: Throwable) {
                        Logger.e(TAG, "Error handling POST /submit", e)
                        call.respondText(
                            JSONObject().put("ok", false).put("error", e.message ?: "Błąd wewnętrzny serwera TV").toString(),
                            ContentType.Application.Json,
                            HttpStatusCode.InternalServerError,
                        )
                    }
                }
            }
        }

    suspend fun stop() {
        val http = server ?: return
        server = null
        withContext(NonCancellable + Dispatchers.IO) {
            runCatching { http.stopSuspend(gracePeriodMillis = 0, timeoutMillis = 500) }
        }
    }
}

private fun loginSyncAad(
    kind: String,
    reply: Boolean,
): ByteArray = "simpmusic-login-sync/v1/$kind/${if (reply) "reply" else "request"}".encodeToByteArray()

private fun sealAesGcm(
    key: ByteArray,
    aad: ByteArray,
    plain: ByteArray,
): ByteArray {
    val nonce = ByteArray(LOGIN_SYNC_NONCE_BYTES).also { SecureRandom().nextBytes(it) }
    val cipher = Cipher.getInstance("AES/GCM/NoPadding")
    cipher.init(Cipher.ENCRYPT_MODE, SecretKeySpec(key, "AES"), GCMParameterSpec(LOGIN_SYNC_TAG_BITS, nonce))
    cipher.updateAAD(aad)
    return nonce + cipher.doFinal(plain)
}

private fun openAesGcm(
    key: ByteArray,
    aad: ByteArray,
    sealed: ByteArray,
): ByteArray? {
    if (key.size != LOGIN_SYNC_KEY_BYTES || sealed.size < LOGIN_SYNC_NONCE_BYTES + LOGIN_SYNC_TAG_BITS / 8) return null
    return try {
        val cipher = Cipher.getInstance("AES/GCM/NoPadding")
        val spec = GCMParameterSpec(LOGIN_SYNC_TAG_BITS, sealed, 0, LOGIN_SYNC_NONCE_BYTES)
        cipher.init(Cipher.DECRYPT_MODE, SecretKeySpec(key, "AES"), spec)
        cipher.updateAAD(aad)
        cipher.doFinal(sealed, LOGIN_SYNC_NONCE_BYTES, sealed.size - LOGIN_SYNC_NONCE_BYTES)
    } catch (_: GeneralSecurityException) {
        null
    }
}

private fun ApplicationCall.addSecurityHeaders() {
    response.header(HttpHeaders.CacheControl, "no-store")
    response.header("X-Content-Type-Options", "nosniff")
    response.header("X-Frame-Options", "DENY")
}

private fun parseFormBody(body: String): Triple<String, String, String> {
    val map =
        body
            .split('&')
            .mapNotNull { pair ->
                val idx = pair.indexOf('=')
                if (idx <= 0) return@mapNotNull null
                val k = URLDecoder.decode(pair.substring(0, idx), "UTF-8")
                val v = URLDecoder.decode(pair.substring(idx + 1), "UTF-8")
                k to v
            }.toMap()
    return Triple(
        map["token"].orEmpty().trim().uppercase(),
        map["cookie"].orEmpty().trim(),
        map["spotifySpDc"].orEmpty().trim(),
    )
}

private fun generateShortToken(
    random: SecureRandom,
    length: Int = 6,
): String =
    buildString(length) {
        repeat(length) {
            append(CODE_ALPHABET[random.nextInt(CODE_ALPHABET.length)])
        }
    }

private fun findReachableIpv4Addresses(): List<TvLanAddress> =
    runCatching { NetworkInterface.getNetworkInterfaces()?.toList().orEmpty() }
        .getOrDefault(emptyList())
        .asSequence()
        .filter { runCatching { it.isUp && !it.isLoopback && !it.isVirtual }.getOrDefault(false) }
        .filterNot { nic -> HOST_ONLY_NIC_PREFIXES.any { nic.name.startsWith(it) } }
        .flatMap { nic ->
            nic.inetAddresses
                .asSequence()
                .filterIsInstance<Inet4Address>()
                .filterNot { it.isLinkLocalAddress }
                .mapNotNull { addr -> addr.hostAddress?.let { TvLanAddress(nic.displayName ?: nic.name, it) } }
        }.distinctBy { it.ip }
        .toList()

internal fun extractSpotifySpDc(raw: String): String {
    val trimmed = raw.trim()
    if (trimmed.isEmpty()) return ""

    if (trimmed.startsWith("[")) {
        runCatching {
            val array = Json.parseToJsonElement(trimmed) as? JsonArray
            array?.forEach { element ->
                val obj = element as? JsonObject ?: return@forEach
                val name = obj["name"]?.jsonPrimitive?.contentOrNull?.trim()
                if (name == "sp_dc") {
                    return obj["value"]?.jsonPrimitive?.contentOrNull?.trim().orEmpty()
                }
            }
        }
    }

    val lines = trimmed.lines().map { it.trim() }.filter { it.isNotEmpty() && !it.startsWith("#") }
    if (lines.any { it.split('\t').size >= 7 }) {
        lines.forEach { line ->
            val parts = line.split('\t')
            if (parts.size >= 7 && parts[5].trim() == "sp_dc") {
                return parts[6].trim()
            }
        }
    }

    val cleaned = trimmed.removePrefix("Cookie:").removePrefix("cookie:").trim()
    if (cleaned.contains("sp_dc=")) {
        return cleaned
            .split(';', '\n', '\r')
            .map { it.trim() }
            .firstOrNull { it.startsWith("sp_dc=") }
            ?.substringAfter("sp_dc=")
            ?.trim()
            .orEmpty()
    }

    // Bare sp_dc token value pasted directly
    return cleaned.takeIf { !it.contains('=') && !it.contains(' ') }.orEmpty()
}

internal fun normalizeCookieInput(raw: String): String {
    val trimmed = raw.trim()
    if (trimmed.isEmpty()) return ""

    if (trimmed.startsWith("[")) {
        runCatching {
            val array = Json.parseToJsonElement(trimmed) as? JsonArray
            if (array != null) {
                val pairs =
                    array.mapNotNull { element ->
                        val obj = element as? JsonObject ?: return@mapNotNull null
                        val name = obj["name"]?.jsonPrimitive?.contentOrNull?.trim().orEmpty()
                        val value = obj["value"]?.jsonPrimitive?.contentOrNull.orEmpty()
                        if (name.isNotEmpty()) "$name=$value" else null
                    }
                if (pairs.isNotEmpty()) return pairs.joinToString("; ")
            }
        }
    }

    val lines = trimmed.lines().map { it.trim() }.filter { it.isNotEmpty() && !it.startsWith("#") }
    if (lines.any { it.split('\t').size >= 7 }) {
        val pairs =
            lines.mapNotNull { line ->
                val parts = line.split('\t')
                if (parts.size >= 7 && parts[5].isNotBlank()) "${parts[5].trim()}=${parts[6].trim()}" else null
            }
        if (pairs.isNotEmpty()) return pairs.joinToString("; ")
    }

    return trimmed
        .removePrefix("Cookie:")
        .removePrefix("cookie:")
        .replace(Regex("[\\r\\n]+"), "; ")
        .trim()
}

private fun buildLoginPageHtml(
    prefillToken: String,
    lang: String,
): String {
    val safeToken = prefillToken.uppercase().filter { it.isLetterOrDigit() }.take(12)
    val isEn = lang.equals("en", ignoreCase = true)
    val title = if (isEn) "SimpMusic TV — Sign In (YT / Spotify)" else "SimpMusic TV — Logowanie (YT / Spotify)"
    val intro =
        if (isEn) {
            "Send your YouTube Music and/or Spotify session to the TV over your local Wi-Fi:"
        } else {
            "Prześlij sesję YouTube Music i/lub Spotify na telewizor w sieci lokalnej:"
        }
    val step1 = if (isEn) "Keep the QR login screen open on your TV." else "Zostaw otwarty ekran z kodem QR na TV."
    val step2 =
        if (isEn) {
            "Paste YouTube Music cookies and/or your Spotify <code>sp_dc</code> cookie (at least one)."
        } else {
            "Wklej cookies YouTube Music i/lub cookie Spotify <code>sp_dc</code> (wystarczy jedno z nich)."
        }
    val step3 =
        if (isEn) {
            "Tap <b>Sign in on TV</b>."
        } else {
            "Kliknij <b>Zaloguj na TV</b>."
        }
    val openYtBtn = if (isEn) "Open YouTube Music" else "Otwórz YouTube Music"
    val openSpBtn = if (isEn) "Open Spotify" else "Otwórz Spotify"
    val codeLabel = if (isEn) "Code shown on TV" else "Kod z ekranu telewizora"
    val cookieLabel = if (isEn) "YouTube Music cookies (optional)" else "Cookies YouTube Music (opcjonalnie)"
    val spdcLabel = if (isEn) "Spotify sp_dc cookie (optional)" else "Cookie Spotify sp_dc (opcjonalnie)"
    val submitBtn = if (isEn) "Sign in on TV" else "Zaloguj na TV"
    val sendingMsg = if (isEn) "Sending & saving on TV..." else "Wysyłanie i zapisywanie na TV..."
    val emptyErr = if (isEn) "Paste YouTube cookies and/or Spotify sp_dc." else "Wklej cookies YouTube Music i/lub Spotify sp_dc."
    val okFallback = if (isEn) "Signed in on TV! You can close this page." else "Zalogowano na TV! Możesz zamknąć stronę."
    val errConn =
        if (isEn) {
            "Cannot reach TV. Make sure the QR screen is still open and both devices share the same Wi-Fi."
        } else {
            "Nie można połączyć się z TV. Upewnij się, że ekran z kodem QR jest otwarty i oba urządzenia są w tej samej sieci Wi-Fi."
        }
    return """
        <!doctype html>
        <html lang="${if (isEn) "en" else "pl"}">
        <head>
          <meta charset="utf-8" />
          <meta name="viewport" content="width=device-width, initial-scale=1" />
          <title>$title</title>
          <style>
            * { box-sizing: border-box; }
            body { margin: 0; padding: 20px; font-family: system-ui, -apple-system, sans-serif; background: #121212; color: #f5f5f5; }
            .card { max-width: 480px; margin: 0 auto; background: #1e1e1e; border-radius: 16px; padding: 20px; border: 1px solid #333; }
            .top-row { display: flex; justify-content: space-between; align-items: center; gap: 8px; }
            .lang-switch a { color: #ccc; text-decoration: none; font-size: 12px; padding: 4px 8px; border-radius: 8px; border: 1px solid #444; margin-left: 4px; }
            .lang-switch a.active { border-color: #ffffff; color: #ffffff; }
            .links { display: flex; gap: 8px; margin-bottom: 6px; }
            .links a { flex: 1; }
            h1 { margin: 0; font-size: 18px; color: #ffffff; }
            p, li { font-size: 14px; line-height: 1.5; color: #d0d0d0; }
            ol { padding-left: 18px; margin: 10px 0 14px; }
            label { display: block; font-size: 13px; color: #bbb; margin: 12px 0 6px; }
            input, textarea { width: 100%; border-radius: 10px; border: 1px solid #444; background: #121212; color: #fff; padding: 12px; font-size: 14px; }
            input:focus, textarea:focus { outline: none; border-color: #ffffff; }
            textarea { min-height: 105px; font-family: monospace; font-size: 12px; }
            .btn { display: block; width: 100%; margin-top: 14px; padding: 12px; border: none; border-radius: 24px; font-size: 14px; font-weight: 600; background: #ffffff; color: #121212; cursor: pointer; }
            .btn-secondary { background: #2c2c2c; color: #fff; text-align: center; text-decoration: none; margin-top: 6px; font-size: 13px; padding: 10px; }
            .status { margin-top: 12px; font-size: 14px; min-height: 20px; line-height: 1.4; }
            .ok { color: #81c784; }
            .err { color: #ff6e96; }
          </style>
        </head>
        <body>
          <div class="card">
            <div class="top-row">
              <h1>$title</h1>
              <div class="lang-switch">
                <a href="/login?token=$safeToken&lang=pl" class="${if (!isEn) "active" else ""}">PL</a>
                <a href="/login?token=$safeToken&lang=en" class="${if (isEn) "active" else ""}">EN</a>
              </div>
            </div>
            <p>$intro</p>
            <ol><li>$step1</li><li>$step2</li><li>$step3</li></ol>
            <div class="links">
              <a class="btn btn-secondary" href="https://music.youtube.com" target="_blank">$openYtBtn</a>
              <a class="btn btn-secondary" href="https://open.spotify.com" target="_blank">$openSpBtn</a>
            </div>
            <form id="loginForm" action="/submit" method="POST">
              <label for="token">$codeLabel</label>
              <input id="token" name="token" value="$safeToken" placeholder="ABC123" autocomplete="off" required />
              <label for="cookie">$cookieLabel</label>
              <textarea id="cookie" name="cookie" placeholder="SAPISID=...; SID=...; HSID=... / JSON / Netscape"></textarea>
              <label for="spotifySpDc">$spdcLabel</label>
              <textarea id="spotifySpDc" name="spotifySpDc" style="min-height:70px" placeholder="sp_dc=AQB... / AQB... / JSON"></textarea>
              <button class="btn" type="submit" id="submitBtn">$submitBtn</button>
              <div class="status" id="status"></div>
            </form>
          </div>
          <script>
            const form = document.getElementById('loginForm');
            const statusEl = document.getElementById('status');
            const btn = document.getElementById('submitBtn');
            form.addEventListener('submit', async (e) => {
              e.preventDefault();
              const cookie = document.getElementById('cookie').value.trim();
              const spotifySpDc = document.getElementById('spotifySpDc').value.trim();
              if (!cookie && !spotifySpDc) {
                statusEl.className = 'status err';
                statusEl.textContent = '$emptyErr';
                return;
              }
              btn.disabled = true;
              statusEl.className = 'status';
              statusEl.textContent = '$sendingMsg';
              try {
                const res = await fetch('/submit', {
                  method: 'POST',
                  headers: { 'Content-Type': 'application/json' },
                  body: JSON.stringify({
                    token: document.getElementById('token').value.trim(),
                    cookie,
                    spotifySpDc,
                  }),
                  cache: 'no-store',
                });
                const data = await res.json();
                if (res.ok && data.ok) {
                  statusEl.className = 'status ok';
                  statusEl.textContent = data.message || '$okFallback';
                } else {
                  statusEl.className = 'status err';
                  statusEl.textContent = data.error || 'Error';
                  btn.disabled = false;
                }
              } catch (_) {
                statusEl.className = 'status err';
                statusEl.textContent = '$errConn';
                btn.disabled = false;
              }
            });
          </script>
        </body>
        </html>
    """.trimIndent()
}
