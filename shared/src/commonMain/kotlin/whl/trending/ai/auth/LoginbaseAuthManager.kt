package whl.trending.ai.auth

import io.ktor.client.engine.HttpClientEngine
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.async
import kotlinx.coroutines.delay
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withTimeoutOrNull
import wang.harlon.eventbase.Eventbase
import wang.harlon.loginbase.AuthClient
import wang.harlon.loginbase.AuthState as LoginbaseState
import wang.harlon.loginbase.ClientInfo
import wang.harlon.loginbase.ClientPlatform
import wang.harlon.loginbase.RefreshOutcome
import wang.harlon.loginbase.SignOutReason
import wang.harlon.loginbase.TokenStore
import whl.trending.ai.core.ProCheckout
import whl.trending.ai.core.analytics.AccountDeletionStep
import whl.trending.ai.core.analytics.ActionOutcome
import whl.trending.ai.core.analytics.AppEvent
import whl.trending.ai.core.analytics.AuthAction
import whl.trending.ai.core.analytics.setAnalyticsUser
import whl.trending.ai.core.billing.StoreBillingHolder
import whl.trending.ai.core.analytics.track
import whl.trending.ai.core.platform.getAppVersion
import whl.trending.ai.core.platform.getDeviceInfo
import whl.trending.ai.core.platform.isIosPlatform
import whl.trending.ai.data.local.globalSettingsManager
import whl.trending.ai.data.remote.clearAuthTokenCache
import whl.trending.ai.data.repository.UserRepository
import whl.trending.ai.data.repository.globalFavoriteRepository

/** 注销前等积压埋点发完的上限 */
private const val FLUSH_TIMEOUT_MS = 5_000L

/** 「正在同步订阅」从登录算起最多显示多久：略长于 [ProCheckout.reconcile] 一整轮，超过就如实显示当前档位 */
private const val PURCHASE_SYNC_TIMEOUT_MS = 45_000L

/** loginbase 服务端挂载点（`/auth` 前缀，与 api.trendingai.cn 同域） */
private const val AUTH_BASE_URL = "https://api.trendingai.cn/auth"

/**
 * loginbase 实现。[signIn] 不拉起外部流程，发布请求让根部 LoginSheetHost 弹登录面板。
 * `AuthClient` 的单飞刷新锁是实例字段，必须全进程一个实例——由 [initLoginbaseAuth] 保证，别在别处 new。
 */
