"""Multi-source online novel search and MKBook auto-packaging engine for MKread Cloud.

Standard library only (reuses tools/mkbook/mkbook.py). All outbound requests are strictly
restricted to the hardcoded allowlist of verified public novel sources (zero SSRF).
"""
from __future__ import annotations

from concurrent.futures import ThreadPoolExecutor, as_completed
from datetime import datetime, timezone
import gzip
import hashlib
import html as _html
import http.client
import json
import os
from pathlib import Path
import random
import re
import secrets
import shutil
import ssl
import sys
import tempfile
import threading
from threading import Lock
import time
import traceback
from urllib.error import HTTPError, URLError
from urllib.parse import quote, urlencode, urljoin, urlsplit
from urllib.request import ProxyHandler, Request, build_opener
import zlib

import mkbook

USER_AGENT = (
    "Mozilla/5.0 (Windows NT 10.0; Win64; x64) "
    "AppleWebKit/537.36 (KHTML, like Gecko) Chrome/131.0.0.0 Safari/537.36"
)
SSL_CTX = ssl.create_default_context()
MAX_TXT_BYTES = 40 * 1024 * 1024
MAX_COVER_BYTES = 5 * 1024 * 1024
MAX_CRAWL_CHAPTERS = 1800
CHAPTER_WORKERS = 6
MAX_SINGLE_CHAPTER_CHARS = 60_000
CHUNK_TARGET_CHARS = 18_000
RETRYABLE_HTTP_CODES = {408, 425, 429, 500, 502, 503, 504}

SOURCES = [
    {
        "id": "txt520",
        "label": "TXT520 整本直下",
        "fastTxt": True,
        "summary": "玄幻 / 都市 / 科幻 / 二次元 / 同人，支持整本 TXT 极速下载",
        "bookUrlRe": re.compile(r"^https://www\.txt520\.com/[a-z0-9_-]+/\d+\.html$"),
        "allowedHosts": {"www.txt520.com", "txt520.com"},
    },
    {
        "id": "quanben",
        "label": "全本小说网",
        "fastTxt": False,
        "summary": "经典完结长篇全本网文库（支持极速并发抓章，整本仅需数秒）",
        "bookUrlRe": re.compile(r"^https://www\.quanben\.io/n/[a-z0-9_-]+/$"),
        "allowedHosts": {"www.quanben.io", "quanben.io"},
    },
    {
        "id": "sfacg",
        "label": "SF 轻小说",
        "fastTxt": False,
        "summary": "二次元 / 轻小说库（含封面与分卷，免费章节直抓）",
        "bookUrlRe": re.compile(r"^https://book\.sfacg\.com/Novel/\d+/?$"),
        "allowedHosts": {"book.sfacg.com", "s.sfacg.com", "rs.sfacg.com"},
    },
    {
        "id": "linovel",
        "label": "轻之文库",
        "fastTxt": False,
        "summary": "原创轻小说平台（含封面与分卷）",
        "bookUrlRe": re.compile(r"^https://www\.linovel\.net/book/\d+\.html$"),
        "allowedHosts": {"www.linovel.net", "linovel.net", "rin.linovel.net"},
    },
    {
        "id": "piaotia",
        "label": "飘天文学",
        "fastTxt": False,
        "summary": "中文连载与完结热门网文，目录齐全含封面（源站单 IP 限速，长篇耗时较久）",
        "bookUrlRe": re.compile(r"^https://www\.piaotia\.com/bookinfo/\d+/\d+\.html$"),
        "allowedHosts": {"www.piaotia.com", "piaotia.com"},
    },
]
SOURCE_MAP = {s["id"]: s for s in SOURCES}

WATERMARK_LINE_RE = re.compile(
    r"(?:飘天文学|www\.piaotia\.com|piaotia\.com|quanben\.io|全本小说网|"
    r"txt520|www\.txt520|记住本站网址|手机版阅读网址|请收藏本站|"
    r"最新章节全文阅读|本章未完.*下一页|一秒记住|无弹窗小说网)",
    re.I,
)
SCRIPT_STYLE_RE = re.compile(r"<(?:script|style|noscript)[^>]*>.*?</(?:script|style|noscript)>", re.S | re.I)
TAG_RE = re.compile(r"<[^>]+>")
TITLE_NOISE_RE = re.compile(r"(?:\((?:全本|完结|\d+-\d+|精校|校对)[^)]*\)|（(?:全本|完结|\d+-\d+)[^）]*）|\s+)")
TXT_EXTRA_HEADING_RE = re.compile(
    r"^\s*(?:(?:正文\s+)?第\s*[零〇一二两兩三四五六七八九十百千万萬0-9]{1,12}\s*[章节節卷捲回部篇话話集]"
    r"|(?:[卷捲部篇]\s*[零〇一二两兩三四五六七八九十百千万萬0-9]{1,12})"
    r"|(?:序章|序幕|楔子|终章|終章|终幕|終幕|后记|後記|尾声|尾聲|番外.{0,20}|幕间.{0,20}|幕間.{0,20}))"
    r"(?:[\s:：._\-、]+.{0,60})?\s*$",
    re.I,
)
NUMERIC_HEADING_RE = re.compile(r"^\s*0*(\d{1,4})(?:[\s.:：\-、]+|(?=[^\d\s/%/“\"‘'（(《【]))(.{1,42})\s*$")
PIAOTIA_TOPLINK_RE = re.compile(r'<div[^>]*class=["\']?toplink["\']?[^>]*>.*?</div>', re.S | re.I)
PIAOTIA_TABLE_RE = re.compile(r"<table[^>]*>.*?</table>", re.S | re.I)
PIAOTIA_END_RE = re.compile(
    r"(?:<!--\s*翻页上AD开始\s*-->|<!--\s*翻页下AD开始\s*-->|<div[^>]*class=[\"']?bottomlink[\"']?[^>]*>|<div[^>]*id=[\"']?footer[\"']?[^>]*>)",
    re.I,
)


def _make_book_id(prefix: str, raw_slug: str) -> str:
    clean = re.sub(r"[^a-z0-9._-]+", "-", (raw_slug or "").lower()).strip("-._")
    if not clean:
        clean = secrets.token_hex(4)
    candidate = f"{prefix}-{clean}"
    candidate = re.sub(r"-{2,}", "-", candidate)[:60].rstrip("-._")
    if len(candidate) < 2 or not candidate[0].isalnum():
        candidate = f"web-{secrets.token_hex(4)}"
    return candidate


def _split_long_chapter(title: str, body: str) -> list[mkbook.Chapter]:
    if len(body) <= MAX_SINGLE_CHAPTER_CHARS:
        return [mkbook.Chapter(title=title, text=body)]
    parts: list[mkbook.Chapter] = []
    paras = body.split("\n")
    buf: list[str] = []
    buf_len = 0
    idx = 1
    for p in paras:
        if buf and buf_len + len(p) + 1 > CHUNK_TARGET_CHARS:
            parts.append(mkbook.Chapter(title=f"{title}（{idx}）", text="\n".join(buf)))
            idx += 1
            buf = []
            buf_len = 0
        # Also guard against a single giant line without newlines
        if len(p) > MAX_SINGLE_CHAPTER_CHARS:
            for start in range(0, len(p), CHUNK_TARGET_CHARS):
                seg = p[start : start + CHUNK_TARGET_CHARS].strip()
                if seg:
                    parts.append(mkbook.Chapter(title=f"{title}（{idx}）", text=seg))
                    idx += 1
            continue
        buf.append(p)
        buf_len += len(p) + 1
    if buf:
        parts.append(mkbook.Chapter(title=f"{title}（{idx}）", text="\n".join(buf)))
    return parts


def _detect_txt_headings(lines: list[str]) -> list[int]:
    heads = [i for i, line in enumerate(lines) if len(line.strip()) <= 80 and TXT_EXTRA_HEADING_RE.match(line)]
    if len(heads) >= 3:
        return heads
    # Fallback for TXT files using numbered chapters like "001 标题" or "001标题"
    numeric_hits: list[tuple[int, int]] = []
    last_num = 0
    for i, line in enumerate(lines):
        st = line.strip()
        if not st or len(st) > 50:
            continue
        m = NUMERIC_HEADING_RE.match(st)
        if not m:
            continue
        num = int(m.group(1))
        rest = m.group(2).strip()
        # Reject dialogue/sentence lines ending with full sentence punctuation
        if rest.endswith(("。", "！", "？", "”", "」", "，", "；")):
            continue
        if num == 0:
            continue
        if last_num == 0:
            if num <= 5:
                numeric_hits.append((i, num))
                last_num = num
        elif last_num < num <= last_num + 20:
            numeric_hits.append((i, num))
            last_num = num
    if len(numeric_hits) >= 5:
        return [i for i, _ in numeric_hits]
    return heads


def _extract_piaotia_chapter_body(ch_html: str, chapter_title: str) -> str:
    cleaned_html = SCRIPT_STYLE_RE.sub("", ch_html)
    # Piaotia chapter layout: <H1>...</H1> -> <div class="toplink">...</div> -> ad <table> -> body text -> <!-- 翻页上AD开始 --> -> <div class="bottomlink">
    start_pos = -1
    m_top = PIAOTIA_TOPLINK_RE.search(cleaned_html)
    if m_top:
        start_pos = m_top.end()
    else:
        m_h1 = re.search(r"</h1>", cleaned_html, re.I)
        if m_h1:
            start_pos = m_h1.end()
    if start_pos >= 0:
        cleaned_html = cleaned_html[start_pos:]
    m_end = PIAOTIA_END_RE.search(cleaned_html)
    if m_end and m_end.start() > 0:
        cleaned_html = cleaned_html[: m_end.start()]
    cleaned_html = PIAOTIA_TABLE_RE.sub("", cleaned_html)
    return _clean_lines(_strip_html(cleaned_html), chapter_title=chapter_title)


def _format_crawl_failure(source_label: str, total: int, failed_reasons: dict[str, int]) -> str:
    if failed_reasons:
        top_reason, top_cnt = max(failed_reasons.items(), key=lambda kv: kv[1])
        if "429" in top_reason:
            return f"{source_label}触发频率限制 (HTTP 429，出现 {top_cnt} 次)，请稍后重试或切换其他书源。"
        if "403" in top_reason:
            return f"{source_label}拒绝访问 (HTTP 403，出现 {top_cnt} 次)，建议切换其他书源。"
        if "timed out" in top_reason.lower() or "timeout" in top_reason.lower():
            return f"连接{source_label}超时（{top_cnt} 次），请稍后重试或切换其他书源。"
        return f"抓取{source_label}正文失败（共 {total} 章，主要原因：{top_reason}）。"
    return f"未能从{source_label}提取到有效章节正文（页面结构可能已变更或全为锁章）。"


class SourceError(Exception):
    """Raised when a novel source fails validation or fetching."""


def list_sources() -> list[dict]:
    return [
        {
            "id": s["id"],
            "label": s["label"],
            "fastTxt": s["fastTxt"],
            "summary": s["summary"],
        }
        for s in SOURCES
    ]


def _host_allowed(url: str, allowed_hosts: set[str]) -> bool:
    p = urlsplit(url)
    if p.scheme not in ("http", "https"):
        return False
    host = (p.hostname or "").lower()
    return host in allowed_hosts


def _decompress_body(raw: bytes, encoding: str) -> bytes:
    enc = (encoding or "").strip().lower()
    if enc == "gzip":
        try:
            return gzip.decompress(raw)
        except Exception:
            return raw
    if enc == "deflate":
        try:
            return zlib.decompress(raw)
        except Exception:
            try:
                return zlib.decompress(raw, -zlib.MAX_WBITS)
            except Exception:
                return raw
    return raw


class _AdaptivePacer:
    """Thread-safe adaptive rate limiter that backs off gently on HTTP 429 and ramps back up."""

    def __init__(self, initial_rps: float = 3.2, min_rps: float = 1.6, max_rps: float = 4.2):
        self._lock = Lock()
        self._rps = initial_rps
        self._min_rps = min_rps
        self._max_rps = max_rps
        self._next_slot = 0.0
        self._cooldown_until = 0.0
        self._ok_streak = 0

    def acquire(self) -> None:
        while True:
            with self._lock:
                now = time.monotonic()
                wait_cd = self._cooldown_until - now
                if wait_cd > 0:
                    sleep_for = wait_cd
                else:
                    interval = 1.0 / self._rps
                    slot = max(now, self._next_slot)
                    self._next_slot = slot + interval
                    sleep_for = slot - now
                    if sleep_for <= 0:
                        return
                    # Reserved our slot; sleep outside the lock
                    break
            time.sleep(min(sleep_for, 1.5))
        if sleep_for > 0:
            time.sleep(sleep_for)

    def on_success(self) -> None:
        with self._lock:
            self._ok_streak += 1
            if self._ok_streak >= 18 and self._rps < self._max_rps:
                self._rps = min(self._max_rps, self._rps + 0.15)
                self._ok_streak = 0

    def on_rate_limit(self, retry_after: float = 0.0) -> None:
        with self._lock:
            self._ok_streak = 0
            self._rps = max(self._min_rps, self._rps * 0.78)
            pause = max(0.85, min(retry_after or 0.0, 4.0))
            self._cooldown_until = max(self._cooldown_until, time.monotonic() + pause)
            self._next_slot = max(self._next_slot, self._cooldown_until)


