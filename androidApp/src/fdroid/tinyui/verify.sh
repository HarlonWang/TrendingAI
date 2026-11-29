#!/usr/bin/env bash
# 发版冒烟调用：确认 F-Droid 那条路编出的内置包与线上同一版逐文件一致。
# F-Droid 构建时 Gradle 插件在 source/<pkg>/ 里跑页面工程自己的 `tinyui embed`（配方见 README）；这里在快照的临时副本里跑同一条命令，
# 把产物 manifest 的 hashes（各页 .jsb、文案、图片）与这次构建从 production 解析到的那版（shared/build/tinyui/embedded/<pkg>/）逐项比对。
# 不比 manifest 本身：本地构建的 version / createdAt 是构建时刻，且没有 hostVersion。
set -euo pipefail

HERE="$(cd "$(dirname "$0")" && pwd)"
ROOT="$(cd "$HERE/../../../.." && pwd)"
EMBEDDED="$ROOT/shared/build/tinyui/embedded"

WORK="$(mktemp -d)"
trap 'rm -rf "$WORK"' EXIT

for src in "$HERE"/source/*/; do
  pkg="$(basename "$src")"
  online="$EMBEDDED/$pkg/manifest.json"
  [ -f "$online" ] || { echo "FAIL: 没有 ${online}；先跑 ./gradlew :shared:resolveTinyUIPackages -Ptinyui.channel=production" >&2; exit 1; }

  version="$(node -p "require(process.argv[1]).version" "$online")"
  commit="$(sed -n 's/^commit=//p' "$src/SOURCE")"
  case "$commit" in
    "${version##*-}"*) ;;
    *) echo "FAIL: $pkg 快照是 ${commit}，线上是 ${version}；先跑 sync.sh" >&2; exit 1 ;;
  esac

  build="$WORK/$pkg"
  cp -R "$src" "$build"
  # 与配方同一条安装命令：pnpm 按 package.json 的 packageManager 自行切换版本
  (cd "$build" && npx --yes pnpm install --frozen-lockfile && node_modules/.bin/tinyui embed --out "$WORK/out-$pkg" --dist "$WORK/dist-$pkg")

  node -e '
    const [built, online, pkg] = [require(process.argv[1]).hashes, require(process.argv[2]).hashes, process.argv[3]];
    const keys = [...new Set([...Object.keys(built), ...Object.keys(online)])].sort();
    let bad = 0;
    for (const k of keys) {
      if (built[k] === online[k]) console.log(`    ok ${pkg} ${k}`);
      else { bad++; console.error(`FAIL: ${pkg} ${k}: 快照编出 ${built[k] ?? "（没有）"}，线上 ${online[k] ?? "（没有）"}`); }
    }
    process.exit(bad ? 1 : 0);
  ' "$WORK/out-$pkg/manifest.json" "$online" "$pkg"
done
echo "PASS"
