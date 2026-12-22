package whl.trending.ai.auth

import wang.harlon.eventbase.Eventbase
import wang.harlon.loginbase.AuthClient
import whl.trending.ai.core.platform.isIosPlatform

enum class OAuthMode { SIGN_IN, LINK }

/**
 * GitHub OAuth 发起的注入点（仿 globalChatScreen 的依赖反转）。
 *
 * 浏览器环节归 loginbase-kmp-browser（Android-only），**只由 androidApp 依赖并在
 * MainActivity 注入**——shared 不碰它：它的 manifest（含 placeholder）会合并进
 * 所有依赖方模块的单测 manifest，直接依赖会让 shared/chat 的 test 任务构建失败。
 * iOS 由 LoginbaseAuth.ios.kt 注入，只用于登录后绑定（见 [isGithubSignInOffered]）。
 */
var globalOAuthLauncher: ((AuthClient, OAuthMode, clientFlowId: String?) -> Boolean)? = null

/**
 * GitHub 授权能否发起。**false 时相关入口必须隐藏**——留着就是必然失败的按钮，
 * 还会往登录漏斗里灌只有 started、终态恒为 launch_failed 的假分母。
 */
val isGithubOAuthSupported: Boolean get() = globalOAuthLauncher != null

/**
 * 登录面板是否提供 GitHub 登录。iOS 不提供：App Store 审核指南 4.8 要求有第三方登录就得同时给一个
 * 可隐藏邮箱的等效选项（如 Sign in with Apple）。登录后绑定 GitHub 不受限，仍看 [isGithubOAuthSupported]。
 */
val isGithubSignInOffered: Boolean get() = isGithubOAuthSupported && !isIosPlatform()

/**
 * OAuth 回跳结果的**重复消费闸**。
 *
 * `client.oauthResults` 是 `replay = 1` 的 SharedFlow，消费者
 * [whl.trending.ai.ui.common.OAuthOutcomeHost] 挂在 composition 上。从自定义标签页回跳会重建
 * Activity，重建期间新旧两个 composition 短暂并存、同时订阅，**同一次投递会被消费两次**：
 * 终态埋点成对翻倍，`consumePendingSource()` 这类一次性读取也会被跑两遍。
 *
 * 判据是「同一次投递」而不是「同一个 flow」：同一条 flow 内用户可以真的取消两次，
 * 按 flow 去重会把第二次真实取消吞掉。靠**每次发起授权时重置**做到这一点——
 * `Cancelled` 是 object 单例，跨轮次的引用相等不能说明什么，重置后才可信。
 */
internal object OAuthResultGuard {
    private var lastHandled: Any? = null

    /** 发起新一轮授权，上一轮的结果不再算「已处理」。 */
    fun reset() {
        lastHandled = null
    }

    /** 本轮内首次见到这条结果才为 true。只在 Compose 主线程调用。 */
    fun shouldHandle(outcome: Any): Boolean {
        if (lastHandled === outcome) return false
        lastHandled = outcome
        return true
    }
}

internal fun launchGithubSignIn(client: AuthClient): Boolean {
    OAuthResultGuard.reset()
    // 与 auth_started(github) 同一个 flow id，服务端 auth_events 的 meta.clientFlowId
    // 即可与本侧漏斗精确对齐
    return globalOAuthLauncher?.invoke(client, OAuthMode.SIGN_IN, Eventbase.currentFlow()) ?: false
}

internal fun launchGithubLink(client: AuthClient): Boolean {
    OAuthResultGuard.reset()
    // 同 launchGithubSignIn：绑定流程也要能与服务端事件对齐（loginbase 2.1.0 起走 link/start 的 body）
    return globalOAuthLauncher?.invoke(client, OAuthMode.LINK, Eventbase.currentFlow()) ?: false
}
