# 埋点看板备注

解读 Aptabase 数据时容易踩的坑与口径说明。看板上的原始数字不总等于字面意思，这里记录需要人工修正的解读。

> **分工（2026-08-18 起）**：本文只记 **TrendingAI 自己的历史断点与解读坑**。
> 指标口径、事件词汇、数据模型的权威在自建埋点仓 `~/eventbase/docs/telemetry-design.md`。
> eventbase 切换后本文的历史内容仍然有效（用于解读切换前的数据），但**新口径不要再往这里加**。

> 通用口径：留存/回访一律以 `install_id` 为准（Aptabase 默认 `user_id` 每日轮换哈希，不能跨天）。详见 memory `aptabase-retention-analysis`。

---

## 登录漏斗（`sign_in_failed`）

> ⚠️ `sign_in_failed` 自 0.22.0 起已拆成 `sign_in_canceled` / `sign_in_error`，本节描述的是 **0.21.0 及以前**的口径（历史数据仍按此解读）。新事件见下文「0.22.0 埋点断点」。本节的失败归因分析（尤其是断网被计成取消那条）对新事件同样成立。

登录失败时上报 `sign_in_failed`，携带以下属性（来源：`androidApp/.../auth/LogtoAuthManager.kt` 的 `signInFailureProps`）：

| 属性 | 含义 |
|---|---|
| `reason` | 粗粒度失败类别，做看板分桶：`user_canceled` / `timeout` / `network` / `no_browser` / `config` / `other` |
| `logto_type` | Logto 原始异常类型名（`LogtoException.message`，即 `Type.name()`），保留细粒度，`reason=other` 时靠它下钻 |
| `cause` | 底层异常类名（尽力而为，常缺省；如 DNS 失败为 `GaiException`） |

### ⚠️ 关键坑：断网登录多半计入 `user_canceled`，而非 `network`

Logto SDK 会**本地缓存 OIDC discovery 配置**。这导致断网登录的归因取决于是否为冷启动：

- **无缓存（冷启动 / 刚清数据 / 首次登录）**：点登录 → SDK 拉 OIDC 配置失败 → 抛 `UNABLE_TO_FETCH_OIDC_CONFIG` → 正确计入 **`reason=network`**（并带 `cause=GaiException` 等）。
- **有缓存（此前成功登录过的老用户）**：点登录 → **浏览器照常打开**，网络错误落在 Chrome 页面内（`ERR_INTERNET_DISCONNECTED`），SDK 层无异常 → 用户关掉标签页退出 → 计入 **`reason=user_canceled`**。

**解读修正**：`user_canceled` 桶里混入了一部分"其实是断网"的老用户，真实的主动放弃率被高估、网络失败率被低估。想看纯粹的"用户主动放弃"，需要意识到这层污染；网络问题的真实影响也比 `network` 桶显示的更大。目前 SDK 层无法把这部分从浏览器内错误里捞回来。

> 验证记录（2026-07-05，Pixel_9_2）：
> - 关闭 Logto 授权页 → `reason=user_canceled, logto_type=USER_CANCELED`
> - 飞行模式 + 清数据冷启动 → `reason=network, logto_type=UNABLE_TO_FETCH_OIDC_CONFIG, cause=GaiException`

### `timeout` vs `network` 的边界

`timeout` 只有当异常 `cause` 链里恰好保留了 `SocketTimeoutException` 时才会命中。Logto SDK 构造多数异常时**丢弃底层 `Throwable`**（如授权码换 token 失败直接传 `null` cause），因此超时常常并入 `network` 桶。需要精确区分时看 `logto_type`。

## Pro upsell 漏斗的 source 词汇统一（2026-07-07）

`pro_upsell_shown` / `pro_upsell_clicked` 的 `source` 维度统一收口到 `ProSponsor`（shared/core），全部赞助入口共用同一词汇：

| source | 入口 |
|--------|------|
| `chat_quota` | 聊天配额触顶卡的「解锁 Pro」 |
| `model_locked` | 模型选择器点锁定项 |
| `settings_language` | 设置 · 摘要语言弹窗的「赞助 Pro」 |
| `settings_donate` | 设置 · 捐助弹窗的 GitHub Sponsors 渠道 |

注意事项：
- `settings_*` 两个入口自 2026-07-07 起**新增**上报 `pro_upsell_clicked`；此前只有各自的 `settings_summary_language_sponsor` / `settings_donate_github` 事件（两者保留未动，看板续用不受影响）。跨该日期对比 clicked 总量时需注意口径变化。
- 曝光语义各入口不同：`chat_quota` 按卡片挂载去重一次，`model_locked` 是每次展开下拉都算（类广告 impression），settings 入口无 shown 事件。对比 shown→clicked 转化率须按 source 分开看。

## chat 使用量：只能查 D1，埋点侧长期为零（2026-07-27 补齐）

**补齐前**（≤ 0.22.0-beta.3）：chat 管线**只有带图发送才上报**（`chat_send_with_images`），纯文本发消息没有任何事件。后果是 Aptabase 上看不到 AI 聊天的任何使用量——7 月 D1 `chat_logs` 有 1566 条消息 / 409 个 install，同期埋点侧只有 10 条 `chat_send_with_images`。**分析 0.22.0 及更早版本的 chat 活跃/留存，一律查 D1，不要用埋点。**

**补齐后**：新增 `chat_send` 事件（`ChatViewModel.trackChatSend`），覆盖 chat 管线全部发送路径，`chat_send_with_images` 同时**删除**（信息被 `image_count` 完全覆盖，历史仅 10 条，不值得为它留双事件）。

| 属性 | 取值 |
|---|---|
| `from` | `input`（输入框）/ `quick_reply`（预设建议气泡）/ `retry`（重试失败消息） |
| `image_count` | 本次携带图片数，`0` 即纯文本 |
| `has_context` | 是否带条目上下文（从详情页进入的会话） |

对账口径：**`chat_send` 事件数 ≈ D1 `chat_logs` 行数**。两侧刻意对齐——后端 `logUserQuestion`（`src/api/chat.js`）记在配额检查之前，被限流/上游报错的请求也留一行，客户端因此也在发出前记。残差只剩埋点上报丢失一项，这条等式可直接当埋点健康度指标用。

不并入本事件的路径（各有独立事件，且走独立端点、**不写** `chat_logs`）：`detail_summary_generate`（detail-summary 端点）、`research_start`（research 端点）。所以 `chat_logs` 是纯 chat 发送量，不含这两者。

> `from=quick_reply` 顺带是爬虫指纹：已知爬虫批次的特征就是只机械点预设气泡、不读内容（详见 memory `aptabase-retention-analysis`）。清洗流量时该维度独占的 install 可优先怀疑。

## 0.22.0 埋点断点：同名不同义 + 事件改名（2026-07-22 起随 beta 发出）

0.22.0 重构出账户中心，埋点有一批**不报错但会静默扭曲趋势**的变更。跨 0.22.0 看下列曲线时必须知道断点存在。

### ⚠️ `settings_*` 五个事件同名不同义

