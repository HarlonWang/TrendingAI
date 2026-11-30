# F-Droid 构建 TinyUI 内置包：方案说明

> **2026-11-29 更新**：内置包改由 Gradle 插件在构建时解析、不再入库，§3–§6 描述的「入库 `.jsb` + 配方 `rm` + `build.sh` 重编」已被 §10 取代。§1、§2 的背景与 §7 的风险仍然成立，§3–§6 留作历史。

起草于 2026-10-10，起因是 issue #153。状态：**已完成**。1.9.3 随这套改动发布，配方于 2026-10-11 由 fdroiddata !52104 合入（取代 bot 的 !50109），issue #153 已关闭（进度见 §8）。

## 1. 背景

TrendingAI 的订阅页和数据来源页是 TinyUI 页面，以 QuickJS 字节码（`.jsb`）的形式作为内置包随 App 打包，路径是 `shared/src/commonMain/composeResources/files/tinyui/<pkg>/`。内置包由 `release-smoke.sh` 通过 `tinyui pull` 从线上 production 拉取后提交进仓库。

F-Droid 的扫描器拦下了这些字节码（当时还是 `.bin`，issue #153）。审核员不接受直接使用提交进仓库的编译产物，要求在构建时从源码生成。bot 生成的 1.9.1 构建条目（fdroiddata !50109）只是 `rm` 掉了文件，这样订阅页会加载失败。

## 2. 目标与边界

**目标**
- F-Droid 构建时，从公开源码重新生成全部页面字节码，仓库里提交的 `.jsb` 不进入 F-Droid 的 APK。
- F-Droid 版和其他渠道的页面字节逐字节一致，由校验机制保证。
- 新增或删除页面、日常发版，都不需要修改 fdroiddata，bot 自动更新恢复正常。
- 和 F-Droid 相关的东西集中放在 fdroid 渠道目录 `androidApp/src/fdroid/`。

**不在范围内**
- github、r2、play、iOS 的构建和产物：保持不变，继续使用仓库里提交的 `.jsb`。
- 热下发机制：fdroid 渠道暂不调整，风险见 §7。
- tinyui、quickjs-kmp、trendingai-tinyui 三个上游仓库：都不需要改动。
- `fastlane/metadata/`：F-Droid 约定从仓库根目录读取，保持原位。

## 3. 核心思路

1. **仓库里继续提交 `.jsb`。** 其他渠道照常使用，构建链路不变。
2. **F-Droid 构建时删掉重编。** 配方 `rm` 掉每个包的 `pages/` 目录，再由 fdroid 目录下的脚本，从随仓库提交的页面源码快照重新生成。这是 fdroiddata 处理「上游提交了预编译产物」的标准做法。
3. **以线上 manifest 为唯一依据。** 内置包的 `manifest.json` 是线上原件，记录了页面源码 commit（`version` 字段的后缀）、页面列表（`files`）和每页的 sha256（`hashes`）。脚本据此确定生成哪些页面，并逐页校验，任何地方都不写死文件名。
4. **构建工具链和线上发布完全相同。** 线上页面由页面仓库的 CI（`staging.yml`）在 `ubuntu-latest` 上执行 `pnpm install --frozen-lockfile` + `tinyui build` 产出。F-Droid 走同一条命令、同一份 lockfile，qjsc-kmp、esbuild、oxc-parser 都来自 npm 的同一版本。

**已验证**（2026-10-10，macOS arm64）：把页面源码切到 commit `fe4ec117` 后构建，两个页面的 `.jsb` 和两份 i18n 文件都和仓库当前提交的版本逐字节一致。编译器分别试了 npm 的预编译版和从源码编的 quickjs-kmp 0.1.2（`294538d3`），结果相同。

**F-Droid CI 实测**（2026-10-11，fork 上的 fdroiddata 探测分支，镜像 `fdroidserver:buildserver-trixie`、amd64 runner）：配方 `rm` 掉 `pages/` 后在 `build:` 里从页面源码重编，两页 sha256 与 manifest 一致，`assembleFdroidRelease` 成功，`check apk` 通过；产物装到模拟器，日志显示 `source=EMBEDDED`，订阅页与数据来源页渲染、交互正常。本地构建出的 `manifest.json` 只在 `createdAt`、`version` 时间戳和缺少 `hostVersion` 上与线上原件不同，所以只替换 `.jsb`、不替换 manifest。

