import org.jetbrains.kotlin.gradle.dsl.JvmTarget

plugins {
    alias(libs.plugins.kotlinMultiplatform)
    alias(libs.plugins.androidKotlinMultiplatformLibrary)
    alias(libs.plugins.composeMultiplatform)
    alias(libs.plugins.composeCompiler)
    alias(libs.plugins.tinyui)
    kotlin("plugin.serialization") version libs.versions.kotlin.get()
}

kotlin {
    android {
        namespace = "whl.trending.ai.shared"
        compileSdk = libs.versions.android.compileSdk.get().toInt()
        minSdk = libs.versions.android.minSdk.get().toInt()

        compilerOptions {
            jvmTarget = JvmTarget.JVM_17
        }
        androidResources {
            enable = true
        }
        withHostTest {
            isIncludeAndroidResources = true
        }
    }
    
    listOf(
        iosArm64(),
        iosSimulatorArm64()
    ).forEach { iosTarget ->
        iosTarget.binaries.framework {
            baseName = "shared"
            isStatic = true
        }
    }
    
    sourceSets {
        androidMain.dependencies {
            implementation(libs.ktor.client.okhttp)
            implementation(libs.androidx.browser)
        }
        commonMain.dependencies {
            // api 而非 implementation：ChatContext / ChatScreen 直接出现在 shared 的
            // public API（globalChatScreen、各入口页），消费者要在编译期看得见
            api(libs.chatbase.kmp)
            // api 而非 implementation：androidLibrary/updater 直接调库的 isWhatsNewPending
            api(libs.appsettings.kmp)

            implementation(libs.compose.runtime)
            implementation(libs.compose.foundation)
            implementation(libs.compose.material3)
            implementation(libs.compose.ui)
            implementation(libs.compose.components.resources)
            implementation(libs.compose.uiToolingPreview)
            implementation(libs.compose.icons.core)
            implementation(libs.compose.icons.extended)
            implementation(libs.androidx.lifecycle.viewmodelCompose)
            implementation(libs.androidx.lifecycle.runtimeCompose)
            
            implementation(libs.ktor.client.core)
            implementation(libs.ktor.client.contentNegotiation)
            implementation(libs.ktor.client.auth)
            implementation(libs.ktor.serialization.kotlinxJson)
            implementation(libs.kotlinx.serialization.json)
            implementation(libs.kotlinx.datetime)
            implementation(libs.jetbrains.navigation3.ui)
            implementation(libs.multiplatform.settings)
            implementation(libs.multiplatform.settings.coroutines)
            implementation(libs.coil.compose)
            implementation(libs.coil.network.ktor)
            implementation(libs.kmp.webview)
            // api 而非 implementation：shared 的 public API 直接暴露了库的类型
            // （LoginbaseAuthManager.client、globalOAuthLauncher、initLoginbaseAuth），
            // 消费者必须在编译期看得见它们。眼下 androidApp 是从 loginbase-kmp-browser
            // 的 api(library) 间接拿到的，哪天那条依赖动了就会编译不过
            api(libs.loginbase.kmp)
            // api 而非 implementation：AppEvent 继承库里的 Event，notifier 模块看得见才编得过
            api(libs.eventbase.kmp)
            implementation(libs.tinyui)
            implementation(libs.tinyui.updates)
            implementation(libs.jetbrains.navigationevent.compose)
        }
        iosMain.dependencies {
            implementation(libs.ktor.client.darwin)
            // GitHub 授权的 iOS 承载（ASWebAuthenticationSession）。Android 侧那个同名 artifact
            // 因 manifest 合并只能由 androidApp 依赖，iOS 没有 manifest，直接在这里接
            implementation(libs.loginbase.kmp.browser)
            // App Store 结算。只能放 iosMain：进了 commonMain 会把 Play 结算库带进 F-Droid 包
            implementation(libs.revenuecat.kmp.core)
        }
        commonTest.dependencies {
            implementation(libs.kotlin.test)
            implementation(libs.kotlinx.coroutines.test)
            implementation(libs.multiplatform.settings.test)
            implementation(libs.ktor.client.mock)
        }
    }
}

// TinyUI 内置包不入库，由插件在构建时解析进 build 目录（tinyui docs/updates.md §1.4）。
// 通道：这次构建要打 release 包就取 production，其余取 staging——production 在离线或灰度中会让构建失败，不适合日常 debug 包；
// 运行时默认查同一个通道（TinyUIBuild.CHANNEL），关于页的隐藏开关可以覆盖。-Ptinyui.channel 可显式指定。
// 页面源码联调：local.properties 加 tinyui.trendingai.dir=../trendingai-tinyui；F-Droid 用 -P 指向入库的源码快照。
// iOS 由 Xcode 调 Gradle，任务名不带 Release，看它传进来的 CONFIGURATION
val releaseRequested = gradle.startParameter.taskNames.any { Regex("(assemble|bundle|package|install)\\w*Release").containsMatchIn(it) } ||
    providers.environmentVariable("CONFIGURATION").orNull == "Release"
tinyui {
    app = "trendingai"
    hostVersion = providers.gradleProperty("tinyui.hostVersion")
    channel = providers.gradleProperty("tinyui.channel").orElse(if (releaseRequested) "production" else "staging")
    generatedPackage = "whl.trending.ai.tinyui"
    packages {
        register("trendingai") { publicKey = "BN5p4NkH9v5vRmeEG77xg/3NrMNqG6L92QtNyoNFFlZHJfVYVXh7ew5DTvVyrwHWHjdsFSzyv48tyNgOrYVQcyY=" }
    }
}

// HostSnapshotTest 对照 tinyui-host/，-Ptinyui.updateHostSnapshot 时改为写入；
// EmbeddedPackageTest 核对这次构建解析到的内置包能跑在本宿主上
val updateHostSnapshot = providers.gradleProperty("tinyui.updateHostSnapshot")
tasks.withType<Test>().configureEach {
    inputs.files(layout.projectDirectory.dir("tinyui-host")).withPropertyName("hostSnapshots")
    updateHostSnapshot.orNull?.let { systemProperty("tinyui.updateHostSnapshot", "true") }
    val embedded = tinyui.embeddedDir
    inputs.dir(embedded).withPropertyName("embeddedPackages")
    doFirst { systemProperty("tinyui.embedded", embedded.get().asFile.path) }
}