`settings_appearance` / `settings_favorites` / `settings_subscribe` / `settings_feedback` / `settings_about` 事件名一字未改，但触发位置从「设置页」迁到了「账户中心」（`AccountScreen.kt`）。**入口层级变了，语义就变了**——跨 0.22.0 的涨跌可能纯粹来自导航结构调整，而非用户兴趣变化。

同期新增：`settings_app_settings`（账户中心 → 应用设置入口）、`settings_custom_theme`（ColorLab 自定义主题）。

### 登录漏斗事件改名，旧看板会静默归零

| 0.21.0 及以前 | 0.22.0 起 |
|---|---|
| `sign_in_failed`（带 `reason` 属性） | 拆成 `sign_in_canceled` / `sign_in_error` 两个事件 |
| `sign_in_value_shown` / `_dismiss` / `_confirm` | 随 `SignInValueDialog` 下线，由 `sign_in_method_shown` / `_dismiss` 取代 |

新漏斗：`sign_in_method_shown` → `sign_in_start` → `sign_in_success` / `sign_in_canceled` / `sign_in_error`。`sign_in_canceled` 带 `cancel_kind`（quick/wait），配合新增的 `auth_probe`（可达性探测，带 `result` / `latency_bucket`）可交叉验证上面那个「断网被伪装成取消」的老盲区——用「probe 失败 × cancel_kind=wait」估可达性失败的真实占比。

**依赖旧事件名的看板在 0.22.0 之后会归零，那是发版导致的，不是用户行为变化。**

### Pro 漏斗只剩一半

`pro_upsell_shown` 已下线（决策说明见 `ProSponsor.kt` 注释：chat 侧不再做 Pro 引导，剩余入口都是主动点击，「曝光」无从定义），`pro_upsell_clicked` 保留。**shown→clicked 转化率自 2026-07-26 起不可算**，历史 shown 数据的边界止于该日。`source` 词汇同期变更：去掉 `chat_quota` / `model_locked`，新增 `account`。

### `account_link_success` 系统性低估

`account_link_start` → `account_link_success` 的转化率是**下界，不是真值**。`success` 由 `AccountLink.markLinked()` 触发，依赖用户在 30 分钟对账窗口内切回 App；在浏览器里完成 GitHub 关联却没回来的人不会被计入。Pro 赞助的 `ProSponsor.shouldReconcile()` 是同一机制、同一问题。

### 收藏云同步无埋点

0.22.0 的收藏云同步只有老的 `favorite_toggle` / `favorite_list_view`，同步/合并本身（`prefs_favorites_merged` 等）没有任何事件，功能成效在埋点侧看不到。

## 0.23.0 埋点断点：一级 tab 重排（首页改版）

> ⚠️ **版本归属修正（2026-08-09 实测）**：本节写作时预估随 0.23.0 发出，实际上首页改版**随 1.0.0-beta.1（2026-08-05）/ 1.0.0（2026-08-08）发出**，0.23.0（2026-08-04）的 tab 词汇仍是旧的。本节所有「0.23.0 起 / 跨 0.23.0」读作「1.0.0-beta.1 起 / 跨 1.0.0-beta.1」。

首页改版把底栏改成 首页 / Picks / AI 对话 / 我的，三源收进首页用子 tab 切换，账户中心升为一级 tab。埋点随之有三处变化，跨版本看首页相关曲线时必须切段。

### `tab_switch` / `tab_double_tap_refresh` 的 `tab` 取值换代

`tab` 取的是 `HomeTab.name.lowercase()`（`HomeScreen.kt:270`），改版后是 `home` / `picks` / `chat` / `me`。**正式渠道数据里只有两代词汇**（2026-08-09 用 5~8 月导出数据核实）：

| 版本 | `tab` 取值 |
|---|---|
| 1.0.0-beta.1 起 | `home` / `picks` / `chat` / `me`（1.1.0 起 `chat` 停产） |
| 0.23.0 及以前的所有正式版 | `github` / `hackernews` / `producthunt` / `picks` |

中间一代 `trending` / `picks` **只存在于 0.23.0 之后的开发期构建**（`0.23.0-9-g…`/`-10-g…` 快照，beta 发布前已改名 `home`），正式渠道从未发出，看板上偶见的 `trending` 值来自开发机。

按 `tab` 分组的看板跨版本聚合会得到割裂的曲线，且 `home` 与旧的 `github` 等虽然落点相近，含义已从「某一源」变成「三源合一的首页」，不能直接接续。

`chat` 是个特例：AI 对话是入口不是落点（点击直接推全屏聊天页，底栏选中态留在原 tab），所以 `tab=chat` 只会出现在 `tab_switch`，永远不会出现在 `tab_double_tap_refresh`。（1.1.0 起 `tab=chat` 整体停产，见「1.1.0 埋点断点」。）

### 新增 `trending_source_switch`

记录首页内三源子 tab 的切换（`HomeScreen.kt:365`），属性 `source` 取 `github` / `hackernews` / `producthunt`。0.23.0 之前这个动作是一级 `tab_switch`，之后降级成二级——**三源的相对热度要从这个新事件看，不能再看 `tab_switch`**。

### ⚠️ 进入设置页 / 关于页出现埋点盲区

0.22.0 的 `settings_app_settings`（账户中心 →「应用设置」）随该子页删除而作废，**没有替代事件**。改版后设置页与关于页挂在底栏「⋯」菜单上，而这两个入口是纯回调透传（`HomeScreen.kt:413-414` → `HomeFloatingBar.kt:295/303`），**没有任何 `trackEvent`**。

后果：

- **「进入设置页」的量自 0.23.0 起统计不到**，只能靠设置页内的子事件（`settings_appearance` / `settings_language_change` 等）间接推断，会低估只进去看一眼就退出的用户；
- `settings_about` 仍然只在设置页那个入口上报（`SettingsScreen.kt:427`），从底栏「⋯」直接进关于页的路径不计入——所以它现在**只覆盖部分进入**，跨 0.23.0 的下跌可能纯粹是入口分流，不是兴趣下降。

补两行 `trackEvent` 即可消除（底栏菜单的 settings / about 各一条）——已于 2026-08-04（commit `e08fc26`）补上 `home_open_settings` / `home_open_about`，盲区自那之后消失，但 0.23.0 期间的空档仍在。（1.1.0 起底栏「⋯」菜单删除，这两个事件的口径再次变化，见「1.1.0 埋点断点」。）

## chat 入口漏斗：补齐分母（2026-08-05，尚未发版）

**补齐前**：chat 只有「用了多少」（`chat_send` / `detail_summary_generate` / `research_start`），**没有任何入口曝光或点击事件**——README 页浏览量、AI FAB 菜单展开全是盲的。后果是一个入口冷下来，无法区分「需求不成立」和「路径太深没人看见」，容易把曝光问题误读成需求问题而砍掉功能。

新增三个事件：

