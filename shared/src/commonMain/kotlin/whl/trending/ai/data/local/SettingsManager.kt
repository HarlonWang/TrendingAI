package whl.trending.ai.data.local

import com.russhwolf.settings.ExperimentalSettingsApi
import com.russhwolf.settings.ObservableSettings
import com.russhwolf.settings.Settings
import com.russhwolf.settings.coroutines.getBooleanFlow
import com.russhwolf.settings.coroutines.getIntFlow
import com.russhwolf.settings.coroutines.getLongFlow
import com.russhwolf.settings.coroutines.getLongOrNullFlow
import com.russhwolf.settings.coroutines.getStringFlow
import com.russhwolf.settings.coroutines.getStringOrNullFlow
import kotlin.uuid.ExperimentalUuidApi
import kotlin.uuid.Uuid
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import whl.trending.ai.core.analytics.AppEvent
import whl.trending.ai.core.analytics.ContentActionKind
import whl.trending.ai.core.analytics.track
import whl.trending.ai.core.platform.getSystemLocaleTag
import whl.trending.ai.core.platform.isIosPlatform
import wang.harlon.appsettings.language.APP_LANGUAGE_STORAGE_KEY
import wang.harlon.appsettings.language.AppLanguage
import wang.harlon.chatbase.model.FOLLOW_SERVER_DEFAULT
import whl.trending.ai.data.model.FavoriteItem
import whl.trending.ai.data.model.PendingFavoriteOp
import whl.trending.ai.data.model.QuotaHelpRemoteConfig
import whl.trending.ai.data.model.SummaryLangOption
import whl.trending.ai.tinyui.TinyUIBuild

const val TINYUI_CHANNEL_PRODUCTION = "production"
const val TINYUI_CHANNEL_STAGING = "staging"

/** HomeTab.name 缺省值 */
private const val DEFAULT_HOME_TAB_NAME = "Home"

/** TrendingSource.name 缺省值 */
private const val DEFAULT_TRENDING_SOURCE_NAME = "GitHub"

/**
 * 界面语言由 appsettings-kmp 的 language 包管（选择、持久化、per-app locale）；本 App 的非 Compose 代码
 * （聊天请求语言、邮件语言、TinyUI 文案）用库公开的 key 与解析函数读同一份值，不自己解释存储格式。
 * 清单与 `core/App.kt` 里 `language { languages }` 同一份；第一项是默认资源语言。
 */
val UI_LANGUAGES = listOf("en", "zh")

/** 从未拉到 app-config 时的可选摘要语言；拉到后以服务端 summary_langs 为准 */
val BUILTIN_SUMMARY_LANGS = listOf(SummaryLangOption("zh", "中文"), SummaryLangOption("en", "English"))
private const val FALLBACK_SUMMARY_LANG = "en"

/**
 * 摘要内容语言，与 App 界面语言（appsettings-kmp 的 language 包）解耦——两者扩展节奏独立。
 * [isoCode] 为 null 即跟随系统；可选值由服务端下发，故不是枚举。持久化存 [storageValue]。
 */
data class SummaryLanguage(val isoCode: String?) {
    val storageValue: String get() = isoCode ?: "system"

    companion object {
        val FOLLOW_SYSTEM = SummaryLanguage(null)
        val CHINESE = SummaryLanguage("zh")
        val ENGLISH = SummaryLanguage("en")

        fun fromStorage(value: String?): SummaryLanguage =
            if (value.isNullOrEmpty() || value == "system") FOLLOW_SYSTEM else SummaryLanguage(value)
    }
}

/** AI 数据共享说明的版本：服务商或用途变了就加 1，老用户会被重新征求同意。 */
const val AI_DATA_CONSENT_VERSION = 1

