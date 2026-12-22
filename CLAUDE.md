# TrendingAI 客户端

## Android Studio 运行（动态图标坑）

在**切换过 App 图标**的设备/模拟器上点 Run 会报 `Activity class {…/whl.trending.ai.MainActivityDefault} does not exist`。**报错文案有误导**：组件存在，只是被动态图标机制（#90，activity-alias 任何时刻只启用一个）disable 了——AS 的 "Default Activity" 启动策略从 merged manifest 里固定挑 `MainActivityDefault`，撞上 disabled 就报"不存在"。安装本身是成功的。

修法：Run → Edit Configurations → androidApp → Launch Options 改为 **Specified Activity** → `whl.trending.ai.MainActivity`（本体 `exported="true"`，显式启动不需要 LAUNCHER filter），一次配置后与图标状态永不打架。**不要**用 adb 强行 enable `MainActivityDefault`——app 内持久化的图标选择不会跟着变，状态不一致还可能桌面双图标。adb 脚本侧无此问题（`monkey -c LAUNCHER` 解析的是当前启用的入口）。

## 订阅页文案

**订阅页的标题、副标题、权益清单、CTA、退款说明、致谢、失败提示以 `/api/app-config` 的 `pro_paywall` 为准，页面包（`../trendingai-tinyui` 的 `i18n/`）的文案只是从未拉到配置时的兜底默认。改这些文案先改服务端（`github-ai-trending-api/src/lib/pro-paywall.js`）；订阅页新增任何文字位置，必须先进服务端契约，禁止只在页面包加键。** 权益行的图标由服务端 key 映射（页面包里的映射表），认不出的 key 用通用图标，加新行不需要先发版。订阅页是 TinyUI 页，拉价、文案、Pro 态、下单、埋点都在页面包里，本仓只接 `tinyui/TrendingTinyUI.kt` 的宿主接口。方案标签（年付 / 月付等）与价格仍在原处；单功能锁定提示、账户页一句话升级提示不受此限。取舍见后端 `docs/pro-paywall.md`。

**客户端任何文案位置（strings、弹窗、菜单尾注、占位符、Pro 闸提示）都不得出现费率、每日授予或档位数字；要提就写「详见账户页额度说明」，数字只在服务端 `quota_help` 一处。** 账户页额度说明（额度卡 ⓘ 弹窗）以 `/api/app-config` 的 `quota_help` 为准，客户端不保留本地默认，从未拉到配置就不显示入口；落后的本地数字就是错误信息。改说明先改服务端（`github-ai-trending-api/src/lib/quota-help.js`，数字从常量拼出）。取舍见后端 `docs/quota-help.md`。1.7.0 的生图 Pro 弹窗曾把「每张 10 次额度」写进 strings 并随版发出，就是这条只约束账户页时漏掉的第二个出口。

## 商店结算（Google Play，经 RevenueCat）

Play 渠道的订阅走 Google Play 结算，其余渠道（官网 / GitHub / F-Droid）仍外跳 Paddle；iOS 上架后同一套接口接 App Store。

- **Play 结算库只能由 `androidApp` 的 `playImplementation` 带入，实现只放 `androidApp/src/play`。** 它是非自由依赖，进了 `shared` 或别的 flavor，F-Droid 会拒收（冒烟 A8 拦 r2 包）。`shared` 只有接口 `core/billing/StoreBilling.kt`，由各 flavor 的 `StoreBillingInstaller.kt` 注入或留空。RevenueCat 的 Play 公开 key 在 play 那份文件里，置空即整体回落 Paddle。
- **权益只认服务端**：购买成功后等 RevenueCat webhook 落库，`/api/me` 的 `pro` 才是真相；客户端不因为购买回调成功就写本地 isPro。购买身份（RevenueCat 的 app_user_id）必须是 `user_id`，但**商店购买与恢复不要求登录**（App Store 5.1.1(v)）：没有会话就静默建一个游客账号来挂订阅，之后登录再归到登录账号（`LoginbaseAuthManager.transferGuestPurchase`）。Paddle 仍须先登录。
- 订阅页（TinyUI）经宿主能力 `trendingai.store.plans` / `purchase` / `restore` 用它。**三个能力所有渠道都注册**，不走商店的构建答 `store: null`，宿主契约不随渠道分叉。
- **商店结算构建里不得出现任何 Paddle 链接**（收银台、客户门户）：Play 付款政策把它们算作外部购买。Paddle 来源的 Pro 在 play 包上只显示一行「订阅来自网页」（`ManageSubscriptionItem`）。关于页的 GitHub Sponsors 赞助入口同理不显示（换的是同一份 Pro）。
- 商店分支的文案在服务端 `pro_paywall.play_store` / `app_store`；退款说明不能沿用 Paddle 的 14 天承诺。
- debug 包的 applicationId 带 `.debug`，Play 不认，买不了；验购买要 play 渠道的 release 签名包走内部测试轨道（`docs/smoke-test-spec.md` 的「改到时才验」）。