| 事件 | 触发点 | 属性 |
|---|---|---|
| `readme_view` | README 详情页每次进入（记在 `ReadmeViewModel.init`，VM 随页面实例创建、旋转复用，天然不重复） | `source`：目前恒为 `github` |
| `readme_ai_menu_open` | README 页 AI FAB 菜单展开（`ReadmeScreen`） | `detail_summary_available`：README 是否 ≥1500 字，即菜单里有没有「一键解读」项 |
| `chat_entry_click` | 所有进入 chat 的点击 | `from`：`home_tab`（1.1.0 起改为 `home_fab`，见下文）/ `readme_chat` / `readme_detail_summary` / `readme_deep_research` |

可算的转化率：

- **条目入口发现率** = `readme_ai_menu_open` / `readme_view`——三个 chat 入口都藏在 FAB 菜单里，不展开就看不见，这一步是「路径深不深」的直接度量；
- **条目入口转化率** = `chat_entry_click`(from=readme_*) / `readme_ai_menu_open`。

口径注意：

- `chat_entry_click`(from=home_tab) 与既有的 `tab_switch`(tab=chat) **同一次点击报两条**，刻意保留：前者是 chat 入口漏斗，后者是底栏行为分析，分开看板各取所需，**不要相加**。（1.1.0 起双报消失：`tab_switch(chat)` 停产，底栏入口只剩 `chat_entry_click`(from=home_fab) 一条。）
- `readme_ai_menu_open` 每次展开都算（类广告 impression），同一次浏览里反复开合会多计。要按人看时用独立 `install_id` 计数。
- **仍缺的一个分母**：chat 页内「一键详细解读」chip 的曝光没有埋点（评估后决定暂不加），所以 `detail_summary_generate` 只有分子，**解读的点击转化率算不出**。能算的只是「从 README 菜单直接点进解读入口」那条路径（`chat_entry_click`(from=readme_detail_summary)），不含进了 chat 之后才点 chip 的那部分。

> 背景：2026-08-05 评估「条目入口是否鸡肋」时发现，全时段条目会话 318 条消息 / 153 人（其中 96 人只用条目入口、从没用过通用入口），而一键解读只有 23 个 repo、深度调研 3 次。绝对量小但分母未知，无法判断是需求问题还是曝光问题——这批埋点就是为回答该问题补的，建议积累 4 周后再做取舍决策。同期还发现 `usage_events` 里 detail_summary 自 7-30 起零成功（`upstream_region_blocked`），排查前不要把 8 月的低使用量当需求信号。

## 1.1.0 埋点断点：底栏 Chat FAB 改版（2026-08-09 发布）

底栏「⋯」溢出菜单删除，AI 对话从胶囊里的伪 tab 升级为独立 FAB（commit `4717ed7`）。四个事件受影响：

| 事件 | 1.1.0 起的变化 |
|---|---|
| `chat_entry_click` | `from=home_tab` 停产，改报 **`from=home_fab`**。看「底栏进 chat」的曲线跨 1.1.0 要把两个值接起来；改用新值而非沿用旧值，正是为了能对比改版前后入口点击量的变化 |
| `tab_switch` | `tab=chat` 停产（Chat 不再是底栏 tab）。与 `chat_entry_click` 的双报随之消失，底栏 chat 点击只剩漏斗事件一条 |
| `home_open_settings` | `entry=more` 停产，只剩 `entry=topbar`（顶栏齿轮成为首页唯一设置入口）。看总量不受影响，按 entry 分组时 more 的归零是入口删除，不是行为变化 |
| `home_open_about` | 整体停产（底栏的关于入口删除）。关于页唯一入口回到设置页内，`settings_about`（`SettingsScreen.kt`）自此**重新覆盖全部进入**——0.23.0 节里「只覆盖部分进入」的告警对 ≥1.1.0 不再成立 |

## 沉浸式浏览：新增 `settings_immersive_toggle`（2026-08-10 实现，尚未发版）

设置 › 个性化「沉浸式浏览」开关的切换事件，属性 `enabled`（"true"/"false"）。默认关，
事件量 = 主动改动开关的人数上界。滚动中的收起/恢复**不打点**（高频无价值）；「开了的人
是否在用」暂无直接口径，若需要再评估补一条低频首触发事件。#86 时代拟用的
`settings_hide_bottom_bar_on_scroll` 从未发出，看板上不会有该名字。

## 首页重构：`tab_double_tap_refresh` 停产（2026-08-10 实现，尚未发版）

双击底栏 tab 触发刷新的功能（#38）随首页重构整体移除（产品决策，各页自带下拉刷新已覆盖），`tab_double_tap_refresh` 事件随之**整体停产**。看板上该事件归零是功能下线，不是采集回归。

顺带修正一个历史口径瑕疵：停产前的实现里，双击「我的」并不执行刷新但照样上报（`tab=me` 的事件全部是空动作），拿旧数据分析「双击刷新使用率」时应剔除 `tab=me`。

同版本起 `tab_switch` 口径不变仍只记底栏点击，但**触发切 tab 的路径多了一条不上报的**：系统返回键在非 Home tab 上先降级回 Home（新行为），与既有的通知深链切 tab 一样不记 `tab_switch`。按 `tab=home` 统计「主动回首页」时注意口径仍是「底栏点击」，实际回首页的总次数自此略高于事件数。

## 8 月发版埋点实测核对（2026-08-09，数据截至当日上午）

用 8 月导出 CSV 对上述断点逐条验证，**全部兑现**，同时排掉几个「看似异常实则正常」：

- **1.1.0 四断点全部命中**：`chat_entry_click` 干净切到 `from=home_fab`（旧值归零）；`tab_switch(chat)` 停产（1.0.0 尚有 24 次 → 1.1.0 为 0）；`home_open_settings` 只剩 `entry=topbar`；`home_open_about` 归零。
- **0.23.0 新增的 `digest_*`（HN 解读）上线即健康**：`digest_open` 274 次 / 105 台设备，不集中于个别设备。
- ⚠️ **chat 曲线被单设备重度用户扭曲**：0.22.0 的 528 次 `chat_send` 里 70% 来自一台设备；`chat_image_add` 各版本 94~98% 集中于同一台。0.23.0 的「暴跌」只是该用户行为变化。**看 chat 用量必须按 `install_id` 去重，不能看事件总数**。
- **`settings_app_icon` 零上报是正常的**：动态图标（#90，`dbab4c9`）在 1.1.0 tag 之后才合入 main，尚未发版。
- **`daily_picks_notification_shown` 按版本分组骤降是构成效应**：新版本用户以未开通知的新装为主。按天看每日稳定 13~21 台设备收到，无采集回归。
- 代码中有而数据里从未出现的事件仅剩异常路径（`force_update_click` / `pro_refresh_failed`）与低频入口（`settings_donate_github`），均属预期。

## 每日通知的准点性与埋点丢失（2026-08-09，7~8 月导出数据实算）

排查「通知只有打开应用才弹」（小米主力机个案）是否普遍时的结论。两层发现，一层是产品问题，一层是口径问题。

### 通知不准点是普遍现象，不是小米独有

