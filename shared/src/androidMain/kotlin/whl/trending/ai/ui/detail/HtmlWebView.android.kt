package whl.trending.ai.ui.detail

import android.webkit.WebResourceRequest
import android.webkit.WebView
import android.webkit.WebViewClient
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.ui.Modifier
import androidx.compose.ui.viewinterop.AndroidView

@Composable
actual fun HtmlWebView(
    html: String,
    colors: WebViewColors,
    onOpenLink: (url: String) -> Unit,
    modifier: Modifier,
) {
    val currentOnOpenLink by rememberUpdatedState(onOpenLink)
    AndroidView(
        factory = { context ->
            WebView(context).apply {
                webViewClient = object : WebViewClient() {
                    override fun shouldOverrideUrlLoading(view: WebView, request: WebResourceRequest): Boolean {
                        val url = request.url.toString()
                        if (!request.isForMainFrame || isInPageLink(url)) return false
                        if (request.hasGesture() && canOpenOutside(url)) currentOnOpenLink(url)
                        return true
                    }
                }
                settings.javaScriptEnabled = false
                settings.loadWithOverviewMode = true
                settings.useWideViewPort = false
                setBackgroundColor(android.graphics.Color.TRANSPARENT)
            }
        },
        update = { webView ->
            webView.loadDataWithBaseURL(
                null,
                wrapHtml(html, colors),
                "text/html",
                "UTF-8",
                null
            )
        },
        modifier = modifier
    )
}
