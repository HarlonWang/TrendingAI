package whl.trending.ai.ui.profile

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowRight
import androidx.compose.material.icons.automirrored.filled.Logout
import androidx.compose.material.icons.filled.AccountCircle
import androidx.compose.material.icons.filled.DeleteForever
import androidx.compose.material.icons.filled.Favorite
import androidx.compose.material.icons.outlined.Info
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.ExperimentalMaterial3ExpressiveApi
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearWavyProgressIndicator
import androidx.compose.material3.ListItem
import androidx.compose.material3.ListItemDefaults
import androidx.compose.material3.LoadingIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedCard
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.pulltorefresh.PullToRefreshBox
import androidx.compose.material3.pulltorefresh.PullToRefreshDefaults
import androidx.compose.material3.pulltorefresh.rememberPullToRefreshState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.viewmodel.compose.viewModel
import coil3.compose.AsyncImage
import kotlin.math.roundToInt
import kotlin.time.Duration.Companion.minutes
import kotlinx.coroutines.delay
import org.jetbrains.compose.resources.stringResource
import trendingai.shared.generated.resources.Res
import trendingai.shared.generated.resources.account_github_entry
import trendingai.shared.generated.resources.account_github_entry_desc
import trendingai.shared.generated.resources.account_link_github
import trendingai.shared.generated.resources.account_link_github_desc
import trendingai.shared.generated.resources.account_plan_title
import trendingai.shared.generated.resources.account_pro_active
import trendingai.shared.generated.resources.account_signed_out_prompt
import trendingai.shared.generated.resources.account_signed_out_title
import trendingai.shared.generated.resources.account_signin_for_more
import trendingai.shared.generated.resources.account_tier_free
import trendingai.shared.generated.resources.account_tier_syncing
import trendingai.shared.generated.resources.account_upgrade_cta
import trendingai.shared.generated.resources.account_upgrade_hint
import trendingai.shared.generated.resources.cancel
import trendingai.shared.generated.resources.delete_account
import trendingai.shared.generated.resources.delete_account_done
import trendingai.shared.generated.resources.favorites
import trendingai.shared.generated.resources.profile_load_failed
import trendingai.shared.generated.resources.profile_quota_error
import trendingai.shared.generated.resources.profile_quota_exhausted
import trendingai.shared.generated.resources.profile_quota_help
import trendingai.shared.generated.resources.profile_quota_reset_hours
import trendingai.shared.generated.resources.profile_quota_reset_soon
import trendingai.shared.generated.resources.profile_quota_used
import trendingai.shared.generated.resources.profile_retry
import trendingai.shared.generated.resources.sign_in
import trendingai.shared.generated.resources.sign_out
import trendingai.shared.generated.resources.sign_out_confirm
import whl.trending.ai.auth.LoginbaseAuthManager
import whl.trending.ai.auth.globalAuthManager
import whl.trending.ai.auth.isGithubOAuthSupported
import whl.trending.ai.core.ProPaywall
import whl.trending.ai.core.AccountLink
import whl.trending.ai.core.DateTimeUtils
import whl.trending.ai.data.local.globalSettingsManager
import whl.trending.ai.data.model.MeUser
import whl.trending.ai.data.model.QuotaResponse
import wang.harlon.appsettings.ui.InfoDialog
import whl.trending.ai.ui.common.LocalContentBottomPadding
import whl.trending.ai.ui.common.LocalContentTopPadding
import wang.harlon.appsettings.ui.SettingsGroup
import whl.trending.ai.ui.subscription.ManageSubscriptionItem

/**
 * 个人中心：只讲「你是谁、你还剩多少额度、你收藏了什么」。
 *
 * 从上到下：身份区（含未登录引导）→ 套餐 & 用量（含升级 CTA）→ GitHub 主页入口卡
 * （仅 GitHub 用户）→ 收藏 → 退出登录 / 注销账号。
 *
 * 应用偏好全部在 [SettingsScreen]，入口挂在底栏的「⋯」扩展菜单上，本页不再重复。
 *
 * 本页是「我的」tab 的内容，不自带脚手架与顶栏：顶栏由 [HomeScreen] 统一提供，
 * 底栏要一直在，页面内套 Scaffold 会出现两层顶栏。
 *
 * 未登录用户同样可达：身份区显示登录引导、用量区显示匿名额度——不像旧个人主页那样
 * 对邮箱/匿名用户只剩空壳。GitHub 开发者档案（贡献图 + 动态流）在 [GithubProfileScreen]
 * 子页，本页不发任何 GitHub 请求。
 */
