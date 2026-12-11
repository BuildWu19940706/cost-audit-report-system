#!/usr/bin/env python3
"""校验功能卡片（语义层）与代码是否一致。

用法：
  python3 tools/index/check_index.py            # 全量检查
  python3 tools/index/check_index.py --staged   # pre-commit 模式：额外检查本次暂存的改动是否同步了卡片
  python3 tools/index/check_index.py --strict   # 警告也视为失败（CI 用）
  python3 tools/index/check_index.py -v         # 输出警告明细

错误（阻断提交）：卡片 frontmatter 缺失、关联文件不存在、引用的符号已不存在、锚点指向不存在的卡片。
警告（提示）：卡片可能过期、改了代码没改卡片、端点未被卡片认领、SQL 镜像不一致、引用未登记的规则编号。
"""
from __future__ import annotations

import json
import re
import sys
from pathlib import Path
from typing import Dict, List, Set

sys.path.insert(0, str(Path(__file__).resolve().parent))
import indexlib as L  # noqa: E402

SYMBOL_RE = re.compile(r"`([A-Za-z_][\w.\-/]*?)#([A-Za-z_]\w*)`")


class Report:
    def __init__(self) -> None:
        self.errors: List[str] = []
        self.warnings: Dict[str, List[str]] = {}

    def err(self, msg: str) -> None:
        self.errors.append(msg)

    def warn(self, group: str, msg: str) -> None:
        self.warnings.setdefault(group, []).append(msg)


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


EXCEPTION_FILE = L.ROOT / "tools/index/check_exceptions.json"


def load_exceptions() -> Dict[str, List[str]]:
    """读取人工例外清单（不存在的文件视为空清单）。"""
    if not EXCEPTION_FILE.exists():
        return {}
    try:
        data = json.loads(EXCEPTION_FILE.read_text(encoding="utf-8"))
        return data if isinstance(data, dict) else {}
    except json.JSONDecodeError as exc:
        print(f"[index] 例外清单 JSON 解析失败，按空清单处理: {exc}")
        return {}


def check_sql_mirrors(rep: Report) -> None:
    g = {p.name: L.read(p) for p in L.SQL_GAUSS.glob("V*.sql")}
    d = {p.name: L.read(p) for p in L.SQL_DEPLOY.glob("V*.sql")}
    h = {p.name for p in L.SQL_H2.glob("V*.sql")}
    h2_only = set(load_exceptions().get("h2OnlyScripts", []))
    for name in sorted(set(g) | set(d)):
        if name not in d:
            rep.warn("SQL 镜像不一致", f"database/gaussdb 缺少 {name}")
        elif name not in g:
            rep.warn("SQL 镜像不一致", f"backend/.../db/gaussdb 缺少 {name}")
        elif g[name] != d[name]:
            rep.warn("SQL 镜像不一致", f"{name} 在 database/gaussdb 与 backend/.../db/gaussdb 内容不同")
    for name in sorted(set(g) ^ h):
        if name in h2_only and name in h:
            continue
        rep.warn("SQL 镜像不一致", f"{name} 仅存在于 {'gaussdb' if name in g else 'h2'} 目录")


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
    check_sql_mirrors(rep)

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
    if rep.errors or (strict and rep.warnings):
        return 1
    return 0


if __name__ == "__main__":
    sys.exit(main())
