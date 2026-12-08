"""项目索引共享解析库（仅依赖 Python 3.9 标准库）。

提供：Java / Vue / TS / SQL 的轻量解析、功能卡片读取、规则清单读取。
解析是基于正则与括号配对的近似实现，目标是「足够准确地定位」，而非完整语法分析。
"""
from __future__ import annotations

import csv
import re
import subprocess
from dataclasses import dataclass, field
from pathlib import Path
from typing import Dict, List, Optional, Tuple

ROOT = Path(__file__).resolve().parents[2]
BACKEND_MAIN = ROOT / "backend/src/main/java"
BACKEND_TEST = ROOT / "backend/src/test/java"
FRONTEND_SRC = ROOT / "frontend/src"
SQL_GAUSS = ROOT / "backend/src/main/resources/db/gaussdb"
SQL_H2 = ROOT / "backend/src/main/resources/db/h2"
SQL_DEPLOY = ROOT / "database/gaussdb"
INDEX_DIR = ROOT / "docs/index"
FEATURES_DIR = INDEX_DIR / "features"
GENERATED_DIR = INDEX_DIR / "generated"
RULES_CSV = ROOT / "docs/requirements/02_详细设计与数据字典/需求与验收追踪矩阵.csv"
API_PREFIX = "/api/v1"


def rel(p: Path) -> str:
    return p.resolve().relative_to(ROOT).as_posix()


def read(p: Path) -> str:
    return p.read_text(encoding="utf-8-sig", errors="replace").replace("\r\n", "\n")


# --------------------------------------------------------------------------- 源码遮罩
def mask_c_like(src: str) -> str:
    """把注释与字符串字面量替换为空格（保留换行与长度），便于做括号配对。"""
    out = list(src)
    i, n = 0, len(src)
    while i < n:
        c = src[i]
        nxt = src[i + 1] if i + 1 < n else ""
        if c == "/" and nxt == "/":
            j = src.find("\n", i)
            j = n if j < 0 else j
            for k in range(i, j):
                out[k] = " "
            i = j
        elif c == "/" and nxt == "*":
            j = src.find("*/", i + 2)
            j = n if j < 0 else j + 2
            for k in range(i, j):
                if out[k] != "\n":
                    out[k] = " "
            i = j
        elif src.startswith('"""', i):
            j = src.find('"""', i + 3)
            j = n if j < 0 else j + 3
            for k in range(i + 3, j - 3):
                if out[k] != "\n":
                    out[k] = " "
            i = j
        elif c in "\"'`":
            q = c
            j = i + 1
            while j < n and src[j] != q:
                if src[j] == "\\":
                    j += 1
                elif src[j] == "\n" and q != "`":
                    break
                j += 1
            for k in range(i + 1, min(j, n)):
                if out[k] != "\n":
                    out[k] = " "
            i = j + 1
        else:
            i += 1
    return "".join(out)


def line_of(src: str, pos: int) -> int:
    return src.count("\n", 0, pos) + 1


# --------------------------------------------------------------------------- Java
@dataclass
class JavaMethod:
    name: str
    start: int
    end: int
    annotations: str
    signature: str
    visibility: str


@dataclass
class JavaClass:
    name: str
    kind: str
    file: Path
    package: str
    annotations: str
    methods: List[JavaMethod] = field(default_factory=list)
    parent: Optional[str] = None


CLASS_RE = re.compile(r"\b(class|interface|enum|record)\s+([A-Z]\w*)[^;{]*\{")
METHOD_RE = re.compile(
    r"((?:@\w+(?:\([^)]*\))?\s*)*)"
    r"((?:(?:public|protected|private|static|final|synchronized|abstract|default|native)\s+)*)"
    r"(?:<[^>{};]+>\s*)?"
    r"([\w.$]+(?:\s*<[^{};]*?>)?(?:\[\])*\s+)?"
    r"([a-zA-Z_]\w*)\s*\(([^;{}]*)\)\s*(?:throws\s+[\w.,\s]+)?\{"
)
KEYWORDS = {"if", "for", "while", "switch", "catch", "synchronized", "return", "new", "else", "try", "do"}