为什么不能用本地构建的 manifest：
- 它的 `createdAt` 和 `version` 是构建时刻，每次构建都不同，APK 不可复现。
- 它缺少 `hostVersion`，发版检查不过。
- 它的 `createdAt` 会比线上同一版本更新，热下发会判定「内置更新，跳过」，导致这个版本的热更新全部失效（tinyui `docs/updates.md` §4.3）。

## 4. 仓库改动（TrendingAI）

### 4.1 目录

```
androidApp/src/fdroid/
├── kotlin/…                       （已有）
└── tinyui/
    ├── README.md                  作用、流程、「source/ 自动生成，勿手改」、新增包时的配方提醒
    ├── sync.sh                    发版时调用：按各包 manifest 的 commit 刷新 source/
    ├── build.sh                   F-Droid 和发版守护调用：从 source/ 生成各包页面、校验、写回
    └── source/
        └── <pkg>/                 每个包一份页面仓库快照（目前只有 trendingai）
            └── SOURCE             来源仓库 URL 和完整 commit
```

AGP 会忽略 flavor 目录里不认识的子目录，这个目录对 Android 构建没有任何影响。

### 4.2 `sync.sh`（发版时调用）

对 `shared/.../files/tinyui/` 下每个含 `manifest.json` 的包：
1. 从 manifest 的 `version` 字段取出 commit 后缀。
2. 下载页面仓库在这个 commit 的 GitHub tarball，取完整文件导出，CI 目录 `.github/` 除外。
3. 用导出的文件覆盖 `source/<pkg>/`，并写入 `SOURCE`，记录仓库 URL 和完整 commit。

快照是页面仓库的完整导出，新增页面的源码会自动带进来。

### 4.3 `build.sh`（F-Droid 构建和发版守护时调用）

对每个包：
1. **来源校验**：`source/<pkg>/SOURCE` 里的 commit 必须等于 manifest `version` 的后缀。
2. **删除检查**：在 F-Droid 模式下，`pages/` 必须已经被删除。没删说明配方漏了这个包的 `rm`，直接报错。
3. **构建**：把快照复制到临时目录，执行 `pnpm install --frozen-lockfile` 和 `tinyui build`。pnpm 版本取快照 `package.json` 的 `packageManager`，经 `npx` 调用，配方里不写死。编译器默认用 npm 的 qjsc-kmp；设置了 `TINYUI_QJSC` 时用它指定的那份，这是留给 §7 预案 A 的接口。
4. **逐页校验**：
   - manifest `files` 里列出的每一页，都必须生成出来，且 sha256 等于 `hashes` 里的值；
   - 生成结果里出现 manifest 没有的页面，同样算失败。
5. **写回**：把 `.jsb` 写进 `shared/.../files/tinyui/<pkg>/pages/`。manifest 和 i18n 不动。

上述任何一步失败，脚本都以非零状态退出，构建随之失败，不可能打出和线上不同的页面。

另外支持 `--out <dir>` 参数，把产物写到临时目录而不写回仓库，也跳过第 2 步的删除检查，供发版守护使用。

### 4.4 `release-smoke.sh`（新增两行调用）

在现有的 `tinyui pull` 之后：
1. 调用 `sync.sh`，刷新快照，和 manifest、`.jsb` 放在同一个 commit 里提交。
2. 调用 `build.sh --out <临时目录>`，确认 F-Droid 那条生成路径可用、哈希一致。失败就和其他冒烟检查一样，禁止发版。

除此之外，fdroid 目录之外没有其他改动，CI 配置也不用改。

## 5. F-Droid 配方（fdroiddata）

```yaml
  - versionName: x.y.z
    versionCode: …
    commit: …
    subdir: androidApp
    sudo:
      - apt-get update
      - apt-get install -y nodejs npm
    gradle:
      - fdroid
    rm:
      - shared/src/commonMain/composeResources/files/tinyui/trendingai/pages
    prebuild: sed -i -e '/foojay/d' ../settings.gradle.kts
    build: src/fdroid/tinyui/build.sh
```

