package com.mkread.app.cloud;

import android.content.Context;
import android.content.SharedPreferences;
import android.os.Build;
import android.os.Handler;
import android.os.Looper;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.FileOutputStream;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.HttpURLConnection;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.net.Proxy;
import java.net.ServerSocket;
import java.net.Socket;
import java.net.URL;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.ScheduledFuture;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;

/**
 * In-app smart Xray proxy accelerator for MKread Android:
 * - Zero proxy credentials hardcoded in APK (fetches authenticated pool from Sub2API Proxy Hub).
 * - 0ms local TCP forwarding switchboard in front of per-node Xray loopback ports.
 * - Fastest / priority selection, unstable auto-failover, and hysteresis-guarded auto-recovery.
 * - Live telemetry reporting back to Sub2API Proxy Management Platform.
 */
public class ProxyAccelManager {
    public interface TokenSupplier {
        String getToken();
    }

    public interface StatusListener {
        void onAccelStatusChanged(String statusJson);
    }

    private static final String PREF_NAME = "mkread_proxy_accel";
    private static final String PREF_ENABLED = "accel_enabled";
    private static final String PREF_CACHED_CFG = "accel_cached_cfg";
    private static final String SERVER_ORIGIN = "https://194834.xyz";
    private static final String PROBE_URL = SERVER_ORIGIN + "/vocab/health";

    private static class NodeSlot {
        String id;
        int priority;
        String label;
        String sourceName;
        String protocol;
        JSONObject outbound;
        int localPort;
        volatile boolean ok = false;
        volatile double rttMs = -1;
        volatile int goodStreak = 0;
        volatile int badStreak = 0;
    }

    private final Context context;
    private final String appId;
    private final SharedPreferences prefs;
    private final TokenSupplier tokenSupplier;
    private final CopyOnWriteArrayList<StatusListener> listeners = new CopyOnWriteArrayList<>();
    private final Handler mainHandler = new Handler(Looper.getMainLooper());

    private final CopyOnWriteArrayList<NodeSlot> slots = new CopyOnWriteArrayList<>();
    private final AtomicBoolean running = new AtomicBoolean(false);
    private final AtomicBoolean foreground = new AtomicBoolean(true);
    private final AtomicBoolean probeBusy = new AtomicBoolean(false);

    private final ExecutorService ioPool = Executors.newCachedThreadPool();
    private final ScheduledExecutorService scheduler = Executors.newSingleThreadScheduledExecutor();
    private ScheduledFuture<?> probeTask;

    private Process xrayProc;
    private ServerSocket routerServer;
    private volatile int routerPort = 0;
    private volatile int directPort = 0;
    private volatile int currentTargetPort = 0;
    private volatile NodeSlot activeSlot = null;

    // Policy defaults (overridden by server config)
    private volatile String strategy = "fastest";
    private volatile int probeIntervalSec = 25;
    private volatile int failThreshold = 2;
    private volatile int unstableRttMs = 1800;
    private volatile int recoverStreak = 2;
    private volatile int recoverMarginMs = 80;

    private volatile int failoverCount = 0;
    private volatile String lastSwitchReason = "";
    private volatile String lastError = "";
    private volatile String configVersion = "";
    private volatile long lastTelemetryAt = 0;

    public ProxyAccelManager(Context ctx, String appId, TokenSupplier tokenSupplier) {
        this.context = ctx.getApplicationContext();
        this.appId = appId;
        this.prefs = this.context.getSharedPreferences(PREF_NAME, Context.MODE_PRIVATE);
        this.tokenSupplier = tokenSupplier;
    }

    public void addListener(StatusListener listener) {
        if (listener != null) {
            listeners.addIfAbsent(listener);
            listener.onAccelStatusChanged(getStatusJson());
        }
    }

    public void removeListener(StatusListener listener) {
        if (listener != null) listeners.remove(listener);
    }

    public boolean isEnabled() {
        return prefs.getBoolean(PREF_ENABLED, false);
    }

    public boolean isActiveRunning() {
        return running.get() && routerPort > 0;
    }

    public Proxy getJavaProxy() {
        if (running.get() && routerPort > 0) {
            return new Proxy(Proxy.Type.HTTP, new InetSocketAddress("127.0.0.1", routerPort));
        }
        return Proxy.NO_PROXY;
    }

