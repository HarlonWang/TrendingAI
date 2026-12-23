package whl.trending.ai.auth

import io.ktor.client.engine.mock.MockEngine
import io.ktor.client.engine.mock.respond
import io.ktor.http.HttpHeaders
import io.ktor.http.HttpStatusCode
import io.ktor.http.headersOf
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.withContext
import wang.harlon.loginbase.AuthClient
import wang.harlon.loginbase.InMemoryTokenStore
import wang.harlon.loginbase.TokenPair
import whl.trending.ai.chat.countsAsLoggedIn
import whl.trending.ai.core.billing.StoreBilling
import whl.trending.ai.core.billing.StoreBillingHolder
import whl.trending.ai.core.billing.StorePlan
import whl.trending.ai.core.billing.StorePurchaseResult
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class FakeLocalAccount(guest: Boolean = false, private var purchaseOwner: String? = null) : LocalAccount {
    override val isGuest = MutableStateFlow(guest)
    var profileCleared = 0
    override fun currentIsGuest() = isGuest.value
    override fun setGuest(value: Boolean) { isGuest.value = value }
    override fun clearProfile() { profileCleared++ }
    override fun guestPurchaseOwner() = purchaseOwner
    override fun setGuestPurchaseOwner(userId: String?) { purchaseOwner = userId }
}

/** 未登录购买用的游客会话：有会话但界面按未登录；登录后不再是游客。 */
class GuestSessionTest {
    private val scope = CoroutineScope(Dispatchers.Unconfined)
    private val requests = mutableListOf<String>()
    private var proAwaited = 0

    @AfterTest
    fun tearDown() {
        scope.cancel()
        StoreBillingHolder.instance = null
    }

    private fun manager(
        tokens: TokenPair? = null,
        account: LocalAccount = FakeLocalAccount(),
        guestStatus: HttpStatusCode = HttpStatusCode.OK,
    ): LoginbaseAuthManager {
        val client = AuthClient("https://x/auth", InMemoryTokenStore(tokens)) {
            httpEngine = MockEngine { request ->
                requests += request.url.encodedPath
                val body = if (guestStatus == HttpStatusCode.OK) {
                    """{"accessToken":"g0","refreshToken":"gr0","isNewUser":true}"""
                } else {
                    """{"error":"rate_limited"}"""
                }
                respond(body, guestStatus, headersOf(HttpHeaders.ContentType, "application/json"))
            }
        }
        return LoginbaseAuthManager(client, scope, account, clearLocalUserState = {}, awaitPro = { proAwaited++ })
    }

    @Test
    fun `没有会话时建游客——状态是 Guest 而非已登录`() = runTest {
        val account = FakeLocalAccount()
        val manager = manager(account = account)

        assertTrue(manager.ensureSession())

        assertEquals(AuthState.Guest, manager.authState.first { it.hasSession })
        assertEquals(listOf("/auth/guest"), requests.toList())
        assertEquals("g0", manager.getAccessToken())
        // 上一个会话被动失效时留下的档案必须清掉
        assertEquals(1, account.profileCleared)
    }

    @Test
    fun `已登录或已是游客都不再建`() = runTest {
        val loggedIn = manager(tokens = TokenPair("a0", "r0"))
        assertTrue(loggedIn.ensureSession())
        assertEquals(AuthState.LoggedIn, loggedIn.authState.value)

        val guest = manager(tokens = TokenPair("g0", "gr0"), account = FakeLocalAccount(guest = true))
        assertTrue(guest.ensureSession())
        assertEquals(AuthState.Guest, guest.authState.value)

        assertEquals(emptyList(), requests.toList())
    }

    @Test
    fun `建不出来时返回 false 且不留游客标记`() = runTest {
        val account = FakeLocalAccount()
        val manager = manager(account = account, guestStatus = HttpStatusCode.TooManyRequests)

        assertFalse(manager.ensureSession())

        assertFalse(account.currentIsGuest())
        assertEquals(AuthState.LoggedOut, manager.authState.value)
    }

    @Test
    fun `游客登录后变成已登录——在途的游客响应作废`() = runTest {
        val account = FakeLocalAccount(guest = true)
        val manager = manager(tokens = TokenPair("g0", "gr0"), account = account)
        assertEquals(AuthState.Guest, manager.authState.value)
        val epoch = StoreBillingHolder.sessionEpoch

        manager.onSignedIn()

        assertEquals(AuthState.LoggedIn, manager.authState.value)
        assertTrue(StoreBillingHolder.sessionEpoch > epoch)
    }

    @Test
    fun `没买过东西的游客登录——不碰商店`() = runTest {
        val billing = FakeBilling(synced = true)
        StoreBillingHolder.instance = billing
        manager(tokens = TokenPair("a0", "r0")).transferGuestPurchase("u-member")
        assertEquals(0, billing.syncs)
    }

    @Test
    fun `邮箱绑到了游客账号上——订阅原地不动，只清记录`() = runTest {
        val billing = FakeBilling(synced = true)
        StoreBillingHolder.instance = billing
        val account = FakeLocalAccount(purchaseOwner = "u-guest")
        manager(tokens = TokenPair("a0", "r0"), account = account).transferGuestPurchase("u-guest")
        assertEquals(0, billing.syncs)
        assertEquals(null, account.guestPurchaseOwner())
    }

