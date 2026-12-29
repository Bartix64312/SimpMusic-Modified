package com.maxrave.simpmusic.expect.ui

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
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
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import com.google.zxing.BarcodeFormat
import com.google.zxing.EncodeHintType
import com.google.zxing.qrcode.QRCodeWriter
import com.google.zxing.qrcode.decoder.ErrorCorrectionLevel
import com.maxrave.domain.mediaservice.handler.MediaPlayerHandler
import com.maxrave.domain.repository.SearchRepository
import com.maxrave.domain.utils.Resource
import com.maxrave.domain.utils.toListName
import com.maxrave.logger.Logger
import com.maxrave.simpmusic.extension.KeepScreenOn
import com.maxrave.simpmusic.ui.component.tvFocusRing
import com.maxrave.simpmusic.ui.theme.LocalTvFocusColor
import com.maxrave.simpmusic.ui.theme.typo
import com.maxrave.simpmusic.viewModel.SharedViewModel
import io.ktor.http.ContentType
import io.ktor.http.HttpHeaders
import io.ktor.http.HttpStatusCode
import io.ktor.server.cio.CIO
import io.ktor.server.engine.EmbeddedServer
import io.ktor.server.engine.embeddedServer
import io.ktor.server.request.receiveText
import io.ktor.server.response.header
import io.ktor.server.response.respondText
import io.ktor.server.routing.get
import io.ktor.server.routing.post
import io.ktor.server.routing.routing
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.flow.firstOrNull
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject
import org.koin.compose.koinInject
import java.net.Inet4Address
import java.net.InetAddress
import java.net.NetworkInterface
import java.security.MessageDigest
import java.security.SecureRandom
import java.util.concurrent.ConcurrentHashMap

private const val JAM_TAG = "JamSession"
private const val JAM_PORT = 48525
private const val JAM_ALPHABET = "ABCDEFGHJKLMNPQRSTUVWXYZ23456789"
private const val JAM_LIMIT_COUNT = 5
private const val JAM_LIMIT_WINDOW_MS = 5 * 60_000L
private val JAM_VIDEO_ID_REGEX = Regex("^[A-Za-z0-9_-]{6,20}$")

private fun isPrivateJamHost(host: String?): Boolean {
    val clean = host?.trim()?.substringBefore('%').orEmpty()
    if (clean.isEmpty()) return false
    val addr = runCatching { InetAddress.getByName(clean) }.getOrNull() ?: return false
    if (addr.isLoopbackAddress || addr.isSiteLocalAddress || addr.isLinkLocalAddress) return true
    val b = addr.address
    if (b.size == 4 && (b[0].toInt() and 0xFF) == 100 && (b[1].toInt() and 0xC0) == 64) return true
    if (b.size == 16 && (b[0].toInt() and 0xFE) == 0xFC) return true
    return false
}