class _KeepAliveClient:
    """Thread-local HTTP/1.1 Keep-Alive + gzip fetcher strictly restricted to allowed_hosts."""

    def __init__(
        self,
        allowed_hosts: set[str],
        *,
        timeout: float = 12.0,
        max_bytes: int = 8 * 1024 * 1024,
        pacer: _AdaptivePacer | None = None,
    ):
        self.allowed_hosts = allowed_hosts
        self.timeout = timeout
        self.max_bytes = max_bytes
        self.pacer = pacer
        self._local = threading.local()
        self._lock = Lock()
        self._all_conns: set[http.client.HTTPConnection] = set()

    def _get_conn(self, scheme: str, host: str, port: int) -> http.client.HTTPConnection:
        conns: dict[tuple[str, str, int], http.client.HTTPConnection] = getattr(self._local, "conns", None)
        if conns is None:
            conns = {}
            self._local.conns = conns
        key = (scheme, host, port)
        conn = conns.get(key)
        if conn is None:
            if scheme == "https":
                conn = http.client.HTTPSConnection(host, port, timeout=self.timeout, context=SSL_CTX)
            else:
                conn = http.client.HTTPConnection(host, port, timeout=self.timeout)
            conns[key] = conn
            with self._lock:
                self._all_conns.add(conn)
        return conn

    def _drop_conn(self, scheme: str, host: str, port: int) -> None:
        conns = getattr(self._local, "conns", None)
        if not conns:
            return
        conn = conns.pop((scheme, host, port), None)
        if conn is not None:
            with self._lock:
                self._all_conns.discard(conn)
            try:
                conn.close()
            except Exception:
                pass

    def close_all(self) -> None:
        with self._lock:
            conns = list(self._all_conns)
            self._all_conns.clear()
        for conn in conns:
            try:
                conn.close()
            except Exception:
                pass

    def get(
        self,
        url: str,
        *,
        headers: dict[str, str] | None = None,
        retries: int = 3,
    ) -> tuple[str, bytes]:
        if not _host_allowed(url, self.allowed_hosts):
            raise SourceError("目标地址不在允许的书源域名内。")
        hdr = {
            "User-Agent": USER_AGENT,
            "Accept": "text/html,application/xhtml+xml,application/xml;q=0.9,*/*;q=0.8",
            "Accept-Language": "zh-CN,zh;q=0.9,en;q=0.5",
            "Accept-Encoding": "gzip, deflate",
            "Connection": "keep-alive",
        }
        if headers:
            hdr.update(headers)

        last_err: Exception | None = None
        attempts = max(1, retries + 1)
        for attempt in range(attempts):
            cur_url = url
            try:
                for _hop in range(4):
                    if not _host_allowed(cur_url, self.allowed_hosts):
                        raise SourceError("跳转域名超出书源白名单。")
                    if self.pacer is not None:
                        self.pacer.acquire()
                    parts = urlsplit(cur_url)
                    scheme = parts.scheme.lower()
                    host = (parts.hostname or "").lower()
                    port = parts.port or (443 if scheme == "https" else 80)
                    path = parts.path or "/"
                    if parts.query:
                        path = f"{path}?{parts.query}"

                    conn = self._get_conn(scheme, host, port)
                    try:
                        conn.request("GET", path, headers=hdr)
                        resp = conn.getresponse()
                        status = resp.status
                        enc = resp.getheader("Content-Encoding") or ""
                        loc = resp.getheader("Location") or ""
                        ra_hdr = resp.getheader("Retry-After") or ""
                        chunks = []
                        total = 0
                        while True:
                            chunk = resp.read(65536)
                            if not chunk:
                                break
                            total += len(chunk)
                            if total > self.max_bytes:
                                self._drop_conn(scheme, host, port)
                                raise SourceError("下载文件超出大小限制。")
                            chunks.append(chunk)
                        if resp.will_close:
                            self._drop_conn(scheme, host, port)
                    except SourceError:
                        raise
                    except (http.client.HTTPException, OSError, TimeoutError) as err:
                        self._drop_conn(scheme, host, port)
                        raise err

                    if status in (301, 302, 303, 307, 308) and loc:
                        cur_url = urljoin(cur_url, loc)
                        continue
                    if status == 200:
                        if self.pacer is not None:
                            self.pacer.on_success()
                        return cur_url, _decompress_body(b"".join(chunks), enc)
                    if status in RETRYABLE_HTTP_CODES:
                        retry_after = float(int(ra_hdr.strip())) if ra_hdr.strip().isdigit() else 0.0
                        if status == 429 and self.pacer is not None:
                            self.pacer.on_rate_limit(retry_after)
                        raise HTTPError(cur_url, status, f"HTTP {status}", resp.headers, None)
                    raise HTTPError(cur_url, status, f"HTTP {status}", resp.headers, None)
                raise SourceError("重定向次数过多。")
            except SourceError:
                raise
            except HTTPError as err:
                last_err = err
                if err.code not in RETRYABLE_HTTP_CODES or attempt >= attempts - 1:
                    raise
                if err.code == 429 and self.pacer is not None:
                    # Pacer already enforced cooldown; tiny jitter avoids thundering herd
                    time.sleep(random.uniform(0.1, 0.35))
                else:
                    time.sleep((0.7 if err.code == 429 else 0.35) * (attempt + 1) + random.uniform(0.05, 0.25))
            except (URLError, TimeoutError, OSError, http.client.HTTPException) as err:
                last_err = err
                if attempt >= attempts - 1:
                    raise
                time.sleep(0.35 * (attempt + 1) + random.uniform(0.05, 0.2))
        assert last_err is not None
        raise last_err


def _http_fetch(
    url: str,
    *,
    allowed_hosts: set[str],
    data: bytes | None = None,
    headers: dict[str, str] | None = None,
    timeout: float = 12.0,
    max_bytes: int = 8 * 1024 * 1024,
    retries: int = 2,
) -> tuple[str, bytes]:
    if not _host_allowed(url, allowed_hosts):
        raise SourceError("目标地址不在允许的书源域名内。")
    hdr = {
        "User-Agent": USER_AGENT,
        "Accept": "text/html,application/xhtml+xml,application/xml;q=0.9,*/*;q=0.8",
        "Accept-Language": "zh-CN,zh;q=0.9,en;q=0.5",
        "Accept-Encoding": "gzip, deflate",
    }
    if headers:
        hdr.update(headers)
    opener = build_opener(ProxyHandler({}))
    last_err: Exception | None = None
    attempts = max(1, retries + 1)
    for attempt in range(attempts):
        req = Request(url, data=data, headers=hdr)
        try:
            with opener.open(req, timeout=timeout) as resp:
                final_url = resp.geturl()
                if not _host_allowed(final_url, allowed_hosts):
                    raise SourceError("跳转域名超出书源白名单。")
                enc = resp.headers.get("Content-Encoding", "") if resp.headers else ""
                chunks = []
                total = 0
                while True:
                    chunk = resp.read(65536)
                    if not chunk:
                        break
                    total += len(chunk)
                    if total > max_bytes:
                        raise SourceError("下载文件超出大小限制。")
                    chunks.append(chunk)
                return final_url, _decompress_body(b"".join(chunks), enc)
        except SourceError:
            raise
        except HTTPError as err:
            last_err = err
            if err.code not in RETRYABLE_HTTP_CODES or attempt >= attempts - 1:
                raise
            retry_after = 0.0
            try:
                ra_hdr = err.headers.get("Retry-After", "") if err.headers else ""
                if ra_hdr.strip().isdigit():
                    retry_after = min(8.0, float(int(ra_hdr.strip())))
            except Exception:
                retry_after = 0.0
            backoff = max(retry_after, (0.8 if err.code == 429 else 0.4) * (attempt + 1) + random.uniform(0.1, 0.4))
            time.sleep(backoff)
        except (URLError, TimeoutError, OSError, http.client.HTTPException) as err:
            last_err = err
            if attempt >= attempts - 1:
                raise
            time.sleep(0.45 * (attempt + 1) + random.uniform(0.05, 0.25))
    assert last_err is not None
    raise last_err


def _strip_html(fragment: str) -> str:
    s = SCRIPT_STYLE_RE.sub("", fragment)
    s = re.sub(r"<br\s*/?>", "\n", s, flags=re.I)
    s = re.sub(r"</(?:p|div|li|h[1-6]|tr)>", "\n", s, flags=re.I)
    s = TAG_RE.sub("", s)
    s = _html.unescape(s).replace("\xa0", " ").replace("\u3000", " ")
    return s


def _clean_lines(raw_text: str, *, chapter_title: str = "") -> str:
    lines = []
    title_norm = re.sub(r"\s+", "", chapter_title)
    for raw in raw_text.replace("\r\n", "\n").replace("\r", "\n").split("\n"):
        line = raw.strip(" \t\u3000\u00a0")
        if not line:
            continue
        if WATERMARK_LINE_RE.search(line) and len(line) <= 120:
            continue
        if not lines and title_norm and re.sub(r"\s+", "", line) == title_norm:
            continue
        lines.append(line)
    return mkbook.normalize_text("\n".join(lines))


def _fetch_cover(cover_url: str, allowed_hosts: set[str], referer: str) -> tuple[str, bytes] | None:
    if not cover_url or not _host_allowed(cover_url, allowed_hosts):
        return None
    try:
        _, raw = _http_fetch(
            cover_url,
            allowed_hosts=allowed_hosts,
            headers={"Referer": referer, "Accept": "image/*,*/*;q=0.8"},
            timeout=8.0,
            max_bytes=MAX_COVER_BYTES,
        )
        ext = mkbook.image_type(raw)
        if ext and len(raw) <= MAX_COVER_BYTES:
            return (ext, raw)
    except Exception:
        pass
    return None


def _norm_for_match(text: str) -> str:
    s = TITLE_NOISE_RE.sub("", (text or "").strip().lower())
    s = re.sub(r"[《》「」『』【】\[\]()（）:：\-_·•!！?？,，.。]", "", s)
    return s


def _score_result(query: str, item: dict) -> int:
    q = _norm_for_match(query)
    t = _norm_for_match(item.get("title", ""))
    a = _norm_for_match(item.get("author", ""))
    score = 0
    if q and t == q:
        score += 100
    elif q and t.startswith(q):
        score += 75
    elif q and q in t:
        score += 55
    elif q and q in a:
        score += 40
    elif q:
        # Character overlap ratio (helps Simplified/Traditional slight variants like 斗破 / 鬥破)
        overlap = sum(1 for ch in set(q) if ch in t)
        if overlap:
            score += int(45 * overlap / max(len(set(q)), 1))
    if item.get("fastTxt"):
        score += 8
    elif item.get("source") == "quanben":
        score += 6
    return score


# ------------------------------------------------------------------ Source 1: TXT520


def _search_txt520(query: str, timeout: float = 10.0) -> list[dict]:
    hosts = SOURCE_MAP["txt520"]["allowedHosts"]
    payload = urlencode({"keyboard": query, "show": "title,fantitle", "classid": "0"}).encode("utf-8")
    _, raw = _http_fetch(
        "https://www.txt520.com/e/search/index.php",
        allowed_hosts=hosts,
        data=payload,
        headers={"Referer": "https://www.txt520.com/", "Content-Type": "application/x-www-form-urlencoded"},
        timeout=timeout,
    )
    doc = raw.decode("utf-8", errors="replace")
    results = []
    seen = set()
    # Parse each result link block ending in /<cat>/<id>.html
    for m in re.finditer(r'<a[^>]+href="(/[a-z0-9_-]+/\d+\.html)"[^>]*>(.*?)</a>', doc, re.S | re.I):
        href = m.group(1)
        url = urljoin("https://www.txt520.com", href)
        if url in seen or not SOURCE_MAP["txt520"]["bookUrlRe"].match(url):
            continue
        inner = _strip_html(m.group(2))
        lines = [l.strip() for l in inner.split("\n") if l.strip()]
        if not lines:
            continue
        title = lines[0][:120]
        if len(title) < 2 or title in ("首页", "下载", "txt下载"):
            continue
        author = ""
        size_hint = ""
        desc_parts = []
        for ln in lines[1:]:
            am = re.search(r"作者[:：]\s*([^\s\d]{1,30}|[^\d]{1,24})", ln)
            if am and not author:
                author = re.sub(r"\d{4}-\d{2}-\d{2}.*$", "", am.group(1)).strip()
            sm = re.search(r"(\d+(?:\.\d+)?\s*(?:KB|MB|GB))", ln, re.I)
            if sm and not size_hint:
                size_hint = sm.group(1)
            if not am and not sm:
                desc_parts.append(ln)
        seen.add(url)
        results.append(
            {
                "source": "txt520",
                "sourceLabel": SOURCE_MAP["txt520"]["label"],
                "fastTxt": True,
                "title": title,
                "author": author,
                "url": url,
                "coverUrl": "",
                "description": " ".join(desc_parts)[:240],
                "extra": f"{size_hint} | 整本直下" if size_hint else "整本 TXT 直下",
            }
        )
        if len(results) >= 12:
            break
    return results


