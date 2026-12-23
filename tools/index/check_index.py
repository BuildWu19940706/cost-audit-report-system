#!/usr/bin/env python3
"""校验功能卡片（语义层）与代码/表归属/DDL/配置是否一致。

用法：
  python3 tools/index/check_index.py            # 全量检查
  python3 tools/index/check_index.py --staged   # pre-commit 模式：额外检查本次暂存的改动是否同步了卡片
  python3 tools/index/check_index.py --strict   # 警告也视为失败（CI 用）
  python3 tools/index/check_index.py -v         # 输出警告明细

错误（阻断提交）：
  - 卡片 frontmatter 缺失、关联文件不存在、引用的符号已不存在、锚点指向不存在的卡片；
  - 非 Owner（按完整包名+类名 FQCN 校验）或超方法/次数上限冻结例外的跨表写、非法 DELETE/UPDATE 审计或审批动作表、SYS_MOCK_* 任意 DML 写入或非 adapter.mock 新增引用；
  - db/gaussdb 与 database/gaussdb 字节不一致、V1~V18 SHA-256 指纹被篡改、三方 DDL 结构漂移；
  - application*.yml（含嵌套键与点分键）中未在主 Java 代码做 Spring 绑定且不在白名单内的 report.* 配置键。
警告（提示，--strict 模式下阻断）：
  - 卡片可能过期、改了代码没改卡片、端点未被卡片认领、引用未登记的规则编号。
"""
from __future__ import annotations

import json
import re
import sys
from collections import Counter
from pathlib import Path
from typing import Any, Dict, List, Optional, Set, Tuple

sys.path.insert(0, str(Path(__file__).resolve().parent))
import indexlib as L  # noqa: E402

SYMBOL_RE = re.compile(r"`([A-Za-z_][\w.\-/]*?)#([A-Za-z_]\w*)`")
EXCEPTION_FILE = L.ROOT / "tools/index/check_exceptions.json"
OWNERSHIP_FILE = L.ROOT / "tools/index/table_ownership.json"
APPEND_ONLY_FORBIDDEN_OPS = {"DELETE", "UPDATE", "TRUNCATE"}
LEGACY_MOCK_ADAPTER_FQCNS = {
    "com.pipeline.report.adapter.MockOrgAdapter",
    "com.pipeline.report.adapter.MockMenuAuthAdapter",
    "com.pipeline.report.adapter.MockExternalFetchAdapter",
}


class Report:
    def __init__(self) -> None:
        self.errors: List[str] = []
        self.warnings: Dict[str, List[str]] = {}

    def err(self, msg: str) -> None:
        self.errors.append(msg)

    def warn(self, group: str, msg: str) -> None:
        self.warnings.setdefault(group, []).append(msg)


def exit_code_for(rep: Report, strict: bool = False) -> int:
    if rep.errors or (strict and rep.warnings):
        return 1
    return 0


def collect_symbols() -> Dict[str, Set[str]]:
    """返回 {容器名: {符号}}；容器名包含 Java 类名、前端文件名（含/不含路径）。"""
    sym: Dict[str, Set[str]] = {}
    for f in L.java_files(L.BACKEND_MAIN) + L.java_files(L.BACKEND_TEST):
        for c in L.parse_java(f):
            names = {m.name for m in c.methods}
            for key in (c.name, f"{c.parent}.{c.name}" if c.parent else c.name):
                sym.setdefault(key, set()).update(names)
    for f in L.front_files():
        ff = L.parse_front_file(f)
        names = {fn.name for fn in ff.functions}
        for key in (f.name, L.rel(f)):
            sym.setdefault(key, set()).update(names)
    return sym