- 新条目要同时把 `CurrentVersion` / `CurrentVersionCode` 改到本版，否则 CI 的 `checkupdates` 失败；超长的 `build:` 行要按 `fdroid rewritemeta` 的格式折行（探测时这两项都报过）。

- `rm` 删除整个 `pages/` 目录，不逐个列文件名，新增页面时不需要改。
- 生成步骤放在 `build:`，在扫描器之后执行。
- 不需要 srclib，不需要 cmake。qjsc-kmp 的版本由页面仓库的 lockfile 决定，和线上构建天然一致。
- Node 直接用 trixie 的 apt 包（实测 v20.19.2、npm 9.2.0）。页面仓库声明 `engines.node >=22`，pnpm 只报 `WARN Unsupported engine`，安装与构建不受影响。
- **提交配方的 MR 说明里主动列出**：构建时会从 npm 获取 esbuild、oxc-parser、qjsc-kmp 三个预编译工具，都是 MIT 许可。**只列工具，不提切换方式、也不主动表态可改为源码构建**：预案 A 未在 F-Droid CI 上实测，写进 MR 就成了未经验证的承诺；是否需要源码构建由审核员按政策提出，届时再按 §7 预案 A 实施并实测。

## 6. 迭代场景

| 变化 | TrendingAI | fdroiddata |
|---|---|---|
| 只改页面，不发 App | 无，页面照常经 staging、production 热下发 | 无 |
| 发 App 版本 | 照常跑 `release-smoke.sh`，快照自动同步 | 无，bot 自动生成构建条目 |
| 新增或删除页面 | 无，脚本以 manifest 为准 | 无 |
| 页面仓库升级 tinyui 或 quickjs-kmp | 无，快照里带着新的 lockfile | 无 |
| bump `hostVersion` 或换签名公钥 | 无，manifest 是线上原件 | 无 |
| 新增一个 TinyUI 包 | 无，脚本自动遍历 | **加**一行 `rm …/<新包>/pages`。漏加的话 `build.sh` 会报错 |
| 快照被手改，或没有同步 | 发版守护失败，禁止发版 | — |

## 7. 风险与预案

**风险**
1. **npm 上的预编译构建工具。** esbuild（Go 编写）、oxc-parser（Rust 编写）、qjsc-kmp（C 编写）都通过 npm 获取预编译二进制。F-Droid 收录政策允许的预编译来源只有 Debian 和几个 Maven 仓库，npm 不在其中（Hermes 是点名豁免），有被要求改动的可能。**这是最大的不确定性。**
2. ~~**F-Droid 构建机的 Node 版本。**~~ 已排除：构建机是 Debian 13 trixie，apt 装出 Node 20.19.2，能完成 `pnpm install` 和 `tinyui build`（见 §3 实测）。
3. **热下发。** fdroid 渠道会在运行时下载页面字节码，和 F-Droid 收录政策里「未经用户 opt-in 不得下载可执行代码」那一条有冲突。本次暂不处理，风险依然存在。
4. ~~**Linux 上的一致性。**~~ 已排除：F-Droid CI 的 amd64 Linux 上实测逐字节一致。

**预案 A：只有 qjsc-kmp 被要求从源码构建。** 只改 fdroiddata 配方，TrendingAI 不用发版：

```yaml
    sudo:
      - apt-get update
      - apt-get install -y cmake nodejs npm
    srclibs:
      - quickjs-kmp@<与页面仓库 lockfile 中 qjsc-kmp 一致的 tag>
    build:
      - cmake -S $$quickjs-kmp$$/native -B $$quickjs-kmp$$/build -DCMAKE_BUILD_TYPE=Release -DQJS_TOOLS=ON
      - cmake --build $$quickjs-kmp$$/build --target qjsc-kmp
      - TINYUI_QJSC=$$quickjs-kmp$$/build/qjsc-kmp src/fdroid/tinyui/build.sh
```

另外需要新增 `srclibs/quickjs-kmp.yml`（`RepoType: git`，`Repo: https://github.com/HarlonWang/quickjs-kmp.git`）。从那以后，每次升级 quickjs-kmp 都要同步修改 srclib 的 tag；漏改的话哈希校验不过，构建失败。这条路径已经实测过：`tinyui-cli` 查找编译器的优先级是 `--qjsc` > `TINYUI_QJSC` > npm 包 > `PATH`，所以 `TINYUI_QJSC` 会优先于 npm 包生效；路径无效时直接报错，不会悄悄退回预编译版。