- 收到过 `daily_picks_notification_shown` 的 55 台设备中，样本 ≥2 次且时区可估（按 `country_code` 粗配）的 32 台里，**只有 1 台基本准点**（DE，92% 落在本地 9:20~10:00）；22 台从未准点过。
- CN 设备的 shown 按北京时间看**散布全天**（9~14 时仅约四成，21 时反而是峰值之一，甚至有凌晨 0~4 时的——RARE 桶任务被推迟到充电空闲维护窗才放行的典型特征）。
- 收到过通知的设备在其首末 shown 跨度内，**实收天数中位数只有 50%**，最低的只有 11~14%。
- 89% 的 shown 前 10 分钟内有同设备前台活动（受下述埋点丢失影响该值偏高，但方向明确）：大量通知是**用户打开 app 才把被配额卡住的 worker 带起来**弹出的——与小米机上的现象同机理，各厂商激进分桶下都会发生。
- 另有 7/78 台点过开启开关（终态为开）、之后仍活跃 ≥2 天却 0 次 shown，横跨 CN/US/IN/ID、play/fdroid/r2/github 各渠道——疑似权限申请被拒或排期从未获得执行机会，埋点侧不可见（worker 权限失效时静默 finishDay，无事件）。

### ⚠️ 口径坑：后台 worker 的埋点上报系统性丢失

125 条 `daily_picks_notification_open`（点通知进 app，前台上报、可靠）里 **54 条（43%）在此前 24h 内找不到配对的 shown**——通知实际弹了（否则无从点击），但后台进程在 Aptabase 批量上传前被杀，shown 事件丢失。（少量或为 recents 重投 intent 的 open 重放，`removeExtra` 只防配置变更不防最近任务重建，但不足以解释四成。）

后果：
- **shown 的事件量与设备数都是下限**，越是「后台准时弹出」的健康样本丢得越多；上一节「每日稳定 13~21 台收到」应读作 ≥13~21 台，准点率实际比测得的高、但高多少无法从现有数据判断。
- 用 shown 评估通知功能的触达/准点前，需先在 worker 上报后强制 flush（或改用可靠上报通道），否则数据不可用于精细分析。
- `open`/`shown` 比值不能当点击率用（分母残缺 + 分子少量重放）。

## 通知迁移 AlarmManager 后的新埋点口径（2026-08-09 实现，尚未发版）

上两节的问题在闹钟迁移（feat/daily-picks-alarm 分支）里一并修掉。发版后按新口径解读：

| 事件 | 变化 |
|---|---|
| `daily_picks_notification_shown` | 新增属性：`trigger`（exact=精确闹钟 / inexact=降级档）、`attempt`（0~4，第几次尝试）、`delay_min`（实际弹出距计划 9:30 的分钟数，客户端自算）。**准点率从此直接看 `delay_min ≤ 10` 占比，不再需要按 country_code 猜时区**；迁移前基线约 12% |
| `daily_picks_notification_skipped` | 新增，终局未弹时上报。`reason=permission_revoked`（开关开着但系统通知权限被收回，此前静默）/ `gave_up`（5 次重试烧完，服务端当天没出新内容） |
| `daily_picks_notification_open` | 修掉重放：通知 intent 携带当天 date，按日去重。**跨版本对比 open 量时注意新版会低于旧版**，降幅即旧口径的重放污染 |

配套机制与对账等式：

- 终局事件上报后 receiver 留 2 秒上传窗口再收尾（Aptabase 0.0.8 无本地队列、每条即发 HTTP），后台丢失应大幅收敛；
- 按天对账：`shown + skipped ≈ 开着开关且当日闹钟响过的设备数`，残差即上报丢失率，可当埋点健康度指标；
- `open ≤ 当日 shown` 恒成立，破了说明又有重放；
- 按 `trigger` 分组可回答「不精确档实际差多少」（Android 12/13 自动精确、14+ 新装不精确；app 内无权限引导入口，评估后删除），为将来是否值得加回引导入口提供数据。

## ⚠️ 1.2.0 起 `app_started` 被后台唤醒污染（2026-08-18 定位，2026-08-18 修 receiver）

**症状**：Aptabase 看板 "Avg. Duration" 08-16 起显示 0s。该指标名叫 Avg 实为**中位数**（`median(max-min)`，按 `(user_id, session_id)` 分组，见 aptabase 源码 `etc/clickhouse/queries/key_metrics__v2.liquid`），单事件 session 的时长记 0，这类 session 一旦过半，中位数就落到 0。

**根因**：`app_started` 在 `TrendingApplication.onCreate` **无条件上报**，只要进程被创建就发——包括没有任何界面的后台唤醒。1.2.0 随 AlarmManager 迁移新增的静态 receiver 挂了 `BOOT_COMPLETED` / `TIME_SET` / `TIMEZONE_CHANGED` 三条系统广播，**由系统侧 filter 匹配、与通知开关无关**，于是全体用户的进程被反复拉起，每次留下一个只含 `app_started` 的空 session。

模拟器实测（Android 16，断网无污染）：`am kill` 后切换系统时区，logcat 出现 `am_proc_start: [...,broadcast,{.../DailyPicksAlarmReceiver}]` 紧跟 Aptabase 上报尝试，而该机通知开关是关的。

**量化**（08-05~12 旧版 vs 08-15~17 用 1.2.0 的同一批 193 台设备）：

| | 单事件 session 占比 | 含 UI 事件的 session |
|---|---|---|
| 旧版 | 24% | 63% |
| 1.2.0 | **63%** | 31% |

非孤立 session 的内部构成前后几乎不变——**真实使用行为没有退化**，纯粹是多出一批空 session。受影响 378 台里只有 22 台有过 `daily_picks_*` 事件，坐实唤醒源与通知功能无关。

**分析时的修正口径**（1.2.0 ~ 修复版本之间的数据长期适用）：

- 算 session 时长 / 参与度、日活、留存，一律**先剔除单事件 session**（一个 `session_id` 只对应一条事件）。判据取「单事件」而非「只含 `app_started`」，是为了连带盖住后台上报的 `daily_picks_notification_shown` / `skipped`——那两个必须在后台发、不该消除，但同样各自造一个空 session（量级 ~20/天）。
- ⚠️ **这条剔除规则会误杀一小撮真实使用，接受它**：`onStop` 里 `durationSeconds > 0` 的闸门让**停留不足 1 秒的前台会话发不出 `app_session`**，于是一次真实启动也只剩一条 `app_started`；进程被系统杀在 `onStop` 之前、且这次前台期间用户没触发任何交互事件时，同样如此（中途点过东西的不是单事件 session，不受影响）。实测 `duration=1s` 有 257 条（占 `app_session` 的 3.28%），分布在极短端没有塌陷，据此外推被闸掉的 <1s 约每天十几条。落到日活上还要求该设备当天**唯一**的活动就是这次启动，实际影响估计 <1%——相对不剔就有的 55% 虚高，这个代价划算。**这段区间内没有更好的办法**：`app_started` 本身分不清前台后台，没有可靠的前台标记可用。
- 剔除后中位停留 08-08~08-16 稳定在 **70~95s**，全程无恶化。
- **Sessions 数虚高约一倍**，不能直接跨 1.2.0 对比。
- **日活虚高，08-16 已达 55%**（看板 541 → 真实 246；08-01~08-12 的 11~19% 是旧版就有的基线噪声，1.2.0 的增量是 08-13 起抬到 55% 那一段）。整段数据里有 90 台设备只有 `app_started`。
- 连带失效的指标：**「装机 ≥7 天的日活」**（老设备被唤醒的概率比新装还大，08-13 之后这条曲线要按剔除口径重算）；**留存被两头污染且方向相反**——分子端老 cohort 没打开也算回访、分母端"装完即走"的设备被唤醒留在活跃盘里。08-09 那份留存基线本身取自旧版数据、未受影响，但 08-13 之后新算的 cohort 不能直接与它对比。