@OptIn(ExperimentalSettingsApi::class)
class SettingsManager(private val settings: ObservableSettings) {
    // 旧 key prefs_language 存的是 AppLanguage 的 Int ordinal，界面语言库化后不再写、不迁移（老用户回到跟随系统一次），
    // 只在摘要语言的一次性初始化里读；勿复用
    private val LEGACY_LANGUAGE_KEY = "prefs_language"
    private val SUMMARY_LANGUAGE_KEY = "prefs_summary_language"
    private val LAST_UPDATE_CHECK_KEY = "prefs_last_update_check"
    private val FAVORITES_KEY = "prefs_favorites"
    private val FAVORITES_PENDING_KEY = "prefs_favorites_pending"
    private val FAVORITES_MERGED_KEY = "prefs_favorites_merged"
    // 旧 key prefs_account_link_pending 是 Boolean、类型不兼容，勿复用
    private val ACCOUNT_LINK_SOURCE_KEY = "prefs_account_link_source"
    private val SUBSCRIBED_EMAIL_KEY = "prefs_subscribed_email"
    private val INSTALL_ID_KEY = "prefs_install_id"
    private val USER_AVATAR_KEY = "prefs_user_avatar_url"
    private val USER_GITHUB_LOGIN_KEY = "prefs_user_github_login"
    private val USER_GITHUB_USER_ID_KEY = "prefs_user_github_user_id"
    private val USER_EMAIL_KEY = "prefs_user_email"
    private val FEED_HIGHLIGHTS_ONLY_KEY = "prefs_feed_filter_highlights"
    private val IS_PRO_KEY = "prefs_is_pro"
    private val AI_DATA_CONSENT_KEY = "prefs_ai_data_consent_version"
    private val GUEST_SESSION_KEY = "prefs_guest_session"
    private val GUEST_PURCHASE_OWNER_KEY = "prefs_guest_purchase_owner"
    private val SPONSOR_PAGE_OPENED_AT_KEY = "prefs_sponsor_page_opened_at"
    private val CHECKOUT_OPENED_AT_KEY = "prefs_checkout_opened_at"
    // 存储 key 的字面量不随常量名改动——改了等于丢掉存量用户已选的模型
    private val CHAT_MODEL_CHOICE_KEY = "prefs_selected_chat_model"
    private val ALLOWANCE_NOTICED_PERIOD_KEY = "prefs_allowance_noticed_period"
    private val OPEN_LINKS_IN_CUSTOM_TAB_KEY = "prefs_open_links_in_custom_tab"
    private val TRENDING_NEW_ONLY_DEFAULT_KEY = "prefs_trending_new_only_default"
    private val MIN_VERSION_KEY = "prefs_min_version"
    private val CHAT_IMAGES_MAX_KEY = "prefs_chat_images_max"
    private val CHAT_IMAGES_PER_KB_KEY = "prefs_chat_images_per_kb"
    private val CHAT_VOICE_MAX_MS_KEY = "prefs_chat_voice_max_ms"
    private val QUOTA_HELP_KEY = "prefs_quota_help"
    private val SUMMARY_LANGS_KEY = "prefs_summary_langs"
    private val DAILY_PICKS_NOTIFICATION_KEY = "prefs_daily_picks_notification"
    private val PICKS_NEWSLETTER_BANNER_DISMISSED_KEY = "prefs_picks_newsletter_banner_dismissed"
    private val DEFAULT_HOME_TAB_KEY = "prefs_default_home_tab"
    private val TRENDING_SOURCE_KEY = "prefs_trending_source"
    private val IMMERSIVE_BROWSING_KEY = "prefs_immersive_browsing"
    private val TINYUI_CHANNEL_KEY = "prefs_tinyui_channel"

    /**
     * 安装级匿名标识（卸载重装才重新生成）。埋点 install_id 与 chat 配额 X-Install-Id
     * 必须同一个值，否则客户端事件与服务端补发的事件串不成漏斗。
     * lazy 缓存：消除 check-then-write 竞态，也免得每条事件都读一次 settings。
     */
    @OptIn(ExperimentalUuidApi::class)
    private val installId: String by lazy {
        settings.getStringOrNull(INSTALL_ID_KEY)?.let { return@lazy it }
        val id = Uuid.random().toString()
        settings.putString(INSTALL_ID_KEY, id)
        id
    }

    fun getOrCreateInstallId(): String = installId