    public void setForeground(boolean fg) {
        foreground.set(fg);
        if (fg && running.get()) {
            triggerProbeNow(false);
        }
    }

    public void autoStartIfEnabled() {
        if (isEnabled()) {
            setEnabled(true);
        }
    }

    public void setEnabled(final boolean enable) {
        prefs.edit().putBoolean(PREF_ENABLED, enable).apply();
        if (!enable) {
            ioPool.execute(() -> {
                stopInternal();
                notifyUi();
                sendTelemetry(true);
            });
            return;
        }
        ioPool.execute(() -> {
            lastError = "";
            notifyUi();
            boolean ok = startInternal(true);
            if (!ok) {
                notifyUi();
            }
        });
    }

    public void refreshPoolAndProbe() {
        ioPool.execute(() -> {
            if (!running.get()) {
                if (isEnabled()) startInternal(true);
                else {
                    fetchServerConfig(false);
                    notifyUi();
                }
                return;
            }
            String oldVer = configVersion;
            boolean fetched = fetchServerConfig(true);
            if (fetched && !configVersion.equals(oldVer)) {
                startInternal(false);
            } else {
                runProbeCycle(true);
            }
        });
    }

    public void shutdown() {
        stopInternal();
        try { scheduler.shutdownNow(); } catch (Exception ignored) {}
        try { ioPool.shutdownNow(); } catch (Exception ignored) {}
    }

    private synchronized boolean startInternal(boolean fetchRemote) {
        File xrayBin = new File(context.getApplicationInfo().nativeLibraryDir, "libxray.so");
        if (!xrayBin.isFile()) {
            lastError = "当前设备架构未内置加速核心（需 arm64 手机）";
            return false;
        }
        if (fetchRemote) {
            fetchServerConfig(false);
        }
        String rawCfg = prefs.getString(PREF_CACHED_CFG, "");
        if (rawCfg == null || rawCfg.trim().isEmpty()) {
            if (!fetchServerConfig(false)) {
                lastError = "请先登录 Sub2API 个人账号，并在代理分发平台确认已配置加速池";
                return false;
            }
            rawCfg = prefs.getString(PREF_CACHED_CFG, "");
        }
        try {
            stopXrayOnly();
            parseAndPrepareSlots(rawCfg);
            if (slots.isEmpty()) {
                lastError = "加速池暂无可用节点，请在代理平台添加";
                return false;
            }
            startRouterIfNeeded();
            launchXray(xrayBin);
            running.set(true);
            activeSlot = slots.get(0);
            currentTargetPort = activeSlot.localPort;
            notifyUi();
            runProbeCycle(true);
            schedulePeriodicProbe();
            return true;
        } catch (Exception ex) {
            lastError = "启动加速失败：" + (ex.getMessage() != null ? ex.getMessage() : "未知错误");
            stopInternal();
            return false;
        }
    }

    private synchronized void stopInternal() {
        running.set(false);
        if (probeTask != null) {
            probeTask.cancel(false);
            probeTask = null;
        }
        stopXrayOnly();
        if (routerServer != null) {
            try { routerServer.close(); } catch (Exception ignored) {}
            routerServer = null;
        }
        routerPort = 0;
        currentTargetPort = 0;
        activeSlot = null;
    }

    private void stopXrayOnly() {
        if (xrayProc != null) {
            try { xrayProc.destroy(); } catch (Exception ignored) {}
            try { xrayProc.destroyForcibly(); } catch (Exception ignored) {}
            xrayProc = null;
        }
    }

    private String readAuthToken() {
        try {
            String tok = tokenSupplier != null ? tokenSupplier.getToken() : null;
            return tok != null ? tok.trim() : "";
        } catch (Exception ignored) {
            return "";
        }
    }

