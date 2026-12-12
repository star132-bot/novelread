"""MKread Cloud Bookshelf v2: lightweight PostgreSQL (mkread_db) book storage + Sub2API unified login.

Supports uploading .txt, .mktxt, .epub, and .mkbook files directly from the Sub2API web console,
automatically packaging and validating them with tools/mkbook/mkbook.py so the MKread Android app
syncs them seamlessly via /mkread/api/v1/catalog and /mkread/api/v1/books/<id>/package.
"""

from datetime import datetime, timezone
import hashlib
from http.server import BaseHTTPRequestHandler, ThreadingHTTPServer
import json
import os
from pathlib import Path
import re
import secrets
import shutil
import sys
import tempfile
from threading import Lock
from time import monotonic
from urllib.error import HTTPError, URLError
from urllib.parse import parse_qs, unquote, urlsplit
from urllib.request import ProxyHandler, Request, build_opener

ROOT_DIR = Path(__file__).resolve().parent
WEB_DIR = ROOT_DIR / "web"
MKBOOK_DIR = ROOT_DIR.parent / "tools" / "mkbook"
if str(ROOT_DIR) not in sys.path:
    sys.path.insert(0, str(ROOT_DIR))
if MKBOOK_DIR.is_dir():
    sys.path.insert(0, str(MKBOOK_DIR))
import mkbook  # noqa: E402
import novel_sources  # noqa: E402


STATIC_FILES = {
    "/mkread/": ("index.html", "text/html; charset=utf-8"),
    "/mkread/style.css": ("style.css", "text/css; charset=utf-8"),
    "/mkread/app.js": ("app.js", "text/javascript; charset=utf-8"),
}
LOCAL_OPENER = build_opener(ProxyHandler({}))
AUTH_CACHE_LOCK = Lock()
AUTH_CACHE = {}
AUTH_CACHE_TTL = 20.0
MAX_UPLOAD_BYTES = 120 * 1024 * 1024
BOOK_ID_RE = re.compile(r"^[a-z0-9][a-z0-9._-]{1,63}$")

CSP = (
    "default-src 'none'; script-src 'self'; style-src 'self'; "
    "connect-src 'self'; img-src 'self' data:; base-uri 'none'; "
    "frame-ancestors 'self'; form-action 'none'"
)

SCHEMA_SQL = """
CREATE TABLE IF NOT EXISTS mkread_books (
    id TEXT PRIMARY KEY,
    owner INTEGER NOT NULL DEFAULT 1,
    seq BIGSERIAL NOT NULL,
    revision INTEGER NOT NULL DEFAULT 1,
    title TEXT NOT NULL,
    author TEXT NOT NULL DEFAULT '',
    description TEXT NOT NULL DEFAULT '',
    chapter_count INTEGER NOT NULL DEFAULT 0,
    total_chars BIGINT NOT NULL DEFAULT 0,
    source_filename TEXT NOT NULL DEFAULT '',
    package_file TEXT NOT NULL,
    package_size BIGINT NOT NULL DEFAULT 0,
    package_sha256 TEXT NOT NULL DEFAULT '',
    deleted BOOLEAN NOT NULL DEFAULT FALSE,
    created_at TIMESTAMPTZ NOT NULL DEFAULT NOW(),
    updated_at TIMESTAMPTZ NOT NULL DEFAULT NOW()
);

CREATE INDEX IF NOT EXISTS idx_mkread_books_owner_seq ON mkread_books (owner, seq ASC);
CREATE INDEX IF NOT EXISTS idx_mkread_books_owner_updated ON mkread_books (owner, updated_at DESC);

CREATE TABLE IF NOT EXISTS mkread_import_logs (
    id TEXT PRIMARY KEY,
    owner INTEGER NOT NULL DEFAULT 1,
    source TEXT NOT NULL,
    source_label TEXT NOT NULL DEFAULT '',
    title TEXT NOT NULL DEFAULT '',
    author TEXT NOT NULL DEFAULT '',
    url TEXT NOT NULL DEFAULT '',
    status TEXT NOT NULL DEFAULT 'queued',
    stage TEXT NOT NULL DEFAULT 'queued',
    done INTEGER NOT NULL DEFAULT 0,
    total INTEGER NOT NULL DEFAULT 0,
    progress REAL NOT NULL DEFAULT 0.0,
    chapter_count INTEGER NOT NULL DEFAULT 0,
    package_size BIGINT NOT NULL DEFAULT 0,
    book_id TEXT NOT NULL DEFAULT '',
    message TEXT NOT NULL DEFAULT '',
    error_detail TEXT NOT NULL DEFAULT '',
    created_at TIMESTAMPTZ NOT NULL DEFAULT NOW(),
    updated_at TIMESTAMPTZ NOT NULL DEFAULT NOW(),
    finished_at TIMESTAMPTZ
);

CREATE INDEX IF NOT EXISTS idx_mkread_import_logs_owner_created ON mkread_import_logs (owner, created_at DESC);
"""


def _parse_env_file(path):
    out = {}
    p = Path(path)
    if not p.is_file():
        return out
    try:
        for raw in p.read_text(encoding="utf-8").splitlines():
            line = raw.strip()
            if not line or line.startswith("#") or "=" not in line:
                continue
            k, v = line.split("=", 1)
            out[k.strip()] = v.strip().strip('"').strip("'")
    except OSError:
        return out
    return out


