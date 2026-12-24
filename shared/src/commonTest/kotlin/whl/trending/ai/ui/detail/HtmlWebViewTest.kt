package whl.trending.ai.ui.detail

import kotlin.test.Test
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class HtmlWebViewTest {

    @Test
    fun webAndMailLinksOpenOutside() {
        assertTrue(isExternalLink("https://eslint.org/docs/#rules"))
        assertTrue(isExternalLink("http://example.com"))
        assertTrue(isExternalLink("mailto:hi@example.com"))
    }

    @Test
    fun inPageAnchorsStayInWebView() {
        assertFalse(isExternalLink("about:blank#version-support"))
        assertFalse(isExternalLink("about:blank"))
    }
}
