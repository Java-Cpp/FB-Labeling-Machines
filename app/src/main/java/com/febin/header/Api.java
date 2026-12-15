package com.febin.header;

import android.content.Context;
import android.content.SharedPreferences;

import org.json.JSONObject;

import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import java.nio.charset.StandardCharsets;

/**
 * 与后端（ruoyi-header 的 {@code /app/**}）通信的最小客户端。
 *
 * <p>地址固定为公网隧道 {@link #BASE}（cpolar → 本机 8080），界面上不再提供修改入口：
 * 现场设备不需要"配服务器"，装好就该能连。换环境只改这一行常量。</p>
 *
 * 后端统一返回 {@code {code, msg, data}}，鉴权头是 <b>X-App-Token</b>
 * （不是 Authorization，避免和 RuoYi 自己的 JWT 过滤器打架）：
 *  - POST /app/auth/login     {username,password,clientId} → data.token / data.user
 *  - GET  /app/auth/ping      令牌自检
 *  - GET  /app/sync/meta      可同步的表结构
 *  - POST /app/sync/push      上行推送 {clientId, ops:[{entity,op,data}]}
 *  - GET  /app/device/summary 设备汇总
 */
final class Api {

    /**
     * 公网隧道兜底地址（cpolar 免费版：**每次重启 cpolar 域名都会变**）。
     *
     * 实测（r77 节点）：下行 136 KB/s、上行 132 KB/s，2.5MB 照片约 18 秒；
     * 但不同节点差别极大（r8 节点只有 12 KB/s，256KB 就超时）—— 传大文件仍应走局域网。
     *
     * V15.1：更新为当前分配到的域名。换域名后不必重新打包，
     * 首页 →「更多功能 · 设后端地址」填新地址即可。
     */
    static final String BASE_TUNNEL = "https://3de9d550.r77.cpolar.top";

    /**
     * 候选后端地址，按顺序探测，第一个通的会被记住。
     *
     * 10.0.2.2 是 Android 模拟器访问宿主机 127.0.0.1 的固定别名（全速）；
     * 真实 PDA 请把 PC 的局域网 IP 加进来（如 http://192.168.1.20:8080），
     * 上传照片 / 视频必须走局域网 —— 隧道只有 0.1MB/s 量级，只在没别的路时兜底。
     */
    private static final String[] CANDIDATES = {
            "http://10.0.2.2:8080",        // 模拟器 → 宿主机
            "http://192.168.0.122:8080",   // 真机调试：PC 局域网 IP（换电脑 / 换网段要改这里）
            BASE_TUNNEL                    // 公网隧道兜底（不要求与电脑同网）
    };

    private static final String K_BASE = "base_url";
    /** 地址是哪天填的（yyyy-MM-dd）。cpolar 隧道每天换域名，隔天必须重填（V15.28）。 */
    private static final String K_BASE_DATE = "base_date";

    private static final String PREF = "header_api_v1";
    private static final String K_TOKEN = "token";
    private static final String K_USER = "token_user";
    private static final String K_ROLE = "token_role";
    private static final String K_EXPIRE = "token_expire";

    private static final int CONNECT_MS = 8000;
    private static final int READ_MS = 15000;
    /** 上传包体连续这么久没有任何字节前进，就判定为隧道停滞并主动断开。 */
    private static final int STALL_MS = 45000;

    // ---------- 令牌 ----------

    private static SharedPreferences prefs(Context c) {
        return c.getSharedPreferences(PREF, Context.MODE_PRIVATE);
    }

    /**
     * 当前生效的后端地址（V15.28）。
     *
     * <p>只认「今天手动填过的那个地址」：没有、或者不是今天填的，一律返回空串 ——
     * 调用方拼出来的 URL 不合法就会失败，界面必须提示用户去登录页重填。
     * 这里不再自动探测候选地址，也不再回退到内置隧道：服务器域名每天失效，
     * 悄悄兜底会让人以为"没填也能用"，出问题时反而查不出原因。
     */
    static String base(Context c) {
        return savedBase(c);
    }