def _match_brace(masked: str, open_pos: int) -> int:
    depth = 0
    for i in range(open_pos, len(masked)):
        ch = masked[i]
        if ch == "{":
            depth += 1
        elif ch == "}":
            depth -= 1
            if depth == 0:
                return i
    return len(masked) - 1


def parse_java(path: Path) -> List[JavaClass]:
    src = read(path)
    masked = mask_c_like(src)
    pkg_m = re.search(r"^\s*package\s+([\w.]+)\s*;", masked, re.M)
    pkg = pkg_m.group(1) if pkg_m else ""
    classes: List[JavaClass] = []

    def scan_body(body_start: int, body_end: int, cls: JavaClass) -> None:
        i = body_start
        while i < body_end:
            # 跳过嵌套块：寻找下一个声明
            cm = CLASS_RE.search(masked, i, body_end)
            mm = METHOD_RE.search(masked, i, body_end)
            cands = [m for m in (cm, mm) if m]
            if not cands:
                break
            m = min(cands, key=lambda x: x.start())
            # 必须位于当前类体的直接层级
            depth = masked.count("{", body_start, m.start()) - masked.count("}", body_start, m.start())
            if depth != 0:
                # 位于某个嵌套块中，跳到该块结束
                i = m.end()
                continue
            open_pos = m.end() - 1
            close = _match_brace(masked, open_pos)
            if m is cm:
                inner = JavaClass(cm.group(2), cm.group(1), path, pkg, _annos_before(src, masked, cm.start()), parent=cls.name)
                classes.append(inner)
                scan_body(open_pos + 1, close, inner)
            else:
                name = mm.group(4)
                if name not in KEYWORDS and (mm.group(3) or name == cls.name):
                    vis = "public" if "public" in (mm.group(2) or "") else (
                        "private" if "private" in (mm.group(2) or "") else (
                            "protected" if "protected" in (mm.group(2) or "") else "package"))
                    ann = src[mm.start(): mm.start() + len(mm.group(1) or "")]
                    sig = re.sub(r"\s+", " ", src[mm.start() + len(mm.group(1) or ""): open_pos]).strip()
                    cls.methods.append(JavaMethod(name, mm.start(), close, ann, sig, vis))
            i = close + 1

    for cm in CLASS_RE.finditer(masked):
        depth = masked.count("{", 0, cm.start()) - masked.count("}", 0, cm.start())
        if depth != 0:
            continue
        open_pos = cm.end() - 1
        close = _match_brace(masked, open_pos)
        top = JavaClass(cm.group(2), cm.group(1), path, pkg, _annos_before(src, masked, cm.start()))
        classes.append(top)
        scan_body(open_pos + 1, close, top)
    return classes


def _annos_before(src: str, masked: str, pos: int) -> str:
    # 向前截取紧邻的注解行
    start = masked.rfind(";", 0, pos)
    start = max(start, masked.rfind("}", 0, pos), masked.rfind("{", 0, pos))
    return src[start + 1: pos]


def java_files(base: Path) -> List[Path]:
    return sorted(base.rglob("*.java")) if base.exists() else []


# --------------------------------------------------------------------------- Spring 端点
MAPPING_RE = re.compile(r"@(Get|Post|Put|Patch|Delete|Request)Mapping\s*(?:\(([^)]*)\))?")


def _mapping_paths(arg: Optional[str]) -> List[str]:
    if not arg:
        return [""]
    paths = re.findall(r'"([^"]*)"', arg)
    return paths or [""]


def _mapping_method(kind: str, arg: Optional[str]) -> str:
    if kind != "Request":
        return kind.upper()
    m = re.search(r"RequestMethod\.(\w+)", arg or "")
    return m.group(1) if m else "ANY"


