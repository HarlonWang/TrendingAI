package whl.trending.ai.ui.auth

import wang.harlon.loginbase.AuthError
import wang.harlon.loginbase.LoginbaseException
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class AuthCodeEntryTest {
    private val limited = LoginbaseException.Api(429, AuthError.TOO_MANY_REQUESTS, 60, "too_many_requests", null)

    @Test
    fun `只有断在网络上才当作验证码可能已发出`() {
        assertTrue(codeMayHaveBeenSent(LoginbaseException.Network(Exception("connection lost"))))
        assertFalse(codeMayHaveBeenSent(limited))
    }

    @Test
    fun `只有限流才带重发倒计时`() {
        assertEquals(60, resendCooldownSeconds(limited))
        assertEquals(null, resendCooldownSeconds(LoginbaseException.Api(400, AuthError.INVALID_EMAIL, null, "invalid_email", null)))
        assertEquals(null, resendCooldownSeconds(LoginbaseException.Network(Exception("x"))))
    }
}