## ⚠️ `app_started` 改到「首次进入前台」上报（2026-08-18 实现，尚未发版）

上一节的根因修复：上报点从 `TrendingApplication.onCreate`（进程创建即报）挪到
`ProcessLifecycleOwner` 的 `onStart` 首次触发，进程内只报一次。语义从「进程创建次数」
变为「前台启动次数」——对真实用户两者等价，差异只在没有界面的后台唤醒场景。

跨该版本解读时注意两个断点：

- **`app_started` 事件量会显著下降**，可以用来验证修复效果（预期 `app_session / app_started` 回到 1.2.0 之前的 **1.4~1.5** 区间）。但**降幅不等于后台唤醒量**，原因见下一条。
- **同时修掉一处反向漏报**：唤醒后的进程会以 cached 状态留存一段时间，用户在这个窗口里打开 app 时 `onCreate` 不再执行，旧写法整次启动都不上报。修复后这些启动开始计入，与被砍掉的唤醒量方向相反，**两者在数据里无法分离**——所以降幅只能当方向性指标，不能拿去精确估计唤醒量。

发版铺开后看板日活会从 500 多掉回 250 上下、Sessions 腰斩，**那是回归真值，不是掉量**。

### ⚠️ 剔除判据随之收窄，别沿用上一节的

上一节那条「剔除所有单事件 session」是**为污染区间定制的**，因为那时 `app_started` 分不清前后台。修复后 `app_started` 只在前台发，判据必须跟着收窄：

| 数据区间 | 剔除判据 |
|---|---|
| 1.2.0 ~ 修复版本 | 所有单事件 session（含误杀，见上一节） |
| 修复版本之后 | **只剔「仅含后台事件」的 session**，即整个 session 只有 `daily_picks_notification_shown` / `skipped` |

修复后若继续一刀切，会把「只含一条 `app_started`」的 session 全扔掉——而它们此时已经是**真实的前台短启动**（停留不足 1 秒、`app_session` 被 `durationSeconds > 0` 闸掉），每天白扔十几条。

> 为什么不能"保留 onCreate 上报 + 加 `foreground` 属性靠看板过滤"：Aptabase 的 session 由事件构成，事件发出 session 即成立；且看板首屏那四个指标走 `key_metrics` 查询，只支持 country / os / version / event_name 维度过滤，**不认自定义属性**。打了标日活照样虚高、时长照样 0s。

## 移除系统广播重排 + 新增 `daily_picks_alarm_relinked`（2026-08-18 实现，尚未发版）

上一节的 receiver 三条 `<action>` 连同 `RECEIVE_BOOT_COMPLETED` 权限一并删除（闹钟自身走显式 `PendingIntent`，不需要 intent-filter）。断链恢复从此**只剩** `reconcile()` 冷启动对账一条路径，代价由新事件量化：

| 属性 | 取值 |
|---|---|
| `reason` | `pi_missing`（PendingIntent 没了，force-stop/重启清空的典型形态）/ `stale`（有记录但过期超 6h 宽限，进程死在终局重排之前）/ `pi_missing_stale`（两者同时）/ `no_record`（开关开着却无 `next_trigger_at`） |
| `overdue_min` | 距记录触发时刻的分钟数，**可为负**（闹钟还没到点就没了＝重启清空）。`reason=no_record` 时不带此属性 |

解读要点：

- **这个事件是「决定要不要把 `BOOT_COMPLETED` 加回来」的依据**。`pi_missing` 的频率 × `overdue_min` 的分布 ≈ 重启断链造成的通知真空期。真空期短或罕见就维持现状；若普遍且长，再考虑加回（届时要连带处理组件启停与开关的双状态对账——`allowBackup=true` 且无 backup rules，换机恢复会持续制造脱节）。
- `reason=no_record` 在发版后会有**一次性尖峰**：Worker 时代升级上来的存量设备 prefs 里没有 `next_trigger_at`。之后应归零，不归零说明 `cancel` 与开关脱节，是 bug 信号。
- 分母是「开着通知开关的设备的冷启动次数」，不是全体 DAU，绝对量本来就小（8 月量级：开过通知的约 55~78 台）。

## 留存与新老用户基线（2026-08-09，5~8 月导出数据实算）

口径前提：`install_id` **2026-06-04 才上线**，此前（含 5 月整月）只有按天轮换的 `user_id`，设备级留存从 06-04 起算；「活跃」= 当天有任意埋点上报。5 月仅能看 DAU：日均 37 → 月末 19（F-Droid 06-22 上架前的小基数期）。

### 每日活跃的新老构成

- 老用户（非当日首见）占比在无新装潮的安静期（7 月下旬）达 **74~76%**；新装潮期间回落到 45~55% 是分母变大，不是流失。
- **最硬的健康指标是「装机≥7 天的日活」**：6 月底 8 台 → 8 月初 85 台，两个月阶梯式爬升、无回落。每波新装潮沉淀 5~10% 进成熟盘。
- 增长模式：**F-Droid 上架新版本 → 进「最近更新」曝光位 → 新装潮**（06-22 首上架、08-05~08 上架 0.22.0/0.23.0 各对应一波；08-05~08 四天新增 467 台 fdroid 设备）。

### 留存基线（周新增 cohort）

- 严格口径：D1 约 **15~21%**，D7 3~8%，D30 1~4%；周窗口口径：次周内回访（W1）**26~37%**，第 4 周（W4）约 12%。7 月各 cohort 无恶化趋势，最大 cohort（07-13，648 台）反而最好。
- 留下的用户是「每周打开几次」节奏而非日活型，**评估留存用周窗口比严格 Dn 公允**。
- 装完即走（仅活跃 1 天）占 59%，2~3 天再流失 24%——对工具类 App 属正常区间。

### ⚠️ 渠道留存差异极大，混渠道看总留存会失真

| 渠道 | D1 | W1 | W4 |
|---|---|---|---|
| r2（官网直下） | 19% | **45%** | **28%** |
| github | 20% | 40% | 21% |
| fdroid | 19% | 36% | 12% |
| play | **5%** | **11%** | **2%** |

Play 渠道几乎不留存（新装集中在 IN/NG/ID 的商店闲逛流量），**Play 的安装量基本是虚的**；官网/GitHub 直下用户意图最强。fdroid 是量与质的主力。任何「总留存下跌」先查是不是 Play/新装潮占比升高的构成效应。

