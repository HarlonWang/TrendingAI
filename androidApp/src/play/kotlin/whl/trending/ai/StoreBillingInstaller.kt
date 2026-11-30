package whl.trending.ai

import android.app.Activity
import android.app.Application
import android.os.Bundle
import com.revenuecat.purchases.Package
import com.revenuecat.purchases.PurchaseParams
import com.revenuecat.purchases.Purchases
import com.revenuecat.purchases.PurchasesConfiguration
import com.revenuecat.purchases.PurchasesTransactionException
import com.revenuecat.purchases.awaitLogIn
import com.revenuecat.purchases.awaitOfferings
import com.revenuecat.purchases.awaitPurchase
import com.revenuecat.purchases.awaitRestore
import java.lang.ref.WeakReference
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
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

    private var userId: String? = null
    private var packages: Map<String, Package> = emptyMap()

    /** 下单要拿 Activity 起 Play 的购买弹层；只留弱引用，跟着前台 Activity 走。 */
    private var activity = WeakReference<Activity>(null)

    /** 首次用到才 configure：不订阅的用户启动时不付这份初始化成本。 */
    private fun purchases(): Purchases {
        if (!Purchases.isConfigured) Purchases.configure(PurchasesConfiguration.Builder(app, PLAY_API_KEY).build())
        return Purchases.sharedInstance
    }

    override fun identify(userId: String, installId: String) {
        this.userId = userId
        val p = purchases()
        if (p.appUserID != userId) p.logIn(userId)
        // 随 webhook 的 subscriber_attributes 带到服务端，成单事件靠它归属设备
        p.setAttributes(mapOf("install_id" to installId))
    }

    override fun reset() {
        userId = null
        packages = emptyMap()
        if (Purchases.isConfigured && !Purchases.sharedInstance.isAnonymous) Purchases.sharedInstance.logOut()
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
        null
    }

    override suspend fun purchase(plan: String): StorePurchaseResult {
        val uid = userId ?: return StorePurchaseResult.FAILED
        val pkg = packages[plan] ?: return StorePurchaseResult.FAILED
        val host = activity.get() ?: return StorePurchaseResult.FAILED
        return try {
            // identify 的 logIn 是异步的：下单前确保身份已切到当前用户，否则购买归到匿名 ID、webhook 找不到人
            val p = purchases()
            if (p.appUserID != uid) p.awaitLogIn(uid)
            withContext(Dispatchers.Main) { p.awaitPurchase(PurchaseParams.Builder(host, pkg).build()) }
            StorePurchaseResult.SUCCESS
        } catch (e: PurchasesTransactionException) {
            if (e.userCancelled) StorePurchaseResult.CANCELLED else StorePurchaseResult.FAILED
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            StorePurchaseResult.FAILED
        }
    }

    override suspend fun restore(): Boolean? = try {
        purchases().awaitRestore().entitlements.active.containsKey(ENTITLEMENT)
    } catch (e: CancellationException) {
        throw e
    } catch (e: Exception) {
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