@Composable
actual fun JamSessionDialog(onDismiss: () -> Unit) {
    KeepScreenOn()
    val searchRepository: SearchRepository = koinInject()
    val sharedViewModel: SharedViewModel = koinInject()
    val mediaHandler: MediaPlayerHandler = koinInject()
    val scope = rememberCoroutineScope()
    val accent = LocalTvFocusColor.current

    var ip by remember { mutableStateOf<String?>(null) }
    var port by remember { mutableIntStateOf(0) }
    var code by remember { mutableStateOf("") }
    var queuedCount by remember { mutableIntStateOf(0) }
    var errorText by remember { mutableStateOf<String?>(null) }
    var server by remember { mutableStateOf<EmbeddedServer<*, *>?>(null) }

    LaunchedEffect(Unit) {
        val localIp =
            withContext(Dispatchers.IO) {
                runCatching {
                    NetworkInterface
                        .getNetworkInterfaces()
                        ?.toList()
                        .orEmpty()
                        .filter { runCatching { it.isUp && !it.isLoopback }.getOrDefault(false) }
                        .flatMap { it.inetAddresses.toList() }
                        .filterIsInstance<Inet4Address>()
                        .firstOrNull { !it.isLoopbackAddress && it.isSiteLocalAddress }
                        ?.hostAddress
                }.getOrNull()
            }
        if (localIp == null) {
            errorText = "Brak lokalnego adresu IP Wi-Fi/LAN."
            return@LaunchedEffect
        }
        val rand = SecureRandom()
        val sessionCode = buildString(6) { repeat(6) { append(JAM_ALPHABET[rand.nextInt(JAM_ALPHABET.length)]) } }
        code = sessionCode
        val guestBuckets = ConcurrentHashMap<String, ArrayDeque<Long>>()

        fun createServer(targetPort: Int): EmbeddedServer<*, *> =
            embeddedServer(CIO, port = targetPort, host = "0.0.0.0") {
                routing {
                    get("/") {
                        call.response.header(HttpHeaders.CacheControl, "no-store")
                        call.response.header("X-Content-Type-Options", "nosniff")
                        call.response.header("X-Frame-Options", "DENY")
                        call.respondText(buildJamHtml(sessionCode), ContentType.Text.Html.withParameter("charset", "utf-8"))
                    }
                    get("/api/state") {
                        call.response.header(HttpHeaders.CacheControl, "no-store")
                        if (!isPrivateJamHost(call.request.local.remoteAddress)) {
                            call.respondText("""{"ok":false}""", ContentType.Application.Json, HttpStatusCode.Forbidden)
                            return@get
                        }
                        val tracks = mediaHandler.queueData.value?.data?.listTracks.orEmpty()
                        val currentIdx = mediaHandler.currentOrderIndex()
                        val cur = tracks.getOrNull(currentIdx)
                        val arr = JSONArray()
                        val start = (currentIdx + 1).coerceAtLeast(0)
                        for (i in start until (start + 15).coerceAtMost(tracks.size)) {
                            val t = tracks[i]
                            arr.put(
                                JSONObject()
                                    .put("title", t.title)
                                    .put("artist", t.artists?.toListName()?.joinToString(", ").orEmpty()),
                            )
                        }
                        call.respondText(
                            JSONObject()
                                .put("ok", true)
                                .put("nowTitle", cur?.title.orEmpty())
                                .put("nowArtist", cur?.artists?.toListName()?.joinToString(", ").orEmpty())
                                .put("upcoming", arr)
                                .toString(),
                            ContentType.Application.Json,
                        )
                    }
                    get("/api/search") {
                        call.response.header(HttpHeaders.CacheControl, "no-store")
                        val remoteIp = call.request.local.remoteAddress
                        if (!isPrivateJamHost(remoteIp)) {
                            call.respondText("""{"ok":false}""", ContentType.Application.Json, HttpStatusCode.Forbidden)
                            return@get
                        }
                        val provided = call.request.queryParameters["code"].orEmpty().trim().uppercase()
                        if (!MessageDigest.isEqual(provided.encodeToByteArray(), sessionCode.encodeToByteArray())) {
                            call.respondText("""{"ok":false,"error":"Invalid code"}""", ContentType.Application.Json, HttpStatusCode.Forbidden)
                            return@get
                        }
                        val q = call.request.queryParameters["q"].orEmpty().trim().take(100)
                        if (q.length < 2) {
                            call.respondText("""{"ok":true,"items":[]}""", ContentType.Application.Json)
                            return@get
                        }
                        val results =
                            runCatching {
                                searchRepository.getSearchDataSong(q).firstOrNull {
                                    it is Resource.Success || it is Resource.Error
                                }?.data.orEmpty()
                            }.getOrDefault(emptyList())
                        val arr = JSONArray()
                        results.take(12).forEach { s ->
                            arr.put(
                                JSONObject()
                                    .put("videoId", s.videoId)
                                    .put("title", s.title)
                                    .put("artist", s.artists?.joinToString(", ") { it.name }.orEmpty()),
                            )
                        }
                        call.respondText(JSONObject().put("ok", true).put("items", arr).toString(), ContentType.Application.Json)
                    }
                    post("/api/queue") {
                        call.response.header(HttpHeaders.CacheControl, "no-store")
                        val remoteIp = call.request.local.remoteAddress
                        if (!isPrivateJamHost(remoteIp)) {
                            call.respondText("""{"ok":false}""", ContentType.Application.Json, HttpStatusCode.Forbidden)
                            return@post
                        }
                        if (!call.request.headers["Origin"].isNullOrBlank() &&
                            !call.request.headers["Origin"].orEmpty().contains(localIp)
                        ) {
                            call.respondText("""{"ok":false,"error":"Origin blocked"}""", ContentType.Application.Json, HttpStatusCode.Forbidden)
                            return@post
                        }
                        try {
                            val json = JSONObject(call.receiveText().take(8_192))
                            val provided = json.optString("code").trim().uppercase()
                            if (!MessageDigest.isEqual(provided.encodeToByteArray(), sessionCode.encodeToByteArray())) {
                                call.respondText("""{"ok":false,"error":"Nieprawidłowy kod sesji."}""", ContentType.Application.Json, HttpStatusCode.Forbidden)
                                return@post
                            }
                            val now = System.currentTimeMillis()
                            val bucket = guestBuckets.computeIfAbsent(remoteIp) { ArrayDeque() }
                            val allowed =
                                synchronized(bucket) {
                                    while (bucket.isNotEmpty() && now - bucket.first() > JAM_LIMIT_WINDOW_MS) {
                                        bucket.removeFirst()
                                    }
                                    if (bucket.size >= JAM_LIMIT_COUNT) false else {
                                        bucket.addLast(now)
                                        true
                                    }
                                }
                            if (!allowed) {
                                call.respondText("""{"ok":false,"error":"Limit: maks. 5 utworów na 5 minut!"}""", ContentType.Application.Json, HttpStatusCode.TooManyRequests)
                                return@post
                            }
                            val videoId = json.optString("videoId").trim()
                            if (!JAM_VIDEO_ID_REGEX.matches(videoId)) {
                                call.respondText("""{"ok":false,"error":"Nieprawidłowy identyfikator utworu."}""", ContentType.Application.Json, HttpStatusCode.BadRequest)
                                return@post
                            }
                            val title = json.optString("title").trim().take(200)
                            val artist = json.optString("artist").trim().take(200)
                            withContext(Dispatchers.Main) {
                                sharedViewModel.queueSharedMediaItem(videoId = videoId, title = title, artist = artist)
                                queuedCount++
                            }
                            call.respondText(JSONObject().put("ok", true).put("message", "Dodano do kolejki!").toString(), ContentType.Application.Json)
                        } catch (e: Throwable) {
                            Logger.e(JAM_TAG, "POST /api/queue failed", e)
                            call.respondText("""{"ok":false,"error":"Błędne żądanie."}""", ContentType.Application.Json, HttpStatusCode.BadRequest)
                        }
                    }
                }
            }

        try {
            val http =
                try {
                    createServer(JAM_PORT).also { it.startSuspend(wait = false) }
                } catch (_: Throwable) {
                    createServer(0).also { it.startSuspend(wait = false) }
                }
            server = http
            port = http.engine.resolvedConnectors().first().port
            ip = localIp
        } catch (e: Throwable) {
            errorText = "Nie udało się uruchomić serwera imprezy: ${e.message}"
        }
    }

    DisposableEffect(Unit) {
        onDispose {
            val active = server
            server = null
            if (active != null) {
                scope.launch(Dispatchers.IO + NonCancellable) {
                    runCatching { active.stopSuspend(0, 500) }
                }
            }
        }
    }

    Dialog(
        onDismissRequest = onDismiss,
        properties = DialogProperties(usePlatformDefaultWidth = false),
    ) {
        Surface(
            shape = RoundedCornerShape(24.dp),
            color = Color(0xFF14141A),
            modifier = Modifier.fillMaxWidth(0.88f).padding(16.dp),
        ) {
            Row(
                modifier = Modifier.padding(28.dp),
                horizontalArrangement = Arrangement.spacedBy(28.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Box(modifier = Modifier.size(220.dp), contentAlignment = Alignment.Center) {
                    val activeIp = ip
                    when {
                        errorText != null -> Text(errorText.orEmpty(), color = Color(0xFFFF6E96), style = typo().bodySmall, textAlign = TextAlign.Center)
                        activeIp == null || port == 0 -> CircularProgressIndicator(color = accent)
                        else -> {
                            val url = "http://$activeIp:$port/?code=$code"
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
                            Canvas(Modifier.size(220.dp).clip(RoundedCornerShape(16.dp)).background(Color.White).padding(10.dp)) {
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
                Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    Text("Tryb Impreza (Jam Session)", style = typo().titleLarge, fontWeight = FontWeight.Bold, color = Color.White)
                    Text(
                        "Znajomi skanują kod QR aparatem w telefonie (bez instalowania aplikacji!) i mogą wyszukiwać oraz dorzucać piosenki do kolejki. Limit: 5 utworów / 5 min na osobę.",
                        style = typo().bodyMedium,
                        color = Color.White.copy(alpha = 0.78f),
                    )
                    if (ip != null && port > 0) {
                        Text(
                            "Adres: http://$ip:$port   •   Kod: $code",
                            fontFamily = FontFamily.Monospace,
                            fontSize = 14.sp,
                            color = accent,
                        )
                    }
                    Text("Dodano przez gości w tej sesji: $queuedCount", style = typo().labelSmall, color = Color.White.copy(alpha = 0.85f))
                    Spacer(Modifier.height(6.dp))
                    OutlinedButton(
                        onClick = onDismiss,
                        modifier = Modifier.tvFocusRing(shape = RoundedCornerShape(12.dp)),
                    ) {
                        Text("Zakończ sesję", color = Color.White)
                    }
                }
            }
        }
    }
}

private fun buildJamHtml(code: String): String {
    val safeCode = code.uppercase().filter { it.isLetterOrDigit() }.take(8)
    return """
<!DOCTYPE html>
<html lang="pl">
<head>
<meta charset="utf-8" />
<meta name="viewport" content="width=device-width,initial-scale=1" />
<title>SimpMusic — Impreza (Jam Session)</title>
<style>
  body { margin:0; font-family: system-ui, -apple-system, sans-serif; background:#0c0c12; color:#fff; padding:16px; }
  h1 { font-size:20px; margin:0 0 6px; color:#ff4081; }
  .sub { font-size:13px; color:#aaa; margin-bottom:14px; }
  .card { background:#181822; border-radius:14px; padding:12px; margin-bottom:12px; }
  input { width:100%; box-sizing:border-box; padding:12px; border-radius:10px; border:1px solid #333; background:#101018; color:#fff; font-size:15px; }
  button { background:#ff4081; color:#fff; border:0; border-radius:10px; padding:10px 14px; font-weight:600; cursor:pointer; }
  .row { display:flex; align-items:center; gap:10px; padding:8px 0; border-bottom:1px solid #242430; }
  .row:last-child { border-bottom:0; }
  .meta { flex:1; min-width:0; }
  .t { font-size:14px; font-weight:600; white-space:nowrap; overflow:hidden; text-overflow:ellipsis; }
  .a { font-size:12px; color:#aaa; white-space:nowrap; overflow:hidden; text-overflow:ellipsis; }
  #msg { font-size:13px; color:#ff80ab; min-height:18px; margin-top:8px; }
</style>
</head>
<body>
  <h1>SimpMusic — Impreza</h1>
  <div class="sub">Kod sesji: <b>$safeCode</b> • Limit: 5 utworów / 5 min</div>
  <div class="card">
    <div style="font-size:12px;color:#aaa">Teraz gra:</div>
    <div id="now" style="font-weight:700;margin-top:2px">—</div>
  </div>
  <div class="card">
    <div style="display:flex;gap:8px">
      <input id="q" placeholder="Szukaj piosenki..." />
      <button onclick="doSearch()">Szukaj</button>
    </div>
    <div id="msg"></div>
    <div id="results"></div>
  </div>
  <div class="card">
    <div style="font-size:12px;color:#aaa;margin-bottom:6px">W kolejce:</div>
    <div id="upcoming">—</div>
  </div>
<script>
const CODE = "$safeCode";
const esc = s => String(s || "").replace(/[&<>"']/g, c => ({"&":"&amp;","<":"&lt;",">":"&gt;",'"':"&quot;","'":"&#39;"}[c]));
async function refreshState() {
  try {
    const r = await fetch("/api/state");
    const d = await r.json();
    document.getElementById("now").textContent = d.nowTitle ? (d.nowTitle + (d.nowArtist ? " — " + d.nowArtist : "")) : "Brak aktywnego utworu";
    const u = (d.upcoming || []).map(x => '<div class="row"><div class="meta"><div class="t">'+esc(x.title)+'</div><div class="a">'+esc(x.artist)+'</div></div></div>').join("");
    document.getElementById("upcoming").innerHTML = u || "Pusto — dodaj coś!";
  } catch {}
}
async function doSearch() {
  const q = document.getElementById("q").value.trim();
  const msg = document.getElementById("msg");
  if (q.length < 2) return;
  msg.textContent = "Szukam...";
  try {
    const r = await fetch("/api/search?code=" + encodeURIComponent(CODE) + "&q=" + encodeURIComponent(q));
    const d = await r.json();
    msg.textContent = "";
    const html = (d.items || []).map((x, idx) =>
      '<div class="row"><div class="meta"><div class="t">'+esc(x.title)+'</div><div class="a">'+esc(x.artist)+'</div></div>' +
      '<button class="add-btn" data-idx="'+idx+'">+ Kolejka</button></div>'
    ).join("");
    const resEl = document.getElementById("results");
    resEl.innerHTML = html || "<div class='sub'>Brak wyników</div>";
    resEl.querySelectorAll(".add-btn").forEach(btn => {
      const item = d.items[Number(btn.dataset.idx)];
      if (item) btn.addEventListener("click", () => addTrack(item.videoId, item.title, item.artist));
    });
  } catch { msg.textContent = "Błąd połączenia z TV"; }
}
async function addTrack(videoId, title, artist) {
  const msg = document.getElementById("msg");
  try {
    const r = await fetch("/api/queue", {
      method:"POST", headers:{"Content-Type":"application/json"},
      body: JSON.stringify({ code: CODE, videoId, title, artist })
    });
    const d = await r.json();
    msg.textContent = d.ok ? ("Dodano: " + title) : (d.error || "Błąd");
    refreshState();
  } catch { msg.textContent = "Błąd wysyłania"; }
}
document.getElementById("q").addEventListener("keydown", e => { if (e.key === "Enter") doSearch(); });
refreshState();
setInterval(refreshState, 4000);
</script>
</body>
</html>
    """.trimIndent()
}