## 登录体系换底座：漏斗事件重构（2026-08-17 实现，尚未发版）

登录实现整体替换（PR #99）后，登录相关埋点是**重写的一套**，不是在旧事件上加减。跨这个版本看任何登录曲线都要按下面切段。

### 当前全部事件

| 事件 | 属性 | 触发点 |
|---|---|---|
| `sign_in_start` | `source`, `method="sheet"` | 登录面板弹出（7 个入口共用） |
| `sign_in_start` | `source`, `method="github"` | 面板内点「使用 GitHub 继续」 |
| `sign_in_success` | `source`, `method`(`email`/`github`), `is_new` | 验证码通过 / OAuth 回跳成功 |
| `sign_in_error` | `source`, `method` | 验证码失败 / OAuth 回跳带 error |
| `sign_in_canceled` | `source`, `method="github"` | 用户放弃 GitHub 授权 |
| `sign_out` | — | 退出登录 |
| `account_link_start` | `source` | 点绑定入口 |
| `account_link_success` | — | 绑定成功 |
| `account_link_error` | `reason` | 绑定失败（回跳带 error，或发起阶段失败） |
| `account_link_canceled` | `source`, `method="github"` | 绑定流程中用户放弃授权 |

### ⚠️ `sign_in_canceled` 同名不同属性

事件名与 0.22.0 那套**完全相同**，属性却换了：旧的带 `cancel_kind`（quick/wait），新的带 `source` / `method`。看板不会报错，但**跨版本按 `cancel_kind` 分组会在新版本上全部落空**。取消总量可以跨版本比，取消类型不行。

### ⚠️ `auth_probe` 消失且无替代

可达性探测（带 `result` / `latency_bucket`）随旧实现一并删除。上文「登录漏斗」一节提到的老盲区——**断网被计成用户取消**——原本靠「probe 失败 × cancel_kind=wait」交叉验证，这个方法在新版本上做不了了。新版本里连通性失败会走 `sign_in_error`（邮箱路径给通用错误提示），但 GitHub 路径上"浏览器没打开/中途断了"仍然只会表现为 `sign_in_canceled`，与主动放弃无法区分。

### `sign_in_start` 每次登录会打两条

面板弹出打一条 `method="sheet"`，点 GitHub 再打一条 `method="github"`。**算转化率必须先按 `method` 分组**，否则分母虚高一倍。邮箱路径只有 `sheet` 那一条。

### 旧的 `account_link_success` 低估问题已消失

0.22.0 一节写的「`account_link_success` 是下界，因为依赖用户在 30 分钟对账窗口内切回 App」——那套 30 分钟窗口补偿已整体删除，改由常驻宿主在 OAuth 回跳时直接触发。**那条结论对新版本不再成立**，转化率可以当真值看。

唯一残留的低估来源变成了「回跳没能送达 App」（外部浏览器/系统层中断），与旧机制无关。


## 🚨 词汇整体换代：Aptabase → eventbase（2026-08-19 实现，尚未发版）

本文之前所有小节记的都是**旧词汇**下的断点。这一次不是改名或加属性，是**整套词汇推倒重来**：
约 70 个事件名收拢为 20 个（词汇表在 `~/eventbase/docs/telemetry-design.md` §12.9，那是唯一权威），
上报后端也从 Aptabase 换成自建的 eventbase。两侧数据**互不相通、不做任何兼容**——

- **旧事件名在新版本上一条也不会再出现**，看板按旧名画的曲线会在发版当天断到 0；
- 新数据不在 Aptabase 里，查新口径要走 eventbase 的取数端点（`/t/q`）；
- 跨这条线的对比只能在指标层做（如"日活 install 数"），事件层没有可比性。

### 口径变化里最容易读错的几条

| 旧 | 新 | 读数时注意 |
|---|---|---|
| `app_started` / `app_session` | `app_opened` / `app_backgrounded` | 会话口径**移进了 eventbase-kmp 库**，挂 ProcessLifecycleOwner。1.2.0 那次后台唤醒把日活推高 55% 的污染在库层就不成立了，新数据不需要再按那节的方法修正 |
| `item_click` | `content_opened` | 新增 `content_id`；`title` 截断从 100 改为 **60** 字符 |
| 21 个 `settings_*` | `setting_changed(key, value)` + `screen_viewed(screen)` | 「改了某个设置」与「进了某个页面」在旧词汇里混在同一批事件名里，现在分成两个事件。做设置项使用率要查 `setting_changed`，做页面到达率查 `screen_viewed` |
| `sign_in_start` ×2（sheet + github） | `auth_started` 仍是每次登录两条 | 上一节那条「算转化率必须先按 method 分组」**继续成立** |
| `chat_send` / `research_start` / `detail_summary_generate` | `ai_requested(kind)` | 三类 AI 请求合成一个事件，按 `kind` 拆 |
| `research_done` / `research_fail` / `detail_summary_cache_hit` | `ai_completed(kind, outcome, reason)` | **新增了 chat 与 detail_summary 的成功/失败终态**（旧版本只有 research 有终态），所以 `ai_completed` 的量会明显高于旧的三个事件之和，不是异常 |
| `daily_picks_notification_shown` / `_skipped` / `daily_picks_alarm_relinked` | `notification_delivery(step)` | 三合一，`step` 区分 |

### 页面浏览改为导航层自动产生（2026-08-20 实现，与本次换代同批发版）

换代时 `screen_viewed` 是 **18 个手写调用点**，多数写在**点击回调**里（记的是点击意图，导航被拦截也会计数）。
发版前改成由导航层自动产生：路由栈顶变化 + 首页 tab 变化两个源，页面自己不写埋点。
词汇尚无生产数据，**不构成断点**，但下面三条影响读数解释：

- **`from` 与 Aptabase 时代的入口值不可接续。** 旧 `chat_entry_click` 的 `from=home_fab` /
  `readme_detail_summary` 这类**控件级**值不再存在，新值是**上一个页面**（`home` / `picks` / `me` / `readme`）。
  上文「1.1.0 起把 `home_tab` 改成 `home_fab` 是为了对比改版前后」那条约束随词汇换代一并作废——
  两套后端本就互不相通。各页只有一个 chat 入口，页面级粒度没有实际损失。
- **浏览量含返回。** 返回上一页会产生一条 `screen_viewed`（与 GA / Firebase 的 `screen_view` 一致）。
  旧词汇的 `readme_view` / `paywall_view` / `favorite_list_view` 只记前进，**两者的绝对量不可比**。
- **首页三个 tab 首次进入页面口径。** `screen=home` / `picks` / `me` 与二级页在同一张表里，
  可以直接排页面浏览量榜。`tab_switched` 保留且不变——它带 `method` 维度，与 `screen_viewed` 不重复，
  但**两者不要相加**（同一次切 tab 会各报一条）。

同时从 `screen` 值域里摘掉了五个「不是页面」的值（换代时误当页面记的）：