def load_config():
    cfg = {
        "BIND_HOST": "127.0.0.1",
        "BIND_PORT": "18752",
        "PG_HOST": "127.0.0.1",
        "PG_PORT": "5432",
        "PG_DB": "mkread_db",
        "PG_USER": "mkread_app",
        "PG_PASSWORD": "",
        "BOOKS_DIR": "/var/lib/mkread/books",
        "PUBLIC_BASE_URL": "https://194834.xyz/mkread",
        "PERSONAL_AUTH_LOGIN_URL": "http://127.0.0.1:18742/aliyun-tools/api/auth/login",
        "PERSONAL_AUTH_LOGOUT_URL": "http://127.0.0.1:18742/aliyun-tools/api/auth/logout",
        "PERSONAL_AUTH_ME_URL": "http://127.0.0.1:18742/aliyun-tools/api/auth/me",
        "SUB2API_AUTH_ME_URL": "http://127.0.0.1:18080/api/v1/auth/me",
    }
    cred_dir = os.environ.get("CREDENTIALS_DIRECTORY", "").strip()
    if cred_dir:
        cfg.update(_parse_env_file(Path(cred_dir) / "db.env"))
    if os.environ.get("MKREAD_DB_ENV"):
        cfg.update(_parse_env_file(os.environ["MKREAD_DB_ENV"]))
    for k in list(cfg.keys()):
        if k in os.environ and os.environ[k] != "":
            cfg[k] = os.environ[k]
    return cfg


CFG = load_config()


class APIError(Exception):
    def __init__(self, status, message):
        super().__init__(message)
        self.status = status
        self.message = message


def _iso(val):
    if val is None:
        return ""
    if isinstance(val, datetime):
        if val.tzinfo is None:
            val = val.replace(tzinfo=timezone.utc)
        return val.isoformat(timespec="seconds").replace("+00:00", "Z")
    return str(val)


def _slugify_book_id(title, filename):
    raw = re.sub(r"[^a-z0-9]+", "-", f"{title} {Path(filename).stem}".lower()).strip("-")
    raw = raw[:36].strip("-")
    suffix = secrets.token_hex(3)
    candidate = f"{raw}-{suffix}" if raw and raw[0].isalnum() else f"book-{suffix}"
    return candidate[:60]


