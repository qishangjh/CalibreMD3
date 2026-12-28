#!/usr/bin/env python3
"""校验 build/ui-forks/maven 中缓存的 UI fork 产物完整且与当前子模块提交一致。

命中 CI 缓存时替代 prepare-ui-forks.py，避免每个矩阵腿重新 publishToMavenLocal。
校验失败只返回非零，由调用方决定是否退回完整构建。
"""

import importlib.util
import sys
import tomllib
from pathlib import Path

HERE = Path(__file__).resolve().parent
ROOT = HERE.parent


def load_prepare_module():
    """加载同目录的 prepare-ui-forks.py，复用其中的子模块与版本校验。"""
    spec = importlib.util.spec_from_file_location(
        "prepare_ui_forks", HERE / "prepare-ui-forks.py"
    )
    if spec is None or spec.loader is None:
        raise RuntimeError("无法加载 scripts/prepare-ui-forks.py")
    module = importlib.util.module_from_spec(spec)
    spec.loader.exec_module(module)
    return module


def main() -> int:
    module = load_prepare_module()
    # 校验 modules/coui、modules/mochi 的 HEAD 与 gitlink、版本串一致，工作树干净。
    module.prepare(check_only=True)

    with (ROOT / "gradle/libs.versions.toml").open("rb") as source:
        versions = tomllib.load(source)["versions"]

    repository = ROOT / "build/ui-forks/maven"
    expected = 0
    missing = []
    for name, group, artifacts in module.FORKS:
        version = versions[name]
        for artifact in artifacts:
            expected += 1
            base = repository / group.replace(".", "/") / artifact / version
            for extension in ("aar", "pom", "module"):
                output = base / f"{artifact}-{version}.{extension}"
                if not output.is_file() or output.stat().st_size == 0:
                    missing.append(str(output.relative_to(ROOT)))

    if missing:
        print("缓存里的 UI fork 产物不完整：", flush=True)
        for path in missing:
            print(f"  - {path}", flush=True)
        return 1

    print(f"缓存校验通过：{expected} 个产物齐全", flush=True)
    return 0


if __name__ == "__main__":
    sys.exit(main())