## 埋点（自建 eventbase，2026-08-19 起）

上报走 `wang.harlon:eventbase-kmp`（仓库 eventbase-kmp，服务端 eventbase），Aptabase 已下线。
调用面是 `shared/.../core/analytics/AppEvent.kt` 的 sealed class + `track(event)`，**没有裸字符串入口**。

- **新增或修改事件前**，先改 TrendingProjects 仓库的 `docs/telemetry-vocabulary.md`（私有仓）的事件词汇表——那是唯一权威，
  **禁止在调用点就地发明事件名**；`AppEvent` 只是它的 Kotlin 投影，两边必须同步改。
- **页面浏览不要手写埋点**：`screen_viewed` 由导航层自动产生（`core/analytics/ScreenTracking.kt`），
  两个源分别是 `App.kt` 的 backStack 栈顶变化和 `HomeScreen` 的 tab 变化。
  新增页面只做一件事：路由声明实现 `core/Route.kt` 的 `Route` 并填 `screen`——漏填是编译错误。
  唯一手写的例外是登录浮层（不进 backStack，见 `LoginSheetHost`）。
  **外链、静默动作、说明弹窗不是页面**，别往 `Screen` 里加，它们进 `SettingsItemClicked` 或各自的业务事件。
- `app_opened` / `app_backgrounded` 与会话时长由库自己算（挂 ProcessLifecycleOwner），App 侧不要碰。
- **eventbase-kmp 与 loginbase-kmp 同一套双轨**：本机可经 `local.properties` 的 `eventbase-kmp.dir` 走
  composite build，CI 与 F-Droid 源码构建一律走 `libs.versions.toml` 的 Maven 坐标。
  **改了库就发版并 bump 那里**——两条路构建的不是同一份代码，分岔不会有任何报错。
- `docs/analytics-notes.md` 只负责**本 App 的历史断点与坑**（含这次词汇换代那节）；口径、指标定义、数据模型的权威在 eventbase 仓。


分析埋点导出 CSV 或看板数据前，**必读 `docs/analytics-notes.md`**——各版本埋点断点（同名不同义、事件改名、词汇换代）、留存基线、口径坑都记在那里，跨版本看曲线不按它切段必然误读。最容易忘的三条：跨天/留存一律用 `install_id`（Aptabase 时代是因为 `user_id` 每日轮换，eventbase 时代是因为它才是安装口径，`user_id` 只有登录用户才有）；chat 用量必须按设备去重（单设备重度用户占总量可达 70%+）；分渠道看留存（Play 渠道量虚，混渠道总留存会被构成效应带偏）。

## UI 规范

- **加载指示统一**：所有加载态（页面级 / 列表 / 下拉刷新 / 按钮内 / 列表项 trailing 等内嵌场景）一律用 M3 Expressive 的 `androidx.compose.material3.LoadingIndicator`，**全 app 不用 `CircularProgressIndicator`**。
  - 小尺寸内嵌也用 `LoadingIndicator`：`Modifier.size(24.dp)` 即可（参照首页 topbar 头像登录态、`Feedback/Subscribe` 提交按钮、`Settings` 检查更新）；放在 filled 按钮内时传 `color = MaterialTheme.colorScheme.onPrimary` 保证对比度。
  - 需要 `@OptIn(ExperimentalMaterial3ExpressiveApi::class)`。
  - 下拉刷新用 `PullToRefreshBox` 时**必须显式传 `indicator`**，统一为：
    ```kotlin
    val pullToRefreshState = rememberPullToRefreshState()
    PullToRefreshBox(
        isRefreshing = uiState.isRefreshing,
        state = pullToRefreshState,
        onRefresh = { viewModel.refresh() },
        indicator = {
            PullToRefreshDefaults.LoadingIndicator(
                state = pullToRefreshState,
                isRefreshing = uiState.isRefreshing,
                modifier = Modifier.align(Alignment.TopCenter),
            )
        },
    ) { /* content */ }
    ```
    不传 `indicator` 会回落到默认的 `CircularProgressIndicator`，与全 app 的 `LoadingIndicator` 风格不一致。参照 `Picks/Feed/Trending/Profile` 各 Screen 的写法。

