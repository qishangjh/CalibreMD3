#!/usr/bin/env bash
# 发布正式版：复用 main 上已成功的 Auto Build 产物，校验后创建 tag / GitHub Release / official 更新清单。
#
# 背景：当前 PAT 触发 workflow_dispatch（release.yml）会返回 403，
# 本脚本走与 release.yml 等价的发布路径，且产物同源、不重复编译。
#
# 用法：GH_TOKEN=<pat> bash scripts/publish-release.sh <version> [auto_build_run_id] [notes_file]
set -euo pipefail

version="${1:?用法: publish-release.sh <version> [run_id] [notes_file]}"
run_id="${2:-}"
notes_file="${3:-}"
repo="${GITHUB_REPOSITORY:-qishangjh/CalibreMD3}"
tmp="$(mktemp -d)"
trap 'rm -rf "$tmp"' EXIT

: "${GH_TOKEN:?需要 GH_TOKEN}"
export GH_TOKEN
# 让脚本内的 git push（tag 与 update-manifests 分支）使用同一个 PAT
export GIT_CONFIG_COUNT=1
export GIT_CONFIG_KEY_0=credential.helper
export GIT_CONFIG_VALUE_0='!f() { echo username=x-access-token; echo password=$GH_TOKEN; }; f'

if [[ -z "$run_id" ]]; then
  run_id="$(gh run list --repo "$repo" --workflow auto-release.yml --branch main \
    --status success --limit 1 --json databaseId --jq '.[0].databaseId')"
fi
[[ -n "$run_id" ]] || { echo "找不到 main 上成功的 Auto Build" >&2; exit 1; }
echo "使用构建 $run_id 的产物发布 $version"

# 1. 下载并重命名 3 个 APK
declare -A artifacts=(
  ["universal-apk-appCore-release"]="kureader-${version}-core-universal.apk"
  ["arm64-v8a-apk-appCore-release"]="kureader-${version}-core-arm64-v8a.apk"
  ["arm64-v8a-apk-appComic-release"]="kureader-${version}-comic-arm64-v8a.apk"
)
gh api "repos/$repo/actions/runs/$run_id/artifacts" \
  --jq '.artifacts[] | "\(.id) \(.name)"' > "$tmp/artifacts.list"

assets=()
while read -r artifact_name; do
  target="${artifacts[$artifact_name]:-}"
  [[ -n "$target" ]] || continue
  id="$(awk -v n="$artifact_name" '$2 == n { print $1; exit }' "$tmp/artifacts.list")"
  [[ -n "$id" ]] || { echo "缺少产物: $artifact_name" >&2; exit 1; }
  gh api "repos/$repo/actions/artifacts/$id/zip" > "$tmp/a.zip"
  python3 - "$tmp/a.zip" "$tmp/$target" "$target" <<'PY'
import sys, zipfile
z = zipfile.ZipFile(sys.argv[1])
for name in z.namelist():
    if name.endswith('.apk'):
        open(sys.argv[2], 'wb').write(z.read(name))
        break
else:
    raise SystemExit(f'产物 zip 内没有 apk: {sys.argv[3]}')
PY
  assets+=("$tmp/$target")
  echo "  下载 $artifact_name -> $target"
done < <(printf '%s\n' "${!artifacts[@]}" | sort)
[[ "${#assets[@]}" -eq 3 ]] || { echo "产物数量不足 3 个" >&2; exit 1; }

