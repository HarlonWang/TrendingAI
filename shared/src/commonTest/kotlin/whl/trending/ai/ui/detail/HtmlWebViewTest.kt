package whl.trending.ai.ui.detail

import kotlin.test.Test
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class HtmlWebViewTest {

    @Test
    fun onlyAnchorsStayInPage() {
        assertTrue(isInPageLink("about:blank#version-support"))
        assertTrue(isInPageLink("about:blank"))
        assertFalse(isInPageLink("https://eslint.org/docs/#rules"))
    }

    @Test
    fun webAndMailLinksOpenOutside() {
        assertTrue(canOpenOutside("https://eslint.org/docs/#rules"))
        assertTrue(canOpenOutside("HTTP://example.com"))
        assertTrue(canOpenOutside("mailto:hi@example.com"))
    }

    @Test
    fun otherSchemesAreIgnored() {
        listOf("tel:10086", "intent://x#Intent;end", "market://details?id=x", "javascript:alert(1)", "file:///etc/hosts", "")
            .forEach { assertFalse(canOpenOutside(it), it) }
    }
}
