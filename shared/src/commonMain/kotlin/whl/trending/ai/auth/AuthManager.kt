package whl.trending.ai.auth

import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asSharedFlow

sealed interface AuthState {
    /**
     * 会话还没从存储恢复出来，「登录与否」尚无答案。**不等于未登录**：盘上可能正躺着有效令牌。
     * 判 `is LoggedIn` 的地方按未登录处理即可（至多少显示一瞬登录引导），但**据此下匿名结论、
     * 并把结果写进 UI 的地方必须先等它落定**——否则登录用户会被拉到匿名档数据（账户页配额卡）。
     */
    data object Unknown : AuthState
    data object LoggedOut : AuthState
    data object LoggedIn : AuthState

    /**
     * 游客账号：有会话，但邮箱与 GitHub 都还没有。未登录用户在商店购买或恢复购买时静默建的（App Store 5.1.1(v)：内购前注册必须可选）。
     * **界面上按未登录对待**（显示登录入口、不出登出与注销），所以判断「已登录」的地方照旧只认 [LoggedIn]；
     * 但请求照常带 token、Pro 也照常同步，要问「有没有会话」用 [hasSession]。
     */
    data object Guest : AuthState
}

/** 有会话可用（登录账号或游客账号）：能带 token 请求、要同步 Pro。 */
val AuthState.hasSession: Boolean get() = this is AuthState.LoggedIn || this is AuthState.Guest

/**
 * 登录失败的粗粒度归因，喂 [SignInHintHost] 的提示弹窗。
 * 登录面板内的失败不走这里（面板内联红字处理），只留「发生在别处、需要明确告知」的。
 */
enum class SignInFailureReason {
    USER_CANCELED, TIMEOUT, NETWORK, NO_BROWSER, CONFIG,

    /**
     * 刷新被 `invalid_refresh_token` 拒绝，本地会话已清。发生在任意页面的后台刷新里，
     * 不提示的话用户只会发现自己莫名未登录。
     */
    SESSION_EXPIRED,
    OTHER,
}

/**
 * 进程级登录失败事件总线。用一次性事件而非 authState——「失败」与「未登录」的稳态都是 LoggedOut。
 * 不挂 [AuthManager] 实例字段：配置变更会重建实例，OAuth 回调可能仍落旧实例、事件必丢。
 * replay=1 防「先失败、后组合」丢事件，收集侧处理后须调 [consume]。
 */
object SignInFailureBus {
    private val _events = MutableSharedFlow<SignInFailureReason>(replay = 1, extraBufferCapacity = 1)
    val events: Flow<SignInFailureReason> = _events.asSharedFlow()

    fun emit(reason: SignInFailureReason) {
        _events.tryEmit(reason)
    }

    fun consume() {
        _events.resetReplayCache()
    }
}

/**
 * 登录态抽象：shared/UI 只依赖本接口。
 * iOS 未接入前使用 NoopAuthManager（isSupported=false，UI 隐藏登录入口）。
 * 登录失败事件不经本接口，统一走 [SignInFailureBus]。
 */
interface AuthManager {
    val isSupported: Boolean
    val authState: StateFlow<AuthState>

    /**
     * 请求登录：发布到 [LoginSheetBus]，由 App 根部的 LoginSheetHost 弹登录面板。
     * @param source 登录入口标识（如 "home_avatar"），随 sign_in_* 埋点上报做入口归因
     */
    fun signIn(source: String)

    fun signOut()

    /**
     * 确保有会话：已有就直接返回，没有就静默建游客账号。只给商店购买 / 恢复购买用，别的地方不该凭空建账号。
     * 返回 false 表示建不出来（断网、限流、本构建不支持）。
     */
    suspend fun ensureSession(): Boolean = false

    /**
     * 当前 access token，无会话返回 null。**业务代码不该调它**——鉴权由
     * [whl.trending.ai.data.remote.installTrendingAuth] 装的 ktor `Auth` 插件统一处理，
     * 这里只是插件 `loadTokens` 的取值口。
     */
    suspend fun getAccessToken(): String?

    /**
     * 单飞刷新一次，返回新 token；放弃时返回 null（会话终结或暂时性失败均如此，
     * 二者的区分走 [authState]，插件只需要知道「还能不能重试」）。
     * 默认实现不刷新；loginbase 实现覆盖。
     */
    suspend fun refreshAccessToken(): String? = null
}

object NoopAuthManager : AuthManager {
    override val isSupported: Boolean = false
    override val authState: StateFlow<AuthState> = MutableStateFlow(AuthState.LoggedOut)
    override fun signIn(source: String) {}
    override fun signOut() {}
    override suspend fun getAccessToken(): String? = null
}

/** 仿 globalChatScreen 的依赖反转：Android 在 MainActivity.onCreate 注入实现 */
var globalAuthManager: AuthManager = NoopAuthManager

