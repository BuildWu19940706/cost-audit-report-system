#!/usr/bin/env python3
"""将 backend/src/main/resources/db/gaussdb/V*.sql 单向镜像至 database/gaussdb/。

用法：
  python3 tools/db/sync_ddl.py          # 单向镜像同步，并校验历史 V1~V18 SHA-256 指纹
  python3 tools/db/sync_ddl.py --check  # 仅校验字节 100% 一致与历史 V1~V18 指纹不被篡改

约束：
  - 仅同步/比对 V*.sql，绝不删除 database/gaussdb/00_init_opengauss_auth.sh 等运维脚本。
  - 历史 V1~V18 基线指纹来自 tools/index/check_exceptions.json 的 immutableMigrationSha256。
"""
from __future__ import annotations

import hashlib
import json
import sys
from pathlib import Path
from typing import Dict, List, Optional

ROOT = Path(__file__).resolve().parents[2]
EXCEPTIONS_REL = "tools/index/check_exceptions.json"
GAUSS_SRC_REL = "backend/src/main/resources/db/gaussdb"
GAUSS_DEPLOY_REL = "database/gaussdb"


def sha256_bytes(data: bytes) -> str:
    return hashlib.sha256(data).hexdigest()


def load_immutable_fingerprints(root: Path = ROOT) -> Dict[str, str]:
    exc_path = root / EXCEPTIONS_REL
    if not exc_path.exists():
        return {}
    data = json.loads(exc_path.read_text(encoding="utf-8"))
    fps = data.get("immutableMigrationSha256", {}) if isinstance(data, dict) else {}
    return {str(k): str(v) for k, v in fps.items()} if isinstance(fps, dict) else {}


def check_immutable_fingerprints(root: Path, fingerprints: Dict[str, str]) -> List[str]:
    errors: List[str] = []
    for rel_path, expected in sorted(fingerprints.items()):
        target = root / rel_path
        if not target.exists():
            errors.append(f"历史迁移脚本缺失（V1~V18 不可删除）: {rel_path}")
            continue
        actual = sha256_bytes(target.read_bytes())
        if actual != expected:
            errors.append(
                f"历史迁移脚本 SHA-256 指纹被篡改: {rel_path} (期望 {expected[:12]}..., 实际 {actual[:12]}...)"
            )
    return errors


def sync_gaussdb_ddl(
    root: Path = ROOT,
    check_only: bool = False,
    fingerprints: Optional[Dict[str, str]] = None,
) -> List[str]:
    """执行单向镜像或一致性校验，返回错误消息列表。"""
    errors: List[str] = []
    fps = load_immutable_fingerprints(root) if fingerprints is None else fingerprints
    errors.extend(check_immutable_fingerprints(root, fps))

    src_dir = root / GAUSS_SRC_REL
    dst_dir = root / GAUSS_DEPLOY_REL
    if not src_dir.exists():
        errors.append(f"源 DDL 目录不存在: {GAUSS_SRC_REL}")
        return errors

    src_files = {p.name: p.read_bytes() for p in sorted(src_dir.glob("V*.sql"))}
    dst_dir.mkdir(parents=True, exist_ok=True)
    dst_files = {p.name: p.read_bytes() for p in sorted(dst_dir.glob("V*.sql"))}

    if check_only:
        for name in sorted(set(src_files) | set(dst_files)):
            if name not in dst_files:
                errors.append(f"{GAUSS_DEPLOY_REL} 缺少镜像脚本: {name}")
            elif name not in src_files:
                errors.append(f"{GAUSS_DEPLOY_REL} 存在多余脚本（源目录无此文件）: {name}")
            elif src_files[name] != dst_files[name]:
                errors.append(
                    f"DDL 镜像字节不一致: {name} ({GAUSS_SRC_REL} vs {GAUSS_DEPLOY_REL})"
                )
        return errors

    # 单向镜像：只同步 V*.sql，保留 00_init_opengauss_auth.sh 等其他文件
    for name, content in sorted(src_files.items()):
        target = dst_dir / name
        if not target.exists() or target.read_bytes() != content:
            target.write_bytes(content)

    for name in sorted(set(dst_files) - set(src_files)):
        (dst_dir / name).unlink()

    return errors


def main() -> int:
    check_only = "--check" in sys.argv
    errors = sync_gaussdb_ddl(ROOT, check_only=check_only)
    if errors:
        print(f"[sync_ddl] 失败：共 {len(errors)} 项错误")
        for err in errors:
            print(f"  ✗ {err}")
        return 1
    mode = "校验通过" if check_only else "镜像同步完成"
    src_count = len(list((ROOT / GAUSS_SRC_REL).glob("V*.sql")))
    fp_count = len(load_immutable_fingerprints(ROOT))
    print(f"[sync_ddl] {mode}：已核对 {src_count} 个 GaussDB 迁移脚本，{fp_count} 个 V1~V18 SHA-256 指纹完好。")
    return 0


if __name__ == "__main__":
    sys.exit(main())