    /** 今天填过的地址；空串表示今天还没配（或昨天填的已过期）。 */
    static String savedBase(Context c) {
        String v = prefs(c).getString(K_BASE, "");
        if (v == null || v.isEmpty()) return "";
        String d = prefs(c).getString(K_BASE_DATE, "");
        String today = new java.text.SimpleDateFormat("yyyy-MM-dd", java.util.Locale.CHINA)
                .format(new java.util.Date());
        if (!today.equals(d)) return "";     // 隔天视为失效
        return v;
    }

    /** 上次填过的地址（可能是昨天/更早，只用于在登录页提示"已过期，请重填"）。 */
    static String staleBase(Context c) {
        String v = prefs(c).getString(K_BASE, "");
        return v == null ? "" : v;
    }

    /**
     * 依次探测候选地址（V15.28 起<b>不再自动调用</b>）：只在开发者手工排查时用，
     * 正常登录必须由人填地址。这里探测成功仍会写入 K_BASE，同时记当天日期。
     */
    static String detectBase(Context c) {
        for (String cand : CANDIDATES) {
            if (probe(c, cand)) {
                prefs(c).edit().putString(K_BASE, cand).apply();
                return cand;
            }
        }
        return BASE_TUNNEL;
    }

    /** 当前用的后端地址（自检页展示）。 */
    static String currentBase(Context c) {
        return base(c);
    }

    /** 手动指定后端地址（现场换网 / 换电脑时不用重新打包）。 */
    static void setBase(Context c, String url) {
        String u = normalize(url);
        if (u.isEmpty()) return;
        String old = prefs(c).getString(K_BASE, "");
        String today = new java.text.SimpleDateFormat("yyyy-MM-dd", java.util.Locale.CHINA)
                .format(new java.util.Date());
        prefs(c).edit().putString(K_BASE, u).putString(K_BASE_DATE, today).apply();
        // V15.10：换服务器就必须重新登录 —— 令牌是那台服务器签的，留着只会一直 401
        if (old != null && !old.isEmpty() && !old.equals(u)) {
            prefs(c).edit().remove(K_TOKEN).remove(K_USER).remove(K_ROLE).remove(K_EXPIRE).apply();
        }
    }

    /**
     * 规范化用户填的地址（V15.10）：
     * 没写协议就按主机形态补 —— 纯 IP / localhost / 局域网名走 http，域名（cpolar 隧道）走 https；
     * 去掉末尾斜杠与空白，免得拼出 {@code //app/auth/login}。
     */
    static String normalize(String url) {
        if (url == null) return "";
        String u = url.trim();
        if (u.isEmpty()) return "";
        if (!u.startsWith("http://") && !u.startsWith("https://")) {
            String host = u.split("/")[0].split(":")[0].toLowerCase();
            boolean local = host.matches("\\d{1,3}(\\.\\d{1,3}){3}")
                    || host.equals("localhost") || host.equals("10.0.2.2")
                    || host.endsWith(".local");
            u = (local ? "http://" : "https://") + u;
        }
        while (u.endsWith("/")) u = u.substring(0, u.length() - 1);
        return u;
    }



    /** 登录页「测一下」用：探测这个地址通不通（不改当前生效地址）。 */
    static boolean probeUrl(Context c, String url) {
        String u = normalize(url);
        return !u.isEmpty() && probe(c, u);
    }

    private static boolean probe(Context c, String cand) {
        HttpURLConnection conn = null;
        try {
            conn = (HttpURLConnection) new URL(cand + "/app/auth/ping").openConnection();
            conn.setConnectTimeout(2500);
            conn.setReadTimeout(2500);
            String tk = token(c);
            if (tk != null && !tk.isEmpty()) conn.setRequestProperty("X-App-Token", tk);
            int code = conn.getResponseCode();
            return code < 500;
        } catch (Exception e) {
            return false;
        } finally {
            if (conn != null) conn.disconnect();
        }
    }

    /** 地址失效（换网 / PC 换 IP）时调用：下次请求重新探测。 */
    static void forgetBase(Context c) {
        prefs(c).edit().remove(K_BASE).apply();
    }

    static String token(Context c) {
        return prefs(c).getString(K_TOKEN, "");
    }

