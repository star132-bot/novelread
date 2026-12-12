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

$("search-input").addEventListener("input", renderBooks);
$("refresh-btn").addEventListener("click", loadCatalog);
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
  } else {
    $("login-view").hidden = false;
  }
})();