**预案 B：esbuild 和 oxc-parser 也不被接受，或者 Node 版本无法满足。** 在快照里额外放入 esbuild 打包后的中间产物 `pages/*.js`。它可读、没有压缩，订阅页约 11 KB。这样 F-Droid 只需要从源码编 qjsc-kmp（即预案 A），再编译这些 `.js`，不再需要 Node、npm、esbuild 和 oxc。代价有两个：审核员可能认为 `.js` 也是生成物；还要先验证这种方式编出的字节和 `tinyui build` 一致。这一项需要改 TrendingAI，要跟一个版本发出去。

## 8. 实施步骤

1. ~~在 #153 回复审核员，说明本方案的思路~~：2026-10-10 已回复，审核员此前已表示 "yes, please do"。
2. ~~写 `androidApp/src/fdroid/tinyui/` 下的三个文件，改 `release-smoke.sh`，生成首份快照~~：已完成。本机验证了正常路径与三种失败（`pages/` 未删、快照代码被改、快照 commit 不符）。
3. ~~Linux 环境验证~~：用 fdroiddata CI 代替 Debian 容器，见 §3 实测。预案 A 的从源码构建路径未在 CI 上跑，需要时再验。
4. ~~本地模拟 F-Droid 流程并在模拟器上打开订阅页~~：用 CI 产出的 APK 完成，见 §3 实测。
5. ~~发一个包含上述改动的版本~~：1.9.3（2026-10-11）。
6. ~~向 fdroiddata 提交构建配方~~：!52104，先在 fork 上用 1.9.3 tag 跑通全部 job 再开 MR；2026-10-11 由维护者合入，未提修改意见，bot 的 !50109 同时关闭。
7. 视审核员的答复，决定是否启用预案 A 或 B：合入时未要求从源码构建 qjsc-kmp 等工具，暂不需要。

## 9. 待定

- ~~承接这些改动的版本号~~：1.9.3。

## 10. 内置包改由构建解析之后（2026-11-29，tinyui 0.14.1）

tinyui 0.14 起内置包是宿主构建的一个输入：插件 `app.tinyui` 在构建时把每个包解析进 build 目录，仓库不再提交 `.jsb`（tinyui `docs/updates.md` §1.4）。来源二选一：从热下发通道取线上版本，或从页面源码现编（`tinyui.<pkg>.dir`）。其他渠道走前者；F-Droid 只能走后者——从通道下载编好的字节码，与当初被拦下的「使用提交进仓库的编译产物」是同一个问题。

### 10.1 做法

- 页面源码快照 `androidApp/src/fdroid/tinyui/source/<pkg>/` 与 `sync.sh` 保留。`sync.sh` 改从构建的解析记录（`shared/build/tinyui/resolved/<pkg>.json`）取页面 commit。
- `build.sh` 删除。编译由插件在 Gradle 里调页面工程自己的 `tinyui embed` 完成，配方只负责装依赖和指路。
- 配方（完整条目见 `androidApp/src/fdroid/tinyui/README.md`）：去掉 `rm`；加 `gradleprops: tinyui.trendingai.dir=androidApp/src/fdroid/tinyui/source/trendingai`；`build:` 改为在快照里 `npx --yes pnpm install --frozen-lockfile`。`sudo` 装 Node 不变；`prebuild` 去 foojay 那一步随仓库删掉该插件而取消（见 §10.3 末）。
- 不再校验「与线上逐字节一致」。发版冒烟对这条路只做与其他渠道相同的检查：带 `-Ptinyui.trendingai.dir=<快照>` 跑 `EmbeddedPackageTest`，确认快照编得出来、编出的包能跑在本宿主上。

### 10.2 为什么放弃 §3 的逐字节一致

原则：F-Droid 适配框架已有的设计，不为它在框架之外加东西，更不为它改框架。框架对这件事的定义是：

- 内置包是 App 的地板，只要求与宿主兼容；新旧尽力而为，旧一点由首启后的检查补上（tinyui `docs/updates.md` §1.4）。
- 从页面源码构建的包不来自任何通道，版本号与时间是构建时刻的。

