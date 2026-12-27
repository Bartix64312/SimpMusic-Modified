package com.maxrave.data.dataStore

// Pass-through stub for inactive iOS target.
internal actual object SecretBox {
    actual fun seal(plain: String): String = plain

    actual fun open(stored: String): String = stored
}
