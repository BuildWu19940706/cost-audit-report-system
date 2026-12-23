#!/usr/bin/env python3
"""生成项目索引「机械层」到 docs/index/generated/。

用法：
  python3 tools/index/gen_index.py          # 重新生成
  python3 tools/index/gen_index.py --check  # 只检查是否最新（CI 用），过期则退出码 1

输出内容确定性排序、不含时间戳，保证无代码变化时生成结果不变。
"""
from __future__ import annotations

import difflib
import re
import sys
from collections import defaultdict
from pathlib import Path
from typing import Dict, List, Set

sys.path.insert(0, str(Path(__file__).resolve().parent))
import indexlib as L  # noqa: E402

HEADER = "<!-- 自动生成，请勿手改。重新生成：python3 tools/index/gen_index.py -->\n\n"
TABLE_RE = re.compile(r"\b((?:OOS_PC|SYS)_[A-Z0-9_]+)\b")


def esc(s: str) -> str:
    return s.replace("|", "\\|").replace("\n", " ")


# --------------------------------------------------------------------------- 数据收集
class Model:
    def __init__(self) -> None:
        self.endpoints = L.parse_endpoints()
        self.front = [L.parse_front_file(p) for p in L.front_files()]
        self.routes = L.parse_routes()
        self.tables = L.parse_sql_dir(L.SQL_GAUSS)
        self.cards = L.load_cards()
        self.rules = L.load_rules()
        self.main_classes = []
        for f in L.java_files(L.BACKEND_MAIN):
            src = L.read(f)
            for c in L.parse_java(f):
                self.main_classes.append((c, src))
        self.test_classes = []
        for f in L.java_files(L.BACKEND_TEST):
            src = L.read(f)
            for c in L.parse_java(f):
                self.test_classes.append((c, src))
        # 端点索引：规范化路径 → 端点
        self.ep_by_norm: Dict[str, List[L.Endpoint]] = defaultdict(list)
        for e in self.endpoints:
            self.ep_by_norm[(e.http, L.norm_api_path(e.path))].append(e)
        # 前端调用反查
        self.callers: Dict[tuple, List[str]] = defaultdict(list)
        for ff in self.front:
            for c in ff.api_calls:
                key = (c.http, c.norm)
                self.callers[key].append(f"{L.rel(ff.path)}#{c.enclosing or '?'}")

    def match_endpoint(self, http: str, norm: str) -> List[L.Endpoint]:
        hit = self.ep_by_norm.get((http, norm))
        if hit:
            return hit
        # 前端可能把可变段拼在字符串中，退化为按段数 + 固定段匹配
        segs = norm.split("/")
        out = []
        for (h, p), eps in self.ep_by_norm.items():
            if h != http:
                continue
            ps = p.split("/")
            if len(ps) == len(segs) and all(a == b or a == "{}" or b == "{}" for a, b in zip(ps, segs)):
                out.extend(eps)
        return out


# --------------------------------------------------------------------------- 各清单
def gen_api(m: Model) -> str:
    out = [HEADER, "# API 端点清单\n\n",
           f"共 {len(m.endpoints)} 个端点。统一前缀 `{L.API_PREFIX}`，前端 axios baseURL 已包含该前缀。\n\n",
           "「下游调用」为处理方法体内对 *Service / *Adapter 等组件的调用；「前端调用方」格式为 `文件#所在函数`。\n\n"]
    by_ctrl: Dict[str, List[L.Endpoint]] = defaultdict(list)
    for e in m.endpoints:
        by_ctrl[f"{e.controller}|{L.rel(e.file)}"].append(e)
    for key in sorted(by_ctrl):
        ctrl, f = key.split("|")
        out.append(f"## {ctrl}\n\n文件：`{f}`\n\n| HTTP | 路径 | 处理方法 | 下游调用 | 前端调用方 |\n|---|---|---|---|---|\n")
        for e in sorted(by_ctrl[key], key=lambda x: (x.path, x.http)):
            norm = L.norm_api_path(e.path)
            callers = set()
            for (h, n), cs in m.callers.items():
                if h == e.http and e in m.match_endpoint(h, n):
                    callers.update(cs)
            out.append(f"| {e.http} | `{e.path}` | `{e.controller}#{e.method}` | "
                       f"{'<br>'.join(f'`{c}`' for c in e.calls) or '—'} | "
                       f"{'<br>'.join(f'`{c}`' for c in sorted(callers)) or '—'} |\n")
        out.append("\n")
    return "".join(out)