§3 的「manifest 用线上原件、只重编 `.jsb`、逐页对哈希」是在旧机制（内置包是入库的线上字节）下才有意义的要求。继续维持它，就要在插件之外保留一套只有 F-Droid 用的比对脚本，或者让框架为 F-Droid 加一种模式——两者都试着设计过，都是分叉，放弃。

随之接受的差别（都是源码构建的正常性质）：`version` 形如 `<构建时刻>-<本仓 commit 短 sha>`（快照在本仓的 git 树里，后缀是宿主仓的 commit，不是页面仓的），埋点的 `tinyui_version` 在 fdroid 渠道是这个形态；F-Droid 版检查页面更新的结果常是「跳过」而不是「已是最新」（原因与读法见 §10.5）；带 source map。将来若觉得源码构建的包该有别的身份，那是框架层面的问题，在 tinyui 里按它自己的道理讨论。

### 10.3 切换

bot 生成新版本条目时照抄上一条配方。迁移后的第一个版本，照抄出来的配方会调用已不存在的 `build.sh` 而失败，要自己提 MR 替换（同 1.9.3 那次：先在 fork 上用 tag 跑通全部 job 再开）。之后恢复自动。

**fork 实测**（2026-11-29，`HarlonWang/fdroiddata` 的一次性分支，基于 main `0f24206`，未打 tag）：

- 没有 tag 可用，又不能为探测推 tag（`release.yml` 匹配任何 `x.y.z*`，会触发正式发版）。做法是在探测分支加一条 `versionCode` 11000、`versionName` 取该 commit 的 `git describe`（`1.10.0-8-g0f24206`）的条目，`commit` 写完整哈希。fork 的 master 停在 1.8.0 那条，所以 11000 不重复；基于上游最新 master 探测时要改成原地替换 1.10.0 那条
- `fdroid build` 成功。trixie 的 Node 20.19.2 跑通 tinyui-cli 0.14.1-alpha04（页面仓声明 `node >=22`，pnpm 只报 `WARN Unsupported engine`）；`npx --yes pnpm` 自行切到 `packageManager` 声明的 10.20.0；`gradleprops` 的相对路径在 `subdir: androidApp` 下解析到仓库根，构建日志有 `TinyUI: trendingai 20261129T130956Z-0f242066074d (built from …/androidApp/src/fdroid/tinyui/source/trendingai)`
- `check source code`（扫描器）与 `check apk` 通过
- 第一版配方被 `fdroid lint` 与 `fdroid rewritemeta` 拒绝：`build` 里不能写 `cd … &&`，要用 `pushd` / `popd` 分行；`gradleprops` 要排在 `build` 之后。README 里的是改后的写法，改后第二轮流水线 9 个 job 全部通过
- `weblate merge conflict` 失败是探测分支基于过期的 fork master 所致，与配方无关
- CI 产出的 APK 装到 Pixel_10（16 KB 页面）：启动为 `Running(source=EMBEDDED)`，检查更新为 `Skipped(OLDER_THAN_EMBEDDED)`（线上同一版的 `createdAt` 早于 F-Droid 的构建时刻），订阅页与数据来源页渲染正常。顺带观察到包内各页字节码与文案的 sha256 与 production 那版相同——不是要求，只是说明同一 commit、同一 lockfile 在 F-Droid 的环境里编出的字节没有漂移

实测之后从 `settings.gradle.kts` 删掉了 foojay toolchain resolver 插件：它是 2026-09-01 升 AGP 9.3.2 时带进来的，本仓没有任何模块声明 JDK toolchain，也没有 daemon JVM 配置，从未生效；F-Droid 不允许构建时自动下载 JDK，所以 1.6.0 起每条配方都用 `prebuild` 的 `sed` 把它删掉。仓库里删了之后配方不再需要 `prebuild`，效果与 `sed` 相同，没有为此重跑 fork。

正式的 MR：1.11.0 发版后先把 fork 的 master 同步到上游，用真实 tag 与不带 `prebuild` 的配方在 fork 上再跑一遍（12 个 job 全过，https://gitlab.com/HarlonWang/fdroiddata/-/pipelines/3128917251 ），然后提了 fdroiddata !59734（2026-11-29），同时把 `CurrentVersion` / `CurrentVersionCode` 改到本版。该 MR 当天 19:08 UTC 由维护者合入，没有修改意见；之后的版本由 bot 照抄这条配方自动生成条目。合入只是配方进了 fdroiddata，F-Droid 的构建与上架在其后异步进行。

