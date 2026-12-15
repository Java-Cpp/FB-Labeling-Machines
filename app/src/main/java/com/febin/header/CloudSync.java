package com.febin.header;

import android.content.Context;
import android.content.SharedPreferences;

import org.json.JSONArray;
import org.json.JSONObject;

import java.text.SimpleDateFormat;
import java.util.Date;
import java.util.Locale;
import java.util.concurrent.atomic.AtomicBoolean;

/**
 * 服务端下行：登录换令牌 + 按 cursor 增量拉取，把服务器台账落进本机库。
 *
 * 为什么还要落本地：现场 PDA 会断网（车间没 WiFi、隧道也会挂），界面不能一断网就白屏。
 * 所以口径是「**服务器为准，本地只当缓存；离线只读，修改必须在线**」：
 *   - 每次进首页 / 台账，先按 cursor 拉一次增量，拉完再刷界面；
 *   - 断网时界面继续用上一次拉下来的数据（只读），顶部明说"离线 · 上次同步 12:03"；
 *     任何修改都要先过 {@link #onlineNow(Context)}，离线直接拒绝、不排队写入。
 *
 * 注意：这里**不推送**。本机的写操作仍走各自的事务 + sync_queue，
 * 下行同步只负责"把服务器的事实搬到本机"，不参与业务写入。
 */
public final class CloudSync {

    private static final String PREF = "header_cloud_v1";
    private static final String K_CURSOR = "cursor";
    private static final String K_AT = "at";
    private static final String K_MSG = "msg";
    private static final String K_OK = "ok";
    /** 两次自动同步的最小间隔：切来切去不至于每次都打一次服务器。 */
    private static final long MIN_GAP_MS = 20 * 1000L;
    /** 单次翻页条数，服务端上限 500。 */
    private static final int PAGE = 200;

    private static final AtomicBoolean RUNNING = new AtomicBoolean(false);

    private CloudSync() {}

    private static SharedPreferences prefs(Context c) {
        return c.getApplicationContext().getSharedPreferences(PREF, Context.MODE_PRIVATE);
    }

    static long lastAt(Context c) {
        return prefs(c).getLong(K_AT, 0L);
    }

    static boolean lastOk(Context c) {
        return prefs(c).getBoolean(K_OK, false);
    }

    static String lastMsg(Context c) {
        return prefs(c).getString(K_MSG, "");
    }

    /**
     * 下行游标版本。
     *
     * 每加一类「以前不收、现在要收」的数据就 +1：游标归零重拉一遍全量，
     * 否则老客户端永远跳过历史上那些变更（例如 V13.1 开始收 app_user，
     * 而账号变更的 seq 早就在游标之前了）。
     */
    private static final int PULL_SCHEMA = 2;

    static long cursor(Context c) {
        if (prefs(c).getInt("pull_schema", 0) != PULL_SCHEMA) {
            prefs(c).edit().putInt("pull_schema", PULL_SCHEMA).putLong(K_CURSOR, 0L).apply();
            return 0L;
        }
        return prefs(c).getLong(K_CURSOR, 0L);
    }

    /** 上次同步的时分，没同步过返回空串。 */
    static String atText(Context c) {
        long at = lastAt(c);
        return at <= 0 ? "" : clock(at);
    }

    static boolean running() {
        return RUNNING.get();
    }

    /** 顶部副标题用：先说"连没连上"，再说"几点同步的"。 */
    static String badge(Context c) {
        String who = Session.label();
        if (!Api.hasToken(c)) return who + " · 未连服务器";
        long at = lastAt(c);
        if (at <= 0) return who + " · 已连服务器 · 待同步";
        String tail = (lastOk(c) ? "已同步 " : "同步失败 · 上次 ") + clock(at);
        return who + " · " + tail;
    }

    private static String clock(long ms) {
        try {
            return new SimpleDateFormat("HH:mm", Locale.CHINA).format(new Date(ms));
        } catch (Exception e) {
            return "";
        }
    }