def gen_frontend(m: Model) -> str:
    out = [HEADER, "# 前端索引\n\n## 路由\n\n| 路径 | 页面 | 标题 |\n|---|---|---|\n"]
    for p, target, title in m.routes:
        out.append(f"| `{p}` | {f'`{target}`' if target.startswith('frontend') else target} | {title} |\n")
    out.append("\n## 文件明细\n\n")
    unmatched = []
    for ff in m.front:
        if not (ff.functions or ff.api_calls or ff.components):
            continue
        out.append(f"### {L.rel(ff.path)}\n\n")
        if ff.components:
            out.append("- 引用组件：" + "、".join(f"`{c}`" for c in ff.components) + "\n")
        fns = [f.name for f in ff.functions if f.kind != "computed"]
        comps = [f.name for f in ff.functions if f.kind == "computed"]
        if fns:
            out.append("- 函数：" + "、".join(f"`{x}`" for x in fns) + "\n")
        if comps:
            out.append("- 计算属性：" + "、".join(f"`{x}`" for x in comps) + "\n")
        if ff.api_calls:
            out.append("\n| 所在函数 | HTTP | 请求路径 | 后端处理方法 |\n|---|---|---|---|\n")
            for c in ff.api_calls:
                eps = m.match_endpoint(c.http, c.norm)
                target = "<br>".join(sorted({f"`{e.controller}#{e.method}`" for e in eps}))
                if not target:
                    target = "⚠ 未匹配"
                    unmatched.append(f"{L.rel(ff.path)}#{c.enclosing} {c.http} {c.raw}")
                out.append(f"| `{c.enclosing or '?'}` | {c.http} | `{esc(c.raw)}` | {target} |\n")
        out.append("\n")
    if unmatched:
        out.append("## ⚠ 未匹配到后端端点的前端调用\n\n" + "".join(f"- `{esc(u)}`\n" for u in unmatched) + "\n")
    return "".join(out)


def gen_backend(m: Model) -> str:
    out = [HEADER, "# 后端类与方法大纲\n\n",
           "每个方法列出：可见性、方法名、方法体内引用的数据表、对其他组件的调用。用 `类名#方法名` 在代码中 grep 定位。\n\n"]
    by_pkg: Dict[str, list] = defaultdict(list)
    for c, src in m.main_classes:
        by_pkg[c.package].append((c, src))
    for pkg in sorted(by_pkg):
        out.append(f"## {pkg}\n\n")
        for c, src in sorted(by_pkg[pkg], key=lambda x: (L.rel(x[0].file), x[0].parent or "", x[0].name)):
            stereo = ",".join(sorted(set(re.findall(r"@(RestController|Service|Component|Repository|Configuration)\b", c.annotations))))
            title = f"{c.parent}.{c.name}" if c.parent else c.name
            out.append(f"### {title}\n\n`{L.rel(c.file)}` · {c.kind}{' · @' + stereo if stereo else ''} · {len(c.methods)} 个方法\n\n")
            if not c.methods:
                continue
            out.append("| 方法 | 可见性 | 涉及表 | 跨组件调用 |\n|---|---|---|---|\n")
            seen: Dict[str, int] = defaultdict(int)
            for meth in c.methods:
                body = src[meth.start: meth.end]
                tables = sorted(set(TABLE_RE.findall(body)) & set(m.tables))
                calls = sorted({f"{a}.{b}" for a, b in L.CALL_RE.findall(body)})
                seen[meth.name] += 1
                name = meth.name + (f" (重载{seen[meth.name]})" if seen[meth.name] > 1 else "")
                out.append(f"| `{name}` | {meth.visibility} | {', '.join(tables) or '—'} | "
                           f"{', '.join(f'`{x}`' for x in calls) or '—'} |\n")
            out.append("\n")
    return "".join(out)