    static String tokenUser(Context c) {
        return prefs(c).getString(K_USER, "");
    }

    static String tokenRole(Context c) {
        return prefs(c).getString(K_ROLE, "");
    }

    static long tokenExpire(Context c) {
        return prefs(c).getLong(K_EXPIRE, 0L);
    }

    static boolean hasToken(Context c) {
        String tk = token(c);
        return tk != null && !tk.isEmpty();
    }

    static void clearToken(Context c) {
        prefs(c).edit().remove(K_TOKEN).remove(K_USER).remove(K_ROLE)
                .remove(K_EXPIRE).apply();
    }

    /**
     * 本机设备标识：后端拿它更新 app_client.last_user_id。
     * 只取账号 id 前 8 位，控制在 12 字符以内 —— 后端 client_id 是短字符串，
     * 早先拼 "pda-机型-uuid"（50+ 字符）会让 INSERT 报数据异常（后端 500）。
     */
    static String clientId() {
        String id = Session.id();
        String tail = id != null && id.length() > 8 ? id.substring(0, 8) : (id == null ? "" : id);
        return "pda-" + tail;
    }

    // ---------- 结果 ----------

    /** 一次请求的结果：HTTP 状态、业务 code/msg、原始响应、耗时。 */
    /** 上传进度：已发字节 / 总字节 / 已耗时（毫秒）。用来在界面上显示"传了多少、多快"。 */
    /**
     * 上传控制器（V15.2）：让「取消上传」能从 UI 线程叫停后台那一笔。
     *
     * 原理：上传线程阻塞在写 socket 或等响应时，另一线程调 `cancel()` 直接
     * `disconnect()` 掉这条连接，阻塞点会立刻抛 IOException 醒来。
     * 注意：**已经写出去的数据可能已被服务器收下**，取消只保证本机不再等、不再补传。
     */
    static final class UploadControl {
        private volatile boolean cancelled = false;
        private volatile boolean sentAll = false;
        private volatile HttpURLConnection conn;

        void bind(HttpURLConnection c) {
            conn = c;
            if (c != null && cancelled) disconnect();
        }

        /** 数据字节是否已经全部写进连接（之后就在等服务器回执）。 */
        void markSentAll() { sentAll = true; }

        boolean cancelled() { return cancelled; }

        boolean sentAll() { return sentAll; }

        void cancel() {
            cancelled = true;
            disconnect();
        }

        private void disconnect() {
            HttpURLConnection c = conn;
            if (c == null) return;
            try { c.disconnect(); } catch (Exception ignored) {}
        }
    }

    interface UploadProgress {
        void onProgress(long sent, long total, long ms);

        /** 文件字节全部发给系统缓冲之后回调 —— 之后是在等服务器回执，慢通道上可能很久。 */
        default void onSent(long total, long ms) {}
    }

    static final class Result {
        public int http;
        public int code;
        public String msg = "";
        public String raw = "";
        public long ms;
        /** 连不上（DNS / 超时 / 隧道没开），不是后端返回的业务错误。 */
        public boolean netError;
        public String error = "";
        /** 上传成功后的服务端文件号（下载用）。 */
        public String fileId = "";
        /** 上传成功后的资源路径：后端落盘的绝对路径，存进数据库就是"资源路径"。 */
        public String resourcePath = "";
        /** IMAGE / VIDEO / FILE，后端按类型分目录。 */
        public String category = "";

        /** 这一笔是被「取消上传」叫停的，不是网络故障，界面上不该报错。 */
        public boolean cancelled;

        public boolean ok() {
            return !netError && code == 200;
        }

        /** data 字段的紧凑字符串，便于直接展示 / 落日志。 */
        public String dataText() {
            if (raw == null || raw.isEmpty()) return "";
            try {
                JSONObject o = new JSONObject(raw);
                if (!o.has("data") || o.isNull("data")) return "";
                Object d = o.get("data");
                return d instanceof String ? (String) d : d.toString();
            } catch (Exception e) {
                return raw;
            }
        }
    }

    // ---------- 接口 ----------

