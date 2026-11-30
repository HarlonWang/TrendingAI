package whl.trending.ai.ui.subscription

import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowRight
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.LifecycleResumeEffect
import kotlinx.coroutines.launch
import org.jetbrains.compose.resources.stringResource
import trendingai.shared.generated.resources.Res
import trendingai.shared.generated.resources.account_manage_subscription
import trendingai.shared.generated.resources.account_manage_subscription_hint
import trendingai.shared.generated.resources.account_subscription_via_web
import trendingai.shared.generated.resources.subscription_cancel_scheduled
import trendingai.shared.generated.resources.subscription_period_end
import trendingai.shared.generated.resources.subscription_portal_failed
import trendingai.shared.generated.resources.subscription_title
import whl.trending.ai.core.DateTimeUtils
import whl.trending.ai.core.analytics.ActionOutcome
import whl.trending.ai.core.analytics.AppEvent
import whl.trending.ai.core.analytics.SubscriptionActionKind
import whl.trending.ai.core.analytics.track
import whl.trending.ai.core.billing.StoreBillingHolder
import whl.trending.ai.core.billing.storeManageUrlOf
import whl.trending.ai.core.platform.openUrl
import whl.trending.ai.data.model.PaddleSubscription
import whl.trending.ai.data.model.StoreSubscription
import whl.trending.ai.data.model.SubscriptionResponse
import whl.trending.ai.data.repository.BillingRepository
import wang.harlon.appsettings.ui.InfoDialog
import wang.harlon.appsettings.ui.SettingsGroup

/**
 * 账户页的「管理订阅」行，只做跳转入口，去哪里由生效中 Pro 的来源（服务端 `source`）决定：
 * - 商店订阅（Google Play / App Store）跳各自系统的订阅页，任何渠道的包上都一样；
 * - Paddle 订阅跳 Paddle 客户门户——取消完全由门户承担，门户深链同时满足支付宝/微信「便捷解约」的
 *   合规要求，自建取消界面既多余又更难合规。**商店结算构建（Play 渠道）里不放这个入口**：
 *   门户属外部购买链接（Play 付款政策），只用一行文字告知 Pro 来自网页。
 *
 * 数据与整页解耦（同 `PlanUsageCard` 的做法）：自己拉 `/api/billing/subscription`，
 * 失败或无订阅时**整行不显示**。于是它天然只对订阅者出现：
 * Sponsors 那条通道的 Pro 用户查不到订阅记录，他们的续费本就在 GitHub 上管，
 * 不该在这里给一个点进去是别人家页面的入口。
 *
 * 门户会话是临时的、不可缓存，所以在点击时才现取，而不是随页面加载预取。
 */
