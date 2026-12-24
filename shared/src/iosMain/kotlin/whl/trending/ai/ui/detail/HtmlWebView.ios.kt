package whl.trending.ai.ui.detail

import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.ui.Modifier
import androidx.compose.ui.viewinterop.UIKitView
import kotlinx.cinterop.ExperimentalForeignApi
import platform.CoreGraphics.CGRectMake
import platform.UIKit.UIColor
import platform.WebKit.WKNavigationAction
import platform.WebKit.WKNavigationActionPolicy
import platform.WebKit.WKNavigationDelegateProtocol
import platform.WebKit.WKNavigationTypeLinkActivated
import platform.WebKit.WKWebView
import platform.WebKit.WKWebViewConfiguration
import platform.darwin.NSObject

@OptIn(ExperimentalForeignApi::class)
@Composable
actual fun HtmlWebView(
    html: String,
    colors: WebViewColors,
    onOpenLink: (url: String) -> Unit,
    modifier: Modifier,
) {
    val currentOnOpenLink by rememberUpdatedState(onOpenLink)
    // WKWebView 只弱引用 delegate，要由组合持有
    val navigationDelegate = remember { LinkNavigationDelegate { currentOnOpenLink(it) } }
    UIKitView(
        factory = {
            val bgColor = colors.bg.toUIColor()
            WKWebView(
                frame = CGRectMake(0.0, 0.0, 0.0, 0.0),
                configuration = WKWebViewConfiguration()
            ).apply {
                this.navigationDelegate = navigationDelegate
                opaque = false
                backgroundColor = bgColor
                scrollView.backgroundColor = bgColor
            }
        },
        update = { webView ->
            webView.loadHTMLString(wrapHtml(html, colors), baseURL = null)
        },
        modifier = modifier
    )
}

/** 拦下链接点击交给 [onOpenLink]。README 的外链带 `target="_blank"`，不拦的话 WKWebView 会直接忽略。 */
private class LinkNavigationDelegate(
    private val onOpenLink: (url: String) -> Unit,
) : NSObject(), WKNavigationDelegateProtocol {
    override fun webView(
        webView: WKWebView,
        decidePolicyForNavigationAction: WKNavigationAction,
        decisionHandler: (WKNavigationActionPolicy) -> Unit,
    ) {
        val url = decidePolicyForNavigationAction.request.URL?.absoluteString.orEmpty()
        // targetFrame 为 null 表示要开新窗口（target="_blank"）
        val isSubframe = decidePolicyForNavigationAction.targetFrame?.mainFrame == false
        if (isSubframe || isInPageLink(url)) {
            decisionHandler(WKNavigationActionPolicy.WKNavigationActionPolicyAllow)
            return
        }
        decisionHandler(WKNavigationActionPolicy.WKNavigationActionPolicyCancel)
        val isTapped = decidePolicyForNavigationAction.navigationType == WKNavigationTypeLinkActivated
        if (isTapped && canOpenOutside(url)) onOpenLink(url)
    }
}

private fun String.toUIColor(): UIColor {
    val hex = removePrefix("#")
    if (hex.length != 6) return UIColor.clearColor

    val red = hex.substring(0, 2).toIntOrNull(16) ?: return UIColor.clearColor
    val green = hex.substring(2, 4).toIntOrNull(16) ?: return UIColor.clearColor
    val blue = hex.substring(4, 6).toIntOrNull(16) ?: return UIColor.clearColor

    return UIColor.colorWithRed(
        red = red / 255.0,
        green = green / 255.0,
        blue = blue / 255.0,
        alpha = 1.0
    )
}