    /** 登录：成功后把 token / 用户 / 角色 / 到期时间落到本机，供后续请求用。 */
    static Result login(Context c, String username, String password, String clientId) {
        JSONObject body = new JSONObject();
        try {
            body.put("username", username == null ? "" : username.trim());
            body.put("password", password == null ? "" : password);
            body.put("clientId", clientId == null ? "" : clientId);
        } catch (Exception ignored) {}
        Result r = send(c, "POST", "/app/auth/login", body, false);
        if (r.ok()) {
            try {
                JSONObject data = new JSONObject(r.raw).optJSONObject("data");
                if (data != null) {
                    String tk = data.optString("token", "");
                    JSONObject u = data.optJSONObject("user");
                    prefs(c).edit()
                            .putString(K_TOKEN, tk)
                            .putString(K_USER, u == null ? "" : u.optString("name", ""))
                            .putString(K_ROLE, u == null ? "" : u.optString("role", ""))
                            .putLong(K_EXPIRE, data.optLong("expireAt", 0L))
                            .apply();
                }
            } catch (Exception ignored) {}
        }
        return r;
    }

    /**
     * 免口令登录：服务端只校验「账号存在且启用」。
     *
     * 现场 PDA 的演示口令统一是 123456，真正要确认的是"这个人在服务器上有账号"，
     * 所以口令那条路（/login）失败时用这条兜底，避免"本地能登、服务器不认"。
     */
    static Result verify(Context c, String username, String clientId) {
        JSONObject body = new JSONObject();
        try {
            body.put("username", username == null ? "" : username.trim());
            body.put("clientId", clientId == null ? "" : clientId);
        } catch (Exception ignored) {}
        Result r = send(c, "POST", "/app/auth/verify", body, false);
        if (r.ok()) {
            try {
                JSONObject data = new JSONObject(r.raw).optJSONObject("data");
                if (data != null) {
                    String tk = data.optString("token", "");
                    JSONObject u = data.optJSONObject("user");
                    prefs(c).edit()
                            .putString(K_TOKEN, tk)
                            .putString(K_USER, u == null ? "" : u.optString("name", ""))
                            .putString(K_ROLE, u == null ? "" : u.optString("role", ""))
                            .putLong(K_EXPIRE, data.optLong("expireAt", 0L))
                            .apply();
                }
            } catch (Exception ignored) {}
        }
        return r;
    }

    /** 令牌自检（等价于"看看我还算不算登录"）。 */
    static Result ping(Context c) {
        return send(c, "GET", "/app/auth/ping", null, true);
    }

    /**
     * 增量下行：服务端按 sync_change 的 seq 逐条返回变更行。
     *
     * data = { cursor, hasMore, count, changes:[{seq,entity,entityId,op,rev,row}] }，
     * row 为 null 表示这条已被删除。App 侧据此 upsert / 物理删除本地行。
     */
    static Result syncPull(Context c, long since, int limit, String clientId) {
        String path = "/app/sync/pull?since=" + since + "&limit=" + limit;
        if (clientId != null && !clientId.isEmpty()) {
            try {
                path += "&clientId=" + java.net.URLEncoder.encode(clientId, "UTF-8");
            } catch (Exception ignored) {}
        }
        return send(c, "GET", path, null, true);
    }

    /**
     * 上行推送：把本机待上传的变更送到服务器。
     *
     * data = [{opId, status: APPLIED/DUPLICATE/CONFLICT/FAILED, rev, message}]，
     * clientSeq 用本机 sync_queue.seq，服务端按 opId 幂等，重推不会写两行。
     */
    static Result syncPush(Context c, JSONObject body) {
        return send(c, "POST", "/app/sync/push", body, true);
    }

    static Result syncMeta(Context c) {
        return send(c, "GET", "/app/sync/meta", null, true);
    }

    static Result deviceSummary(Context c) {
        return send(c, "GET", "/app/device/summary", null, true);
    }

    static Result deviceLedger(Context c, String keyword) {
        String path = "/app/device/ledger";
        if (keyword != null && !keyword.trim().isEmpty()) {
            try {
                path += "?keyword=" + java.net.URLEncoder.encode(keyword.trim(), "UTF-8");
            } catch (Exception ignored) {}
        }
        return send(c, "GET", path, null, true);
    }