    init {
        // 摘要语言一次性迁移：首次构造用当时的 App 语言初始化，解耦不改变既有用户看到的摘要语言。
        // 从摘要语言上线前的版本直接升上来的用户，App 语言还在旧 key prefs_language（Int ordinal：1 中文、2 英文）里，
        // 这里是它唯一还被读的地方
        if (!settings.hasKey(SUMMARY_LANGUAGE_KEY)) {
            val legacy = when (settings.getIntOrNull(LEGACY_LANGUAGE_KEY)) { 1 -> "zh"; 2 -> "en"; else -> null }
            val initial = (explicitAppLanguage() ?: legacy)?.let(::SummaryLanguage) ?: SummaryLanguage.FOLLOW_SYSTEM
            settings.putString(SUMMARY_LANGUAGE_KEY, initial.storageValue)
        }
    }

    /** 用户在界面语言里明确选的标签；跟随系统或清单外为 null。 */
    private fun explicitAppLanguage(stored: String? = settings.getStringOrNull(APP_LANGUAGE_STORAGE_KEY)): String? =
        AppLanguage.fromStorage(stored, UI_LANGUAGES).tag

    val summaryLanguage: Flow<SummaryLanguage> =
        settings.getStringFlow(SUMMARY_LANGUAGE_KEY, SummaryLanguage.FOLLOW_SYSTEM.storageValue)
            .map { SummaryLanguage.fromStorage(it) }

    /** 同步读当前摘要语言，供 Compose 取 collectAsState 初值用（避免首帧显示默认值再跳变）。 */
    fun currentSummaryLanguage(): SummaryLanguage = SummaryLanguage.fromStorage(
        settings.getString(SUMMARY_LANGUAGE_KEY, SummaryLanguage.FOLLOW_SYSTEM.storageValue)
    )

    fun setSummaryLanguage(language: SummaryLanguage) {
        settings.putString(SUMMARY_LANGUAGE_KEY, language.storageValue)
    }

    /** 最近一次拉到的可选摘要语言；从未拉到或解码失败时为内置 zh/en */
    val summaryLangs: Flow<List<SummaryLangOption>> = settings.getStringOrNullFlow(SUMMARY_LANGS_KEY)
        .map { decodeSummaryLangs(it) }

    fun currentSummaryLangs(): List<SummaryLangOption> =
        decodeSummaryLangs(settings.getStringOrNull(SUMMARY_LANGS_KEY))

    fun setSummaryLangs(langs: List<SummaryLangOption>?) {
        if (langs.isNullOrEmpty()) settings.remove(SUMMARY_LANGS_KEY)
        else settings.putString(SUMMARY_LANGS_KEY, Json.encodeToString(langs))
    }

    private fun decodeSummaryLangs(json: String?): List<SummaryLangOption> =
        json?.let { runCatching { Json.decodeFromString<List<SummaryLangOption>>(it) }.getOrNull() }
            ?.takeIf { it.isNotEmpty() } ?: BUILTIN_SUMMARY_LANGS

    /**
     * 「跟随系统」解析出的语言：取真实系统 locale（不被 App 内界面语言覆盖），钳制到可选清单，清单外回落英文。
     * 显式选过的语言原样返回，即使暂不在清单里——服务端对缺失内容回退英文。
     */
    fun resolveSummaryLang(language: SummaryLanguage, langs: List<SummaryLangOption>): String {
        language.isoCode?.let { return it }
        val system = getSystemLocaleTag().substringBefore('-').lowercase()
        return if (langs.any { it.code == system }) system else FALLBACK_SUMMARY_LANG
    }

    /** 当前内容语言。摘要请求与邮件订阅共用，免得口径分叉。 */
    suspend fun currentContentLang(): String =
        resolveSummaryLang(summaryLanguage.first(), currentSummaryLangs())

    fun getLastUpdateCheckTime(): Long =
        settings.getLong(LAST_UPDATE_CHECK_KEY, 0L)

    fun setLastUpdateCheckTime(time: Long) =
        settings.putLong(LAST_UPDATE_CHECK_KEY, time)

    /**
     * 服务端最近一次下发的最低可用版本；离线冷启动用它兜底判定强更。
     * 服务端撤销（返回 null）时清除，避免离线状态一直误拦。
     */
    fun getCachedMinVersion(): String? =
        settings.getStringOrNull(MIN_VERSION_KEY)