    private boolean fetchServerConfig(boolean useActiveProxy) {
        String tok = readAuthToken();
        if (tok.isEmpty()) return false;
        HttpURLConnection conn = null;
        try {
            URL u = new URL(SERVER_ORIGIN + "/aliyun-tools/api/proxy/app-accel/config?app=" + appId);
            Proxy p = useActiveProxy ? getJavaProxy() : Proxy.NO_PROXY;
            conn = (HttpURLConnection) u.openConnection(p);
            conn.setConnectTimeout(10000);
            conn.setReadTimeout(12000);
            conn.setRequestProperty("Accept", "application/json");
            conn.setRequestProperty("Authorization", "Bearer " + tok);
            if (conn.getResponseCode() != 200) return false;
            String body = readStreamUtf8(conn.getInputStream());
            JSONObject obj = new JSONObject(body);
            if (!obj.optBoolean("ok", false)) return false;
            JSONArray nodes = obj.optJSONArray("nodes");
            if (nodes == null || nodes.length() == 0) return false;
            prefs.edit().putString(PREF_CACHED_CFG, body).apply();
            configVersion = obj.optString("config_version", "");
            return true;
        } catch (Exception ignored) {
            return false;
        } finally {
            if (conn != null) conn.disconnect();
        }
    }

    private int allocateFreePort() throws Exception {
        try (ServerSocket ss = new ServerSocket(0, 1, InetAddress.getByName("127.0.0.1"))) {
            return ss.getLocalPort();
        }
    }

    private void parseAndPrepareSlots(String rawJson) throws Exception {
        JSONObject obj = new JSONObject(rawJson);
        configVersion = obj.optString("config_version", "");
        JSONObject pol = obj.optJSONObject("policy");
        if (pol != null) {
            String st = pol.optString("strategy", "fastest");
            strategy = "priority".equals(st) ? "priority" : "fastest";
            probeIntervalSec = Math.max(15, Math.min(180, pol.optInt("probe_interval_sec", 25)));
            failThreshold = Math.max(1, Math.min(5, pol.optInt("fail_threshold", 2)));
            unstableRttMs = Math.max(500, Math.min(8000, pol.optInt("unstable_rtt_ms", 1800)));
            recoverStreak = Math.max(1, Math.min(5, pol.optInt("recover_streak", 2)));
            recoverMarginMs = Math.max(20, Math.min(500, pol.optInt("recover_margin_ms", 80)));
        }
        JSONArray arr = obj.optJSONArray("nodes");
        List<NodeSlot> next = new ArrayList<>();
        if (arr != null) {
            int max = Math.min(10, arr.length());
            for (int i = 0; i < max; i++) {
                JSONObject item = arr.optJSONObject(i);
                if (item == null) continue;
                JSONObject ob = item.optJSONObject("outbound");
                if (ob == null) continue;
                NodeSlot ns = new NodeSlot();
                ns.id = item.optString("id", "n" + i);
                ns.priority = item.optInt("priority", i + 1);
                ns.label = item.optString("label", "节点" + (i + 1));
                ns.sourceName = item.optString("source_name", "");
                ns.protocol = item.optString("protocol", "");
                ns.outbound = new JSONObject(ob.toString());
                ns.localPort = allocateFreePort();
                next.add(ns);
            }
        }
        directPort = allocateFreePort();
        slots.clear();
        slots.addAll(next);
    }

    private void launchXray(File xrayBin) throws Exception {
        JSONArray inbounds = new JSONArray();
        JSONArray outbounds = new JSONArray();
        JSONArray rules = new JSONArray();

        JSONObject directIn = new JSONObject();
        directIn.put("tag", "in-direct");
        directIn.put("listen", "127.0.0.1");
        directIn.put("port", directPort);
        directIn.put("protocol", "http");
        directIn.put("settings", new JSONObject());
        inbounds.put(directIn);

        JSONObject directOut = new JSONObject();
        directOut.put("tag", "out-direct");
        directOut.put("protocol", "freedom");
        directOut.put("settings", new JSONObject());
        outbounds.put(directOut);

        JSONObject directRule = new JSONObject();
        directRule.put("type", "field");
        directRule.put("inboundTag", new JSONArray().put("in-direct"));
        directRule.put("outboundTag", "out-direct");
        rules.put(directRule);

        for (int i = 0; i < slots.size(); i++) {
            NodeSlot ns = slots.get(i);
            String inTag = "in-" + i;
            String outTag = "out-" + i;

            JSONObject inb = new JSONObject();
            inb.put("tag", inTag);
            inb.put("listen", "127.0.0.1");
            inb.put("port", ns.localPort);
            inb.put("protocol", "http");
            inb.put("settings", new JSONObject());
            inbounds.put(inb);

            JSONObject ob = new JSONObject(ns.outbound.toString());
            ob.put("tag", outTag);
            outbounds.put(ob);

            JSONObject rule = new JSONObject();
            rule.put("type", "field");
            rule.put("inboundTag", new JSONArray().put(inTag));
            rule.put("outboundTag", outTag);
            rules.put(rule);
        }

        JSONObject root = new JSONObject();
        root.put("log", new JSONObject().put("loglevel", "none"));
        root.put("inbounds", inbounds);
        root.put("outbounds", outbounds);
        root.put("routing", new JSONObject().put("domainStrategy", "AsIs").put("rules", rules));

        File cfgFile = new File(context.getCacheDir(), "xray-accel-" + appId + ".json");
        try (FileOutputStream fos = new FileOutputStream(cfgFile)) {
            fos.write(root.toString().getBytes(StandardCharsets.UTF_8));
        }

        ProcessBuilder pb = new ProcessBuilder(xrayBin.getAbsolutePath(), "run", "-c", cfgFile.getAbsolutePath());
        pb.redirectErrorStream(true);
        xrayProc = pb.start();
        final Process pRef = xrayProc;
        ioPool.execute(() -> {
            try (InputStream is = pRef.getInputStream()) {
                byte[] buf = new byte[1024];
                while (is.read(buf) != -1) { /* discard */ }
            } catch (Exception ignored) {
            }
        });
        Thread.sleep(550);
    }