def gen_db(m: Model) -> str:
    users: Dict[str, Set[str]] = defaultdict(set)
    for c, src in m.main_classes:
        if c.parent:
            continue
        for t in set(TABLE_RE.findall(src)):
            users[t].add(c.name)
    out = [HEADER, "# 数据库表索引\n\n",
           f"来源：`{L.rel(L.SQL_GAUSS)}` 下 Flyway 脚本按版本叠加后的最终状态（H2 脚本为镜像）。共 {len(m.tables)} 张表。\n\n",
           "## 总览\n\n| 表 | 说明 | 引入版本 | 列数 | 引用的 Java 类 |\n|---|---|---|---|---|\n"]
    for name in sorted(m.tables):
        t = m.tables[name]
        out.append(f"| [{name}](#{name.lower()}) | {esc(t.comment.split(' - ')[0])} | {t.since} | {len(t.columns)} | "
                   f"{', '.join(sorted(users.get(name, []))) or '—'} |\n")
    out.append("\n## 表结构\n\n")
    for name in sorted(m.tables):
        t = m.tables[name]
        out.append(f"### {name}\n\n{esc(t.comment)}\n\n")
        if t.pk:
            out.append(f"- 主键：`{t.pk}`\n")
        if t.indexes:
            out.append("- 索引：" + "；".join(f"`{i}`" for i in t.indexes) + "\n")
        out.append("\n| 列 | 类型 | 引入 | 说明 |\n|---|---|---|---|\n")
        for c in t.columns.values():
            out.append(f"| `{c.name}` | {esc(c.type)} | {c.since} | {esc(c.comment)} |\n")
        out.append("\n")
    return "".join(out)


def gen_anchors(m: Model) -> Dict[str, List[tuple]]:
    res: Dict[str, List[tuple]] = defaultdict(list)
    files = L.java_files(L.BACKEND_MAIN) + L.java_files(L.BACKEND_TEST) + L.front_files()
    for f in files:
        for ln, feats, rules, sym in L.parse_anchors(f):
            for ft in feats:
                res[ft].append((L.rel(f), sym, rules))
    return res


def gen_anchors_md(anchors: Dict[str, List[tuple]], m: Model) -> str:
    card_ids = {c.id for c in m.cards}
    out = [HEADER, "# 代码锚点反查\n\n",
           "由代码中的 `@feature <卡片id> [@rule 编号...]` 注释生成。用于从功能卡片反查具体实现位置。\n\n"]
    if not anchors:
        out.append("_暂无锚点。_\n")
    for ft in sorted(anchors):
        flag = "" if ft in card_ids else " ⚠ 无对应卡片"
        out.append(f"## {ft}{flag}\n\n| 文件 | 符号 | 规则 |\n|---|---|---|\n")
        for f, sym, rules in sorted(anchors[ft]):
            out.append(f"| `{f}` | `{sym or '?'}` | {', '.join(rules) or '—'} |\n")
        out.append("\n")
    return "".join(out)


def gen_rules(m: Model, anchors: Dict[str, List[tuple]]) -> str:
    ids = [r.id for r in m.rules]
    id_re = re.compile(r"(?<![A-Za-z0-9_])(" + "|".join(sorted(map(re.escape, ids), key=len, reverse=True)) + r")(?![0-9])") if ids else None
    code_hits: Dict[str, Set[str]] = defaultdict(set)
    if id_re:
        for f in L.java_files(L.BACKEND_MAIN) + L.front_files():
            for rid in set(id_re.findall(L.read(f))):
                code_hits[rid].add(L.rel(f))
    test_hits: Dict[str, Set[str]] = defaultdict(set)
    if id_re:
        for c, src in m.test_classes:
            for meth in c.methods:
                seg = src[meth.start: meth.end]  # 含方法注解、方法名与方法体
                for rid in set(id_re.findall(seg)):
                    test_hits[rid].add(f"{c.name}#{meth.name}")
    card_hits: Dict[str, Set[str]] = defaultdict(set)
    for c in m.cards:
        for r in c.rules:
            card_hits[r].add(c.id)
    for ft, items in anchors.items():
        for _, _, rules in items:
            for r in rules:
                card_hits[r].add(ft)
    out = [HEADER, "# 规则覆盖矩阵\n\n",
           f"规则来源：`{L.rel(L.RULES_CSV)}`（活文档，新增规则在此续编号）。共 {len(m.rules)} 条。\n\n",
           "- 卡片：在卡片 frontmatter `rules` 或代码锚点 `@rule` 中认领该编号的功能卡片\n",
           "- 代码出现：主代码中直接出现该编号的文件数（单字母前缀编号可能含误报，仅供参考）\n",
           "- 测试：测试方法名或方法体中出现该编号的测试\n\n"]
    no_card = [r.id for r in m.rules if not card_hits.get(r.id)]
    no_test = [r.id for r in m.rules if not test_hits.get(r.id)]
    out.append(f"## 缺口概览\n\n- 未被任何卡片认领：{len(no_card)} 条\n- 无测试引用：{len(no_test)} 条\n\n")
    unknown = sorted(set(card_hits) - set(ids))
    if unknown:
        out.append("⚠ 卡片/锚点引用了规则清单中不存在的编号：" + "、".join(f"`{u}`" for u in unknown) + "\n\n")
    out.append("## 明细\n\n| 编号 | 功能或场景 | 卡片 | 代码出现 | 测试 |\n|---|---|---|---|---|\n")
    for r in m.rules:
        out.append(f"| {r.id} | {esc(r.title)} | {', '.join(sorted(card_hits.get(r.id, []))) or '❌'} | "
                   f"{len(code_hits.get(r.id, []))} | {'<br>'.join(sorted(test_hits.get(r.id, []))) or '❌'} |\n")
    return "".join(out)


