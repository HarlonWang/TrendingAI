package whl.trending.ai.tinyui

import app.tinyui.Session
import app.tinyui.bundle.BuildManifest
import app.tinyui.bundle.PackageCheck
import java.io.File
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlinx.coroutines.flow.MutableStateFlow

/**
 * 这次构建解析到的每个内置包都能跑在本宿主上（tinyui docs/updates.md §4.1）。
 * 内置包是不是给当前宿主版本发布过的由插件保证（§1.4），不在这里判。
 */
class EmbeddedPackageTest {
    @Test
    fun embeddedPackagesRunOnThisHost() {
        val root = File(System.getProperty("tinyui.embedded"))
        for (pkg in TinyUIBuild.PACKAGES) {
            val manifest = BuildManifest.parse(root.resolve("$pkg/manifest.json").readText())
            assertEquals(emptyList(), PackageCheck.problems(manifest, testHost), "内置包 $pkg ${manifest.version} 不能跑在本宿主上")
        }
    }
}

/** 与 TrendingTinyUI.host 同一份契约，状态源是假的 */
private val testHost = TrendingTinyUI.build(MutableStateFlow("en"), MutableStateFlow(Session.LoggedOut), dataDir = null)