def check_cards(rep: Report, cards: List[L.Card], symbols: Dict[str, Set[str]]) -> None:
    ids: Set[str] = set()
    for c in cards:
        where = L.rel(c.path)
        if c.id in ids:
            rep.err(f"{where}: 卡片 id `{c.id}` 重复")
        ids.add(c.id)
        if c.id != c.path.stem:
            rep.err(f"{where}: 卡片 id `{c.id}` 应与文件名一致")
        if not c.files:
            rep.err(f"{where}: frontmatter 缺少 files（关联文件列表）")
        for f in c.files:
            if not (L.ROOT / f).exists():
                rep.err(f"{where}: 关联文件不存在 `{f}`")
        for container, name in SYMBOL_RE.findall(c.body):
            known = symbols.get(container)
            if known is None:
                if container.endswith((".java", ".vue", ".ts")) or container[:1].isupper():
                    rep.err(f"{where}: 引用的容器不存在 `{container}#{name}`")
                continue
            if name not in known:
                rep.err(f"{where}: 引用的符号已不存在 `{container}#{name}`")


def check_anchors(rep: Report, cards: List[L.Card]) -> None:
    ids = {c.id for c in cards}
    for f in L.java_files(L.BACKEND_MAIN) + L.java_files(L.BACKEND_TEST) + L.front_files():
        for ln, feats, _rules, _sym in L.parse_anchors(f):
            for ft in feats:
                if ft not in ids:
                    rep.err(f"{L.rel(f)}:{ln}: 锚点 `@feature {ft}` 没有对应卡片")


def check_staleness(rep: Report, cards: List[L.Card]) -> None:
    for c in cards:
        card_t = L.last_commit_time(L.rel(c.path))
        if not card_t:
            continue
        newer = [f for f in c.files if L.last_commit_time(f) > card_t]
        if newer:
            rep.warn("卡片可能过期（关联文件在卡片最后一次提交后又被修改）",
                     f"{c.id}: " + ", ".join(newer))


def check_staged(rep: Report, cards: List[L.Card]) -> None:
    staged = set(L.git("diff", "--cached", "--name-only", "--diff-filter=ACMR").splitlines())
    if not staged:
        return
    for c in cards:
        card_path = L.rel(c.path)
        touched = sorted(set(c.files) & staged)
        if touched and card_path not in staged:
            rep.warn("本次提交改动了卡片关联文件，但卡片未更新（若改动影响行为/规则/易错点，请同步卡片）",
                     f"{c.id}: " + ", ".join(touched))
    claimed = {f for c in cards for f in c.files}
    code = [f for f in staged if f.startswith(("backend/src/main/", "frontend/src/")) and f.endswith((".java", ".vue", ".ts"))]
    orphan = [f for f in code if f not in claimed and (L.ROOT / f).exists()]
    if cards and orphan:
        rep.warn("本次提交的代码文件未被任何卡片登记", ", ".join(sorted(orphan)))


def check_unclaimed(rep: Report, cards: List[L.Card]) -> None:
    if not cards:
        return
    text = "\n".join(c.body for c in cards)
    for e in L.parse_endpoints():
        if f"{e.controller}#{e.method}" not in text and e.path not in text:
            rep.warn("端点未被任何卡片提及", f"{e.http} {e.path} → {e.controller}#{e.method}")


def check_rules(rep: Report, cards: List[L.Card]) -> None:
    known = {r.id for r in L.load_rules()}
    for c in cards:
        for r in c.rules:
            if r not in known:
                rep.warn("卡片引用了规则清单中未登记的编号（请先在追踪矩阵 CSV 中登记）", f"{c.id}: {r}")


def load_json_file(path: Path) -> Dict[str, Any]:
    if not path.exists():
        return {}
    try:
        data = json.loads(path.read_text(encoding="utf-8"))
        return data if isinstance(data, dict) else {}
    except json.JSONDecodeError as exc:
        print(f"[index] JSON 解析失败 ({path.name}): {exc}")
        return {}


def load_exceptions() -> Dict[str, Any]:
    return load_json_file(EXCEPTION_FILE)


def load_ownership() -> Dict[str, Any]:
    return load_json_file(OWNERSHIP_FILE)


