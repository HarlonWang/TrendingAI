package whl.trending.ai.core.analytics

import wang.harlon.eventbase.Event

/**
 * 事件词汇 v1，本文件即唯一权威：加事件加在这里，禁止在调用点就地发明。
 * 命名规范见 eventbase 仓 `docs/telemetry-design.md` 的「事件词汇：命名规范」。
 *
 * `app_opened` / `app_backgrounded` 不在这里：由 eventbase-kmp 按自己的会话口径自动上报。
 *
 * 枚举值经库的 props 归一化输出为小写名（`CACHE_MISS` → `cache_miss` 这样的规则），
 * 值域因此也有编译期保护，不只是键名。null 属性在归一化时丢弃，无需调用点判空。
 */
sealed class AppEvent(
    override val name: String,
    override val props: Map<String, Any?> = emptyMap(),
) : Event {

    data class NotificationOpened(val kind: NotificationKind) :
        AppEvent("notification_opened", mapOf("kind" to kind))

    /** 通知**送达侧**（`notification_opened` 是打开侧）：shown 是打开率的分母。 */
    data class NotificationDelivery(
        val step: NotificationStep,
        val kind: NotificationKind,
        val reason: String? = null,
        val date: String? = null,
        val trigger: String? = null,
        val attempt: Int? = null,
        val delayMin: Int? = null,
        val overdueMin: Int? = null,
    ) : AppEvent(
        "notification_delivery",
        mapOf(
            "step" to step, "kind" to kind, "reason" to reason, "date" to date,
            "trigger" to trigger, "attempt" to attempt,
            "delay_min" to delayMin, "overdue_min" to overdueMin,
        ),
    )

    /**
     * **不要手写调用**——由导航层自动产生，两个源见 [whl.trending.ai.core.analytics.trackScreenViews]
     * 与首页 tab。唯一的例外是 [Screen.LOGIN]（浮层不进 backStack，见 LoginSheetHost）。
     *
     * [from] 是上一个页面，自动填，值域与 [screen] 相同。
     */
    data class ScreenViewed(val screen: Screen, val from: Screen? = null) :
        AppEvent("screen_viewed", mapOf("screen" to screen, "from" to from))

    data class TabSwitched(val tab: String, val method: TabSwitchMethod = TabSwitchMethod.TAP) :
        AppEvent("tab_switched", mapOf("tab" to tab, "method" to method))

    /**
     * [title] 截断 60 字符：拆库后埋点库 JOIN 不到业务库的 contents 表，只留 id 的话
     * 读数就是一串看不懂的字符串（词汇表里显式接受的代价）。
     */
    data class ContentOpened(
        val source: String,
        val contentId: String,
        val rank: Int,
        val title: String,
        val section: String? = null,
    ) : AppEvent(
        "content_opened",
        mapOf(
            "source" to source, "content_id" to contentId, "rank" to rank,
            "title" to title.truncateCodePoints(60), "section" to section,
        ),
    )

    data class ContentAction(
        val action: ContentActionKind,
        val source: String? = null,
        val contentId: String? = null,
        val from: String? = null,
        val hasSummary: Boolean? = null,
    ) : AppEvent(
        "content_action",
        mapOf(
            "action" to action, "source" to source, "content_id" to contentId,
            "from" to from, "has_summary" to hasSummary,
        ),
    )

    /** 一次筛选改了几个维度就发几条：把维度拼进 value 会让按维度分组彻底做不了。 */
    data class ListFiltered(val filter: ListFilter, val value: String) :
        AppEvent("list_filtered", mapOf("filter" to filter, "value" to value))

    data class AiRequested(
        val kind: AiKind,
        val from: String,
        val imageCount: Int? = null,
    ) : AppEvent(
        "ai_requested",
        mapOf("kind" to kind, "from" to from, "image_count" to imageCount),
    )

    /** 语音录入转写前的漏斗，一次按住恰好一条；转写成功后的发送另走 [AiRequested]（from = voice）。 */
    data class VoiceInput(val outcome: VoiceInputOutcome, val durationMs: Long? = null) :
        AppEvent("voice_input", mapOf("outcome" to outcome, "duration_ms" to durationMs))

    /** Pro 月度额度的三个节点：提示快用完 / 请求因用完被拦 / 点了「用默认模型继续」；被拦那次的 [AiCompleted] 照发 */
    data class AllowanceNotice(val step: AllowanceStep) :
        AppEvent("allowance_notice", mapOf("step" to step))

    /** 与 [AiRequested] 成对，一次请求恰好一条：漏斗的分母分子都在这两个事件里。 */
    data class AiCompleted(
        val kind: AiKind,
        val outcome: AiOutcome,
        val durationMs: Long? = null,
        val reason: String? = null,
        val tier: String? = null,
    ) : AppEvent(
        "ai_completed",
        mapOf(
            "kind" to kind, "outcome" to outcome, "duration_ms" to durationMs,
            "reason" to reason, "tier" to tier,
        ),
    )

    data class AuthStarted(val action: AuthAction, val method: String, val source: String) :
        AppEvent("auth_started", mapOf("action" to action, "method" to method, "source" to source))

    data class AuthFinished(
        val action: AuthAction,
        val outcome: AuthOutcome,
        val method: String,
        val source: String? = null,
        val reason: String? = null,
        val isNew: Boolean? = null,
    ) : AppEvent(
        "auth_finished",
        mapOf(
            "action" to action, "outcome" to outcome, "method" to method,
            "source" to source, "reason" to reason, "is_new" to isNew,
        ),
    )

    data object SignedOut : AppEvent("signed_out")

    /** 注销账号。`reason` 取 loginbase 错误串或服务端的拒绝原因；DELETED + OK 那条不带 user_id。 */
    data class AccountDeletion(
        val step: AccountDeletionStep,
        val outcome: ActionOutcome,
        val reason: String? = null,
    ) : AppEvent("account_deletion", mapOf("step" to step, "outcome" to outcome, "reason" to reason))

    data class UpsellClicked(val source: String, val target: UpsellTarget) :
        AppEvent("upsell_clicked", mapOf("source" to source, "target" to target))

    data class CheckoutStep(
        val step: CheckoutStepKind,
        val plan: String? = null,
        val source: String? = null,
        val attempt: Int? = null,
        /** 商店结算那条路才带（`play_store` / `app_store`），Paddle 路为 null；目前只由订阅页（TinyUI）与服务端发出。 */
        val store: String? = null,
    ) : AppEvent(
        "checkout_step",
        mapOf("step" to step, "plan" to plan, "source" to source, "attempt" to attempt, "store" to store),
    )

    data class SubscriptionAction(val action: SubscriptionActionKind, val outcome: ActionOutcome) :
        AppEvent("subscription_action", mapOf("action" to action, "outcome" to outcome))

    data class NewsletterAction(
        val action: NewsletterActionKind,
        val result: ActionOutcome? = null,
        val lang: String? = null,
        val status: String? = null,
    ) : AppEvent(
        "newsletter_action",
        mapOf("action" to action, "result" to result, "lang" to lang, "status" to status),
    )

    data class SettingChanged(val key: SettingKey, val value: String) :
        AppEvent("setting_changed", mapOf("key" to key, "value" to value))

    /**
     * 设置项被点开、但落点不是页面（外链 / 静默动作 / 弹窗），因此不该记成 [ScreenViewed]。
     * 与 [SettingChanged] 共用 [SettingKey]：同一个 key 的「点开 → 改值」就是转化率。
     */
    data class SettingsItemClicked(val key: SettingKey) :
        AppEvent("settings_item_clicked", mapOf("key" to key))

    /** [endpoint] 是逻辑名而非 URL：带上路径参数会把基数打爆。 */
    data class ApiFailed(val endpoint: String, val status: Int) :
        AppEvent("api_failed", mapOf("endpoint" to endpoint, "status" to status))

    data class ForceUpdate(
        val step: ForceUpdateStep,
        val currentVersion: String? = null,
        val minVersion: String? = null,
    ) : AppEvent(
        "force_update",
        mapOf("step" to step, "current_version" to currentVersion, "min_version" to minVersion),
    )

    data class FeedbackSent(val kind: FeedbackKind, val value: String) :
        AppEvent("feedback_sent", mapOf("kind" to kind, "value" to value))

    /**
     * 解读页打开了但后端没有内容。是**状态**不是页面，所以不占 [Screen] 值——
     * 混进 screen_viewed 会稀释页面浏览量口径。分母是 ScreenViewed(Screen.DIGEST)。
     */
    data class DigestUnavailable(val source: String) :
        AppEvent("digest_unavailable", mapOf("source" to source))

    /**
     * TinyUI 热下发一次 check 的结局（tinyui docs/updates.md §4.2）；每次启动都有的 up_to_date 不报。
     * [trigger] 是发起这次检查的时机（库的枚举名），不来自检查的失败（启动校验、回退落盘）为 null。
     * [reason] 是库给的枚举名（skip 原因、失败阶段），不是文案；[detail] 只在 failed 时带，是库给的异常文案。
     */
    data class TinyUIUpdateChecked(
        val outcome: TinyUIUpdateOutcome,
        val pkg: String,
        val version: String?,
        val trigger: String?,
        val reason: String? = null,
        val detail: String? = null,
    ) : AppEvent(
        "tinyui_update_checked",
        mapOf("outcome" to outcome, "pkg" to pkg, "version" to version, "trigger" to trigger, "reason" to reason, "detail" to detail?.truncateCodePoints(120)),
    )

    /**
     * 启动时发现内置包不能在本宿主上跑（[mismatch]：ENGINE / TINYUI，逗号分隔）：页面走错误页，直到 check 装上兼容版本。
     * 发版检查本该拦住，出现即说明检查被绕过（tinyui docs/updates.md §4.4）。
     */
    data class TinyUIEmbeddedRejected(val pkg: String, val version: String, val mismatch: String) :
        AppEvent("tinyui_embedded_rejected", mapOf("pkg" to pkg, "version" to version, "mismatch" to mismatch))

    /** 热下发的包在某页报 E2 / E6（[kind]），整包退回内置（tinyui docs/updates.md §4.5）。 */
    data class TinyUIPageRolledBack(val pkg: String, val version: String, val page: String, val kind: String) :
        AppEvent("tinyui_page_rolled_back", mapOf("pkg" to pkg, "version" to version, "page" to page, "kind" to kind))

    /**
     * TinyUI 页面错误（tinyui ADR-002 的 E1 / E2 / E6 与 ADR-005 的 E7），内置包与下发包都报；E5 是 schema 软降级，不报。
     * 同一进程按 (page, kind, buildId) 只报首次——E1 挂在交互路径上会连发，E2 点重试会重复。包版本看全局属性 tinyui_version。
     * 不带 JS 栈：[buildId] 对 source map 线下还原即可。
     */
    data class TinyUIPageError(val page: String, val kind: String, val buildId: String, val message: String, val entry: String?) :
        AppEvent(
            "tinyui_page_error",
            mapOf("page" to page, "kind" to kind, "build_id" to buildId, "message" to message.truncateCodePoints(120), "entry" to entry),
        )
}