class LoginbaseAuthManager(
    val client: AuthClient,
    private val scope: CoroutineScope = CoroutineScope(SupervisorJob() + Dispatchers.Main),
    private val localAccount: LocalAccount = SettingsLocalAccount,
    /** 与下一个参数一样，可注入只为单测：本地设置在单测环境初始化不了 */
    private val awaitPro: suspend () -> Unit = ::awaitProOnServer,
    private val clearLocalUserState: () -> Unit = ::clearSignedInUserState,
) : AuthManager {

    override val isSupported: Boolean = true

    private val guestMutex = Mutex()

    /** 进行中的 [transferGuestPurchase]。会话一结束就要取消，否则它会接着改下一个会话的状态。 */
    private var transferJob: Job? = null

    private val _purchaseSyncing = MutableStateFlow(false)

    /**
     * 游客名下的订阅正在归到登录账号。这十来秒里服务端答的是「免费版」，界面据此显示「正在同步」，
     * 免得刚付过钱的人看到 Free 和升级入口。
     */
    val purchaseSyncing: StateFlow<Boolean> = _purchaseSyncing.asStateFlow()
    private var syncTimeoutJob: Job? = null

    private val _authState = MutableStateFlow<AuthState>(AuthState.Unknown)
    override val authState: StateFlow<AuthState> = _authState.asStateFlow()

    init {
        scope.launch {
            client.restore()
            var handled: LoginbaseState? = null
            combine(client.authState, localAccount.isGuest, ::Pair).collect { (state, isGuest) ->
                // 挂在这里而不是只挂 signOut()：被动失效不走那条路，落盘的 user_id
                // 不清会一直带在之后的匿名事件上
                // 游客标记变化也会走到这里，同一次登出只收尾一次，否则「登录已过期」会重复弹
                if (state is LoginbaseState.SignedOut && state !== handled) {
                    localAccount.setGuest(false)
                    setAnalyticsUser(null)
                    // 主动登出与被动失效都经过这里：商店侧回到匿名身份
                    StoreBillingHolder.signedOut()
                    cancelTransfer()
                    clearAuthTokenCache()
                    // 被动失效不走 clearProfile()，留着的话界面已是未登录、点 star 仍会用上一个人的 GitHub 身份
                    GithubTokenProvider.shared.clear()
                    // 会话被服务端终结（refresh 撞 invalid_refresh_token）：本地会话已清，
                    // 不提示的话用户只会发现自己莫名未登录。主动登出与「压根没会话」不提示
                    if (state.reason is SignOutReason.SessionEnded) {
                        SignInFailureBus.emit(SignInFailureReason.SESSION_EXPIRED)
                    }
                }
                handled = state
                val next = when (state) {
                    // 原样透传：restore 之前「是否登录」还没有答案，当未登录会让登录用户在
                    // 那一小段里被按匿名对待（见 AuthState.Unknown）
                    LoginbaseState.Unknown -> AuthState.Unknown
                    is LoginbaseState.SignedOut -> AuthState.LoggedOut
                    // RefreshFailed 不是登出（库文档硬性要求）：多半只是弱网，当登出处理会把
                    // 漫游/地铁用户踢下线
                    LoginbaseState.SignedIn, is LoginbaseState.RefreshFailed ->
                        if (isGuest) AuthState.Guest else AuthState.LoggedIn
                }
                // 登录与启动恢复会话都经过这里。要赶在界面看到「已登录」之前：随后的账号同步会先把 Pro
                // 写成 false，等到 [transferGuestPurchase] 再标记就已经闪过一下免费版了
                if (next is AuthState.LoggedIn && _authState.value !is AuthState.LoggedIn &&
                    localAccount.guestPurchaseOwner() != null
                ) {
                    beginPurchaseSync()
                }
                _authState.value = next
            }
        }
    }

    /** 请求登录：弹 App 内登录面板（邮箱输入 + GitHub 按钮同屏） */
    override fun signIn(source: String) {
        LoginSheetBus.request(source)
    }

    override suspend fun ensureSession(): Boolean = guestMutex.withLock {
        // 恢复会话前不知道有没有登录，等它落定；不拿 accessToken() 判断，弱网下它为 null 但会话还在
        // 未登录时还要等上面的收集处理完这次「未登录」：它的收尾会清游客标记，晚于下面就把刚打的标记抹了。
        // 两个状态一起看：等待期间 OAuth 回跳可能换来会话，只等 LoggedOut 会永远等不到
        val settled = combine(client.authState, _authState, ::Pair).first { (state, handled) ->
            state != LoginbaseState.Unknown && (state !is LoginbaseState.SignedOut || handled == AuthState.LoggedOut)
        }
        if (settled.first !is LoginbaseState.SignedOut) return true
        // 被动失效的会话不清本地档案：留着的话，新建的游客会顶着上一个人的头像与 Pro
        StoreBillingHolder.invalidateSession()
        localAccount.clearProfile()
        // 先标记再建：反过来会先闪一下「已登录」
        localAccount.setGuest(true)
        try {
            client.signInAsGuest()
            // 插件可能缓存着「没有 token」，不清的话下一个请求要先吃一次 401
            clearAuthTokenCache()
            true
        } catch (e: CancellationException) {
            throw e
        } catch (e: IllegalStateException) {
            true // 等待期间用户自己登录了
        } catch (e: Exception) {
            false
        } finally {
            if (client.authState.value is LoginbaseState.SignedOut) localAccount.setGuest(false)
        }
    }

    /**
     * 登录成功（邮箱或 GitHub）后调用，此前不是游客则什么都不做。
     * 状态随之变成已登录，App 根部同步完账号会接着调 [transferGuestPurchase]。
     */
    fun onSignedIn() {
        if (!localAccount.currentIsGuest()) return
        // 没经过登出就换了会话：在途的游客响应要作废，插件里缓存的游客 token 也要清（服务端不吊销旧会话，它仍然有效）
        StoreBillingHolder.invalidateSession()
        clearAuthTokenCache()
        localAccount.setGuest(false)
    }

    private fun beginPurchaseSync() {
        _purchaseSyncing.value = true
        syncTimeoutJob?.cancel()
        // 账号同步失败就轮不到转移，商店 SDK 也可能迟迟不回，都不能让界面一直停在「正在同步」
        syncTimeoutJob = scope.launch {
            delay(PURCHASE_SYNC_TIMEOUT_MS)
            _purchaseSyncing.value = false
        }
    }

    private fun endPurchaseSync() {
        syncTimeoutJob?.cancel()
        _purchaseSyncing.value = false
    }

    private fun cancelTransfer() {
        transferJob?.cancel()
        endPurchaseSync()
    }

    /**
     * 把游客名下的商店订阅归到刚同步过的登录账号 [userId]。登录后与每次启动都调，没有待转移的就什么都不做。
     *
     * 邮箱没人用时服务端把它绑到了游客账号上，user_id 不变、订阅原地不动；否则是切到了另一个账号，
     * 订阅还挂在原游客名下，要同步一次商店购买让 RevenueCat 转过来（服务端收 TRANSFER 挪行）。
     * 没同步成就留着记录，下次启动再试——用户付过钱，不能因为一次断网就丢。
     */
    fun transferGuestPurchase(userId: String) {
        val owner = localAccount.guestPurchaseOwner() ?: return
        if (owner == userId) {
            localAccount.setGuestPurchaseOwner(null)
            endPurchaseSync()
            return
        }
        val billing = StoreBillingHolder.instance ?: return endPurchaseSync()
        transferJob?.cancel()
        transferJob = scope.launch {
            try {
                val moved = billing.syncPurchases() ?: return@launch
                // 商店 SDK 的等待不响应取消，等它回来时可能已经登出，甚至换了下一个游客
                ensureActive()
                localAccount.setGuestPurchaseOwner(null)
                if (moved) awaitPro()
            } finally {
                // 被取消的不收尾：取消方已收过，此刻的状态可能属于接替它的那一次
                if (isActive) endPurchaseSync()
            }
        }
    }

    override fun signOut() {
        scope.launch {
            cancelTransfer()
            // 本地清理排在 client.signOut() 前：后者要等 DELETE /sessions 返回，慢网下可达 15s
            clearLocalUserState()
            setAnalyticsUser(null)
            track(AppEvent.SignedOut)
            client.signOut()
        }
    }

    /**
     * 凭邮箱验证码注销账号，失败抛 loginbase 的异常且保持登录。
     *
     * 在进程级 [scope] 里跑：请求发出后账号可能已经删了，调用方（面板）中途消失也得把本地收尾做完。
     */
    suspend fun deleteAccount(code: String, userId: String) {
        scope.async {
            // 队列里的事件带着 user_id。留到注销之后才上传，会把刚抹掉的账号标识又写回服务端，
            // 所以先停止打标、把积压发完；发不完（弱网）也不拦注销
            setAnalyticsUser(null)
            withTimeoutOrNull(FLUSH_TIMEOUT_MS) { Eventbase.flush() }
            try {
                client.deleteAccount(code)
            } catch (e: Throwable) {
                if (client.authState.value !is LoginbaseState.SignedOut) setAnalyticsUser(userId)
                throw e
            }
            cancelTransfer()
            clearLocalUserState()
            track(AppEvent.AccountDeletion(AccountDeletionStep.DELETED, ActionOutcome.OK))
        }.await()
    }

    override suspend fun getAccessToken(): String? = client.accessToken()

    override suspend fun refreshAccessToken(): String? =
        when (val outcome = client.refresh()) {
            is RefreshOutcome.Success -> outcome.tokens.accessToken
            // SessionEnded 的提示由 authState 收集器发出（会话终结必然过那条路）；
            // Failed（弱网等暂时性）/ NoSession 不提示，会话可能好好的
            else -> null
        }
}