    @Test
    fun `切到已有账号——把游客的订阅转过来并等权益到账`() = runTest {
        val billing = FakeBilling(synced = true)
        StoreBillingHolder.instance = billing
        val account = FakeLocalAccount(purchaseOwner = "u-guest")
        manager(tokens = TokenPair("a0", "r0"), account = account).transferGuestPurchase("u-member")
        assertEquals(1, billing.syncs)
        assertEquals(1, proAwaited)
        assertEquals(null, account.guestPurchaseOwner())
    }

    @Test
    fun `转移没成——记录留着，下次还会再试`() = runTest {
        val billing = FakeBilling(synced = null)
        StoreBillingHolder.instance = billing
        val account = FakeLocalAccount(purchaseOwner = "u-guest")
        val manager = manager(tokens = TokenPair("a0", "r0"), account = account)
        manager.transferGuestPurchase("u-member")
        assertEquals("u-guest", account.guestPurchaseOwner())
        assertEquals(0, proAwaited)
        manager.transferGuestPurchase("u-member")
        assertEquals(2, billing.syncs)
    }

    @Test
    fun `转移途中登出——迟到的结果不动下一个游客的记录，也不再查权益`() = runTest {
        val gate = CompletableDeferred<Unit>()
        StoreBillingHolder.instance = FakeBilling(synced = true, gate = gate)
        val account = FakeLocalAccount(purchaseOwner = "u-guest")
        val manager = manager(tokens = TokenPair("a0", "r0"), account = account)
        manager.transferGuestPurchase("u-member")

        manager.signOut()
        account.setGuestPurchaseOwner("u-next-guest")
        gate.complete(Unit)

        assertEquals("u-next-guest", account.guestPurchaseOwner())
        assertEquals(0, proAwaited)
    }

    @Test
    fun `转移期间标记正在同步——从登录那一刻起，到账后结束`() = runTest {
        val gate = CompletableDeferred<Unit>()
        StoreBillingHolder.instance = FakeBilling(synced = true, gate = gate)
        val account = FakeLocalAccount(guest = true, purchaseOwner = "u-guest")
        val manager = manager(tokens = TokenPair("g0", "gr0"), account = account)
        assertFalse(manager.purchaseSyncing.value)

        manager.onSignedIn()
        assertTrue(manager.purchaseSyncing.value)

        manager.transferGuestPurchase("u-member")
        assertTrue(manager.purchaseSyncing.value)
        gate.complete(Unit)

        assertEquals(1, proAwaited)
        assertFalse(manager.purchaseSyncing.value)
    }

    @Test
    fun `重启后接着转移——界面看到已登录之前就标记，免得先闪一下免费版`() = runTest {
        val manager = manager(tokens = TokenPair("a0", "r0"), account = FakeLocalAccount(purchaseOwner = "u-guest"))
        assertEquals(AuthState.LoggedIn, manager.authState.value)
        assertTrue(manager.purchaseSyncing.value)

        StoreBillingHolder.instance = FakeBilling(synced = null)
        manager.transferGuestPurchase("u-member")
        assertFalse(manager.purchaseSyncing.value)
    }

    @Test
    fun `没有要转移的、转移失败、中途登出——都不会停在正在同步`() = runTest {
        val plain = manager(tokens = TokenPair("g0", "gr0"), account = FakeLocalAccount(guest = true))
        plain.onSignedIn()
        assertFalse(plain.purchaseSyncing.value)

        val bound = manager(tokens = TokenPair("g0", "gr0"), account = FakeLocalAccount(guest = true, purchaseOwner = "u-guest"))
        bound.onSignedIn()
        bound.transferGuestPurchase("u-guest")
        assertFalse(bound.purchaseSyncing.value)

        StoreBillingHolder.instance = FakeBilling(synced = null)
        val failed = manager(tokens = TokenPair("a0", "r0"), account = FakeLocalAccount(purchaseOwner = "u-guest"))
        failed.transferGuestPurchase("u-member")
        assertFalse(failed.purchaseSyncing.value)

        StoreBillingHolder.instance = FakeBilling(synced = true, gate = CompletableDeferred())
        val signedOut = manager(tokens = TokenPair("a0", "r0"), account = FakeLocalAccount(purchaseOwner = "u-guest"))
        signedOut.transferGuestPurchase("u-member")
        assertTrue(signedOut.purchaseSyncing.value)
        signedOut.signOut()
        assertFalse(signedOut.purchaseSyncing.value)
    }

    @Test
    fun `chat 的已登录——游客只有付费后才算`() {
        assertTrue(AuthState.LoggedIn.countsAsLoggedIn { false })
        assertTrue(AuthState.Guest.countsAsLoggedIn { true })
        assertFalse(AuthState.Guest.countsAsLoggedIn { false })
        // 会话失效后本地可能残留 isPro=true，不能据此当已登录
        assertFalse(AuthState.LoggedOut.countsAsLoggedIn { true })
    }

    private class FakeBilling(private val synced: Boolean?, private val gate: CompletableDeferred<Unit>? = null) : StoreBilling {
        var syncs = 0
        override val store = "app_store"
        override val manageUrl = ""
        override val currentUserId: String? = "u-guest"
        override fun identify(userId: String, installId: String) = Unit
        override fun reset() = Unit
        override suspend fun loadPlans(): List<StorePlan>? = null
        override suspend fun purchase(plan: String) = StorePurchaseResult.FAILED
        override suspend fun restore(): Boolean? = null
        override suspend fun syncPurchases(): Boolean? {
            syncs++
            // 与真 SDK 一样不响应取消
            withContext(NonCancellable) { gate?.await() }
            return synced
        }
    }
}
