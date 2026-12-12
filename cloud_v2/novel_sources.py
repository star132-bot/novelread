"""Multi-source online novel search and MKBook auto-packaging engine for MKread Cloud.

Standard library only (reuses tools/mkbook/mkbook.py). All outbound requests are strictly
restricted to the hardcoded allowlist of verified public novel sources (zero SSRF).
"""
from __future__ import annotations

from concurrent.futures import ThreadPoolExecutor, as_completed
from datetime import datetime, timezone
import hashlib
import html as _html
import json
import os
from pathlib import Path
import random
import re
import secrets
import shutil
import ssl
import tempfile
from threading import Lock
import time
from urllib.error import HTTPError, URLError
from urllib.parse import quote, urlencode, urljoin, urlsplit
from urllib.request import ProxyHandler, Request, build_opener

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
        "id": "piaotia",
        "label": "飘天文学",
        "fastTxt": False,
        "summary": "中文连载与完结热门网文，目录齐全含封面",
        "bookUrlRe": re.compile(r"^https://www\.piaotia\.com/bookinfo/\d+/\d+\.html$"),
        "allowedHosts": {"www.piaotia.com", "piaotia.com"},
    },
    {
        "id": "quanben",
        "label": "全本小说网",
        "fastTxt": False,
        "summary": "经典完结长篇全本网文库",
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
    r"^\s*(?:(?:第\s*[零〇一二两三四五六七八九十百千万0-9]{1,12}\s*[章节卷回部篇话集])"
    r"|(?:[卷部篇]\s*[零〇一二两三四五六七八九十百千万0-9]{1,12})"
    r"|(?:序章|序幕|楔子|终章|终幕|后记|尾声|番外.{0,20}|幕间.{0,20}))"
    r"(?:[\s:：._-]+.{0,60})?\s*$",
    re.I,
)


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


