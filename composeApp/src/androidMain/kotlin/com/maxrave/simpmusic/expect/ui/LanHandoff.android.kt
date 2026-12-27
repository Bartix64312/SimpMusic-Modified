package com.maxrave.simpmusic.expect.ui

import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Build
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.LocalContext
import com.maxrave.domain.mediaservice.handler.MediaPlayerHandler
import com.maxrave.domain.mediaservice.handler.PlayerEvent
import com.maxrave.domain.mediaservice.handler.SimpleMediaState
import com.maxrave.logger.Logger
import com.maxrave.simpmusic.expect.isTvDevice
import io.ktor.http.ContentType
import io.ktor.http.HttpStatusCode
import io.ktor.server.cio.CIO
import io.ktor.server.engine.EmbeddedServer
import io.ktor.server.engine.embeddedServer
import io.ktor.server.request.receiveText
import io.ktor.server.response.respondText
import io.ktor.server.routing.get
import io.ktor.server.routing.post
import io.ktor.server.routing.routing
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.json.JSONObject
import org.koin.compose.koinInject
import java.io.OutputStreamWriter
import java.net.DatagramPacket
import java.net.DatagramSocket
import java.net.HttpURLConnection
import java.net.InetAddress
import java.net.InetSocketAddress
import java.net.MulticastSocket
import java.net.NetworkInterface
import java.net.SocketException
import java.net.URL
import java.util.UUID
import java.util.concurrent.ConcurrentHashMap
import kotlin.concurrent.thread

private const val TAG = "LanHandoff"
private const val HANDOFF_PORT = 48522
private const val HANDOFF_GROUP = "239.255.48.22"
private const val PROBE_MAGIC = "SMPLAY1?"
private const val REPLY_MAGIC = "SMPLAY1!"
private const val MAX_LAN_BODY_CHARS = 16 * 1024
private const val RATE_LIMIT_WINDOW_MS = 10_000L
private const val RATE_LIMIT_MAX_REQUESTS = 30
private val VIDEO_ID_REGEX = Regex("^[A-Za-z0-9_-]{6,20}$")

private fun isPrivateOrLoopbackHost(host: String?): Boolean {
    val clean = host?.trim()?.substringBefore('%').orEmpty()
    if (clean.isEmpty()) return false
    val addr = runCatching { InetAddress.getByName(clean) }.getOrNull() ?: return false
    if (addr.isLoopbackAddress || addr.isSiteLocalAddress || addr.isLinkLocalAddress) return true
    val b = addr.address
    // RFC 6598 Tailscale CGNAT range: 100.64.0.0/10
    if (b.size == 4 && (b[0].toInt() and 0xFF) == 100 && (b[1].toInt() and 0xC0) == 64) return true
    // IPv6 ULA: fc00::/7
    if (b.size == 16 && (b[0].toInt() and 0xFE) == 0xFC) return true
    return false
}

private fun sanitizeThumbUrl(raw: String): String {
    val trimmed = raw.trim().take(512)
    return if (trimmed.startsWith("https://", ignoreCase = true) || trimmed.startsWith("http://", ignoreCase = true)) trimmed else ""
}

private object LanHandoffRuntime {
    @Volatile
    private var started = false

    @Volatile
    private var httpServer: EmbeddedServer<*, *>? = null

    @Volatile
    private var udpSocket: MulticastSocket? = null

    @Volatile
    var listeningPort: Int = HANDOFF_PORT
        private set

    @Volatile
    private var nowPlayingVideoId: String = ""

    @Volatile
    private var nowPlayingTitle: String = ""

    @Volatile
    private var nowPlayingArtist: String = ""

    @Volatile
    private var nowPlayingIsPlaying: Boolean = false

    @Volatile
    private var nowPlayingPositionMs: Long = 0L

    @Volatile
    private var nowPlayingDurationMs: Long = 0L