- **顶栏统一**：所有页面的顶栏用 `whl.trending.ai.ui.common` 的 `TrendingTopAppBar`（或把 `trendingTopAppBarColors()` 传给自己的 `TopAppBar`），页面骨架直接用 M3 `Scaffold`。

  ```kotlin
  Scaffold(
      topBar = {
          TrendingTopAppBar(
              title = { Text(stringResource(Res.string.xxx)) },
              navigationIcon = { /* 返回键 */ },
          )
      },
  ) { padding -> /* content */ }
  ```

  - 规范的全部内容就是一个颜色：**顶栏底色恒定为 `surfaceContainer`**，比内容区（`background`）深一档，靠这层固定的层次差把顶栏和内容分开——**不随滚动变色**，顶栏不走 M3 折叠。**唯一例外是首页的沉浸式浏览**（设置项，默认开）：开启时首页顶栏/子 tab 行/底栏随滚动经 `translationY` 退场（`ui/home/HomeImmersive.kt`，不改测量高度、内容不重排），与 M3 折叠机制无关；二级页不受影响。
  - **不要改回 M3 默认的滚动变色**（`surface` → `scrolledContainerColor`）。0.22.0～0.23.0 期间用过那套，代价是：顶栏下面挂子 tab 的页面头部会被劈成两截——首页的三源 `SecondaryTabRow` 是内容区的第一项、底色跟着 `background`，顶栏一变色就出现一条突兀的横向断层，而 tab 行自带的 divider 早已承担了分隔职责；pinned 行为下那个变色还是 0→1 的阶跃，断层是"啪"地出现的。参照物 Echo 从一开始就是恒定底色（`MainActivity.kt` 的 `topAppBarColors` 里 `containerColor` 与 `scrolledContainerColor` 同值）。
  - **历史**：之前这条规则是「所有页面用 `TrendingScaffold` + `TrendingTopAppBar`」，`TrendingScaffold` 在 `Scaffold` 外面包了一层 pinned 滚动行为、`nestedScroll` 和 CompositionLocal 接线。颜色恒定又不折叠时那套接线没有任何可见效果，却把一个颜色约定变成了页面骨架，逼着可复用的页面（appsettings-kmp）也要套它。2026-10-15 删除，骨架回到 M3 `Scaffold`；将来真要折叠顶栏再按需接 `scrollBehavior`，别为假想需求预留。
  - appsettings-kmp 自带的页面（设置页框架、外观、调色台、关于）用库的 `Scaffold` + `TopAppBar`，顶栏颜色由 `core/App.kt` 里 `rememberAppSettings { topBar { containerColor } }` 配成同一个 `surfaceContainer`。改这些页面去库里改，别在本仓包一层壳。

- **设置 UI 基元在 appsettings-kmp**（包 `wang.harlon.appsettings.ui`，仓库 BaseProjects/appsettings-kmp）：`SettingsGroup`、`InfoDialog`、`SettingsBottomSheet`、`SettingsDropdownMenu` 四个组件已从 `ui/common` 搬走，本仓不再有副本。改规格先改库、发版、bump `libs.versions.toml`（与 eventbase-kmp 同一套双轨与纪律）。设置页框架、外观 / 调色台 / 关于三个整页屏、主题、更新说明都在库里，配置集中在 `core/App.kt` 的 `rememberAppSettings { }`；本仓只剩 `ui/settings/SettingsScreen.kt` 里的业务行、`TrendingAboutScreen` 追加的两行、`ui/settings/AppIcons.kt` 的图标档位声明和 `ui/theme/AppSettingsEvents.kt` 的埋点映射。库自带页面靠 `topBar { containerColor }` 配成同样的恒定 `surfaceContainer`。该库的接入面与设计见其 README 与 `docs/design.md`。

