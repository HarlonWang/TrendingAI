package whl.trending.ai.ui.auth

import wang.harlon.loginbase.AuthError
import wang.harlon.loginbase.LoginbaseException
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class AuthCodeEntryTest {
    private fun limited(seconds: Int?) = LoginbaseException.Api(429, AuthError.TOO_MANY_REQUESTS, seconds, "too_many_requests", null)

    @Test
    fun `只有断在网络上才当作验证码可能已发出`() {
        assertTrue(codeMayHaveBeenSent(LoginbaseException.Network(Exception("connection lost"))))
        assertFalse(codeMayHaveBeenSent(limited(60)))
    }

    @Test
    fun `只有单邮箱冷却才说明刚发过码`() {
        assertTrue(codeWasJustSent(limited(60)))
        // 10 分钟、1 小时两层：最近一封未必还有效，甚至未必是发给这个邮箱的
        assertFalse(codeWasJustSent(limited(600)))
        assertFalse(codeWasJustSent(limited(null)))
        assertFalse(codeWasJustSent(LoginbaseException.Network(Exception("x"))))
    }

    @Test
    fun `只有限流才带重发倒计时`() {
        assertEquals(600, resendCooldownSeconds(limited(600)))
        // 没带时长时与文案同用 60 秒，不能提示要等、按钮却可点
        assertEquals(60, resendCooldownSeconds(limited(null)))
        assertEquals(null, resendCooldownSeconds(LoginbaseException.Api(400, AuthError.INVALID_EMAIL, null, "invalid_email", null)))
        assertEquals(null, resendCooldownSeconds(LoginbaseException.Network(Exception("x"))))
    }
}
