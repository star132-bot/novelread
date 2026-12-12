"use strict";

const TOKEN_KEY = "mkread_personal_token_v1";
const $ = id => document.getElementById(id);
function el(tag, text, cls) {
  const n = document.createElement(tag);
  if (text !== undefined && text !== null && text !== "") n.textContent = String(text);
  if (cls) n.className = cls;
  return n;
}

let authToken = "";
let authMode = "personal";
let allBooks = [];
let toastTimer = null;
let netSources = [];
let selectedSourceId = "";
let activeJobTimer = null;

function toast(msg, kind = "ok") {
  const t = $("toast");
  t.textContent = msg;
  t.className = `toast show ${kind}`;
  clearTimeout(toastTimer);
  toastTimer = setTimeout(() => t.classList.remove("show"), 2600);
}

function fmtSize(b) {
  const n = Number(b || 0);
  if (n <= 0) return "0 B";
  const u = ["B", "KB", "MB", "GB"];
  let v = n, i = 0;
  while (v >= 1024 && i < u.length - 1) { v /= 1024; i++; }
  return `${v >= 100 ? v.toFixed(0) : v.toFixed(1)} ${u[i]}`;
}

function fmtChars(c) {
  const n = Number(c || 0);
  return n >= 10000 ? `${(n / 10000).toFixed(1)} 万字` : `${n} 字`;
}

function fmtLogTime(iso) {
  if (!iso) return "";
  const d = new Date(iso);
  if (Number.isNaN(d.getTime())) return iso;
  const pad = n => String(n).padStart(2, "0");
  return `${pad(d.getMonth() + 1)}-${pad(d.getDate())} ${pad(d.getHours())}:${pad(d.getMinutes())}:${pad(d.getSeconds())}`;
}

function readToken() {
  try {
    const p = (localStorage.getItem(TOKEN_KEY) || "").trim();
    if (p) return { token: p, mode: "personal" };
  } catch {}
  try {
    const s2a = (localStorage.getItem("auth_token") || "").trim();
    if (s2a) return { token: s2a, mode: "admin_jwt" };
  } catch {}
  return { token: "", mode: "personal" };
}

function saveToken(tok) {
  authToken = tok || "";
  authMode = "personal";
  try {
    if (tok) localStorage.setItem(TOKEN_KEY, tok);
    else localStorage.removeItem(TOKEN_KEY);
  } catch {}
}

async function api(path, body) {
  const res = await fetch(path, {
    method: body !== undefined ? "POST" : "GET",
    headers: {
      Authorization: `Bearer ${authToken}`,
      Accept: "application/json",
      ...(body !== undefined ? { "Content-Type": "application/json" } : {}),
    },
    ...(body !== undefined ? { body: JSON.stringify(body) } : {}),
    cache: "no-store",
  });
  const data = await res.json().catch(() => ({}));
  if (!res.ok || data.ok === false) {
    const err = new Error(data.message || data.detail || `HTTP ${res.status}`);
    err.status = res.status;
    throw err;
  }
  return data;
}

function renderStats() {
  const host = $("book-stats");
  host.replaceChildren();
  const totalBytes = allBooks.reduce((a, b) => a + (b.packageSize || 0), 0);
  const totalChapters = allBooks.reduce((a, b) => a + (b.chapterCount || 0), 0);
  const totalChars = allBooks.reduce((a, b) => a + (b.totalChars || 0), 0);
  const items = [
    ["云端藏书", `${allBooks.length} 本`],
    ["总章节数", `${totalChapters.toLocaleString()} 章`],
    ["总字数", fmtChars(totalChars)],
    ["占用空间", fmtSize(totalBytes)],
  ];
  for (const [k, v] of items) {
    const s = el("div", "", "stat");
    s.append(el("span", k), el("strong", v));
    host.append(s);
  }
}