| 摘掉的 screen 值 | 去处 |
|---|---|
| `changelog` / `check_update` / `summary_language` | 新事件 `settings_item_clicked(key)`，与 `setting_changed` 共用 key 词汇 |
| `donate` | 删除。赞助点击本就由 `upsell_clicked(target=sponsor)` 记，两处都报会让转化率分母翻倍 |
| `digest_unavailable` | 新事件 `digest_unavailable(source)`。它是 Digest 页的加载失败**状态**，分母是 `screen_viewed(screen=digest)` |

另外补上了 `screen=login`（登录浮层曝光，L2 核心指标第 7 条登录漏斗的分母，换代时漏了）。
事件总数 20 → 22。

### 就地下线的事件（新版本查不到，且没有替代）

- `chat_image_add`：加图张数已在 `ai_requested.image_count` 里，但**相册/拍照之分就此丢失**；
- 三个 `*_login_click`（配额卡、解读卡、加图弹窗的登录 CTA）：点了之后必然弹面板并打 `auth_started`，`source` 已区分入口，CTA 那一跳不再单记；
- `settings_donate_github`、`settings_summary_language_sponsor` 的点击语义：赞助页的打开统一由 `ProSponsor.openSponsorPage` 报 `upsell_clicked`，入口不再各报一条（语言支持请求的**内容**改由 `feedback_sent(kind=summary_language, value=<语言>)` 承载）；
- `favorite_list_view` 的 `count`：并入 `screen_viewed` 后不带收藏数了。

### 已知跟进项（本地 review 提出，判定为低频/边缘，未在换代时一并修）

按撞上的概率排序，都不影响主口径，但改埋点时别忘了它们存在：

1. **通知 receiver 的 `Eventbase.flush()` 耗时无上限**。旧实现是 `delay(2_000)`，有确定上界；`flush()` 会循环发到队列清空，单请求超时 20 秒。正常情况队列只有几条、一发就完，但队列积压时可能超过 `goAsync()` 的时限被系统掐掉。真撞上的表现是通知那批事件延到下次启动才上报，不会丢。
2. ~~**登录面板上旋转屏幕会多出一条 `auth_started`**~~ → **2026-08-22 已修**（1.4.0 首日读数暴露，见父仓 `eventbase-首发读数-2026-08-22.md`）。

   **「低频/边缘」这个判断是错的，代价在首日就付了**：触发条件不止旋转——**从自定义标签页回跳会重建 Activity**（实测 backStack 回落首页），那是每个 GitHub 登录用户的必经路径。生产上 12 条 `auth_started(method=sheet)` 全是成对的，`auth_finished` 也成对，登录完成率算出 **200%**（4 条 github started 对 8 条 finished）。

   两处一起修：`auth_started` 与 `startFlow()` 移到 `LoginSheetBus.request()`（发起即上报，与 composition 生命周期解耦）；OAuth 结果加 `OAuthResultGuard`，挡住重建期间新旧 composition 双订阅造成的重复消费。**判据是「同一次投递」而非「同一个 flow」**——同一条 flow 内用户可以真的取消两次，按 flow 去重会吞掉第二次（有回归测试锁定）。

   `screen_viewed(login)` 的重复**保留不改**：重建后用户确实重新看到了这个页面，与路由源「不做跨重建去重」的口径一致。

   教训：判定一个埋点缺陷是否「边缘」，要看**触发它的用户路径**，不是看代码分支有多窄。旋转确实少见，但重建不只由旋转引起。
3. **research 重试可能留下落单的 `ai_requested`**。`retryResearch` 在入口无条件上报，而 `launchResearchPolling` 遇到同一条消息的轮询仍 active 会直接 return。要撞上得在协程结束的瞬间点重试——所有设 error 的路径都会先 `finishResearch()` 摘掉 job，窗口极窄。
4. **`AccountLink` 的 `not_initialized` 分支拿到的是残留 flow_id**。该分支在 `startFlow()` 之前 return，`currentFlow()` 取到的是上一次登录/绑定留下的。生产上几乎不可达（`globalAuthManager` 初始化后恒为 `LoginbaseAuthManager`）。
5. **「管理订阅」被协程取消时不补 `subscription_action`**。事件记在 `try` 块内 `openUrl` 之后，取消时 `finally` 只复位点击态。

**连带的一个隐患**（不属于上面任何一条）：App 内**从未调用 `Eventbase.endFlow()`**，flow_id 会一直残留到下次被覆盖。当前所有 `auth_started` 要么自己 `startFlow()`、要么有意复用同一条，所以正常路径是对的；但将来谁给一个非 auth 事件传 `currentFlow()`，它会静默挂到几个月前那次登录的 flow 上。

### 新增能力

- **`flow_id` 串联**：登录与绑定的 `auth_started` → `auth_finished` 用落盘的 flow 串起来，GitHub 授权跳浏览器期间进程被杀也接得回同一条漏斗。上一节说的「回跳没能送达 App 造成的低估」现在能从"有 started 无 finished 且 flow 一致"这一形态里量出来。
- **`user_id`**：登录后事件带 identity id（`syncMe` 成功时关联），服务端据此建 install↔identity 映射。
- **离线队列**：事件落盘、批量上报、7 天自清。通知 receiver 那条「留 2 秒上传窗口」的补丁随之删除——改成显式 flush，队列已落盘不再需要拿时间换送达率。

## 招聘页筛选维度换代（2026-08-28 实现，尚未发版）

招聘页原有三个筛选维度（`region_scope` / `remote_kind` / `employment`），改版后只剩两个：
新增的 `role_category`（职能）与保留的 `remote_kind`。`region_scope` 与 `employment` **停产**——
它们退出的是筛选，事实仍在卡片与详情里呈现。

跨版本看曲线要按发版日切段：旧版本仍在报 `region_scope` / `employment`，新版本永远不会再报，
把两段拼起来看会得出「筛选使用量断崖下跌」的假象。

**`role_category` 是多值维度**：一条多职能的招聘帖会命中多个取值，所以

- 按 `value` 分组的**人数与次数不可跨取值相加**（同一个人点两个职能会被算两次）；
- 服务端 facets 里该维各项之和大于当期岗位总数，这是正确行为，不是重复计数 bug。

## ⚠️ iOS 的 GitHub 登录取消率天然虚高，读数必须按 `platform` 分开（2026-09-03 实现，尚未发版）

iOS 的 GitHub 授权由 `ASWebAuthenticationSession` 承载（loginbase-kt 0.3.0 的 `:browser` iOS 实现）。
它在打开授权页**之前**必弹一个系统确认框：「"TrendingAI"想要使用"trendingai.cn"登录」，只有「取消」「继续」
两个按钮，App 无法关闭或定制。用户在这一步点取消，系统回 `ASWebAuthenticationSessionErrorCodeCanceledLogin`，
库映射为 `OAuthOutcome.Cancelled`，App 记 `auth_finished(outcome=canceled, method=github)`——
与 Android 用户在 GitHub 授权页上主动放弃记的是**同一个事件、同一个取值**。

Android 的 Custom Tab 没有这层系统框，`canceled` 只来自用户看到 GitHub 页面后的放弃。所以：