/**
 * 按 UTF-16 码元硬切会把代理对劈成半个字符（emoji 标题很常见），落库就是个坏串。
 * 边界正好落在代理对中间时退一格。
 */
private fun String.truncateCodePoints(max: Int): String {
    if (length <= max) return this
    return substring(0, if (this[max - 1].isHighSurrogate()) max - 1 else max)
}

/**
 * 页面身份。**只放真页面**——外链、静默动作、说明弹窗都不是页面，
 * 它们进 [AppEvent.SettingsItemClicked] 或各自的业务事件。
 *
 * 新增页面时不需要写任何埋点代码：在 `App.kt` 的路由声明里实现 `Route` 并填 `screen`，
 * 漏填是编译错误。这里只多一个常量。
 */
enum class Screen {
    ABOUT,
    APPEARANCE,
    CHAT,
    COLOR_LAB,
    DATA_SOURCES,
    DIGEST,
    FAVORITES,
    FEEDBACK,
    GITHUB_PROFILE,
    HIRING,
    HOME,
    /** 邮箱登录浮层。不在 backStack 里，是唯一手写上报的页面（L2 登录漏斗的分母）。 */
    LOGIN,
    ME,
    PAYWALL,
    PICKS,
    PROFILE_FOLLOWERS,
    PROFILE_FOLLOWING,
    PROFILE_REPOS,
    README,
    SETTINGS,
    SUBSCRIBE,
    WEB_PAGE,
}