    fun setCachedMinVersion(version: String?) {
        if (version == null) settings.remove(MIN_VERSION_KEY)
        else settings.putString(MIN_VERSION_KEY, version)
    }

    // chat 图片参数：app-config 下发缓存（服务端单源见后端 lib/chat-images.js），
    // 未拉到或值非法时用与服务端一致的内置默认

    /** 单条消息图片张数上限 */
    fun chatImagesMaxCount(): Int =
        settings.getInt(CHAT_IMAGES_MAX_KEY, 9).takeIf { it > 0 } ?: 9

    /** 单张图片压缩预算（KB，JPEG 字节） */
    fun chatImagesPerImageJpegKb(): Int =
        settings.getInt(CHAT_IMAGES_PER_KB_KEY, 280).takeIf { it > 0 } ?: 280

    fun setChatImagesConfig(maxCount: Int?, perImageJpegKb: Int?) {
        if (maxCount != null) settings.putInt(CHAT_IMAGES_MAX_KEY, maxCount)
        if (perImageJpegKb != null) settings.putInt(CHAT_IMAGES_PER_KB_KEY, perImageJpegKb)
    }

    /** 单次语音录入时长上限（毫秒），服务端单源见后端 lib/chat-voice.js */
    fun chatVoiceMaxDurationMs(): Int =
        settings.getInt(CHAT_VOICE_MAX_MS_KEY, 60_000).takeIf { it > 0 } ?: 60_000

    fun setChatVoiceConfig(maxDurationMs: Int?) {
        if (maxDurationMs != null) settings.putInt(CHAT_VOICE_MAX_MS_KEY, maxDurationMs)
    }

    /** 最近一次成功拉取的额度说明；从未拉到或解码失败为 null，账户页不显示说明入口 */
    val quotaHelp: Flow<QuotaHelpRemoteConfig?> = settings.getStringOrNullFlow(QUOTA_HELP_KEY)
        .map { json -> json?.let { runCatching { Json.decodeFromString<QuotaHelpRemoteConfig>(it) }.getOrNull() } }

    fun setQuotaHelp(config: QuotaHelpRemoteConfig?) {
        if (config == null) settings.remove(QUOTA_HELP_KEY)
        else settings.putString(QUOTA_HELP_KEY, Json.encodeToString(config))
    }

    /** 服务端双语文案、聊天请求、邮件语言按此取：App 内语言优先，跟随系统时取系统语言钳到清单（清单外回落 en） */
    fun uiLanguage(): String = uiLanguageOf(settings.getStringOrNull(APP_LANGUAGE_STORAGE_KEY))

    /** [uiLanguage] 的响应式版本，语言切换后重取文案 */
    val uiLanguageFlow: Flow<String> = settings.getStringOrNullFlow(APP_LANGUAGE_STORAGE_KEY).map { uiLanguageOf(it) }

    private fun uiLanguageOf(stored: String?): String = AppLanguage.fromStorage(stored, UI_LANGUAGES).resolve(UI_LANGUAGES)

    val favorites: Flow<List<FavoriteItem>> = settings.getStringOrNullFlow(FAVORITES_KEY)
        .map { json ->
            if (json.isNullOrEmpty()) emptyList()
            else runCatching { Json.decodeFromString<List<FavoriteItem>>(json) }.getOrElse { emptyList() }
        }

    fun addFavorite(item: FavoriteItem) {
        val current = getCurrentFavorites()
        if (current.any { it.url == item.url }) return
        val updated = listOf(item) + current
        settings.putString(FAVORITES_KEY, Json.encodeToString(updated))
        // 调用点均为用户手势，集中在此埋点；非手势写入（同步/导入）须绕开本方法
        track(
            AppEvent.ContentAction(
                ContentActionKind.FAVORITE,
                source = item.source,
                // 与 content_opened 同一个键；传 url 会让「看了又收藏」漏斗两头对不上
                contentId = item.resolvedExternalId,
            )
        )
    }

    fun removeFavorite(url: String) {
        val current = getCurrentFavorites()
        val removed = current.firstOrNull { it.url == url }
        val updated = current.filter { it.url != url }
        settings.putString(FAVORITES_KEY, Json.encodeToString(updated))
        track(
            AppEvent.ContentAction(
                ContentActionKind.UNFAVORITE,
                source = removed?.source,
                contentId = removed?.resolvedExternalId,
            )
        )
    }