@dataclass
class Endpoint:
    http: str
    path: str
    controller: str
    method: str
    file: Path
    calls: List[str]


CALL_RE = re.compile(r"\b([a-z]\w*(?:Service|Adapter|Resolver|Assembler|Migrator))\.(\w+)\s*\(")


def parse_endpoints() -> List[Endpoint]:
    eps: List[Endpoint] = []
    for f in java_files(BACKEND_MAIN):
        src = read(f)
        if "@RestController" not in src and "@Controller" not in src:
            continue
        for cls in parse_java(f):
            if cls.parent:
                continue
            base = [""]
            for m in MAPPING_RE.finditer(cls.annotations):
                if m.group(1) == "Request":
                    base = _mapping_paths(m.group(2))
            for meth in cls.methods:
                for m in MAPPING_RE.finditer(meth.annotations):
                    body = src[meth.start: meth.end]
                    calls = sorted({f"{c}.{n}" for c, n in CALL_RE.findall(body)})
                    for b in base:
                        for p in _mapping_paths(m.group(2)):
                            eps.append(Endpoint(_mapping_method(m.group(1), m.group(2)), (b + p) or "/",
                                                cls.name, meth.name, f, calls))
    return eps


def norm_api_path(p: str) -> str:
    p = re.sub(r"\$\{[^}]*\}", "{}", p)
    p = p.split("?")[0]
    if p.startswith(API_PREFIX):
        p = p[len(API_PREFIX):]
    p = re.sub(r"\{[^}]*\}", "{}", p)
    return p.rstrip("/") or "/"


# --------------------------------------------------------------------------- 前端
@dataclass
class FrontFn:
    name: str
    kind: str
    line: int


@dataclass
class ApiCall:
    http: str
    raw: str
    norm: str
    enclosing: str


@dataclass
class FrontFile:
    path: Path
    functions: List[FrontFn]
    api_calls: List[ApiCall]
    components: List[str]


FN_PATTERNS = [
    (re.compile(r"^\s*(?:export\s+)?(?:async\s+)?function\s+(\w+)"), "function"),
    (re.compile(r"^\s*(?:export\s+)?const\s+(\w+)\s*=\s*(?:async\s*)?(?:\([^)]*\)|\w+)\s*(?::\s*[^=]+)?=>"), "function"),
    (re.compile(r"^\s*(?:export\s+)?const\s+(\w+)\s*=\s*(?:async\s+)?function\b"), "function"),
    (re.compile(r"^\s*(?:export\s+)?const\s+(\w+)\s*=\s*computed\b"), "computed"),
    (re.compile(r"^\s{2,}(?:async\s+)?(\w+)\s*\([^)]*\)\s*(?::\s*[^{]+)?\{\s*$"), "method"),
]
API_CALL_RE = re.compile(r"\bapi\.(get|post|put|patch|delete)\s*(?:<[^>]*>)?\(\s*([`'\"])(.*?)\2", re.S)
COMP_IMPORT_RE = re.compile(r"import\s+(\w+)\s+from\s+['\"]([^'\"]+\.vue)['\"]")
JS_KEYWORDS = KEYWORDS | {"function", "catch", "constructor"}


def parse_front_file(path: Path) -> FrontFile:
    src = read(path)
    lines = src.split("\n")
    fns: List[FrontFn] = []
    for idx, line in enumerate(lines, 1):
        for rx, kind in FN_PATTERNS:
            m = rx.match(line)
            if m and m.group(1) not in JS_KEYWORDS:
                fns.append(FrontFn(m.group(1), kind, idx))
                break
    calls: List[ApiCall] = []
    for m in API_CALL_RE.finditer(src):
        ln = line_of(src, m.start())
        encl = ""
        for fn in fns:
            if fn.line <= ln and fn.kind != "computed":
                encl = fn.name
        raw = m.group(3)
        for variant in _expand_ternary(raw):
            calls.append(ApiCall(m.group(1).upper(), raw, norm_api_path(variant), encl))
    comps = [f"{n} ← {p}" for n, p in COMP_IMPORT_RE.findall(src)]
    return FrontFile(path, fns, calls, comps)


