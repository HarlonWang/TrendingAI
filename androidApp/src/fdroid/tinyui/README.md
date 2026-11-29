# F-Droid：TinyUI 页面从源码构建

F-Droid 不接受编译产物，而其他渠道的 TinyUI 内置包是 Gradle 插件 `app.tinyui` 在构建时从热下发通道取来的字节码（`.jsb`）。所以 fdroid 渠道用插件的另一种来源：从这里入库的页面源码快照现编。这是框架给这类渠道的标准做法（tinyui `docs/updates.md` §1.4），与其他渠道只差一个构建参数，本仓不为它另写构建或校验逻辑。背景与取舍见 `docs/fdroid-tinyui-build.md`（§10 是现行做法）。

AGP 不认识 flavor 目录下的 `tinyui/`，这里的东西不进任何 APK。

## 文件

| 文件 | 谁调用 | 作用 |
|---|---|---|
| `sync.sh` | `scripts/release-smoke.sh` | 按这次构建从 production 解析到的包版本（后缀是页面 commit），把 `source/<pkg>/` 刷新成页面仓库在该 commit 的完整导出（除 `.github/`） |
| `source/<pkg>/` | F-Droid 构建（`-Ptinyui.<pkg>.dir`） | 页面源码快照，**由 `sync.sh` 生成，勿手改**；手改会让哈希对不上，发版冒烟直接失败 |
| `source/<pkg>/SOURCE` | — | `repo=` 页面仓库地址，`commit=` 完整 commit |

## fdroiddata 配方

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
    build:
      - pushd src/fdroid/tinyui/source/trendingai
      - npx --yes pnpm install --frozen-lockfile
      - popd
    gradleprops:
      - tinyui.trendingai.dir=androidApp/src/fdroid/tinyui/source/trendingai
```

这份配方 2026-11-29 在 fdroiddata fork 的 CI 上实测通过（`docs/fdroid-tinyui-build.md` §10.3）。实测时还带着 `prebuild: sed -i -e '/foojay/d' ../settings.gradle.kts`：1.10.0 及之前的 `settings.gradle.kts` 启用了 foojay toolchain resolver（会让 Gradle 自动下载 JDK，F-Droid 不允许），配方每次构建前把那行删掉。该插件本仓从未用到，已从仓库删除，之后的版本不需要这一步；它做的事与 `sed` 相同，所以没有为此重跑 fork。写法上有两处是 fdroiddata 的检查要求的，别改回去：`build` 里不能写 `cd … &&`（`fdroid lint` 拒绝，用 `pushd` / `popd` 分行）；`gradleprops` 要排在 `build` 之后（`fdroid rewritemeta` 的字段顺序）。

- `gradleprops` 的路径相对仓库根目录。用 `-P` 明说，插件才允许 release 构建（production 通道）从页面源码编内置包；写在 `local.properties` 里的同名配置会让 release 构建失败。
- 装依赖放在 `build:`，在扫描器之后执行：`node_modules` 里有 esbuild、oxc-parser、qjsc-kmp 的预编译二进制。
- pnpm 版本取快照 `package.json` 的 `packageManager`（pnpm 自行切换），配方里不写死。

## 与其他渠道的差别

内置包是 App 的地板，框架只要求它与宿主兼容，不要求与线上逐字节一致。从页面源码构建的包按框架的定义不来自任何通道：

- `version` 是 `<F-Droid 构建时刻>-<本仓 commit 短 sha>`（快照在本仓的 git 树里，CLI 取到的是宿主仓的 commit，不是页面仓的；页面 commit 看 `SOURCE`），没有 `hostVersion`。埋点的 `tinyui_version` 在 fdroid 渠道是这个形态，看板上要单独看。
- 热下发照常，新旧按构建时刻比：从打 tag 到 F-Droid 构建之间发布的页面版本会被判为「不比内置新」，等再下一个版本才装。线上没有更新的版本时，每次检查的结果是 `Skipped(OLDER_THAN_EMBEDDED)` 而不是其他渠道的 `UpToDate`，看板上 fdroid 渠道的 `tinyui_update_checked` 会以 skipped 为主，属正常。
- 带 source map（插件对源码构建固定带上），页面失败时能显示 JS 调用栈。

发版冒烟对这条路的检查与其他渠道是同一个：带 `-Ptinyui.<pkg>.dir=<快照>` 跑 `EmbeddedPackageTest`，确认快照编得出来、编出的包能跑在本宿主上。

## 新增一个 TinyUI 包

1. 手写 `source/<新包>/SOURCE`，只需一行 `repo=https://github.com/<owner>/<repo>`，然后跑发版冒烟。
2. **fdroiddata 配方**加一行 `gradleprops`（`tinyui.<新包>.dir=…/source/<新包>`），并在 `build:` 里给它也装一遍依赖。漏了的话 F-Droid 构建会去通道取字节码，等于用了预编译产物。
