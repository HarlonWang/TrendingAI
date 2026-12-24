package whl.trending.ai.tinyui

import app.tinyui.AnalyticsSink
import app.tinyui.CapabilityRegistry
import app.tinyui.HttpChannel
import app.tinyui.HttpRequest
import app.tinyui.KtorChannel
import app.tinyui.LinkOpener
import app.tinyui.LocaleSource
import app.tinyui.PageError
import app.tinyui.PageSink
import app.tinyui.Session
import app.tinyui.SessionSource
import app.tinyui.TinyUIHost
import app.tinyui.components.ComponentRegistry
import app.tinyui.components.registerBuiltins
import kotlin.concurrent.Volatile
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.put
import kotlinx.serialization.json.putJsonObject
import okio.Path
import whl.trending.ai.auth.AuthState
import whl.trending.ai.auth.globalAuthManager
import whl.trending.ai.core.ProCheckout
import whl.trending.ai.core.analytics.AppEvent
import whl.trending.ai.core.analytics.track
import whl.trending.ai.core.analytics.trackPageEvent
import whl.trending.ai.core.billing.StoreBilling
import whl.trending.ai.core.billing.StoreBillingHolder
import whl.trending.ai.core.billing.StorePurchaseResult
import whl.trending.ai.core.platform.debugLog
import whl.trending.ai.core.platform.openUrl
import whl.trending.ai.data.local.globalSettingsManager
import whl.trending.ai.data.remote.TrendingApi
import whl.trending.ai.data.repository.UserRepository

/** 订阅页打开收银台后发来，宿主据此开始对账（ProCheckout.reconcile） */
private const val CHECKOUT_OPENED = "trendingai.checkout.opened"

/**
 * 商店结算的三个能力（Google Play；iOS 上架后是 App Store）。**所有渠道都注册**，宿主契约不随渠道分叉：
 * 不走商店结算的构建里 `plans` 答 `store: null`，页面据此回落 Paddle，另两个不会被调到。
 */
private const val STORE_PLANS = "trendingai.store.plans"
private const val STORE_PURCHASE = "trendingai.store.purchase"
private const val STORE_RESTORE = "trendingai.store.restore"

/** 进埋点的页面错误分类（词汇表 `tinyui_page_error`）：E5 是 schema 软降级不算错误 */
private val REPORTED_ERROR_KINDS = setOf("E1", "E2", "E6", "E7")

/**
 * 宿主版本写在根 `gradle.properties` 的 `tinyui.hostVersion`，这里读插件生成的 [TinyUIBuild.HOST_VERSION]。
 * 宿主对 TinyUI 页面的承诺变了（宿主组件、`host.call` 能力、网络通道、原生路由、是否提供会话、tinyui 下限、引擎）就加 1，
 * 并生成 `shared/tinyui-host/<n>.txt`（HostSnapshotTest，tinyui docs/updates.md §4.1）；单纯升 tinyui 不加。
 * 页面源码在 ../trendingai-tinyui。快照只认名字，`app` 通道带的身份与请求头变了测试不会拦、同样要加 1。
 * 加 1 之后到页面包在新版本下发布之前，从通道取内置包的构建都会失败，这段时间用页面源码构建（`tinyui.trendingai.dir`）。
 */