class BookStore:
    def __init__(self, cfg):
        self.cfg = cfg

    def _connect(self):
        import psycopg2
        return psycopg2.connect(
            host=self.cfg.get("PG_HOST", "127.0.0.1"),
            port=int(self.cfg.get("PG_PORT", "5432")),
            dbname=self.cfg.get("PG_DB", "mkread_db"),
            user=self.cfg.get("PG_USER", "mkread_app"),
            password=self.cfg.get("PG_PASSWORD", ""),
            connect_timeout=5,
        )

    def init_schema(self):
        Path(self.cfg["BOOKS_DIR"]).mkdir(parents=True, exist_ok=True)
        conn = self._connect()
        try:
            conn.autocommit = True
            with conn.cursor() as cur:
                cur.execute(SCHEMA_SQL)
        finally:
            conn.close()

    def _row_to_dict(self, row, base_url):
        bid, owner, seq, rev, title, author, desc, ch_cnt, chars, src_fn, pkg_fn, pkg_sz, pkg_sha, deleted, created, updated = row
        base = base_url.rstrip("/")
        return {
            "id": bid,
            "seq": int(seq),
            "revision": int(rev),
            "title": title,
            "author": author,
            "description": desc,
            "chapterCount": int(ch_cnt or 0),
            "totalChars": int(chars or 0),
            "sourceFilename": src_fn,
            "packageFile": pkg_fn,
            "packageSize": int(pkg_sz or 0),
            "packageSha256": pkg_sha,
            "packageUrl": f"{base}/api/v1/books/{bid}/package?rev={rev}",
            "deleted": bool(deleted),
            "createdAt": _iso(created),
            "updatedAt": _iso(updated),
        }

    def list_catalog(self, owner, *, since=0, include_deleted=False, base_url=None):
        base = base_url or self.cfg["PUBLIC_BASE_URL"]
        conn = self._connect()
        try:
            with conn.cursor() as cur:
                if include_deleted:
                    cur.execute(
                        """SELECT id, owner, seq, revision, title, author, description, chapter_count, total_chars,
                                  source_filename, package_file, package_size, package_sha256, deleted, created_at, updated_at
                           FROM mkread_books
                           WHERE owner = %s AND seq > %s
                           ORDER BY seq ASC LIMIT 500""",
                        (owner, int(since or 0)),
                    )
                else:
                    cur.execute(
                        """SELECT id, owner, seq, revision, title, author, description, chapter_count, total_chars,
                                  source_filename, package_file, package_size, package_sha256, deleted, created_at, updated_at
                           FROM mkread_books
                           WHERE owner = %s AND deleted = FALSE
                           ORDER BY updated_at DESC LIMIT 500""",
                        (owner,),
                    )
                return [self._row_to_dict(r, base) for r in cur.fetchall()]
        finally:
            conn.close()

    def get_book(self, owner, book_id, *, base_url=None):
        base = base_url or self.cfg["PUBLIC_BASE_URL"]
        conn = self._connect()
        try:
            with conn.cursor() as cur:
                cur.execute(
                    """SELECT id, owner, seq, revision, title, author, description, chapter_count, total_chars,
                              source_filename, package_file, package_size, package_sha256, deleted, created_at, updated_at
                       FROM mkread_books WHERE owner = %s AND id = %s""",
                    (owner, book_id),
                )
                row = cur.fetchone()
                return self._row_to_dict(row, base) if row else None
        finally:
            conn.close()

    def save_book_package(self, owner, *, book_id, revision, title, author, description, chapter_count, total_chars, source_filename, package_file, package_size, package_sha256, base_url=None):
        base = base_url or self.cfg["PUBLIC_BASE_URL"]
        conn = self._connect()
        try:
            with conn.cursor() as cur:
                cur.execute(
                    """INSERT INTO mkread_books (
                           id, owner, revision, title, author, description, chapter_count, total_chars,
                           source_filename, package_file, package_size, package_sha256, deleted, updated_at
                       ) VALUES (%s, %s, %s, %s, %s, %s, %s, %s, %s, %s, %s, %s, FALSE, NOW())
                       ON CONFLICT (id) DO UPDATE SET
                           seq = nextval(pg_get_serial_sequence('mkread_books', 'seq')),
                           revision = EXCLUDED.revision,
                           title = EXCLUDED.title,
                           author = EXCLUDED.author,
                           description = EXCLUDED.description,
                           chapter_count = EXCLUDED.chapter_count,
                           total_chars = EXCLUDED.total_chars,
                           source_filename = EXCLUDED.source_filename,
                           package_file = EXCLUDED.package_file,
                           package_size = EXCLUDED.package_size,
                           package_sha256 = EXCLUDED.package_sha256,
                           deleted = FALSE,
                           updated_at = NOW()
                       WHERE mkread_books.owner = EXCLUDED.owner
                       RETURNING id, owner, seq, revision, title, author, description, chapter_count, total_chars,
                                 source_filename, package_file, package_size, package_sha256, deleted, created_at, updated_at""",
                    (
                        book_id, owner, revision, title[:200], author[:120], description[:2000],
                        chapter_count, total_chars, source_filename[:200], package_file,
                        package_size, package_sha256,
                    ),
                )
                row = cur.fetchone()
            conn.commit()
            return self._row_to_dict(row, base) if row else None
        finally:
            conn.close()

    def update_meta(self, owner, book_id, *, title=None, author=None, description=None, base_url=None):
        base = base_url or self.cfg["PUBLIC_BASE_URL"]
        conn = self._connect()
        try:
            with conn.cursor() as cur:
                cur.execute(
                    """UPDATE mkread_books
                       SET title = COALESCE(NULLIF(%s, ''), title),
                           author = COALESCE(%s, author),
                           description = COALESCE(%s, description),
                           updated_at = NOW()
                       WHERE owner = %s AND id = %s
                       RETURNING id, owner, seq, revision, title, author, description, chapter_count, total_chars,
                                 source_filename, package_file, package_size, package_sha256, deleted, created_at, updated_at""",
                    (
                        (title or "").strip()[:200],
                        author.strip()[:120] if author is not None else None,
                        description.strip()[:2000] if description is not None else None,
                        owner, book_id,
                    ),
                )
                row = cur.fetchone()
            conn.commit()
            return self._row_to_dict(row, base) if row else None
        finally:
            conn.close()

    def delete_book(self, owner, book_id):
        conn = self._connect()
        try:
            with conn.cursor() as cur:
                cur.execute(
                    """UPDATE mkread_books
                       SET deleted = TRUE,
                           seq = nextval(pg_get_serial_sequence('mkread_books', 'seq')),
                           updated_at = NOW()
                       WHERE owner = %s AND id = %s
                       RETURNING package_file""",
                    (owner, book_id),
                )
                row = cur.fetchone()
            conn.commit()
            if not row:
                return False
            pkg_path = Path(self.cfg["BOOKS_DIR"]) / row[0]
            if pkg_path.is_file():
                try:
                    pkg_path.unlink()
                except OSError:
                    pass
            return True
        finally:
            conn.close()

    def _log_row_to_dict(self, row):
        (
            jid, owner, source, source_label, title, author, url, status, stage,
            done, total, progress, chapter_count, package_size, book_id,
            message, error_detail, created_at, updated_at, finished_at,
        ) = row
        return {
            "id": jid,
            "owner": int(owner),
            "source": source,
            "sourceLabel": source_label,
            "title": title,
            "author": author,
            "url": url,
            "status": status,
            "stage": stage,
            "done": int(done or 0),
            "total": int(total or 0),
            "progress": float(progress or 0.0),
            "chapterCount": int(chapter_count or 0),
            "packageSize": int(package_size or 0),
            "bookId": book_id or "",
            "message": message or "",
            "errorDetail": error_detail or "",
            "book": None,
            "createdAt": _iso(created_at),
            "updatedAt": _iso(updated_at),
            "finishedAt": _iso(finished_at),
        }

    def upsert_import_log(self, job):
        conn = self._connect()
        try:
            book = job.get("book") if isinstance(job.get("book"), dict) else None
            book_id = (book.get("id") if book else "") or job.get("bookId") or ""
            chapter_count = int((book.get("chapterCount") if book else 0) or job.get("chapterCount") or 0)
            package_size = int((book.get("packageSize") if book else 0) or job.get("packageSize") or 0)
            finished = job.get("status") in ("done", "failed")
            with conn.cursor() as cur:
                cur.execute(
                    """INSERT INTO mkread_import_logs (
                           id, owner, source, source_label, title, author, url, status, stage,
                           done, total, progress, chapter_count, package_size, book_id,
                           message, error_detail, created_at, updated_at, finished_at
                       ) VALUES (
                           %s, %s, %s, %s, %s, %s, %s, %s, %s,
                           %s, %s, %s, %s, %s, %s,
                           %s, %s, NOW(), NOW(), CASE WHEN %s THEN NOW() ELSE NULL END
                       )
                       ON CONFLICT (id) DO UPDATE SET
                           title = COALESCE(NULLIF(EXCLUDED.title, ''), mkread_import_logs.title),
                           author = COALESCE(NULLIF(EXCLUDED.author, ''), mkread_import_logs.author),
                           status = EXCLUDED.status,
                           stage = EXCLUDED.stage,
                           done = EXCLUDED.done,
                           total = EXCLUDED.total,
                           progress = EXCLUDED.progress,
                           chapter_count = CASE WHEN EXCLUDED.chapter_count > 0 THEN EXCLUDED.chapter_count ELSE mkread_import_logs.chapter_count END,
                           package_size = CASE WHEN EXCLUDED.package_size > 0 THEN EXCLUDED.package_size ELSE mkread_import_logs.package_size END,
                           book_id = COALESCE(NULLIF(EXCLUDED.book_id, ''), mkread_import_logs.book_id),
                           message = EXCLUDED.message,
                           error_detail = EXCLUDED.error_detail,
                           updated_at = NOW(),
                           finished_at = COALESCE(mkread_import_logs.finished_at, EXCLUDED.finished_at)""",
                    (
                        job["id"],
                        int(job["owner"]),
                        str(job.get("source") or "")[:40],
                        str(job.get("sourceLabel") or "")[:80],
                        str(job.get("title") or "")[:200],
                        str(job.get("author") or "")[:120],
                        str(job.get("url") or "")[:500],
                        str(job.get("status") or "queued")[:24],
                        str(job.get("stage") or "queued")[:24],
                        int(job.get("done") or 0),
                        int(job.get("total") or 0),
                        float(job.get("progress") or 0.0),
                        chapter_count,
                        package_size,
                        str(book_id)[:80],
                        str(job.get("message") or "")[:500],
                        str(job.get("errorDetail") or "")[:500],
                        finished,
                    ),
                )
            conn.commit()
        finally:
            conn.close()

    def list_import_logs(self, owner, *, limit=40):
        conn = self._connect()
        try:
            with conn.cursor() as cur:
                cur.execute(
                    """SELECT id, owner, source, source_label, title, author, url, status, stage,
                              done, total, progress, chapter_count, package_size, book_id,
                              message, error_detail, created_at, updated_at, finished_at
                       FROM mkread_import_logs
                       WHERE owner = %s
                       ORDER BY created_at DESC
                       LIMIT %s""",
                    (int(owner), max(1, min(int(limit or 40), 100))),
                )
                return [self._log_row_to_dict(r) for r in cur.fetchall()]
        finally:
            conn.close()

    def get_import_log(self, owner, job_id):
        conn = self._connect()
        try:
            with conn.cursor() as cur:
                cur.execute(
                    """SELECT id, owner, source, source_label, title, author, url, status, stage,
                              done, total, progress, chapter_count, package_size, book_id,
                              message, error_detail, created_at, updated_at, finished_at
                       FROM mkread_import_logs
                       WHERE owner = %s AND id = %s""",
                    (int(owner), job_id),
                )
                row = cur.fetchone()
                return self._log_row_to_dict(row) if row else None
        finally:
            conn.close()

    def mark_interrupted_import_logs(self):
        conn = self._connect()
        try:
            with conn.cursor() as cur:
                cur.execute(
                    """UPDATE mkread_import_logs
                       SET status = 'failed',
                           stage = 'failed',
                           message = '导入中断：服务端曾重启，任务未能完成，可点击重试。',
                           error_detail = CASE WHEN error_detail = '' THEN 'service_restarted' ELSE error_detail END,
                           updated_at = NOW(),
                           finished_at = NOW()
                       WHERE status IN ('queued', 'fetching', 'packaging')"""
                )
                cnt = cur.rowcount
            conn.commit()
            return cnt
        finally:
            conn.close()

    def clear_finished_import_logs(self, owner):
        conn = self._connect()
        try:
            with conn.cursor() as cur:
                cur.execute(
                    """DELETE FROM mkread_import_logs
                       WHERE owner = %s AND status IN ('done', 'failed')""",
                    (int(owner),),
                )
                cnt = cur.rowcount
            conn.commit()
            return cnt
        finally:
            conn.close()