    /**
     * 在线校验（V15.30）：修改类操作的唯一前提。
     *
     * <p>「在线」= 今天的服务器地址能连上 + 令牌仍然有效（GET /app/auth/ping 返回 code=200）。
     * 离线（断网 / 地址失效 / 令牌过期）一律返回 false —— 离线只允许查看本机缓存，不能修改。
     */
    static boolean onlineNow(Context c) {
        if (!Api.hasToken(c)) return false;
        Api.Result r = Api.ping(c);
        if (r.ok()) return true;
        if (r.code == 401) Api.clearToken(c);
        return false;
    }

    /** 修改前的在线门禁：在线才执行 action；离线弹提示并拒绝（不写本地、不排队）。 */
    static void requireOnline(final android.app.Activity a, final String what,
                              final Runnable action) {
        if (a == null || a.isFinishing()) return;
        if (!Api.hasToken(a)) {
            offlineDialog(a, what);
            return;
        }
        new Thread(() -> {
            final boolean on = onlineNow(a);
            a.runOnUiThread(() -> {
                if (a.isFinishing()) return;
                if (on) action.run();
                else offlineDialog(a, what);
            });
        }, "online-check").start();
    }

    private static void offlineDialog(android.app.Activity a, String what) {
        Ui.info(a, "当前离线，不能" + what,
                "离线状态只允许查看，修改必须先连上服务器。\n\n"
                        + "请确认：\n"
                        + "1) 手机网络正常；\n"
                        + "2) 今天的服务器地址有效（隧道每天换域名）；\n"
                        + "3) 电脑后端 8080 已启动；\n"
                        + "4) 登录令牌未过期（过期请回登录页重登）。\n\n"
                        + "本次操作没有写入本地，也不会排队等联网后补传。");
    }

    private static void note(Context c, boolean ok, String msg) {
        prefs(c).edit()
                .putBoolean(K_OK, ok)
                .putString(K_MSG, msg == null ? "" : msg)
                .putLong(K_AT, System.currentTimeMillis())
                .apply();
    }

    /** 距上次同步是否已经够久（自动同步用，手动同步不看这个）。 */
    static boolean due(Context c) {
        return System.currentTimeMillis() - lastAt(c) > MIN_GAP_MS;
    }

    /**
     * 登录服务器并立刻拉一次。
     *
     * 口令那条路（/login）要求服务端也存同一个摘要，历史库里有过不一致的情况，
     * 所以失败后退到 /verify（服务端只认账号存在且启用）——现场 PDA 本来也不靠口令防人。
     */
    static String login(Context c, String account, String plain) {
        Api.Result r = Api.login(c, account, plain, Api.clientId());
        if (!r.ok()) {
            Api.Result v = Api.verify(c, account, Api.clientId());
            if (!v.ok()) {
                String why = v.netError ? "连不上服务器" : v.msg;
                note(c, false, "服务端登录失败：" + why);
                return "未连上服务器（" + why + "），继续查看本机缓存（离线只读）";
            }
        }
        return pull(c);
    }

    /** 上行线程：避免同一个账号同时两路 push，把同一批 op 发两遍。 */
    private static final java.util.concurrent.atomic.AtomicBoolean PUSHING =
            new java.util.concurrent.atomic.AtomicBoolean(false);

    /**
     * 写完一条就立刻上行（V14.10）。
     *
     * 以前只有"回首页 / 进台账"才 push，改完一直停在本页的话，
     * 这条改动就永远在 sync_queue 里排队 —— 另一台设备自然看不到。
     */
    static void pushAsync(Context c) {
        if (!Session.loggedIn() || !Api.hasToken(c)) return;
        if (!PUSHING.compareAndSet(false, true)) return;
        final Context app = c.getApplicationContext();
        new Thread(() -> {
            try {
                String r = push(app);
                android.util.Log.i("CloudSync", "pushAsync: " + r);
            } catch (Exception e) {
                android.util.Log.e("CloudSync", "pushAsync 失败", e);
            } finally {
                PUSHING.set(false);
            }
        }, "sync-push-now").start();
    }

