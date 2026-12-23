#!/usr/bin/env python3
"""将 backend/src/main/resources/db/gaussdb/V*.sql 单向镜像至 database/gaussdb/。

用法：
  python3 tools/db/sync_ddl.py          # 先验 V1~V18 SHA-256 指纹，通过后再单向镜像同步
  python3 tools/db/sync_ddl.py --check  # 校验字节 100% 一致与历史 V1~V18 指纹不被篡改

约束：
  - 指纹校验与镜像比对核心逻辑与 tools/index/check_index.py 共用 tools/index/indexlib.py。
  - 指纹校验失败时立即中止，绝不修改目标目录任何文件。
  - 仅同步/比对 V*.sql，绝不删除 database/gaussdb/00_init_opengauss_auth.sh 等运维脚本。
"""
from __future__ import annotations

import sys
from pathlib import Path

ROOT = Path(__file__).resolve().parents[2]
sys.path.insert(0, str(ROOT / "tools/index"))

import indexlib as L  # noqa: E402

# 复用并重导出共享核心函数，保证外部调用与单测接缝稳定
sha256_bytes = L.sha256_bytes
load_immutable_fingerprints = L.load_immutable_fingerprints
check_immutable_fingerprints = L.check_immutable_fingerprints
check_gaussdb_mirror = L.check_gaussdb_mirror
sync_gaussdb_ddl = L.sync_gaussdb_ddl


def main() -> int:
    check_only = "--check" in sys.argv
    errors = sync_gaussdb_ddl(ROOT, check_only=check_only)
    if errors:
        print(f"[sync_ddl] 失败：共 {len(errors)} 项错误")
        for err in errors:
            print(f"  ✗ {err}")
        return 1
    mode = "校验通过" if check_only else "镜像同步完成"
    src_count = len(list((ROOT / L.GAUSS_SRC_REL).glob("V*.sql")))
    fp_count = len(load_immutable_fingerprints(ROOT))
    print(f"[sync_ddl] {mode}：已核对 {src_count} 个 GaussDB 迁移脚本，{fp_count} 个 V1~V18 SHA-256 指纹完好。")
    return 0


if __name__ == "__main__":
    sys.exit(main())