def _fetch_txt520_book(url: str, title_hint: str, author_hint: str, progress_cb) -> mkbook.Book:
    hosts = SOURCE_MAP["txt520"]["allowedHosts"]
    progress_cb("fetching", 0, 3, "正在获取 TXT520 下载链接…")
    _, raw = _http_fetch(url, allowed_hosts=hosts, headers={"Referer": "https://www.txt520.com/"}, timeout=15.0)
    page = raw.decode("utf-8", errors="replace")

    h1 = re.search(r"<h1[^>]*>(.*?)</h1>", page, re.S | re.I)
    title = title_hint or (_strip_html(h1.group(1)).strip() if h1 else "") or "未命名小说"
    title = re.sub(r"\s+", " ", title).strip()[:160]
    author = author_hint
    if not author:
        am = re.search(r"作者[:：]\s*([^<\r\n]{1,40})", _strip_html(page))
        if am:
            author = am.group(1).strip()

    dm = re.search(r'href="([^"]*/e/DownSys/page/[^"]+\.html)"', page, re.I)
    if not dm:
        raise SourceError("未在 TXT520 页面找到 TXT 下载入口。")
    down_page_url = urljoin(url, dm.group(1))

    progress_cb("fetching", 1, 3, "正在解析整本 TXT 直链…")
    down_page_final, dp_raw = _http_fetch(down_page_url, allowed_hosts=hosts, headers={"Referer": url}, timeout=15.0)
    dp_html = dp_raw.decode("utf-8", errors="replace")
    sm = re.search(r'href="([^"]*doaction\.php\?enews=DownSoft[^"]*)"', dp_html, re.I)
    if not sm:
        raise SourceError("未找到 TXT520 文件下载地址。")
    soft_url = urljoin(down_page_final, _html.unescape(sm.group(1)))

    progress_cb("fetching", 2, 3, "正在高速下载整本 TXT…")
    _, txt_bytes = _http_fetch(
        soft_url,
        allowed_hosts=hosts,
        headers={"Referer": down_page_final},
        timeout=60.0,
        max_bytes=MAX_TXT_BYTES,
    )
    if len(txt_bytes) < 512:
        raise SourceError("下载到的 TXT 内容过短，可能源站暂时不可用。")

    text = mkbook.decode_text_file(txt_bytes).replace("\r\n", "\n").replace("\r", "\n")
    progress_cb("packaging", 3, 3, "正在智能分章并打包为 MKBook…")

    lines = text.split("\n")
    heads = _detect_txt_headings(lines)
    chapters: list[mkbook.Chapter] = []
    if not heads:
        cleaned = _clean_lines(text)
        if not cleaned:
            raise SourceError("TXT 正文为空。")
        chapters.extend(_split_long_chapter("正文", cleaned))
    else:
        # Extract intro from header lines before first chapter if present
        preface_raw = "\n".join(lines[: heads[0]])
        if not author:
            am2 = re.search(r"作者[:：]\s*([^\r\n]{1,40})", preface_raw)
            if am2:
                author = am2.group(1).strip()
        for n, start in enumerate(heads):
            end = heads[n + 1] if n + 1 < len(heads) else len(lines)
            ch_title = lines[start].strip()[:180]
            body = _clean_lines("\n".join(lines[start + 1 : end]), chapter_title=ch_title)
            if body:
                chapters.extend(_split_long_chapter(ch_title, body))
    if not chapters:
        raise SourceError("未能从 TXT 中提取到有效章节。")

    slug = re.sub(r"[^a-z0-9]+", "-", urlsplit(url).path.lower().replace(".html", "")).strip("-")
    book_id = _make_book_id("web-txt520", slug)
    return mkbook.Book(
        id=book_id,
        title=title,
        author=author or None,
        description=f"来源：TXT520 整本直下（{len(chapters)} 章）",
        chapters=chapters,
    )


# ------------------------------------------------------------------ Source 2: Piaotia


def _search_piaotia(query: str, timeout: float = 10.0) -> list[dict]:
    hosts = SOURCE_MAP["piaotia"]["allowedHosts"]
    try:
        q_gbk = quote(query.encode("gbk"))
    except UnicodeEncodeError:
        q_gbk = quote(query.encode("gb18030", errors="ignore"))
    body = f"searchtype=articlename&searchkey={q_gbk}".encode("ascii")
    final_url, raw = _http_fetch(
        "https://www.piaotia.com/modules/article/search.php",
        allowed_hosts=hosts,
        data=body,
        headers={"Referer": "https://www.piaotia.com/", "Content-Type": "application/x-www-form-urlencoded"},
        timeout=timeout,
    )
    doc = raw.decode("gb18030", errors="replace")

    # Single-hit direct redirect to /bookinfo/x/xxxx.html
    if SOURCE_MAP["piaotia"]["bookUrlRe"].match(final_url):
        title_m = re.search(r"<h1[^>]*>(.*?)</h1>", doc, re.S | re.I)
        title = _strip_html(title_m.group(1)).strip() if title_m else ""
        if not title:
            tm = re.search(r"<title>(.*?)</title>", doc, re.S | re.I)
            title = _strip_html(tm.group(1)).split("最新章节")[0].strip() if tm else query
        author_m = re.search(r"作\s*者[:：]\s*([^<\r\n&]{1,40})", _strip_html(doc))
        author = author_m.group(1).strip() if author_m else ""
        cov_m = re.search(r'<img[^>]+src="([^"]*/files/article/image/[^"]+)"', doc)
        cover_url = urljoin("https://www.piaotia.com", cov_m.group(1)) if cov_m else ""
        return [
            {
                "source": "piaotia",
                "sourceLabel": SOURCE_MAP["piaotia"]["label"],
                "fastTxt": False,
                "title": title,
                "author": author,
                "url": final_url,
                "coverUrl": cover_url,
                "description": "",
                "extra": "精准匹配 | 源站限速",
            }
        ]

    # Multi-result table
    results = []
    seen = set()
    for m in re.finditer(
        r'<tr[^>]*>\s*<td class="odd"><a href="([^"]+)">([^<]+)</a></td>\s*'
        r'<td class="even"><a[^>]*>([^<]*)</a></td>\s*<td class="odd">([^<]*)</td>',
        doc,
        re.S | re.I,
    ):
        url = urljoin("https://www.piaotia.com", m.group(1).strip())
        if url in seen or not SOURCE_MAP["piaotia"]["bookUrlRe"].match(url):
            continue
        seen.add(url)
        title = _html.unescape(m.group(2)).strip()
        latest = _html.unescape(m.group(3)).strip()
        author = _html.unescape(m.group(4)).strip()
        results.append(
            {
                "source": "piaotia",
                "sourceLabel": SOURCE_MAP["piaotia"]["label"],
                "fastTxt": False,
                "title": title,
                "author": author,
                "url": url,
                "coverUrl": "",
                "description": f"最新：{latest}" if latest else "",
                "extra": "飘天连载/全本 | 源站限速",
            }
        )
        if len(results) >= 12:
            break
    return results


