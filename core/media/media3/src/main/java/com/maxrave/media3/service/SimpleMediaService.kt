package com.maxrave.media3.service

import android.app.Activity
import android.app.ActivityManager
import android.app.ActivityManager.RunningAppProcessInfo
import android.app.PendingIntent
import android.app.UiModeManager
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.content.res.Configuration
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.RadialGradient
import android.graphics.Rect
import android.graphics.Shader
import android.graphics.Typeface
import android.net.Uri
import android.os.Binder
import android.os.IBinder
import android.text.Layout
import android.text.StaticLayout
import android.text.TextPaint
import java.io.ByteArrayOutputStream
import androidx.media3.common.ForwardingPlayer
import androidx.media3.common.MediaMetadata
import androidx.media3.common.Player
import androidx.media3.common.util.UnstableApi
import androidx.media3.session.DefaultMediaNotificationProvider
import androidx.media3.session.MediaController
import androidx.media3.session.MediaLibraryService
import androidx.media3.session.MediaSession
import androidx.media3.session.SessionToken
import com.google.common.util.concurrent.MoreExecutors
import com.maxrave.common.MEDIA_NOTIFICATION
import com.maxrave.common.isTvDevice as isContextTvDevice
import com.maxrave.domain.manager.DataStoreManager
import com.maxrave.domain.mediaservice.handler.LockScreenLyricsBridge
import com.maxrave.domain.mediaservice.handler.LockScreenLyricsMode
import com.maxrave.domain.mediaservice.handler.MediaPlayerHandler
import com.maxrave.logger.Logger
import com.maxrave.media3.R
import com.maxrave.media3.extension.toCommandButton
import com.maxrave.media3.utils.CoilBitmapLoader
import com.maxrave.media3.utils.sizeLimitedForSession
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import org.koin.core.component.KoinComponent
import org.koin.core.component.inject
import org.koin.core.qualifier.named
import java.util.concurrent.CopyOnWriteArraySet
import kotlin.system.exitProcess

