package whl.trending.ai

import android.app.Activity
import android.app.Application
import android.os.Bundle
import android.util.Log
import com.revenuecat.purchases.Package
import com.revenuecat.purchases.PurchaseParams
import com.revenuecat.purchases.Purchases
import com.revenuecat.purchases.PurchasesConfiguration
import com.revenuecat.purchases.PurchasesTransactionException
import com.revenuecat.purchases.awaitLogIn
import com.revenuecat.purchases.awaitLogOut
import com.revenuecat.purchases.awaitOfferings
import com.revenuecat.purchases.awaitPurchase
import com.revenuecat.purchases.awaitRestore
import com.revenuecat.purchases.awaitSyncPurchases
import java.lang.ref.WeakReference
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import whl.trending.ai.core.billing.PLAY_STORE_MANAGE_URL
import whl.trending.ai.core.billing.StoreBilling
import whl.trending.ai.core.billing.StoreBillingHolder
import whl.trending.ai.core.billing.StorePlan
import whl.trending.ai.core.billing.StorePurchaseResult

/**
 * RevenueCat 的 Google Play 公开 SDK key（`goog_` 开头，本就随 APK 分发，不是机密）。
 * 空串表示 RevenueCat 还没配 Play App：此时不注入，Play 渠道与其他渠道一样外跳 Paddle。
 */
private const val PLAY_API_KEY = "goog_ZtJkYBAtpxiJGjSzMeDSZSuzvhP"

/** RevenueCat 后台的 entitlement 标识；只用于恢复购买的本地判断，权益真相仍在服务端。 */
private const val ENTITLEMENT = "pro"

private const val TAG = "StoreBilling"

/** Play 渠道：订阅走 Google Play 结算（经 RevenueCat）。debug 包的 applicationId 带 `.debug` 后缀，Play 不认，买不了属正常。 */
fun installStoreBilling(app: Application) {
    if (PLAY_API_KEY.isEmpty()) return
    val billing = PlayStoreBilling(app)
    app.registerActivityLifecycleCallbacks(billing)
    StoreBillingHolder.instance = billing
}

private class PlayStoreBilling(private val app: Application) : StoreBilling, Application.ActivityLifecycleCallbacks {
    override val store = "play_store"
    override val manageUrl = PLAY_STORE_MANAGE_URL

    /** 应当对齐到的购买身份（userId 与 installId）；null 表示未登录，回到匿名。 */
    @Volatile
    private var target: Pair<String, String>? = null
    override val currentUserId: String? get() = target?.first
    private var packages: Map<String, Package> = emptyMap()

    /** 下单要拿 Activity 起 Play 的购买弹层；只留弱引用，跟着前台 Activity 走。 */
    private var activity = WeakReference<Activity>(null)

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)

    /** RevenueCat 的 logIn / logOut 是异步的：全部经 [align] 串行，后发起的不会被先发起的盖掉。 */
    private val identity = Mutex()

    /** 首次用到才 configure：不订阅的用户启动时不付这份初始化成本。 */
    @Synchronized
    private fun purchases(): Purchases {
        if (!Purchases.isConfigured) Purchases.configure(PurchasesConfiguration.Builder(app, PLAY_API_KEY).build())
        return Purchases.sharedInstance
    }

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
            try { align() } catch (e: Exception) { Log.w(TAG, "align identity failed", e) }
        }
    }

    /**
     * 把 RevenueCat 的身份对齐到 [target]，返回对齐后的 userId（未登录为 null）。下单与恢复前都先等它：
     * 身份没切过去就买，购买会归到匿名 ID 或上一个账号，webhook 找不到人。
     * install_id 在登录完成之后才写：随 webhook 的 subscriber_attributes 带到服务端，成单事件靠它归属设备。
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
            StorePlan(plan, pkg.product.price.formatted, pkg.product.price.amountMicros)
        }
    } catch (e: CancellationException) {
        throw e
    } catch (e: Exception) {
        Log.w(TAG, "load offerings failed", e)
        null
    }

    override suspend fun purchase(plan: String): StorePurchaseResult {
        val pkg = packages[plan] ?: return StorePurchaseResult.FAILED
        val host = activity.get() ?: return StorePurchaseResult.FAILED
        return try {
            align() ?: return StorePurchaseResult.FAILED
            withContext(Dispatchers.Main) { purchases().awaitPurchase(PurchaseParams.Builder(host, pkg).build()) }
            StorePurchaseResult.SUCCESS
        } catch (e: PurchasesTransactionException) {
            if (e.userCancelled) {
                StorePurchaseResult.CANCELLED
            } else {
                Log.w(TAG, "purchase failed", e)
                StorePurchaseResult.FAILED
            }
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            Log.w(TAG, "purchase failed", e)
            StorePurchaseResult.FAILED
        }
    }

    override suspend fun restore(): Boolean? = try {
        // 恢复到的订阅归当前登录的人：同样先对齐身份，未登录不恢复
        if (align() == null) null else purchases().awaitRestore().entitlements.active.containsKey(ENTITLEMENT)
    } catch (e: CancellationException) {
        throw e
    } catch (e: Exception) {
        Log.w(TAG, "restore failed", e)
        null
    }

    override suspend fun syncPurchases(): Boolean? = try {
        if (align() == null) null else purchases().awaitSyncPurchases().entitlements.active.containsKey(ENTITLEMENT)
    } catch (e: CancellationException) {
        throw e
    } catch (e: Exception) {
        Log.w(TAG, "sync purchases failed", e)
        null
    }

    override fun onActivityResumed(a: Activity) { activity = WeakReference(a) }
    override fun onActivityCreated(a: Activity, savedInstanceState: Bundle?) = Unit
    override fun onActivityStarted(a: Activity) = Unit
    override fun onActivityPaused(a: Activity) = Unit
    override fun onActivityStopped(a: Activity) = Unit
    override fun onActivitySaveInstanceState(a: Activity, outState: Bundle) = Unit
    override fun onActivityDestroyed(a: Activity) = Unit
}