function renderTargetSelect() {
  const sel = $("target-book-select");
  const prev = sel.value;
  sel.replaceChildren(el("option", "作为新书上传"));
  sel.options[0].value = "";
  for (const b of allBooks) {
    const opt = document.createElement("option");
    opt.value = b.id;
    opt.textContent = `更新《${b.title}》(当前 r${b.revision})`;
    sel.append(opt);
  }
  sel.value = prev;
}

function renderBooks() {
  const q = $("search-input").value.trim().toLowerCase();
  const list = allBooks.filter(b => !q || `${b.title} ${b.author} ${b.id}`.toLowerCase().includes(q));
  const host = $("book-list");
  host.replaceChildren();
  if (!list.length) {
    host.append(el("div", allBooks.length ? "没有匹配的书籍" : "云书库还是空的，在上方选择 TXT / EPUB / MKBook 即可一键上传同步到手机。", "empty"));
    return;
  }
  for (const b of list) {
    const row = el("article", "", "book-row");
    const info = el("div", "", "book-info");
    const tr = el("div", "", "book-title-row");
    tr.append(
      el("span", b.title, "book-title"),
      el("span", `r${b.revision}`, "pill mono"),
    );
    if (b.author) tr.append(el("span", `作者：${b.author}`, "muted"));
    info.append(
      tr,
      el("div", `${b.chapterCount} 章 | ${fmtChars(b.totalChars)} | ${fmtSize(b.packageSize)} | ID: ${b.id}`, "muted mono"),
    );
    if (b.description) info.append(el("div", b.description, "muted"));

    const acts = el("div", "", "book-acts");
    const dlBtn = el("button", "下载 .mkbook", "btn sm");
    dlBtn.type = "button";
    dlBtn.addEventListener("click", async () => {
      try {
        const res = await fetch(`/mkread/api/v1/books/${encodeURIComponent(b.id)}/package`, {
          headers: { Authorization: `Bearer ${authToken}` },
        });
        if (!res.ok) throw new Error("下载失败");
        const blob = await res.blob();
        const a = document.createElement("a");
        a.href = URL.createObjectURL(blob);
        a.download = b.packageFile || `${b.id}.mkbook`;
        document.body.append(a);
        a.click();
        setTimeout(() => { URL.revokeObjectURL(a.href); a.remove(); }, 500);
      } catch (err) { toast(err.message, "bad"); }
    });
    const delBtn = el("button", "删除", "btn sm danger");
    delBtn.type = "button";
    delBtn.addEventListener("click", async () => {
      if (!window.confirm(`确定从云书库删除《${b.title}》？已下载到手机的本地副本不会消失。`)) return;
      try {
        await api("/mkread/api/v1/books/delete", { id: b.id });
        toast(`已删除《${b.title}》`);
        await loadCatalog();
      } catch (err) { toast(err.message, "bad"); }
    });
    acts.append(dlBtn, delBtn);
    row.append(info, acts);
    host.append(row);
  }
}

async function loadCatalog() {
  try {
    const res = await api("/mkread/api/v1/catalog");
    allBooks = res.books || [];
    renderStats();
    renderTargetSelect();
    renderBooks();
  } catch (err) {
    if (err && (err.status === 401 || err.status === 403)) {
      if (authMode === "personal") saveToken("");
      $("app-view").hidden = true;
      $("login-view").hidden = false;
      $("login-err").textContent = err.message;
    } else {
      toast(err.message, "bad");
    }
  }
}

$("login-form").addEventListener("submit", async ev => {
  ev.preventDefault();
  $("login-btn").disabled = true;
  $("login-err").textContent = "";
  try {
    const res = await fetch("/mkread/api/v1/auth/login", {
      method: "POST",
      headers: { "Content-Type": "application/json", Accept: "application/json" },
      body: JSON.stringify({
        email: $("login-email").value.trim(),
        password: $("login-pwd").value,
        deviceName: "MKread 网页书库",
        platform: "web",
      }),
    });
    const data = await res.json().catch(() => ({}));
    if (!res.ok || !data.token) throw new Error(data.message || data.detail || "登录失败");
    $("login-pwd").value = "";
    saveToken(data.token);
    $("login-view").hidden = true;
    $("app-view").hidden = false;
    $("logout-btn").hidden = false;
    await loadCatalog();
    loadNetSources();
    loadImportLogs();
  } catch (err) {
    $("login-err").textContent = err.message;
  } finally {
    $("login-btn").disabled = false;
  }
});