    /**
     * 登录期间还没传到云端的收藏条数，退出登录会丢的就是这些。
     * 首次合并没成功过则全部算未同步；加了又删的不算，云端本来就不该有它。
     */
    val unsyncedFavoriteCount: Flow<Int> = combine(
        settings.getStringOrNullFlow(FAVORITES_KEY),
        settings.getStringOrNullFlow(FAVORITES_PENDING_KEY),
        settings.getBooleanFlow(FAVORITES_MERGED_KEY, false),
    ) { _, _, _ -> currentUnsyncedFavoriteCount() }

    fun currentUnsyncedFavoriteCount(): Int {
        val local = getCurrentFavorites()
        if (!favoritesMerged()) return local.size
        val pendingAdds = getPendingFavoriteOps().filter { it.op == "add" }.map { it.url }.toSet()
        return local.count { it.url in pendingAdds }
    }

    /** 当前收藏快照（同步引擎读本地态用）。 */
    fun currentFavorites(): List<FavoriteItem> = getCurrentFavorites()

    private fun getCurrentFavorites(): List<FavoriteItem> {
        val json = settings.getStringOrNull(FAVORITES_KEY) ?: return emptyList()
        return runCatching { Json.decodeFromString<List<FavoriteItem>>(json) }.getOrElse { emptyList() }
    }

    /** 用服务端全量列表覆盖本地收藏缓存（云同步用）。非用户手势，不埋点。 */
    fun replaceFavorites(items: List<FavoriteItem>) {
        settings.putString(FAVORITES_KEY, Json.encodeToString(items))
    }

    fun getPendingFavoriteOps(): List<PendingFavoriteOp> {
        val json = settings.getStringOrNull(FAVORITES_PENDING_KEY) ?: return emptyList()
        return runCatching { Json.decodeFromString<List<PendingFavoriteOp>>(json) }.getOrElse { emptyList() }
    }

    fun setPendingFavoriteOps(ops: List<PendingFavoriteOp>) {
        if (ops.isEmpty()) settings.remove(FAVORITES_PENDING_KEY)
        else settings.putString(FAVORITES_PENDING_KEY, Json.encodeToString(ops))
    }

    /** 是否已完成本次登录的首次合并（true 后走增量 op flush，false 时走全量 batch 合并）。 */
    fun favoritesMerged(): Boolean = settings.getBoolean(FAVORITES_MERGED_KEY, false)

    fun setFavoritesMerged(value: Boolean) {
        settings.putBoolean(FAVORITES_MERGED_KEY, value)
    }

    /** 尚未收到回跳的 GitHub 绑定标记；必须落盘的理由见 [whl.trending.ai.core.AccountLink]。 */
    fun accountLinkSource(): String? = settings.getStringOrNull(ACCOUNT_LINK_SOURCE_KEY)

    fun setAccountLinkSource(value: String?) {
        if (value == null) settings.remove(ACCOUNT_LINK_SOURCE_KEY)
        else settings.putString(ACCOUNT_LINK_SOURCE_KEY, value)
    }

    /** 登出时清空账号收藏与同步状态：收藏已在云端，清本地避免下个账号把上一个的收藏合并上去。 */
    fun clearFavoritesOnSignOut() {
        settings.remove(FAVORITES_KEY)
        settings.remove(FAVORITES_PENDING_KEY)
        settings.remove(FAVORITES_MERGED_KEY)
    }

    /** 已登录用户头像 URL 缓存：TopBar 入口同步展示用；登出时清空 */
    val userAvatarUrl: Flow<String?> = settings.getStringOrNullFlow(USER_AVATAR_KEY)

    fun setUserAvatarUrl(url: String?) {
        if (url.isNullOrBlank()) {
            settings.remove(USER_AVATAR_KEY)
        } else {
            settings.putString(USER_AVATAR_KEY, url)
        }
    }

    /** 已登录用户 GitHub 身份缓存：syncMe 写入、登出清除，同步场景直接读，免现场再拉 /api/me。 */
    fun currentGithubLogin(): String? = settings.getStringOrNull(USER_GITHUB_LOGIN_KEY)