    private void startRouterIfNeeded() throws Exception {
        if (routerServer != null && !routerServer.isClosed() && routerPort > 0) return;
        routerServer = new ServerSocket(0, 64, InetAddress.getByName("127.0.0.1"));
        routerPort = routerServer.getLocalPort();
        final ServerSocket ss = routerServer;
        ioPool.execute(() -> {
            while (!ss.isClosed()) {
                try {
                    final Socket client = ss.accept();
                    ioPool.execute(() -> handleForwardSocket(client));
                } catch (Exception e) {
                    if (ss.isClosed()) break;
                }
            }
        });
    }

    private void handleForwardSocket(final Socket client) {
        int target = currentTargetPort > 0 ? currentTargetPort : directPort;
        Socket upstream = null;
        try {
            client.setTcpNoDelay(true);
            upstream = new Socket();
            upstream.connect(new InetSocketAddress("127.0.0.1", target), 3000);
            upstream.setTcpNoDelay(true);
            final Socket upRef = upstream;
            Future<?> f1 = ioPool.submit(() -> pipe(client, upRef));
            pipe(upRef, client);
            try { f1.get(1, TimeUnit.SECONDS); } catch (Exception ignored) {}
        } catch (Exception ex) {
            if (running.get() && target != directPort) {
                triggerProbeNow(false);
            }
        } finally {
            closeQuiet(client);
            closeQuiet(upstream);
        }
    }

    private static void pipe(Socket inSock, Socket outSock) {
        try {
            InputStream in = inSock.getInputStream();
            OutputStream out = outSock.getOutputStream();
            byte[] buf = new byte[16384];
            int n;
            while ((n = in.read(buf)) > 0) {
                out.write(buf, 0, n);
                out.flush();
            }
            try { outSock.shutdownOutput(); } catch (Exception ignored) {}
        } catch (Exception ignored) {
        }
    }

    private static void closeQuiet(Socket s) {
        if (s != null) {
            try { s.close(); } catch (Exception ignored) {}
        }
    }

    private void schedulePeriodicProbe() {
        if (probeTask != null) probeTask.cancel(false);
        probeTask = scheduler.scheduleWithFixedDelay(() -> {
            if (!running.get() || !foreground.get()) return;
            runProbeCycle(false);
        }, probeIntervalSec, probeIntervalSec, TimeUnit.SECONDS);
    }

    public void triggerProbeNow(final boolean forceTelemetry) {
        ioPool.execute(() -> runProbeCycle(forceTelemetry));
    }