def _fetch_piaotia_book(url: str, title_hint: str, author_hint: str, progress_cb) -> mkbook.Book:
    hosts = SOURCE_MAP["piaotia"]["allowedHosts"]
    m = re.search(r"/bookinfo/(\d+)/(\d+)\.html$", url)
    if not m:
        raise SourceError("飘天书籍链接格式无效。")
    sub, aid = m.group(1), m.group(2)

    progress_cb("fetching", 0, 1, "正在读取飘天文学书籍信息与目录…")
    _, info_raw = _http_fetch(url, allowed_hosts=hosts, timeout=15.0)
    info_html = info_raw.decode("gb18030", errors="replace")
    title = title_hint
    if not title:
        h1 = re.search(r"<h1[^>]*>(.*?)</h1>", info_html, re.S | re.I)
        title = _strip_html(h1.group(1)).strip() if h1 else f"piaotia-{aid}"
    author = author_hint
    if not author:
        am = re.search(r"作\s*者[:：]\s*([^<\r\n&]{1,40})", _strip_html(info_html))
        if am:
            author = am.group(1).strip()

    cover_url = f"https://www.piaotia.com/files/article/image/{sub}/{aid}/{aid}s.jpg"
    cover = _fetch_cover(cover_url, hosts, url)

    catalog_url = f"https://www.piaotia.com/html/{sub}/{aid}/"
    _, cat_raw = _http_fetch(catalog_url, allowed_hosts=hosts, headers={"Referer": url}, timeout=15.0)
    cat_html = cat_raw.decode("gb18030", errors="replace")
    raw_chs = re.findall(r'<li><a href="(\d+\.html)">([^<]+)</a></li>', cat_html)
    if not raw_chs:
        raise SourceError("未能在飘天目录页解析到章节列表。")

    truncated = len(raw_chs) > MAX_CRAWL_CHAPTERS
    picked = raw_chs[:MAX_CRAWL_CHAPTERS]
    total = len(picked)
    progress_cb("fetching", 0, total, f"共找到 {total} 章，开始并发抓取…")

    pacer = _AdaptivePacer(initial_rps=3.2, min_rps=1.6, max_rps=4.2)
    ka = _KeepAliveClient(hosts, timeout=14.0, pacer=pacer)

    def fetch_one(idx: int, href: str, ctitle: str) -> tuple[int, str, str, str | None]:
        ch_url = f"{catalog_url}{href}"
        clean_title = _html.unescape(ctitle).strip()
        try:
            _, craw = ka.get(ch_url, headers={"Referer": catalog_url}, retries=4)
            ch_html = craw.decode("gb18030", errors="replace")
            txt = _extract_piaotia_chapter_body(ch_html, clean_title)
            return idx, clean_title, txt, (None if txt else "空正文")
        except Exception as err:
            return idx, clean_title, "", f"{type(err).__name__}: {err}"[:80]

    ordered: dict[int, tuple[str, str]] = {}
    failed_reasons: dict[str, int] = {}
    done = 0
    aborted_reason: str | None = None
    try:
        with ThreadPoolExecutor(max_workers=4) as pool:
            futs = [pool.submit(fetch_one, i, href, ctitle) for i, (href, ctitle) in enumerate(picked)]
            for fut in as_completed(futs):
                idx, ctitle, body, err_tag = fut.result()
                if body:
                    ordered[idx] = (ctitle, body)
                elif err_tag:
                    failed_reasons[err_tag] = failed_reasons.get(err_tag, 0) + 1
                done += 1
                if done >= 15 and not ordered:
                    for pending in futs:
                        pending.cancel()
                    aborted_reason = _format_crawl_failure("飘天文学", total, failed_reasons)
                    break
                if done == total or done % max(1, total // 40) == 0:
                    progress_cb("fetching", done, total, f"正在抓取章节 {done}/{total}（已获取 {len(ordered)} 章）…")
    finally:
        ka.close_all()

    if aborted_reason:
        raise SourceError(aborted_reason)

    chapters: list[mkbook.Chapter] = []
    for i in sorted(ordered):
        chapters.extend(_split_long_chapter(ordered[i][0], ordered[i][1]))
    if not chapters:
        raise SourceError(_format_crawl_failure("飘天文学", total, failed_reasons))

    skipped = total - len(ordered)
    desc = f"来源：飘天文学（共 {len(chapters)} 章）"
    if skipped > 0:
        desc += f"，跳过 {skipped} 个异常/空章"
    if truncated:
        desc += f"，源站共 {len(raw_chs)} 章，已抓取前 {MAX_CRAWL_CHAPTERS} 章"
    return mkbook.Book(
        id=_make_book_id("web-piaotia", aid),
        title=title[:160],
        author=author or None,
        description=desc,
        cover=cover,
        chapters=chapters,
    )


# ------------------------------------------------------------------ Source 3: Quanben.io


def _search_quanben(query: str, timeout: float = 10.0) -> list[dict]:
    hosts = SOURCE_MAP["quanben"]["allowedHosts"]
    url = f"https://www.quanben.io/index.php?c=book&a=search&keywords={quote(query)}"
    _, raw = _http_fetch(url, allowed_hosts=hosts, timeout=timeout)
    doc = raw.decode("utf-8", errors="replace")
    results = []
    seen = set()
    # Parse book cards <div class="list2">...</div>
    for block in re.findall(r'<div class="list2">(.*?)</div>\s*</div>', doc, re.S | re.I):
        lm = re.search(r'<a[^>]+href="(/n/[a-z0-9_-]+/)"[^>]*>.*?<span[^>]*>(.*?)</span>', block, re.S | re.I)
        if not lm:
            continue
        burl = urljoin("https://www.quanben.io", lm.group(1))
        if burl in seen or not SOURCE_MAP["quanben"]["bookUrlRe"].match(burl):
            continue
        seen.add(burl)
        title = _strip_html(lm.group(2)).strip()
        am = re.search(r'itemprop="author"[^>]*>(.*?)<', block, re.S | re.I)
        author = _strip_html(am.group(1)).strip() if am else ""
        dm = re.search(r'itemprop="description"[^>]*>(.*?)</p>', block, re.S | re.I)
        desc = _strip_html(dm.group(1)).strip()[:200] if dm else ""
        cm = re.search(r'<img[^>]+src="([^"]+)"', block)
        cov = urljoin("https://www.quanben.io", cm.group(1)) if cm else ""
        results.append(
            {
                "source": "quanben",
                "sourceLabel": SOURCE_MAP["quanben"]["label"],
                "fastTxt": False,
                "title": title,
                "author": author,
                "url": burl,
                "coverUrl": cov,
                "description": desc,
                "extra": "经典全本 | 极速抓章",
            }
        )
        if len(results) >= 12:
            break
    # Fallback regex if card markup differs slightly
    if not results:
        for href, name in re.findall(r'<a[^>]+href="(/n/[a-z0-9_-]+/)"[^>]*><span itemprop="name">(.*?)</span></a>', doc, re.S):
            burl = urljoin("https://www.quanben.io", href)
            if burl in seen:
                continue
            seen.add(burl)
            results.append(
                {
                    "source": "quanben",
                    "sourceLabel": SOURCE_MAP["quanben"]["label"],
                    "fastTxt": False,
                    "title": _strip_html(name).strip(),
                    "author": "",
                    "url": burl,
                    "coverUrl": "",
                    "description": "",
                    "extra": "经典全本 | 极速抓章",
                }
            )
            if len(results) >= 12:
                break
    return results


def _fetch_quanben_book(url: str, title_hint: str, author_hint: str, progress_cb) -> mkbook.Book:
    hosts = SOURCE_MAP["quanben"]["allowedHosts"]
    slug = urlsplit(url).path.strip("/").split("/")[-1]
    progress_cb("fetching", 0, 1, "正在读取全本小说网目录…")

    _, info_raw = _http_fetch(url, allowed_hosts=hosts, timeout=15.0)
    info_html = info_raw.decode("utf-8", errors="replace")
    title = title_hint
    if not title:
        tm = re.search(r'<h1[^>]*>(.*?)</h1>', info_html, re.S | re.I)
        title = _strip_html(tm.group(1)).strip() if tm else slug
    author = author_hint
    if not author:
        am = re.search(r'itemprop="author"[^>]*>(.*?)<', info_html, re.S | re.I)
        if am:
            author = _strip_html(am.group(1)).strip()
    cm = re.search(r'<img[^>]+itemprop="image"[^>]+src="([^"]+)"', info_html, re.I)
    cover = _fetch_cover(urljoin("https://www.quanben.io", cm.group(1)), hosts, url) if cm else None

    list_url = urljoin(url, "list.html")
    _, list_raw = _http_fetch(list_url, allowed_hosts=hosts, headers={"Referer": url}, timeout=15.0)
    list_html = list_raw.decode("utf-8", errors="replace")

    chapters_meta: list[tuple[str, str]] = []
    seen_hrefs: set[str] = set()
    for href, name in re.findall(r'href="(/n/' + re.escape(slug) + r'/\d+\.html)"[^>]*>(.*?)</a>', list_html, re.S):
        if href not in seen_hrefs:
            seen_hrefs.add(href)
            chapters_meta.append((href, _strip_html(name).strip()))

    # Fetch full chapter list via quanben's list.jsonp if load_more exists
    cb_m = re.search(r"var callback='([^']+)'", list_html)
    bid_m = re.search(r"load_more\(['\"]?(\d+)['\"]?\)", list_html)
    if cb_m and bid_m:
        cb = cb_m.group(1)
        bid = bid_m.group(1)
        sc = "PXhw7UT1B0a9kQDKZsjIASmOezxYG4CHo5Jyfg2b8FLpEvRr3WtVnlqMidu6cN"
        qb = "".join(
            random.choice(sc) + (ch if sc.find(ch) == -1 else sc[(sc.find(ch) + 3) % 62]) + random.choice(sc)
            for ch in cb
        )
        jsonp_url = f"https://www.quanben.io/index.php?c=book&a=list.jsonp&callback={cb}&book_id={bid}&b={qb}"
        try:
            _, jraw = _http_fetch(jsonp_url, allowed_hosts=hosts, headers={"Referer": list_url}, timeout=15.0)
            jtxt = jraw.decode("utf-8", errors="replace")
            jm = re.search(r"\((\{.*\})\)", jtxt, re.S)
            if jm:
                content = json.loads(jm.group(1)).get("content", "")
                for href, name in re.findall(r'href="(/n/[^"]+/\d+\.html)"[^>]*>(.*?)</a>', content, re.S):
                    if href not in seen_hrefs:
                        seen_hrefs.add(href)
                        chapters_meta.append((href, _strip_html(name).strip()))
        except Exception:
            pass

    if not chapters_meta:
        raise SourceError("未能在全本小说网解析到章节目录。")

    # Sort by numeric chapter id so initial + jsonp merge in exact order
    def _num(pair: tuple[str, str]) -> int:
        m = re.search(r"/(\d+)\.html$", pair[0])
        return int(m.group(1)) if m else 0

    chapters_meta.sort(key=_num)
    truncated = len(chapters_meta) > MAX_CRAWL_CHAPTERS
    picked = chapters_meta[:MAX_CRAWL_CHAPTERS]
    total = len(picked)
    progress_cb("fetching", 0, total, f"共找到 {total} 章，开始并发抓取…")

    ka = _KeepAliveClient(hosts, timeout=14.0)

    def fetch_one(idx: int, href: str, ctitle: str) -> tuple[int, str, str, str | None]:
        ch_url = urljoin("https://www.quanben.io", href)
        try:
            _, craw = ka.get(ch_url, headers={"Referer": list_url}, retries=3)
            ch_html = craw.decode("utf-8", errors="replace")
            cm2 = re.search(r'<div[^>]+id="content"[^>]*>(.*?)</div>', ch_html, re.S | re.I)
            body_src = cm2.group(1) if cm2 else ch_html
            txt = _clean_lines(_strip_html(body_src), chapter_title=ctitle)
            return idx, ctitle, txt, (None if txt else "空正文")
        except Exception as err:
            return idx, ctitle, "", f"{type(err).__name__}: {err}"[:80]

    ordered: dict[int, tuple[str, str]] = {}
    failed_reasons: dict[str, int] = {}
    done = 0
    aborted_reason: str | None = None
    try:
        with ThreadPoolExecutor(max_workers=12) as pool:
            futs = [pool.submit(fetch_one, i, href, ctitle) for i, (href, ctitle) in enumerate(picked)]
            for fut in as_completed(futs):
                idx, ctitle, body, err_tag = fut.result()
                if body:
                    ordered[idx] = (ctitle, body)
                elif err_tag:
                    failed_reasons[err_tag] = failed_reasons.get(err_tag, 0) + 1
                done += 1
                if done >= 15 and not ordered:
                    for pending in futs:
                        pending.cancel()
                    aborted_reason = _format_crawl_failure("全本小说网", total, failed_reasons)
                    break
                if done == total or done % max(1, total // 40) == 0:
                    progress_cb("fetching", done, total, f"正在极速抓取章节 {done}/{total}（已获取 {len(ordered)} 章）…")
    finally:
        ka.close_all()

    if aborted_reason:
        raise SourceError(aborted_reason)

    chapters: list[mkbook.Chapter] = []
    for i in sorted(ordered):
        chapters.extend(_split_long_chapter(ordered[i][0], ordered[i][1]))
    if not chapters:
        raise SourceError(_format_crawl_failure("全本小说网", total, failed_reasons))

    skipped = total - len(ordered)
    desc = f"来源：全本小说网（共 {len(chapters)} 章）"
    if skipped > 0:
        desc += f"，跳过 {skipped} 个异常/空章"
    if truncated:
        desc += f"，源站共 {len(chapters_meta)} 章，已抓取前 {MAX_CRAWL_CHAPTERS} 章"
    return mkbook.Book(
        id=_make_book_id("web-quanben", slug),
        title=title[:160],
        author=author or None,
        description=desc,
        cover=cover,
        chapters=chapters,
    )


# ------------------------------------------------------------------ Source 4: SFACG


def _search_sfacg(query: str, timeout: float = 10.0) -> list[dict]:
    hosts = SOURCE_MAP["sfacg"]["allowedHosts"]
    url = f"https://s.sfacg.com/?Key={quote(query)}&S=1&SS=0"
    _, raw = _http_fetch(url, allowed_hosts=hosts, timeout=timeout)
    doc = raw.decode("utf-8", errors="replace")
    results = []
    seen = set()
    for ul in re.findall(r"<ul[^>]*>(.*?)</ul>", doc, re.S | re.I):
        lm = re.search(r'href="(https?://book\.sfacg\.com/Novel/\d+/?)"[^>]*>([^<]{1,120})</a>', ul, re.I)
        if not lm:
            continue
        burl = lm.group(1).rstrip("/")
        if burl in seen or not SOURCE_MAP["sfacg"]["bookUrlRe"].match(burl):
            continue
        seen.add(burl)
        title = _html.unescape(lm.group(2)).strip()
        cm = re.search(r'<img[^>]+src="([^"]+)"', ul, re.I)
        cov = ""
        if cm:
            cov = ("https:" + cm.group(1)) if cm.group(1).startswith("//") else cm.group(1)
        plain = _strip_html(ul)
        am = re.search(r"综合信息[:：]\s*([^/\r\n]{1,40})", plain)
        author = am.group(1).strip() if am else ""
        lines = [l.strip() for l in plain.split("\n") if l.strip()]
        desc = lines[-1][:200] if len(lines) >= 2 else ""
        if desc.startswith("综合信息"):
            desc = ""
        results.append(
            {
                "source": "sfacg",
                "sourceLabel": SOURCE_MAP["sfacg"]["label"],
                "fastTxt": False,
                "title": title,
                "author": author,
                "url": burl,
                "coverUrl": cov,
                "description": desc,
                "extra": "轻小说 | 免费章直抓",
            }
        )
        if len(results) >= 12:
            break
    return results


def _fetch_sfacg_book(url: str, title_hint: str, author_hint: str, progress_cb) -> mkbook.Book:
    hosts = SOURCE_MAP["sfacg"]["allowedHosts"]
    m = re.search(r"/Novel/(\d+)/?$", url)
    if not m:
        raise SourceError("SF 轻小说链接无效。")
    nid = m.group(1)
    norm_url = f"https://book.sfacg.com/Novel/{nid}/"

    progress_cb("fetching", 0, 1, "正在读取 SF 轻小说目录…")
    _, info_raw = _http_fetch(norm_url, allowed_hosts=hosts, timeout=15.0)
    info_html = info_raw.decode("utf-8", errors="replace")
    title = title_hint
    if not title:
        tm = re.search(r'<h1[^>]*class="title"[^>]*>(.*?)</h1>', info_html, re.S | re.I)
        title = _strip_html(tm.group(1)).strip() if tm else f"sfacg-{nid}"
    author = author_hint
    if not author:
        am = re.search(r'<div class="author-name"[^>]*>(.*?)</div>', info_html, re.S | re.I)
        if am:
            author = _strip_html(am.group(1)).strip()
    cm = re.search(r'<img[^>]+src="((?:https?:)?//rs\.sfacg\.com/[^"]+NovelCover[^"]+)"', info_html, re.I)
    cover = None
    if cm:
        cov_u = ("https:" + cm.group(1)) if cm.group(1).startswith("//") else cm.group(1)
        cover = _fetch_cover(cov_u, hosts, norm_url)

    idx_url = f"https://book.sfacg.com/Novel/{nid}/MainIndex/"
    _, idx_raw = _http_fetch(idx_url, allowed_hosts=hosts, headers={"Referer": norm_url}, timeout=15.0)
    idx_html = idx_raw.decode("utf-8", errors="replace")

    # Parse volumes & free chapter links (exclude VIP links pointing to /vip/)
    cur_vol: str | None = None
    picked: list[tuple[str | None, str, str]] = []
    seen_ch: set[str] = set()
    for tok in re.finditer(
        r'<h3 class="catalog-title"[^>]*>(.*?)</h3>|<a[^>]+href="(/Novel/' + nid + r'/\d+/\d+/)"[^>]*title="([^"]+)"',
        idx_html,
        re.S | re.I,
    ):
        if tok.group(1):
            cur_vol = _strip_html(tok.group(1)).strip()[:100] or None
        elif tok.group(2) and tok.group(2) not in seen_ch:
            seen_ch.add(tok.group(2))
            picked.append((cur_vol, tok.group(2), _html.unescape(tok.group(3)).strip()))

    if not picked:
        raise SourceError("未能在 SF 轻小说目录找到可免费读取的章节。")

    picked = picked[:MAX_CRAWL_CHAPTERS]
    total = len(picked)
    progress_cb("fetching", 0, total, f"共找到 {total} 个免费章节，开始并发抓取…")

    ka = _KeepAliveClient(hosts, timeout=14.0)

    def fetch_one(idx: int, vol: str | None, href: str, ctitle: str) -> tuple[int, str | None, str, str, str | None]:
        ch_url = urljoin("https://book.sfacg.com", href)
        try:
            _, craw = ka.get(ch_url, headers={"Referer": idx_url}, retries=3)
            ch_html = craw.decode("utf-8", errors="replace")
            bm = re.search(r'<div[^>]+id="ChapterBody"[^>]*>(.*?)</div>', ch_html, re.S | re.I)
            if not bm:
                return idx, vol, ctitle, "", "无正文区"
            ps = re.findall(r"<p[^>]*>(.*?)</p>", bm.group(1), re.S | re.I)
            raw_body = "\n".join(_strip_html(p) for p in ps) if ps else _strip_html(bm.group(1))
            body = _clean_lines(raw_body, chapter_title=ctitle)
            return idx, vol, ctitle, body, (None if body else "纯图或空章")
        except Exception as err:
            return idx, vol, ctitle, "", f"{type(err).__name__}: {err}"[:80]

    ordered: dict[int, tuple[str | None, str, str]] = {}
    failed_reasons: dict[str, int] = {}
    done = 0
    aborted_reason: str | None = None
    try:
        with ThreadPoolExecutor(max_workers=8) as pool:
            futs = [pool.submit(fetch_one, i, v, h, t) for i, (v, h, t) in enumerate(picked)]
            for fut in as_completed(futs):
                idx, vol, ctitle, body, err_tag = fut.result()
                if body:
                    ordered[idx] = (vol, ctitle, body)
                elif err_tag:
                    failed_reasons[err_tag] = failed_reasons.get(err_tag, 0) + 1
                done += 1
                if done >= 20 and not ordered:
                    for pending in futs:
                        pending.cancel()
                    aborted_reason = _format_crawl_failure("SF 轻小说", total, failed_reasons)
                    break
                if done == total or done % max(1, total // 30) == 0:
                    progress_cb("fetching", done, total, f"正在抓取章节 {done}/{total}（已获取 {len(ordered)} 章）…")
    finally:
        ka.close_all()

    if aborted_reason:
        raise SourceError(aborted_reason)

    chapters: list[mkbook.Chapter] = []
    for i in sorted(ordered):
        for seg in _split_long_chapter(ordered[i][1], ordered[i][2]):
            seg.volume = ordered[i][0]
            chapters.append(seg)
    if not chapters:
        raise SourceError("该书暂无可抓取的免费文本章节（可能全部为 VIP 章节或纯插图章节）。")

    return mkbook.Book(
        id=_make_book_id("web-sfacg", nid),
        title=title[:160],
        author=author or None,
        description=f"来源：SF 轻小说（已导入 {len(chapters)} 章）",
        cover=cover,
        chapters=chapters,
    )


# ------------------------------------------------------------------ Source 5: Linovel.net


def _search_linovel(query: str, timeout: float = 10.0) -> list[dict]:
    hosts = SOURCE_MAP["linovel"]["allowedHosts"]
    url = f"https://www.linovel.net/search/?kw={quote(query)}"
    _, raw = _http_fetch(url, allowed_hosts=hosts, timeout=timeout)
    doc = raw.decode("utf-8", errors="replace")
    results = []
    seen = set()
    for m in re.finditer(r'<a[^>]+href="(/book/\d+\.html)"[^>]*>(.*?)</a>', doc, re.S | re.I):
        burl = urljoin("https://www.linovel.net", m.group(1))
        if burl in seen or not SOURCE_MAP["linovel"]["bookUrlRe"].match(burl):
            continue
        inner = m.group(2)
        nm = re.search(r'<div class="book-name"[^>]*>(.*?)</div>', inner, re.S | re.I)
        if not nm:
            continue
        seen.add(burl)
        title = _strip_html(nm.group(1)).strip()
        im = re.search(r'<div class="book-intro"[^>]*>(.*?)</div>', inner, re.S | re.I)
        desc = _strip_html(im.group(1)).strip()[:220] if im else ""
        em = re.search(r'<div class="book-extra"[^>]*>(.*?)</div>', inner, re.S | re.I)
        author = _strip_html(em.group(1)).split("丨")[0].strip() if em else ""
        cm = re.search(r'<img[^>]+src="([^"]+)"', inner, re.I)
        cov = cm.group(1) if cm else ""
        results.append(
            {
                "source": "linovel",
                "sourceLabel": SOURCE_MAP["linovel"]["label"],
                "fastTxt": False,
                "title": title,
                "author": author,
                "url": burl,
                "coverUrl": cov,
                "description": desc,
                "extra": "轻之文库原创轻小说",
            }
        )
        if len(results) >= 12:
            break
    return results


def _fetch_linovel_book(url: str, title_hint: str, author_hint: str, progress_cb) -> mkbook.Book:
    hosts = SOURCE_MAP["linovel"]["allowedHosts"]
    m = re.search(r"/book/(\d+)\.html$", url)
    if not m:
        raise SourceError("轻之文库链接无效。")
    bid = m.group(1)

    progress_cb("fetching", 0, 1, "正在读取轻之文库目录…")
    _, raw = _http_fetch(url, allowed_hosts=hosts, timeout=18.0)
    doc = raw.decode("utf-8", errors="replace")
    title = title_hint
    if not title:
        tm = re.search(r'<h1[^>]*class="book-title"[^>]*>(.*?)</h1>', doc, re.S | re.I)
        title = _strip_html(tm.group(1)).strip() if tm else f"linovel-{bid}"
    author = author_hint
    if not author:
        am = re.search(r'<div class="author-frame"[^>]*>.*?<a[^>]*>(.*?)</a>', doc, re.S | re.I)
        if am:
            author = _strip_html(am.group(1)).strip()
    cm = re.search(r'<div class="book-cover"[^>]*>.*?<img[^>]+src="([^"]+)"', doc, re.S | re.I)
    cover = _fetch_cover(cm.group(1), hosts, url) if cm else None

    picked: list[tuple[str | None, str, str]] = []
    seen_ch: set[str] = set()
    cur_vol: str | None = None
    for tok in re.finditer(
        r'<h2 class="section-title"[^>]*>(.*?)</h2>|<a[^>]+href="(/book/' + bid + r'/\d+\.html)"[^>]*>(.*?)</a>',
        doc,
        re.S | re.I,
    ):
        if tok.group(1):
            cur_vol = _strip_html(tok.group(1)).strip()[:100] or None
        elif tok.group(2):
            href = tok.group(2)
            ctitle = _strip_html(tok.group(3)).strip()
            if href in seen_ch or ctitle in ("开始阅读", "继续阅读", ""):
                continue
            seen_ch.add(href)
            picked.append((cur_vol, href, ctitle))

    if not picked:
        raise SourceError("未能在轻之文库解析到章节列表。")

    picked = picked[:MAX_CRAWL_CHAPTERS]
    total = len(picked)
    progress_cb("fetching", 0, total, f"共找到 {total} 章，开始抓取…")

    ka = _KeepAliveClient(hosts, timeout=15.0)

    def fetch_one(idx: int, vol: str | None, href: str, ctitle: str) -> tuple[int, str | None, str, str, str | None]:
        ch_url = urljoin("https://www.linovel.net", href)
        try:
            _, craw = ka.get(ch_url, headers={"Referer": url}, retries=3)
            ch_html = craw.decode("utf-8", errors="replace")
            ps = re.findall(r'<p class="l"[^>]*>(.*?)</p>', ch_html, re.S | re.I)
            body = _clean_lines("\n".join(_strip_html(p) for p in ps), chapter_title=ctitle)
            return idx, vol, ctitle, body, (None if body else "空正文")
        except Exception as err:
            return idx, vol, ctitle, "", f"{type(err).__name__}: {err}"[:80]

    ordered: dict[int, tuple[str | None, str, str]] = {}
    failed_reasons: dict[str, int] = {}
    done = 0
    aborted_reason: str | None = None
    try:
        with ThreadPoolExecutor(max_workers=6) as pool:
            futs = [pool.submit(fetch_one, i, v, h, t) for i, (v, h, t) in enumerate(picked)]
            for fut in as_completed(futs):
                idx, vol, ctitle, body, err_tag = fut.result()
                if body:
                    ordered[idx] = (vol, ctitle, body)
                elif err_tag:
                    failed_reasons[err_tag] = failed_reasons.get(err_tag, 0) + 1
                done += 1
                if done >= 15 and not ordered:
                    for pending in futs:
                        pending.cancel()
                    aborted_reason = _format_crawl_failure("轻之文库", total, failed_reasons)
                    break
                if done == total or done % max(1, total // 30) == 0:
                    progress_cb("fetching", done, total, f"正在抓取章节 {done}/{total}（已获取 {len(ordered)} 章）…")
    finally:
        ka.close_all()

    if aborted_reason:
        raise SourceError(aborted_reason)

    chapters: list[mkbook.Chapter] = []
    for i in sorted(ordered):
        for seg in _split_long_chapter(ordered[i][1], ordered[i][2]):
            seg.volume = ordered[i][0]
            chapters.append(seg)
    if not chapters:
        raise SourceError(_format_crawl_failure("轻之文库", total, failed_reasons))

    return mkbook.Book(
        id=_make_book_id("web-linovel", bid),
        title=title[:160],
        author=author or None,
        description=f"来源：轻之文库（共 {len(chapters)} 章）",
        cover=cover,
        chapters=chapters,
    )


SEARCH_FN = {
    "txt520": _search_txt520,
    "piaotia": _search_piaotia,
    "quanben": _search_quanben,
    "sfacg": _search_sfacg,
    "linovel": _search_linovel,
}
FETCH_FN = {
    "txt520": _fetch_txt520_book,
    "piaotia": _fetch_piaotia_book,
    "quanben": _fetch_quanben_book,
    "sfacg": _fetch_sfacg_book,
    "linovel": _fetch_linovel_book,
}


def search_all(query: str, sources: list[str] | None = None, timeout: float = 10.0) -> dict:
    q = (query or "").strip()
    if len(q) < 1 or len(q) > 80:
        raise SourceError("搜索关键词长度需在 1 至 80 字之间。")
    active = [s for s in (sources or [x["id"] for x in SOURCES]) if s in SEARCH_FN]
    if not active:
        active = [x["id"] for x in SOURCES]

    all_items: list[dict] = []
    source_stats: list[dict] = []

    def run_one(sid: str) -> tuple[dict, list[dict]]:
        t0 = time.monotonic()
        per_timeout = min(timeout, 5.0) if sid == "linovel" else timeout
        try:
            items = SEARCH_FN[sid](q, timeout=per_timeout)
            return (
                {
                    "id": sid,
                    "label": SOURCE_MAP[sid]["label"],
                    "ok": True,
                    "count": len(items),
                    "elapsedMs": int((time.monotonic() - t0) * 1000),
                },
                items,
            )
        except Exception as err:
            return (
                {
                    "id": sid,
                    "label": SOURCE_MAP[sid]["label"],
                    "ok": False,
                    "count": 0,
                    "error": str(err)[:120],
                    "elapsedMs": int((time.monotonic() - t0) * 1000),
                },
                [],
            )

    with ThreadPoolExecutor(max_workers=len(active)) as pool:
        futs = [pool.submit(run_one, sid) for sid in active]
        for fut in as_completed(futs):
            stat, items = fut.result()
            source_stats.append(stat)
            all_items.extend(items)

    order_map = {s["id"]: i for i, s in enumerate(SOURCES)}
    source_stats.sort(key=lambda x: order_map.get(x["id"], 99))

    for it in all_items:
        it["score"] = _score_result(q, it)
    all_items.sort(key=lambda x: (-x["score"], order_map.get(x["source"], 99), x.get("title", "")))
    return {
        "ok": True,
        "query": q,
        "found": len(all_items) > 0,
        "results": all_items[:40],
        "sourceStats": source_stats,
    }


def pick_best_auto_match(query: str, results: list[dict]) -> dict | None:
    if not results:
        return None
    top = results[0]
    if top.get("score", 0) >= 55:
        return top
    if len(results) <= 3 and top.get("score", 0) >= 35:
        return top
    return None


def validate_import_target(source: str, url: str) -> tuple[str, str]:
    sid = (source or "").strip().lower()
    u = (url or "").strip()
    spec = SOURCE_MAP.get(sid)
    if not spec:
        raise SourceError("不支持的小说来源。")
    if not spec["bookUrlRe"].match(u):
        raise SourceError("书籍链接不符合该书源的安全白名单规则。")
    return sid, u


DETAIL_CACHE_LOCK = Lock()
DETAIL_CACHE: dict[tuple[str, str], tuple[float, dict]] = {}
DETAIL_CACHE_TTL = 300.0


def _fmt_size_bytes(size_bytes: int | None, *, exact: bool = False) -> str:
    if not size_bytes or size_bytes <= 0:
        return ""
    val = float(size_bytes)
    unit = "B"
    for u in ("B", "KB", "MB", "GB"):
        unit = u
        if val < 1024.0 or u == "GB":
            break
        val /= 1024.0
    num = f"{val:.0f}" if val >= 100 else f"{val:.2f}" if unit in ("MB", "GB") else f"{val:.1f}"
    return f"{num} {unit}" if exact else f"约 {num} {unit}"


def _parse_size_label_to_bytes(label: str) -> int:
    m = re.search(r"(\d+(?:\.\d+)?)\s*(B|KB|MB|GB)", label or "", re.I)
    if not m:
        return 0
    val = float(m.group(1))
    unit = m.group(2).upper()
    mult = {"B": 1, "KB": 1024, "MB": 1024 * 1024, "GB": 1024 * 1024 * 1024}[unit]
    return int(val * mult)


def _completeness_verdict(
    *,
    status: str,
    chapter_count: int,
    importable_chapters: int,
    vip_chapters: int = 0,
    size_bytes: int = 0,
    is_txt_direct: bool = False,
    title: str = "",
) -> tuple[str, str]:
    st_low = (status or "").lower()
    is_done = any(k in st_low for k in ("完结", "完成", "全本", "已完本", "完本")) or "(全本)" in title or "（全本）" in title
    if vip_chapters > 0:
        return (
            "partial",
            f"不完整：源站共 {chapter_count} 章，其中 {vip_chapters} 章为 VIP 锁章无法抓取，仅可导入 {importable_chapters} 章免费正文",
        )
    if chapter_count > MAX_CRAWL_CHAPTERS:
        return (
            "partial",
            f"章节超上限：源站共 {chapter_count} 章，单次最多导入前 {MAX_CRAWL_CHAPTERS} 章",
        )
    if is_txt_direct:
        sz = _fmt_size_bytes(size_bytes, exact=True)
        if is_done:
            return ("complete", f"完整全本 TXT（文件大小 {sz}），1 次请求极速下载" if sz else "完整全本 TXT，1 次请求极速下载")
        rng = re.search(r"\((\d+-\d+)\)", title)
        if rng:
            return ("ongoing", f"连载更新版 TXT（标注章节 {rng.group(1)}，文件大小 {sz}）")
        return ("ongoing", f"整本 TXT 可直接下载（文件大小 {sz}）" if sz else "整本 TXT 可直接下载")
    if is_done and chapter_count >= 10:
        return ("complete", f"已完结 | 目录完整（共 {chapter_count} 章可全部导入）")
    if chapter_count > 0 and chapter_count < 15 and not is_done:
        return ("partial", f"当前仅 {chapter_count} 章，可能刚开始连载或目录不完整")
    if chapter_count > 0:
        st_txt = status or "连载中"
        return ("ongoing", f"{st_txt}（目录共 {chapter_count} 章可导入）")
    return ("unknown", "未能确认完整章节数，建议先核对简介与首末章")


def _detail_txt520(url: str, title_hint: str, author_hint: str) -> dict:
    hosts = SOURCE_MAP["txt520"]["allowedHosts"]
    _, raw = _http_fetch(url, allowed_hosts=hosts, headers={"Referer": "https://www.txt520.com/"}, timeout=12.0)
    page = raw.decode("utf-8", errors="replace")
    plain_lines = [l.strip() for l in _strip_html(page).split("\n") if l.strip()]

    h1 = re.search(r"<h1[^>]*>(.*?)</h1>", page, re.S | re.I)
    title = (_strip_html(h1.group(1)).strip() if h1 else "") or title_hint or "未命名小说"
    title = re.sub(r"\s+", " ", title).strip()[:160]

    author = author_hint
    size_label = ""
    updated_at = ""
    desc_lines: list[str] = []
    for i, ln in enumerate(plain_lines):
        if ln.startswith("作者") and not author:
            val = re.sub(r"^作者[:：]?\s*", "", ln).strip()
            if not val and i + 1 < len(plain_lines):
                val = plain_lines[i + 1]
            author = val[:40]
        elif ln.startswith("大小") and not size_label:
            val = re.sub(r"^大小[:：]?\s*", "", ln).strip()
            if not val and i + 1 < len(plain_lines):
                val = plain_lines[i + 1]
            size_label = val[:30]
        elif ln.startswith("更新时间") and not updated_at:
            val = re.sub(r"^更新时间[:：]?\s*", "", ln).strip()
            if not val and i + 1 < len(plain_lines):
                val = plain_lines[i + 1]
            updated_at = val[:30]
        elif ln.startswith("内容简介"):
            for nxt in plain_lines[i + 1 : i + 12]:
                if any(stop in nxt for stop in ("最新章节", "相关推荐", "txt下载", "猜你喜欢", "Copyright")):
                    break
                desc_lines.append(nxt)
            break

    size_bytes = _parse_size_label_to_bytes(size_label)
    hint_combined = f"{title_hint} {title}"
    status = "已完结" if ("全本" in hint_combined or "完结" in hint_combined) else "连载中"
    ch_hint = 0
    rm = re.search(r"\(\d+-(\d+)\)", hint_combined)
    if rm:
        status = "连载中"
        ch_hint = int(rm.group(1))
    est_words = int(size_bytes / 2.8) if size_bytes > 0 else 0

    level, note = _completeness_verdict(
        status=status,
        chapter_count=ch_hint,
        importable_chapters=ch_hint,
        size_bytes=size_bytes,
        is_txt_direct=True,
        title=hint_combined,
    )
    slug = re.sub(r"[^a-z0-9]+", "-", urlsplit(url).path.lower().replace(".html", "")).strip("-")
    return {
        "source": "txt520",
        "sourceLabel": SOURCE_MAP["txt520"]["label"],
        "bookId": _make_book_id("web-txt520", slug),
        "url": url,
        "title": title,
        "author": author,
        "status": status,
        "category": "",
        "updatedAt": updated_at,
        "chapterCount": ch_hint,
        "importableChapters": ch_hint,
        "vipChapters": 0,
        "wordCount": est_words,
        "sizeBytes": size_bytes,
        "sizeLabel": _fmt_size_bytes(size_bytes, exact=True) if size_bytes else size_label,
        "exactSize": size_bytes > 0,
        "completenessLevel": level,
        "completenessNote": note,
        "firstChapter": "",
        "latestChapter": "",
        "previewHead": [],
        "previewTail": [],
        "sampleText": "",
        "description": "\n".join(desc_lines)[:800],
        "coverUrl": "",
    }


def _detail_piaotia(url: str, title_hint: str, author_hint: str) -> dict:
    hosts = SOURCE_MAP["piaotia"]["allowedHosts"]
    m = re.search(r"/bookinfo/(\d+)/(\d+)\.html$", url)
    if not m:
        raise SourceError("飘天书籍链接格式无效。")
    sub, aid = m.group(1), m.group(2)

    _, info_raw = _http_fetch(url, allowed_hosts=hosts, timeout=12.0)
    info_html = info_raw.decode("gb18030", errors="replace")
    plain = _strip_html(info_html)

    h1 = re.search(r"<h1[^>]*>(.*?)</h1>", info_html, re.S | re.I)
    title = (_strip_html(h1.group(1)).strip() if h1 else "") or title_hint or f"piaotia-{aid}"
    author = author_hint
    am = re.search(r"作\s*者[:：]\s*([^\r\n]{1,40})", plain)
    if am:
        author = am.group(1).strip()
    cat_m = re.search(r"类\s*别[:：]\s*([^\r\n]{1,30})", plain)
    status_m = re.search(r"文章状态[:：]\s*([^\r\n]{1,30})", plain)
    upd_m = re.search(r"最后更新[:：]\s*([^\r\n]{1,30})", plain)
    desc_m = re.search(r"内容简介[:：]\s*(.*?)(?:最新章节|本书公告|作者相关|$)", plain, re.S)
    desc = re.sub(r"\n{2,}", "\n", desc_m.group(1)).strip()[:800] if desc_m else ""
    cover_url = f"https://www.piaotia.com/files/article/image/{sub}/{aid}/{aid}s.jpg"

    catalog_url = f"https://www.piaotia.com/html/{sub}/{aid}/"
    _, cat_raw = _http_fetch(catalog_url, allowed_hosts=hosts, headers={"Referer": url}, timeout=12.0)
    cat_html = cat_raw.decode("gb18030", errors="replace")
    raw_chs = [(_html.unescape(t).strip(), href) for href, t in re.findall(r'<li><a href="(\d+\.html)">([^<]+)</a></li>', cat_html)]
    total_chs = len(raw_chs)
    importable = min(total_chs, MAX_CRAWL_CHAPTERS)

    # Fetch first chapter for real sample text & accurate size estimate
    sample_text = ""
    avg_bytes = 8200
    if raw_chs:
        try:
            _, craw = _http_fetch(f"{catalog_url}{raw_chs[0][1]}", allowed_hosts=hosts, headers={"Referer": catalog_url}, timeout=8.0, retries=1)
            cleaned = _extract_piaotia_chapter_body(craw.decode("gb18030", errors="replace"), raw_chs[0][0])
            if cleaned:
                sample_text = cleaned[:360]
                avg_bytes = max(3500, min(18000, len(cleaned.encode("utf-8"))))
        except Exception:
            pass

    est_bytes = importable * avg_bytes
    est_words = int(est_bytes / 2.8)
    status = status_m.group(1).strip() if status_m else ""
    level, note = _completeness_verdict(
        status=status,
        chapter_count=total_chs,
        importable_chapters=importable,
        size_bytes=est_bytes,
    )
    titles = [t for t, _ in raw_chs]
    return {
        "source": "piaotia",
        "sourceLabel": SOURCE_MAP["piaotia"]["label"],
        "bookId": f"web-piaotia-{aid}",
        "url": url,
        "title": title[:160],
        "author": author,
        "status": status or "未知",
        "category": cat_m.group(1).strip() if cat_m else "",
        "updatedAt": upd_m.group(1).strip() if upd_m else "",
        "chapterCount": total_chs,
        "importableChapters": importable,
        "vipChapters": 0,
        "wordCount": est_words,
        "sizeBytes": est_bytes,
        "sizeLabel": _fmt_size_bytes(est_bytes, exact=False),
        "exactSize": False,
        "completenessLevel": level,
        "completenessNote": note,
        "firstChapter": titles[0] if titles else "",
        "latestChapter": titles[-1] if titles else "",
        "previewHead": titles[:5],
        "previewTail": titles[-5:] if len(titles) > 5 else [],
        "sampleText": sample_text,
        "description": desc,
        "coverUrl": cover_url,
    }


def _detail_quanben(url: str, title_hint: str, author_hint: str) -> dict:
    hosts = SOURCE_MAP["quanben"]["allowedHosts"]
    slug = urlsplit(url).path.strip("/").split("/")[-1]
    _, info_raw = _http_fetch(url, allowed_hosts=hosts, timeout=12.0)
    info_html = info_raw.decode("utf-8", errors="replace")
    plain_lines = [l.strip() for l in _strip_html(info_html).split("\n") if l.strip()]

    h1 = re.search(r"<h1[^>]*>(.*?)</h1>", info_html, re.S | re.I)
    title = (_strip_html(h1.group(1)).strip() if h1 else "") or title_hint or slug
    author = author_hint
    am = re.search(r'itemprop="author"[^>]*>(.*?)<', info_html, re.S | re.I)
    if am:
        author = _strip_html(am.group(1)).strip()
    cat = ""
    status = "已完结"
    for i, ln in enumerate(plain_lines):
        if ln.startswith("类别"):
            val = re.sub(r"^类别[:：]\s*", "", ln).strip()
            if not val and i + 1 < len(plain_lines):
                val = plain_lines[i + 1]
            cat = val[:24]
        elif ln.startswith("状态"):
            val = re.sub(r"^状态[:：]\s*", "", ln).strip()
            if not val and i + 1 < len(plain_lines):
                val = plain_lines[i + 1]
            if val and val != "点击阅读":
                status = val[:24]
    dm = re.search(r'itemprop="description"[^>]*>(.*?)</div>', info_html, re.S | re.I)
    desc = _strip_html(dm.group(1)).strip()[:800] if dm else ""
    if not desc:
        dm2 = re.search(r'<div class="description"[^>]*>(.*?)</div>', info_html, re.S | re.I)
        desc = _strip_html(dm2.group(1)).strip()[:800] if dm2 else ""
    cm = re.search(r'<img[^>]+itemprop="image"[^>]+src="([^"]+)"', info_html, re.I)
    cover_url = urljoin("https://www.quanben.io", cm.group(1)) if cm else ""

    list_url = urljoin(url, "list.html")
    _, list_raw = _http_fetch(list_url, allowed_hosts=hosts, headers={"Referer": url}, timeout=12.0)
    list_html = list_raw.decode("utf-8", errors="replace")
    chapters_meta: list[tuple[str, str]] = []
    seen_hrefs: set[str] = set()
    for href, name in re.findall(r'href="(/n/' + re.escape(slug) + r'/\d+\.html)"[^>]*>(.*?)</a>', list_html, re.S):
        if href not in seen_hrefs:
            seen_hrefs.add(href)
            chapters_meta.append((href, _strip_html(name).strip()))

    cb_m = re.search(r"var callback='([^']+)'", list_html)
    bid_m = re.search(r"load_more\(['\"]?(\d+)['\"]?\)", list_html)
    if cb_m and bid_m:
        cb, bid = cb_m.group(1), bid_m.group(1)
        sc = "PXhw7UT1B0a9kQDKZsjIASmOezxYG4CHo5Jyfg2b8FLpEvRr3WtVnlqMidu6cN"
        qb = "".join(
            random.choice(sc) + (ch if sc.find(ch) == -1 else sc[(sc.find(ch) + 3) % 62]) + random.choice(sc)
            for ch in cb
        )
        jsonp_url = f"https://www.quanben.io/index.php?c=book&a=list.jsonp&callback={cb}&book_id={bid}&b={qb}"
        try:
            _, jraw = _http_fetch(jsonp_url, allowed_hosts=hosts, headers={"Referer": list_url}, timeout=12.0)
            jm = re.search(r"\((\{.*\})\)", jraw.decode("utf-8", errors="replace"), re.S)
            if jm:
                content = json.loads(jm.group(1)).get("content", "")
                for href, name in re.findall(r'href="(/n/[^"]+/\d+\.html)"[^>]*>(.*?)</a>', content, re.S):
                    if href not in seen_hrefs:
                        seen_hrefs.add(href)
                        chapters_meta.append((href, _strip_html(name).strip()))
        except Exception:
            pass

    def _num(pair: tuple[str, str]) -> int:
        m2 = re.search(r"/(\d+)\.html$", pair[0])
        return int(m2.group(1)) if m2 else 0

    chapters_meta.sort(key=_num)
    total_chs = len(chapters_meta)
    importable = min(total_chs, MAX_CRAWL_CHAPTERS)

    sample_text = ""
    avg_bytes = 8000
    if chapters_meta:
        try:
            _, craw = _http_fetch(urljoin("https://www.quanben.io", chapters_meta[0][0]), allowed_hosts=hosts, headers={"Referer": list_url}, timeout=8.0)
            ch_html = craw.decode("utf-8", errors="replace")
            cm2 = re.search(r'<div[^>]+id="content"[^>]*>(.*?)</div>', ch_html, re.S | re.I)
            cleaned = _clean_lines(_strip_html(cm2.group(1) if cm2 else ch_html), chapter_title=chapters_meta[0][1])
            if cleaned:
                sample_text = cleaned[:360]
                avg_bytes = max(3500, min(18000, len(cleaned.encode("utf-8"))))
        except Exception:
            pass

    est_bytes = importable * avg_bytes
    est_words = int(est_bytes / 2.8)
    level, note = _completeness_verdict(
        status=status,
        chapter_count=total_chs,
        importable_chapters=importable,
        size_bytes=est_bytes,
    )
    titles = [t for _, t in chapters_meta]
    return {
        "source": "quanben",
        "sourceLabel": SOURCE_MAP["quanben"]["label"],
        "bookId": _make_book_id("web-quanben", slug),
        "url": url,
        "title": title[:160],
        "author": author,
        "status": status,
        "category": cat,
        "updatedAt": "",
        "chapterCount": total_chs,
        "importableChapters": importable,
        "vipChapters": 0,
        "wordCount": est_words,
        "sizeBytes": est_bytes,
        "sizeLabel": _fmt_size_bytes(est_bytes, exact=False),
        "exactSize": False,
        "completenessLevel": level,
        "completenessNote": note,
        "firstChapter": titles[0] if titles else "",
        "latestChapter": titles[-1] if titles else "",
        "previewHead": titles[:5],
        "previewTail": titles[-5:] if len(titles) > 5 else [],
        "sampleText": sample_text,
        "description": desc,
        "coverUrl": cover_url,
    }


def _detail_sfacg(url: str, title_hint: str, author_hint: str) -> dict:
    hosts = SOURCE_MAP["sfacg"]["allowedHosts"]
    m = re.search(r"/Novel/(\d+)/?$", url)
    if not m:
        raise SourceError("SF 轻小说链接无效。")
    nid = m.group(1)
    norm_url = f"https://book.sfacg.com/Novel/{nid}/"

    _, info_raw = _http_fetch(norm_url, allowed_hosts=hosts, timeout=12.0)
    info_html = info_raw.decode("utf-8", errors="replace")
    plain = _strip_html(info_html)

    tm = re.search(r'<h1[^>]*class="title"[^>]*>(.*?)</h1>', info_html, re.S | re.I)
    title = re.sub(r"\s+", " ", (_strip_html(tm.group(1)).strip() if tm else "") or title_hint or f"sfacg-{nid}").strip()
    author = author_hint
    am = re.search(r'<div class="author-name"[^>]*>(.*?)</div>', info_html, re.S | re.I)
    if am:
        author = _strip_html(am.group(1)).strip()
    wm = re.search(r"字数[:：]\s*(\d+)\s*字\s*\[([^\]]+)\]", plain)
    word_count = int(wm.group(1)) if wm else 0
    status = wm.group(2).strip() if wm else ""
    upd_m = re.search(r"更新[:：]\s*([^\r\n]{1,30})", plain)
    dm = re.search(r'<p class="introduce"[^>]*>(.*?)</p>', info_html, re.S | re.I)
    desc = _strip_html(dm.group(1)).strip()[:800] if dm else ""
    cm = re.search(r'<img[^>]+src="((?:https?:)?//rs\.sfacg\.com/[^"]+NovelCover[^"]+)"', info_html, re.I)
    cover_url = (("https:" + cm.group(1)) if cm.group(1).startswith("//") else cm.group(1)) if cm else ""

    idx_url = f"https://book.sfacg.com/Novel/{nid}/MainIndex/"
    _, idx_raw = _http_fetch(idx_url, allowed_hosts=hosts, headers={"Referer": norm_url}, timeout=12.0)
    idx_html = idx_raw.decode("utf-8", errors="replace")

    free_chs: list[tuple[str, str]] = []
    seen_free: set[str] = set()
    for href, ctitle in re.findall(r'<a[^>]+href="(/Novel/' + nid + r'/\d+/\d+/)"[^>]*title="([^"]+)"', idx_html, re.I):
        if href not in seen_free:
            seen_free.add(href)
            free_chs.append((href, _html.unescape(ctitle).strip()))
    vip_count = len(set(re.findall(r'href="(/vip/c/\d+/)"', idx_html, re.I)))
    total_chs = len(free_chs) + vip_count
    importable = min(len(free_chs), MAX_CRAWL_CHAPTERS)

    sample_text = ""
    if free_chs:
        try:
            _, craw = _http_fetch(urljoin("https://book.sfacg.com", free_chs[0][0]), allowed_hosts=hosts, headers={"Referer": idx_url}, timeout=8.0)
            bm = re.search(r'<div[^>]+id="ChapterBody"[^>]*>(.*?)</div>', craw.decode("utf-8", errors="replace"), re.S | re.I)
            if bm:
                ps = re.findall(r"<p[^>]*>(.*?)</p>", bm.group(1), re.S | re.I)
                cleaned = _clean_lines("\n".join(_strip_html(p) for p in ps), chapter_title=free_chs[0][1])
                sample_text = cleaned[:360]
        except Exception:
            pass

    if word_count > 0 and total_chs > 0:
        importable_words = int(word_count * (importable / total_chs))
        est_bytes = int(importable_words * 2.8)
    else:
        importable_words = importable * 2600
        est_bytes = importable * 7500

    level, note = _completeness_verdict(
        status=status,
        chapter_count=total_chs,
        importable_chapters=importable,
        vip_chapters=vip_count,
        size_bytes=est_bytes,
    )
    titles = [t for _, t in free_chs]
    return {
        "source": "sfacg",
        "sourceLabel": SOURCE_MAP["sfacg"]["label"],
        "bookId": f"web-sfacg-{nid}",
        "url": url,
        "title": title[:160],
        "author": author,
        "status": status or "未知",
        "category": "轻小说",
        "updatedAt": upd_m.group(1).strip() if upd_m else "",
        "chapterCount": total_chs,
        "importableChapters": importable,
        "vipChapters": vip_count,
        "wordCount": importable_words,
        "sizeBytes": est_bytes,
        "sizeLabel": _fmt_size_bytes(est_bytes, exact=False),
        "exactSize": False,
        "completenessLevel": level,
        "completenessNote": note,
        "firstChapter": titles[0] if titles else "",
        "latestChapter": titles[-1] if titles else "",
        "previewHead": titles[:5],
        "previewTail": titles[-5:] if len(titles) > 5 else [],
        "sampleText": sample_text,
        "description": desc,
        "coverUrl": cover_url,
    }


def _detail_linovel(url: str, title_hint: str, author_hint: str) -> dict:
    hosts = SOURCE_MAP["linovel"]["allowedHosts"]
    m = re.search(r"/book/(\d+)\.html$", url)
    if not m:
        raise SourceError("轻之文库链接无效。")
    bid = m.group(1)

    _, raw = _http_fetch(url, allowed_hosts=hosts, timeout=12.0)
    doc = raw.decode("utf-8", errors="replace")
    plain = _strip_html(doc)

    tm = re.search(r'<h1[^>]*class="book-title"[^>]*>(.*?)</h1>', doc, re.S | re.I)
    title = (_strip_html(tm.group(1)).strip() if tm else "") or title_hint or f"linovel-{bid}"
    author = author_hint
    am = re.search(r'<div class="author-frame"[^>]*>.*?<a[^>]*>(.*?)</a>', doc, re.S | re.I)
    if am:
        author = _strip_html(am.group(1)).strip()
    dm = re.search(r'<div class="about-text"[^>]*>(.*?)</div>', doc, re.S | re.I)
    desc = _strip_html(dm.group(1)).strip()[:800] if dm else ""
    cm = re.search(r'<div class="book-cover"[^>]*>.*?<img[^>]+src="([^"]+)"', doc, re.S | re.I)
    cover_url = cm.group(1) if cm else ""

    status = "已完结" if "已完结" in plain[:3000] else ("连载中" if "连载中" in plain[:3000] else "")
    wm = re.search(r"(\d+(?:\.\d+)?)\s*万字", plain[:3000])
    word_count = int(float(wm.group(1)) * 10000) if wm else 0

    ch_entries: list[tuple[str, str]] = []
    seen_ch: set[str] = set()
    for href, ctitle in re.findall(r'<a[^>]+href="(/book/' + bid + r'/\d+\.html)"[^>]*>(.*?)</a>', doc, re.S | re.I):
        t = _strip_html(ctitle).strip()
        if href in seen_ch or t in ("开始阅读", "继续阅读", ""):
            continue
        seen_ch.add(href)
        ch_entries.append((href, t))

    titles = [t for _, t in ch_entries]
    sample_text = ""
    if ch_entries:
        try:
            _, craw = _http_fetch(
                urljoin("https://www.linovel.net", ch_entries[0][0]),
                allowed_hosts=hosts,
                headers={"Referer": url},
                timeout=8.0,
                retries=1,
            )
            ps = re.findall(r'<p class="l"[^>]*>(.*?)</p>', craw.decode("utf-8", errors="replace"), re.S | re.I)
            cleaned = _clean_lines("\n".join(_strip_html(p) for p in ps), chapter_title=ch_entries[0][1])
            if cleaned:
                sample_text = cleaned[:360]
        except Exception:
            pass

    total_chs = len(titles)
    importable = min(total_chs, MAX_CRAWL_CHAPTERS)
    est_bytes = int(word_count * 2.8) if word_count > 0 else importable * 7500
    level, note = _completeness_verdict(
        status=status,
        chapter_count=total_chs,
        importable_chapters=importable,
        size_bytes=est_bytes,
    )
    return {
        "source": "linovel",
        "sourceLabel": SOURCE_MAP["linovel"]["label"],
        "bookId": _make_book_id("web-linovel", bid),
        "url": url,
        "title": title[:160],
        "author": author,
        "status": status or "未知",
        "category": "轻小说",
        "updatedAt": "",
        "chapterCount": total_chs,
        "importableChapters": importable,
        "vipChapters": 0,
        "wordCount": word_count or importable * 2600,
        "sizeBytes": est_bytes,
        "sizeLabel": _fmt_size_bytes(est_bytes, exact=False),
        "exactSize": False,
        "completenessLevel": level,
        "completenessNote": note,
        "firstChapter": titles[0] if titles else "",
        "latestChapter": titles[-1] if titles else "",
        "previewHead": titles[:5],
        "previewTail": titles[-5:] if len(titles) > 5 else [],
        "sampleText": sample_text,
        "description": desc,
        "coverUrl": cover_url,
    }


DETAIL_FN = {
    "txt520": _detail_txt520,
    "piaotia": _detail_piaotia,
    "quanben": _detail_quanben,
    "sfacg": _detail_sfacg,
    "linovel": _detail_linovel,
}


def fetch_book_detail(source: str, url: str, title_hint: str = "", author_hint: str = "") -> dict:
    sid, clean_url = validate_import_target(source, url)
    key = (sid, clean_url)
    now = time.monotonic()
    with DETAIL_CACHE_LOCK:
        cached = DETAIL_CACHE.get(key)
        if cached and cached[0] > now:
            return dict(cached[1])
    detail = DETAIL_FN[sid](clean_url, title_hint, author_hint)
    with DETAIL_CACHE_LOCK:
        if len(DETAIL_CACHE) >= 64:
            DETAIL_CACHE.clear()
        DETAIL_CACHE[key] = (now + DETAIL_CACHE_TTL, detail)
    return dict(detail)


class SearchImportManager:
    """Runs background web-novel download -> MKBook packaging -> BookStore persistence jobs.

    Persists every job record to PostgreSQL (`mkread_import_logs`) via `store` when available,
    so download success/failure logs survive service restarts and are queryable by Web & Android.
    """

    def __init__(self, store, books_dir: str | Path):
        self.store = store
        self.books_dir = Path(books_dir)
        self._lock = Lock()
        self._jobs: dict[str, dict] = {}
        self._pool = ThreadPoolExecutor(max_workers=2, thread_name_prefix="mkread-import")

    def _iso_now(self) -> str:
        return datetime.now(timezone.utc).isoformat(timespec="seconds").replace("+00:00", "Z")

    def _public_job(self, job: dict) -> dict:
        book = job.get("book")
        book_id = (book.get("id") if isinstance(book, dict) else "") or job.get("bookId") or ""
        chapter_count = int((book.get("chapterCount") if isinstance(book, dict) else 0) or job.get("chapterCount") or 0)
        package_size = int((book.get("packageSize") if isinstance(book, dict) else 0) or job.get("packageSize") or 0)
        return {
            "id": job["id"],
            "source": job["source"],
            "sourceLabel": job.get("sourceLabel") or SOURCE_MAP.get(job["source"], {}).get("label", job["source"]),
            "title": job.get("title") or "",
            "author": job.get("author") or "",
            "url": job.get("url") or "",
            "status": job["status"],
            "stage": job.get("stage") or job["status"],
            "done": int(job.get("done") or 0),
            "total": int(job.get("total") or 0),
            "progress": float(job.get("progress") or 0.0),
            "chapterCount": chapter_count,
            "packageSize": package_size,
            "bookId": book_id,
            "message": job.get("message") or "",
            "errorDetail": job.get("errorDetail") or "",
            "book": book,
            "createdAt": job.get("createdAt") or "",
            "updatedAt": job.get("updatedAt") or "",
            "finishedAt": job.get("finishedAt") or "",
        }

    def _persist_log(self, job: dict) -> None:
        fn = getattr(self.store, "upsert_import_log", None)
        if not callable(fn):
            return
        try:
            fn(job)
        except Exception as err:
            print(f"[mkread-import] persist log failed for {job.get('id')}: {err}", file=sys.stderr, flush=True)

    def list_jobs(self, owner: int, limit: int = 40) -> list[dict]:
        merged: dict[str, dict] = {}
        fn = getattr(self.store, "list_import_logs", None)
        if callable(fn):
            try:
                for row in fn(owner, limit=limit):
                    merged[row["id"]] = self._public_job(row)
            except Exception as err:
                print(f"[mkread-import] list_import_logs failed: {err}", file=sys.stderr, flush=True)
        with self._lock:
            for j in self._jobs.values():
                if j["owner"] == owner:
                    merged[j["id"]] = self._public_job(j)
        items = sorted(merged.values(), key=lambda x: (x.get("createdAt") or x.get("updatedAt") or ""), reverse=True)
        return items[:limit]

    def get_job(self, owner: int, job_id: str) -> dict | None:
        with self._lock:
            j = self._jobs.get(job_id)
            if j and j["owner"] == owner:
                return self._public_job(j)
        fn = getattr(self.store, "get_import_log", None)
        if callable(fn):
            try:
                row = fn(owner, job_id)
                if row:
                    return self._public_job(row)
            except Exception:
                pass
        return None

    def clear_finished_jobs(self, owner: int) -> int:
        removed = 0
        with self._lock:
            for k in [k for k, v in self._jobs.items() if v["owner"] == owner and v["status"] in ("done", "failed")]:
                self._jobs.pop(k, None)
                removed += 1
        fn = getattr(self.store, "clear_finished_import_logs", None)
        if callable(fn):
            try:
                db_removed = int(fn(owner) or 0)
                removed = max(removed, db_removed)
            except Exception as err:
                print(f"[mkread-import] clear_finished_import_logs failed: {err}", file=sys.stderr, flush=True)
        return removed

    def start_import(self, owner: int, *, source: str, url: str, title: str = "", author: str = "") -> dict:
        sid, clean_url = validate_import_target(source, url)
        with self._lock:
            # Reuse active job for identical (owner, source, url)
            for existing in self._jobs.values():
                if (
                    existing["owner"] == owner
                    and existing["source"] == sid
                    and existing["url"] == clean_url
                    and existing["status"] in ("queued", "fetching", "packaging")
                ):
                    return self._public_job(existing)

            # Prune old finished jobs in RAM if > 40 (DB keeps durable history)
            if len(self._jobs) >= 40:
                finished = sorted(
                    [k for k, v in self._jobs.items() if v["status"] in ("done", "failed")],
                    key=lambda k: self._jobs[k]["updatedAt"],
                )
                for k in finished[:15]:
                    self._jobs.pop(k, None)

            jid = f"imp_{secrets.token_hex(6)}"
            now = self._iso_now()
            job = {
                "id": jid,
                "owner": owner,
                "source": sid,
                "sourceLabel": SOURCE_MAP[sid]["label"],
                "title": (title or "").strip()[:160],
                "author": (author or "").strip()[:120],
                "url": clean_url,
                "status": "queued",
                "stage": "queued",
                "done": 0,
                "total": 0,
                "progress": 0.0,
                "chapterCount": 0,
                "packageSize": 0,
                "bookId": "",
                "message": "任务已排队，准备从书源抓取…",
                "errorDetail": "",
                "book": None,
                "createdAt": now,
                "updatedAt": now,
                "finishedAt": "",
            }
            self._jobs[jid] = job
            snap = self._public_job(job)
            job_copy = dict(job)

        self._persist_log(job_copy)
        print(
            f"[mkread-import] START id={jid} owner={owner} source={sid} title={job_copy['title']!r} url={clean_url}",
            file=sys.stderr,
            flush=True,
        )
        self._pool.submit(self._run_job, jid)
        return snap

    def _update(self, jid: str, *, persist: bool = False, **fields) -> None:
        snap = None
        with self._lock:
            j = self._jobs.get(jid)
            if not j:
                return
            j.update(fields)
            j["updatedAt"] = self._iso_now()
            if persist:
                snap = dict(j)
        if snap is not None:
            self._persist_log(snap)

    def _run_job(self, jid: str) -> None:
        with self._lock:
            j = dict(self._jobs[jid])
        owner = j["owner"]
        sid = j["source"]
        url = j["url"]
        last_persist_at = [0.0]
        last_stage = ["queued"]

        def progress_cb(stage: str, done: int, total: int, message: str) -> None:
            pct = (done / total) if total > 0 else 0.0
            if stage == "fetching":
                pct = min(0.9, pct * 0.9)
            elif stage == "packaging":
                pct = 0.95
            now_mono = time.monotonic()
            should_persist = stage != last_stage[0] or (now_mono - last_persist_at[0] >= 8.0)
            if should_persist:
                last_stage[0] = stage
                last_persist_at[0] = now_mono
            self._update(
                jid,
                persist=should_persist,
                status=stage,
                stage=stage,
                done=done,
                total=total,
                progress=round(pct, 3),
                message=message,
            )

        t0 = time.monotonic()
        try:
            book = FETCH_FN[sid](url, j["title"], j["author"], progress_cb)
            progress_cb("packaging", len(book.chapters), len(book.chapters), f"正在校验并打包《{book.title}》({len(book.chapters)} 章)…")

            self.books_dir.mkdir(parents=True, exist_ok=True)
            existing = self.store.get_book(owner, book.id)
            prev_manifest = None
            if existing and not existing["deleted"]:
                prev_pkg = self.books_dir / existing["packageFile"]
                if prev_pkg.is_file():
                    try:
                        prev_manifest = mkbook.validate_package(prev_pkg)
                    except Exception:
                        prev_manifest = None
                book.revision = int(existing["revision"]) + 1
            else:
                book.revision = (int(existing["revision"]) + 1) if existing else 1

            mkbook.assign_chapter_ids(book, prev_manifest)
            with tempfile.TemporaryDirectory() as td:
                out_tmp = Path(td) / f"{book.id}-r{book.revision}.mkbook"
                manifest = mkbook.write_package(book, out_tmp)
                pkg_file = f"{book.id}-r{book.revision}.mkbook"
                final_path = self.books_dir / pkg_file
                shutil.copyfile(out_tmp, final_path)
                os.chmod(final_path, 0o640)

            if existing and existing["packageFile"] and existing["packageFile"] != pkg_file:
                old_p = self.books_dir / existing["packageFile"]
                if old_p.is_file():
                    try:
                        old_p.unlink()
                    except OSError:
                        pass

            chapters = manifest.get("chapters") or []
            total_chars = sum(int(c.get("chars") or 0) for c in chapters)
            pkg_size = final_path.stat().st_size
            sha = hashlib.sha256(final_path.read_bytes()).hexdigest()
            saved = self.store.save_book_package(
                owner,
                book_id=book.id,
                revision=book.revision,
                title=book.title,
                author=book.author or "",
                description=book.description or "",
                chapter_count=len(chapters),
                total_chars=total_chars,
                source_filename=f"{sid}:{url}",
                package_file=pkg_file,
                package_size=pkg_size,
                package_sha256=sha,
            )
            elapsed = time.monotonic() - t0
            sz_text = _fmt_size_bytes(pkg_size, exact=True)
            done_msg = f"下载并入库成功：《{book.title}》（{len(chapters)} 章 | {sz_text} | 耗时 {elapsed:.1f}s）"
            self._update(
                jid,
                persist=True,
                title=book.title,
                author=book.author or "",
                status="done",
                stage="done",
                done=len(chapters),
                total=len(chapters),
                progress=1.0,
                chapterCount=len(chapters),
                packageSize=pkg_size,
                bookId=book.id,
                message=done_msg,
                errorDetail="",
                book=saved,
                finishedAt=self._iso_now(),
            )
            print(
                f"[mkread-import] DONE id={jid} book={book.id} r{book.revision} chs={len(chapters)} size={pkg_size} elapsed={elapsed:.1f}s",
                file=sys.stderr,
                flush=True,
            )
        except Exception as err:
            elapsed = time.monotonic() - t0
            err_type = type(err).__name__
            err_str = str(err).strip() or err_type
            if isinstance(err, HTTPError):
                friendly = f"书源服务器返回 HTTP {err.code} 错误，请稍后重试或换一个书源。"
            elif isinstance(err, (URLError, TimeoutError)):
                friendly = f"连接书源网络超时或被重置（{err_str[:80]}），请稍后重试。"
            elif isinstance(err, (SourceError, mkbook.MkBookError)):
                friendly = err_str
            else:
                friendly = f"下载或打包异常（{err_type}）：{err_str[:160]}"
            detail = f"[{last_stage[0]}] {err_type}: {err_str}"[:500]
            self._update(
                jid,
                persist=True,
                status="failed",
                stage="failed",
                message=f"导入失败：{friendly}",
                errorDetail=detail,
                finishedAt=self._iso_now(),
            )
            print(
                f"[mkread-import] FAILED id={jid} source={sid} stage={last_stage[0]} elapsed={elapsed:.1f}s err={err_type}: {err_str}",
                file=sys.stderr,
                flush=True,
            )
            if not isinstance(err, SourceError):
                traceback.print_exc(file=sys.stderr)
                sys.stderr.flush()