    fun currentGithubUserId(): Long? = settings.getLongOrNull(USER_GITHUB_USER_ID_KEY)

    fun setGithubIdentity(login: String?, userId: Long?) {
        if (login.isNullOrBlank()) {
            settings.remove(USER_GITHUB_LOGIN_KEY)
        } else {
            settings.putString(USER_GITHUB_LOGIN_KEY, login)
        }
        if (userId == null) {
            settings.remove(USER_GITHUB_USER_ID_KEY)
        } else {
            settings.putLong(USER_GITHUB_USER_ID_KEY, userId)
        }
    }

    /** 已登录用户邮箱缓存：/api/me 写入、登出清除。存量会话的 token 无 email scope 时为 null（不追溯）。 */
    val userEmail: Flow<String?> = settings.getStringOrNullFlow(USER_EMAIL_KEY)

    fun setUserEmail(email: String?) {
        if (email.isNullOrBlank()) {
            settings.remove(USER_EMAIL_KEY)
        } else {
            settings.putString(USER_EMAIL_KEY, email)
        }
    }

    /** Pro 权益态缓存：登录后由 /api/me 写入、登出清除。UI 据此解锁模型切换、切换配额卡形态。 */
    val isPro: Flow<Boolean> = settings.getBooleanFlow(IS_PRO_KEY, false)

    fun currentIsPro(): Boolean = settings.getBoolean(IS_PRO_KEY, false)

    fun setIsPro(value: Boolean) {
        settings.putBoolean(IS_PRO_KEY, value)
    }

    /** 已同意当前版本的 AI 数据共享说明（仅 iOS 征求，见 `ui/consent/AiDataConsentScreen.kt`）。 */
    val aiDataConsented: Flow<Boolean> = settings.getIntFlow(AI_DATA_CONSENT_KEY, 0).map { it >= AI_DATA_CONSENT_VERSION }

    fun currentAiDataConsented(): Boolean = settings.getInt(AI_DATA_CONSENT_KEY, 0) >= AI_DATA_CONSENT_VERSION

    fun acceptAiDataConsent() {
        settings.putInt(AI_DATA_CONSENT_KEY, AI_DATA_CONSENT_VERSION)
    }

    /** 当前会话是游客账号（未登录时在商店购买而静默建的）。含义与写入时机见 `auth/LocalAccount.kt`。 */
    val isGuestSession: Flow<Boolean> = settings.getBooleanFlow(GUEST_SESSION_KEY, false)

    fun currentIsGuestSession(): Boolean = settings.getBoolean(GUEST_SESSION_KEY, false)

    fun setGuestSession(value: Boolean) {
        settings.putBoolean(GUEST_SESSION_KEY, value)
    }

    /** 名下有商店订阅、还没归到登录账号的游客 user_id。落盘是因为转移可能跨重启才完成，见 `LoginbaseAuthManager.transferGuestPurchase`。 */
    fun currentGuestPurchaseOwner(): String? = settings.getStringOrNull(GUEST_PURCHASE_OWNER_KEY)

    fun setGuestPurchaseOwner(userId: String?) {
        if (userId == null) settings.remove(GUEST_PURCHASE_OWNER_KEY) else settings.putString(GUEST_PURCHASE_OWNER_KEY, userId)
    }

    /** 最近一次打开 GitHub Sponsors 赞助页的时间戳（epoch millis），0 表示无待对账的赞助意图。 */
    fun currentSponsorPageOpenedAt(): Long = settings.getLong(SPONSOR_PAGE_OPENED_AT_KEY, 0L)

    fun setSponsorPageOpenedAt(time: Long) {
        settings.putLong(SPONSOR_PAGE_OPENED_AT_KEY, time)
    }

    fun clearSponsorPageOpenedAt() {
        settings.putLong(SPONSOR_PAGE_OPENED_AT_KEY, 0L)
    }

    /**
     * 最近一次打开 Paddle 收银台的时间戳（epoch millis），0 表示无待对账的购买意图。
     * 与 [currentSponsorPageOpenedAt] 刻意分开存：两条路对账端点与失败语义不同，合并会互相绑架。
     */
    fun currentCheckoutOpenedAt(): Long = settings.getLong(CHECKOUT_OPENED_AT_KEY, 0L)

