package whl.trending.ai

import android.app.Application
import wang.harlon.eventbase.Eventbase
import wang.harlon.eventbase.init
import whl.trending.ai.chat.installTrendingChatHost
import whl.trending.ai.core.analytics.analyticsConfig
import whl.trending.ai.core.platform.AndroidContextHolder
import whl.trending.ai.core.platform.ChannelHolder
import whl.trending.ai.core.platform.isDebugBuild

/**
 * app_opened / app_backgrounded 与会话时长全部由 eventbase-kmp 自己算——它挂
 * ProcessLifecycleOwner，无界面的后台唤醒进程不会造出空会话，口径已定死在库里。
 * 这里只负责初始化。
 */
class TrendingApplication : Application() {

    override fun onCreate() {
        super.onCreate()
        isDebugBuild = BuildConfig.DEBUG
        // 须在任何埋点 / 网络请求之前：埋点配置与 UA 都读它
        ChannelHolder.set(BuildConfig.CHANNEL)
        // 同理，且同样是「漏了就静默错」：getAppVersion() 拿不到 context 就只能回落。
        // 这里是全 app 唯一的初始化点，且必须早于下面读 getAppVersion() 的埋点配置——
        // 晚了（如放在 MainActivity）全部事件的 app_version 都会静默变成兜底值，版本切片作废
        AndroidContextHolder.initialize(this)
        Eventbase.init(context = this, config = analyticsConfig(isDebug = isDebugBuild))
        // chat SDK 要求在任何 UI/引擎被触达之前装好宿主契约
        installTrendingChatHost()
        // 商店结算只有 play flavor 有实现，其余渠道是空桩（各 flavor 的 StoreBillingInstaller.kt）
        installStoreBilling(this)
    }
}
