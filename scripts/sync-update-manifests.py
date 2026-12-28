#!/usr/bin/env python3
"""从 GitHub Releases 重建 update-manifests 分支的 official.json / beta.json。

应用内「检测更新」优先读取该分支的静态清单（国内可走镜像），
因此清单必须始终与仓库里最新的 Release 保持一致：
- official：最新的非 prerelease、版本号可比较、且带有效 APK 资产的 Release
- beta：最新的 prerelease、版本号可比较、且带有效 APK 资产的 Release

由以下入口调用：
- .github/workflows/auto-release.yml（发布 Release 后）
- .github/workflows/sync-update-manifests.yml（release 事件 / 定时 / 手动）
- scripts/publish-release.sh（本地发布脚本）

用法：
  GITHUB_REPOSITORY=owner/repo GH_TOKEN=... python3 scripts/sync-update-manifests.py [--dry-run]
"""

from __future__ import annotations

import json
import os
import re
import shutil
import subprocess
import sys
import tempfile
import urllib.error
import urllib.request
from pathlib import Path

API_VERSION = "2026-03-10"
MANIFEST_BRANCH = "update-manifests"
APK_CONTENT_TYPE = "application/vnd.android.package-archive"

# 应用内 SemVer 解析保持同一套规则：1.1.1227a、1.1.1228、1.1.1228-beta.1。
# 早期临时测试版使用 kureader-beta-YYYYMMDD 标签，无法与应用版本号比较，不进入清单。
VERSION_RE = re.compile(r"^v?(\d+)\.(\d+)\.(\d+)([a-zA-Z]?)(?:[-_](beta\.\d+))?$")


def parse_version(tag: str):
    match = VERSION_RE.match((tag or "").strip())
    if not match:
        return None
    major, minor, patch, revision, pre = match.groups()
    return (
        int(major),
        int(minor),
        int(patch),
        revision.lower(),
        1 if pre is None else 0,
        int(pre.split(".")[1]) if pre else 0,
    )


def has_valid_apk(release: dict) -> bool:
    for asset in release.get("assets") or []:
        if (
            asset.get("content_type") == APK_CONTENT_TYPE
            and asset.get("state") == "uploaded"
        ):
            return True
    return False


def github_get(url: str, token: str) -> tuple[object, str | None]:
    headers = {
        "Accept": "application/vnd.github+json",
        "X-GitHub-Api-Version": API_VERSION,
        "User-Agent": "kureader-sync-update-manifests",
    }
    if token:
        headers["Authorization"] = f"Bearer {token}"
    request = urllib.request.Request(url, headers=headers)
    try:
        with urllib.request.urlopen(request, timeout=30) as response:
            body = json.load(response)
            return body, response.headers.get("Link")
    except urllib.error.HTTPError as error:
        detail = error.read().decode("utf-8", "ignore")[:500]
        raise SystemExit(f"GitHub API {error.code}: {detail}") from error


def fetch_releases(repo: str, token: str) -> list[dict]:
    releases: list[dict] = []
    url = f"https://api.github.com/repos/{repo}/releases?per_page=100"
    for _ in range(5):
        body, link = github_get(url, token)
        if not isinstance(body, list):
            raise SystemExit("GitHub API 返回的 Release 列表格式不正确")
        releases.extend(body)
        next_url = None
        if link:
            for part in link.split(","):
                if 'rel="next"' in part:
                    next_url = part.split(";")[0].strip().strip("<>")
                    break
        if not next_url:
            break
        url = next_url
    return releases


def manifest_from_release(release: dict) -> dict:
    return {
        "tag_name": release.get("tag_name"),
        "name": release.get("name"),
        "body": release.get("body") or "",
        "prerelease": bool(release.get("prerelease")),
        "created_at": release.get("created_at"),
        "assets": [
            {
                "browser_download_url": asset.get("browser_download_url"),
                "content_type": asset.get("content_type"),
                "created_at": asset.get("created_at"),
                "download_count": asset.get("download_count", 0),
                "id": asset.get("id"),
                "name": asset.get("name"),
                "state": asset.get("state"),
                "url": asset.get("url"),
            }
            for asset in release.get("assets") or []
        ],
    }


