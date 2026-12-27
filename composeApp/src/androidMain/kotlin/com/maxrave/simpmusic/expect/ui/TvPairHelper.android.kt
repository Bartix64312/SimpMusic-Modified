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
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CircularProgressIndicator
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
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import com.google.zxing.BarcodeFormat
import com.google.zxing.EncodeHintType
import com.google.zxing.qrcode.QRCodeWriter
import com.google.zxing.qrcode.decoder.ErrorCorrectionLevel
import com.maxrave.logger.Logger
import com.maxrave.simpmusic.extension.KeepScreenOn
import com.maxrave.simpmusic.ui.component.tvFocusRing
import com.maxrave.simpmusic.ui.theme.LocalTvFocusColor
import com.maxrave.simpmusic.ui.theme.typo
import io.ktor.http.ContentType
import io.ktor.http.HttpHeaders
import io.ktor.http.HttpMethod
import io.ktor.http.HttpStatusCode
import io.ktor.server.cio.CIO
import io.ktor.server.engine.EmbeddedServer
import io.ktor.server.engine.embeddedServer
import io.ktor.server.request.receiveText
import io.ktor.server.response.header
import io.ktor.server.response.respondText
import io.ktor.server.routing.get
import io.ktor.server.routing.options
import io.ktor.server.routing.post
import io.ktor.server.routing.routing
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.json.JSONObject
import java.net.Inet4Address
import java.net.NetworkInterface
import java.security.MessageDigest
import java.security.SecureRandom

private const val TAG = "TvPairHelper"
private const val PAIR_PORT = 48521
private const val PAIR_ALPHABET = "ABCDEFGHJKLMNPQRSTUVWXYZ23456789"
private val PAIR_HOST_ONLY_PREFIXES = listOf("docker", "br-", "veth", "virbr", "vboxnet", "vmnet", "podman", "cni")

/**
 * Android TV replacement for the camera QR scanner used by Library Sync pairing.
 * Opens a temporary LAN HTTP server (preferred port 48521) showing a QR code so the user can
 * paste the Desktop pairing invite JSON/code from their phone browser without needing a TV camera.
 */