    /**
     * 上传一个文件（multipart/form-data，字段名 file）。
     *
     * 后端按 MIME / 扩展名分流到 resource\\photo、resource\\video、resource\\list，
     * 并在 data 里返回 resourcePath（绝对路径）与 fileId（下载用）。
     * 视频大，读超时放宽到 120s；断网 / 超时都会带 netError，调用方据此把草稿留在本地。
     */
    static Result upload(Context c, File file, String mime, String docType, String deviceId) {
        return upload(c, file, mime, docType, deviceId, null, null, null);
    }

    static Result upload(Context c, File file, String mime, String docType, String deviceId,
                         UploadProgress cb) {
        return upload(c, file, mime, docType, deviceId, cb, null, null);
    }

    /**
     * @param displayName 上传时用的文件名。本机存的是 UUID 名，直接传上去别的设备只看到一串
     *                    UUID；这里用归档时的原始名（非 ASCII 名换时间戳，避免 multipart 头乱码）。
     */
    static Result upload(Context c, File file, String mime, String docType, String deviceId,
                         UploadProgress cb, String displayName) {
        return upload(c, file, mime, docType, deviceId, cb, displayName, null);
    }

    /**
     * @param ctl 取消控制器；传 null 就是不可取消（后台同步里的自动补传用这个）。
     */
    static Result upload(Context c, File file, String mime, String docType, String deviceId,
                         UploadProgress cb, String displayName, UploadControl ctl) {
        Result r = new Result();
        long t0 = System.currentTimeMillis();
        if (file == null || !file.exists()) {
            r.netError = true;
            r.code = -1;
            r.msg = "本地文件不存在";
            r.error = "file not found";
            return r;
        }
        String boundary = "----fb" + System.currentTimeMillis();
        // 看门狗是否主动掐断了连接（要在 catch 里区分「网络停滞」和「普通断网」）
        final java.util.concurrent.atomic.AtomicBoolean stalled =
                new java.util.concurrent.atomic.AtomicBoolean(false);
        HttpURLConnection conn = null;
        try {
            conn = (HttpURLConnection) new URL(base(c) + "/app/file/upload").openConnection();
            conn.setRequestMethod("POST");
            conn.setDoOutput(true);
            conn.setConnectTimeout(CONNECT_MS);
            conn.setReadTimeout(120000);  // 包体发完后等后端入库/隧道回包，1Mbps 隧道下要留足
            conn.setRequestProperty("Content-Type", "multipart/form-data; boundary=" + boundary);
            if (ctl != null) ctl.bind(conn);   // 取消时从另一个线程 disconnect 这条连接
            String tk = token(c);
            if (tk != null && !tk.isEmpty()) conn.setRequestProperty("X-App-Token", tk);

            // 必须给固定长度：75KB 以上默认走 chunked，cpolar 隧道对 chunked POST 会一直不回包，
            // 表现就是「正在提交」卡住不结束。这里自己算长度，交给 HttpURLConnection 直发。
            String fileName = uploadName(file, displayName);
            String head = "--" + boundary + "\r\n"
                    + "Content-Disposition: form-data; name=\"docType\"\r\n\r\n"
                    + safe(docType) + "\r\n"
                    + "--" + boundary + "\r\n"
                    + "Content-Disposition: form-data; name=\"deviceId\"\r\n\r\n"
                    + safe(deviceId) + "\r\n"
                    + "--" + boundary + "\r\n"
                    + "Content-Disposition: form-data; name=\"file\"; filename=\"" + fileName + "\"\r\n"
                    + "Content-Type: " + (mime == null || mime.isEmpty()
                    ? "application/octet-stream" : mime) + "\r\n\r\n";
            String tail = "\r\n--" + boundary + "--\r\n";
            byte[] headBytes = head.getBytes(StandardCharsets.UTF_8);
            byte[] tailBytes = tail.getBytes(StandardCharsets.UTF_8);
            conn.setFixedLengthStreamingMode(headBytes.length + file.length() + tailBytes.length);

            // —— 停滞看门狗 ——
            // HttpURLConnection 只有读超时，没有写超时：隧道把上行掐住时 os.write 会一直阻塞，
            // 界面就永远停在「正在发送…」，调用方只能等 Draft 的 2 分钟锁过期。
            // 这里另起线程盯进度，连续 STALL_MS 没有新字节就 disconnect，让写操作抛异常快速失败。
            final HttpURLConnection connRef = conn;
            final java.util.concurrent.atomic.AtomicLong lastMove =
                    new java.util.concurrent.atomic.AtomicLong(System.currentTimeMillis());
            final java.util.concurrent.atomic.AtomicBoolean alive =
                    new java.util.concurrent.atomic.AtomicBoolean(true);
            Thread dog = new Thread(() -> {
                while (alive.get()) {
                    try {
                        Thread.sleep(1000);
                    } catch (InterruptedException e) {
                        return;
                    }
                    if (!alive.get()) return;
                    if (System.currentTimeMillis() - lastMove.get() > STALL_MS) {
                        stalled.set(true);
                        connRef.disconnect();
                        return;
                    }
                }
            }, "fb-upload-stall");
            dog.setDaemon(true);
            dog.start();


            long total = headBytes.length + file.length() + tailBytes.length;
            long sent = 0;
            try (OutputStream os = conn.getOutputStream()) {
                os.write(headBytes);
                sent += headBytes.length;
                try (InputStream in = new java.io.FileInputStream(file)) {
                    byte[] buf = new byte[16384];
                    int n;
                    while ((n = in.read(buf)) > 0) {
                        if (ctl != null && ctl.cancelled()) throw new java.io.IOException("cancelled");
                        os.write(buf, 0, n);
                        lastMove.set(System.currentTimeMillis());
                        sent += n;
                        if (cb != null) cb.onProgress(sent, total, System.currentTimeMillis() - t0);
                    }
                }
                os.write(tailBytes);
                os.flush();
                alive.set(false);   // 包体已发完，剩下的只是等回包，交给 readTimeout
                if (ctl != null) ctl.markSentAll();
                if (cb != null) cb.onSent(total, System.currentTimeMillis() - t0);
            }

            r.http = conn.getResponseCode();
            InputStream is = r.http >= 400 ? conn.getErrorStream() : conn.getInputStream();
            r.raw = readAll(is);
            r.ms = System.currentTimeMillis() - t0;
            try {
                JSONObject o = new JSONObject(r.raw);
                r.code = o.optInt("code", r.http);
                r.msg = o.optString("msg", "");
                JSONObject d = o.optJSONObject("data");
                if (d != null) {
                    r.fileId = d.optString("fileId", "");
                    r.resourcePath = d.optString("resourcePath", "");
                    r.category = d.optString("category", "");
                }
            } catch (Exception e) {
                r.code = r.http;
                r.msg = r.raw.isEmpty() ? "（空响应）" : "响应不是 JSON";
            }
        } catch (Exception e) {
            r.ms = System.currentTimeMillis() - t0;
            if (conn != null) conn.disconnect();
            if (ctl != null && ctl.cancelled()) {
                // 是我们自己掐的，不是网络故障：给调用方一个干净的「已取消」
                r.cancelled = true;
                r.code = -2;
                r.msg = "已取消";
                r.error = "";
                return r;
            }
            r.netError = true;
            r.code = -1;
            r.error = e.getClass().getSimpleName() + "：" + e.getMessage();
            r.msg = stalled.get()
                    ? "上传停滞已中断（网络太慢，请换网络或稍后重试）"
                    : "上传失败：连不上服务器";
        }
        return r;
    }