@OptIn(ExperimentalMaterial3Api::class, ExperimentalMaterial3ExpressiveApi::class)
@Composable
fun ProfileScreen(
    onNavigateToGithubProfile: () -> Unit,
    modifier: Modifier = Modifier,
    onNavigateToFavorites: () -> Unit = {},
) {
    val viewModel: ProfileViewModel = viewModel { ProfileViewModel() }
    val uiState by viewModel.uiState.collectAsState()
    val quotaHelp by viewModel.quotaHelp.collectAsState()
    // 未接入登录的平台（iOS NoopAuthManager）：身份/额度/GitHub/登录都无意义，
    // 隐藏这些动态区块，本页退化成「收藏 + 设置 + 关于」三个入口。
    val authSupported = globalAuthManager.isSupported
    LaunchedEffect(Unit) { if (authSupported) viewModel.load() }

    val isPro by globalSettingsManager.isPro.collectAsState(
        initial = globalSettingsManager.currentIsPro()
    )

    val loginbaseManager = globalAuthManager as? LoginbaseAuthManager
    val purchaseSyncing = loginbaseManager?.purchaseSyncing?.collectAsState()?.value == true

    var showSignOutDialog by remember { mutableStateOf(false) }
    // 存打开那一刻的用户：注销成功会先把 uiState.user 清空，面板不能因此提前消失、丢掉完成提示
    var deletingUser by remember { mutableStateOf<MeUser?>(null) }
    var showDeletedDialog by remember { mutableStateOf(false) }

    val pullToRefreshState = rememberPullToRefreshState()

    if (showSignOutDialog) {
        AlertDialog(
            onDismissRequest = { showSignOutDialog = false },
            title = { Text(stringResource(Res.string.sign_out)) },
            text = { Text(stringResource(Res.string.sign_out_confirm)) },
            confirmButton = {
                // 破坏性动作用 error 色与「取消」拉开权重（见 docs/interaction-consistency-audit.md 决策表）
                TextButton(
                    onClick = {
                        showSignOutDialog = false
                        // 停留在 Hub：登出后 VM 监听 authState 落回匿名态（身份区显示登录引导）
                        viewModel.signOut()
                    },
                    colors = ButtonDefaults.textButtonColors(
                        contentColor = MaterialTheme.colorScheme.error,
                    ),
                ) {
                    Text(stringResource(Res.string.sign_out))
                }
            },
            dismissButton = {
                TextButton(onClick = { showSignOutDialog = false }) {
                    Text(stringResource(Res.string.cancel))
                }
            },
        )
    }

    deletingUser?.let { user ->
        if (loginbaseManager != null) {
            DeleteAccountSheet(
                manager = loginbaseManager,
                user = user,
                onDeleted = {
                    deletingUser = null
                    showDeletedDialog = true
                },
                onDismiss = { deletingUser = null },
            )
        }
    }

    if (showDeletedDialog) {
        InfoDialog(
            title = stringResource(Res.string.delete_account),
            content = stringResource(Res.string.delete_account_done),
            onDismiss = { showDeletedDialog = false },
        )
    }

    PullToRefreshBox(
        // 未接入登录的平台（iOS）：身份/额度区块都已隐藏，下拉刷新会拉
        // profile/quota 却无任何可见变化——短路成 no-op，避免无谓网络开销。
        isRefreshing = authSupported && uiState.isRefreshing,
        state = pullToRefreshState,
        onRefresh = { if (authSupported) viewModel.refresh() },
        indicator = {
            PullToRefreshDefaults.LoadingIndicator(
                state = pullToRefreshState,
                isRefreshing = uiState.isRefreshing,
                // 指示器出生点在悬浮头部背后，要往下让（拉一下才见）
                modifier = Modifier
                    .align(Alignment.TopCenter)
                    .padding(top = LocalContentTopPadding.current),
            )
        },
        modifier = modifier.fillMaxSize(),
    ) {
        LazyColumn(
            modifier = Modifier.fillMaxSize(),
            // 首条从悬浮头部下面滚出来，末条从悬浮底栏下面滚出来
            contentPadding = PaddingValues(
                top = LocalContentTopPadding.current,
                bottom = LocalContentBottomPadding.current,
            ),
        ) {
            if (authSupported) {
                item(key = "account_header") {
                    AccountHeader(
                        uiState = uiState,
                        isPro = isPro,
                        onSignIn = { globalAuthManager.signIn("account_hub") },
                        onRetry = { viewModel.load() },
                    )
                }

                item(key = "plan_card") {
                    PlanUsageCard(
                        quota = uiState.quota,
                        quotaError = uiState.quotaError,
                        quotaHelp = quotaHelp,
                        loggedIn = uiState.loggedIn,
                        isPro = isPro,
                        purchaseSyncing = purchaseSyncing,
                        // 进订阅页，不再直奔 Sponsors，也不再要求先关联 GitHub：
                        // Paddle 的身份键是 app_users.user_id（走 custom_data），与 GitHub 无关。
                        // 那道关联闸是 Sponsors 专属前置（权益以 GitHub 数字 ID 发放），
                        // 留着会把纯邮箱注册的用户挡在购买之外。
                        onUpgrade = { ProPaywall.open(ProPaywall.SOURCE_PROFILE_PLAN_CARD) },
                        onSignIn = { globalAuthManager.signIn("account_hub") },
                    )
                }

                // 管理订阅仅 Paddle 订阅者出现；Sponsors 通道的 Pro 在 GitHub 上管续费，不给入口
                if (isPro) {
                    item(key = "manage_subscription") {
                        ManageSubscriptionItem(isPro = isPro)
                    }
                }

                // 两处条件刻意不对称：githubUserId 是「是否已关联」的权威，githubLogin 才是能展示的名字；
                // 中间态（有 id 无 login）两块都不显示，好过显示「关联 GitHub」或 @null。
                // 入口卡只用 /api/me 的字段：Hub 不发 GitHub 请求，token 丢失的重新关联引导在子页
                val user = uiState.user
                if (user?.githubLogin != null) {
                    item(key = "github_entry") {
                        GithubEntryCard(
                            login = user.githubLogin,
                            avatarUrl = user.avatarUrl,
                            onClick = onNavigateToGithubProfile,
                        )
                    }
                } else if (uiState.loggedIn && uiState.user?.githubUserId == null && isGithubOAuthSupported) {
                    item(key = "link_github") {
                        LinkGithubCard(
                            title = stringResource(Res.string.account_link_github),
                            description = stringResource(Res.string.account_link_github_desc),
                            onClick = { AccountLink.openLinkGithubPage(AccountLink.SOURCE_ACCOUNT) },
                        )
                    }
                }
            }

            // 设置与关于不在这里——已挂在底栏「⋯」菜单，两处都放会变成同一入口的两个按钮
            item(key = "favorites") {
                SettingsGroup(modifier = Modifier.padding(horizontal = 16.dp, vertical = 8.dp)) {
                    settingsItem(
                        icon = Icons.Default.Favorite,
                        title = { Text(stringResource(Res.string.favorites)) },
                        onClick = {
                            onNavigateToFavorites()
                        },
                    )
                }
            }

            if (uiState.loggedIn) {
                item(key = "sign_out") {
                    SettingsGroup(modifier = Modifier.padding(horizontal = 16.dp)) {
                        settingsItem(
                            icon = Icons.AutoMirrored.Filled.Logout,
                            title = {
                                Text(
                                    stringResource(Res.string.sign_out),
                                    color = MaterialTheme.colorScheme.error,
                                )
                            },
                            onClick = { showSignOutDialog = true },
                        )
                        // 资料没加载出来时不给入口：不知道验证码会发到哪个邮箱
                        uiState.user?.let { user ->
                            settingsItem(
                                icon = Icons.Default.DeleteForever,
                                title = {
                                    Text(
                                        stringResource(Res.string.delete_account),
                                        color = MaterialTheme.colorScheme.error,
                                    )
                                },
                                onClick = { deletingUser = user },
                            )
                        }
                    }
                }
            }
            item(key = "bottom_spacer") { Spacer(Modifier.height(24.dp)) }
        }
    }
}