    private void runProbeCycle(boolean forceTelemetry) {
        if (!running.get() || slots.isEmpty()) return;
        if (!probeBusy.compareAndSet(false, true)) return;
        try {
            List<Future<?>> futs = new ArrayList<>();
            for (final NodeSlot ns : slots) {
                futs.add(ioPool.submit(() -> probeSingleSlot(ns)));
            }
            for (Future<?> f : futs) {
                try { f.get(6, TimeUnit.SECONDS); } catch (Exception ignored) {}
            }

            NodeSlot best = chooseBestSlot();
            NodeSlot prev = activeSlot;
            boolean switched = false;

            if (best == null) {
                if (currentTargetPort != directPort) {
                    currentTargetPort = directPort;
                    activeSlot = null;
                    failoverCount++;
                    lastSwitchReason = "代理池暂不可用，临时回退手机直连（恢复后自动切回）";
                    switched = true;
                }
            } else if (prev == null) {
                activeSlot = best;
                currentTargetPort = best.localPort;
                lastSwitchReason = "已优选连接 " + best.label + " (" + Math.round(best.rttMs) + "ms)";
                switched = true;
            } else if (prev != best) {
                boolean prevBad = !prev.ok || prev.rttMs > unstableRttMs;
                boolean needFailover = (!prev.ok) || (prevBad && prev.badStreak >= failThreshold);
                boolean highQualityRecovered = false;
                if (!needFailover && best.goodStreak >= recoverStreak) {
                    if ("priority".equals(strategy)) {
                        highQualityRecovered = best.priority < prev.priority;
                    } else {
                        highQualityRecovered = (best.rttMs + recoverMarginMs) < prev.rttMs;
                    }
                }
                if (needFailover) {
                    activeSlot = best;
                    currentTargetPort = best.localPort;
                    failoverCount++;
                    lastSwitchReason = prev.label + " 不稳定，已自动切换至 " + best.label + " (" + Math.round(best.rttMs) + "ms)";
                    switched = true;
                } else if (highQualityRecovered) {
                    activeSlot = best;
                    currentTargetPort = best.localPort;
                    lastSwitchReason = "高质量节点 " + best.label + " 已恢复稳定 (" + Math.round(best.rttMs) + "ms)，自动切回";
                    switched = true;
                }
            }

            notifyUi();
            long now = System.currentTimeMillis();
            if (switched || forceTelemetry || (now - lastTelemetryAt >= 60_000L)) {
                sendTelemetry(false);
            }
        } finally {
            probeBusy.set(false);
        }
    }

    private void probeSingleSlot(NodeSlot ns) {
        HttpURLConnection conn = null;
        long t0 = System.nanoTime();
        try {
            Proxy p = new Proxy(Proxy.Type.HTTP, new InetSocketAddress("127.0.0.1", ns.localPort));
            conn = (HttpURLConnection) new URL(PROBE_URL).openConnection(p);
            conn.setConnectTimeout(4500);
            conn.setReadTimeout(4500);
            conn.setRequestProperty("User-Agent", "MK-AccelProbe/1.0");
            int code = conn.getResponseCode();
            if (code >= 200 && code < 400) {
                double ms = (System.nanoTime() - t0) / 1_000_000.0;
                ns.rttMs = ms;
                ns.ok = true;
                if (ms <= unstableRttMs) {
                    ns.goodStreak = Math.min(10, ns.goodStreak + 1);
                    ns.badStreak = 0;
                } else {
                    ns.badStreak = Math.min(10, ns.badStreak + 1);
                    ns.goodStreak = 0;
                }
                return;
            }
        } catch (Exception ignored) {
        } finally {
            if (conn != null) conn.disconnect();
        }
        ns.ok = false;
        ns.rttMs = -1;
        ns.goodStreak = 0;
        ns.badStreak = Math.min(10, ns.badStreak + 1);
    }

    private NodeSlot chooseBestSlot() {
        NodeSlot best = null;
        for (NodeSlot ns : slots) {
            if (!ns.ok || ns.rttMs <= 0) continue;
            if (best == null) {
                best = ns;
                continue;
            }
            if ("priority".equals(strategy)) {
                boolean nsHealthy = ns.rttMs <= unstableRttMs;
                boolean bestHealthy = best.rttMs <= unstableRttMs;
                if (nsHealthy && !bestHealthy) best = ns;
                else if (nsHealthy == bestHealthy && ns.priority < best.priority) best = ns;
            } else {
                if (ns.rttMs < best.rttMs) best = ns;
            }
        }
        return best;
    }