    fun setCheckoutOpenedAt(time: Long) {
        settings.putLong(CHECKOUT_OPENED_AT_KEY, time)
    }

    fun clearCheckoutOpenedAt() {
        settings.putLong(CHECKOUT_OPENED_AT_KEY, 0L)
    }

    /**
     * 用户的聊天模型意向：钉住的模型 id，或 [FOLLOW_SERVER_DEFAULT]（默认）。
     * 发请求时透传钉住的值，服务端按 tier 强制。
     */
    val chatModelChoice: Flow<String> = settings.getStringFlow(CHAT_MODEL_CHOICE_KEY, FOLLOW_SERVER_DEFAULT)

    fun currentChatModelChoice(): String = settings.getString(CHAT_MODEL_CHOICE_KEY, FOLLOW_SERVER_DEFAULT)

    /** 钉住某个具体模型：此后不再跟随服务端默认的变化，直到它下架或被 [followServerDefault] 解除。 */
    fun pinChatModel(id: String) {
        settings.putString(CHAT_MODEL_CHOICE_KEY, id)
    }

    /** 回到「跟随服务端默认」：手选默认项、下架/越权自愈、登出清残留三处共用。 */
    fun followServerDefault() {
        settings.remove(CHAT_MODEL_CHOICE_KEY)
    }

    /** 已提示过「月度额度快用完」的那一期，值由 chatbase-kmp 给，原样存取；没提示过为 null */
    fun currentAllowanceNoticedPeriod(): String? = settings.getStringOrNull(ALLOWANCE_NOTICED_PERIOD_KEY)

    fun setAllowanceNoticedPeriod(period: String) {
        settings.putString(ALLOWANCE_NOTICED_PERIOD_KEY, period)
    }

    val subscribedEmail: Flow<String?> = settings.getStringOrNullFlow(SUBSCRIBED_EMAIL_KEY)

    fun currentSubscribedEmail(): String? = settings.getStringOrNull(SUBSCRIBED_EMAIL_KEY)

    fun setSubscribedEmail(email: String?) {
        if (email.isNullOrBlank()) {
            settings.remove(SUBSCRIBED_EMAIL_KEY)
        } else {
            settings.putString(SUBSCRIBED_EMAIL_KEY, email)
        }
    }

    val feedHighlightsOnly: Flow<Boolean> = settings.getBooleanFlow(FEED_HIGHLIGHTS_ONLY_KEY, true)

    fun currentFeedHighlightsOnly(): Boolean = settings.getBoolean(FEED_HIGHLIGHTS_ONLY_KEY, true)

    fun setFeedHighlightsOnly(value: Boolean) {
        settings.putBoolean(FEED_HIGHLIGHTS_ONLY_KEY, value)
    }

    /**
     * 外链打开方式：true 走 Custom Tabs，false 走内置 WebView。默认 true——真实浏览器指纹
     * 可通过 Cloudflare 等人机验证，且自带登录态。README 阅读不经外链路由，不受此设置影响。
     */
    val openLinksInCustomTab: Flow<Boolean> = settings.getBooleanFlow(OPEN_LINKS_IN_CUSTOM_TAB_KEY, true)

    fun currentOpenLinksInCustomTab(): Boolean = settings.getBoolean(OPEN_LINKS_IN_CUSTOM_TAB_KEY, true)

    fun setOpenLinksInCustomTab(value: Boolean) {
        settings.putBoolean(OPEN_LINKS_IN_CUSTOM_TAB_KEY, value)
    }

    /**
     * 沉浸式浏览：首页三栏跟随滚动收起/恢复。默认开启；
     * 关闭时首页不接入任何滚动监听（见 ui/home/HomeImmersive.kt 的 null 模式）。
     */
    val immersiveBrowsing: Flow<Boolean> = settings.getBooleanFlow(IMMERSIVE_BROWSING_KEY, true)

    fun currentImmersiveBrowsing(): Boolean = settings.getBoolean(IMMERSIVE_BROWSING_KEY, true)