# --------------------------------------------------------------------------- 门禁 1：表唯一归属（按完整 FQCN 与方法级配额）
def _is_mock_adapter_fqcn(pkg: str, fqcn: str) -> bool:
    if pkg == "com.pipeline.report.adapter.mock" or pkg.startswith("com.pipeline.report.adapter.mock."):
        return True
    # 兼容 Wave 0 迁移前的 3 个存量 Mock 适配器类
    return fqcn in LEGACY_MOCK_ADAPTER_FQCNS


def _is_fqcn_authorized(fqcn: str, allowed_entries: Set[str]) -> bool:
    """严格按完整类名或包前缀通配（`pkg.*` / `pkg..`）授权，禁止裸短名匹配。"""
    for entry in allowed_entries:
        if not entry or "." not in entry:
            continue
        if entry.endswith(".."):
            prefix = entry[:-2]
            if fqcn.startswith(prefix + "."):
                return True
        elif entry.endswith(".*"):
            prefix = entry[:-2]
            if fqcn.rsplit(".", 1)[0] == prefix:
                return True
        elif fqcn == entry:
            return True
    return False


def check_table_ownership(
    rep: Report,
    java_root: Path = L.BACKEND_MAIN,
    ownership: Optional[Dict[str, Any]] = None,
    repo_root: Path = L.ROOT,
) -> None:
    cfg = load_ownership() if ownership is None else ownership
    if not cfg:
        rep.err("表归属配置缺失或无法解析: tools/index/table_ownership.json")
        return

    tables_cfg: Dict[str, Dict[str, Any]] = {
        k.upper(): dict(v) for k, v in (cfg.get("tables") or {}).items()
    }

    # 自动联动读取 entity-catalogs.json 中的动态实体物理表
    dyn_cfg = cfg.get("dynamicEntityCatalog") or {}
    cat_rel = dyn_cfg.get("catalogFile")
    if cat_rel:
        cat_path = repo_root / cat_rel
        if cat_path.exists():
            cat_data = load_json_file(cat_path)
            for item in cat_data.get("catalogs") or []:
                tbl = str(item.get("table") or "").strip().upper()
                if tbl and tbl not in tables_cfg:
                    tables_cfg[tbl] = {
                        "ownerModule": dyn_cfg.get("ownerModule", "module.fill"),
                        "ownerRepository": dyn_cfg.get(
                            "ownerRepository",
                            "com.pipeline.report.module.fill.infra.EntityDataRepository",
                        ),
                        "allowedWriteClasses": list(dyn_cfg.get("allowedWriteClasses") or []),
                    }

    # 若在真实仓库运行，确保全部 DDL 表均已在 table_ownership.json 登记
    if ownership is None:
        ddl_tables = L.parse_sql_dirs([repo_root / L.GAUSS_SRC_REL, repo_root / "database/ddl"])
        for tname in sorted(set(ddl_tables) - set(tables_cfg)):
            rep.err(f"[table_ownership] DDL 表 `{tname}` 未在 tools/index/table_ownership.json 登记唯一 Owner")

    # 精确到 (FQCN, method, table, op) -> maxCount 的冻结例外表
    frozen_writes: Dict[Tuple[str, str, str, str], int] = {}
    for ex in cfg.get("frozenWriteExceptions") or []:
        key = (
            str(ex.get("class", "")),
            str(ex.get("method", "")),
            str(ex.get("table", "")).upper(),
            str(ex.get("op", "")).upper(),
        )
        frozen_writes[key] = int(ex.get("maxCount", 0))

    frozen_append_only: Dict[Tuple[str, str, str, str], int] = {}
    for ex in cfg.get("frozenAppendOnlyExceptions") or []:
        key = (
            str(ex.get("class", "")),
            str(ex.get("method", "")),
            str(ex.get("table", "")).upper(),
            str(ex.get("op", "")).upper(),
        )
        frozen_append_only[key] = int(ex.get("maxCount", 0))

    frozen_sys_mock: Dict[Tuple[str, str, str], int] = {}
    for ex in cfg.get("frozenSysMockRefExceptions") or []:
        key = (
            str(ex.get("class", "")),
            str(ex.get("method", "")),
            str(ex.get("table", "")).upper(),
        )
        frozen_sys_mock[key] = int(ex.get("maxCount", 0))

    dyn_owner_fqcns: Set[str] = set(dyn_cfg.get("allowedWriteClasses") or [])
    if dyn_cfg.get("ownerRepository"):
        dyn_owner_fqcns.add(str(dyn_cfg["ownerRepository"]))

    frozen_dyn_dml: Dict[Tuple[str, str, str], int] = {}
    for ex in cfg.get("frozenDynamicDmlExceptions") or []:
        key = (
            str(ex.get("class", "")),
            str(ex.get("method", "")),
            str(ex.get("op", "")).upper(),
        )
        frozen_dyn_dml[key] = int(ex.get("maxCount", 0))

    # 统计冻结例外消耗，超过 maxCount 立即报错
    used_write_quota: Counter = Counter()
    used_append_quota: Counter = Counter()
    used_mock_quota: Counter = Counter()
    used_dyn_quota: Counter = Counter()

    for jf in L.java_files(java_root):
        rel_path = jf.resolve().relative_to(repo_root.resolve()).as_posix()
        scan = L.scan_java_file_dml(jf)

        for method, op, tbl, ln, fqcn in scan.static_writes:
            meta = tables_cfg.get(tbl)
            if meta is None:
                rep.err(f"[table_ownership] {rel_path}:{ln} ({fqcn}#{method}) 写入未登记归属表 `{tbl}` ({op})")
                continue

            # 0) TRUNCATE 全面禁止（即使是表 Owner 也不允许在业务代码中执行 TRUNCATE）
            if op == "TRUNCATE":
                tkey = (fqcn, method, tbl, op)
                if tkey in frozen_writes:
                    used_write_quota[tkey] += 1
                    if used_write_quota[tkey] > frozen_writes[tkey]:
                        rep.err(
                            f"[table_ownership] {rel_path}:{ln} `{fqcn}#{method}` 对表 `{tbl}` 的 `TRUNCATE` "
                            f"超过冻结上限 (允许 {frozen_writes[tkey]}，当前第 {used_write_quota[tkey]} 处)"
                        )
                else:
                    rep.err(
                        f"[table_ownership] {rel_path}:{ln} `{fqcn}#{method}` 禁止对表 `{tbl}` 执行 `TRUNCATE`"
                    )
                continue

            # 1) Append-Only 审计/审批动作表防删防改红线（精确到方法与次数上限）
            if meta.get("appendOnly") and op in APPEND_ONLY_FORBIDDEN_OPS:
                akey = (fqcn, method, tbl, op)
                if akey in frozen_append_only:
                    used_append_quota[akey] += 1
                    if used_append_quota[akey] > frozen_append_only[akey]:
                        rep.err(
                            f"[table_ownership] {rel_path}:{ln} `{fqcn}#{method}` 对 Append-Only 表 `{tbl}` 的 `{op}` "
                            f"超过冻结上限 (允许 {frozen_append_only[akey]}，当前第 {used_append_quota[akey]} 处)"
                        )
                else:
                    rep.err(
                        f"[table_ownership] {rel_path}:{ln} `{fqcn}#{method}` 禁止对 Append-Only 表 `{tbl}` 执行 `{op}`"
                    )
                continue

            # 2) 唯一 Owner 写表红线（严格按真实顶层类 FQCN 授权，SYS_MOCK_* 禁止任何类写入）
            allowed: Set[str] = {str(x) for x in (meta.get("allowedWriteClasses") or []) if x}
            owner_repo = meta.get("ownerRepository")
            if owner_repo:
                allowed.add(str(owner_repo))

            if _is_fqcn_authorized(fqcn, allowed):
                continue

            wkey = (fqcn, method, tbl, op)
            if wkey in frozen_writes:
                used_write_quota[wkey] += 1
                if used_write_quota[wkey] > frozen_writes[wkey]:
                    rep.err(
                        f"[table_ownership] {rel_path}:{ln} `{fqcn}#{method}` 对表 `{tbl}` 的 `{op}` "
                        f"超过冻结上限 (允许 {frozen_writes[wkey]}，当前第 {used_write_quota[wkey]} 处)"
                    )
            else:
                owner_hint = f"{meta.get('ownerModule')}/{owner_repo}" if owner_repo else f"{meta.get('ownerModule')} (严禁 Java DML 写入)"
                rep.err(
                    f"[table_ownership] {rel_path}:{ln} 非 Owner 类 `{fqcn}#{method}` 对表 `{tbl}` 执行 `{op}`"
                    f"（合法 Owner: {owner_hint}）"
                )

        # 3) 动态表名 DML 红线（折叠静态拼接后才判动态写，精确到方法与次数上限）
        for method, op, ln, fqcn in scan.dynamic_writes:
            if op != "TRUNCATE" and _is_fqcn_authorized(fqcn, dyn_owner_fqcns):
                continue
            dkey = (fqcn, method, op)
            if dkey in frozen_dyn_dml:
                used_dyn_quota[dkey] += 1
                if used_dyn_quota[dkey] > frozen_dyn_dml[dkey]:
                    rep.err(
                        f"[table_ownership] {rel_path}:{ln} `{fqcn}#{method}` 动态表名 `{op}` "
                        f"超过冻结上限 (允许 {frozen_dyn_dml[dkey]}，当前第 {used_dyn_quota[dkey]} 处)"
                    )
            else:
                rep.err(
                    f"[table_ownership] {rel_path}:{ln} 非实体仓储类 `{fqcn}#{method}` 执行动态表名 `{op}`"
                )

        # 4) SYS_MOCK_* 引用隔离红线（大小写不敏感 + 跨行静态拼接，精确到方法与次数上限）
        for method, tbl, ln, fqcn in scan.sys_mock_refs:
            if _is_mock_adapter_fqcn(scan.package, fqcn):
                continue
            mkey = (fqcn, method, tbl)
            if mkey in frozen_sys_mock:
                used_mock_quota[mkey] += 1
                if used_mock_quota[mkey] > frozen_sys_mock[mkey]:
                    rep.err(
                        f"[table_ownership] {rel_path}:{ln} `{fqcn}#{method}` 引用 `{tbl}` "
                        f"超过冻结上限 (允许 {frozen_sys_mock[mkey]}，当前第 {used_mock_quota[mkey]} 处)"
                    )
            else:
                rep.err(
                    f"[table_ownership] {rel_path}:{ln} 非 adapter.mock 类 `{fqcn}#{method}` 禁止引用 `{tbl}`"
                )


