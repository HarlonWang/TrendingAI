package whl.trending.ai.core

import androidx.compose.ui.window.ComposeUIViewController
import kotlin.experimental.ExperimentalNativeApi
import kotlin.native.Platform
import platform.UIKit.UIViewController
import wang.harlon.eventbase.Eventbase
import wang.harlon.eventbase.init
import whl.trending.ai.auth.initLoginbaseAuth
import whl.trending.ai.chat.installTrendingChatHost
import whl.trending.ai.core.analytics.analyticsConfig
import whl.trending.ai.core.billing.installAppStoreBilling
import whl.trending.ai.core.platform.ChannelHolder
import whl.trending.ai.core.platform.isDebugBuild

/**
 * iOS 侧没有 Application 那一层，埋点就在这儿初始化——[Eventbase.init] 先到先得，
 * 重建 controller 不会叠加生命周期观察者。
 */
@OptIn(ExperimentalNativeApi::class)
fun MainViewController(): UIViewController {
    // 没有 BuildConfig 可读，用运行时的二进制类型；写死 false 会把调试流量算进生产读数
    isDebugBuild = Platform.isDebugBinary
    // 必须先于 Eventbase.init，否则渠道恒为 unknown
    ChannelHolder.set("appstore")
    Eventbase.init(analyticsConfig(isDebug = isDebugBuild))
    installTrendingChatHost()
    // 先于登录恢复：会话状态一出来就要对齐购买身份
    installAppStoreBilling()
    initLoginbaseAuth()
    return ComposeUIViewController { App() }
}