def pick_latest(releases: list[dict], prerelease: bool) -> dict | None:
    candidates = [
        release
        for release in releases
        if not release.get("draft")
        and bool(release.get("prerelease")) is prerelease
        and parse_version(release.get("tag_name") or "") is not None
        and has_valid_apk(release)
    ]
    if not candidates:
        return None
    return max(candidates, key=lambda release: parse_version(release["tag_name"]))


def run_git(args: list[str], cwd: Path | None = None, check: bool = True):
    result = subprocess.run(
        ["git", *args],
        cwd=str(cwd) if cwd else None,
        text=True,
        capture_output=True,
    )
    if check and result.returncode != 0:
        raise SystemExit(
            f"git {' '.join(args)} 失败:\n{result.stdout}\n{result.stderr}"
        )
    return result


def prepare_manifest_worktree(worktree: Path) -> None:
    if worktree.exists():
        shutil.rmtree(worktree)
    fetch = run_git(["fetch", "--no-tags", "origin", MANIFEST_BRANCH], check=False)
    if fetch.returncode == 0:
        run_git(["worktree", "add", "--detach", str(worktree), "FETCH_HEAD"])
        return
    run_git(["worktree", "add", "--detach", str(worktree), "HEAD"])
    run_git(["checkout", "--orphan", MANIFEST_BRANCH], cwd=worktree)
    run_git(["rm", "-q", "-rf", "--ignore-unmatch", "."], cwd=worktree)


def main() -> None:
    dry_run = "--dry-run" in sys.argv[1:]
    repo = os.environ.get("GITHUB_REPOSITORY", "qishangjh/CalibreMD3")
    token = os.environ.get("GH_TOKEN") or os.environ.get("GITHUB_TOKEN") or ""

    releases = fetch_releases(repo, token)
    latest_official = pick_latest(releases, prerelease=False)
    latest_beta = pick_latest(releases, prerelease=True)

    print(f"official -> {latest_official['tag_name'] if latest_official else '（无可用正式版）'}")
    print(f"beta     -> {latest_beta['tag_name'] if latest_beta else '（无可用测试版）'}")

    if dry_run:
        for channel, release in (("official", latest_official), ("beta", latest_beta)):
            if release:
                print(f"--- {channel}.json ---")
                print(json.dumps(manifest_from_release(release), ensure_ascii=False, indent=2))
        return

    temp_root = Path(os.environ.get("RUNNER_TEMP") or tempfile.gettempdir())
    worktree = temp_root / MANIFEST_BRANCH
    prepare_manifest_worktree(worktree)
    try:
        updates = {
            "official": latest_official,
            "beta": latest_beta,
        }
        for channel, release in updates.items():
            target = worktree / f"{channel}.json"
            if release is None:
                # 没有可比较的候选版本时保留现有清单，避免把旧清单清空。
                print(f"{channel}: 无候选版本，保留现有 {target.name}")
                continue
            content = json.dumps(
                manifest_from_release(release), ensure_ascii=False, indent=2
            ) + "\n"
            target.write_text(content, encoding="utf-8")

        run_git(["config", "user.name", "github-actions[bot]"], cwd=worktree)
        run_git(
            [
                "config",
                "user.email",
                "41898282+github-actions[bot]@users.noreply.github.com",
            ],
            cwd=worktree,
        )
        run_git(["add", "--all"], cwd=worktree)
        staged = run_git(["diff", "--cached", "--quiet"], cwd=worktree, check=False)
        if staged.returncode == 0:
            print("更新清单已是最新，无需提交")
            return
        version = (latest_official or latest_beta or {}).get("tag_name", "unknown")
        run_git(["commit", "-m", f"Update release manifests for {version}"], cwd=worktree)
        run_git(["push", "origin", f"HEAD:refs/heads/{MANIFEST_BRANCH}"], cwd=worktree)
        print(f"已更新 {MANIFEST_BRANCH} 分支（{version}）")
    finally:
        run_git(["worktree", "remove", "--force", str(worktree)], check=False)


if __name__ == "__main__":
    main()
