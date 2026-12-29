package com.maxrave.simpmusic.expect.ui

import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import com.maxrave.domain.manager.DataStoreManager
import com.maxrave.domain.mediaservice.handler.MediaPlayerHandler
import com.maxrave.domain.utils.toListName
import java.security.MessageDigest
import java.util.Properties
import com.maxrave.domain.mediaservice.handler.PlayerEvent
import com.maxrave.domain.mediaservice.handler.SimpleMediaState
import com.maxrave.logger.Logger
import com.sun.net.httpserver.HttpExchange
import com.sun.net.httpserver.HttpServer
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.longOrNull
import kotlinx.serialization.json.put
import org.koin.compose.koinInject
import java.io.File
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

private const val TAG = "LanHandoffJVM"
private const val HANDOFF_PORT = 48522
private const val HANDOFF_GROUP = "239.255.48.22"
private const val PROBE_MAGIC = "SMPLAY1?"
private const val REPLY_MAGIC = "SMPLAY1!"
private const val MAX_LAN_BODY_CHARS = 16 * 1024
private const val RATE_LIMIT_WINDOW_MS = 10_000L
private const val RATE_LIMIT_MAX_REQUESTS = 30
private val VIDEO_ID_REGEX = Regex("^[A-Za-z0-9_-]{6,20}$")

