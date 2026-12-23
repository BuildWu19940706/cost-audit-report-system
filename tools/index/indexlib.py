"""项目索引共享解析库（仅依赖 Python 3.9 标准库）。

提供：Java / Vue / TS / SQL 的轻量解析、功能卡片读取、规则清单读取。
解析是基于正则与括号配对的近似实现，目标是「足够准确地定位」，而非完整语法分析。
"""
from __future__ import annotations

import csv
import hashlib
import json
import re
import subprocess
from dataclasses import dataclass, field
from pathlib import Path
from typing import Any, Dict, List, Optional, Tuple

ROOT = Path(__file__).resolve().parents[2]
BACKEND_MAIN = ROOT / "backend/src/main/java"
BACKEND_TEST = ROOT / "backend/src/test/java"
FRONTEND_SRC = ROOT / "frontend/src"
SQL_GAUSS = ROOT / "backend/src/main/resources/db/gaussdb"
SQL_H2 = ROOT / "backend/src/main/resources/db/h2"
SQL_DEPLOY = ROOT / "database/gaussdb"
SQL_DDL = ROOT / "database/ddl"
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
API_CLIENT_RE = re.compile(r"\b(?:api|http|httpClient|client)\.(get|post|put|patch|delete)\b")
CONST_URL_RE = re.compile(r"\bconst\s+([A-Za-z_]\w*)\s*(?::\s*string\s*)?=\s*([`'\"])(.*?)\2", re.S)
COMP_IMPORT_RE = re.compile(r"import\s+(\w+)\s+from\s+['\"]([^'\"]+\.vue)['\"]")
JS_KEYWORDS = KEYWORDS | {"function", "catch", "constructor"}


def _skip_ws(src: str, i: int) -> int:
    n = len(src)
    while i < n and src[i].isspace():
        i += 1
    return i


def _skip_ts_generic(src: str, i: int) -> Optional[int]:
    """若 src[i] == '<'，跳过任意嵌套深度的 TypeScript 泛型参数并返回 '>' 后索引。"""
    if i >= len(src) or src[i] != "<":
        return i
    depth = 0
    n = len(src)
    quote = ""
    while i < n:
        ch = src[i]
        if quote:
            if ch == "\\":
                i += 2
                continue
            if ch == quote:
                quote = ""
        else:
            if ch in "\"'`":
                quote = ch
            elif ch == "<":
                depth += 1
            elif ch == ">":
                # 忽略箭头函数 `=>`
                if i > 0 and src[i - 1] == "=":
                    i += 1
                    continue
                depth -= 1
                if depth == 0:
                    return i + 1
        i += 1
    return None


def _extract_js_string_arg(src: str, pos: int) -> Tuple[Optional[str], Optional[str]]:
    """从 '(' 后提取首参：返回 (literal_value, var_name)。"""
    i = _skip_ws(src, pos)
    n = len(src)
    if i >= n:
        return None, None
    if src[i] in "\"'`":
        q = src[i]
        j = i + 1
        while j < n:
            if src[j] == "\\":
                j += 2
                continue
            if src[j] == q:
                return src[i + 1: j], None
            j += 1
        return None, None
    vm = re.match(r"([A-Za-z_]\w*)\s*(?:,|\))", src[i:])
    if vm:
        return None, vm.group(1)
    return None, None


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

    # 收集简单的局部/模块字符串常量，便于解析 `const url = ...; http.post<...>(url, body)`
    const_urls: List[Tuple[int, str, str]] = []
    for cm in CONST_URL_RE.finditer(src):
        const_urls.append((line_of(src, cm.start()), cm.group(1), cm.group(3)))

    calls: List[ApiCall] = []
    for m in API_CLIENT_RE.finditer(src):
        pos = _skip_ws(src, m.end())
        if pos < len(src) and src[pos] == "<":
            after_gen = _skip_ts_generic(src, pos)
            if after_gen is None:
                continue
            pos = _skip_ws(src, after_gen)
        if pos >= len(src) or src[pos] != "(":
            continue
        raw, var_name = _extract_js_string_arg(src, pos + 1)
        ln = line_of(src, m.start())
        if raw is None and var_name:
            # 找当前行之前最近的同名常量定义
            for cln, cname, cval in reversed(const_urls):
                if cln <= ln and cname == var_name:
                    raw = cval
                    break
        if raw is None:
            continue
        encl = ""
        for fn in fns:
            if fn.line <= ln and fn.kind != "computed":
                encl = fn.name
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


def _normalize_index_cols(cols_raw: str) -> str:
    items = []
    for part in cols_raw.split(","):
        cleaned = re.sub(r"\s+", " ", part).strip().upper()
        if cleaned:
            items.append(cleaned)
    return ",".join(items)