# --------------------------------------------------------------------------- 门禁 2：三方 DDL 一致性与指纹（复用 indexlib）
def _index_name_of(idx_spec: str) -> str:
    m = re.match(r"^(?:UNIQUE\s+)?(\w+)\(", idx_spec, re.I)
    return m.group(1).upper() if m else idx_spec.upper()


def _types_compatible(g_type: str, h_type: str, allowed_pairs: Set[Tuple[str, str]]) -> bool:
    gu = re.sub(r"\s+", " ", g_type).strip().upper()
    hu = re.sub(r"\s+", " ", h_type).strip().upper()
    if gu == hu:
        return True
    return (gu, hu) in allowed_pairs


def check_ddl_consistency(
    rep: Report,
    repo_root: Path = L.ROOT,
    exceptions: Optional[Dict[str, Any]] = None,
) -> None:
    exc = load_exceptions() if exceptions is None else exceptions

    gdir = repo_root / L.GAUSS_SRC_REL
    ddl_dir = repo_root / "database/ddl"
    h2_dir = repo_root / "backend/src/main/resources/db/h2"

    # 1) 复用共享核心：V1~V18 SHA-256 指纹校验 & GaussDB 镜像字节校验
    fps = exc.get("immutableMigrationSha256") or {}
    for err in L.check_immutable_fingerprints(repo_root, fps):
        rep.err(f"[ddl] {err}")
    for err in L.check_gaussdb_mirror(repo_root):
        rep.err(f"[ddl] {err}")

    # 2) 脚本版本号集合核对：gaussdb + database/ddl == h2
    g_names = {p.name for p in gdir.glob("V*.sql")} if gdir.exists() else set()
    ddl_names = {p.name for p in ddl_dir.glob("V*.sql")} if ddl_dir.exists() else set()
    h2_names = {p.name for p in h2_dir.glob("V*.sql")} if h2_dir.exists() else set()
    dba_scripts = set(exc.get("dbaDeliveredScripts") or [])
    for name in sorted(ddl_names - dba_scripts):
        rep.err(f"[ddl] database/ddl/{name} 未在 check_exceptions.json 的 dbaDeliveredScripts 中登记")
    combined_gauss_names = g_names | ddl_names
    for name in sorted(combined_gauss_names ^ h2_names):
        where = "gaussdb+ddl" if name in combined_gauss_names else "h2"
        rep.err(f"[ddl] 迁移脚本不对称: {name} 仅存在于 {where}")

    # 3) 合并结构对齐：db/gaussdb + database/ddl(V16,V18) vs db/h2（表、列、类型、主键、索引）
    g_tables = L.parse_sql_dirs([gdir, ddl_dir])
    h_tables = L.parse_sql_dirs([h2_dir])

    for tname in sorted(set(g_tables) - set(h_tables)):
        rep.err(f"[ddl] H2 缺少表 `{tname}`（gaussdb+ddl 中存在）")
    for tname in sorted(set(h_tables) - set(g_tables)):
        rep.err(f"[ddl] gaussdb+ddl 缺少表 `{tname}`（H2 中存在）")

    allowed_type_pairs: Set[Tuple[str, str]] = {
        (str(pair[0]).upper(), str(pair[1]).upper())
        for pair in (exc.get("allowedColumnTypePairs") or [])
        if isinstance(pair, list) and len(pair) == 2
    }
    allowed_idx_diffs: Dict[str, Dict[str, Dict[str, Any]]] = exc.get("allowedIndexDiffs") or {}

    for tname in sorted(set(g_tables) & set(h_tables)):
        gt, ht = g_tables[tname], h_tables[tname]
        if gt.pk.upper() != ht.pk.upper():
            rep.err(f"[ddl] 表 `{tname}` 主键不一致: gaussdb=`{gt.pk}`, h2=`{ht.pk}`")

        g_cols, h_cols = set(gt.columns), set(ht.columns)
        for col in sorted(g_cols - h_cols):
            rep.err(f"[ddl] 表 `{tname}` 在 H2 缺少列 `{col}`")
        for col in sorted(h_cols - g_cols):
            rep.err(f"[ddl] 表 `{tname}` 在 gaussdb+ddl 缺少列 `{col}`")
        for col in sorted(g_cols & h_cols):
            if not _types_compatible(gt.columns[col].type, ht.columns[col].type, allowed_type_pairs):
                rep.err(
                    f"[ddl] 表 `{tname}.{col}` 类型未在方言白名单中对齐:"
                    f" gaussdb=`{gt.columns[col].type}`, h2=`{ht.columns[col].type}`"
                )

        g_idx = {_index_name_of(ix): ix for ix in gt.indexes}
        h_idx = {_index_name_of(ix): ix for ix in ht.indexes}
        t_idx_allow = allowed_idx_diffs.get(tname) or {}

        for ix_name in sorted(set(g_idx) | set(h_idx)):
            gv = g_idx.get(ix_name)
            hv = h_idx.get(ix_name)
            if gv == hv:
                continue
            allow_entry = t_idx_allow.get(ix_name)
            if allow_entry and allow_entry.get("gauss") == gv and allow_entry.get("h2") == hv:
                continue
            rep.err(
                f"[ddl] 表 `{tname}` 索引 `{ix_name}` 不一致: gaussdb=`{gv}`, h2=`{hv}`"
            )


