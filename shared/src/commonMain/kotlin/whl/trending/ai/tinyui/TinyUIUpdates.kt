package whl.trending.ai.tinyui

import app.tinyui.bundle.Bundle
import app.tinyui.updates.UpdateEvent
import app.tinyui.updates.Updates
import app.tinyui.updates.UpdatesScheduler
import app.tinyui.updates.ktorFetch
import io.ktor.client.HttpClient
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import okio.Path
import kotlin.concurrent.Volatile
import org.jetbrains.compose.resources.ExperimentalResourceApi
import org.jetbrains.compose.resources.MissingResourceException
import trendingai.shared.generated.resources.Res
import whl.trending.ai.core.analytics.AppEvent
import whl.trending.ai.core.analytics.GlobalProperty
import whl.trending.ai.core.analytics.TinyUIUpdateOutcome
import whl.trending.ai.core.analytics.setGlobalProperty
import whl.trending.ai.core.analytics.track
import whl.trending.ai.core.platform.debugLog
import whl.trending.ai.data.local.globalSettingsManager

/** Android filesDir/tinyui、iOS Application Support/tinyui */
internal expect fun tinyuiUpdatesDir(): Path

/** 页面包 `trendingai` 的热下发（tinyui docs/updates.md §4）；内置包由构建解析（§1.4），通道默认是构建时的那个，关于页的隐藏开关可覆盖 */
object TinyUIUpdates {
    const val PKG = "trendingai"
    private const val BASE_URL = "https://updates.tinyui.app/trendingai"

    private val state = MutableStateFlow<Updates?>(null)
    val updates: StateFlow<Updates?> = state

    private val http by lazy { HttpClient { expectSuccess = true } }

    // 不随页面与 Activity 取消：重建期间检查要继续，切换通道后马上离开关于页，下载也要跑完
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)

    private var started = false

    @Volatile
    private var scheduler: UpdatesScheduler? = null

    /**
     * App 启动即调（主线程，重复调用无效），先于任何 TinyUI 页挂载：指针回滚要靠下一次 check 才送得到已装上的用户。
     * 检查时机（启动、失败重试、回前台）全由库的调度器定，tinyui docs/updates.md §4.6。
     */
    fun start() {
        if (started) return
        started = true
        scope.launch {
            val updates = Updates(TinyUIBuild.PACKAGES.map { embedded(it) }, TinyUIBuild.HOST_VERSION, tinyuiUpdatesDir(), globalSettingsManager.getOrCreateInstallId(), fetch, ::report)
            state.value = updates
            scheduler = UpdatesScheduler(updates, scope).also { it.start() }
        }
    }

    /** 切换通道后调：按新通道下载，下次启动生效（进程内不换包，tinyui docs/updates.md §4.4） */
    fun checkNow() {
        scheduler?.checkNow()
    }

    @OptIn(ExperimentalResourceApi::class)
    private suspend fun embedded(pkg: String): Bundle = Bundle.load { path ->
        try { Res.readBytes("files/tinyui/$pkg/$path") } catch (e: MissingResourceException) { null }
    }

    // 取包与失败文案归一都在库的 ktorFetch 里（tinyui docs/updates.md §4.1）；通道每次调用时读，切换后不用重建
    private val fetch = ktorFetch(http) { "$BASE_URL/${globalSettingsManager.currentTinyUIChannel()}" }

    private fun report(event: UpdateEvent) {
        debugLog("TinyUI", "updates $event")
        val tracked = when (event) {
            is UpdateEvent.Installed -> AppEvent.TinyUIUpdateChecked(TinyUIUpdateOutcome.INSTALLED, event.pkg, event.version, event.trigger.name)
            is UpdateEvent.EmbeddedIncompatible -> AppEvent.TinyUIEmbeddedRejected(event.pkg, event.version, event.mismatch.sorted().joinToString(","))
            is UpdateEvent.Skipped -> AppEvent.TinyUIUpdateChecked(TinyUIUpdateOutcome.SKIPPED, event.pkg, event.version, event.trigger.name, event.reason.name)
            is UpdateEvent.Failed -> AppEvent.TinyUIUpdateChecked(TinyUIUpdateOutcome.FAILED, event.pkg, event.version, event.trigger?.name, event.stage.name, event.message)
            is UpdateEvent.RolledBack -> {
                // 回退已把本进程换回内置包，此后的事件跟着记内置版本
                state.value?.let { setGlobalProperty(GlobalProperty.TINYUI_VERSION, it.current(event.pkg).manifest.version) }
                AppEvent.TinyUIPageRolledBack(event.pkg, event.version, event.page, event.kind)
            }
            is UpdateEvent.Running -> {
                setGlobalProperty(GlobalProperty.TINYUI_VERSION, event.version)
                null
            }
            is UpdateEvent.UpToDate -> null
        }
        tracked?.let(::track)
    }
}