/** 权益等 webhook 落库，按收银台对账的同一节奏重查。 */
private suspend fun awaitProOnServer() {
    val users = UserRepository()
    ProCheckout.reconcile { users.syncMe() != null && globalSettingsManager.currentIsPro() }
}

/** 登出与注销的本地清理。仅限用户主动发起：它会清收藏等用户数据，被动的会话失效不得复用。 */
private fun clearSignedInUserState() {
    StoreBillingHolder.invalidateSession()
    SettingsLocalAccount.clearProfile()
    // 还没转移成的订阅也不留给下一个登录的人
    SettingsLocalAccount.setGuestPurchaseOwner(null)
    globalSettingsManager.followServerDefault()
    globalFavoriteRepository.onSignOut()
}

/** GitHub 授权结束后，面板需要据此恢复 UI 的结果（成功不在此列——成功直接关面板） */
enum class GithubAuthResult {
    FAILED,
    // 授权已过、换 token 的请求没发出去：GitHub 那边没坏，红字不能指向它
    NETWORK_FAILED,
    CANCELED,
}

/**
 * 登录面板请求总线。用 StateFlow 而非事件流——「当前是否有待处理的登录请求」是状态，
 * 配置变更重建后收集者能立刻恢复。
 */
object LoginSheetBus {
    private val _request = MutableStateFlow<String?>(null)