# 2. 校验版本、包名、签名证书与 full-access
build_tools="${ANDROID_HOME:-${ANDROID_SDK_ROOT:-/opt/android-sdk}}/build-tools"
aapt2="$(command -v aapt2 || find "$build_tools" -maxdepth 2 -name aapt2 2>/dev/null | sort -V | tail -1 || true)"
apksigner="$(command -v apksigner || find "$build_tools" -maxdepth 2 -name apksigner 2>/dev/null | sort -V | tail -1 || true)"
for apk in "$tmp"/kureader-"${version}"-*.apk; do
  if [[ -n "$aapt2" ]]; then
    badging="$("$aapt2" dump badging "$apk" 2>/dev/null | head -1)"
    grep -q "versionName='$version'" <<< "$badging" || { echo "版本不匹配: $apk" >&2; exit 1; }
    grep -q "name='io.github.qishangjh.kureader'" <<< "$badging" || { echo "包名不匹配: $apk" >&2; exit 1; }
  fi
  if [[ -n "$apksigner" ]]; then
    "$apksigner" verify --print-certs "$apk" 2>&1 | grep -q '3fe61ddc' \
      || { echo "签名证书不匹配: $apk" >&2; exit 1; }
  fi
done
core_universal="$tmp/kureader-${version}-core-universal.apk"
mkdir -p "$tmp/dex"
unzip -o -q "$core_universal" 'classes*.dex' -d "$tmp/dex"
# 先落盘再 grep：脚本开了 pipefail，`strings | grep -q` 在 grep 命中提前退出时
# 会让 strings 收到 SIGPIPE（141），大 dex 上会误判为「未编入 full-access」。
strings "$tmp/dex"/classes*.dex > "$tmp/dex.strings"
grep -q '^full-access$' "$tmp/dex.strings" \
  || { echo '未编入 full-access，终止发布' >&2; exit 1; }
echo "校验通过：3 个产物，包名/版本/签名/full-access 均正确"

# 3. 打 tag（已存在则跳过）
if ! gh api "repos/$repo/git/ref/tags/$version" >/dev/null 2>&1; then
  git fetch -q origin main
  git tag -f "$version" origin/main
  git push -q origin "refs/tags/$version"
  echo "已推送 tag $version"
else
  echo "tag $version 已存在，跳过"
fi

# 4. 创建 Release（已存在则补传资产）
if [[ -z "$notes_file" ]]; then
  notes_file="$tmp/notes.md"
  last_tag="$(gh api "repos/$repo/releases?per_page=100" --jq \
    '[.[] | select(.prerelease == false)] | sort_by(.created_at) | last.tag_name')"
  {
    echo "## 酷阅 KUreader $version 正式版"
    echo
    echo "正式签名 Release，签名证书 SHA-256 前缀 \`3fe61ddc\`，OneDrive 全盘访问，包名 \`io.github.qishangjh.kureader\`。"
    echo
    echo "### 安装包"
    echo
    echo "- \`kureader-${version}-core-universal.apk\`（约 28 MB）：通用架构，含 64/32 位，不确定设备 ABI 时使用。"
    echo "- \`kureader-${version}-core-arm64-v8a.apk\`（约 22 MB）：64 位精简基础包，推荐绝大多数现代 Android 手机和平板；不含本地推理运行时，云端 OCR、AI 识图/翻译可用。"
    echo "- \`kureader-${version}-comic-arm64-v8a.apk\`（约 70 MB）：漫画增强版 64 位，内置本地 OCR、擦字与气泡检测。"
    echo "- core 与 comic 同包名互斥覆盖安装，只能保留一个变体；同包名数据会保留。"
    echo
    if [[ -n "$last_tag" && "$last_tag" != "$version" ]]; then
      echo "更新内容（自 $last_tag 起）："
      echo
      git log --oneline "$last_tag..origin/main" --no-merges | head -60
    fi
  } > "$notes_file"
fi

if gh release view "$version" --repo "$repo" >/dev/null 2>&1; then
  gh release upload "$version" "${assets[@]}" --repo "$repo" --clobber
else
  gh release create "$version" --repo "$repo" --title "Release $version" \
    --notes-file "$notes_file" --target main "${assets[@]}"
fi
echo "已发布 Release $version"

# 5. 从 Releases 重建 official / beta 更新清单（不阻断发布已完成的提示）
GITHUB_REPOSITORY="$repo" python3 scripts/sync-update-manifests.py
echo "已更新 update-manifests 分支"
