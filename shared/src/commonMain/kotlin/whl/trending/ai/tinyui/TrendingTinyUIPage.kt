package whl.trending.ai.tinyui

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import app.tinyui.PageFailure
import app.tinyui.updates.UpdatesPage
import org.jetbrains.compose.resources.stringResource
import trendingai.shared.generated.resources.Res
import trendingai.shared.generated.resources.tinyui_page_failed
import whl.trending.ai.core.platform.isDebugBuild
import whl.trending.ai.ui.common.ErrorState

/**
 * 页面包 `trendingai` 里的一页，全 App 的 TinyUI 页都经它挂载。[page] 不带包名（如 `subscription`）。
 *
 * 页面失败时显示本地化的错误页，不用库默认的那个（两行英文开发者提示）。走到这里说明库已经试过回退内置包；
 * 失败由 [TrendingTinyUI] 的 `PageSink` 上报，这里不另加埋点。
 */
@Composable
fun TrendingTinyUIPage(page: String, modifier: Modifier = Modifier) {
    // App 启动时已建好（TinyUIUpdates.start），这里通常一进来就有
    val updates by TinyUIUpdates.updates.collectAsState()
    // 重试 = 换 key 整页重挂：页面实例由库 retain 着，只重组不会重新加载
    var attempt by remember { mutableIntStateOf(0) }

    Box(modifier) {
        updates?.let {
            key(attempt) {
                UpdatesPage(
                    updates = it,
                    name = "${TinyUIUpdates.PKG}/$page",
                    host = TrendingTinyUI.host,
                    modifier = Modifier.fillMaxSize(),
                    error = { failure -> ErrorState(failure.userMessage(), onRetry = { attempt++ }) },
                )
            }
        }
    }
}

/** debug 包附上错误分类与原文，便于排查 */
@Composable
private fun PageFailure.userMessage(): String {
    val text = stringResource(Res.string.tinyui_page_failed)
    return if (isDebugBuild) "$text\n\n$kind: $message" else text
}