    /** 上传用的文件名：优先原始名；含中文等非 ASCII 时换成时间戳名，免得 multipart 头乱码。 */
    private static String uploadName(File f, String displayName) {
        String d = displayName == null ? "" : displayName.trim();
        boolean ascii = true;
        for (int i = 0; i < d.length(); i++) {
            if (d.charAt(i) > 126) { ascii = false; break; }
        }
        String name;
        if (d.isEmpty() || !ascii) {
            String ext = "";
            int dot = d.lastIndexOf('.');
            if (dot > 0 && d.length() - dot <= 6) ext = d.substring(dot);
            else if (f.getName().contains(".")) ext = f.getName().substring(f.getName().lastIndexOf('.'));
            name = "fb-" + new java.text.SimpleDateFormat("yyyyMMdd-HHmmss",
                    java.util.Locale.US).format(new java.util.Date()) + ext;
        } else {
            name = d;
        }
        return name.replace("\"", "_").replace("\\", "_");
    }

    /** 带着令牌把服务端文件下载到本地（相册 / 视频 / 文档预览用）。 */
    static boolean download(Context c, String fileId, File dest) {
        if (fileId == null || fileId.isEmpty()) return false;
        HttpURLConnection conn = null;
        try {
            conn = (HttpURLConnection) new URL(base(c) + "/app/file/" + fileId).openConnection();
            conn.setConnectTimeout(CONNECT_MS);
            conn.setReadTimeout(120000);
            String tk = token(c);
            if (tk != null && !tk.isEmpty()) conn.setRequestProperty("X-App-Token", tk);
            if (conn.getResponseCode() >= 400) return false;
            if (dest.getParentFile() != null && !dest.getParentFile().exists()) {
                dest.getParentFile().mkdirs();
            }
            try (InputStream in = conn.getInputStream();
                 OutputStream out = new java.io.FileOutputStream(dest)) {
                byte[] buf = new byte[16384];
                int n;
                while ((n = in.read(buf)) > 0) out.write(buf, 0, n);
            }
            return dest.length() > 0;
        } catch (Exception e) {
            return false;
        } finally {
            if (conn != null) conn.disconnect();
        }
    }