    private void sendTelemetry(boolean forceDirect) {
        String tok = readAuthToken();
        if (tok.isEmpty()) return;
        HttpURLConnection conn = null;
        try {
            JSONObject body = new JSONObject();
            body.put("app_id", appId);
            String dev = ((Build.MANUFACTURER != null ? Build.MANUFACTURER : "") + " " + (Build.MODEL != null ? Build.MODEL : "")).trim();
            body.put("device_name", dev.isEmpty() ? "Android" : dev);
            body.put("platform", "android");
            body.put("accel_enabled", running.get());
            NodeSlot cur = activeSlot;
            body.put("active_node_id", cur != null ? cur.id : "");
            body.put("active_node_label", cur != null ? cur.label : (running.get() ? "直连兜底" : ""));
            body.put("active_source_name", cur != null ? cur.sourceName : "");
            if (cur != null && cur.ok && cur.rttMs > 0) body.put("active_rtt_ms", Math.round(cur.rttMs));
            body.put("failover_count", failoverCount);
            body.put("last_switch_reason", lastSwitchReason);
            JSONArray cands = new JSONArray();
            for (NodeSlot ns : slots) {
                JSONObject c = new JSONObject();
                c.put("id", ns.id);
                c.put("label", ns.label);
                c.put("source_name", ns.sourceName);
                c.put("ok", ns.ok);
                if (ns.ok && ns.rttMs > 0) c.put("rtt_ms", Math.round(ns.rttMs));
                cands.put(c);
            }
            body.put("candidates", cands);

            byte[] bytes = body.toString().getBytes(StandardCharsets.UTF_8);
            Proxy p = (!forceDirect && running.get()) ? getJavaProxy() : Proxy.NO_PROXY;
            conn = (HttpURLConnection) new URL(SERVER_ORIGIN + "/aliyun-tools/api/proxy/app-accel/telemetry").openConnection(p);
            conn.setRequestMethod("POST");
            conn.setDoOutput(true);
            conn.setConnectTimeout(8000);
            conn.setReadTimeout(8000);
            conn.setRequestProperty("Content-Type", "application/json; charset=utf-8");
            conn.setRequestProperty("Authorization", "Bearer " + tok);
            try (OutputStream os = conn.getOutputStream()) {
                os.write(bytes);
            }
            conn.getResponseCode();
            lastTelemetryAt = System.currentTimeMillis();
        } catch (Exception ignored) {
        } finally {
            if (conn != null) conn.disconnect();
        }
    }

    public String getStatusJson() {
        try {
            JSONObject o = new JSONObject();
            o.put("supported", new File(context.getApplicationInfo().nativeLibraryDir, "libxray.so").isFile());
            o.put("enabled", isEnabled());
            o.put("running", running.get());
            o.put("strategy", strategy);
            NodeSlot cur = activeSlot;
            o.put("active_id", cur != null ? cur.id : "");
            o.put("active_label", cur != null ? cur.label : (running.get() ? "直连兜底" : ""));
            o.put("active_source", cur != null ? cur.sourceName : "");
            o.put("active_rtt_ms", (cur != null && cur.ok && cur.rttMs > 0) ? Math.round(cur.rttMs) : -1);
            o.put("failover_count", failoverCount);
            o.put("last_switch_reason", lastSwitchReason);
            o.put("error", lastError);
            JSONArray arr = new JSONArray();
            for (NodeSlot ns : slots) {
                JSONObject c = new JSONObject();
                c.put("id", ns.id);
                c.put("label", ns.label);
                c.put("source_name", ns.sourceName);
                c.put("ok", ns.ok);
                c.put("rtt_ms", (ns.ok && ns.rttMs > 0) ? Math.round(ns.rttMs) : -1);
                arr.put(c);
            }
            o.put("candidates", arr);
            return o.toString();
        } catch (Exception e) {
            return "{}";
        }
    }

    private void notifyUi() {
        if (listeners.isEmpty()) return;
        final String snap = getStatusJson();
        mainHandler.post(() -> {
            for (StatusListener l : listeners) {
                try { l.onAccelStatusChanged(snap); } catch (Exception ignored) {}
            }
        });
    }

    private static String readStreamUtf8(InputStream is) throws Exception {
        ByteArrayOutputStream bos = new ByteArrayOutputStream();
        byte[] buf = new byte[8192];
        int n;
        while ((n = is.read(buf)) > 0) bos.write(buf, 0, n);
        return new String(bos.toByteArray(), StandardCharsets.UTF_8);
    }
}