STORE = BookStore(CFG)
IMPORTER = novel_sources.SearchImportManager(STORE, CFG["BOOKS_DIR"])
JOB_ID_RE = re.compile(r"^imp_[a-f0-9]{12}$")


def verify_auth(auth_header, *, client_ip=""):
    raw = str(auth_header or "").strip()
    if not raw.lower().startswith("bearer "):
        raise APIError(401, "请先使用 Sub2API 个人账号登录。")
    token = raw[7:].strip()
    if not token or len(token) > 8192:
        raise APIError(401, "登录凭据无效，请重新登录。")

    ck = hashlib.sha256(token.encode("utf-8")).hexdigest()
    now = monotonic()
    with AUTH_CACHE_LOCK:
        cached = AUTH_CACHE.get(ck)
        if cached and cached[1] > now:
            return cached[0]

    if token.startswith("mkp_"):
        headers = {"Authorization": f"Bearer {token}", "Accept": "application/json"}
        if client_ip:
            headers["X-Real-IP"] = client_ip
        try:
            with LOCAL_OPENER.open(Request(CFG["PERSONAL_AUTH_ME_URL"], headers=headers), timeout=6) as r:
                body = json.loads(r.read().decode("utf-8"))
            u = body.get("user") or {}
            if not body.get("ok") or not isinstance(u.get("id"), int):
                raise APIError(401, "登录状态已失效，请重新登录。")
            ident = {"owner": u["id"], "email": str(u.get("email") or ""), "mode": "personal"}
        except HTTPError as err:
            msg = "登录状态已失效，请重新登录。"
            try:
                eo = json.loads(err.read().decode("utf-8"))
                if eo.get("message"):
                    msg = str(eo["message"])
            except Exception:
                pass
            raise APIError(err.code if err.code in (401, 403) else 503, msg) from None
        except (URLError, TimeoutError, OSError, ValueError):
            raise APIError(503, "暂时无法验证个人登录状态。") from None
    else:
        try:
            with LOCAL_OPENER.open(Request(CFG["SUB2API_AUTH_ME_URL"], headers={"Authorization": f"Bearer {token}", "Accept": "application/json"}), timeout=6) as r:
                body = json.loads(r.read().decode("utf-8"))
            u = body.get("data") or {}
            if u.get("role") != "admin" or not isinstance(u.get("id"), int):
                raise APIError(403, "云书库仅限站长本人使用。")
            ident = {"owner": u["id"], "email": str(u.get("email") or ""), "mode": "admin_jwt"}
        except HTTPError as err:
            raise APIError(err.code if err.code in (401, 403) else 503, "请使用有效的 Sub2API 管理员会话。") from None
        except (URLError, TimeoutError, OSError, ValueError):
            raise APIError(503, "暂时无法验证 Sub2API 管理员会话。") from None

    with AUTH_CACHE_LOCK:
        if len(AUTH_CACHE) >= 64:
            AUTH_CACHE.clear()
        AUTH_CACHE[ck] = (ident, now + AUTH_CACHE_TTL)
    return ident