@Composable
fun ManageSubscriptionItem(
    isPro: Boolean,
    repository: BillingRepository = remember { BillingRepository() },
) {
    var subscription by remember { mutableStateOf<SubscriptionResponse?>(null) }
    var opening by remember { mutableStateOf(false) }
    var failed by remember { mutableStateOf(false) }
    val scope = rememberCoroutineScope()

    // 只有 Pro 才查：免费用户不可能有生效订阅，没必要为每次进账户页多打一个请求。
    //
    // 用 ON_RESUME 而不是 LaunchedEffect：取消/换卡都发生在 Paddle 客户门户里，也就是
    // App 之外，**没有任何回调会通知我们状态变了**。而取消后权益保留到期末（status 仍是
    // active、isPro 仍是 true），拿 isPro 当 key 的话 key 根本不变、不会重拉——用户从门户
    // 取消完回来，看到的还是「x 月 x 日到期」，会以为取消没成功（真机实测）。
    // 回前台重新对账是唯一能覆盖门户操作的时机。
    LifecycleResumeEffect(isPro) {
        val job = scope.launch {
            subscription = if (isPro) repository.fetchSubscription() else null
        }
        onPauseOrDispose { job.cancel() }
    }

    val response = subscription ?: return
    // source 为空而有 Paddle 行：服务端还没下发 source 的那段时间按老行为走门户
    val source = response.source ?: if (response.subscription != null) "paddle" else return
    val storeSub = when (source) {
        "google" -> response.google
        "apple" -> response.apple
        else -> null
    }
    val storeUrl = storeManageUrlOf(source)
    // 商店结算构建里的 Paddle 订阅：只告知，不给入口
    val viaWebOnly = storeUrl == null && StoreBillingHolder.instance != null
    val paddleSub = response.subscription

    if (failed) {
        InfoDialog(
            title = stringResource(Res.string.subscription_title),
            content = stringResource(Res.string.subscription_portal_failed),
            onDismiss = { failed = false },
        )
    }

    val description = when {
        viaWebOnly -> stringResource(Res.string.account_subscription_via_web)
        storeSub != null -> supportingTextOf(storeSub)
        paddleSub != null -> supportingTextOf(paddleSub)
        else -> stringResource(Res.string.account_manage_subscription_hint)
    }
    val onClick: (() -> Unit)? = when {
        viaWebOnly -> null
        storeUrl != null -> ({
            openUrl(storeUrl)
            track(AppEvent.SubscriptionAction(SubscriptionActionKind.MANAGE, ActionOutcome.OK))
        })
        else -> ({
            opening = true
            scope.launch {
                // finally 而不是顺序赋值：请求被取消时（协程抛 CancellationException）
                // 也要放开点击态。当前 opening 与 scope 同属一个 composition、一起销毁，
                // 卡死不会真的发生；但一旦有人把它改成 rememberSaveable、或换成生命周期
                // 更长的 scope，这一行就是「整行永久点不动」与否的分界。
                try {
                    val portal = repository.createPortal()
                    // 优先落在取消页：点进「管理订阅」的人多数是来退订的，少一跳
                    val url = portal?.cancel ?: portal?.overview
                    if (url != null) openUrl(url) else failed = true
                    // 记在结果已知处而不是点击处：点了打不开的那部分人正是要盯的
                    track(
                        AppEvent.SubscriptionAction(
                            SubscriptionActionKind.MANAGE,
                            if (url != null) ActionOutcome.OK else ActionOutcome.ERROR,
                        )
                    )
                } finally {
                    opening = false
                }
            }
        })
    }

    // 与账户页其余入口（GithubEntryCard / LinkGithubCard）同一套卡片语言：
    // 这一行就排在它们旁边，用裸 ListItem 会在同一页出现两种卡片形状与间距。
    SettingsGroup(modifier = Modifier.padding(horizontal = 16.dp, vertical = 8.dp)) {
        settingsItem(
            title = { Text(stringResource(Res.string.account_manage_subscription)) },
            description = { Text(description) },
            trailing = {
                if (onClick != null) Icon(Icons.AutoMirrored.Filled.KeyboardArrowRight, contentDescription = null)
            },
            enabled = !opening,
            onClick = onClick,
        )
    }
}

/**
 * 副标题：已约定周期末取消时如实说明，否则报下次续费日期。
 * 两者必须分开说——「取消」（停续费、用到期末）与「立即失效」是完全不同的承诺。
 */
@Composable
private fun supportingTextOf(sub: PaddleSubscription): String = when {
    sub.cancelScheduled -> stringResource(Res.string.subscription_cancel_scheduled)
    sub.currentPeriodEnd != null ->
        stringResource(
            Res.string.subscription_period_end,
            DateTimeUtils.formatToLocalTime(sub.currentPeriodEnd).take(10),
        )
    else -> stringResource(Res.string.account_manage_subscription_hint)
}

/** 商店订阅的副标题：关了自动续费的如实说明（仍可用到期末），否则报到期（即下次续费）日期。 */
@Composable
private fun supportingTextOf(sub: StoreSubscription): String = when {
    sub.status == "cancelled" -> stringResource(Res.string.subscription_cancel_scheduled)
    // 扣款失败的宽限期：到期日不是「下次续费」，不报日期，引导去商店的订阅页处理
    sub.status == "billing_issue" -> stringResource(Res.string.account_manage_subscription_hint)
    sub.expiresAt != null ->
        stringResource(Res.string.subscription_period_end, DateTimeUtils.formatToLocalTime(sub.expiresAt).take(10))
    else -> stringResource(Res.string.account_manage_subscription_hint)
}
