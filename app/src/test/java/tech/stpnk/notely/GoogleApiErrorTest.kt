package tech.stpnk.notely

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class GoogleApiErrorTest {
    @Test fun describesStructuredErrorWithoutExposingCredentials() {
        val body = """{"error":{"status":"PERMISSION_DENIED","message":"Denied user@example.com secret-token-123","errors":[{"reason":"forbidden"}],"details":[{"reason":"SERVICE_DISABLED"}]}}"""
        val result = GoogleApiError.describe(403, body, "user@example.com", "secret-token-123")
        assertTrue(result.contains("PERMISSION_DENIED"))
        assertTrue(result.contains("forbidden"))
        assertTrue(result.contains("SERVICE_DISABLED"))
        assertFalse(result.contains("user@example.com"))
        assertFalse(result.contains("secret-token-123"))
    }

    @Test fun ignoresNonJsonErrorBodies() {
        assertEquals("Google Keep отклонил запрос: HTTP 403.", GoogleApiError.describe(403, "<html>private</html>", "user@example.com", "token"))
    }

    @Test fun redactsWebKeyEvenIfShort() {
        val body = """{"error":{"message":"key is abc123"}}"""
        assertFalse(GoogleApiError.describe(403, body, "user@example.com", "token", "abc123").contains("abc123"))
    }
}