$("upload-form").addEventListener("submit", async ev => {
  ev.preventDefault();
  const file = $("file-input").files && $("file-input").files[0];
  if (!file) return;
  $("upload-btn").disabled = true;
  $("upload-status").textContent = `正在上传并自动分章打包《${file.name}》(${fmtSize(file.size)})…`;
  try {
    const res = await fetch("/mkread/api/v1/books/upload", {
      method: "POST",
      headers: {
        Authorization: `Bearer ${authToken}`,
        "Content-Type": "application/octet-stream",
        "X-Filename": encodeURIComponent(file.name),
        "X-Title": encodeURIComponent($("title-input").value.trim()),
        "X-Author": encodeURIComponent($("author-input").value.trim()),
        "X-Description": encodeURIComponent($("desc-input").value.trim()),
        "X-Book-Id": encodeURIComponent($("target-book-select").value),
      },
      body: file,
    });
    const data = await res.json().catch(() => ({}));
    if (!res.ok || !data.ok) throw new Error(data.message || data.detail || "上传失败");
    const b = data.book;
    $("upload-form").reset();
    $("upload-status").textContent = `上传成功：《${b.title}》（${b.chapterCount} 章 | ${fmtSize(b.packageSize)}），手机端同步即可阅读`;
    toast(`已入库《${b.title}》r${b.revision}`);
    await loadCatalog();
  } catch (err) {
    $("upload-status").textContent = err.message;
    toast(err.message, "bad");
  } finally {
    $("upload-btn").disabled = false;
  }
});

async function loadNetSources() {
  try {
    const res = await api("/mkread/api/v1/search/sources");
    netSources = res.sources || [];
    renderSourceChips();
  } catch {}
}

function renderSourceChips() {
  const host = $("net-source-chips");
  if (!host) return;
  host.replaceChildren();
  const defs = [{ id: "", label: "全部书源（5 站并发）" }, ...netSources];
  for (const s of defs) {
    const btn = el("button", s.label, `chip${selectedSourceId === s.id ? " active" : ""}`);
    btn.type = "button";
    btn.addEventListener("click", () => {
      selectedSourceId = s.id;
      renderSourceChips();
    });
    host.append(btn);
  }
}

function renderJobBox(job) {
  const box = $("net-job-box");
  if (!job) {
    box.hidden = true;
    return;
  }
  box.hidden = false;
  const pct = Math.round((Number(job.progress || 0)) * 100);
  $("net-job-title").textContent = `${job.title || "导入任务"}（${job.sourceLabel || job.source}）`;
  $("net-job-pct").textContent = job.status === "done" ? "已完成" : (job.status === "failed" ? "失败" : `${pct}%`);
  $("net-job-progress").value = pct;
  $("net-job-msg").textContent = job.message || "";
}