@Composable
internal fun TvLibraryPairContent(
    onInviteReceived: (String) -> Boolean,
    onOpenQrLogin: () -> Unit,
    onClose: () -> Unit,
) {
    KeepScreenOn()
    val focusColor = LocalTvFocusColor.current
    val scope = rememberCoroutineScope()
    var port by remember { mutableIntStateOf(0) }
    var ip by remember { mutableStateOf<String?>(null) }
    var token by remember { mutableStateOf("") }
    var status by remember { mutableStateOf<String?>(null) }
    var server by remember { mutableStateOf<EmbeddedServer<*, *>?>(null) }
    var errorText by remember { mutableStateOf<String?>(null) }

    LaunchedEffect(Unit) {
        val localIp =
            withContext(Dispatchers.IO) {
                runCatching { NetworkInterface.getNetworkInterfaces()?.toList().orEmpty() }
                    .getOrDefault(emptyList())
                    .asSequence()
                    .filter { runCatching { it.isUp && !it.isLoopback && !it.isVirtual }.getOrDefault(false) }
                    .filterNot { nic -> PAIR_HOST_ONLY_PREFIXES.any { nic.name.startsWith(it) } }
                    .flatMap { nic ->
                        nic.inetAddresses
                            .asSequence()
                            .filterIsInstance<Inet4Address>()
                            .filterNot { it.isLinkLocalAddress }
                            .mapNotNull { it.hostAddress }
                    }.firstOrNull()
            }
        if (localIp == null) {
            errorText = "No local Wi-Fi/LAN address detected on TV."
            return@LaunchedEffect
        }
        val rand = SecureRandom()
        val code = buildString(6) { repeat(6) { append(PAIR_ALPHABET[rand.nextInt(PAIR_ALPHABET.length)]) } }
        token = code
        var failedAttempts = 0
        var lockedUntilMs = 0L

        fun createServer(targetPort: Int): EmbeddedServer<*, *> =
            embeddedServer(CIO, port = targetPort, host = "0.0.0.0") {
                routing {
                    get("/ping") {
                        call.response.header(HttpHeaders.CacheControl, "no-store")
                        call.response.header("X-Content-Type-Options", "nosniff")
                        call.respondText("""{"ok":true}""", ContentType.Application.Json)
                    }
                    get("/") {
                        call.response.header(HttpHeaders.CacheControl, "no-store")
                        call.response.header("X-Content-Type-Options", "nosniff")
                        call.response.header("X-Frame-Options", "DENY")
                        call.respondText(buildPairHtml(code), ContentType.Text.Html.withParameter("charset", "utf-8"))
                    }
                    post("/pair") {
                        call.response.header(HttpHeaders.CacheControl, "no-store")
                        call.response.header("X-Content-Type-Options", "nosniff")
                        try {
                            if (System.currentTimeMillis() < lockedUntilMs) {
                                call.respondText("""{"ok":false,"error":"Too many attempts. Wait 60 seconds."}""", ContentType.Application.Json, HttpStatusCode.TooManyRequests)
                                return@post
                            }
                            val json = JSONObject(call.receiveText())
                            val invite = json.optString("invite").trim()
                            val providedToken = json.optString("token").trim().uppercase()
                            if (!MessageDigest.isEqual(providedToken.encodeToByteArray(), code.encodeToByteArray())) {
                                failedAttempts++
                                if (failedAttempts >= 5) {
                                    lockedUntilMs = System.currentTimeMillis() + 60_000L
                                    failedAttempts = 0
                                }
                                call.respondText("""{"ok":false,"error":"Invalid pairing code."}""", ContentType.Application.Json, HttpStatusCode.Forbidden)
                                return@post
                            }
                            failedAttempts = 0
                            if (invite.isBlank()) {
                                call.respondText("""{"ok":false,"error":"Empty invite payload."}""", ContentType.Application.Json, HttpStatusCode.BadRequest)
                                return@post
                            }
                            val accepted = withContext(Dispatchers.Main) { onInviteReceived(invite) }
                            if (accepted) {
                                withContext(Dispatchers.Main) { status = "Pairing code received — connecting to Desktop..." }
                                call.respondText("""{"ok":true,"message":"Sent to TV! Check your TV screen to confirm pairing."}""", ContentType.Application.Json)
                            } else {
                                withContext(Dispatchers.Main) { status = "Code was not a valid SimpMusic Library Sync invite." }
                                call.respondText("""{"ok":false,"error":"Not a valid Library Sync pairing code."}""", ContentType.Application.Json, HttpStatusCode.BadRequest)
                            }
                        } catch (e: CancellationException) {
                            throw e
                        } catch (e: Throwable) {
                            Logger.e(TAG, "POST /pair failed", e)
                            call.respondText("""{"ok":false,"error":"Invalid request."}""", ContentType.Application.Json, HttpStatusCode.BadRequest)
                        }
                    }
                }
            }

        try {
            val http =
                try {
                    createServer(PAIR_PORT).also { it.startSuspend(wait = false) }
                } catch (_: Throwable) {
                    createServer(0).also { it.startSuspend(wait = false) }
                }
            server = http
            port = http.engine.resolvedConnectors().first().port
            ip = localIp
            Logger.i(TAG, "Started TV Library Pair server on port $port")
        } catch (e: Throwable) {
            Logger.e(TAG, "Failed to start pair server", e)
            errorText = "Failed to start local pairing server: ${e.message}"
        }
    }

    DisposableEffect(Unit) {
        onDispose {
            val active = server
            server = null
            if (active != null) {
                scope.launch(Dispatchers.IO + NonCancellable) {
                    runCatching { active.stopSuspend(gracePeriodMillis = 0, timeoutMillis = 500) }
                }
            }
        }
    }

    Row(
        modifier =
            Modifier
                .fillMaxWidth()
                .padding(horizontal = 32.dp, vertical = 20.dp),
        horizontalArrangement = Arrangement.spacedBy(32.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Box(
            modifier = Modifier.size(230.dp),
            contentAlignment = Alignment.Center,
        ) {
            val activeIp = ip
            when {
                errorText != null -> {
                    Text(errorText.orEmpty(), color = Color(0xFFFF6E96), style = typo().bodySmall, textAlign = TextAlign.Center)
                }

                activeIp == null || port == 0 -> {
                    CircularProgressIndicator(color = focusColor)
                }

                else -> {
                    val url = "http://$activeIp:$port/?token=$token"
                    val matrix =
                        remember(url) {
                            QRCodeWriter().encode(
                                url,
                                BarcodeFormat.QR_CODE,
                                0,
                                0,
                                mapOf(EncodeHintType.MARGIN to 2, EncodeHintType.ERROR_CORRECTION to ErrorCorrectionLevel.M),
                            )
                        }
                    Canvas(
                        Modifier
                            .fillMaxSize()
                            .clip(RoundedCornerShape(16.dp))
                            .background(Color.White)
                            .padding(10.dp),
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
                }
            }
        }

        Column(
            modifier = Modifier.weight(1f),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Text("Pair Library from Phone (No TV camera needed)", style = typo().titleMedium, color = Color.White)
            Text(
                "1. Scan this QR code with your phone (same Wi-Fi).\n" +
                    "2. Paste the SimpMusic Desktop Library Sync QR code text/JSON.\n" +
                    "3. Tap Send — TV will pair directly using the encrypted sync protocol.",
                style = typo().bodyMedium,
                color = Color.White.copy(alpha = 0.8f),
            )
            if (ip != null && port > 0) {
                Row(
                    horizontalArrangement = Arrangement.spacedBy(12.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    modifier =
                        Modifier
                            .clip(RoundedCornerShape(12.dp))
                            .background(Color.White.copy(alpha = 0.08f))
                            .border(1.dp, focusColor.copy(alpha = 0.5f), RoundedCornerShape(12.dp))
                            .padding(horizontal = 14.dp, vertical = 8.dp),
                ) {
                    Text(
                        "http://$ip:$port  •  $token",
                        style = typo().labelMedium.copy(fontFamily = FontFamily.Monospace, fontWeight = FontWeight.Bold),
                        color = focusColor,
                    )
                }
            }
            status?.let {
                Text(it, style = typo().bodySmall, color = focusColor)
            }
            Spacer(Modifier.height(4.dp))
            Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                Button(
                    onClick = onOpenQrLogin,
                    colors = ButtonDefaults.buttonColors(containerColor = focusColor, contentColor = Color(0xFF101012)),
                    modifier = Modifier.tvFocusRing(shape = RoundedCornerShape(24.dp)),
                ) {
                    Text("Prześlij YT / Spotify (QR)", style = typo().labelLarge)
                }
                OutlinedButton(
                    onClick = onClose,
                    modifier = Modifier.tvFocusRing(shape = RoundedCornerShape(24.dp)),
                ) {
                    Text("Close", color = Color.White, style = typo().labelLarge)
                }
            }
        }
    }
}

private fun buildPairHtml(code: String): String =
    """
    <!doctype html>
    <html lang="en">
    <head>
      <meta charset="utf-8" />
      <meta name="viewport" content="width=device-width, initial-scale=1" />
      <title>SimpMusic TV — Pair Library</title>
      <style>
        * { box-sizing: border-box; }
        body { margin: 0; padding: 20px; font-family: system-ui, sans-serif; background: #121212; color: #f5f5f5; }
        .card { max-width: 480px; margin: 0 auto; background: #1e1e1e; border-radius: 16px; padding: 20px; border: 1px solid #333; }
        h1 { margin: 0 0 8px; font-size: 19px; color: #fff; }
        p { font-size: 14px; color: #ccc; line-height: 1.5; }
        label { display: block; font-size: 13px; color: #bbb; margin: 12px 0 6px; }
        input, textarea { width: 100%; border-radius: 10px; border: 1px solid #444; background: #121212; color: #fff; padding: 12px; font-size: 14px; }
        input:focus, textarea:focus { outline: none; border-color: #fff; }
        textarea { min-height: 120px; font-family: monospace; font-size: 12px; }
        .btn { display: block; width: 100%; margin-top: 14px; padding: 13px; border: none; border-radius: 24px; font-size: 15px; font-weight: 600; background: #fff; color: #121212; cursor: pointer; }
        .status { margin-top: 12px; font-size: 14px; min-height: 20px; }
        .ok { color: #81c784; }
        .err { color: #ff6e96; }
      </style>
    </head>
    <body>
      <div class="card">
        <h1>SimpMusic TV — Pair Library</h1>
        <p>Paste the pairing invite string/JSON decoded from your SimpMusic Desktop QR code to pair your TV library without a camera.</p>
        <form id="f">
          <label for="token">TV Code</label>
          <input id="token" value="$code" required />
          <label for="invite">Desktop Pairing Invite (QR text / JSON)</label>
          <textarea id="invite" placeholder="simpmusic://pair?... or JSON" required></textarea>
          <button class="btn" type="submit" id="b">Send to TV</button>
          <div class="status" id="s"></div>
        </form>
      </div>
      <script>
        document.getElementById('f').addEventListener('submit', async (e) => {
          e.preventDefault();
          const b = document.getElementById('b'), s = document.getElementById('s');
          b.disabled = true; s.className = 'status'; s.textContent = 'Sending...';
          try {
            const res = await fetch('/pair', {
              method: 'POST',
              headers: { 'Content-Type': 'application/json' },
              body: JSON.stringify({
                token: document.getElementById('token').value.trim(),
                invite: document.getElementById('invite').value.trim(),
              }),
            });
            const data = await res.json();
            if (res.ok && data.ok) { s.className = 'status ok'; s.textContent = data.message; }
            else { s.className = 'status err'; s.textContent = data.error || 'Error'; b.disabled = false; }
          } catch (_) {
            s.className = 'status err'; s.textContent = 'Connection lost — keep the TV pairing screen open.'; b.disabled = false;
          }
        });
      </script>
    </body>
    </html>
    """.trimIndent()