- **设置项用卡片组**：设置页 / 关于页 /「我的」页的列表行一律用 appsettings-kmp 的 `SettingsGroup`，slot API 写法（`settingsItem(...)`），不要再用裸 `ListItem` + `HorizontalDivider`。图标进 40dp 圆形容器（`secondaryContainer`），头像这类自带形状的前导元素走 `leading` slot。规格与取舍见 `docs/settings-style-comparison.md`。

  - **边界：纯展示的说明页不走 `SettingsGroup`**。它是为「可点击设置项 + trailing 控件」而生，整页一行都不可点时用它会长出假的可点感；且 title/description 的两段式结构逼着每条配一个标签，「来源」「收录范围」这类零信息量的标签会以 titleMedium 粗体压过灰色正文——最醒目的东西最没用。这类页面改成每块内容一张卡、卡内标题直接写实际主体（如源名）。参照 `ui/settings/DataSourcesScreen.kt`（数据来源与更新）。**这是有意偏离，别改回 `SettingsGroup`。**

- **弹窗 / 浮层 / 下拉的选型**（见 `docs/interaction-consistency-audit.md`）：

  | 场景 | 用什么 |
  |---|---|
  | 破坏性动作确认（删除、退出、清空） | `AlertDialog`，**确认按钮 `error` 色** |
  | 纯说明 / 引导（一个动作或「知道了」） | appsettings-kmp 的 `InfoDialog` |
  | 单选，≤4 项且有明确锚点（某行的当前值） | appsettings-kmp 的 `SettingsDropdownMenu` |
  | 单选，>4 项 / 选项带描述或图标 / 需要滚动 | appsettings-kmp 的 `SettingsBottomSheet` |
  | 多维筛选（两个及以上维度） | `SettingsBottomSheet` + 分段控件 / Chip |
  | 系统级选择（日期、时间） | 对应的 `*PickerDialog`，别自绘 |

  - 底部浮层**一律走 `SettingsBottomSheet`**，它固定了标题字号（`titleLarge`）、水平边距（24dp）、底部留白（`navigationBarsPadding()` + 16dp）。别直接用 `ModalBottomSheet`——四处各写各的正是 0.23 之前的状态。
  - 下拉菜单**一律走 `SettingsDropdownMenu`**（24dp 圆角，与卡片、胶囊同一套大圆角语言）。需要特殊容器色/elevation 时传参，别绕开组件自己写 `DropdownMenu`。
  - 浮层里的可点选项用 `SettingsGroup` 渲染，与三个页面的卡片语言一致（登录方式选择就是这么做的）。

## 发布前冒烟（必做）

**规格、用例表、判定规则与执行记录在 `docs/smoke-test-spec.md`，打 tag 前照它走完，全过才发；每次发版在文末追加一行执行记录。** 它分三层：产物断言（`scripts/release-smoke.sh` 自动，含非 debuggable、targetSdk、.so 16 KB 对齐、无 local.properties 本地源码覆盖——1.9.3 曾因 quickjs-kmp 0.1.2 的 4 KB 对齐被 Play 拒更）、设备冒烟（脚本跑启动与 R8 特征异常扫描，其余 S02–S10 在 16 KB 页面的模拟器上按表走，订阅页在登录前验，登录用演示账号）、发后核对（看板与覆盖升级，tag 推出后做）。收藏、README、招聘专题、登录全流程等属「改到时才验」，表在文档里。

脚本先构建 r2 渠道 release 包（与线上同样开 R8 minify）再装到在线设备（规则见脚本头注释：`ANDROID_SERIAL` > 唯一在线设备 > `SMOKE_AVD` / 唯一 AVD）。日常开发全用 debug 包（不混淆），R8 裁剪类问题只有 release 包能暴露——0.20.0 曾因此启动即崩、发布后才发现（room 2.6.1 老 keep 规则 + R8 full mode 裁掉 WorkDatabase_Impl 构造器）。FAIL 时禁止发布，先按输出排查。

**TinyUI 内置包不入库**，由 `shared` 的 Gradle 插件 `app.tinyui` 在构建时解析（tinyui `docs/updates.md` §1.4，本仓配置在 `shared/build.gradle.kts` 的 `tinyui { }`）：打 release 包取 `production` 当前版本，其余取 `staging`；运行时默认查同一个通道，关于页的隐藏开关可覆盖。production 下取不到（当前宿主版本没晋级过、正在灰度、没有网络）即构建失败，所以**发版前先把页面包晋级并放量到 100**。宿主版本只写在 `gradle.properties` 的 `tinyui.hostVersion`；加 1 之后到页面包在新版本下发布之前，从通道取包的构建全都失败，这段时间在 `local.properties` 加 `tinyui.trendingai.dir=../trendingai-tinyui` 从页面源码构建（冒烟的 A7 会拦住带着它发版）。