def _remove_index_by_name(tables: Dict[str, Table], idx_name: str) -> None:
    rx = re.compile(rf"^(?:UNIQUE\s+)?{re.escape(idx_name)}\(", re.I)
    for t in tables.values():
        t.indexes = [ix for ix in t.indexes if not rx.match(ix)]


def parse_sql_dirs(dirs: List[Path]) -> Dict[str, Table]:
    tables: Dict[str, Table] = {}
    files: List[Path] = []
    for d in dirs:
        if d.exists():
            files.extend(d.glob("V*.sql"))
    for f in sorted(files, key=_vkey):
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
                            t.pk = pk.group(1).replace(" ", "").upper()
                        continue
                    parts = line.split(None, 1)
                    cname = parts[0].strip('"').upper()
                    rest = parts[1] if len(parts) > 1 else ""
                    ctype = re.split(r"\s+(?:DEFAULT|NOT|NULL|PRIMARY|GENERATED|CONSTRAINT|UNIQUE)\b", rest, flags=re.I)[0].strip()
                    t.columns.setdefault(cname, Column(cname, ctype, since=ver))
                    if re.search(r"\bPRIMARY\s+KEY\b", rest, re.I) and not t.pk:
                        t.pk = cname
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
            m = re.match(r"DROP INDEX (?:IF EXISTS )?(\w+)", u, re.I)
            if m:
                _remove_index_by_name(tables, m.group(1).upper())
                continue
            m = re.match(
                r"CREATE (UNIQUE )?INDEX (?:IF NOT EXISTS )?(\w+) ON (\w+)\s*(?:USING \w+\s*)?\(([^)]*)\)(?:\s+WHERE\s+(.*))?$",
                u,
                re.I,
            )
            if m:
                t = tables.get(m.group(3).upper())
                if t:
                    idx_name = m.group(2).upper()
                    _remove_index_by_name({t.name: t}, idx_name)
                    cols = _normalize_index_cols(m.group(4))
                    where_text = re.sub(r"\s+", " ", m.group(5)).strip() if m.group(5) else ""
                    where_clause = f" WHERE {where_text}" if where_text else ""
                    t.indexes.append(f"{'UNIQUE ' if m.group(1) else ''}{idx_name}({cols}){where_clause}")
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


def parse_sql_dir(d: Path) -> Dict[str, Table]:
    return parse_sql_dirs([d])


# --------------------------------------------------------------------------- DDL 镜像与指纹共享核心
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
    """校验既有 V1~V18 迁移脚本的 SHA-256 指纹，防止篡改或删除历史脚本。"""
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


def check_gaussdb_mirror(root: Path = ROOT) -> List[str]:
    """逐字节校验 backend/src/main/resources/db/gaussdb 与 database/gaussdb 的 V*.sql 一致性。"""
    errors: List[str] = []
    src_dir = root / GAUSS_SRC_REL
    dst_dir = root / GAUSS_DEPLOY_REL
    if not src_dir.exists():
        return [f"源 DDL 目录不存在: {GAUSS_SRC_REL}"]
    src_files = {p.name: p.read_bytes() for p in sorted(src_dir.glob("V*.sql"))}
    dst_files = {p.name: p.read_bytes() for p in sorted(dst_dir.glob("V*.sql"))} if dst_dir.exists() else {}
    for name in sorted(set(src_files) | set(dst_files)):
        if name not in dst_files:
            errors.append(f"{GAUSS_DEPLOY_REL} 缺少镜像脚本: {name}（请运行 python3 tools/db/sync_ddl.py）")
        elif name not in src_files:
            errors.append(f"{GAUSS_DEPLOY_REL} 存在多余脚本（源目录无此文件）: {name}")
        elif src_files[name] != dst_files[name]:
            errors.append(
                f"DDL 镜像字节不一致: {name} ({GAUSS_SRC_REL} vs {GAUSS_DEPLOY_REL}，请运行 python3 tools/db/sync_ddl.py)"
            )
    return errors


