package whl.trending.ai.core.platform

import kotlin.concurrent.Volatile

/**
 * 是否 debug 包。各平台入口在初始化埋点前写入，与 `analyticsConfig(isDebug)` 取同一个值；
 * 没写入时按 release 处理（单测里也因此不打日志）。
 */
@Volatile
var isDebugBuild: Boolean = false

/** 只在 debug 包输出的日志；release 包里是空操作。共享代码不要直接 `println`。 */
fun debugLog(tag: String, message: String) {
    if (isDebugBuild) platformLog(tag, message)
}

/** 底层原语：Android logcat / iOS 标准输出。勿直接调用，走 [debugLog]。 */
internal expect fun platformLog(tag: String, message: String)
