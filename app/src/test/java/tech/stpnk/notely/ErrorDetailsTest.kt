package tech.stpnk.notely

import org.junit.Assert.assertEquals
import org.junit.Test

class ErrorDetailsTest {
    @Test fun preservesMachineReadableErrorCode() {
        assertEquals("UNREGISTERED_ON_API_CONSOLE", ErrorDetails.redact("UNREGISTERED_ON_API_CONSOLE", "user@example.com"))
    }

    @Test fun hidesAccountUrlsAndLongCredentials() {
        val raw = "user@example.com https://example.com/path?token=secret abcdefghijklmnopqrstuvwxyz0123456789"
        assertEquals("[аккаунт] [ссылка] [скрыто]", ErrorDetails.redact(raw, "user@example.com"))
    }
}