def sync_gaussdb_ddl(
    root: Path = ROOT,
    check_only: bool = False,
    fingerprints: Optional[Dict[str, str]] = None,
) -> List[str]:
    """单向镜像同步或校验 GaussDB DDL。
    铁律：先完成 V1~V18 SHA-256 指纹校验；若指纹清单缺失/为空或存在任何指纹错误，立即中止且绝不修改目标目录。
    """
    fps = load_immutable_fingerprints(root) if fingerprints is None else fingerprints
    if not fps:
        fp_errors = ["历史迁移脚本指纹清单 immutableMigrationSha256 缺失或为空，拒绝同步或校验"]
    else:
        fp_errors = check_immutable_fingerprints(root, fps)
    if fp_errors:
        if check_only:
            return fp_errors + check_gaussdb_mirror(root)
        return fp_errors

    if check_only:
        return check_gaussdb_mirror(root)

    src_dir = root / GAUSS_SRC_REL
    dst_dir = root / GAUSS_DEPLOY_REL
    if not src_dir.exists():
        return [f"源 DDL 目录不存在: {GAUSS_SRC_REL}"]

    src_files = {p.name: p.read_bytes() for p in sorted(src_dir.glob("V*.sql"))}
    dst_dir.mkdir(parents=True, exist_ok=True)
    dst_files = {p.name: p.read_bytes() for p in sorted(dst_dir.glob("V*.sql"))}

    # 仅同步 V*.sql，保留 00_init_opengauss_auth.sh 等非迁移脚本
    for name, content in sorted(src_files.items()):
        target = dst_dir / name
        if not target.exists() or target.read_bytes() != content:
            target.write_bytes(content)

    for name in sorted(set(dst_files) - set(src_files)):
        (dst_dir / name).unlink()

    return []


# --------------------------------------------------------------------------- Java DML 扫描辅助
_OPT_SCHEMA = r"(?:[A-Z_][A-Z0-9_]*\.)?"
DML_STATIC_PATTERNS = [
    ("INSERT", re.compile(rf"\bINSERT\s+INTO\s+{_OPT_SCHEMA}([A-Z][A-Z0-9_]*)\b", re.I)),
    (
        "UPDATE",
        re.compile(rf"\bUPDATE\s+{_OPT_SCHEMA}([A-Z][A-Z0-9_]*)(?:\s+(?:AS\s+)?[A-Z][A-Z0-9_]*)?\s+SET\b", re.I),
    ),
    (
        "DELETE",
        re.compile(rf"\bDELETE\s+FROM\s+{_OPT_SCHEMA}([A-Z][A-Z0-9_]*)(?:\s+(?:AS\s+)?[A-Z][A-Z0-9_]*)?\b", re.I),
    ),
    ("MERGE", re.compile(rf"\bMERGE\s+INTO\s+{_OPT_SCHEMA}([A-Z][A-Z0-9_]*)\b", re.I)),
    ("TRUNCATE", re.compile(rf"\bTRUNCATE\s+(?:TABLE\s+)?{_OPT_SCHEMA}([A-Z][A-Z0-9_]*)\b", re.I)),
]
DML_DYNAMIC_RE = re.compile(
    r"\b(INSERT\s+INTO|UPDATE|DELETE\s+FROM|MERGE\s+INTO|TRUNCATE(?:\s+TABLE)?)\s*[\"']\s*\+",
    re.I,
)
SYS_MOCK_RE = re.compile(r"\b(SYS_MOCK_[A-Z0-9_]+)\b", re.I)
STRING_CONCAT_RE = re.compile(r'"\s*\+\s*"')


def strip_java_comments(src: str) -> str:
    """移除 Java 单行/多行注释（保留字符串字面量与换行行号）。"""
    out = list(src)
    i, n = 0, len(src)
    while i < n:
        c = src[i]
        nxt = src[i + 1] if i + 1 < n else ""
        if src.startswith('"""', i):
            j = src.find('"""', i + 3)
            i = n if j < 0 else j + 3
        elif c in "\"'":
            q = c
            j = i + 1
            while j < n and src[j] != q:
                if src[j] == "\\":
                    j += 1
                elif src[j] == "\n":
                    break
                j += 1
            i = j + 1
        elif c == "/" and nxt == "/":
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
        else:
            i += 1
    return "".join(out)


def fold_java_string_concats(src: str, base_line: int = 1) -> Tuple[str, List[int]]:
    """折叠跨行静态字符串拼接 `"..." + "..."`，返回 (folded_text, char_line_numbers)。"""
    out_chars: List[str] = []
    line_map: List[int] = []
    cur_line = base_line
    i, n = 0, len(src)
    while i < n:
        m = STRING_CONCAT_RE.match(src, i)
        if m:
            cur_line += src.count("\n", i, m.end())
            i = m.end()
            continue
        ch = src[i]
        out_chars.append(ch)
        line_map.append(cur_line)
        if ch == "\n":
            cur_line += 1
        i += 1
    return "".join(out_chars), line_map


def _line_at(line_map: List[int], pos: int, fallback: int = 1) -> int:
    if not line_map:
        return fallback
    return line_map[min(pos, len(line_map) - 1)]


