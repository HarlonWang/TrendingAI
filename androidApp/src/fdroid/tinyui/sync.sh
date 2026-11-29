#!/usr/bin/env bash
# 按这次构建解析到的各内置包版本（shared/build/tinyui/resolved/<pkg>.json，版本号后缀是页面 commit），
# 把 source/<pkg>/ 刷新成页面仓库在该 commit 的完整导出（除 .github/）。
# 发版冒烟在从 production 解析内置包之后调用；F-Droid 构建时由 Gradle 插件从这份快照编内置包（README）。
# 仓库地址取自 source/<pkg>/SOURCE 的 repo= 行；新增包时先手写一行 repo=https://github.com/<owner>/<repo>。
set -euo pipefail

HERE="$(cd "$(dirname "$0")" && pwd)"
ROOT="$(cd "$HERE/../../../.." && pwd)"
RESOLVED="$ROOT/shared/build/tinyui/resolved"

WORK="$(mktemp -d)"
trap 'rm -rf "$WORK"' EXIT

ls "$RESOLVED"/*.json >/dev/null 2>&1 || { echo "FAIL: $RESOLVED 下没有解析记录；先跑 ./gradlew :shared:resolveTinyUIPackages -Ptinyui.channel=production" >&2; exit 1; }

for record in "$RESOLVED"/*.json; do
  pkg="$(node -p "require(process.argv[1]).package" "$record")"
  [ "$(node -p "require(process.argv[1]).source" "$record")" = channel ] || { echo "FAIL: $pkg 的内置包是从页面源码编的，不是取自通道；快照只跟线上版本" >&2; exit 1; }
  src="$HERE/source/$pkg"
  version="$(node -p "require(process.argv[1]).version" "$record")"
  short="${version##*-}"

  repo="$(sed -n 's/^repo=//p' "$src/SOURCE" 2>/dev/null || true)"
  [ -n "$repo" ] || { echo "FAIL: $src/SOURCE 缺 repo= 行（新增包时手写一行仓库地址）" >&2; exit 1; }
  current="$(sed -n 's/^commit=//p' "$src/SOURCE")"
  case "$current" in
    "$short"*) echo "==> $pkg 快照已是 ${current}"; continue ;;
  esac

  slug="${repo#https://github.com/}"
  slug="${slug%.git}"
  commit="$(curl -fsSL "https://api.github.com/repos/$slug/commits/$short" | node -p "JSON.parse(require('fs').readFileSync(0)).sha")"
  echo "==> $pkg 快照 ${current:-（无）} → $commit"

  mkdir -p "$WORK/$pkg"
  curl -fsSL "https://codeload.github.com/$slug/tar.gz/$commit" | tar -xz -C "$WORK/$pkg" --strip-components 1
  rm -rf "$WORK/$pkg/.github"

  rm -rf "$src"
  mv "$WORK/$pkg" "$src"
  printf 'repo=%s\ncommit=%s\n' "$repo" "$commit" > "$src/SOURCE"
done