@UnstableApi
internal class SimpleMediaService :
    MediaLibraryService(),
    KoinComponent {
    // Session-level player from DI: the ForwardingPlayer wrapped with Cast support in the
    // full build (plain ForwardingPlayer in the FOSS build).
    private val player: Player by inject<Player>(qualifier = named(com.maxrave.common.Config.MAIN_PLAYER))
    private val coilBitmapLoader: CoilBitmapLoader by inject<CoilBitmapLoader>()
    private val dataStoreManager: DataStoreManager by inject<DataStoreManager>()

    private var mediaSession: MediaLibrarySession? = null
    private var lockScreenLyricsPlayer: LockScreenLyricsPlayer? = null
    private val serviceScope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)

    private val simpleMediaSessionCallback: MediaLibrarySession.Callback by inject<MediaLibrarySession.Callback>()

    private val simpleMediaServiceHandler: MediaPlayerHandler by inject<MediaPlayerHandler>()

    private val binder = MusicBinder()

    inner class MusicBinder : Binder() {
        val service: SimpleMediaService
            get() = this@SimpleMediaService

        fun setActivitySession(
            context: Context,
            activity: Class<out Activity>,
        ) {
            mediaSession?.setSessionActivity(
                buildSessionPendingIntent(context, Intent(context, activity)),
            )
        }
    }

    override fun onBind(intent: Intent?): IBinder {
        Logger.w("Service", "Simple Media Service Bound")
        return super.onBind(intent) ?: binder
    }

    @UnstableApi
    override fun onCreate() {
        super.onCreate()
        Logger.w("Service", "Simple Media Service Created")

        setMediaNotificationProvider(
            DefaultMediaNotificationProvider(
                this,
                { MEDIA_NOTIFICATION.NOTIFICATION_ID },
                MEDIA_NOTIFICATION.NOTIFICATION_CHANNEL_ID,
                R.string.notification_channel_name,
            ).apply {
                setSmallIcon(R.drawable.mono)
            },
        )

        val isTv = isTelevision()
        val sessionPlayer =
            if (!isTv) {
                LockScreenLyricsPlayer(
                    delegate = player,
                    coilBitmapLoader = coilBitmapLoader,
                    scope = serviceScope,
                ).also { lockScreenLyricsPlayer = it }
            } else {
                player
            }

        if (mediaSession == null) {
            mediaSession =
                provideMediaLibrarySession(
                    this,
                    sessionPlayer,
                    simpleMediaSessionCallback,
                )
        }

        if (!isTv) {
            serviceScope.launch {
                dataStoreManager.getString(LockScreenLyricsBridge.PREF_KEY).collect { raw ->
                    LockScreenLyricsBridge.setMode(LockScreenLyricsMode.fromPref(raw))
                }
            }
            serviceScope.launch {
                LockScreenLyricsBridge.mode.collect {
                    lockScreenLyricsPlayer?.notifyLyricsChanged()
                    mediaSession?.let { session ->
                        runCatching { onUpdateNotification(session, false) }
                    }
                }
            }
            serviceScope.launch {
                LockScreenLyricsBridge.current.collect {
                    lockScreenLyricsPlayer?.notifyLyricsChanged()
                    mediaSession?.let { session ->
                        runCatching { onUpdateNotification(session, false) }
                    }
                }
            }
            sessionPlayer.addListener(
                object : Player.Listener {
                    override fun onIsPlayingChanged(isPlaying: Boolean) {
                        lockScreenLyricsPlayer?.notifyLyricsChanged()
                        mediaSession?.let { session ->
                            runCatching { onUpdateNotification(session, false) }
                        }
                    }
                },
            )
        }

        simpleMediaServiceHandler.onUpdateNotification = { list ->
            val commandButtonList = list.map { it.toCommandButton(this) }
            mediaSession?.setMediaButtonPreferences(
                commandButtonList,
            )
        }

        val sessionToken = SessionToken(this, ComponentName(this, SimpleMediaService::class.java))
        val controllerFuture = MediaController.Builder(this, sessionToken).buildAsync()
        controllerFuture.addListener({ controllerFuture.get() }, MoreExecutors.directExecutor())

        simpleMediaServiceHandler.onUpdateNotification = { list ->
            val commandButtonList = list.map { it.toCommandButton(this) }
            mediaSession?.setMediaButtonPreferences(
                commandButtonList,
            )
        }
    }

    @UnstableApi
    override fun onStartCommand(
        intent: Intent?,
        flags: Int,
        startId: Int,
    ): Int {
        Logger.w("Service", "Simple Media Service Received Action: ${intent?.action}")
        return super.onStartCommand(intent, flags, startId)
    }

    override fun onGetSession(controllerInfo: MediaSession.ControllerInfo): MediaLibrarySession? = mediaSession

    @UnstableApi
    override fun onUpdateNotification(
        session: MediaSession,
        startInForegroundRequired: Boolean,
    ) {
        super.onUpdateNotification(session, startInForegroundRequired)
    }

    @UnstableApi
    fun release() {
        Logger.w("Service", "Starting release process")
        runBlocking {
            try {
                serviceScope.cancel()
                mediaSession?.run {
                    this.player.pause()
                    this.player.playWhenReady = false
                    this.release()
                }
                simpleMediaServiceHandler.release()
                mediaSession = null
                lockScreenLyricsPlayer?.releaseArtworkCache()
                lockScreenLyricsPlayer = null
                Logger.w("Service", "Simple Media Service Released")
            } catch (e: Exception) {
                Logger.e("Service", "Error during release")
            }
        }
    }

    @UnstableApi
    override fun onDestroy() {
        super.onDestroy()
        serviceScope.cancel()
        Logger.w("Service", "Simple Media Service Destroyed")
        if (simpleMediaServiceHandler.shouldReleaseOnTaskRemoved()) {
            release()
        }
    }

    override fun onTrimMemory(level: Int) {
        Logger.w("Service", "Simple Media Service Trim Memory Level: $level")
        simpleMediaServiceHandler.mayBeSaveRecentSong()
    }

    @UnstableApi
    override fun onTaskRemoved(rootIntent: Intent?) {
        Logger.w("Service", "Simple Media Service Task Removed")
        if (simpleMediaServiceHandler.shouldReleaseOnTaskRemoved()) {
            release()
            super.onTaskRemoved(rootIntent)
            exitProcess(0)
        }
    }

    private fun isTelevision(): Boolean = isContextTvDevice()

    @UnstableApi
    private fun provideMediaLibrarySession(
        service: MediaLibraryService,
        player: Player,
        callback: MediaLibrarySession.Callback,
    ): MediaLibrarySession =
        MediaLibrarySession
            .Builder(
                service,
                player,
                callback,
            ).setId(this.javaClass.name)
            .setBitmapLoader(sizeLimitedForSession(service, coilBitmapLoader))
            .apply {
                service.packageManager.getLaunchIntentForPackage(service.packageName)?.let { launch ->
                    setSessionActivity(buildSessionPendingIntent(service, launch))
                }
            }.build()

    private fun buildSessionPendingIntent(
        context: Context,
        intent: Intent,
    ): PendingIntent {
        intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP or Intent.FLAG_ACTIVITY_SINGLE_TOP)
        val flags = PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT
        return PendingIntent.getActivity(context, 0, intent, flags)
    }

    private fun isAppInForeground(): Boolean {
        val appProcessInfo = RunningAppProcessInfo()
        ActivityManager.getMyMemoryState(appProcessInfo)
        return appProcessInfo.importance == RunningAppProcessInfo.IMPORTANCE_FOREGROUND
    }
}