F-Droid 不能用通道里编好的字节码，按框架给这类渠道的做法走：配方用 `-Ptinyui.trendingai.dir` 让同一个插件从入库的页面源码快照（`androidApp/src/fdroid/tinyui/source/`）构建，除这一个参数外与其他渠道没有差别，本仓不为它另写构建或校验逻辑。冒烟脚本解析出 production 当前版本后跑 `sync.sh` 把快照同步到同一个页面 commit 并提交，再带同样的参数跑一遍 `EmbeddedPackageTest`；FAIL 意味着 F-Droid 版的页面会打不开，同样禁止发布。源码构建的包按框架的定义不来自任何通道（版本号是构建时刻加本仓 commit，不是线上那个版本号），不要求与线上逐字节一致，别再加哈希比对。**快照勿手改**；新增 TinyUI 包时 fdroiddata 配方要加一行 `gradleprops` 并在 `build:` 里多装一份依赖，见该目录 README 与 `docs/fdroid-tinyui-build.md` §10。

做包大小优化或评估依赖体积影响前，先读 `docs/apk-size-tinyui-baseline.md`——订阅页接入 TinyUI 的 diffuse 拆解基线（+2.2 MiB，96% 是 QuickJS native 库）、复现协议与三条待决项（universal 包多带 ABI、x86 空洞、source map 随包），别重新分析一遍。

## 版本更新说明（whatsnew）发布流程

App 升级后首启弹的「新版本更新说明」来自 `shared/src/commonMain/composeResources/files/whatsnew.json`（随 APK 打包）。同一份内容也用于拼 GitHub Release 正文。它有两种生成模式，由**内容驱动的开关**决定，无需额外配置：

- **自动（默认）**：仓库里 `whatsnew.json` 保持占位（`version: 0.0.0`、zh/en 空）。直接 `git tag <版本> && git push origin <版本>`，CI（`release.yml` 的 Generate What's New 步骤）自动调 AI（gpt-5.4）用 commit 记录生成并打包。
- **手动**：`whatsnew.json` 的 `version` 恰等于本次 tag 且 zh/en 至少一个非空时，CI 检测到「本版已有人工内容」→ **跳过 AI，直接采用**。

### 手动模式：Claude Code 本地执行流程

当我（本地 agent）收到「**这次发布说明走本地**」「**手动写这次更新说明**」「**别让 CI 自动生成 changelog**」等**等价暗示**时，按下面步骤走（本地起草用我自己的 AI，与 CI 的 gpt-5.4 是两套、不共用脚本）：

1. 确定本次将发布的 tag `<版本>`（如 `0.9.0`）。
2. 取上个 tag 到 HEAD 的 commit：
   ```bash
   PREV=$(git tag --sort=-v:refname | grep -E '^[0-9]+\.[0-9]+\.[0-9]+' | grep -v "<版本>" | head -n 1)
   git log "$PREV"..HEAD --no-merges --oneline
   ```
3. 按**面向普通用户**口径起草中英双语更新说明（与 CI prompt 同款要求）：
   - 过滤纯内部改动（构建、CI、打包、签名、依赖升级、重构、测试、文档）及用户无直接感知的能力（统计、埋点、渠道识别、版本分发、监控、日志），只保留用户可感知的新功能、优化、修复；
   - 每条一句话，简洁、不堆技术术语；**中文 3–6 条**，英文为对应翻译。
4. 把草稿逐条交用户调整定稿。
5. 写入 `whatsnew.json`，格式 `{"version": "<版本>", "zh": [...], "en": [...]}`，**`version` 必须等于本次 tag**（否则 CI 判成自动模式、AI 会覆盖你的内容）。
6. **同步写 F-Droid fastlane changelog**（仅手动模式做，自动模式 CI 不回写）：
   - 路径 `fastlane/metadata/android/zh-CN/changelogs/<versionCode>.txt` 和 `en-US/changelogs/<versionCode>.txt`，内容与 whatsnew 的 zh/en 一致（每条前加 `• `）；
   - `versionCode = MAJOR*10000 + MINOR*100 + PATCH`（与 `androidApp/build.gradle.kts` 的 tag 推导规则一致，如 `0.20.0` → `2000`）；
   - 单文件不超过 500 字符（F-Droid 上限，超出会截断）；
   - 必须与 whatsnew.json 同一个 commit——F-Droid 从 tag 对应的 commit 读元数据。
7. `git commit` 后再 `git tag <版本> && git push origin <版本>`，让 tag 指向含手动内容的 commit。