    private var appContext: Context? = null
    private var mediaHandlerRef: MediaPlayerHandler? = null
    @Volatile
    private var onPlayVideoRef: ((String, Long) -> Unit)? = null
    @Volatile
    private var onQueueTrackRef: ((String, String, String, String, Int) -> Unit)? = null
    private var deviceId: String = ""
    private var deviceName: String = ""
    private var deviceKind: String = "phone"
    private val runtimeScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val rateBuckets = ConcurrentHashMap<String, ArrayDeque<Long>>()

    private fun checkLanPostAllowed(remoteHost: String?, originHeader: String?): HttpStatusCode? {
        if (!isPrivateOrLoopbackHost(remoteHost)) return HttpStatusCode.Forbidden
        // Real SimpMusic apps never send a browser Origin header; reject browser CSRF attempts.
        if (!originHeader.isNullOrBlank()) return HttpStatusCode.Forbidden
        val key = remoteHost.orEmpty()
        val now = System.currentTimeMillis()
        val bucket = rateBuckets.computeIfAbsent(key) { ArrayDeque() }
        synchronized(bucket) {
            while (bucket.isNotEmpty() && now - bucket.first() > RATE_LIMIT_WINDOW_MS) {
                bucket.removeFirst()
            }
            if (bucket.size >= RATE_LIMIT_MAX_REQUESTS) return HttpStatusCode.TooManyRequests
            bucket.addLast(now)
        }
        return null
    }

    @Synchronized
    fun ensureStarted(
        context: Context,
        isTv: Boolean,
        mediaHandler: MediaPlayerHandler,
        onPlayVideo: (String, Long) -> Unit,
        onQueueTrack: (String, String, String, String, Int) -> Unit,
    ) {
        mediaHandlerRef = mediaHandler
        onPlayVideoRef = onPlayVideo
        onQueueTrackRef = onQueueTrack
        if (started) return
        started = true
        appContext = context.applicationContext
        val prefs = context.applicationContext.getSharedPreferences("simpmusic_lan_handoff", Context.MODE_PRIVATE)
        deviceId =
            prefs.getString("device_id", null)
                ?: UUID.randomUUID().toString().also { prefs.edit().putString("device_id", it).apply() }
        val model = Build.MODEL.orEmpty().ifBlank { if (isTv) "Android TV" else "Android" }
        val mfg = Build.MANUFACTURER.orEmpty().replaceFirstChar { it.uppercase() }
        deviceName = if (mfg.isNotBlank() && !model.startsWith(mfg, ignoreCase = true)) "$mfg $model" else model
        deviceKind = if (isTv) "tv" else "phone"

        runtimeScope.launch {
            mediaHandler.nowPlaying.collect { item ->
                nowPlayingVideoId = item?.mediaId.orEmpty()
                nowPlayingTitle = item?.metadata?.title.orEmpty()
                nowPlayingArtist = item?.metadata?.artist.orEmpty()
            }
        }
        runtimeScope.launch {
            mediaHandler.controlState.collect { state ->
                nowPlayingIsPlaying = state.isPlaying
            }
        }
        runtimeScope.launch {
            mediaHandler.simpleMediaState.collect { state ->
                when (state) {
                    is SimpleMediaState.Progress -> {
                        if (state.progress >= 0L) nowPlayingPositionMs = state.progress
                    }
                    is SimpleMediaState.Loading -> {
                        if (state.duration > 0L) nowPlayingDurationMs = state.duration
                    }
                    is SimpleMediaState.Ready -> {
                        if (state.duration > 0L) nowPlayingDurationMs = state.duration
                    }
                    else -> Unit
                }
            }
        }

        thread(isDaemon = true, name = "LanHandoff-Start") {
            startHttp()
            startUdpResponder()
        }
    }

    private fun statusJson(includeOk: Boolean): JSONObject =
        JSONObject().apply {
            if (includeOk) put("ok", true)
            put("id", deviceId)
            put("name", deviceName)
            put("kind", deviceKind)
            put("port", listeningPort)
            put("nowPlayingVideoId", nowPlayingVideoId)
            put("nowPlayingTitle", nowPlayingTitle)
            put("nowPlayingArtist", nowPlayingArtist)
            put("nowPlayingIsPlaying", nowPlayingIsPlaying)
            put("nowPlayingPositionMs", nowPlayingPositionMs)
            put("nowPlayingDurationMs", nowPlayingDurationMs)
        }