def scan_java_dml(src: str, base_line: int = 1) -> Tuple[List[Tuple[str, str, int]], List[Tuple[str, int]]]:
    """扫描 Java 源码片段中的表写 DML（先折叠静态字符串拼接再判动态表名）：
    返回 (static_writes, dynamic_writes)：
      - static_writes: [(op, table_upper, line_no)]，op ∈ {INSERT, UPDATE, DELETE, MERGE, TRUNCATE}
      - dynamic_writes: [(op, line_no)]，仅匹配折叠后仍拼接变量的动态表名写
    """
    cleaned = strip_java_comments(src)
    folded, line_map = fold_java_string_concats(cleaned, base_line=base_line)
    static_writes: List[Tuple[str, str, int]] = []
    for op, rx in DML_STATIC_PATTERNS:
        for m in rx.finditer(folded):
            tbl = m.group(1).upper()
            if tbl.startswith(("OOS_PC_", "SYS_")):
                static_writes.append((op, tbl, _line_at(line_map, m.start(), base_line)))
    dynamic_writes: List[Tuple[str, int]] = []
    for m in DML_DYNAMIC_RE.finditer(folded):
        op_token = m.group(1).upper().split()[0]
        dynamic_writes.append((op_token, _line_at(line_map, m.start(), base_line)))
    return static_writes, dynamic_writes


def scan_java_sys_mock_refs(src: str, base_line: int = 1) -> List[Tuple[str, int]]:
    """大小写不敏感地扫描去注释且静态字符串折叠后的 Java 源码中所有 SYS_MOCK_* 引用。"""
    cleaned = strip_java_comments(src)
    folded, line_map = fold_java_string_concats(cleaned, base_line=base_line)
    return [
        (m.group(1).upper(), _line_at(line_map, m.start(), base_line))
        for m in SYS_MOCK_RE.finditer(folded)
    ]


@dataclass
class JavaFileScan:
    fqcn: str
    package: str
    class_name: str
    static_writes: List[Tuple[str, str, str, int, str]]   # (method, op, table, line, owner_fqcn)
    dynamic_writes: List[Tuple[str, str, int, str]]       # (method, op, line, owner_fqcn)
    sys_mock_refs: List[Tuple[str, str, int, str]]        # (method, table, line, owner_fqcn)


def scan_java_file_dml(path: Path) -> JavaFileScan:
    """按顶层类与方法粒度扫描整个 Java 文件的静态/动态 DML 与 SYS_MOCK_* 引用。"""
    src = read(path)
    classes = parse_java(path)
    pkg = classes[0].package if classes else ""
    if not pkg:
        pkg_m = re.search(r"^\s*package\s+([\w.]+)\s*;", strip_java_comments(src), re.M)
        pkg = pkg_m.group(1) if pkg_m else ""
    cls_name = path.stem
    fqcn = f"{pkg}.{cls_name}" if pkg else cls_name

    # 记录每个方法及其所属真实顶层类 FQCN（防止同文件内其他 package-private 顶层类冒充文件名 Owner）
    method_spans: List[Tuple[int, int, str, str]] = []
    for c in classes:
        top_name = c.parent if c.parent else c.name
        owner_fqcn = f"{pkg}.{top_name}" if pkg else top_name
        for m in c.methods:
            mname = f"{c.name}#{m.name}" if c.parent else m.name
            method_spans.append((m.start, m.end, mname, owner_fqcn))
    method_spans.sort()

    static_writes: List[Tuple[str, str, str, int, str]] = []
    dynamic_writes: List[Tuple[str, str, int, str]] = []
    sys_mock_refs: List[Tuple[str, str, int, str]] = []

    covered = bytearray(len(src))
    for start, end, mname, owner_fqcn in method_spans:
        base_ln = line_of(src, start)
        seg = src[start: end + 1]
        sw, dw = scan_java_dml(seg, base_line=base_ln)
        for op, tbl, ln in sw:
            static_writes.append((mname, op, tbl, ln, owner_fqcn))
        for op, ln in dw:
            dynamic_writes.append((mname, op, ln, owner_fqcn))
        for tbl, ln in scan_java_sys_mock_refs(seg, base_line=base_ln):
            sys_mock_refs.append((mname, tbl, ln, owner_fqcn))
        for k in range(start, min(end + 1, len(src))):
            covered[k] = 1

    # 将非方法区间（类字段常量、静态块等）按连续段扫描，归为 <class-body>
    i, n = 0, len(src)
    while i < n:
        if covered[i]:
            i += 1
            continue
        j = i
        while j < n and not covered[j]:
            j += 1
        seg = src[i:j]
        if seg.strip():
            base_ln = line_of(src, i)
            sw, dw = scan_java_dml(seg, base_line=base_ln)
            for op, tbl, ln in sw:
                static_writes.append(("<class-body>", op, tbl, ln, fqcn))
            for op, ln in dw:
                dynamic_writes.append(("<class-body>", op, ln, fqcn))
            for tbl, ln in scan_java_sys_mock_refs(seg, base_line=base_ln):
                sys_mock_refs.append(("<class-body>", tbl, ln, fqcn))
        i = j

    return JavaFileScan(fqcn, pkg, cls_name, static_writes, dynamic_writes, sys_mock_refs)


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