### 10.4 迭代场景（取代 §6）

| 变化 | TrendingAI | fdroiddata |
|---|---|---|
| 只改页面，不发 App | 无 | 无 |
| 发 App 版本 | 照常跑 `release-smoke.sh`，快照自动同步 | 无，bot 自动生成构建条目 |
| 新增或删除页面 | 无 | 无 |
| 页面仓库升级 tinyui 或 quickjs-kmp | 无，快照里带着新的 lockfile | 无 |
| 加宿主版本或换签名公钥 | 改 `gradle.properties` / `tinyui { }` | 无 |
| 新增一个 TinyUI 包 | `tinyui { packages }` 加一项，手写 `SOURCE` | **加**一行 `gradleprops` 与一段装依赖 |

§7 的预案 A（qjsc-kmp 从源码构建）仍可用：`tinyui-cli` 找编译器的顺序没变，配方里设 `TINYUI_QJSC` 即可。

### 10.5 F-Droid 版的更新检查为什么是 skipped

现象：F-Droid 版每次冷启动检查页面更新，结果是 `Skipped`、原因 `OLDER_THAN_EMBEDDED`；其他渠道同一时刻是 `UpToDate`。这不是错误。

**skipped 的含义**：线上的页面版本比安装包里自带的还旧，就跳过不装。这是防降级的保护——自带的已经更新了，没理由换成旧的。

**新旧怎么比**：每个页面包记着一个生成时间（manifest 的 `createdAt`），App 只比这个时间，不看内容。

**以 1.11.0 为例**（北京时间）：

| 时间 | 发生了什么 | 自带页面包的生成时间 |
|---|---|---|
| 11-29 20:47 | 页面发布到线上 | 20:47 |
| 11-29 21:41 起 | GitHub CI 出 1.11.0 的包，自带的页面直接取线上那一份 | 20:47（同一份） |
| 若干天后 | F-Droid 构建 1.11.0，自带的页面由它当场从源码快照重新编 | F-Droid 编的那一刻 |

装上后检查更新：GitHub / R2 / Play 版拿线上的 20:47 比自带的 20:47，一样新，结论「已是最新」；F-Droid 版拿线上的 20:47 比自带的「若干天后」，线上更旧，结论「跳过」。

**两边的页面内容是一样的**，都出自同一个页面 commit（fork 实测过字节相同，§10.3）。差别只在时间：F-Droid 是自己现编的，生成时间是它编的那一刻，必然晚于我们打 tag 前发布的线上版本。

**什么时候不再 skipped**：我们下一次发布页面之后。那一版的生成时间晚于 F-Droid 的构建时刻，F-Droid 版会照常下载安装，此后的检查变回「已是最新」。下一个 App 版本被 F-Droid 重新构建后，这个过程再来一遍。反过来，从打 tag 到 F-Droid 构建之间发布的页面版本，在 F-Droid 版上同样被跳过，要等再下一版。

它在看板上的样子与读法见 `docs/analytics-notes.md` 的「fdroid 渠道的 `tinyui_update_checked` 以 skipped 为主」一节。

## 参考

- issue：https://github.com/HarlonWang/TrendingAI/issues/153
- fdroiddata 元数据：https://gitlab.com/fdroid/fdroiddata/-/blob/master/metadata/whl.trending.ai.yml
- bot 生成的 1.9.1 条目：https://gitlab.com/fdroid/fdroiddata/-/merge_requests/50109
- 合入的 1.9.3 配方：https://gitlab.com/fdroid/fdroiddata/-/merge_requests/52104
- F-Droid 收录政策：https://f-droid.org/docs/Inclusion_Policy/
- fdroiddata 的 React Native 构建模板：https://gitlab.com/fdroid/fdroiddata/-/raw/master/templates/build-react-native.yml
- tinyui 内置包与热下发设计：tinyui 仓库 `docs/updates.md`（§1.1 manifest 字段、§1.4 内置包、§4.3 更新判定）