    /** 当前待处理的登录来源（null = 无请求） */
    val request: StateFlow<String?> = _request

    /**
     * GitHub 授权的结果，由常驻的 [whl.trending.ai.ui.common.OAuthOutcomeHost] 写、面板读。
     * 面板不直接订阅 `client.oauthResults`：授权跳出 App 回来时面板可能已不存在，结果会没有消费者。
     */
    private val _githubResult = MutableStateFlow<GithubAuthResult?>(null)
    val githubResult: StateFlow<GithubAuthResult?> = _githubResult

    /**
     * 发起一次登录请求。**漏斗起点 `auth_started` 记在这里**而非面板 composition——
     * 面板的 `LaunchedEffect` 随 Activity 重建重跑，一次登录会记成两条 started。
     * 同一入口的重复请求直接忽略，避免虚高分母。
     */
    fun request(source: String) {
        if (_request.value == source) return
        // 上一轮遗留的失败若留着，面板一打开就顶着红字
        _githubResult.value = null
        _request.value = source
        // 开一条 flow 串起本次登录：回跳可能是冷启动，终态事件靠落盘的 flow_id 才接得回同一个漏斗
        track(
            AppEvent.AuthStarted(AuthAction.SIGN_IN, method = "sheet", source = source),
            Eventbase.startFlow(),
        )
    }

    fun reportGithubResult(result: GithubAuthResult) {
        _githubResult.value = result
    }

    /**
     * 每次点 GitHub 按钮前调用。结果是 StateFlow，同一面板内连着两次同样的结果（取消→再取消）
     * 第二次不会发射，面板的等待态就永远解不开。
     */
    fun beginGithubAttempt() {
        _githubResult.value = null
    }

    fun clear() {
        _request.value = null
        _githubResult.value = null
    }
}

/**
 * 进程级初始化，Android 在 MainActivity.onCreate、iOS 在 MainViewController 调用。传入的 TokenStore 必须同步 commit 落盘
 * （服务端「丢回执救活」的配套硬要求）——别改用 App 那份异步 apply 的 `Settings`，进程被杀会丢刚轮换的令牌。
 *
 * @param httpEngine 取 engine 的工厂而非 engine 本身：幂等分支要先返回，否则每次重复调用都会
 *   白建一个持有原生会话对象的 engine 且无人 close。缺省 null = 让 ktor 自行发现。
 */
// ClientInfo 对不合规的版本串直接抛；版本来自构建脚本、理论不会不合规，但登录初始化不能因统计字段崩
private fun loginbaseClientInfo(): ClientInfo? = runCatching {
    ClientInfo(
        appName = "TrendingAI",
        version = getAppVersion(),
        platform = if (isIosPlatform()) ClientPlatform.IOS else ClientPlatform.ANDROID,
        deviceInfo = getDeviceInfo(),
    )
}.getOrNull()

fun initLoginbaseAuth(
    tokenStore: TokenStore,
    httpEngine: () -> HttpClientEngine? = { null },
): LoginbaseAuthManager {
    // 幂等：本函数会被 Activity 重建路径反复经过
    (globalAuthManager as? LoginbaseAuthManager)?.let { return it }
    val client = AuthClient(AUTH_BASE_URL, tokenStore) {
        this.httpEngine = httpEngine()
        // 邮件语言取 App 自己的语言开关，不走库的平台推断：Compose 的资源不进 iOS bundle 的
        // .lproj，NSBundle.preferredLocalizations 因此恒为 en，界面中文的用户会收到英文验证码邮件
        // （2026-09-01 实测）
        localeProvider = { globalSettingsManager.uiLanguage() }
        this.client = loginbaseClientInfo()
    }
    val manager = LoginbaseAuthManager(client)
    globalAuthManager = manager
    return manager
}