function renderImportLogs(jobs) {
  const host = $("net-log-list");
  const summary = $("net-log-summary");
  if (!host) return;
  host.replaceChildren();
  const list = Array.isArray(jobs) ? jobs : [];
  const okCnt = list.filter(j => j.status === "done").length;
  const failCnt = list.filter(j => j.status === "failed").length;
  const runCnt = list.filter(j => j.status !== "done" && j.status !== "failed").length;
  if (summary) {
    summary.textContent = list.length
      ? `共 ${list.length} 条 | 成功 ${okCnt} | 失败 ${failCnt}${runCnt ? ` | 进行中 ${runCnt}` : ""}`
      : "暂无下载记录";
  }
  if (!list.length) {
    host.append(el("div", "还没有全网下载导入记录，搜索书籍并导入后会在这里持久记录成功或失败结果。", "empty"));
    return;
  }
  for (const job of list) {
    const isDone = job.status === "done";
    const isFailed = job.status === "failed";
    const cls = isDone ? "log-done" : (isFailed ? "log-failed" : "log-active");
    const row = el("article", "", `log-row ${cls}`);
    const main = el("div", "", "log-main");
    const top = el("div", "", "book-title-row");
    top.append(
      el("span", isDone ? "下载成功" : (isFailed ? "下载失败" : `进行中 ${Math.round((Number(job.progress || 0)) * 100)}%`), `pill ${isDone ? "ok" : (isFailed ? "bad" : "run")}`),
      el("span", job.title || "未命名任务", "book-title"),
      el("span", job.sourceLabel || job.source || "", "pill"),
    );
    const ts = fmtLogTime(job.finishedAt || job.updatedAt || job.createdAt);
    if (ts) top.append(el("span", ts, "muted mono"));
    main.append(top);

    const metaParts = [];
    if (job.author) metaParts.push(`作者：${job.author}`);
    if (isDone && job.chapterCount) metaParts.push(`${job.chapterCount} 章`);
    if (isDone && job.packageSize) metaParts.push(fmtSize(job.packageSize));
    if (metaParts.length) main.append(el("div", metaParts.join(" | "), "muted mono"));

    if (job.message) {
      main.append(el("p", job.message, isFailed ? "log-err" : "muted"));
    }
    if (isFailed && job.errorDetail && !String(job.message || "").includes(job.errorDetail)) {
      main.append(el("p", `详情：${job.errorDetail}`, "muted mono"));
    }

    const acts = el("div", "", "book-acts");
    if (isFailed && job.url) {
      const retryBtn = el("button", "重试下载", "btn sm primary");
      retryBtn.type = "button";
      retryBtn.addEventListener("click", () => {
        triggerNetImport({
          source: job.source,
          url: job.url,
          title: job.title,
          author: job.author || "",
        });
      });
      acts.append(retryBtn);
    }
    row.append(main, acts);
    host.append(row);
  }
}

async function loadImportLogs({ resumeActive = false } = {}) {
  try {
    const res = await api("/mkread/api/v1/search/jobs");
    const jobs = res.jobs || [];
    renderImportLogs(jobs);
    if (resumeActive) {
      const active = jobs.find(j => j.status === "queued" || j.status === "fetching" || j.status === "packaging");
      if (active) {
        renderJobBox(active);
        pollJob(active.id);
      }
    }
  } catch {}
}

function pollJob(jobId) {
  clearInterval(activeJobTimer);
  activeJobTimer = setInterval(async () => {
    try {
      const res = await api(`/mkread/api/v1/search/jobs/${encodeURIComponent(jobId)}`);
      const job = res.job;
      renderJobBox(job);
      if (job.status === "done") {
        clearInterval(activeJobTimer);
        toast(`已自动导入书库：《${job.title}》`);
        await loadCatalog();
        await loadImportLogs();
      } else if (job.status === "failed") {
        clearInterval(activeJobTimer);
        toast(job.message || "导入失败", "bad");
        await loadImportLogs();
      }
    } catch {
      clearInterval(activeJobTimer);
    }
  }, 1500);
}

async function triggerNetImport(item) {
  try {
    const res = await api("/mkread/api/v1/search/import", {
      source: item.source,
      url: item.url,
      title: item.title,
      author: item.author || "",
    });
    renderJobBox(res.job);
    toast(`已开始后台抓取《${item.title}》`);
    pollJob(res.job.id);
    loadImportLogs();
  } catch (err) {
    toast(err.message, "bad");
  }
}

let activeDetailItem = null;