TERNARY_RE = re.compile(r"\$\{[^}?]*\?\s*'([^']*)'\s*:\s*'([^']*)'\s*\}")


def _expand_ternary(raw: str) -> List[str]:
    """把 `${x ? 'a' : 'b'}` 展开为两条候选路径，提升端点匹配精度。"""
    m = TERNARY_RE.search(raw)
    if not m:
        return [raw]
    out = []
    for alt in (m.group(1), m.group(2)):
        out.extend(_expand_ternary(raw[:m.start()] + alt + raw[m.end():]))
    return out


def front_files() -> List[Path]:
    if not FRONTEND_SRC.exists():
        return []
    return sorted([p for p in FRONTEND_SRC.rglob("*") if p.suffix in (".vue", ".ts") and not p.name.endswith(".d.ts")])


ROUTE_RE = re.compile(r"path:\s*'([^']+)'(?:(?!path:).)*?(?:import\('([^']+)'\)|redirect:\s*'([^']+)')(?:(?!path:).)*?(?:title:\s*'([^']+)')?", re.S)


def parse_routes() -> List[Tuple[str, str, str]]:
    f = FRONTEND_SRC / "router/index.ts"
    if not f.exists():
        return []
    out = []
    src = read(f)
    for block in re.split(r"\n\s*\{", src):
        pm = re.search(r"path:\s*'([^']+)'", block)
        if not pm:
            continue
        im = re.search(r"import\('([^']+)'\)", block)
        rm = re.search(r"redirect:\s*'([^']+)'", block)
        tm = re.search(r"title:\s*'([^']+)'", block)
        target = ("frontend/src/" + im.group(1).replace("../", "")) if im else (f"→ 重定向 {rm.group(1)}" if rm else "")
        out.append((pm.group(1), target, tm.group(1) if tm else ""))
    return out


# --------------------------------------------------------------------------- SQL
@dataclass
class Column:
    name: str
    type: str
    comment: str = ""
    since: str = ""


@dataclass
class Table:
    name: str
    since: str
    comment: str = ""
    columns: Dict[str, Column] = field(default_factory=dict)
    indexes: List[str] = field(default_factory=list)
    pk: str = ""


def _split_sql(src: str) -> List[str]:
    out, buf, q = [], [], False
    i = 0
    lines = [l for l in src.split("\n") if not l.strip().startswith("--")]
    s = "\n".join(lines)
    while i < len(s):
        c = s[i]
        if c == "'":
            q = not q
        if c == ";" and not q:
            out.append("".join(buf).strip())
            buf = []
        else:
            buf.append(c)
        i += 1
    if "".join(buf).strip():
        out.append("".join(buf).strip())
    return out


def _vkey(p: Path) -> Tuple[int, str]:
    m = re.match(r"V(\d+)__", p.name)
    return (int(m.group(1)) if m else 0, p.name)