    /** 后台拉一次，拉完回主线程刷新页面（进设备档案时用，别让人手动去首页同步）。 */
    static void pullAsync(final android.app.Activity a, final Runnable after) {
        if (!Session.loggedIn()) return;
        new Thread(() -> {
            try {
                pull(a);
            } catch (Exception e) {
                android.util.Log.e("CloudSync", "pullAsync 失败", e);
            }
            if (after != null) {
                a.runOnUiThread(() -> {
                    if (!a.isFinishing()) after.run();
                });
            }
        }, "sync-pull-now").start();
    }

    /** 全量 / 增量下拉，翻页直到服务端说没有更多。返回一句人话给界面显示。 */
    static String pull(Context c) {
        if (!Api.hasToken(c)) return "还没登录服务器";
        if (!RUNNING.compareAndSet(false, true)) return "正在同步…";

        Db db = Db.get(c);
        // 顺序：先把本机改过的送上去，再拉服务器的新数据。
        // 反过来的话，刚改完那行会被服务器上的旧版本盖回去。
        String pushed = push(c);

        long since = cursor(c);
        int applied = 0, skipped = 0;
        String err = "";
        android.util.Log.i("CloudSync", "pull start since=" + since
                + " pending=" + db.pendingQueueCount());
        try {
            for (int page = 0; page < 200; page++) {
                Api.Result r = Api.syncPull(c, since, PAGE, Api.clientId());
                if (!r.ok()) {
                    err = r.netError ? "连不上服务器" : ("拉取失败：" + r.msg);
                    if (r.code == 401) Api.clearToken(c);   // 令牌失效，下次让用户重登
                    break;
                }
                JSONObject data = null;
                try {
                    data = new JSONObject(r.raw).optJSONObject("data");
                } catch (Exception ignored) {}
                if (data == null) {
                    err = "返回格式不对";
                    break;
                }
                JSONArray changes = data.optJSONArray("changes");
                int n = changes == null ? 0 : changes.length();
                for (int i = 0; i < n; i++) {
                    JSONObject o = changes.optJSONObject(i);
                    if (o == null) continue;
                    String entity = o.optString("entity", "");
                    String id = o.optString("entityId", "");
                    if (entity.isEmpty() || id.isEmpty()) continue;
                    // 账号按 username 合并（两端 user_id 不同），指派下拉就读这份
                    if ("app_user".equals(entity)) {
                        if (db.mergeRemoteUser(o.optJSONObject("row"),
                                "DELETE".equals(o.optString("op")))) applied++;
                        else skipped++;
                        continue;
                    }
                    JSONObject row = o.optJSONObject("row");
                    boolean deleted = row == null || "DELETE".equals(o.optString("op"));
                    int rev = o.optInt("rev", 0);
                    if (db.applyRemote(entity, id, row, deleted, rev)) applied++;
                    else skipped++;
                }
                long cur = data.optLong("cursor", since);
                boolean more = data.optBoolean("hasMore", false);
                since = cur;
                prefs(c).edit().putLong(K_CURSOR, since).apply();
                if (!more || n == 0) break;
            }
        } catch (Exception e) {
            err = "同步出错：" + e.getClass().getSimpleName();
        } finally {
            RUNNING.set(false);
        }

        if (!err.isEmpty()) {
            android.util.Log.w("CloudSync", "pull failed: " + err
                    + " applied=" + applied + " skipped=" + skipped);
            note(c, false, err);
            return err;
        }
        android.util.Log.i("CloudSync", "pull done applied=" + applied + " skipped=" + skipped
                + " cursor=" + prefs(c).getLong(K_CURSOR, 0L));
        String msg = applied > 0
                ? "已从服务器同步 " + applied + " 条"
                : "服务器没有新数据";
        if (!pushed.isEmpty()) msg = pushed + " · " + msg;
        if (skipped > 0) msg += "（" + skipped + " 条本机不接）";
        note(c, true, msg);
        return msg;
    }