    private fun startHttp() {
        try {
            val server =
                try {
                    buildServer(HANDOFF_PORT).also { it.start(wait = false) }
                } catch (_: Throwable) {
                    buildServer(0).also { it.start(wait = false) }
                }
            httpServer = server
            listeningPort = HANDOFF_PORT
            Logger.i(TAG, "LAN Handoff HTTP server listening on port $listeningPort ($deviceName [$deviceKind])")
        } catch (e: Throwable) {
            Logger.e(TAG, "Failed to start LAN Handoff HTTP server", e)
        }
    }

    private fun buildServer(port: Int): EmbeddedServer<*, *> =
        embeddedServer(CIO, port = port, host = "0.0.0.0") {
            routing {
                get("/ping") {
                    if (!isPrivateOrLoopbackHost(call.request.local.remoteAddress)) {
                        call.respondText("""{"ok":false,"error":"LAN only"}""", ContentType.Application.Json, HttpStatusCode.Forbidden)
                        return@get
                    }
                    call.respondText(statusJson(includeOk = true).toString(), ContentType.Application.Json, HttpStatusCode.OK)
                }
                post("/v1/play") {
                    val denied = checkLanPostAllowed(call.request.local.remoteAddress, call.request.headers["Origin"])
                    if (denied != null) {
                        call.respondText("""{"ok":false,"error":"Rejected"}""", ContentType.Application.Json, denied)
                        return@post
                    }
                    try {
                        val raw = call.receiveText()
                        if (raw.length > MAX_LAN_BODY_CHARS) {
                            call.respondText("""{"ok":false,"error":"Payload too large"}""", ContentType.Application.Json, HttpStatusCode.PayloadTooLarge)
                            return@post
                        }
                        val json = JSONObject(raw)
                        val videoId = json.optString("videoId").trim()
                        val positionMs = json.optLong("positionMs", 0L).coerceAtLeast(0L)
                        if (!VIDEO_ID_REGEX.matches(videoId)) {
                            call.respondText("""{"ok":false,"error":"Invalid videoId"}""", ContentType.Application.Json, HttpStatusCode.BadRequest)
                            return@post
                        }
                        val playCallback = onPlayVideoRef
                        if (playCallback != null) {
                            withContext(Dispatchers.Main) {
                                playCallback(videoId, positionMs)
                            }
                            Logger.i(TAG, "Playing handoff track in-process: $videoId @ ${positionMs}ms")
                            call.respondText("""{"ok":true}""", ContentType.Application.Json, HttpStatusCode.OK)
                        } else {
                            val posSec = positionMs / 1000L
                            val uri =
                                if (posSec > 0L) {
                                    Uri.parse("simpmusic://watch?v=$videoId&t=$posSec")
                                } else {
                                    Uri.parse("simpmusic://watch?v=$videoId")
                                }
                            val ctx = appContext
                            if (ctx != null) {
                                val launch =
                                    Intent(Intent.ACTION_VIEW, uri).apply {
                                        setPackage(ctx.packageName)
                                        addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_SINGLE_TOP or Intent.FLAG_ACTIVITY_CLEAR_TOP)
                                    }
                                ctx.startActivity(launch)
                                Logger.i(TAG, "Opened handoff playback in SimpMusic: $uri")
                                call.respondText("""{"ok":true}""", ContentType.Application.Json, HttpStatusCode.OK)
                            } else {
                                call.respondText("""{"ok":false,"error":"No context"}""", ContentType.Application.Json, HttpStatusCode.InternalServerError)
                            }
                        }
                    } catch (e: Throwable) {
                        Logger.e(TAG, "POST /v1/play failed", e)
                        call.respondText("""{"ok":false,"error":"${e.message ?: "error"}"}""", ContentType.Application.Json, HttpStatusCode.BadRequest)
                    }
                }
                post("/v1/queue") {
                    val denied = checkLanPostAllowed(call.request.local.remoteAddress, call.request.headers["Origin"])
                    if (denied != null) {
                        call.respondText("""{"ok":false,"error":"Rejected"}""", ContentType.Application.Json, denied)
                        return@post
                    }
                    try {
                        val raw = call.receiveText()
                        if (raw.length > MAX_LAN_BODY_CHARS) {
                            call.respondText("""{"ok":false,"error":"Payload too large"}""", ContentType.Application.Json, HttpStatusCode.PayloadTooLarge)
                            return@post
                        }
                        val json = JSONObject(raw)
                        val videoId = json.optString("videoId").trim()
                        val title = json.optString("title").trim().take(256)
                        val artist = json.optString("artist").trim().take(256)
                        val thumbnail = sanitizeThumbUrl(json.optString("thumbnail"))
                        val durationSeconds = json.optInt("durationSeconds", 0).coerceIn(0, 86_400)
                        if (!VIDEO_ID_REGEX.matches(videoId)) {
                            call.respondText("""{"ok":false,"error":"Invalid videoId"}""", ContentType.Application.Json, HttpStatusCode.BadRequest)
                            return@post
                        }
                        val queueCallback = onQueueTrackRef
                        if (queueCallback != null) {
                            withContext(Dispatchers.Main) {
                                queueCallback(videoId, title, artist, thumbnail, durationSeconds)
                            }
                            Logger.i(TAG, "Queued remote track in-process: $videoId ($title)")
                            call.respondText("""{"ok":true}""", ContentType.Application.Json, HttpStatusCode.OK)
                        } else {
                            call.respondText("""{"ok":false,"error":"No queue handler"}""", ContentType.Application.Json, HttpStatusCode.ServiceUnavailable)
                        }
                    } catch (e: Throwable) {
                        Logger.e(TAG, "POST /v1/queue failed", e)
                        call.respondText("""{"ok":false,"error":"${e.message ?: "error"}"}""", ContentType.Application.Json, HttpStatusCode.BadRequest)
                    }
                }
                post("/v1/control") {
                    val denied = checkLanPostAllowed(call.request.local.remoteAddress, call.request.headers["Origin"])
                    if (denied != null) {
                        call.respondText("""{"ok":false,"error":"Rejected"}""", ContentType.Application.Json, denied)
                        return@post
                    }
                    try {
                        val raw = call.receiveText()
                        if (raw.length > MAX_LAN_BODY_CHARS) {
                            call.respondText("""{"ok":false,"error":"Payload too large"}""", ContentType.Application.Json, HttpStatusCode.PayloadTooLarge)
                            return@post
                        }
                        val json = JSONObject(raw)
                        val action = json.optString("action").trim().uppercase()
                        val handler = mediaHandlerRef
                        if (handler == null) {
                            call.respondText("""{"ok":false,"error":"No media handler"}""", ContentType.Application.Json, HttpStatusCode.ServiceUnavailable)
                            return@post
                        }
                        val event =
                            when (action) {
                                "PLAY_PAUSE" -> PlayerEvent.PlayPause
                                "NEXT" -> PlayerEvent.Next
                                "PREVIOUS" -> PlayerEvent.Previous
                                else -> {
                                    call.respondText("""{"ok":false,"error":"Unknown action"}""", ContentType.Application.Json, HttpStatusCode.BadRequest)
                                    return@post
                                }
                            }
                        withContext(Dispatchers.Main) {
                            handler.onPlayerEvent(event)
                        }
                        call.respondText("""{"ok":true}""", ContentType.Application.Json, HttpStatusCode.OK)
                    } catch (e: Throwable) {
                        Logger.e(TAG, "POST /v1/control failed", e)
                        call.respondText("""{"ok":false,"error":"${e.message ?: "error"}"}""", ContentType.Application.Json, HttpStatusCode.BadRequest)
                    }
                }
            }
        }

    private fun startUdpResponder() {
        val socket =
            try {
                MulticastSocket(HANDOFF_PORT).apply { reuseAddress = true }
            } catch (e: Exception) {
                Logger.w(TAG, "LAN Handoff UDP socket unavailable: ${e.message}")
                return
            }
        val group = InetSocketAddress(InetAddress.getByName(HANDOFF_GROUP), 0)
        runCatching { NetworkInterface.getNetworkInterfaces()?.toList().orEmpty() }
            .getOrDefault(emptyList())
            .filter { runCatching { it.isUp && it.supportsMulticast() && !it.isLoopback }.getOrDefault(false) }
            .forEach { nic -> runCatching { socket.joinGroup(group, nic) } }
        udpSocket = socket
        thread(isDaemon = true, name = "LanHandoff-UDP") {
            val buf = ByteArray(2048)
            while (!socket.isClosed) {
                val packet = DatagramPacket(buf, buf.size)
                try {
                    socket.receive(packet)
                } catch (_: SocketException) {
                    break
                }
                val msg = String(packet.data, packet.offset, packet.length, Charsets.UTF_8)
                if (msg.startsWith(PROBE_MAGIC)) {
                    val payload = (REPLY_MAGIC + statusJson(includeOk = false).toString()).toByteArray(Charsets.UTF_8)
                    runCatching {
                        socket.send(DatagramPacket(payload, payload.size, packet.socketAddress))
                    }
                }
            }
        }
    }

    suspend fun discoverDevices(): List<LanHandoffDevice> =
        withContext(Dispatchers.IO) {
            val found = ConcurrentHashMap<String, LanHandoffDevice>()
            runCatching {
                DatagramSocket().use { sock ->
                    sock.soTimeout = 700
                    sock.broadcast = true
                    val probe = PROBE_MAGIC.toByteArray(Charsets.UTF_8)
                    val targets =
                        listOf(
                            InetAddress.getByName(HANDOFF_GROUP),
                            InetAddress.getByName("255.255.255.255"),
                        )
                    targets.forEach { addr ->
                        runCatching { sock.send(DatagramPacket(probe, probe.size, addr, HANDOFF_PORT)) }
                    }
                    val deadline = System.currentTimeMillis() + 900L
                    val buf = ByteArray(2048)
                    while (System.currentTimeMillis() < deadline) {
                        try {
                            val packet = DatagramPacket(buf, buf.size)
                            sock.receive(packet)
                            val text = String(packet.data, packet.offset, packet.length, Charsets.UTF_8)
                            if (text.startsWith(REPLY_MAGIC)) {
                                val json = JSONObject(text.removePrefix(REPLY_MAGIC))
                                val id = json.optString("id")
                                val ip = packet.address?.hostAddress.orEmpty()
                                if (id.isNotBlank() && id != deviceId && ip.isNotBlank()) {
                                    found[id] =
                                        LanHandoffDevice(
                                            id = id,
                                            name = json.optString("name", "SimpMusic"),
                                            kind = json.optString("kind", "phone"),
                                            ip = ip,
                                            port = json.optInt("port", HANDOFF_PORT),
                                            nowPlayingVideoId = json.optString("nowPlayingVideoId"),
                                            nowPlayingTitle = json.optString("nowPlayingTitle"),
                                            nowPlayingArtist = json.optString("nowPlayingArtist"),
                                            nowPlayingIsPlaying = json.optBoolean("nowPlayingIsPlaying", false),
                                            nowPlayingPositionMs = json.optLong("nowPlayingPositionMs", 0L),
                                            nowPlayingDurationMs = json.optLong("nowPlayingDurationMs", 0L),
                                        )
                                }
                            }
                        } catch (_: Exception) {
                            break
                        }
                    }
                }
            }
            found.values.sortedBy { it.name.lowercase() }
        }
}