object TrendingTinyUI {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)

    /** App 级，全 App 一份（tinyui docs/native-api.md §1）：页面要的通用能力都由框架实现，这里只接 App 自己的东西 */
    val host: TinyUIHost by lazy {
        build(
            locale = globalSettingsManager.uiLanguageFlow.stateIn(scope, SharingStarted.Eagerly, globalSettingsManager.uiLanguage()),
            // 恢复会话前（Unknown）按未登录给页面，与原生侧「判 is LoggedIn」的口径一致
            session = globalAuthManager.authState.map { Session(it is AuthState.LoggedIn, null) }
                .stateIn(scope, SharingStarted.Eagerly, Session(globalAuthManager.authState.value is AuthState.LoggedIn, null)),
            dataDir = tinyuiUpdatesDir().parent!! / "tinyui-data",
        ).also { host ->
            host.events.subscribe(CHECKOUT_OPENED) { ProCheckout.markOpened() }
        }
    }

    /** 宿主契约（快照）只看组件、能力名、通道名与有没有会话；HostSnapshotTest 以假的状态源调它，不碰 App 单例 */
    internal fun build(locale: StateFlow<String>, session: StateFlow<Session>, dataDir: Path?) = TinyUIHost(
        components = ComponentRegistry().registerBuiltins(),
        capabilities = storeCapabilities { StoreBillingHolder.instance },
        sink = object : PageSink {
            // 各页的 Runtime 在 Default 线程上独立回调；写时复制的不可变集合，并发时最坏多报一条，不会炸
            @Volatile
            private var reported: Set<Triple<String, String, String>> = emptySet()

            override fun error(error: PageError) {
                debugLog("TinyUI", error.toString())
                if (error.kind !in REPORTED_ERROR_KINDS) return
                val key = Triple(error.page, error.kind, error.buildId)
                if (key in reported) return
                reported = reported + key
                track(AppEvent.TinyUIPageError(error.page, error.kind, error.buildId, error.message, error.entry))
            }

            override fun log(line: String) = debugLog("TinyUI", line)
        },
        channels = mapOf("app" to appChannel()),
        locale = LocaleSource(locale),
        session = SessionSource(session) { source -> withContext(Dispatchers.Main) { globalAuthManager.signIn(source) } },
        analytics = AnalyticsSink { name, props, _ -> trackPageEvent(name, props) },
        links = LinkOpener { url, _ -> openUrl(url) },
        dataDir = dataDir,
    )

    /**
     * [billing] 每次调用现取：注入发生在 Application.onCreate，早于任何页面，但契约快照测试里它恒为 null。
     * 价格只透传商店给的本地化字符串；年付省多少按两档的微单位金额算，与服务端 `/api/billing/prices` 同一口径。
     */
    private fun storeCapabilities(billing: () -> StoreBilling?) = CapabilityRegistry().apply {
        register(STORE_PLANS) { _, _ ->
            val store = billing()
            val plans = store?.loadPlans()?.associateBy { it.plan }
            val annual = plans?.get("annual")
            val monthly = plans?.get("monthly")
            buildJsonObject {
                put("store", store?.store)
                // 页面的 session 只有「登录与否」，游客在那里是未登录；不说这一声，页面不会去查游客名下的 Pro
                put("guest", globalAuthManager.authState.value is AuthState.Guest)
                if (annual != null && monthly != null) {
                    putJsonObject("annual") { put("formatted", annual.price) }
                    putJsonObject("monthly") { put("formatted", monthly.price) }
                    val yearOfMonthly = monthly.amountMicros * 12
                    val percent = if (yearOfMonthly > 0) ((yearOfMonthly - annual.amountMicros) * 100.0 / yearOfMonthly).toInt() else 0
                    put("annual_savings_percent", if (percent > 0) JsonPrimitive(percent) else JsonNull)
                }
            }.toString()
        }
        register(STORE_PURCHASE) { argsJson, _ ->
            val plan = Json.parseToJsonElement(argsJson).jsonObject["plan"]?.jsonPrimitive?.content
            val result = billing()?.takeIf { plan == "annual" || plan == "monthly" }?.let {
                if (ensureStoreIdentity()) it.purchase(plan!!) else StorePurchaseResult.FAILED
            }
            if (result == StorePurchaseResult.SUCCESS) syncEntitlement()
            buildJsonObject { put("result", (result ?: StorePurchaseResult.FAILED).wire) }.toString()
        }
        register(STORE_RESTORE) { _, _ ->
            val restored = billing()?.let { if (ensureStoreIdentity()) it.restore() else null }
            if (restored == true) syncEntitlement()
            buildJsonObject { put("restored", restored) }.toString()
        }
    }

    /**
     * 商店购买与恢复不要求登录（App Store 5.1.1(v)）：没有会话就静默建一个游客账号。购买身份必须是 user_id，
     * 所以每次都先 syncMe 对齐到当前会话，不能凭「之前同步过」跳过。
     */
    private suspend fun ensureStoreIdentity(): Boolean =
        globalAuthManager.ensureSession() && UserRepository().syncMe() != null

    /**
     * 商店购买 / 恢复成功后把权益同步到原生侧：订阅页自己查 `/api/me` 只更新页面，原生的 isPro 缓存不动的话，
     * 返回「我的」页仍是免费版，要到下次启动才变。权益等 webhook 落库，按收银台对账的同一节奏重查；不弹提示（页面已切成 Pro）。
     */
    private fun syncEntitlement() {
        // 权益要等 webhook，期间 isPro 还是 false：先记下是哪个游客买的，之后登录别的账号才知道要转移
        if (globalSettingsManager.currentIsGuestSession()) {
            globalSettingsManager.setGuestPurchaseOwner(StoreBillingHolder.instance?.currentUserId)
        }
        scope.launch {
            val users = UserRepository()
            ProCheckout.reconcile { users.syncMe() != null && globalSettingsManager.currentIsPro() }
        }
    }

    /** 与原生请求同一个 client（登录态、刷新、UA），另加安装标识：服务端按它记匿名额度与成单归因 */
    private fun appChannel(): HttpChannel {
        val ktor by lazy { KtorChannel(TrendingApi.sharedClient) }
        return HttpChannel { request ->
            ktor.request(HttpRequest(request.method, request.url, request.headers + ("X-Install-Id" to globalSettingsManager.getOrCreateInstallId()), request.body, request.timeoutMs))
        }
    }
}