    /**
     * 把本机待上传的变更推给服务器（一次最多 50 条，剩下的下一轮再推）。
     *
     * 失败不抛异常、也不阻断下行：把原因写回 sync_queue.last_error，
     * 界面在「数据来源」卡里能直接看到"为什么这条没上去"。
     */
    static String push(Context c) {
        Db db = Db.get(c);
        java.util.List<java.util.Map<String, String>> q = db.pendingQueue(50);
        if (q.isEmpty()) return "";

        // opId -> 队列行，服务端回执按 opId 对回来
        java.util.Map<String, java.util.Map<String, String>> byOp = new java.util.LinkedHashMap<>();
        JSONArray ops = new JSONArray();
        for (java.util.Map<String, String> row : q) {
            String seq = row.getOrDefault("seq", "0");
            // 存量队列里可能是 order / ticket 这类简称，发之前统一成服务端表名
            String entity = Db.syncEntity(row.getOrDefault("entity", ""));
            String id = row.getOrDefault("entity_id", "");
            if (entity.isEmpty() || id.isEmpty()) {
                db.markQueueError(parseLong(seq), "缺表名或主键");
                continue;
            }
            try {
                JSONObject o = new JSONObject();
                String opId = "q-" + Api.clientId() + "-" + seq;
                o.put("opId", opId);
                o.put("clientSeq", parseLong(seq));
                o.put("entity", entity);
                o.put("entityId", id);
                o.put("op", row.getOrDefault("op", "UPDATE"));
                o.put("baseRev", db.revOf(entity, id));
                String payload = row.getOrDefault("payload", "");
                if (payload != null && !payload.trim().isEmpty()) {
                    o.put("payload", new JSONObject(payload));
                }
                ops.put(o);
                byOp.put(opId, row);
            } catch (Exception e) {
                db.markQueueError(parseLong(seq), "本地数据格式不对");
            }
        }
        if (ops.length() == 0) return "";

        try {
            JSONObject body = new JSONObject();
            body.put("clientId", Api.clientId());
            body.put("ops", ops);
            // 排查用：现场报"传不上去"时，logcat 里能直接看到发出去的报文与服务端回执
            android.util.Log.i("CloudSync", "push " + ops.length() + " ops: " + body);
            Api.Result r = Api.syncPush(c, body);
            android.util.Log.i("CloudSync", "push resp http=" + r.http + " code=" + r.code + " " + r.raw);
            if (!r.ok()) {
                String why = r.netError ? "连不上服务器" : ("服务器拒收：" + r.msg);
                for (java.util.Map<String, String> row : q) {
                    db.markQueueError(parseLong(row.getOrDefault("seq", "0")), why);
                }
                return "上传失败（" + why + "）";
            }

            int ok = 0, bad = 0;
            JSONArray res = null;
            try {
                res = new JSONObject(r.raw).optJSONArray("data");
            } catch (Exception ignored) {}
            if (res == null) return "上传结果看不懂";

            for (int i = 0; i < res.length(); i++) {
                JSONObject o = res.optJSONObject(i);
                if (o == null) continue;
                String opId = o.optString("opId", "");
                java.util.Map<String, String> row = byOp.get(opId);
                if (row == null) continue;
                long seq = parseLong(row.getOrDefault("seq", "0"));
                String status = o.optString("status", "");
                if ("APPLIED".equals(status) || "DUPLICATE".equals(status)) {
                    db.markQueueSynced(seq, Db.syncEntity(row.getOrDefault("entity", "")),
                            row.getOrDefault("entity_id", ""), o.optInt("rev", 0));
                    ok++;
                } else {
                    // 服务端回执字段叫 error（SyncOpResult.error），不要再按 message 取
                    String why = o.optString("error", "");
                    if (why.isEmpty()) why = o.optString("message", "");
                    if ("CONFLICT".equals(status) && why.isEmpty()) {
                        why = "服务器上这行更新，需重新同步后再改";
                    }
                    db.markQueueError(seq, why.isEmpty() ? status : why);
                    bad++;
                }
            }
            if (ok == 0 && bad == 0) return "上传无回执";
            return bad == 0 ? "已上传 " + ok + " 条" : ("已上传 " + ok + " 条 · " + bad + " 条被拒");
        } catch (Exception e) {
            return "上传出错：" + e.getClass().getSimpleName();
        }
    }

    private static long parseLong(String s) {
        try {
            return Long.parseLong(s);
        } catch (Exception e) {
            return 0L;
        }
    }
}