function closeDetailModal() {
  $("detail-modal").hidden = true;
  activeDetailItem = null;
}

$("detail-close-btn").addEventListener("click", closeDetailModal);
$("detail-cancel-btn").addEventListener("click", closeDetailModal);
$("detail-modal").addEventListener("click", ev => {
  if (ev.target === $("detail-modal")) closeDetailModal();
});
$("detail-import-btn").addEventListener("click", () => {
  if (!activeDetailItem) return;
  const target = activeDetailItem;
  closeDetailModal();
  triggerNetImport(target);
});

async function openBookDetail(item) {
  activeDetailItem = item;
  $("detail-modal").hidden = false;
  $("detail-title").textContent = item.title;
  $("detail-sub").textContent = `${item.sourceLabel || item.source}${item.author ? ` | 作者：${item.author}` : ""}`;
  $("detail-import-btn").disabled = true;
  const body = $("detail-body");
  body.replaceChildren(el("div", "正在向源站读取完结状态、书籍大小、目录章节与第一章试读…", "empty"));

  try {
    const res = await api("/mkread/api/v1/search/detail", {
      source: item.source,
      url: item.url,
      title: item.title,
      author: item.author || "",
    });
    const d = res.detail;
    if (!activeDetailItem || activeDetailItem.url !== item.url) return;
    $("detail-title").textContent = d.title || item.title;
    $("detail-sub").textContent = [d.sourceLabel, d.author ? `作者：${d.author}` : "", d.category, d.updatedAt ? `更新：${d.updatedAt}` : ""]
      .filter(Boolean).join(" | ");
    body.replaceChildren();

    const v = el("div", d.completenessNote || "已读取书籍信息", `verdict ${d.completenessLevel || "ongoing"}`);
    body.append(v);

    if (d.existingRevision > 0) {
      body.append(el("div", `书库中已存在该书（当前 r${d.existingRevision} | ${d.existingChapters} 章），再次导入将自动升级保留进度。`, "verdict ongoing"));
    }

    const grid = el("div", "", "detail-grid");
    const kvs = [
      ["书籍大小", d.sizeLabel || (d.sizeBytes ? fmtSize(d.sizeBytes) : "未知")],
      ["状态", d.status || "未知"],
      ["可导入章数", d.chapterCount ? `${d.importableChapters} / ${d.chapterCount} 章` : "整本 TXT 自动分章"],
      ["约计字数", d.wordCount ? fmtChars(d.wordCount) : "未知"],
    ];
    for (const [k, val] of kvs) {
      const kv = el("div", "", "detail-kv");
      kv.append(el("span", k), el("strong", val));
      grid.append(kv);
    }
    body.append(grid);

    if (d.firstChapter || d.latestChapter) {
      const chBox = el("div", "", "detail-box");
      const lines = [];
      if (d.firstChapter) lines.push(`首章：${d.firstChapter}`);
      if (d.latestChapter) lines.push(`末章：${d.latestChapter}`);
      if (d.previewHead && d.previewHead.length) {
        lines.push("", "目录开头：" + d.previewHead.join(" / "));
      }
      if (d.previewTail && d.previewTail.length) {
        lines.push("目录结尾：" + d.previewTail.join(" / "));
      }
      chBox.textContent = lines.join("\n");
      body.append(chBox);
    }

    if (d.description) {
      body.append(el("div", `简介：\n${d.description}`, "detail-box"));
    }
    if (d.sampleText) {
      body.append(el("div", `第一章试读：\n${d.sampleText}…`, "detail-box"));
    }
    $("detail-import-btn").disabled = false;
  } catch (err) {
    body.replaceChildren(el("div", `读取详情失败：${err.message}`, "verdict partial"));
    $("detail-import-btn").disabled = false;
  }
}