def package_uploaded_book(owner, raw_bytes, *, filename, title_override="", author_override="", desc_override="", target_book_id=""):
    """Validate .mkbook or automatically package .txt / .mktxt / .epub into spec-compliant .mkbook."""
    ext = Path(filename).suffix.lower()
    if ext not in {".mkbook", ".txt", ".mktxt", ".epub"}:
        raise APIError(400, "支持上传 .txt / .epub / .mktxt / .mkbook 格式的电子书。")

    books_dir = Path(CFG["BOOKS_DIR"])
    books_dir.mkdir(parents=True, exist_ok=True)

    with tempfile.TemporaryDirectory() as td:
        tmp_in = Path(td) / ("upload" + ext)
        tmp_in.write_bytes(raw_bytes)
        prev_manifest = None
        existing = None
        if target_book_id:
            if not BOOK_ID_RE.fullmatch(target_book_id):
                raise APIError(400, "书籍 ID 格式无效。")
            existing = STORE.get_book(owner, target_book_id)
            if existing and not existing["deleted"]:
                prev_pkg = books_dir / existing["packageFile"]
                if prev_pkg.is_file():
                    try:
                        prev_manifest = mkbook.validate_package(prev_pkg)
                    except Exception:
                        prev_manifest = None

        if ext == ".mkbook":
            try:
                manifest = mkbook.validate_package(tmp_in)
            except mkbook.MkBookError as err:
                raise APIError(400, f"MKBook 校验失败：{err}") from None
            bid = manifest["id"]
            rev = int(manifest["revision"])
            ex_by_id = STORE.get_book(owner, bid)
            if ex_by_id and not ex_by_id["deleted"] and rev <= ex_by_id["revision"]:
                raise APIError(400, f"该书当前版本为 r{ex_by_id['revision']}，新上传包 revision 必须更大。")
            pkg_file = f"{bid}-r{rev}.mkbook"
            final_path = books_dir / pkg_file
            shutil.copyfile(tmp_in, final_path)
            meta = manifest.get("metadata") or {}
            chapters = manifest.get("chapters") or []
            total_chars = sum(int(c.get("chars") or 0) for c in chapters)
            sha = hashlib.sha256(final_path.read_bytes()).hexdigest()
            return {
                "book_id": bid,
                "revision": rev,
                "title": title_override or str(meta.get("title") or Path(filename).stem),
                "author": author_override if author_override != "" else str(meta.get("author") or ""),
                "description": desc_override if desc_override != "" else str(meta.get("description") or ""),
                "chapter_count": len(chapters),
                "total_chars": total_chars,
                "package_file": pkg_file,
                "package_size": final_path.stat().st_size,
                "package_sha256": sha,
            }

        # Convert .txt / .mktxt / .epub into spec-compliant .mkbook
        try:
            if ext == ".epub":
                book = mkbook.read_epub(tmp_in)
            elif ext == ".mktxt":
                book = mkbook.read_mktxt(tmp_in)
            else:
                book = mkbook.read_txt(tmp_in)
        except mkbook.MkBookError as err:
            raise APIError(400, f"解析书籍失败：{err}") from None
        except Exception as err:
            raise APIError(400, f"无法解析上传文件：{err}") from None

        if title_override:
            book.title = title_override[:200]
        elif not book.title or book.title == "upload":
            book.title = Path(filename).stem[:200]
        if author_override:
            book.author = author_override[:120]
        if desc_override:
            book.description = desc_override[:2000]

        if existing:
            book.id = existing["id"]
            book.revision = int(existing["revision"]) + 1
        elif book.id and BOOK_ID_RE.fullmatch(book.id):
            ex_same = STORE.get_book(owner, book.id)
            book.revision = (int(ex_same["revision"]) + 1) if ex_same else 1
        else:
            book.id = _slugify_book_id(book.title, filename)
            book.revision = 1

        try:
            mkbook.assign_chapter_ids(book, prev_manifest)
            out_tmp = Path(td) / f"{book.id}-r{book.revision}.mkbook"
            manifest = mkbook.write_package(book, out_tmp)
        except mkbook.MkBookError as err:
            raise APIError(400, f"打包 MKBook 失败：{err}") from None

        pkg_file = f"{book.id}-r{book.revision}.mkbook"
        final_path = books_dir / pkg_file
        shutil.copyfile(out_tmp, final_path)
        os.chmod(final_path, 0o640)
        # Clean previous revision file if replacing
        if existing and existing["packageFile"] and existing["packageFile"] != pkg_file:
            old_p = books_dir / existing["packageFile"]
            if old_p.is_file():
                try:
                    old_p.unlink()
                except OSError:
                    pass
        chapters = manifest.get("chapters") or []
        total_chars = sum(int(c.get("chars") or 0) for c in chapters)
        sha = hashlib.sha256(final_path.read_bytes()).hexdigest()
        return {
            "book_id": book.id,
            "revision": book.revision,
            "title": book.title,
            "author": book.author or "",
            "description": book.description or "",
            "chapter_count": len(chapters),
            "total_chars": total_chars,
            "package_file": pkg_file,
            "package_size": final_path.stat().st_size,
            "package_sha256": sha,
        }