# --------------------------------------------------------------------------- 门禁 3：配置与前端 API 卫生（严格 Spring 绑定）
YAML_KEY_RE = re.compile(r'^(\s*)(?:"([^"]+)"|\'([^\']+)\'|([A-Za-z0-9_.-]+))\s*:(.*)$')
VALUE_ANNO_RE = re.compile(r'@Value\s*\(\s*"([^"]*)"\s*\)', re.S)
PLACEHOLDER_KEY_RE = re.compile(r"\$\{\s*([A-Za-z0-9_.-]+)")
ENV_GET_PROP_RE = re.compile(
    r'(?<!System\.)\b(?:getProperty|getRequiredProperty|containsProperty|bind)\s*\(\s*"([A-Za-z0-9_.-]+)"'
)
CONFIG_PROPS_RE = re.compile(
    r'@ConfigurationProperties\s*\((?:[^)]*(?:prefix|value)\s*=\s*)?"([A-Za-z0-9_.-]+)"'
)


def _strip_yaml_inline_comment(val: str) -> str:
    in_sq = False
    in_dq = False
    for idx, ch in enumerate(val):
        if ch == "'" and not in_dq:
            in_sq = not in_sq
        elif ch == '"' and not in_sq:
            in_dq = not in_dq
        elif ch == "#" and not in_sq and not in_dq and (idx == 0 or val[idx - 1].isspace()):
            return val[:idx].strip()
    return val.strip()