def parse_sql_dir(d: Path) -> Dict[str, Table]:
    tables: Dict[str, Table] = {}
    for f in sorted(d.glob("V*.sql"), key=_vkey):
        ver = f.name.split("__")[0]
        for st in _split_sql(read(f)):
            u = re.sub(r"\s+", " ", st).strip()
            m = re.match(r"CREATE TABLE (?:IF NOT EXISTS )?(\w+)\s*\((.*)\)\s*$", st, re.S | re.I)
            if m:
                t = tables.setdefault(m.group(1).upper(), Table(m.group(1).upper(), ver))
                for line in _split_cols(m.group(2)):
                    line = line.strip()
                    if not line:
                        continue
                    if re.match(r"(CONSTRAINT|PRIMARY KEY|UNIQUE|FOREIGN KEY|CHECK)\b", line, re.I):
                        pk = re.search(r"PRIMARY KEY\s*\(([^)]*)\)", line, re.I)
                        if pk:
                            t.pk = pk.group(1).replace(" ", "")
                        continue
                    parts = line.split(None, 1)
                    cname = parts[0].strip('"').upper()
                    ctype = re.split(r"\s+(?:DEFAULT|NOT|NULL|PRIMARY|GENERATED|CONSTRAINT|UNIQUE)\b", parts[1] if len(parts) > 1 else "", flags=re.I)[0].strip()
                    t.columns.setdefault(cname, Column(cname, ctype, since=ver))
                continue
            m = re.match(r"ALTER TABLE (?:IF EXISTS )?(\w+) ADD COLUMN (?:IF NOT EXISTS )?(\w+) (.*)$", u, re.I)
            if m:
                t = tables.setdefault(m.group(1).upper(), Table(m.group(1).upper(), ver))
                ctype = re.split(r"\s+(?:DEFAULT|NOT|NULL)\b", m.group(3), flags=re.I)[0].strip()
                t.columns.setdefault(m.group(2).upper(), Column(m.group(2).upper(), ctype, since=ver))
                continue
            m = re.match(r"ALTER TABLE (?:IF EXISTS )?(\w+) DROP COLUMN (?:IF EXISTS )?(\w+)", u, re.I)
            if m and m.group(1).upper() in tables:
                tables[m.group(1).upper()].columns.pop(m.group(2).upper(), None)
                continue
            m = re.match(r"ALTER TABLE (?:IF EXISTS )?(\w+) ALTER COLUMN (\w+) (?:SET DATA )?TYPE (.*)$", u, re.I)
            if m and m.group(1).upper() in tables:
                c = tables[m.group(1).upper()].columns.get(m.group(2).upper())
                if c:
                    c.type = m.group(3).strip()
                continue
            m = re.match(r"DROP TABLE (?:IF EXISTS )?(\w+)", u, re.I)
            if m:
                tables.pop(m.group(1).upper(), None)
                continue
            m = re.match(r"CREATE (UNIQUE )?INDEX (?:IF NOT EXISTS )?(\w+) ON (\w+)\s*(?:USING \w+\s*)?\((.*)\)", u, re.I)
            if m:
                t = tables.get(m.group(3).upper())
                if t:
                    t.indexes.append(f"{'UNIQUE ' if m.group(1) else ''}{m.group(2)}({m.group(4).replace(' ', '')})")
                continue
            m = re.match(r"COMMENT ON TABLE (\w+) IS '(.*)'$", u, re.I | re.S)
            if m and m.group(1).upper() in tables:
                tables[m.group(1).upper()].comment = m.group(2).replace("''", "'")
                continue
            m = re.match(r"COMMENT ON COLUMN (\w+)\.(\w+) IS '(.*)'$", u, re.I | re.S)
            if m and m.group(1).upper() in tables:
                c = tables[m.group(1).upper()].columns.get(m.group(2).upper())
                if c:
                    c.comment = m.group(3).replace("''", "'")
    return tables


def _split_cols(body: str) -> List[str]:
    out, buf, depth = [], [], 0
    for c in body:
        if c == "(":
            depth += 1
        elif c == ")":
            depth -= 1
        if c == "," and depth == 0:
            out.append("".join(buf))
            buf = []
        else:
            buf.append(c)
    out.append("".join(buf))
    return out


# --------------------------------------------------------------------------- 锚点
ANCHOR_RE = re.compile(r"@feature\s+([\w-]+(?:\s*,\s*[\w-]+)*)((?:\s+@rule\s+[\w,\s-]+?)?)\s*(?:\*/|-->|$)", re.M)