enum class NotificationKind { DAILY_PICKS }

enum class NotificationStep { SHOWN, SKIPPED, RELINKED }

enum class TabSwitchMethod { TAP, DOUBLE_TAP_REFRESH }

/**
 * [APPLY] 是招聘专题的投递外链，与 [READ_ORIGINAL]（跳原帖）并列。
 * 加的是**属性值**不是新事件——词汇表的核心原则是「维度进 props，不进事件名」，
 * 21 个 settings_* 就是反面教材。
 */
enum class ContentActionKind { FAVORITE, UNFAVORITE, SHARE_TO_AI, STAR, READ_ORIGINAL, HN_COMMENTS, PH_PAGE, APPLY }

/**
 * 后三项服务于招聘月度专题：[ROLE_CATEGORY] / [REMOTE_KIND] 是筛选维度，
 * [MONTH] 是往期切换（本质也是把列表筛到某一期）。同样是加属性值而非新事件。
 *
 * [ROLE_CATEGORY] 是多值维度——一条多职能的帖子命中多个取值，读数时人数不可直接相加。
 */
enum class ListFilter {
    NEW_ONLY, SOURCE, PERIOD, LANGUAGE, HISTORY_DATE, HISTORY_BATCH,
    ROLE_CATEGORY, REMOTE_KIND, MONTH,
}