def gen_features(m: Model) -> str:
    out = [HEADER, "# 功能卡片目录\n\n"]
    if not m.cards:
        out.append("_暂无卡片。卡片模板见 `docs/index/features/_TEMPLATE.md`。_\n")
        return "".join(out)
    out.append("| id | 名称 | 关联文件数 | 规则 |\n|---|---|---|---|\n")
    for c in m.cards:
        out.append(f"| [{c.id}](../features/{c.path.name}) | {c.title} | {len(c.files)} | {', '.join(c.rules) or '—'} |\n")
    return "".join(out)


# --------------------------------------------------------------------------- 入口
def build() -> Dict[str, str]:
    m = Model()
    anchors = gen_anchors(m)
    return {
        "features.md": gen_features(m),
        "api.md": gen_api(m),
        "frontend.md": gen_frontend(m),
        "backend.md": gen_backend(m),
        "db.md": gen_db(m),
        "anchors.md": gen_anchors_md(anchors, m),
        "rule-coverage.md": gen_rules(m, anchors),
    }


def write_or_check(outputs: Dict[str, str], gen_dir: Path, check: bool = False) -> int:
    gen_dir.mkdir(parents=True, exist_ok=True)
    stale: List[str] = []
    diffs: List[str] = []
    for name, content in sorted(outputs.items()):
        p = gen_dir / name
        old = p.read_text(encoding="utf-8") if p.exists() else None
        if old != content:
            stale.append(name)
            if check:
                old_lines = (old or "").splitlines(keepends=True)
                new_lines = content.splitlines(keepends=True)
                udiff = list(difflib.unified_diff(old_lines, new_lines, fromfile=f"existing/{name}", tofile=f"generated/{name}", n=2))
                if len(udiff) > 40:
                    diffs.append("".join(udiff[:40]) + f"... ({len(udiff) - 40} more diff lines)\n")
                else:
                    diffs.append("".join(udiff))
            else:
                p.write_text(content, encoding="utf-8")
    for p in sorted(gen_dir.glob("*.md")):
        if p.name not in outputs:
            stale.append(p.name)
            if check:
                diffs.append(f"--- existing/{p.name}\n+++ /dev/null\n")
            else:
                p.unlink()
    if check:
        if stale:
            print("索引机械层已过期：" + ", ".join(stale))
            for d in diffs:
                if d:
                    print(d, end="")
            print("请运行 python3 tools/index/gen_index.py")
            return 1
        print("索引机械层为最新。")
        return 0
    try:
        rel_dir = gen_dir.resolve().relative_to(L.ROOT.resolve()).as_posix()
    except ValueError:
        rel_dir = str(gen_dir)
    print(f"已生成 {len(outputs)} 个文件到 {rel_dir}" + (f"（更新：{', '.join(stale)}）" if stale else "（无变化）"))
    return 0


def main() -> int:
    check = "--check" in sys.argv
    outputs = build()
    return write_or_check(outputs, L.GENERATED_DIR, check=check)


if __name__ == "__main__":
    sys.exit(main())