function renderNetResults(results, query) {
  const host = $("net-results");
  host.replaceChildren();
  if (!results.length) {
    host.append(el("div", `未在全网书源中找到《${query}》相关小说，可以缩短关键词或换个书名重试。`, "empty"));
    return;
  }
  for (const item of results) {
    const row = el("article", "", "book-row clickable");
    row.addEventListener("click", () => openBookDetail(item));
    const info = el("div", "", "book-info");
    const tr = el("div", "", "book-title-row");
    tr.append(
      el("span", item.title, "book-title"),
      el("span", item.sourceLabel || item.source, "pill"),
    );
    if (item.author) tr.append(el("span", `作者：${item.author}`, "muted"));
    info.append(tr);
    if (item.extra) info.append(el("div", item.extra, "muted mono"));
    if (item.description) info.append(el("div", item.description, "muted"));

    const acts = el("div", "", "book-acts");
    const detailBtn = el("button", "查看详情", "btn sm");
    detailBtn.type = "button";
    detailBtn.addEventListener("click", ev => {
      ev.stopPropagation();
      openBookDetail(item);
    });
    const btn = el("button", "导入书库", "btn sm primary");
    btn.type = "button";
    btn.addEventListener("click", ev => {
      ev.stopPropagation();
      triggerNetImport(item);
    });
    acts.append(detailBtn, btn);
    row.append(info, acts);
    host.append(row);
  }
}

$("net-search-form").addEventListener("submit", async ev => {
  ev.preventDefault();
  const q = $("net-query-input").value.trim();
  if (!q) return;
  $("net-search-btn").disabled = true;
  $("net-search-status").textContent = `正在全网搜索《${q}》…`;
  $("net-results").replaceChildren();
  try {
    const res = await api("/mkread/api/v1/search", {
      query: q,
      sources: selectedSourceId ? [selectedSourceId] : [],
      autoImport: $("net-auto-import").checked,
    });
    const hits = res.results || [];
    const statText = (res.sourceStats || [])
      .map(s => `${s.label}:${s.ok ? s.count : "超时"}`)
      .join(" | ");
    $("net-search-status").textContent = hits.length
      ? `找到 ${hits.length} 条结果（${statText}）`
      : `未找到《${q}》（${statText}）`;
    renderNetResults(hits, q);
    if (res.autoJob) {
      renderJobBox(res.autoJob);
      toast(`已自动匹配并开始导入《${res.autoJob.title}》`);
      pollJob(res.autoJob.id);
      loadImportLogs();
    } else if (!hits.length) {
      toast(`全网未找到《${q}》`, "bad");
    }
  } catch (err) {
    $("net-search-status").textContent = err.message;
    toast(err.message, "bad");
  } finally {
    $("net-search-btn").disabled = false;
  }
});

$("net-log-refresh-btn").addEventListener("click", () => loadImportLogs());
$("net-log-clear-btn").addEventListener("click", async () => {
  try {
    const res = await api("/mkread/api/v1/search/jobs/clear", {});
    toast(`已清理 ${res.removed || 0} 条已结束日志`);
    await loadImportLogs();
  } catch (err) {
    toast(err.message, "bad");
  }
});

$("search-input").addEventListener("input", renderBooks);
$("refresh-btn").addEventListener("click", () => {
  loadCatalog();
  loadImportLogs();
});
$("logout-btn").addEventListener("click", async () => {
  if (authToken && authToken.startsWith("mkp_")) {
    try { await fetch("/mkread/api/v1/auth/logout", { method: "POST", headers: { Authorization: `Bearer ${authToken}` } }); } catch {}
  }
  saveToken("");
  $("app-view").hidden = true;
  $("login-view").hidden = false;
});

(function boot() {
  const st = readToken();
  if (st.token) {
    authToken = st.token;
    authMode = st.mode;
    $("app-view").hidden = false;
    $("logout-btn").hidden = st.mode !== "personal";
    loadCatalog();
    loadNetSources();
    loadImportLogs({ resumeActive: true });
  } else {
    $("login-view").hidden = false;
  }
})();
