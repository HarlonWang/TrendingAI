package whl.trending.ai.auth

import io.ktor.client.engine.mock.MockEngine
import io.ktor.client.engine.mock.respond
import io.ktor.http.HttpHeaders
import io.ktor.http.HttpStatusCode
import io.ktor.http.headersOf
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.test.runTest
import wang.harlon.eventbase.Batch
import wang.harlon.eventbase.Eventbase
import wang.harlon.eventbase.SendResult
import wang.harlon.eventbase.Sink
import wang.harlon.loginbase.AuthClient
import wang.harlon.loginbase.InMemoryTokenStore
import wang.harlon.loginbase.LoginbaseException
import wang.harlon.loginbase.TokenPair
import whl.trending.ai.core.analytics.AppEvent
import whl.trending.ai.core.analytics.setAnalyticsUser
import whl.trending.ai.core.analytics.track
import whl.trending.ai.ui.profile.deletionBlockedReason
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertNull

/** 注销的顺序约束：带账号标识的事件必须在删除请求之前发完，之后的事件不得再带标识。 */
class AccountDeletionTest {

    /** 按发生次序记录：上报的批次与注销请求 */
    private val log = mutableListOf<String>()
    private val scope = CoroutineScope(Dispatchers.Unconfined)

    private val sink = object : Sink {
        override suspend fun send(batch: Batch): SendResult {
            log += batch.events.map { "${it.name} user=${batch.user}" }
            return SendResult.DROP
        }
    }

    @AfterTest
    fun tearDown() {
        scope.cancel()
        Eventbase.reset()
    }

    private suspend fun manager(status: HttpStatusCode, body: String = ""): LoginbaseAuthManager {
        Eventbase.initForTest(sink)
        val client = AuthClient("https://x/auth", InMemoryTokenStore(TokenPair("a0", "r0"))) {
            httpEngine = MockEngine { request ->
                log += "POST ${request.url.encodedPath}"
                respond(body, status, headersOf(HttpHeaders.ContentType, "application/json"))
            }
        }
        client.restore()
        return LoginbaseAuthManager(client, scope, FakeLocalAccount()) { log += "clear local" }.also { setAnalyticsUser("u-1") }
    }

    @Test
    fun `先发完带标识的积压事件再删除——之后的事件不带标识`() = runTest {
        val manager = manager(HttpStatusCode.NoContent)
        track(AppEvent.SignedOut)

        manager.deleteAccount("123456", "u-1")
        Eventbase.flush()

        assertEquals(
            listOf("signed_out user=u-1", "POST /auth/account/delete", "clear local", "account_deletion user=null"),
            log.toList(),
        )
        // authState 由另一个协程转发，等它到位；到不了则由 runTest 超时判失败
        manager.authState.first { it == AuthState.LoggedOut }
    }

    @Test
    fun `删除失败时保持登录并恢复标识`() = runTest {
        val manager = manager(HttpStatusCode.BadRequest, """{"error":"invalid_code"}""")

        assertFailsWith<LoginbaseException.Api> { manager.deleteAccount("000000", "u-1") }
        track(AppEvent.SignedOut)
        Eventbase.flush()

        assertEquals(AuthState.LoggedIn, manager.authState.value)
        assertFalse("clear local" in log)
        assertEquals("signed_out user=u-1", log.last())
    }

    @Test
    fun `只有服务端拒绝注销才取得到原因`() = runTest {
        val blocked = manager(HttpStatusCode.Conflict, """{"error":"deletion_blocked","reason":"active_subscription"}""")
        val e = assertFailsWith<LoginbaseException.Api> { blocked.client.sendAccountDeletionCode() }
        assertEquals("active_subscription", deletionBlockedReason(e))
        assertNull(deletionBlockedReason(RuntimeException("network")))
    }
}