def _extract_yaml_leaf_keys(yml_text: str, prefix: str = "report.") -> Set[str]:
    """缩进感知 YAML 叶子键提取器，同时支持嵌套缩进键、引号键、点分键及带行尾注释的父键。"""
    parsed: List[Tuple[int, str, str]] = []
    for raw in yml_text.splitlines():
        stripped = raw.strip()
        if not stripped or stripped.startswith("#"):
            continue
        m = YAML_KEY_RE.match(raw)
        if not m:
            continue
        key = m.group(2) or m.group(3) or m.group(4)
        val = _strip_yaml_inline_comment(m.group(5))
        parsed.append((len(m.group(1)), key, val))

    leaves: Set[str] = set()
    stack: List[Tuple[int, str]] = []
    for idx, (indent, key, val) in enumerate(parsed):
        while stack and stack[-1][0] >= indent:
            stack.pop()
        stack.append((indent, key))
        next_indent = parsed[idx + 1][0] if idx + 1 < len(parsed) else -1
        is_container = val == "" and next_indent > indent
        if not is_container:
            full_key = ".".join(k for _, k in stack)
            if full_key.startswith(prefix):
                leaves.add(full_key)
    return leaves


def _kebab_to_camel(segment: str) -> str:
    parts = segment.split("-")
    return parts[0] + "".join(p[:1].upper() + p[1:] for p in parts[1:] if p)


