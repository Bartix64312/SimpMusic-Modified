package com.maxrave.data.dataStore

// Pass-through on Desktop JVM (no Android Keystore); keeps existing DataStore files readable.
internal actual object SecretBox {
    actual fun seal(plain: String): String = plain

    actual fun open(stored: String): String = stored
}