def parse_anchors(path: Path) -> List[Tuple[int, List[str], List[str], str]]:
    """返回 (行号, features, rules, 紧随其后的符号)。"""
    src = read(path)
    lines = src.split("\n")
    out = []
    for m in ANCHOR_RE.finditer(src):
        ln = line_of(src, m.start())
        feats = [x.strip() for x in m.group(1).split(",") if x.strip()]
        rules = re.findall(r"\b[A-Z]{1,2}\d{2}\b", m.group(2) or "")
        sym = ""
        for j in range(ln, min(ln + 8, len(lines))):
            s = lines[j].strip()
            mm = (re.search(r"([a-zA-Z_]\w*)\s*\(", s) if not s.startswith(("@", "//", "*", "/*")) else None)
            if mm and mm.group(1) not in JS_KEYWORDS:
                cm = re.search(r"\b(?:class|interface|enum|record)\s+(\w+)", s)
                sym = cm.group(1) if cm else mm.group(1)
                break
            cm = re.search(r"\b(?:class|interface|enum|record)\s+(\w+)", s)
            if cm:
                sym = cm.group(1)
                break
            fm = re.search(r"\bconst\s+(\w+)\s*=", s)
            if fm:
                sym = fm.group(1)
                break
        out.append((ln, feats, rules, sym))
    return out


# --------------------------------------------------------------------------- 卡片
@dataclass
class Card:
    id: str
    title: str
    path: Path
    files: List[str]
    rules: List[str]
    body: str


def _parse_frontmatter(text: str) -> Tuple[Dict[str, object], str]:
    if not text.startswith("---"):
        return {}, text
    end = text.find("\n---", 3)
    if end < 0:
        return {}, text
    meta: Dict[str, object] = {}
    cur = None
    for line in text[3:end].strip("\n").split("\n"):
        line = re.sub(r"\s+#.*$", "", line)  # 去掉行尾注释
        if not line.strip():
            continue
        if re.match(r"^\s+-\s+", line) and cur:
            meta.setdefault(cur, [])
            meta[cur].append(line.split("-", 1)[1].strip().strip("'\""))  # type: ignore
            continue
        m = re.match(r"^(\w+):\s*(.*)$", line)
        if m:
            cur, val = m.group(1), m.group(2).strip()
            if val.startswith("[") and val.endswith("]"):
                meta[cur] = [x.strip().strip("'\"") for x in val[1:-1].split(",") if x.strip()]
            elif val:
                meta[cur] = val.strip("'\"")
            else:
                meta[cur] = []
    return meta, text[end + 4:]


def load_cards() -> List[Card]:
    cards = []
    if not FEATURES_DIR.exists():
        return cards
    for p in sorted(FEATURES_DIR.glob("*.md")):
        if p.name.startswith("_"):
            continue
        meta, body = _parse_frontmatter(read(p))
        cards.append(Card(str(meta.get("id", p.stem)), str(meta.get("title", p.stem)), p,
                          list(meta.get("files", []) or []), list(meta.get("rules", []) or []), body))
    return cards


# --------------------------------------------------------------------------- 规则
@dataclass
class Rule:
    id: str
    title: str
    design: str
    assertion: str


def load_rules() -> List[Rule]:
    if not RULES_CSV.exists():
        return []
    rows = list(csv.reader(RULES_CSV.open(encoding="utf-8-sig")))
    out = []
    for r in rows[1:]:
        if r and r[0].strip():
            out.append(Rule(r[0].strip(), r[1].strip() if len(r) > 1 else "", r[2].strip() if len(r) > 2 else "",
                            r[4].strip() if len(r) > 4 else ""))
    return out


# --------------------------------------------------------------------------- git
def git(*args: str) -> str:
    try:
        return subprocess.run(["git", *args], cwd=ROOT, capture_output=True, text=True, check=False).stdout.strip()
    except FileNotFoundError:
        return ""


def last_commit_time(path: str) -> int:
    out = git("log", "-1", "--format=%ct", "--", path)
    return int(out) if out.isdigit() else 0