/** 身份区：未登录显示登录引导；登录态显示头像/名/邮箱 + Pro 徽章；加载/错误各有内联态。 */
@OptIn(ExperimentalMaterial3ExpressiveApi::class)
@Composable
private fun AccountHeader(
    uiState: ProfileUiState,
    isPro: Boolean,
    onSignIn: () -> Unit,
    onRetry: () -> Unit,
) {
    Column(
        modifier = Modifier.fillMaxWidth().padding(24.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        val user = uiState.user
        when {
            user != null -> {
                if (user.avatarUrl != null) {
                    AsyncImage(
                        model = user.avatarUrl,
                        contentDescription = null,
                        modifier = Modifier.size(96.dp).clip(CircleShape),
                    )
                } else {
                    val initial = (user.displayName ?: user.email ?: "?")
                        .firstOrNull()?.uppercase() ?: "?"
                    Box(
                        modifier = Modifier
                            .size(96.dp)
                            .clip(CircleShape)
                            .background(MaterialTheme.colorScheme.primaryContainer),
                        contentAlignment = Alignment.Center,
                    ) {
                        Text(
                            initial,
                            style = MaterialTheme.typography.displaySmall,
                            color = MaterialTheme.colorScheme.onPrimaryContainer,
                        )
                    }
                }
                val titleText = user.displayName ?: user.githubLogin ?: user.email.orEmpty()
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp, Alignment.CenterHorizontally),
                ) {
                    Text(
                        titleText,
                        style = MaterialTheme.typography.titleLarge,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.weight(1f, fill = false),
                    )
                    if (isPro) ProBadge()
                }
                // 登录邮箱：仅当标题未回落到邮箱时才单独展示，避免头部重复
                user.email?.takeIf { it.isNotBlank() && it != titleText }?.let {
                    Text(
                        it,
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }

            uiState.isLoading -> {
                Box(Modifier.fillMaxWidth().padding(24.dp), contentAlignment = Alignment.Center) {
                    LoadingIndicator(modifier = Modifier.size(40.dp))
                }
            }

            uiState.isError -> {
                Text(stringResource(Res.string.profile_load_failed))
                Button(onClick = onRetry) { Text(stringResource(Res.string.profile_retry)) }
            }

            else -> {
                // 未登录：登录引导
                Icon(
                    Icons.Default.AccountCircle,
                    contentDescription = null,
                    modifier = Modifier.size(96.dp),
                    tint = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                Text(
                    stringResource(Res.string.account_signed_out_title),
                    style = MaterialTheme.typography.titleLarge,
                )
                Text(
                    stringResource(Res.string.account_signed_out_prompt),
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                Button(onClick = onSignIn) { Text(stringResource(Res.string.sign_in)) }
            }
        }
    }
}

/**
 * 套餐 & 用量卡：档位徽章 + 余额进度 + 重置倒计时 + 额度说明入口；底部按状态给不同 CTA
 * （匿名→登录引导 / Free 登录→升级 Pro / Pro→致谢）。数据与整页解耦，失败只降级本卡。
 */
@OptIn(ExperimentalMaterial3ExpressiveApi::class)
@Composable
private fun PlanUsageCard(
    quota: QuotaResponse?,
    quotaError: Boolean,
    quotaHelp: QuotaHelpContent?,
    loggedIn: Boolean,
    isPro: Boolean,
    purchaseSyncing: Boolean,
    onUpgrade: () -> Unit,
    onSignIn: () -> Unit,
) {
    OutlinedCard(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 16.dp, vertical = 8.dp),
    ) {
        Column(
            modifier = Modifier.fillMaxWidth().padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            var showHelp by remember { mutableStateOf(false) }
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(
                    stringResource(Res.string.account_plan_title),
                    style = MaterialTheme.typography.titleSmall,
                )
                // 说明文案随 app-config 下发，从未拉到过就没有入口；与额度是否加载成功无关
                if (quotaHelp != null) {
                    IconButton(onClick = { showHelp = true }, modifier = Modifier.size(32.dp)) {
                        Icon(
                            Icons.Outlined.Info,
                            contentDescription = stringResource(Res.string.profile_quota_help),
                            tint = MaterialTheme.colorScheme.onSurfaceVariant,
                            modifier = Modifier.size(18.dp),
                        )
                    }
                }
                Spacer(Modifier.weight(1f))
                when {
                    isPro -> ProBadge()
                    purchaseSyncing -> TierPill(stringResource(Res.string.account_tier_syncing))
                    loggedIn -> TierPill(stringResource(Res.string.account_tier_free))
                }
            }
            if (showHelp && quotaHelp != null) {
                InfoDialog(
                    title = quotaHelp.title,
                    content = quotaHelp.paragraphs.joinToString("\n\n"),
                    onDismiss = { showHelp = false },
                )
            }

            when {
                quota != null -> {
                    // 主展示只讲「用掉了多大比例」和「何时重置」，不透出余额绝对值；
                    // 费率与档位数字由服务端下发的说明弹窗承担，本地不写任何数字。
                    val usedRatio = remember(quota.balance, quota.dailyGrant) {
                        if (quota.dailyGrant <= 0) 0f
                        else ((quota.dailyGrant - quota.balance).toFloat() / quota.dailyGrant)
                            .coerceIn(0f, 1f)
                    }
                    val exhausted = quota.balance <= 0
                    Text(
                        if (exhausted) stringResource(Res.string.profile_quota_exhausted)
                        else stringResource(
                            Res.string.profile_quota_used,
                            "${(usedRatio * 100).roundToInt()}%",
                        ),
                        style = MaterialTheme.typography.bodyLarge,
                    )
                    // 加粗到 8dp（默认 4dp）。振幅用组件默认函数：≤10% 与 ≥95% 自动收平成
                    // 直线——逼近上限时正好是红色直线，比红色波浪更像警示，不必自定义。
                    val barStroke = with(LocalDensity.current) {
                        Stroke(width = 8.dp.toPx(), cap = StrokeCap.Round)
                    }
                    LinearWavyProgressIndicator(
                        // 走「已用」方向：没用过时是空条（视觉最轻），越用越长；
                        // 逼近上限才转 error 红，让「该升级了」的信号在需要时自己浮现。
                        progress = { usedRatio },
                        color = if (usedRatio >= 0.9f) MaterialTheme.colorScheme.error
                        else MaterialTheme.colorScheme.secondary,
                        stroke = barStroke,
                        trackStroke = barStroke,
                        // 保持默认容器高度：振幅按容器高度等比放大，撑高后波形会夸张到喧宾夺主
                        modifier = Modifier.fillMaxWidth(),
                    )
                    // 每分钟自算：resetAt 一整天恒定，用它做 remember key 会把小时数冻在进页面
                    // 那一刻（停留久了显示偏大，且下拉刷新也救不回来——quota 内容不变时本卡片
                    // 整个被 skip）。produceState 自带 state，重组由它自己触发。
                    val resetHours by produceState(
                        initialValue = DateTimeUtils.hoursUntil(quota.resetAt),
                        key1 = quota.resetAt,
                    ) {
                        while (true) {
                            value = DateTimeUtils.hoursUntil(quota.resetAt)
                            delay(1.minutes)
                        }
                    }
                    // 委托属性不能智能转换，先落到局部 val
                    val hours = resetHours
                    val resetText = when {
                        hours == null -> null
                        hours <= 1 -> stringResource(Res.string.profile_quota_reset_soon)
                        else -> stringResource(Res.string.profile_quota_reset_hours, hours)
                    }
                    if (resetText != null) {
                        Text(
                            resetText,
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                }

                quotaError -> Text(
                    stringResource(Res.string.profile_quota_error),
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )

                else -> Box(
                    Modifier.fillMaxWidth().padding(vertical = 8.dp),
                    contentAlignment = Alignment.CenterStart,
                ) { LoadingIndicator(modifier = Modifier.size(24.dp)) }
            }

            // CTA：Pro 致谢 / 匿名登录引导。Free 登录态的升级入口在卡片底部独立成行（见下）
            when {
                isPro -> {
                    Spacer(Modifier.height(4.dp))
                    Text(
                        stringResource(Res.string.account_pro_active),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
                !loggedIn -> {
                    Spacer(Modifier.height(4.dp))
                    FilledTonalButton(onClick = onSignIn, modifier = Modifier.fillMaxWidth()) {
                        Text(stringResource(Res.string.account_signin_for_more))
                    }
                }
            }
        }

        // 非 Pro 的升级入口：卡片底部整行可点，与「GitHub 主页」同一套列表行语言。
        // 刻意不做填充按钮——带动词的行 + 尾部箭头已足够表达动作，视觉权重却低两档。
        // 未登录也给：先看价格与权益再决定登不登录，登录推迟到购买那一刻——订阅页自己处理
        // （Paddle 渠道 CTA 变「登录后订阅」；商店渠道可直接购买，不登录也行）。口径变化见 docs/analytics-notes.md。
        // 订阅正在转过来时不给：这时让人升级等于让他再买一次
        if (!isPro && !purchaseSyncing) {
            HorizontalDivider()
            ListItem(
                headlineContent = { Text(stringResource(Res.string.account_upgrade_cta)) },
                supportingContent = {
                    // 限一行：换行会把这行撑得比「GitHub 主页」还高，反而重新变显眼
                    Text(
                        stringResource(Res.string.account_upgrade_hint),
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                },
                trailingContent = {
                    Icon(Icons.AutoMirrored.Filled.KeyboardArrowRight, contentDescription = null)
                },
                colors = ListItemDefaults.colors(
                    containerColor = androidx.compose.ui.graphics.Color.Transparent,
                ),
                modifier = Modifier.clickable(onClick = onUpgrade),
            )
        }
    }
}

/**
 * 非 Pro 的档位小徽章（与金色 ProBadge 区分，采用中性容器色）。
 * 纯状态标识、不可点：pill 表达「你现在处于什么档」，动作交给卡片底部那行升级入口。
 */
@Composable
private fun TierPill(text: String) {
    Text(
        text = text,
        style = MaterialTheme.typography.labelMedium,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
        modifier = Modifier
            .clip(MaterialTheme.shapes.small)
            .background(MaterialTheme.colorScheme.surfaceVariant)
            .padding(horizontal = 8.dp, vertical = 2.dp),
    )
}

/**
 * 关联 GitHub 入口卡（仅无 GitHub 身份的用户可见）。与 [GithubEntryCard] 同一套列表行语言，
 * 占据它的位置——一个账户在这里要么是「已连接的 GitHub」，要么是「去连接」。
 */
@Composable
internal fun LinkGithubCard(title: String, description: String, onClick: () -> Unit) {
    SettingsGroup(modifier = Modifier.padding(horizontal = 16.dp, vertical = 8.dp)) {
        settingsItem(
            leading = {
                Icon(Icons.Default.AccountCircle, null, modifier = Modifier.size(40.dp))
            },
            title = { Text(title) },
            description = {
                Text(
                    description,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                )
            },
            trailing = {
                Icon(Icons.AutoMirrored.Filled.KeyboardArrowRight, contentDescription = null)
            },
            onClick = onClick,
        )
    }
}

/** GitHub 主页入口卡：头像 + @login，点击进 [GithubProfileScreen]。 */
@Composable
private fun GithubEntryCard(login: String, avatarUrl: String?, onClick: () -> Unit) {
    SettingsGroup(modifier = Modifier.padding(horizontal = 16.dp, vertical = 8.dp)) {
        settingsItem(
            leading = {
                if (avatarUrl != null) {
                    AsyncImage(
                        model = avatarUrl,
                        contentDescription = null,
                        modifier = Modifier.size(40.dp).clip(CircleShape),
                    )
                } else {
                    Icon(Icons.Default.AccountCircle, null, modifier = Modifier.size(40.dp))
                }
            },
            title = { Text(stringResource(Res.string.account_github_entry)) },
            description = {
                Text(
                    "@$login · " + stringResource(Res.string.account_github_entry_desc),
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            },
            trailing = {
                Icon(Icons.AutoMirrored.Filled.KeyboardArrowRight, contentDescription = null)
            },
            onClick = onClick,
        )
    }
}