/**
 * Wraps the session-level [Player] on phones so the lock screen media widget displays the active
 * synced lyric line either in the subtitle slot or rendered in place of the album cover (while
 * keeping the real song title & artist at the bottom), without interrupting audio playback.
 */
@UnstableApi
private class LockScreenLyricsPlayer(
    delegate: Player,
    private val coilBitmapLoader: CoilBitmapLoader,
    private val scope: CoroutineScope,
) : ForwardingPlayer(delegate) {
    private val listeners = CopyOnWriteArraySet<Player.Listener>()

    @Volatile
    private var cachedKey: String? = null

    @Volatile
    private var cachedBytes: ByteArray? = null

    @Volatile
    private var loadedBgUri: Uri? = null

    @Volatile
    private var loadingBgUri: Uri? = null

    @Volatile
    private var bgBitmap: Bitmap? = null

    @Volatile
    private var bgVersion: Int = 0

    override fun addListener(listener: Player.Listener) {
        listeners.add(listener)
        super.addListener(listener)
    }

    override fun removeListener(listener: Player.Listener) {
        listeners.remove(listener)
        super.removeListener(listener)
    }

    override fun getMediaMetadata(): MediaMetadata {
        val base = super.getMediaMetadata()
        val mode = LockScreenLyricsBridge.mode.value
        if (mode == LockScreenLyricsMode.OFF) return base
        if (!super.isPlaying()) return base
        val lyric = LockScreenLyricsBridge.current.value ?: return base
        val currentId = super.getCurrentMediaItem()?.mediaId ?: return base
        val text = lyric.line.trim()
        if (currentId != lyric.videoId || text.isEmpty()) return base
        return when (mode) {
            LockScreenLyricsMode.OFF -> base
            LockScreenLyricsMode.SUBTITLE ->
                if (text.length <= SINGLE_LINE_LIMIT) {
                    base
                        .buildUpon()
                        .setArtist(text)
                        .setSubtitle(text)
                        .build()
                } else {
                    val (line1, line2) = splitLyricIntoTwoLines(text)
                    base
                        .buildUpon()
                        .setTitle(line1)
                        .setDisplayTitle(line1)
                        .setArtist(line2)
                        .setSubtitle(line2)
                        .build()
                }
            LockScreenLyricsMode.ARTWORK -> {
                maybeLoadBlurredCoverAsync(base.artworkUri)
                val bytes = getOrRenderLyricArtwork(currentId, text) ?: return base
                base
                    .buildUpon()
                    .setArtworkUri(null)
                    .setArtworkData(bytes, MediaMetadata.PICTURE_TYPE_FRONT_COVER)
                    .build()
            }
        }
    }

    fun notifyLyricsChanged() {
        val updated = mediaMetadata
        for (listener in listeners) {
            listener.onMediaMetadataChanged(updated)
        }
    }

    fun releaseArtworkCache() {
        bgBitmap?.recycle()
        bgBitmap = null
        cachedKey = null
        cachedBytes = null
        loadedBgUri = null
        loadingBgUri = null
    }

    private fun maybeLoadBlurredCoverAsync(uri: Uri?) {
        if (uri == null || uri == loadedBgUri || uri == loadingBgUri) return
        loadingBgUri = uri
        scope.launch(Dispatchers.IO) {
            val blurred =
                runCatching {
                    val source = coilBitmapLoader.loadBitmap(uri).get() ?: return@runCatching null
                    val small = Bitmap.createScaledBitmap(source, 36, 36, true)
                    val expanded = Bitmap.createScaledBitmap(small, ARTWORK_SIZE, ARTWORK_SIZE, true)
                    if (small !== expanded) small.recycle()
                    expanded
                }.getOrNull()
            scope.launch(Dispatchers.Main.immediate) {
                if (blurred != null && loadingBgUri == uri) {
                    val previous = bgBitmap
                    bgBitmap = blurred
                    loadedBgUri = uri
                    bgVersion++
                    previous?.recycle()
                    notifyLyricsChanged()
                } else {
                    blurred?.recycle()
                }
                if (loadingBgUri == uri) {
                    loadingBgUri = null
                }
            }
        }
    }

    private fun getOrRenderLyricArtwork(
        videoId: String,
        text: String,
    ): ByteArray? {
        val key = "$videoId|$text|$bgVersion"
        if (key == cachedKey) {
            cachedBytes?.let { return it }
        }
        val bytes =
            runCatching {
                val bitmap = Bitmap.createBitmap(ARTWORK_SIZE, ARTWORK_SIZE, Bitmap.Config.ARGB_8888)
                try {
                    val canvas = Canvas(bitmap)
                    val bg = bgBitmap
                    if (bg != null && !bg.isRecycled) {
                        val src = Rect(0, 0, bg.width, bg.height)
                        val dst = Rect(0, 0, ARTWORK_SIZE, ARTWORK_SIZE)
                        val imgPaint = Paint(Paint.FILTER_BITMAP_FLAG)
                        canvas.drawBitmap(bg, src, dst, imgPaint)
                        val scrim =
                            Paint().apply {
                                shader =
                                    LinearGradient(
                                        0f,
                                        0f,
                                        0f,
                                        ARTWORK_SIZE.toFloat(),
                                        Color.argb(155, 10, 10, 16),
                                        Color.argb(215, 8, 8, 12),
                                        Shader.TileMode.CLAMP,
                                    )
                            }
                        canvas.drawRect(0f, 0f, ARTWORK_SIZE.toFloat(), ARTWORK_SIZE.toFloat(), scrim)
                    } else {
                        val grad =
                            Paint().apply {
                                shader =
                                    LinearGradient(
                                        0f,
                                        0f,
                                        0f,
                                        ARTWORK_SIZE.toFloat(),
                                        Color.rgb(34, 22, 46),
                                        Color.rgb(12, 12, 18),
                                        Shader.TileMode.CLAMP,
                                    )
                            }
                        canvas.drawRect(0f, 0f, ARTWORK_SIZE.toFloat(), ARTWORK_SIZE.toFloat(), grad)
                        val glow =
                            Paint().apply {
                                shader =
                                    RadialGradient(
                                        ARTWORK_SIZE / 2f,
                                        ARTWORK_SIZE * 0.45f,
                                        ARTWORK_SIZE * 0.55f,
                                        Color.argb(46, 255, 64, 129),
                                        Color.TRANSPARENT,
                                        Shader.TileMode.CLAMP,
                                    )
                            }
                        canvas.drawRect(0f, 0f, ARTWORK_SIZE.toFloat(), ARTWORK_SIZE.toFloat(), glow)
                    }

                    val maxWidth = ARTWORK_SIZE - (HORIZONTAL_PADDING * 2)
                    val maxHeight = ARTWORK_SIZE - (VERTICAL_PADDING * 2)
                    val textPaint =
                        TextPaint(Paint.ANTI_ALIAS_FLAG).apply {
                            color = Color.WHITE
                            typeface = Typeface.create(Typeface.SANS_SERIF, Typeface.BOLD)
                            setShadowLayer(12f, 0f, 3f, Color.argb(185, 0, 0, 0))
                        }

                    var textSize = 54f
                    var layout: StaticLayout
                    while (true) {
                        textPaint.textSize = textSize
                        layout =
                            StaticLayout.Builder
                                .obtain(text, 0, text.length, textPaint, maxWidth)
                                .setAlignment(Layout.Alignment.ALIGN_CENTER)
                                .setLineSpacing(0f, 1.18f)
                                .setIncludePad(false)
                                .build()
                        if (layout.height <= maxHeight || textSize <= 26f) break
                        textSize -= 4f
                    }

                    canvas.save()
                    val top = (ARTWORK_SIZE - layout.height) / 2f
                    canvas.translate(HORIZONTAL_PADDING.toFloat(), top)
                    layout.draw(canvas)
                    canvas.restore()

                    ByteArrayOutputStream().use { out ->
                        bitmap.compress(Bitmap.CompressFormat.JPEG, 86, out)
                        out.toByteArray()
                    }
                } finally {
                    bitmap.recycle()
                }
            }.getOrNull() ?: return null
        cachedKey = key
        cachedBytes = bytes
        return bytes
    }

    private companion object {
        const val SINGLE_LINE_LIMIT = 28
        const val ARTWORK_SIZE = 512
        const val HORIZONTAL_PADDING = 44
        const val VERTICAL_PADDING = 48

        fun splitLyricIntoTwoLines(text: String): Pair<String, String> {
            val mid = text.length / 2
            val leftSpace = text.lastIndexOf(' ', mid)
            val rightSpace = text.indexOf(' ', mid)
            val splitAt =
                when {
                    leftSpace < 0 && rightSpace < 0 -> return text.take(SINGLE_LINE_LIMIT) to text.drop(SINGLE_LINE_LIMIT)
                    leftSpace < 0 -> rightSpace
                    rightSpace < 0 -> leftSpace
                    (mid - leftSpace) <= (rightSpace - mid) -> leftSpace
                    else -> rightSpace
                }
            val first = text.substring(0, splitAt).trim()
            val second = text.substring(splitAt + 1).trim()
            return if (second.isEmpty()) first to "" else first to second
        }
    }
}
