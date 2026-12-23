package whl.trending.ai.chat

import io.ktor.client.HttpClient
import io.ktor.client.HttpClientConfig
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.emitAll
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.flowOf
import whl.trending.ai.auth.AuthState
import whl.trending.ai.auth.globalAuthManager
import whl.trending.ai.core.ContentReport
import whl.trending.ai.core.ProPaywall
import whl.trending.ai.core.analytics.AiKind
import whl.trending.ai.core.analytics.AiOutcome
import whl.trending.ai.core.analytics.AllowanceStep
import whl.trending.ai.core.analytics.AppEvent
import whl.trending.ai.core.analytics.VoiceInputOutcome
import whl.trending.ai.core.analytics.track
import whl.trending.ai.data.local.globalSettingsManager
import whl.trending.ai.data.remote.installTrendingAuth
import whl.trending.ai.data.remote.trackAuthTokenCache
import whl.trending.ai.ui.profile.ProBadge
import wang.harlon.chatbase.host.ChatAiEvent
import wang.harlon.chatbase.host.ChatAiOutcome
import wang.harlon.chatbase.host.ChatAllowanceStep
import wang.harlon.chatbase.host.ChatHost
import wang.harlon.chatbase.host.ChatVoiceOutcome
import wang.harlon.chatbase.host.chatHost

/**
 * chat 眼里的「已登录」是「服务端按账号档对待」，据此放行发图等功能。游客没付费时服务端按匿名档算，仍是未登录；
 * 买了 Pro 就得算已登录，否则付了费还被要求先登录（App Store 5.1.1(v)）。
 */
internal fun AuthState.countsAsLoggedIn(isPro: () -> Boolean) = this is AuthState.LoggedIn || (this is AuthState.Guest && isPro())

/**
 * chat SDK 宿主契约的 TrendingAI 实现：登录接 [globalAuthManager]、偏好接
 * [globalSettingsManager]、埋点映射回 [AppEvent] 词汇（事件表本身不变）。
 * 在 chat 任何 UI/引擎被触达之前调用 [installTrendingChatHost]（幂等）。
 */
private object TrendingChatHost : ChatHost {
    override val apiBaseUrl = "https://api.trendingai.cn/api"

    override val canSignIn: Boolean get() = globalAuthManager.isSupported
    override fun isLoggedInNow() = globalAuthManager.authState.value.countsAsLoggedIn { globalSettingsManager.currentIsPro() }
    // 收集时才解析 globalAuthManager：本对象在 Application / MainViewController 起点就装好，
    // 那时登录实现还没注入，初始化期求值会把 Noop 的 LoggedOut 永久钉死
    @OptIn(ExperimentalCoroutinesApi::class)
    override val isLoggedIn: Flow<Boolean> = flow {
        emitAll(
            globalAuthManager.authState.flatMapLatest { state ->
                if (state is AuthState.Guest) globalSettingsManager.isPro else flowOf(state is AuthState.LoggedIn)
            }.distinctUntilChanged(),
        )
    }
    override fun signIn(source: String) = globalAuthManager.signIn(source)
    override fun openPaywall(source: String) = ProPaywall.open(source)
    override fun reportGeneratedImage(imageUrl: String) = ContentReport.open(imageUrl)

    override fun currentIsPro() = globalSettingsManager.currentIsPro()
    override val isPro: Flow<Boolean> get() = globalSettingsManager.isPro
    override val chatModelChoice: Flow<String> get() = globalSettingsManager.chatModelChoice
    override fun currentChatModelChoice() = globalSettingsManager.currentChatModelChoice()
    override fun pinChatModel(id: String) = globalSettingsManager.pinChatModel(id)
    override fun followServerDefault() = globalSettingsManager.followServerDefault()

    override fun imagesMaxCount() = globalSettingsManager.chatImagesMaxCount()
    override fun imagesPerImageJpegKb() = globalSettingsManager.chatImagesPerImageJpegKb()
    override fun voiceMaxDurationMs() = globalSettingsManager.chatVoiceMaxDurationMs()
    override fun allowanceNoticedPeriod() = globalSettingsManager.currentAllowanceNoticedPeriod()
    override fun markAllowanceNoticed(period: String) = globalSettingsManager.setAllowanceNoticedPeriod(period)
    override fun installId() = globalSettingsManager.getOrCreateInstallId()

    /** 仅 app 语言为中文（或跟随系统且系统为中文）时用 zh，其余 en（与后端默认一致）。 */
    override suspend fun requestLang(): String = globalSettingsManager.uiLanguage()

    override fun configureHttpAuth(config: HttpClientConfig<*>) = config.installTrendingAuth()
    override fun registerAuthorizedClient(client: HttpClient) {
        client.trackAuthTokenCache()
    }

    override fun onAiEvent(event: ChatAiEvent) = track(
        when (event) {
            is ChatAiEvent.Requested -> AppEvent.AiRequested(
                kind = AiKind.CHAT,
                from = event.from,
                imageCount = event.imageCount,
            )
            is ChatAiEvent.Completed -> AppEvent.AiCompleted(
                kind = AiKind.CHAT,
                outcome = when (event.outcome) {
                    ChatAiOutcome.OK -> AiOutcome.OK
                    ChatAiOutcome.ERROR -> AiOutcome.ERROR
                    ChatAiOutcome.INTERRUPTED -> AiOutcome.INTERRUPTED
                },
                durationMs = event.durationMs,
                reason = event.reason,
                tier = event.tier,
            )
            is ChatAiEvent.VoiceInput -> AppEvent.VoiceInput(
                outcome = when (event.outcome) {
                    ChatVoiceOutcome.SENT -> VoiceInputOutcome.SENT
                    ChatVoiceOutcome.CANCELLED -> VoiceInputOutcome.CANCELLED
                    ChatVoiceOutcome.TOO_SHORT -> VoiceInputOutcome.TOO_SHORT
                    ChatVoiceOutcome.EMPTY -> VoiceInputOutcome.EMPTY
                    ChatVoiceOutcome.ERROR -> VoiceInputOutcome.ERROR
                    ChatVoiceOutcome.PERMISSION_DENIED -> VoiceInputOutcome.PERMISSION_DENIED
                    ChatVoiceOutcome.PRO_GATE -> VoiceInputOutcome.PRO_GATE
                },
                durationMs = event.durationMs,
            )
            is ChatAiEvent.AllowanceNotice -> AppEvent.AllowanceNotice(
                step = when (event.step) {
                    ChatAllowanceStep.LOW -> AllowanceStep.LOW
                    ChatAllowanceStep.EXHAUSTED -> AllowanceStep.EXHAUSTED
                    ChatAllowanceStep.SWITCHED_TO_DEFAULT -> AllowanceStep.SWITCHED_TO_DEFAULT
                },
            )
        },
    )

    override val proBadge: (@androidx.compose.runtime.Composable () -> Unit) = { ProBadge() }
}

fun installTrendingChatHost() {
    chatHost = TrendingChatHost
}