@Composable
actual fun LanHandoffHostEffect(
    onPlayVideo: (videoId: String, positionMs: Long) -> Unit,
    onQueueTrack: (videoId: String, title: String, artist: String, thumbnail: String, durationSeconds: Int) -> Unit,
) {
    val context = LocalContext.current
    val isTv = isTvDevice()
    val mediaHandler: MediaPlayerHandler = koinInject()
    LaunchedEffect(Unit) {
        LanHandoffRuntime.ensureStarted(context, isTv, mediaHandler, onPlayVideo, onQueueTrack)
    }
}

@Composable
actual fun rememberLanHandoffDevices(discover: Boolean): List<LanHandoffDevice> {
    var devices by remember { mutableStateOf<List<LanHandoffDevice>>(emptyList()) }
    LaunchedEffect(discover) {
        if (!discover) {
            devices = emptyList()
            return@LaunchedEffect
        }
        while (true) {
            devices = LanHandoffRuntime.discoverDevices()
            delay(2_500L)
        }
    }
    return devices
}

actual suspend fun sendPlaybackToLanDevice(
    device: LanHandoffDevice,
    videoId: String,
    title: String,
    artist: String,
    positionMs: Long,
): Boolean =
    withContext(Dispatchers.IO) {
        try {
            val conn = (URL("http://${device.ip}:${device.port}/v1/play").openConnection() as HttpURLConnection)
            conn.requestMethod = "POST"
            conn.connectTimeout = 4_000
            conn.readTimeout = 5_000
            conn.doOutput = true
            conn.setRequestProperty("Content-Type", "application/json; charset=utf-8")
            val body =
                JSONObject()
                    .put("videoId", videoId)
                    .put("title", title)
                    .put("artist", artist)
                    .put("positionMs", positionMs)
                    .toString()
            OutputStreamWriter(conn.outputStream, Charsets.UTF_8).use { it.write(body) }
            val ok = conn.responseCode in 200..299
            conn.disconnect()
            ok
        } catch (e: Throwable) {
            Logger.e(TAG, "Failed sending playback to ${device.name} (${device.ip}:${device.port})", e)
            false
        }
    }

