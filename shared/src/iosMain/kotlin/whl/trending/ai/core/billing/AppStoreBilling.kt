package whl.trending.ai.core.billing

import com.revenuecat.purchases.kmp.Purchases
import com.revenuecat.purchases.kmp.PurchasesConfiguration
import com.revenuecat.purchases.kmp.ktx.awaitLogIn
import com.revenuecat.purchases.kmp.ktx.awaitLogOut
import com.revenuecat.purchases.kmp.ktx.awaitOfferings
import com.revenuecat.purchases.kmp.ktx.awaitPurchase
import com.revenuecat.purchases.kmp.ktx.awaitRestore
import com.revenuecat.purchases.kmp.ktx.awaitSyncPurchases
import com.revenuecat.purchases.kmp.models.Package
import com.revenuecat.purchases.kmp.models.PurchasesTransactionException
import kotlin.concurrent.Volatile
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import whl.trending.ai.core.platform.debugLog

/**
 * RevenueCat 的 App Store 公开 SDK key（`appl_` 开头，本就随 App 分发，不是机密）。
 * 空串表示后台还没配 iOS App：订阅页拿不到价格、买不了，但**不回落 Paddle**——iOS 上任何外部购买入口都违反审核指南 3.1.1。
 */
private const val APP_STORE_API_KEY = "appl_jyRNEuHRIgFwIvtrnVhjtCCBvWL"

/** RevenueCat 后台的 entitlement 标识；只用于恢复购买的本地判断，权益真相仍在服务端。 */
private const val ENTITLEMENT = "pro"

/** iOS 的订阅一律走 App Store 结算（经 RevenueCat）。与 Play 实现（androidApp/src/play）同构，幂等。 */
fun installAppStoreBilling() {
    if (StoreBillingHolder.instance == null) StoreBillingHolder.instance = AppStoreBilling()
}

private class AppStoreBilling : StoreBilling {
    override val store = "app_store"
    override val manageUrl = APP_STORE_MANAGE_URL

    /** 应当对齐到的购买身份（userId 与 installId）；null 表示未登录，回到匿名。 */
    @Volatile
    private var target: Pair<String, String>? = null
    override val currentUserId: String? get() = target?.first

    @Volatile
    private var packages: Map<String, Package> = emptyMap()

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main)

    /** logIn / logOut 是异步的：全部经 [align] 串行，后发起的不会被先发起的盖掉。 */
    private val identity = Mutex()

    /** 首次用到才 configure；lazy 自带锁，拉价与对齐身份同时到也只配一次。未配 key 时抛出，由各调用点按「商店不可用」处理。 */
    private val sdk: Purchases by lazy {
        check(APP_STORE_API_KEY.isNotEmpty()) { "RevenueCat iOS key 未配置" }
        Purchases.configure(PurchasesConfiguration(APP_STORE_API_KEY))
        Purchases.sharedInstance
    }

    private fun purchases(): Purchases = sdk

    override fun identify(userId: String, installId: String) {
        target = userId to installId
        alignLater()
    }

    override fun reset() {
        target = null
        packages = emptyMap()
        alignLater()
    }

    private fun alignLater() {
        scope.launch {
            try { align() } catch (e: CancellationException) { throw e } catch (e: Exception) { log("align identity", e) }
        }
    }

    /**
     * 把 RevenueCat 的身份对齐到 [target]，返回对齐后的 userId（未登录为 null）。下单与恢复前都先等它：
     * 身份没切过去就买，购买会归到匿名 ID 或上一个账号，webhook 找不到人。
     */
    private suspend fun align(): String? = identity.withLock {
        val want = target
        if (want == null) {
            if (Purchases.isConfigured && !Purchases.sharedInstance.isAnonymous) Purchases.sharedInstance.awaitLogOut()
            return@withLock null
        }
        val p = purchases()
        if (p.appUserID != want.first) p.awaitLogIn(want.first)
        p.setAttributes(mapOf("install_id" to want.second))
        // 切换期间又换了人：这次作废，不能拿旧身份去下单
        want.first.takeIf { target == want }
    }

    override suspend fun loadPlans(): List<StorePlan>? = try {
        val offering = purchases().awaitOfferings().current
        val found = listOfNotNull(offering?.annual?.let { "annual" to it }, offering?.monthly?.let { "monthly" to it }).toMap()
        packages = found
        found.takeIf { it.size == 2 }?.map { (plan, pkg) ->
            StorePlan(plan, pkg.storeProduct.price.formatted, pkg.storeProduct.price.amountMicros)
        }
    } catch (e: CancellationException) {
        throw e
    } catch (e: Exception) {
        log("load offerings", e)
        null
    }

    override suspend fun purchase(plan: String): StorePurchaseResult {
        val pkg = packages[plan] ?: return StorePurchaseResult.FAILED
        return try {
            align() ?: return StorePurchaseResult.FAILED
            purchases().awaitPurchase(pkg)
            StorePurchaseResult.SUCCESS
        } catch (e: PurchasesTransactionException) {
            if (e.userCancelled) {
                StorePurchaseResult.CANCELLED
            } else {
                log("purchase", e)
                StorePurchaseResult.FAILED
            }
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            log("purchase", e)
            StorePurchaseResult.FAILED
        }
    }

    override suspend fun restore(): Boolean? = try {
        // 恢复到的订阅归当前会话的人：同样先对齐身份
        if (align() == null) null else purchases().awaitRestore().entitlements.active.containsKey(ENTITLEMENT)
    } catch (e: CancellationException) {
        throw e
    } catch (e: Exception) {
        log("restore", e)
        null
    }

    override suspend fun syncPurchases(): Boolean? = try {
        if (align() == null) null else purchases().awaitSyncPurchases().entitlements.active.containsKey(ENTITLEMENT)
    } catch (e: CancellationException) {
        throw e
    } catch (e: Exception) {
        log("sync purchases", e)
        null
    }

    private fun log(what: String, e: Exception) = debugLog("StoreBilling", "$what failed: ${e.message}")
}