enum class AiKind { CHAT }

enum class AiOutcome { OK, ERROR, INTERRUPTED }

enum class VoiceInputOutcome { SENT, CANCELLED, TOO_SHORT, EMPTY, ERROR, PERMISSION_DENIED, PRO_GATE }

enum class AllowanceStep { LOW, EXHAUSTED, SWITCHED_TO_DEFAULT }

enum class AuthAction { SIGN_IN, LINK }

enum class AuthOutcome { SUCCESS, CANCELED, ERROR }

enum class UpsellTarget { PRO, SPONSOR, NEWSLETTER }

enum class TinyUIUpdateOutcome { INSTALLED, SKIPPED, FAILED }

/** 全局属性：设置后本进程此后的每条事件都带上（eventbase-kmp 的 setProperty），键与事件同属词汇表 */
enum class GlobalProperty(val key: String) {
    /** 本进程在跑的 TinyUI 页面包版本（tinyui docs/updates.md §4.2 的 Running） */
    TINYUI_VERSION("tinyui_version"),
}

enum class CheckoutStepKind { PLAN_SELECTED, OPENED, RECONCILED }

enum class SubscriptionActionKind { MANAGE, CANCEL }

enum class NewsletterActionKind { BANNER_CLICKED, BANNER_DISMISSED, SUBMIT, CANCEL }

enum class ActionOutcome { OK, ERROR }

enum class AccountDeletionStep { CODE_SENT, DELETED }

enum class ForceUpdateStep { SHOWN, CLICKED }

enum class FeedbackKind { SUMMARY_LANGUAGE }

/** 设置项的键。改一个键名就是改一条口径，所以它是枚举而非裸串。 */
enum class SettingKey {
    APP_ICON,
    APP_LANGUAGE,
    CHANGELOG,
    CHECK_UPDATE,
    CUSTOM_THEME_CONTRAST,
    CUSTOM_THEME_STYLE,
    DAILY_PICKS_NOTIFICATION,
    DEFAULT_HOME_TAB,
    IMMERSIVE_BROWSING,
    OPEN_LINKS_IN_BROWSER,
    SEED_COLOR,
    SUMMARY_LANGUAGE,
    SUMMARY_LANGUAGE_REQUEST,
    THEME,
}
