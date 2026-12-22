package whl.trending.ai.core.billing

import kotlin.concurrent.Volatile

/** 一档商店订阅：[plan] 取 "annual" / "monthly"，与 Paddle 档位同名；[price] 是商店给的本地化价格，直接上屏。 */
data class StorePlan(val plan: String, val price: String, val amountMicros: Long)

enum class StorePurchaseResult(val wire: String) {
    SUCCESS("success"),
    CANCELLED("cancelled"),
    FAILED("failed"),
}

/**
 * 商店结算（Google Play；iOS 上架后是 App Store），统一经 RevenueCat。
 *
 * 实现**不在本模块**：Play 结算库是非自由依赖，只能由 `androidApp` 的 play flavor 带入并注入到
 * [StoreBillingHolder]——放进这里会把它和 BILLING 权限带进 F-Droid / 官网包。没有注入的构建
 * （官网 / GitHub / F-Droid）继续外跳 Paddle。
 *
 * 权益以服务端为准：RevenueCat webhook 落库后 `/api/me` 的 `pro` 才是真相，这里只负责下单与恢复，
 * 不直接写本地 isPro。
 */
interface StoreBilling {
    /** 埋点与页面用的商店名，取值同词汇表 `checkout_step.store`：`play_store` / `app_store`。 */
    val store: String

    /** 本商店的订阅管理页（系统页，不是外部购买链接）。 */
    val manageUrl: String

    /**
     * 把商店侧的购买身份对齐到登录用户：RevenueCat 的 app_user_id 即 `app_users.user_id`，
     * 服务端 webhook 靠它归属订阅；[installId] 随订阅者属性带出，供成单事件归属设备。
     */
    fun identify(userId: String, installId: String)

    /** 最近一次 [identify] 的 userId，未登录为 null。只用来比对账号有没有换，不代表它仍是当前会话。 */
    val currentUserId: String?

    /** 退出登录 / 会话失效：回到匿名身份，避免下一个登录的人继承上一个人的购买归属。 */
    fun reset()

    /** 当前在售的年付、月付两档；拉不到或不齐返回 null（页面不报价，同 Paddle 的降级）。 */
    suspend fun loadPlans(): List<StorePlan>?

    suspend fun purchase(plan: String): StorePurchaseResult

    /** true 恢复到 Pro，false 没有可恢复的订阅，null 恢复失败。 */
    suspend fun restore(): Boolean?
}

/** 本构建的商店结算；null 表示不走商店结算（外跳 Paddle）。由 Application 在启动时注入一次。 */
object StoreBillingHolder {
    @Volatile
    var instance: StoreBilling? = null

    /** 每次退出登录都会变：跨过它的 `/api/me` 响应属于上一个会话，不得再落盘或拿去对齐购买身份。 */
    @Volatile
    var sessionEpoch: Int = 0
        private set

    /** 本会话在商店买过或恢复成功过。权益要等 webhook，期间 isPro 还是 false，登录切换账号时靠它判断要不要把订阅带过去。 */
    @Volatile
    var purchasedThisSession: Boolean = false

    /**
     * 作废在途请求。清本地用户数据时必须同步调用：[signedOut] 由会话状态的收集协程触发，
     * 晚于清理，中间回来的旧响应会把刚清掉的数据写回去。
     */
    fun invalidateSession() {
        sessionEpoch++
    }

    /** 退出登录 / 会话失效（非商店构建只推进 [sessionEpoch]）。 */
    fun signedOut() {
        sessionEpoch++
        purchasedThisSession = false
        instance?.reset()
    }
}

/**
 * 生效中 Pro 的来源（`/api/billing/subscription` 的 `source`）对应的订阅管理页。商店来源跳各自系统页，
 * 跨平台也成立（Play 买的在别的渠道包上照样跳 Play）。Paddle 来源返回 null，由调用方决定放不放门户：
 * 商店构建里 Paddle 门户属外部购买链接，不放。
 */
fun storeManageUrlOf(source: String?): String? = when (source) {
    "google" -> PLAY_STORE_MANAGE_URL
    "apple" -> APP_STORE_MANAGE_URL
    else -> null
}

const val PLAY_STORE_MANAGE_URL = "https://play.google.com/store/account/subscriptions?package=whl.trending.ai"
const val APP_STORE_MANAGE_URL = "https://apps.apple.com/account/subscriptions"