- **`auth_finished(method=github)` 的 `canceled` 占比不能跨平台合并**，混算会把 iOS 那层「还没看到 GitHub 页就退出」的系统框取消摊进 Android 的分母，两边都失真。看板按 `platform` 分组，iOS 单独一条基线。
- iOS 的取消里**分不出「系统框取消」与「授权页取消」**：两者到 App 都是同一个错误码，埋点没有也无法加维度区分。iOS 的「主动放弃 GitHub 授权」真值不可得，只有上界。
- `account_link_canceled(method=github)` 是同一机制，同样按平台分。
- 首次登录与再次登录都弹这个框（它不随授权记忆消失），所以新老用户在 iOS 上的取消率没有 Android 那种「老用户直接过」的差异，别拿 Android 的新老对比套 iOS。

反过来的一条：iOS 用户一旦通过系统框，GitHub 授权页在共享 cookie 的会话里多半直接回跳，
`auth_started → auth_finished(success)` 的耗时会明显短于 Android。比较登录时长也要分平台。

## 外观设置库化（appsettings-kmp，2026-10-14 起）

外观状态与设置页搬到 appsettings-kmp，埋点由 `ui/theme/AppSettingsEvents.kt` 从库事件映射，口径有三处变化：

- `setting_changed(key=seed_color)` 新增取值 `system`（壁纸取色，Android 12+ 才有入口）；预设 id、`custom` 不变。
- `setting_changed(key=app_icon)` 从「点击即报」改为「切换成功后报」，失败不计。之前点击与落定几乎同义，曲线不会有可见断点。
- 外观存储换成库的 JSON key、不读旧 key：升级到该版本的老用户主题重置一次为默认，`theme` / `seed_color` 的分布在该版本首启后会出现一次向默认值的回摆，不是用户行为。

## ⚠️ `app_version` 在 1.9.3 及以前按发送批次打，升级当天会出现混合行（2026-10-15 修库，随 eventbase-kmp 0.5.0 的下个版本发出）

eventbase-kmp ≤ 0.4.1 把 `config.appVersion` 写在批次级 `sys.version`，而队列落盘跨进程：升级前积压未发出的事件会在新版本进程里发出去，落库 `app_version` 是**发送时**的版本，不是事件发生时的。表现是同一 install 首次出现新 `app_version` 的那一天，有个位数几条「新 `app_version` + 旧上下文」的行。

TinyUI 的全局属性 `tinyui_version` 最容易撞上：1.9.2 / 1.9.3（宿主版本 7）上有十几台设备「跑着」宿主 6 的页面包，逐台核对全是升级当天的积压事件，不是启动选择漏删旧包。读法：

- 按 `tinyui_version` 评估「启动选择 / 旧包清理 / 采用率」时，剔除该 install 首次出现该 `app_version` 的那一天，或按该 install 当天**最后一条**带 `tinyui_version` 的事件判定；
- `app_version` 低于 1.9.x 的数据同理，任何「新版本上出现只有旧版本才会发的事件 / 取值」先怀疑是这条。

0.5.0 起库在入队时定格 `app_version` 并按版本分批（与 `session` / `user` 同一原则），修复后的版本不再有这种行。库升级那次启动会丢掉升级前落盘未发出的事件（有界：≤500 条、7 天自清），升级当天的事件量会有一次性小幅缺口。


## ⚠️ fdroid 渠道的 `tinyui_update_checked` 以 skipped 为主，`tinyui_version` 自成一套（2026-11-29，1.11.0 起）

1.11.0 起 TinyUI 内置包由构建解析：GitHub / R2 / Play 的包自带线上那一版，F-Droid 的包由 F-Droid 构建机从源码快照现编。现编的包生成时间是 F-Droid 构建的那一刻，晚于线上版本，于是在看板上有两处与其他渠道不同。原理与时间线见 `docs/fdroid-tinyui-build.md` §10.5，这里只写读法。

**`tinyui_update_checked`**

- fdroid 渠道：每次冷启动一条 `outcome=SKIPPED`、`reason=OLDER_THAN_EMBEDDED`，直到我们下一次发布页面。**不是异常**，页面内容与线上相同，只是时间戳更晚。
- 其他渠道：稳定状态下没有这个事件——「已是最新」不上报（`TinyUIUpdates.report` 里 `UpToDate` 不产生事件）。所以 TinyUI 专题里 fdroid 的事件量会显著高于它的设备占比。
- 读法：这个专题一律**按渠道分开看**。`reason=OLDER_THAN_EMBEDDED` 出现在 fdroid 上忽略；出现在其他渠道才是信号，说明线上指针指向了比安装包还旧的版本（发版顺序或晋级出了问题）。统计「更新检查失败率」「跳过率」时先剔掉 fdroid 的这一类，否则分母被它撑大。

**`tinyui_version`**

- 其他渠道是线上的版本号，形如 `20261129T124701Z-4e745673105f`，后缀是页面仓的 commit。
- fdroid 渠道是 `<F-Droid 构建时刻>-<本仓 commit 短 sha>`，后缀是 TrendingAI 的 commit，每个 App 版本一个值，与线上版本号对不上。
- 读法：不能跨渠道按 `tinyui_version` 对齐或算采用率。fdroid 装上热下发的新版本之后，它的 `tinyui_version` 才会变成线上的版本号、与其他渠道一致。


## 订阅页向未登录用户开放：付费漏斗分母变大（2026-10-20 实现，随 1.9.3 的下个版本发出）

「我」页套餐卡底部的「升级到 Pro」行从「已登录且非 Pro」放宽到「非 Pro」，未登录用户第一次能进订阅页；页面侧早已支持（价格与文案接口公开，CTA 变「登录后订阅」，点击拉起登录浮层，登录后原地切回「订阅」）。口径变化：

- `screen_viewed(screen=paywall)` 是付费漏斗（词汇表指标 8：paywall_view → plan_selected → checkout_opened → completed）的分母，该版本起含匿名浏览，**转化率曲线在此断一截**；跨版本比较按登录态切段，判据用 `user_id` 是否为空（它只有登录用户才有）。
- `upsell_clicked(target=pro, source=profile_plan_card)` 沿用同一个 source，入口没变只是放宽了条件；要区分登录态同样用 `user_id`，不新造 source。
- 订阅页内「登录后订阅」拉起的登录浮层会报 `screen_viewed(screen=login)`，`from=paywall` 是新出现的来源值，登录漏斗按 `from` 分桶时会多一桶。

## 语言申请不再进订阅页：`settings_language` 停发（2026-12-28 实现，随 1.13.0 的下个版本发出）

设置页「没有你的语言？」弹窗的按钮从「升级 Pro」改为「提交」，提交后留在设置页，不再打开订阅页。**iOS 1.14.0 构建 4.1 打包早于此改动，不含**，仍是旧弹窗、仍会上报。口径变化：

- `upsell_clicked(target=pro, source=settings_language)` 停发，跨版本对比 `upsell_clicked` 总量与 `screen_viewed(screen=paywall)` 时先剔除这一路。
- 申请本身仍由 `feedback_sent(kind=summary_language)` 记录；按钮文案变了，申请量不与旧版比。
