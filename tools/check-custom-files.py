#!/usr/bin/env python3
"""CalibreMD3 定制改动自检脚本（只读，不改仓库）。

检查四件事：
  1. PATCHES.md 是否覆盖了相对上游基线改/删的全部上游文件
  2. 新增字符串资源（strings_calibre.xml / strings_library.xml）各语言 key 是否一致
  3. feature/calibre 与 feature/library 下是否残留硬编码中文
  4. 已清理的死路由是否回归（MainRouteCalibre，排除 MainRouteCalibreBook）

用法（在仓库根目录）：
    python3 tools/check-custom-files.py
    python3 tools/check-custom-files.py --base 0fa3bcb --ref HEAD
    python3 tools/check-custom-files.py --base upstream/main

退出码：0 全部通过；1 有检查项失败。
"""

from __future__ import annotations

import argparse
import pathlib
import re
import subprocess
import sys

ROOT = pathlib.Path(__file__).resolve().parent.parent
LOCALES = ("values", "values-zh-rCN", "values-zh-rHK", "values-zh-rTW")
STRING_FILES = ("strings_calibre.xml", "strings_library.xml")
UI_DIRS = ("app/src/main/java/io/legado/app/feature/calibre",
           "app/src/main/java/io/legado/app/feature/library")


def git(*args: str) -> str:
    res = subprocess.run(["git", *args], cwd=ROOT, capture_output=True, text=True)
    if res.returncode != 0:
        raise SystemExit(f"git {' '.join(args)} 失败: {res.stderr.strip()}")
    return res.stdout


def default_base() -> str:
    """从 PATCHES.md 顶部取上游基线短 SHA。"""
    text = (ROOT / "PATCHES.md").read_text(encoding="utf-8")
    m = re.search(r"上游基线[^\n]*?`([0-9a-f]{7,40})`", text)
    if not m:
        raise SystemExit("PATCHES.md 中找不到上游基线，请用 --base 指定")
    return m.group(1)


def check_patches(base: str, ref: str) -> bool:
    patches = (ROOT / "PATCHES.md").read_text(encoding="utf-8")
    out = git("diff", "--name-status", f"{base}...{ref}")
    rows = [line.split("\t") for line in out.strip().splitlines() if line.strip()]
    changed = [(r[0], r[-1]) for r in rows if r[0][0] in ("M", "D", "T")]

    def mentioned(path: str) -> bool:
        if path in patches:
            return True
        parts = path.split("/")
        # PATCHES 里常用文件名或末尾 2~3 段路径指代
        for k in range(1, min(len(parts), 4) + 1):
            if "/".join(parts[-k:]) in patches:
                return True
        return False

    unregistered = [(st, p) for st, p in changed if not mentioned(p)]
    mod = sum(1 for st, _ in changed if st.startswith("M") or st.startswith("T"))
    deleted = sum(1 for st, _ in changed if st.startswith("D"))
    print(f"[1] PATCHES 覆盖率：改 {mod} / 删 {deleted}，未登记 {len(unregistered)}")
    for st, p in unregistered:
        print(f"    未登记 [{st}] {p}")
    return not unregistered


def check_locale_parity() -> bool:
    ok = True
    for name in STRING_FILES:
        keys = {}
        for loc in LOCALES:
            f = ROOT / "app/src/main/res" / loc / name
            if not f.exists():
                print(f"[2] 缺少资源文件: {f.relative_to(ROOT)}")
                ok = False
                continue
            keys[loc] = set(re.findall(r'<string name="([^"]+)"', f.read_text(encoding="utf-8")))
        if not keys:
            continue
        ref = keys.get("values", set())
        diff = {loc: sorted(ref ^ k) for loc, k in keys.items() if k != ref}
        if diff:
            ok = False
            print(f"[2] {name} 各语言 key 不一致: {diff}")
        else:
            print(f"[2] {name}: 4 个语言各 {len(ref)} 条，key 一致")
    return ok


def check_hardcoded_chinese() -> bool:
    pat = re.compile(r'"[^"]*[\u4e00-\u9fff][^"]*"')
    bad = []
    for d in UI_DIRS:
        for f in sorted((ROOT / d).glob("*.kt")):
            for lineno, line in enumerate(f.read_text(encoding="utf-8").splitlines(), 1):
                stripped = line.lstrip()
                if stripped.startswith("//") or stripped.startswith("*"):
                    continue
                if pat.search(line):
                    bad.append(f"{f.relative_to(ROOT)}:{lineno}: {line.strip()[:100]}")
    print(f"[3] 硬编码中文：{len(bad)} 处")
    for b in bad:
        print(f"    {b}")
    return not bad


def check_dead_route(ref: str) -> bool:
    # git grep 对正则支持有限，这里用普通匹配再按词边界过滤
    raw = subprocess.run(
        ["git", "grep", "-n", "MainRouteCalibre", ref, "--", "app/src/main/java", "app/src/test/java"],
        cwd=ROOT, capture_output=True, text=True,
    ).stdout
    hits = []
    for line in raw.splitlines():
        if re.search(r"MainRouteCalibre(?!Book)", line):
            hits.append(line)
    print(f"[4] 死路由 MainRouteCalibre 残留：{len(hits)} 处")
    for h in hits:
        print(f"    {h}")
    return not hits


def main() -> int:
    ap = argparse.ArgumentParser()
    ap.add_argument("--base", help="上游基线提交（默认从 PATCHES.md 读取）")
    ap.add_argument("--ref", default="HEAD", help="待检查的提交/分支（默认 HEAD）")
    args = ap.parse_args()
    base = args.base or default_base()

    results = [
        check_patches(base, args.ref),
        check_locale_parity(),
        check_hardcoded_chinese(),
        check_dead_route(args.ref),
    ]
    print("\n结论：" + ("全部通过" if all(results) else "存在失败项，见上"))
    return 0 if all(results) else 1


if __name__ == "__main__":
    sys.exit(main())
