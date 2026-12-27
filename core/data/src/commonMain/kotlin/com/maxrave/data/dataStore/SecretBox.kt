package com.maxrave.data.dataStore

/**
 * Encrypts sensitive strings stored in DataStore at rest (OWASP M9).
 *
 * - Android: hardware-backed (when available) Android Keystore AES-256-GCM (`enc:v1:...`).
 * - Legacy plaintext values are returned untouched by [open] and automatically encrypted on the
 *   next [seal] write so existing logins and pairings survive upgrades seamlessly.
 */
internal expect object SecretBox {
    fun seal(plain: String): String

    fun open(stored: String): String
}
