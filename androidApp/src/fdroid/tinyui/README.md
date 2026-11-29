# F-Droid：TinyUI 页面从源码构建

F-Droid 不接受编译产物，而其他渠道的 TinyUI 内置包是 Gradle 插件 `app.tinyui` 在构建时从热下发通道取来的字节码（`.jsb`）。所以 fdroid 渠道改用插件的另一种来源：从这里入库的页面源码快照现编（tinyui `docs/updates.md` §1.4）。方案与取舍见 `docs/fdroid-tinyui-build.md`（§10 是现行做法）。

AGP 不认识 flavor 目录下的 `tinyui/`，这里的东西不进任何 APK。

## 文件

| 文件 | 谁调用 | 作用 |
|---|---|---|
| `sync.sh` | `scripts/release-smoke.sh` | 按这次构建从 production 解析到的包版本（后缀是页面 commit），把 `source/<pkg>/` 刷新成页面仓库在该 commit 的完整导出（除 `.github/`） |
| `verify.sh` | `scripts/release-smoke.sh` | 在快照的临时副本里跑与 F-Droid 相同的安装与 `tinyui embed`，把各页字节码与文案的 sha256 与线上那版逐项比对 |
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
    gradleprops:
      - tinyui.trendingai.dir=androidApp/src/fdroid/tinyui/source/trendingai
    prebuild: sed -i -e '/foojay/d' ../settings.gradle.kts
    build: cd src/fdroid/tinyui/source/trendingai && npx --yes pnpm install --frozen-lockfile
```

- `gradleprops` 的路径相对仓库根目录。用 `-P` 明说，插件才允许 release 构建（production 通道）从页面源码编内置包；写在 `local.properties` 里的同名配置会让 release 构建失败。
- 装依赖放在 `build:`，在扫描器之后执行：`node_modules` 里有 esbuild、oxc-parser、qjsc-kmp 的预编译二进制。
- pnpm 版本取快照 `package.json` 的 `packageManager`（pnpm 自行切换），配方里不写死。

## 与其他渠道的差别

- **页面字节相同，manifest 不同**。快照与线上是同一个页面 commit、同一份 lockfile，各页 `.jsb` 与文案逐字节一致（`verify.sh` 每次发版核对）。manifest 是 F-Droid 构建时现写的：`version` 形如 `<构建时刻>-nogit`，没有 `hostVersion`。埋点的 `tinyui_version` 在 fdroid 渠道是这个值。
- **热下发照常**，但从打 tag 到 F-Droid 构建之间发布的页面版本会被判为「不比内置新」而跳过，等下一个更新的版本才装。
- **带 source map**。插件对源码构建固定带上，F-Droid 的 APK 略大，页面失败时能显示 JS 调用栈。

## 新增一个 TinyUI 包

1. 手写 `source/<新包>/SOURCE`，只需一行 `repo=https://github.com/<owner>/<repo>`，然后跑发版冒烟。
2. **fdroiddata 配方**加一行 `gradleprops`（`tinyui.<新包>.dir=…/source/<新包>`），并在 `build:` 里给它也装一遍依赖。漏了的话 F-Droid 构建会去通道取字节码，等于用了预编译产物。