class MKreadHandler(BaseHTTPRequestHandler):
    def log_message(self, format, *args):
        pass

    def client_ip(self):
        return (self.headers.get("X-Real-IP") or self.client_address[0] or "unknown").strip()[:64]

    def send_raw(self, status, data, content_type, *, cache_control="no-store", extra_headers=None):
        self.close_connection = True
        self.send_response(status)
        self.send_header("Content-Type", content_type)
        self.send_header("Content-Length", str(len(data)))
        self.send_header("Cache-Control", cache_control)
        self.send_header("X-Content-Type-Options", "nosniff")
        self.send_header("Referrer-Policy", "no-referrer")
        self.send_header("Content-Security-Policy", CSP)
        if extra_headers:
            for k, v in extra_headers.items():
                self.send_header(k, v)
        self.end_headers()
        if self.command != "HEAD":
            self.wfile.write(data)

    def send_json(self, status, obj):
        self.send_raw(status, json.dumps(obj, ensure_ascii=False).encode("utf-8"), "application/json; charset=utf-8")

    def read_json(self, max_body=65536):
        length = self.headers.get("Content-Length", "0")
        if not length.isdigit() or not 0 < int(length) <= max_body:
            raise APIError(400, "请求体为空或超出限制。")
        try:
            d = json.loads(self.rfile.read(int(length)).decode("utf-8"))
        except Exception:
            raise APIError(400, "JSON 格式有误。") from None
        if not isinstance(d, dict):
            raise APIError(400, "请求必须为 JSON 对象。")
        return d

    def require_user(self):
        return verify_auth(self.headers.get("Authorization", ""), client_ip=self.client_ip())

    def handle_request(self):
        parsed = urlsplit(self.path)
        path = parsed.path

        if path == "/mkread/health" and self.command in ("GET", "HEAD"):
            self.send_json(200, {"ok": True, "service": "mkread-cloud"})
            return

        if path in ("/mkread/api/v1/app/latest", "/api/v1/app/latest") and self.command in ("GET", "HEAD"):
            qs = parse_qs(parsed.query, keep_blank_values=False)
            cur_raw = (qs.get("current") or ["0"])[0].strip()
            current_code = int(cur_raw) if cur_raw.isdigit() else 0
            latest_url = CFG.get(
                "APPS_LATEST_URL",
                "http://127.0.0.1:18742/aliyun-tools/api/apps/latest?app=mkread&platform=android",
            )
            try:
                with LOCAL_OPENER.open(Request(latest_url, headers={"Accept": "application/json"}), timeout=6) as resp:
                    rel = json.loads(resp.read().decode("utf-8"))
            except Exception:
                self.send_json(200, {"available": False})
                return
            vcode = int(rel.get("version_code") or 0)
            ready = bool(rel.get("ready")) and bool(rel.get("sha256")) and int(rel.get("size") or 0) > 0
            available = ready and vcode > current_code
            self.send_json(200, {
                "available": available,
                "versionCode": vcode,
                "versionName": str(rel.get("version") or vcode),
                "notes": str(rel.get("notes") or ""),
                "apkUrl": str(rel.get("full_url") or ""),
                "apkSize": int(rel.get("size") or 0),
                "apkSha256": str(rel.get("sha256") or ""),
                "mandatory": False,
            })
            return

        if path == "/mkread" and self.command in ("GET", "HEAD"):
            self.close_connection = True
            self.send_response(302)
            self.send_header("Location", "/mkread/")
            self.send_header("Content-Length", "0")
            self.end_headers()
            return

        if self.command in ("GET", "HEAD") and path in STATIC_FILES:
            fname, ctype = STATIC_FILES[path]
            fp = WEB_DIR / fname
            if not fp.is_file():
                raise APIError(404, "页面文件不存在。")
            self.send_raw(200, fp.read_bytes(), ctype)
            return

        # Public login/logout proxy to Sub2API Unified Personal Auth
        if path == "/mkread/api/v1/auth/login" and self.command == "POST":
            data = self.read_json(max_body=8192)
            payload = json.dumps({
                "email": str(data.get("email") or "").strip(),
                "password": str(data.get("password") or ""),
                "app_id": "mkread",
                "device_name": str(data.get("deviceName") or data.get("device_name") or "MKread Android").strip()[:64],
                "platform": str(data.get("platform") or "android").strip()[:16],
            }).encode("utf-8")
            headers = {"Content-Type": "application/json", "Accept": "application/json", "X-Real-IP": self.client_ip()}
            try:
                with LOCAL_OPENER.open(Request(CFG["PERSONAL_AUTH_LOGIN_URL"], data=payload, headers=headers, method="POST"), timeout=12) as resp:
                    res = json.loads(resp.read().decode("utf-8"))
            except HTTPError as err:
                msg = "登录失败"
                try:
                    eo = json.loads(err.read().decode("utf-8"))
                    if eo.get("message"):
                        msg = str(eo["message"])
                except Exception:
                    pass
                raise APIError(err.code, msg) from None
            except (URLError, TimeoutError, OSError, ValueError):
                raise APIError(503, "暂时无法连接 Sub2API 统一认证服务。") from None

            user = res.get("user") or {}
            self.send_json(200, {
                "ok": True,
                "token": res.get("token", ""),
                "expiresAt": res.get("expires_at", ""),
                "subject": user.get("email", ""),
                "name": user.get("username") or user.get("email") or "Admin",
                "isAdmin": True,
            })
            return

        if path == "/mkread/api/v1/auth/logout" and self.command == "POST":
            auth = self.headers.get("Authorization", "")
            if auth:
                try:
                    req = Request(CFG["PERSONAL_AUTH_LOGOUT_URL"], data=b"{}", headers={"Authorization": auth, "Content-Type": "application/json"}, method="POST")
                    with LOCAL_OPENER.open(req, timeout=5):
                        pass
                except Exception:
                    pass
            self.send_json(200, {"ok": True})
            return

        if path == "/mkread/api/v1/voices" and self.command == "GET":
            self.send_json(200, {"voices": []})
            return

        # Authenticated book catalog & download endpoints
        if path == "/mkread/api/v1/catalog" and self.command == "GET":
            user = self.require_user()
            qs = parse_qs(parsed.query, keep_blank_values=False)
            since_raw = (qs.get("since") or [""])[0]
            has_since = "since" in qs
            since = int(since_raw) if since_raw.isdigit() else 0
            books = STORE.list_catalog(user["owner"], since=since, include_deleted=has_since)
            self.send_json(200, {"ok": True, "books": books, "hasMore": False})
            return

        if path.startswith("/mkread/api/v1/books/") and path.endswith("/package") and self.command in ("GET", "HEAD"):
            user = self.require_user()
            bid = unquote(path[len("/mkread/api/v1/books/") : -len("/package")]).strip()
            if not BOOK_ID_RE.fullmatch(bid):
                raise APIError(400, "书籍 ID 无效。")
            book = STORE.get_book(user["owner"], bid)
            if not book or book["deleted"]:
                raise APIError(404, "未找到该书籍。")
            pkg_path = Path(CFG["BOOKS_DIR"]) / book["packageFile"]
            if not pkg_path.is_file():
                raise APIError(404, "书籍文件不存在。")
            total = pkg_path.stat().st_size
            self.close_connection = True
            self.send_response(200)
            self.send_header("Content-Type", mkbook.MIMETYPE)
            self.send_header("Content-Length", str(total))
            self.send_header("Content-Disposition", f'attachment; filename="{book["packageFile"]}"')
            self.send_header("X-Content-SHA256", book["packageSha256"])
            self.send_header("Cache-Control", "private, max-age=3600")
            self.end_headers()
            if self.command != "HEAD":
                with pkg_path.open("rb") as fh:
                    while True:
                        chunk = fh.read(65536)
                        if not chunk:
                            break
                        try:
                            self.wfile.write(chunk)
                        except OSError:
                            break
            return

        if path == "/mkread/api/v1/books/upload" and self.command == "POST":
            user = self.require_user()
            length_raw = self.headers.get("Content-Length", "0")
            if not length_raw.isdigit():
                raise APIError(400, "缺少 Content-Length。")
            length = int(length_raw)
            if length <= 0 or length > MAX_UPLOAD_BYTES:
                raise APIError(413, "文件大小需在 1 B 至 120 MB 之间。")
            filename = unquote(self.headers.get("X-Filename", "book.txt")).strip()
            title = unquote(self.headers.get("X-Title", "")).strip()
            author = unquote(self.headers.get("X-Author", "")).strip()
            desc = unquote(self.headers.get("X-Description", "")).strip()
            target_id = unquote(self.headers.get("X-Book-Id", "")).strip()
            raw = self.rfile.read(length)
            packed = package_uploaded_book(
                user["owner"], raw,
                filename=filename,
                title_override=title,
                author_override=author,
                desc_override=desc,
                target_book_id=target_id,
            )
            saved = STORE.save_book_package(
                user["owner"],
                source_filename=filename,
                **packed,
            )
            self.send_json(200, {"ok": True, "book": saved})
            return

        if path == "/mkread/api/v1/books/update" and self.command == "POST":
            user = self.require_user()
            data = self.read_json()
            bid = str(data.get("id") or "").strip()
            if not BOOK_ID_RE.fullmatch(bid):
                raise APIError(400, "书籍 ID 无效。")
            updated = STORE.update_meta(
                user["owner"], bid,
                title=data.get("title"),
                author=data.get("author"),
                description=data.get("description"),
            )
            if not updated:
                raise APIError(404, "未找到该书籍。")
            self.send_json(200, {"ok": True, "book": updated})
            return

        if path == "/mkread/api/v1/search/sources" and self.command == "GET":
            self.require_user()
            self.send_json(200, {"ok": True, "sources": novel_sources.list_sources()})
            return

        if path == "/mkread/api/v1/search" and self.command == "POST":
            user = self.require_user()
            data = self.read_json(max_body=8192)
            query = str(data.get("query") or "").strip()
            raw_sources = data.get("sources")
            sources = [str(s).strip() for s in raw_sources if str(s).strip()] if isinstance(raw_sources, list) else None
            auto_import = bool(data.get("autoImport"))
            try:
                res = novel_sources.search_all(query, sources=sources)
            except novel_sources.SourceError as err:
                raise APIError(400, str(err)) from None
            auto_job = None
            if auto_import and res["results"]:
                best = novel_sources.pick_best_auto_match(query, res["results"])
                if best is not None:
                    try:
                        auto_job = IMPORTER.start_import(
                            user["owner"],
                            source=best["source"],
                            url=best["url"],
                            title=best.get("title", ""),
                            author=best.get("author", ""),
                        )
                    except novel_sources.SourceError:
                        auto_job = None
            res["autoJob"] = auto_job
            self.send_json(200, res)
            return

        if path == "/mkread/api/v1/search/detail" and self.command == "POST":
            user = self.require_user()
            data = self.read_json(max_body=8192)
            try:
                detail = novel_sources.fetch_book_detail(
                    source=str(data.get("source") or ""),
                    url=str(data.get("url") or ""),
                    title_hint=str(data.get("title") or ""),
                    author_hint=str(data.get("author") or ""),
                )
            except novel_sources.SourceError as err:
                raise APIError(400, str(err)) from None
            except Exception as err:
                raise APIError(502, f"读取书籍详情失败：{err}") from None
            bid = detail.get("bookId") or ""
            existing = STORE.get_book(user["owner"], bid) if bid else None
            if existing and not existing.get("deleted"):
                detail["existingRevision"] = existing["revision"]
                detail["existingChapters"] = existing["chapterCount"]
            else:
                detail["existingRevision"] = 0
                detail["existingChapters"] = 0
            self.send_json(200, {"ok": True, "detail": detail})
            return

        if path == "/mkread/api/v1/search/import" and self.command == "POST":
            user = self.require_user()
            data = self.read_json(max_body=8192)
            try:
                job = IMPORTER.start_import(
                    user["owner"],
                    source=str(data.get("source") or ""),
                    url=str(data.get("url") or ""),
                    title=str(data.get("title") or ""),
                    author=str(data.get("author") or ""),
                )
            except novel_sources.SourceError as err:
                raise APIError(400, str(err)) from None
            self.send_json(200, {"ok": True, "job": job})
            return

        if path == "/mkread/api/v1/search/jobs" and self.command == "GET":
            user = self.require_user()
            self.send_json(200, {"ok": True, "jobs": IMPORTER.list_jobs(user["owner"])})
            return

        if path == "/mkread/api/v1/search/jobs/clear" and self.command == "POST":
            user = self.require_user()
            removed = IMPORTER.clear_finished_jobs(user["owner"])
            self.send_json(200, {"ok": True, "removed": removed})
            return

        if path.startswith("/mkread/api/v1/search/jobs/") and self.command == "GET":
            user = self.require_user()
            jid = unquote(path.rsplit("/", 1)[-1]).strip()
            if not JOB_ID_RE.fullmatch(jid):
                raise APIError(400, "导入任务 ID 无效。")
            job = IMPORTER.get_job(user["owner"], jid)
            if not job:
                raise APIError(404, "未找到该导入任务。")
            self.send_json(200, {"ok": True, "job": job})
            return

        if path == "/mkread/api/v1/books/delete" and self.command == "POST":
            user = self.require_user()
            data = self.read_json()
            bid = str(data.get("id") or "").strip()
            if not BOOK_ID_RE.fullmatch(bid):
                raise APIError(400, "书籍 ID 无效。")
            if not STORE.delete_book(user["owner"], bid):
                raise APIError(404, "未找到该书籍。")
            self.send_json(200, {"ok": True})
            return

        raise APIError(404, "接口不存在。")

    def dispatch(self):
        try:
            self.handle_request()
        except APIError as err:
            self.send_json(err.status, {"ok": False, "message": err.message, "detail": err.message})
        except Exception as err:
            print(f"[mkread] internal error: {type(err).__name__}: {err}", file=sys.stderr)
            self.send_json(500, {"ok": False, "message": "云书库处理失败，请稍后重试。", "detail": "internal error"})

    do_GET = dispatch
    do_HEAD = dispatch
    do_POST = dispatch


class MKreadServer(ThreadingHTTPServer):
    daemon_threads = True

    def get_request(self):
        conn, addr = super().get_request()
        conn.settimeout(120)
        return conn, addr


def main():
    STORE.init_schema()
    interrupted = STORE.mark_interrupted_import_logs()
    if interrupted:
        print(f"[mkread] marked {interrupted} interrupted import log(s) as failed", file=sys.stderr, flush=True)
    host = CFG.get("BIND_HOST", "127.0.0.1")
    port = int(CFG.get("BIND_PORT", "18752"))
    print(f"[mkread] listening on {host}:{port}", flush=True)
    with MKreadServer((host, port), MKreadHandler) as srv:
        srv.serve_forever()


if __name__ == "__main__":
    main()