    fun setImmersiveBrowsing(value: Boolean) {
        settings.putBoolean(IMMERSIVE_BROWSING_KEY, value)
    }

    /**
     * TinyUI 热下发通道；下次 check 起生效。没切过时是构建时内置包取自的那个通道（release 包 production，其余 staging），
     * 关于页连点版本号出现的隐藏开关可以覆盖
     */
    val tinyUIChannel: Flow<String> = settings.getStringFlow(TINYUI_CHANNEL_KEY, TinyUIBuild.CHANNEL)

    /** iOS 不提供切换开关，旧包存下的覆盖值也不认，否则切到 staging 的人再也切不回来。 */
    fun currentTinyUIChannel(): String =
        if (isIosPlatform()) TinyUIBuild.CHANNEL else settings.getString(TINYUI_CHANNEL_KEY, TinyUIBuild.CHANNEL)

    fun setTinyUIChannel(value: String) {
        settings.putString(TINYUI_CHANNEL_KEY, value)
    }

    /**
     * GitHub 榜「只看 New」的记忆状态：显式切换时回写；视图切换导致的自动关闭不回写，
     * 不覆盖用户意图。存储键沿用旧「默认值」设置的键，老用户的默认值自然延续。
     */
    fun currentTrendingNewOnly(): Boolean =
        settings.getBoolean(TRENDING_NEW_ONLY_DEFAULT_KEY, false)

    fun setTrendingNewOnly(value: Boolean) {
        settings.putBoolean(TRENDING_NEW_ONLY_DEFAULT_KEY, value)
    }

    /**
     * 每日 Picks 本地通知开关（默认关）。仅记录意图；调度/取消由 DailyPicksNotifier 负责，
     * worker 执行时再读一次此值兜底（关闭后未及时取消的任务不发通知）。
     */
    val dailyPicksNotificationEnabled: Flow<Boolean> =
        settings.getBooleanFlow(DAILY_PICKS_NOTIFICATION_KEY, false)

    fun currentDailyPicksNotificationEnabled(): Boolean =
        settings.getBoolean(DAILY_PICKS_NOTIFICATION_KEY, false)

    fun setDailyPicksNotificationEnabled(value: Boolean) {
        settings.putBoolean(DAILY_PICKS_NOTIFICATION_KEY, value)
    }

    /** Picks 页 Newsletter 横幅的手动关闭标记：点「×」永久收起，与订阅状态解耦。 */
    val picksNewsletterBannerDismissed: Flow<Boolean> =
        settings.getBooleanFlow(PICKS_NEWSLETTER_BANNER_DISMISSED_KEY, false)

    fun currentPicksNewsletterBannerDismissed(): Boolean =
        settings.getBoolean(PICKS_NEWSLETTER_BANNER_DISMISSED_KEY, false)

    fun setPicksNewsletterBannerDismissed(value: Boolean) {
        settings.putBoolean(PICKS_NEWSLETTER_BANNER_DISMISSED_KEY, value)
    }

    /**
     * 冷启动默认显示的首页 tab，存 HomeTab.name。data 层只存取字符串，
     * 解析与回落由 HomeTab.defaultFromName 负责。只决定初始值，会话内切 tab 不回写。
     */
    val defaultHomeTab: Flow<String> = settings.getStringFlow(DEFAULT_HOME_TAB_KEY, DEFAULT_HOME_TAB_NAME)

    fun currentDefaultHomeTab(): String = settings.getString(DEFAULT_HOME_TAB_KEY, DEFAULT_HOME_TAB_NAME)

    fun setDefaultHomeTab(name: String) {
        settings.putString(DEFAULT_HOME_TAB_KEY, name)
    }

    /** 首页上次停留的子源（TrendingSource.name）。与「默认首页」不同，每次切子源都回写。 */
    fun currentTrendingSource(): String = settings.getString(TRENDING_SOURCE_KEY, DEFAULT_TRENDING_SOURCE_NAME)

    fun setTrendingSource(name: String) {
        settings.putString(TRENDING_SOURCE_KEY, name)
    }
}

val globalSettings by lazy { Settings() as ObservableSettings }
val globalSettingsManager by lazy { SettingsManager(globalSettings) }