actual suspend fun sendQueueToLanDevice(
    device: LanHandoffDevice,
    videoId: String,
    title: String,
    artist: String,
    thumbnail: String,
    durationSeconds: Int,
): Boolean =
    withContext(Dispatchers.IO) {
        try {
            val conn = (URL("http://${device.ip}:${device.port}/v1/queue").openConnection() as HttpURLConnection)
            conn.requestMethod = "POST"
            conn.connectTimeout = 4_000
            conn.readTimeout = 5_000
            conn.doOutput = true
            conn.setRequestProperty("Content-Type", "application/json; charset=utf-8")
            val body =
                JSONObject()
                    .put("videoId", videoId)
                    .put("title", title)
                    .put("artist", artist)
                    .put("thumbnail", thumbnail)
                    .put("durationSeconds", durationSeconds)
                    .toString()
            OutputStreamWriter(conn.outputStream, Charsets.UTF_8).use { it.write(body) }
            val ok = conn.responseCode in 200..299
            conn.disconnect()
            ok
        } catch (e: Throwable) {
            Logger.e(TAG, "Failed queuing track to ${device.name} (${device.ip}:${device.port})", e)
            false
        }
    }

actual suspend fun sendControlToLanDevice(
    device: LanHandoffDevice,
    action: LanControlAction,
): Boolean =
    withContext(Dispatchers.IO) {
        try {
            val conn = (URL("http://${device.ip}:${device.port}/v1/control").openConnection() as HttpURLConnection)
            conn.requestMethod = "POST"
            conn.connectTimeout = 3_000
            conn.readTimeout = 4_000
            conn.doOutput = true
            conn.setRequestProperty("Content-Type", "application/json; charset=utf-8")
            val body = JSONObject().put("action", action.name).toString()
            OutputStreamWriter(conn.outputStream, Charsets.UTF_8).use { it.write(body) }
            val ok = conn.responseCode in 200..299
            conn.disconnect()
            ok
        } catch (e: Throwable) {
            Logger.e(TAG, "Failed sending control $action to ${device.name} (${device.ip}:${device.port})", e)
            false
        }
    }