    // ---------- 底层 ----------

    static Result send(Context c, String method, String path, JSONObject body, boolean auth) {
        Result r = new Result();
        long t0 = System.currentTimeMillis();
        HttpURLConnection conn = null;
        try {
            String url = base(c) + path;
            conn = (HttpURLConnection) new URL(url).openConnection();
            conn.setRequestMethod(method);
            conn.setConnectTimeout(CONNECT_MS);
            conn.setReadTimeout(READ_MS);
            conn.setRequestProperty("Accept", "application/json");
            if (auth) {
                String tk = token(c);
                if (tk != null && !tk.isEmpty()) conn.setRequestProperty("X-App-Token", tk);
            }
            if (body != null) {
                conn.setDoOutput(true);
                conn.setRequestProperty("Content-Type", "application/json; charset=utf-8");
                try (OutputStream os = conn.getOutputStream()) {
                    os.write(body.toString().getBytes(StandardCharsets.UTF_8));
                }
            }
            r.http = conn.getResponseCode();
            InputStream is = r.http >= 400 ? conn.getErrorStream() : conn.getInputStream();
            r.raw = readAll(is);
            r.ms = System.currentTimeMillis() - t0;
            try {
                JSONObject o = new JSONObject(r.raw);
                r.code = o.optInt("code", r.http);
                r.msg = o.optString("msg", "");
            } catch (Exception e) {
                r.code = r.http;
                r.msg = r.raw.isEmpty() ? "（空响应）" : "响应不是 JSON";
            }
        } catch (Exception e) {
            r.netError = true;
            r.code = -1;
            r.error = e.getClass().getSimpleName() + "：" + e.getMessage();
            r.msg = "连不上服务器";
            r.ms = System.currentTimeMillis() - t0;
            if (conn != null) conn.disconnect();
        }
        return r;
    }

    /** multipart 里的普通字段值：null 当空串，去掉换行避免破结构。 */
    private static String safe(String v) {
        return v == null ? "" : v.replace("\r", " ").replace("\n", " ");
    }

    private static String readAll(InputStream in) {
        if (in == null) return "";
        try (InputStream is = in) {
            ByteArrayOutputStream bos = new ByteArrayOutputStream();
            byte[] buf = new byte[8192];
            int n;
            while ((n = is.read(buf)) > 0) bos.write(buf, 0, n);
            return new String(bos.toByteArray(), StandardCharsets.UTF_8);
        } catch (Exception e) {
            return "";
        }
    }

    private Api() {}
}