private fun isPrivateOrLoopbackAddr(addr: InetAddress?): Boolean {
    if (addr == null) return false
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

private val lanJson = Json { ignoreUnknownKeys = true }

private object LanHandoffJvmRuntime {
    @Volatile
    private var started = false

    @Volatile
    private var httpServer: HttpServer? = null

    @Volatile
    private var udpSocket: MulticastSocket? = null

    @Volatile
    private var listeningPort: Int = HANDOFF_PORT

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

    private var mediaHandlerRef: MediaPlayerHandler? = null
    @Volatile
    private var onPlayVideoRef: ((String, Long) -> Unit)? = null
    @Volatile
    private var onQueueTrackRef: ((String, String, String, String, Int) -> Unit)? = null
    private var deviceId: String = ""
    private var deviceName: String = ""
    private val runtimeScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val rateBuckets = ConcurrentHashMap<String, ArrayDeque<Long>>()
    @Volatile
    private var serverPin: String = ""
    @Volatile
    private var pinFailedAttempts: Int = 0
    @Volatile
    private var pinLockedUntilMs: Long = 0L
    private val peerPins = ConcurrentHashMap<String, String>()
    private val pinsFile by lazy { File(System.getProperty("user.home"), ".simpmusic/lan-handoff-pins.properties") }

    fun setLocalPin(pin: String) {
        serverPin = pin.trim().take(16)
        pinFailedAttempts = 0
        pinLockedUntilMs = 0L
    }

    fun setPeerPin(
        peerId: String,
        pin: String,
    ) {
        val clean = pin.trim().take(16)
        if (clean.isEmpty()) peerPins.remove(peerId) else peerPins[peerId] = clean
        runCatching {
            pinsFile.parentFile?.mkdirs()
            val props = Properties()
            if (pinsFile.exists()) pinsFile.inputStream().use { props.load(it) }
            if (clean.isEmpty()) props.remove(peerId) else props.setProperty(peerId, clean)
            pinsFile.outputStream().use { props.store(it, "SimpMusic LAN PINs") }
        }
    }

    fun getPeerPin(peerId: String): String {
        peerPins[peerId]?.let { return it }
        val loaded =
            runCatching {
                if (!pinsFile.exists()) "" else Properties().apply { pinsFile.inputStream().use { load(it) } }.getProperty(peerId, "")
            }.getOrDefault("")
        if (loaded.isNotEmpty()) peerPins[peerId] = loaded
        return loaded
    }

    private fun getVolumePercent(): Int =
        mediaHandlerRef?.let { ((it.player.volume) * 100f).toInt().coerceIn(0, 100) } ?: -1

    private fun setVolumePercent(percent: Int): Boolean {
        val handler = mediaHandlerRef ?: return false
        return runCatching {
            handler.player.volume = (percent.coerceIn(0, 100) / 100f)
            true
        }.getOrDefault(false)
    }

    private fun checkLanPostAllowed(ex: HttpExchange): Int? {
        val addr = ex.remoteAddress?.address
        if (!isPrivateOrLoopbackAddr(addr)) return 403
        // Real SimpMusic apps never send a browser Origin header; reject browser CSRF attempts.
        if (!ex.requestHeaders.getFirst("Origin").isNullOrBlank()) return 403
        val key = addr?.hostAddress.orEmpty()
        val now = System.currentTimeMillis()
        val bucket = rateBuckets.computeIfAbsent(key) { ArrayDeque() }
        synchronized(bucket) {
            while (bucket.isNotEmpty() && now - bucket.first() > RATE_LIMIT_WINDOW_MS) {
                bucket.removeFirst()
            }
            if (bucket.size >= RATE_LIMIT_MAX_REQUESTS) return 429
            bucket.addLast(now)
        }
        val expectedPin = serverPin
        if (expectedPin.isNotEmpty()) {
            if (now < pinLockedUntilMs) return 429
            val supplied = ex.requestHeaders.getFirst("X-SimpMusic-Pin")?.trim().orEmpty()
            if (!MessageDigest.isEqual(supplied.encodeToByteArray(), expectedPin.encodeToByteArray())) {
                pinFailedAttempts++
                if (pinFailedAttempts >= 5) {
                    pinLockedUntilMs = now + 60_000L
                    pinFailedAttempts = 0
                }
                return 401
            }
            pinFailedAttempts = 0
        }
        return null
    }

    @Synchronized
    fun ensureStarted(
        mediaHandler: MediaPlayerHandler,
        onPlayVideo: (String, Long) -> Unit,
        onQueueTrack: (String, String, String, String, Int) -> Unit,
    ) {
        mediaHandlerRef = mediaHandler
        onPlayVideoRef = onPlayVideo
        onQueueTrackRef = onQueueTrack
        if (started) return
        started = true
        deviceId = loadOrCreateDeviceId()
        deviceName = resolveDeviceName()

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
                    is SimpleMediaState.Progress -> if (state.progress >= 0L) nowPlayingPositionMs = state.progress
                    is SimpleMediaState.Loading -> if (state.duration > 0L) nowPlayingDurationMs = state.duration
                    is SimpleMediaState.Ready -> if (state.duration > 0L) nowPlayingDurationMs = state.duration
                    else -> Unit
                }
            }
        }

        thread(isDaemon = true, name = "LanHandoffJVM-Start") {
            startHttp()
            startUdpResponder()
        }
    }

    private fun loadOrCreateDeviceId(): String {
        val dir = File(System.getProperty("user.home", "."), ".simpmusic")
        val file = File(dir, "lan-handoff-id")
        return runCatching {
            if (file.isFile) {
                file.readText(Charsets.UTF_8).trim().takeIf { it.isNotBlank() }
            } else {
                null
            }
        }.getOrNull() ?: UUID.randomUUID().toString().also { id ->
            runCatching {
                dir.mkdirs()
                file.writeText(id, Charsets.UTF_8)
            }
        }
    }

    private fun resolveDeviceName(): String {
        val host =
            runCatching { InetAddress.getLocalHost().hostName }.getOrNull().orEmpty().trim()
                .ifBlank { System.getenv("COMPUTERNAME").orEmpty().trim() }
                .ifBlank { System.getenv("HOSTNAME").orEmpty().trim() }
        val osShort =
            System.getProperty("os.name", "PC").let {
                when {
                    it.contains("Windows", ignoreCase = true) -> "Windows"
                    it.contains("Linux", ignoreCase = true) -> "Linux"
                    it.contains("Mac", ignoreCase = true) -> "macOS"
                    else -> it
                }
            }
        return if (host.isNotBlank()) host else "SimpMusic ($osShort)"
    }

    private fun statusJson(includeOk: Boolean): String =
        buildJsonObject {
            if (includeOk) put("ok", true)
            put("id", deviceId)
            put("name", deviceName)
            put("kind", "desktop")
            put("port", listeningPort)
            put("nowPlayingVideoId", nowPlayingVideoId)
            put("nowPlayingTitle", nowPlayingTitle)
            put("nowPlayingArtist", nowPlayingArtist)
            put("nowPlayingIsPlaying", nowPlayingIsPlaying)
            put("nowPlayingPositionMs", nowPlayingPositionMs)
            put("nowPlayingDurationMs", nowPlayingDurationMs)
            put("volumePercent", getVolumePercent())
            put("pinRequired", serverPin.isNotEmpty())
        }.toString()

    private fun startHttp() {
        try {
            val server =
                try {
                    HttpServer.create(InetSocketAddress("0.0.0.0", HANDOFF_PORT), 0)
                } catch (_: Throwable) {
                    HttpServer.create(InetSocketAddress("0.0.0.0", 0), 0)
                }
            listeningPort = server.address.port
            server.createContext("/ping") { ex ->
                if (!isPrivateOrLoopbackAddr(ex.remoteAddress?.address)) {
                    respondJson(ex, 403, """{"ok":false,"error":"LAN only"}""")
                    return@createContext
                }
                if (ex.requestMethod.equals("GET", ignoreCase = true)) {
                    respondJson(ex, 200, statusJson(includeOk = true))
                } else {
                    respondJson(ex, 405, """{"ok":false,"error":"Method not allowed"}""")
                }
            }
            server.createContext("/v1/play") { ex ->
                if (!ex.requestMethod.equals("POST", ignoreCase = true)) {
                    respondJson(ex, 405, """{"ok":false,"error":"Method not allowed"}""")
                    return@createContext
                }
                checkLanPostAllowed(ex)?.let { code ->
                    respondJson(ex, code, """{"ok":false,"error":"Rejected"}""")
                    return@createContext
                }
                try {
                    val body = ex.requestBody.bufferedReader(Charsets.UTF_8).use { it.readText() }
                    if (body.length > MAX_LAN_BODY_CHARS) {
                        respondJson(ex, 413, """{"ok":false,"error":"Payload too large"}""")
                        return@createContext
                    }
                    val obj = lanJson.parseToJsonElement(body).jsonObject
                    val videoId = obj["videoId"]?.jsonPrimitive?.content?.trim().orEmpty()
                    val positionMs = (obj["positionMs"]?.jsonPrimitive?.longOrNull ?: 0L).coerceAtLeast(0L)
                    if (!VIDEO_ID_REGEX.matches(videoId)) {
                        respondJson(ex, 400, """{"ok":false,"error":"Invalid videoId"}""")
                        return@createContext
                    }
                    val playCallback = onPlayVideoRef
                    if (playCallback != null) {
                        runtimeScope.launch(Dispatchers.Main) {
                            runCatching { playCallback(videoId, positionMs) }
                        }
                        Logger.i(TAG, "Playing handoff track in-process: $videoId @ ${positionMs}ms")
                        respondJson(ex, 200, """{"ok":true}""")
                    } else {
                        respondJson(ex, 503, """{"ok":false,"error":"No playback handler"}""")
                    }
                } catch (e: Throwable) {
                    Logger.e(TAG, "POST /v1/play failed", e)
                    respondJson(ex, 400, """{"ok":false,"error":"Bad request"}""")
                }
            }
            server.createContext("/v1/volume") { ex ->
                if (!isPrivateOrLoopbackAddr(ex.remoteAddress?.address)) {
                    respondJson(ex, 403, """{"ok":false,"error":"LAN only"}""")
                    return@createContext
                }
                if (ex.requestMethod.equals("GET", ignoreCase = true)) {
                    respondJson(ex, 200, buildJsonObject { put("ok", true); put("volumePercent", getVolumePercent()) }.toString())
                    return@createContext
                }
                if (!ex.requestMethod.equals("POST", ignoreCase = true)) {
                    respondJson(ex, 405, """{"ok":false,"error":"Method not allowed"}""")
                    return@createContext
                }
                checkLanPostAllowed(ex)?.let { code ->
                    respondJson(ex, code, """{"ok":false,"error":"Rejected"}""")
                    return@createContext
                }
                try {
                    val body = ex.requestBody.bufferedReader(Charsets.UTF_8).use { it.readText() }.take(MAX_LAN_BODY_CHARS)
                    val obj = lanJson.parseToJsonElement(body).jsonObject
                    val percent = (obj["volumePercent"]?.jsonPrimitive?.longOrNull ?: -1L).toInt().coerceIn(0, 100)
                    val ok = setVolumePercent(percent)
                    respondJson(ex, if (ok) 200 else 500, buildJsonObject { put("ok", ok); put("volumePercent", getVolumePercent()) }.toString())
                } catch (e: Throwable) {
                    respondJson(ex, 400, """{"ok":false,"error":"Bad request"}""")
                }
            }
            server.createContext("/v1/queue/remove") { ex ->
                if (!ex.requestMethod.equals("POST", ignoreCase = true)) {
                    respondJson(ex, 405, """{"ok":false,"error":"Method not allowed"}""")
                    return@createContext
                }
                checkLanPostAllowed(ex)?.let { code ->
                    respondJson(ex, code, """{"ok":false,"error":"Rejected"}""")
                    return@createContext
                }
                val handler = mediaHandlerRef ?: run {
                    respondJson(ex, 503, """{"ok":false}""")
                    return@createContext
                }
                try {
                    val body = ex.requestBody.bufferedReader(Charsets.UTF_8).use { it.readText() }.take(MAX_LAN_BODY_CHARS)
                    val obj = lanJson.parseToJsonElement(body).jsonObject
                    val idx = (obj["index"]?.jsonPrimitive?.longOrNull ?: -1L).toInt()
                    val vid = obj.optString("videoId").trim()
                    val list = handler.queueData.value?.data?.listTracks.orEmpty()
                    if (idx !in list.indices || (vid.isNotEmpty() && list[idx].videoId != vid)) {
                        respondJson(ex, 409, """{"ok":false,"error":"Index mismatch"}""")
                        return@createContext
                    }
                    runtimeScope.launch(Dispatchers.Main) { runCatching { handler.removeMediaItem(idx) } }
                    respondJson(ex, 200, """{"ok":true}""")
                } catch (e: Throwable) {
                    respondJson(ex, 400, """{"ok":false,"error":"Bad request"}""")
                }
            }
            server.createContext("/v1/queue/move") { ex ->
                if (!ex.requestMethod.equals("POST", ignoreCase = true)) {
                    respondJson(ex, 405, """{"ok":false,"error":"Method not allowed"}""")
                    return@createContext
                }
                checkLanPostAllowed(ex)?.let { code ->
                    respondJson(ex, code, """{"ok":false,"error":"Rejected"}""")
                    return@createContext
                }
                val handler = mediaHandlerRef ?: run {
                    respondJson(ex, 503, """{"ok":false}""")
                    return@createContext
                }
                try {
                    val body = ex.requestBody.bufferedReader(Charsets.UTF_8).use { it.readText() }.take(MAX_LAN_BODY_CHARS)
                    val obj = lanJson.parseToJsonElement(body).jsonObject
                    val from = (obj["from"]?.jsonPrimitive?.longOrNull ?: -1L).toInt()
                    val to = (obj["to"]?.jsonPrimitive?.longOrNull ?: -1L).toInt()
                    val list = handler.queueData.value?.data?.listTracks.orEmpty()
                    if (from !in list.indices || to !in list.indices || from == to) {
                        respondJson(ex, 400, """{"ok":false,"error":"Invalid indices"}""")
                        return@createContext
                    }
                    runtimeScope.launch(Dispatchers.Main) { runCatching { handler.swap(from, to) } }
                    respondJson(ex, 200, """{"ok":true}""")
                } catch (e: Throwable) {
                    respondJson(ex, 400, """{"ok":false,"error":"Bad request"}""")
                }
            }
            server.createContext("/v1/queue/play") { ex ->
                if (!ex.requestMethod.equals("POST", ignoreCase = true)) {
                    respondJson(ex, 405, """{"ok":false,"error":"Method not allowed"}""")
                    return@createContext
                }
                checkLanPostAllowed(ex)?.let { code ->
                    respondJson(ex, code, """{"ok":false,"error":"Rejected"}""")
                    return@createContext
                }
                val handler = mediaHandlerRef ?: run {
                    respondJson(ex, 503, """{"ok":false}""")
                    return@createContext
                }
                try {
                    val body = ex.requestBody.bufferedReader(Charsets.UTF_8).use { it.readText() }.take(MAX_LAN_BODY_CHARS)
                    val obj = lanJson.parseToJsonElement(body).jsonObject
                    val idx = (obj["index"]?.jsonPrimitive?.longOrNull ?: -1L).toInt()
                    val list = handler.queueData.value?.data?.listTracks.orEmpty()
                    if (idx !in list.indices) {
                        respondJson(ex, 400, """{"ok":false,"error":"Invalid index"}""")
                        return@createContext
                    }
                    runtimeScope.launch(Dispatchers.Main) { runCatching { handler.playMediaItemInMediaSource(idx) } }
                    respondJson(ex, 200, """{"ok":true}""")
                } catch (e: Throwable) {
                    respondJson(ex, 400, """{"ok":false,"error":"Bad request"}""")
                }
            }
            server.createContext("/v1/queue") { ex ->
                if (ex.requestMethod.equals("GET", ignoreCase = true)) {
                    if (!isPrivateOrLoopbackAddr(ex.remoteAddress?.address)) {
                        respondJson(ex, 403, """{"ok":false,"error":"LAN only"}""")
                        return@createContext
                    }
                    val handler = mediaHandlerRef
                    val tracks = handler?.queueData?.value?.data?.listTracks.orEmpty()
                    val currentIdx = handler?.currentOrderIndex() ?: -1
                    val start = (currentIdx.coerceAtLeast(0) - 1).coerceAtLeast(0)
                    val end = (start + 80).coerceAtMost(tracks.size)
                    val resp =
                        buildJsonObject {
                            put("ok", true)
                            put("currentIndex", currentIdx)
                            put("volumePercent", getVolumePercent())
                            put("pinRequired", serverPin.isNotEmpty())
                            put(
                                "items",
                                kotlinx.serialization.json.buildJsonArray {
                                    for (i in start until end) {
                                        val t = tracks[i]
                                        add(
                                            buildJsonObject {
                                                put("index", i)
                                                put("videoId", t.videoId)
                                                put("title", t.title)
                                                put("artist", t.artists?.toListName()?.joinToString(", ").orEmpty())
                                                put("isCurrent", i == currentIdx)
                                            },
                                        )
                                    }
                                },
                            )
                        }.toString()
                    respondJson(ex, 200, resp)
                    return@createContext
                }
                if (!ex.requestMethod.equals("POST", ignoreCase = true)) {
                    respondJson(ex, 405, """{"ok":false,"error":"Method not allowed"}""")
                    return@createContext
                }
                checkLanPostAllowed(ex)?.let { code ->
                    respondJson(ex, code, """{"ok":false,"error":"Rejected"}""")
                    return@createContext
                }
                try {
                    val body = ex.requestBody.bufferedReader(Charsets.UTF_8).use { it.readText() }
                    if (body.length > MAX_LAN_BODY_CHARS) {
                        respondJson(ex, 413, """{"ok":false,"error":"Payload too large"}""")
                        return@createContext
                    }
                    val obj = lanJson.parseToJsonElement(body).jsonObject
                    val videoId = obj["videoId"]?.jsonPrimitive?.content?.trim().orEmpty()
                    val title = obj.optString("title").trim().take(256)
                    val artist = obj.optString("artist").trim().take(256)
                    val thumbnail = sanitizeThumbUrl(obj.optString("thumbnail"))
                    val durationSeconds = (obj["durationSeconds"]?.jsonPrimitive?.longOrNull ?: 0L).toInt().coerceIn(0, 86_400)
                    if (!VIDEO_ID_REGEX.matches(videoId)) {
                        respondJson(ex, 400, """{"ok":false,"error":"Invalid videoId"}""")
                        return@createContext
                    }
                    val queueCallback = onQueueTrackRef
                    if (queueCallback != null) {
                        runtimeScope.launch(Dispatchers.Main) {
                            runCatching { queueCallback(videoId, title, artist, thumbnail, durationSeconds) }
                        }
                        Logger.i(TAG, "Queued remote track in-process: $videoId ($title)")
                        respondJson(ex, 200, """{"ok":true}""")
                    } else {
                        respondJson(ex, 503, """{"ok":false,"error":"No queue handler"}""")
                    }
                } catch (e: Throwable) {
                    Logger.e(TAG, "POST /v1/queue failed", e)
                    respondJson(ex, 400, """{"ok":false,"error":"Bad request"}""")
                }
            }
            server.createContext("/v1/control") { ex ->
                if (!ex.requestMethod.equals("POST", ignoreCase = true)) {
                    respondJson(ex, 405, """{"ok":false,"error":"Method not allowed"}""")
                    return@createContext
                }
                checkLanPostAllowed(ex)?.let { code ->
                    respondJson(ex, code, """{"ok":false,"error":"Rejected"}""")
                    return@createContext
                }
                try {
                    val body = ex.requestBody.bufferedReader(Charsets.UTF_8).use { it.readText() }
                    if (body.length > MAX_LAN_BODY_CHARS) {
                        respondJson(ex, 413, """{"ok":false,"error":"Payload too large"}""")
                        return@createContext
                    }
                    val obj = lanJson.parseToJsonElement(body).jsonObject
                    val action = obj["action"]?.jsonPrimitive?.content?.trim()?.uppercase().orEmpty()
                    val handler = mediaHandlerRef
                    if (handler == null) {
                        respondJson(ex, 503, """{"ok":false,"error":"No media handler"}""")
                        return@createContext
                    }
                    val event =
                        when (action) {
                            "PLAY_PAUSE" -> PlayerEvent.PlayPause
                            "NEXT" -> PlayerEvent.Next
                            "PREVIOUS" -> PlayerEvent.Previous
                            else -> {
                                respondJson(ex, 400, """{"ok":false,"error":"Unknown action"}""")
                                return@createContext
                            }
                        }
                    runtimeScope.launch(Dispatchers.Main) {
                        runCatching { handler.onPlayerEvent(event) }
                    }
                    respondJson(ex, 200, """{"ok":true}""")
                } catch (e: Throwable) {
                    Logger.e(TAG, "POST /v1/control failed", e)
                    respondJson(ex, 400, """{"ok":false,"error":"Bad request"}""")
                }
            }
            server.executor = null
            server.start()
            httpServer = server
            Logger.i(TAG, "Desktop LAN Handoff HTTP server listening on port $listeningPort ($deviceName)")
        } catch (e: Throwable) {
            Logger.e(TAG, "Failed to start Desktop LAN Handoff HTTP server", e)
        }
    }

    private fun respondJson(
        exchange: HttpExchange,
        code: Int,
        body: String,
    ) {
        val bytes = body.toByteArray(Charsets.UTF_8)
        exchange.responseHeaders.add("Content-Type", "application/json; charset=utf-8")
        exchange.sendResponseHeaders(code, bytes.size.toLong())
        exchange.responseBody.use { it.write(bytes) }
    }

    private fun startUdpResponder() {
        val socket =
            try {
                MulticastSocket(HANDOFF_PORT).apply { reuseAddress = true }
            } catch (e: Exception) {
                Logger.w(TAG, "Desktop LAN Handoff UDP socket unavailable: ${e.message}")
                return
            }
        val group = InetSocketAddress(InetAddress.getByName(HANDOFF_GROUP), 0)
        runCatching { NetworkInterface.getNetworkInterfaces()?.toList().orEmpty() }
            .getOrDefault(emptyList())
            .filter { runCatching { it.isUp && it.supportsMulticast() && !it.isLoopback }.getOrDefault(false) }
            .forEach { nic -> runCatching { socket.joinGroup(group, nic) } }
        udpSocket = socket
        thread(isDaemon = true, name = "LanHandoffJVM-UDP") {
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
                    val payload = (REPLY_MAGIC + statusJson(includeOk = false)).toByteArray(Charsets.UTF_8)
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
                                val obj = lanJson.parseToJsonElement(text.removePrefix(REPLY_MAGIC)).jsonObject
                                val id = obj.optString("id")
                                val ip = packet.address?.hostAddress.orEmpty()
                                if (id.isNotBlank() && id != deviceId && ip.isNotBlank()) {
                                    found[id] =
                                        LanHandoffDevice(
                                            id = id,
                                            name = obj.optString("name", "SimpMusic"),
                                            kind = obj.optString("kind", "phone"),
                                            ip = ip,
                                            port = obj["port"]?.jsonPrimitive?.intOrNull ?: HANDOFF_PORT,
                                            nowPlayingVideoId = obj.optString("nowPlayingVideoId"),
                                            nowPlayingTitle = obj.optString("nowPlayingTitle"),
                                            nowPlayingArtist = obj.optString("nowPlayingArtist"),
                                            nowPlayingIsPlaying = obj["nowPlayingIsPlaying"]?.jsonPrimitive?.booleanOrNull ?: false,
                                            nowPlayingPositionMs = obj["nowPlayingPositionMs"]?.jsonPrimitive?.longOrNull ?: 0L,
                                            nowPlayingDurationMs = obj["nowPlayingDurationMs"]?.jsonPrimitive?.longOrNull ?: 0L,
                                            volumePercent = (obj["volumePercent"]?.jsonPrimitive?.longOrNull ?: -1L).toInt(),
                                            pinRequired = obj["pinRequired"]?.jsonPrimitive?.content?.toBooleanStrictOrNull() ?: false,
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

    private fun JsonObject.optString(
        key: String,
        default: String = "",
    ): String = this[key]?.jsonPrimitive?.content ?: default
}

actual fun setLocalLanHandoffPin(pin: String) {
    LanHandoffJvmRuntime.setLocalPin(pin)
}

actual fun setSavedLanPeerPin(
    deviceId: String,
    pin: String,
) {
    LanHandoffJvmRuntime.setPeerPin(deviceId, pin)
}

actual fun getSavedLanPeerPin(deviceId: String): String = LanHandoffJvmRuntime.getPeerPin(deviceId)

@Composable
actual fun LanHandoffHostEffect(
    onPlayVideo: (videoId: String, positionMs: Long) -> Unit,
    onQueueTrack: (videoId: String, title: String, artist: String, thumbnail: String, durationSeconds: Int) -> Unit,
) {
    val mediaHandler: MediaPlayerHandler = koinInject()
    val dataStoreManager: DataStoreManager = koinInject()
    LaunchedEffect(Unit) {
        LanHandoffJvmRuntime.ensureStarted(mediaHandler, onPlayVideo, onQueueTrack)
        dataStoreManager.getString(LAN_HANDOFF_PIN_PREF_KEY).collect { pin ->
            LanHandoffJvmRuntime.setLocalPin(pin.orEmpty())
        }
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
            devices = LanHandoffJvmRuntime.discoverDevices()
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
            LanHandoffJvmRuntime.getPeerPin(device.id).takeIf { it.isNotEmpty() }?.let { conn.setRequestProperty("X-SimpMusic-Pin", it) }
            val body =
                buildJsonObject {
                    put("videoId", videoId)
                    put("title", title)
                    put("artist", artist)
                    put("positionMs", positionMs)
                }.toString()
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
            LanHandoffJvmRuntime.getPeerPin(device.id).takeIf { it.isNotEmpty() }?.let { conn.setRequestProperty("X-SimpMusic-Pin", it) }
            val body =
                buildJsonObject {
                    put("videoId", videoId)
                    put("title", title)
                    put("artist", artist)
                    put("thumbnail", thumbnail)
                    put("durationSeconds", durationSeconds)
                }.toString()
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
            LanHandoffJvmRuntime.getPeerPin(device.id).takeIf { it.isNotEmpty() }?.let { conn.setRequestProperty("X-SimpMusic-Pin", it) }
            val body = buildJsonObject { put("action", action.name) }.toString()
            OutputStreamWriter(conn.outputStream, Charsets.UTF_8).use { it.write(body) }
            val ok = conn.responseCode in 200..299
            conn.disconnect()
            ok
        } catch (e: Throwable) {
            Logger.e(TAG, "Failed sending control $action to ${device.name} (${device.ip}:${device.port})", e)
            false
        }
    }

actual suspend fun setLanDeviceVolume(
    device: LanHandoffDevice,
    percent: Int,
): Boolean =
    withContext(Dispatchers.IO) {
        try {
            val conn = (URL("http://${device.ip}:${device.port}/v1/volume").openConnection() as HttpURLConnection)
            conn.requestMethod = "POST"
            conn.connectTimeout = 3_000
            conn.readTimeout = 4_000
            conn.doOutput = true
            conn.setRequestProperty("Content-Type", "application/json; charset=utf-8")
            LanHandoffJvmRuntime.getPeerPin(device.id).takeIf { it.isNotEmpty() }?.let { conn.setRequestProperty("X-SimpMusic-Pin", it) }
            val body = buildJsonObject { put("volumePercent", percent.coerceIn(0, 100)) }.toString()
            OutputStreamWriter(conn.outputStream, Charsets.UTF_8).use { it.write(body) }
            val ok = conn.responseCode in 200..299
            conn.disconnect()
            ok
        } catch (e: Throwable) {
            Logger.e(TAG, "Failed setting volume on ${device.name}", e)
            false
        }
    }

actual suspend fun fetchLanDeviceQueue(device: LanHandoffDevice): LanQueueSnapshot? =
    withContext(Dispatchers.IO) {
        try {
            val conn = (URL("http://${device.ip}:${device.port}/v1/queue").openConnection() as HttpURLConnection)
            conn.requestMethod = "GET"
            conn.connectTimeout = 3_500
            conn.readTimeout = 4_500
            if (conn.responseCode !in 200..299) {
                conn.disconnect()
                return@withContext null
            }
            val text = conn.inputStream.bufferedReader(Charsets.UTF_8).use { it.readText() }
            conn.disconnect()
            val obj = lanJson.parseToJsonElement(text).jsonObject
            val arr = (obj["items"] as? kotlinx.serialization.json.JsonArray) ?: kotlinx.serialization.json.JsonArray(emptyList())
            val items =
                arr.mapNotNull { el ->
                    val o = el as? JsonObject ?: return@mapNotNull null
                    LanQueueItem(
                        index = (o["index"]?.jsonPrimitive?.longOrNull ?: 0L).toInt(),
                        videoId = o["videoId"]?.jsonPrimitive?.content.orEmpty(),
                        title = o["title"]?.jsonPrimitive?.content.orEmpty(),
                        artist = o["artist"]?.jsonPrimitive?.content.orEmpty(),
                        isCurrent = o["isCurrent"]?.jsonPrimitive?.content?.toBooleanStrictOrNull() ?: false,
                    )
                }
            LanQueueSnapshot(
                currentIndex = (obj["currentIndex"]?.jsonPrimitive?.longOrNull ?: -1L).toInt(),
                items = items,
                volumePercent = (obj["volumePercent"]?.jsonPrimitive?.longOrNull ?: -1L).toInt(),
                pinRequired = obj["pinRequired"]?.jsonPrimitive?.content?.toBooleanStrictOrNull() ?: false,
            )
        } catch (e: Throwable) {
            Logger.e(TAG, "Failed fetching queue from ${device.name}", e)
            null
        }
    }

actual suspend fun mutateLanDeviceQueue(
    device: LanHandoffDevice,
    action: String,
    index: Int,
    videoId: String,
    toIndex: Int,
): Boolean =
    withContext(Dispatchers.IO) {
        try {
            val path =
                when (action) {
                    "remove" -> "/v1/queue/remove"
                    "move" -> "/v1/queue/move"
                    "play" -> "/v1/queue/play"
                    else -> return@withContext false
                }
            val conn = (URL("http://${device.ip}:${device.port}$path").openConnection() as HttpURLConnection)
            conn.requestMethod = "POST"
            conn.connectTimeout = 3_000
            conn.readTimeout = 4_000
            conn.doOutput = true
            conn.setRequestProperty("Content-Type", "application/json; charset=utf-8")
            LanHandoffJvmRuntime.getPeerPin(device.id).takeIf { it.isNotEmpty() }?.let { conn.setRequestProperty("X-SimpMusic-Pin", it) }
            val body =
                buildJsonObject {
                    put("index", index)
                    put("videoId", videoId)
                    put("from", index)
                    put("to", toIndex)
                }.toString()
            OutputStreamWriter(conn.outputStream, Charsets.UTF_8).use { it.write(body) }
            val ok = conn.responseCode in 200..299
            conn.disconnect()
            ok
        } catch (e: Throwable) {
            Logger.e(TAG, "Failed mutating queue ($action) on ${device.name}", e)
            false
        }
    }
