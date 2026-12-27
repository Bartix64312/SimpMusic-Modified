package com.maxrave.data.loginsync

import com.maxrave.domain.data.model.loginsync.LoginSyncService
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json

/*
 * What travels inside the loginSync service's sealed payload. The service only moves bytes; these are
 * the sign-ins those bytes mean. Only sign-ins — never settings, API keys or proxy credentials.
 */

internal val loginSyncJson = Json { ignoreUnknownKeys = true }

@Serializable
internal data class LoginBundle(
    val youtube: YouTubeLogin? = null,
    val spotifySpDc: String? = null,
    // A phone on an older version may still send `discordToken`; ignoreUnknownKeys drops it.
    val lastfm: LastfmLogin? = null,
    val discord: DiscordLogin? = null,
    // Optional fields sent only on explicit user-triggered TV -> phone pull over the paired AES-256-GCM channel.
    val aiApiKey: String? = null,
    val aiProvider: String? = null,
    val aiCustomModelId: String? = null,
    val useAITranslation: Boolean? = null,
    val translationLanguage: String? = null,
)

/** The services [this] carries, in the order a restore writes them. */
internal fun LoginBundle.services(): List<LoginSyncService> =
    buildList {
        if (youtube != null) add(LoginSyncService.YOUTUBE)
        if (!spotifySpDc.isNullOrEmpty()) add(LoginSyncService.SPOTIFY)
        if (!lastfm?.sessionKey.isNullOrEmpty()) add(LoginSyncService.LASTFM)
        if (discord != null && (!discord.token.isNullOrEmpty() || discord.session != null)) add(LoginSyncService.DISCORD)
    }

@Serializable
internal data class YouTubeLogin(
    val accounts: List<GoogleAccountWire>,
    val cookie: String,
    val pageId: String?,
    val authUser: Int,
    val dataSyncId: String,
)

/** GoogleAccountEntity on the wire — the Room entity itself is not serializable. */
@Serializable
internal data class GoogleAccountWire(
    val email: String,
    val name: String,
    val thumbnailUrl: String,
    val pageId: String?,
    val authUser: Int,
    val cache: String?,
    val isUsed: Boolean,
    val netscapeCookie: String?,
)

@Serializable
internal data class LastfmLogin(
    val sessionKey: String,
    val username: String,
)

@Serializable
internal data class DiscordSessionWire(
    val accessToken: String,
    val refreshToken: String,
    val expiresAtMs: Long,
)

@Serializable
internal data class DiscordLogin(
    val token: String = "",
    val session: DiscordSessionWire? = null,
    val richPresenceEnabled: Boolean? = null,
)

/** Service names rather than the domain enum, so the payload does not depend on its class shape. */
@Serializable
internal data class LoginSyncAck(
    val services: List<String>,
)