def _http_fetch(
    url: str,
    *,
    allowed_hosts: set[str],
    data: bytes | None = None,
    headers: dict[str, str] | None = None,
    timeout: float = 12.0,
    max_bytes: int = 8 * 1024 * 1024,
) -> tuple[str, bytes]:
    if not _host_allowed(url, allowed_hosts):
        raise SourceError("目标地址不在允许的书源域名内。")
    hdr = {
        "User-Agent": USER_AGENT,
        "Accept": "text/html,application/xhtml+xml,application/xml;q=0.9,*/*;q=0.8",
        "Accept-Language": "zh-CN,zh;q=0.9,en;q=0.5",
    }
    if headers:
        hdr.update(headers)
    req = Request(url, data=data, headers=hdr)
    opener = build_opener(ProxyHandler({}))
    with opener.open(req, timeout=timeout) as resp:
        final_url = resp.geturl()
        if not _host_allowed(final_url, allowed_hosts):
            raise SourceError("跳转域名超出书源白名单。")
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
        return final_url, b"".join(chunks)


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
    heads = [i for i, line in enumerate(lines) if len(line.strip()) <= 80 and TXT_EXTRA_HEADING_RE.match(line)]
    chapters: list[mkbook.Chapter] = []
    if not heads:
        cleaned = _clean_lines(text)
        if not cleaned:
            raise SourceError("TXT 正文为空。")
        chapters.append(mkbook.Chapter(title="正文", text=cleaned))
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
                chapters.append(mkbook.Chapter(title=ch_title, text=body))
    if not chapters:
        raise SourceError("未能从 TXT 中提取到有效章节。")

    slug = re.sub(r"[^a-z0-9]+", "-", urlsplit(url).path.lower().replace(".html", "")).strip("-")
    book_id = f"web-txt520-{slug}"[:60]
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
                "extra": "精准匹配 | 全本目录",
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
                "extra": "飘天连载/全本",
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

    def fetch_one(idx: int, href: str, ctitle: str) -> tuple[int, str, str]:
        ch_url = f"{catalog_url}{href}"
        for attempt in range(3):
            try:
                _, craw = _http_fetch(ch_url, allowed_hosts=hosts, headers={"Referer": catalog_url}, timeout=12.0)
                ch_html = craw.decode("gb18030", errors="replace")
                # Remove script/style/header/nav blocks and extract body paragraphs
                ch_html = SCRIPT_STYLE_RE.sub("", ch_html)
                # Narrow to main content area after first </h1> or <!-- 翻页上AD结束 -->
                for marker in ("<!-- 翻页上AD结束 -->", "</h1>"):
                    pos = ch_html.find(marker)
                    if pos >= 0:
                        ch_html = ch_html[pos + len(marker) :]
                        break
                for end_marker in ("<!-- 翻页下AD开始 -->", '<div class="bottomlink">', '<div class="toplink">'):
                    epos = ch_html.find(end_marker)
                    if epos > 0:
                        ch_html = ch_html[:epos]
                txt = _clean_lines(_strip_html(ch_html), chapter_title=ctitle)
                return idx, _html.unescape(ctitle).strip(), txt
            except Exception:
                if attempt == 2:
                    return idx, _html.unescape(ctitle).strip(), ""
                time.sleep(0.4 * (attempt + 1))
        return idx, _html.unescape(ctitle).strip(), ""

    ordered: dict[int, tuple[str, str]] = {}
    done = 0
    with ThreadPoolExecutor(max_workers=CHAPTER_WORKERS) as pool:
        futs = [pool.submit(fetch_one, i, href, ctitle) for i, (href, ctitle) in enumerate(picked)]
        for fut in as_completed(futs):
            idx, ctitle, body = fut.result()
            if body:
                ordered[idx] = (ctitle, body)
            done += 1
            if done == total or done % max(1, total // 40) == 0:
                progress_cb("fetching", done, total, f"正在抓取章节 {done}/{total}…")

    chapters = [mkbook.Chapter(title=ordered[i][0], text=ordered[i][1]) for i in sorted(ordered)]
    if not chapters:
        raise SourceError("抓取飘天章节正文失败，未得到有效章节。")

    desc = f"来源：飘天文学（共 {len(chapters)} 章）"
    if truncated:
        desc += f"，源站共 {len(raw_chs)} 章，已抓取前 {MAX_CRAWL_CHAPTERS} 章"
    return mkbook.Book(
        id=f"web-piaotia-{aid}",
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
                "extra": "经典全本",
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
                    "extra": "经典全本",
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

    def fetch_one(idx: int, href: str, ctitle: str) -> tuple[int, str, str]:
        ch_url = urljoin("https://www.quanben.io", href)
        for attempt in range(3):
            try:
                _, craw = _http_fetch(ch_url, allowed_hosts=hosts, headers={"Referer": list_url}, timeout=12.0)
                ch_html = craw.decode("utf-8", errors="replace")
                cm2 = re.search(r'<div[^>]+id="content"[^>]*>(.*?)</div>', ch_html, re.S | re.I)
                body_src = cm2.group(1) if cm2 else ch_html
                txt = _clean_lines(_strip_html(body_src), chapter_title=ctitle)
                return idx, ctitle, txt
            except Exception:
                if attempt == 2:
                    return idx, ctitle, ""
                time.sleep(0.4 * (attempt + 1))
        return idx, ctitle, ""

    ordered: dict[int, tuple[str, str]] = {}
    done = 0
    with ThreadPoolExecutor(max_workers=CHAPTER_WORKERS) as pool:
        futs = [pool.submit(fetch_one, i, href, ctitle) for i, (href, ctitle) in enumerate(picked)]
        for fut in as_completed(futs):
            idx, ctitle, body = fut.result()
            if body:
                ordered[idx] = (ctitle, body)
            done += 1
            if done == total or done % max(1, total // 40) == 0:
                progress_cb("fetching", done, total, f"正在抓取章节 {done}/{total}…")

    chapters = [mkbook.Chapter(title=ordered[i][0], text=ordered[i][1]) for i in sorted(ordered)]
    if not chapters:
        raise SourceError("抓取全本小说网章节失败。")

    desc = f"来源：全本小说网（共 {len(chapters)} 章）"
    if truncated:
        desc += f"，源站共 {len(chapters_meta)} 章，已抓取前 {MAX_CRAWL_CHAPTERS} 章"
    return mkbook.Book(
        id=f"web-quanben-{re.sub(r'[^a-z0-9_-]+', '-', slug.lower())}"[:60],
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

    def fetch_one(idx: int, vol: str | None, href: str, ctitle: str) -> tuple[int, str | None, str, str]:
        ch_url = urljoin("https://book.sfacg.com", href)
        for attempt in range(3):
            try:
                _, craw = _http_fetch(ch_url, allowed_hosts=hosts, headers={"Referer": idx_url}, timeout=12.0)
                ch_html = craw.decode("utf-8", errors="replace")
                bm = re.search(r'<div[^>]+id="ChapterBody"[^>]*>(.*?)</div>', ch_html, re.S | re.I)
                if not bm:
                    return idx, vol, ctitle, ""
                ps = re.findall(r"<p[^>]*>(.*?)</p>", bm.group(1), re.S | re.I)
                body = _clean_lines("\n".join(_strip_html(p) for p in ps), chapter_title=ctitle)
                return idx, vol, ctitle, body
            except Exception:
                if attempt == 2:
                    return idx, vol, ctitle, ""
                time.sleep(0.4 * (attempt + 1))
        return idx, vol, ctitle, ""

    ordered: dict[int, tuple[str | None, str, str]] = {}
    done = 0
    with ThreadPoolExecutor(max_workers=CHAPTER_WORKERS) as pool:
        futs = [pool.submit(fetch_one, i, v, h, t) for i, (v, h, t) in enumerate(picked)]
        for fut in as_completed(futs):
            idx, vol, ctitle, body = fut.result()
            if body:
                ordered[idx] = (vol, ctitle, body)
            done += 1
            if done == total or done % max(1, total // 30) == 0:
                progress_cb("fetching", done, total, f"正在抓取章节 {done}/{total}…")

    chapters = [mkbook.Chapter(title=ordered[i][1], text=ordered[i][2], volume=ordered[i][0]) for i in sorted(ordered)]
    if not chapters:
        raise SourceError("该书暂无可抓取的免费文本章节（可能全部为 VIP 章节）。")

    return mkbook.Book(
        id=f"web-sfacg-{nid}",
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

    def fetch_one(idx: int, vol: str | None, href: str, ctitle: str) -> tuple[int, str | None, str, str]:
        ch_url = urljoin("https://www.linovel.net", href)
        for attempt in range(3):
            try:
                _, craw = _http_fetch(ch_url, allowed_hosts=hosts, headers={"Referer": url}, timeout=15.0)
                ch_html = craw.decode("utf-8", errors="replace")
                ps = re.findall(r'<p class="l"[^>]*>(.*?)</p>', ch_html, re.S | re.I)
                body = _clean_lines("\n".join(_strip_html(p) for p in ps), chapter_title=ctitle)
                return idx, vol, ctitle, body
            except Exception:
                if attempt == 2:
                    return idx, vol, ctitle, ""
                time.sleep(0.5 * (attempt + 1))
        return idx, vol, ctitle, ""

    ordered: dict[int, tuple[str | None, str, str]] = {}
    done = 0
    with ThreadPoolExecutor(max_workers=4) as pool:
        futs = [pool.submit(fetch_one, i, v, h, t) for i, (v, h, t) in enumerate(picked)]
        for fut in as_completed(futs):
            idx, vol, ctitle, body = fut.result()
            if body:
                ordered[idx] = (vol, ctitle, body)
            done += 1
            if done == total or done % max(1, total // 30) == 0:
                progress_cb("fetching", done, total, f"正在抓取章节 {done}/{total}…")

    chapters = [mkbook.Chapter(title=ordered[i][1], text=ordered[i][2], volume=ordered[i][0]) for i in sorted(ordered)]
    if not chapters:
        raise SourceError("未能提取到轻之文库有效文本章节。")

    return mkbook.Book(
        id=f"web-linovel-{bid}",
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


class SearchImportManager:
    """Runs background web-novel download -> MKBook packaging -> BookStore persistence jobs."""

    def __init__(self, store, books_dir: str | Path):
        self.store = store
        self.books_dir = Path(books_dir)
        self._lock = Lock()
        self._jobs: dict[str, dict] = {}
        self._pool = ThreadPoolExecutor(max_workers=2, thread_name_prefix="mkread-import")

    def _iso_now(self) -> str:
        return datetime.now(timezone.utc).isoformat(timespec="seconds").replace("+00:00", "Z")

    def _public_job(self, job: dict) -> dict:
        return {
            "id": job["id"],
            "source": job["source"],
            "sourceLabel": job["sourceLabel"],
            "title": job["title"],
            "author": job["author"],
            "url": job["url"],
            "status": job["status"],
            "stage": job["stage"],
            "done": job["done"],
            "total": job["total"],
            "progress": job["progress"],
            "message": job["message"],
            "book": job["book"],
            "createdAt": job["createdAt"],
            "updatedAt": job["updatedAt"],
        }

    def list_jobs(self, owner: int) -> list[dict]:
        with self._lock:
            items = [j for j in self._jobs.values() if j["owner"] == owner]
            items.sort(key=lambda x: x["updatedAt"], reverse=True)
            return [self._public_job(j) for j in items[:20]]

    def get_job(self, owner: int, job_id: str) -> dict | None:
        with self._lock:
            j = self._jobs.get(job_id)
            if not j or j["owner"] != owner:
                return None
            return self._public_job(j)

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

            # Prune old finished jobs if > 40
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
                "message": "任务已排队，准备从书源抓取…",
                "book": None,
                "createdAt": now,
                "updatedAt": now,
            }
            self._jobs[jid] = job
            snap = self._public_job(job)

        self._pool.submit(self._run_job, jid)
        return snap

    def _update(self, jid: str, **fields) -> None:
        with self._lock:
            j = self._jobs.get(jid)
            if not j:
                return
            j.update(fields)
            j["updatedAt"] = self._iso_now()

    def _run_job(self, jid: str) -> None:
        with self._lock:
            j = dict(self._jobs[jid])
        owner = j["owner"]
        sid = j["source"]
        url = j["url"]

        def progress_cb(stage: str, done: int, total: int, message: str) -> None:
            pct = (done / total) if total > 0 else 0.0
            if stage == "fetching":
                pct = min(0.9, pct * 0.9)
            elif stage == "packaging":
                pct = 0.95
            self._update(
                jid,
                status=stage,
                stage=stage,
                done=done,
                total=total,
                progress=round(pct, 3),
                message=message,
            )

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
                package_size=final_path.stat().st_size,
                package_sha256=sha,
            )
            self._update(
                jid,
                title=book.title,
                author=book.author or "",
                status="done",
                stage="done",
                done=len(chapters),
                total=len(chapters),
                progress=1.0,
                message=f"已自动导入云书库：《{book.title}》（{len(chapters)} 章）",
                book=saved,
            )
        except Exception as err:
            self._update(
                jid,
                status="failed",
                stage="failed",
                message=f"导入失败：{err}",
            )