def _strip_java_strings(src: str) -> str:
    """移除 Java 字符串字面量内容，防止 @ConfigurationProperties 类中的日志字符串被误判为字段绑定。"""
    out = list(src)
    i, n = 0, len(src)
    while i < n:
        if src.startswith('"""', i):
            j = src.find('"""', i + 3)
            j = n if j < 0 else j + 3
            for k in range(i + 3, min(j - 3, n)):
                if out[k] != "\n":
                    out[k] = " "
            i = j
        elif src[i] in "\"'":
            q = src[i]
            j = i + 1
            while j < n and src[j] != q:
                if src[j] == "\\":
                    j += 2
                    continue
                if out[j] != "\n":
                    out[j] = " "
                j += 1
            i = j + 1
        else:
            i += 1
    return "".join(out)


def _collect_spring_bound_keys(java_dir: Path) -> Tuple[Set[str], List[Tuple[str, str]]]:
    """扫描主 Java 代码中真实的 Spring 配置绑定：
    返回 (explicit_bound_keys, config_properties_classes[(prefix, stripped_class_source)])。
    严禁将普通字符串字面量、System.getProperty 或日志输出误判为 Spring 配置绑定。
    """
    explicit_keys: Set[str] = set()
    cfg_props_classes: List[Tuple[str, str]] = []
    for jf in L.java_files(java_dir):
        cleaned = L.strip_java_comments(L.read(jf))
        folded, _ = L.fold_java_string_concats(cleaned)
        for vm in VALUE_ANNO_RE.finditer(folded):
            for pm in PLACEHOLDER_KEY_RE.finditer(vm.group(1)):
                explicit_keys.add(pm.group(1))
        for em in ENV_GET_PROP_RE.finditer(folded):
            explicit_keys.add(em.group(1))
        for cm in CONFIG_PROPS_RE.finditer(folded):
            cfg_props_classes.append((cm.group(1), _strip_java_strings(folded)))
    return explicit_keys, cfg_props_classes


def _is_config_key_spring_bound(
    key: str,
    explicit_keys: Set[str],
    cfg_props_classes: List[Tuple[str, str]],
) -> bool:
    if key in explicit_keys:
        return True
    for pfx, cls_src in cfg_props_classes:
        if key.startswith(pfx + "."):
            segments = key[len(pfx) + 1:].split(".")
            # 逐段核对在声明了 @ConfigurationProperties 的类体中存在对应的字段/record 成员声明
            if all(
                re.search(
                    rf"(?:private|protected|public|final|[A-Za-z_][\w<>?\[\],]*)\s+{re.escape(_kebab_to_camel(seg))}\s*(?:[=;,)])",
                    cls_src,
                )
                for seg in segments
            ):
                return True
    return False


def check_config_and_api_hygiene(
    rep: Report,
    repo_root: Path = L.ROOT,
    exceptions: Optional[Dict[str, Any]] = None,
) -> None:
    exc = load_exceptions() if exceptions is None else exceptions
    dead_whitelist: Dict[str, Any] = exc.get("deadConfigKeys") or {}

    res_dir = repo_root / "backend/src/main/resources"
    java_dir = repo_root / "backend/src/main/java"

    defined_keys: Dict[str, List[str]] = {}
    if res_dir.exists():
        for yml in sorted(res_dir.glob("application*.yml")):
            for key in sorted(_extract_yaml_leaf_keys(L.read(yml), prefix="report.")):
                defined_keys.setdefault(key, []).append(yml.name)

    explicit_keys, cfg_props_classes = _collect_spring_bound_keys(java_dir)

    for key, files in sorted(defined_keys.items()):
        if _is_config_key_spring_bound(key, explicit_keys, cfg_props_classes):
            continue
        if key in dead_whitelist:
            continue
        rep.err(
            f"[config] 配置键 `{key}` ({', '.join(files)}) 在主 Java 代码中未做 Spring 绑定且未登记在 deadConfigKeys 白名单"
        )


def main() -> int:
    strict = "--strict" in sys.argv
    verbose = "-v" in sys.argv or "--verbose" in sys.argv
    rep = Report()
    cards = L.load_cards()
    check_cards(rep, cards, collect_symbols())
    check_anchors(rep, cards)
    check_staleness(rep, cards)
    if "--staged" in sys.argv:
        check_staged(rep, cards)
    check_unclaimed(rep, cards)
    check_rules(rep, cards)
    check_table_ownership(rep)
    check_ddl_consistency(rep)
    check_config_and_api_hygiene(rep)

    print(f"[index] 卡片 {len(cards)} 张；错误 {len(rep.errors)}；警告 {sum(len(v) for v in rep.warnings.values())}")
    for e in rep.errors:
        print(f"  ✗ {e}")
    for group, items in rep.warnings.items():
        print(f"  ⚠ {group}：{len(items)} 项")
        limit = len(items) if verbose else 5
        for it in items[:limit]:
            print(f"      - {it}")
        if len(items) > limit:
            print(f"      … 其余 {len(items) - limit} 项，加 -v 查看")
    return exit_code_for(rep, strict=strict)


if __name__ == "__main__":
    sys.exit(main())
