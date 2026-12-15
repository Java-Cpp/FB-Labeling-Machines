package com.febin.header;

import android.content.ContentValues;
import android.content.Context;
import android.database.Cursor;
import android.database.sqlite.SQLiteDatabase;
import android.database.sqlite.SQLiteOpenHelper;

import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;

import java.text.SimpleDateFormat;
import java.util.ArrayList;
import java.util.Date;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.UUID;

/** 数据层：设备主档 / 订单主档 / 绑定历史 / 事件 / 审计（本机 SQLite，不连服务器）。 */
public final class Db {

    private static volatile Db INSTANCE;
    private final Context app;
    private final SQLiteDatabase db;
    private final SyncGateway gateway = new LocalOnlySyncGateway();

    public static synchronized Db get(Context c) {
        if (INSTANCE == null) INSTANCE = new Db(c.getApplicationContext());
        return INSTANCE;
    }

    private Db(Context c) {
        app = c;
        SQLiteOpenHelper h = new SQLiteOpenHelper(c, Schema.DB_NAME, null, Schema.DB_VERSION) {
            @Override public void onCreate(SQLiteDatabase d) {
                for (String sql : Schema.DDL) d.execSQL(sql);
            }
            @Override public void onUpgrade(SQLiteDatabase d, int oldV, int newV) {
                // V1 为演示库、无真实业务数据；只有 <=1 才重建。
                if (oldV < 2) {
                    for (String t : Schema.LEGACY_TABLES) d.execSQL("DROP TABLE IF EXISTS " + t);
                }
                // 新表 / 新索引：CREATE ... IF NOT EXISTS，已有业务数据全部保留。
                for (String sql : Schema.DDL) {
                    try { d.execSQL(sql); } catch (Exception ignored) {}
                }
                // 旧 device 表补列：SQLite 不支持 ADD COLUMN IF NOT EXISTS，逐条容错。
                for (String sql : Schema.V3_MIGRATIONS) {
                    try { d.execSQL(sql); } catch (Exception ignored) {}
                }
                // V4：软件版本受控所需的新列；历史手填版本保留并标记为只读的 MANUAL_LEGACY。
                for (String sql : Schema.V4_MIGRATIONS) {
                    try { d.execSQL(sql); } catch (Exception ignored) {}
                }
                // V5：主管验收表 + 任务分配表，旧业务数据一行不改。
                for (String sql : Schema.V5_MIGRATIONS) {
                    try { d.execSQL(sql); } catch (Exception ignored) {}
                }
                // V6：验收记录补「验收视频 / 验收照片」附件列，历史验收行只读保留。
                for (String sql : Schema.V6_MIGRATIONS) {
                    try { d.execSQL(sql); } catch (Exception ignored) {}
                }
                // V7：复机申请表（技术员先申请，主管 / 总监批准后才能复机）。
                for (String sql : Schema.V7_MIGRATIONS) {
                    try { d.execSQL(sql); } catch (Exception ignored) {}
                }
                // V8：型号图片库（按型号上传设备图片，选型成功后显示）。
                for (String sql : Schema.V8_MIGRATIONS) {
                    try { d.execSQL(sql); } catch (Exception ignored) {}
                }
                // V9：接入服务端同步（队列重试字段 + 服务端 rev 表）。
                for (String sql : Schema.V9_MIGRATIONS) {
                    try { d.execSQL(sql); } catch (Exception ignored) {}
                }
                // V10：四张目录表字段对齐（排序号 / 最后修改人 / 修改时间 / 规则参考图）。
                for (String sql : Schema.V10_MIGRATIONS) {
                    try { d.execSQL(sql); } catch (Exception ignored) {}
                }
                // V11：草稿表（所有修改先暂存，页面底部提交才落库）
                for (String sql : Schema.V11_MIGRATIONS) {
                    try { d.execSQL(sql); } catch (Exception ignored) {}
                }
                // V12：附表记录服务端 file_id 与资源路径（提交时上传后回填）
                for (String sql : Schema.V12_MIGRATIONS) {
                    try { d.execSQL(sql); } catch (Exception ignored) {}
                }
                // V5：历史「整机系统软件」版本条目只读保留并停用，不再出现在选填下拉里
                try {
                    d.execSQL("UPDATE software_version SET status='DISABLED' WHERE category='WHOLE'");
                } catch (Exception ignored) {}
                try {
                    d.execSQL("UPDATE device_component SET version_source='MANUAL_LEGACY' " +
                            "WHERE (version_source IS NULL OR version_source='') " +
                            "AND (COALESCE(fw_version,'')<>'' OR COALESCE(program_version,'')<>'')");
                } catch (Exception ignored) {}
                // 新列到位后补建引用新列的索引（首次 DDL 轮次里这些索引会因缺列失败）
                for (String sql : Schema.DDL) {
                    if (sql.startsWith("CREATE INDEX")) {
                        try { d.execSQL(sql); } catch (Exception ignored) {}
                    }
                }
            }
        };
        db = h.getWritableDatabase();
        seedStaff();
        normalizeDemoAccounts();
        pruneSeededHeaderModels();
    }

    /**
     * 修正历史演示账号的角色。
     *
     * 早期版本（V9 之前）建演示账号时把「体验客户（public）」写成了 TECH，
     * 结果这个本该只能扫码报修的账号，一登录就带着技术员的全部写权限。
     * 这里按用户名把四个演示号对齐到标准角色，只改角色不对的，正常账号一律不动。
     */
    private void normalizeDemoAccounts() {
        String[][] demo = {
                {"super", "周总监", Schema.R_SUPER},
                {"admin", "李主管", Schema.R_ADMIN},
                {"tech", "张技术", Schema.R_TECH},
                {"public", "体验客户", Schema.R_PUBLIC}
        };
        for (String[] x : demo) {
            Map<String, String> u = userByName(x[0]);
            if (u == null) continue;
            String old = u.getOrDefault("role", "");
            if (x[2].equals(old)) continue;
            ContentValues v = new ContentValues();
            v.put("role", x[2]);
            db.update("app_user", v, "username=?", new String[]{x[0]});
            log("user", u.get("user_id"), "UPDATE", "", "",
                    "修正演示账号角色：" + x[0] + " " + old + " → " + x[2]);
        }
        // 兜底：大写 / 混合大小写的历史值统一成标准值，避免 can() 认不出来导致"全都没权限"
        String[] roles = {Schema.R_SUPER, Schema.R_ADMIN, Schema.R_TECH, Schema.R_PUBLIC};
        for (String r : roles) {
            try {
                db.execSQL("UPDATE app_user SET role=? WHERE UPPER(role)=? AND role<>?",
                        new Object[]{r, r, r});
            } catch (Exception ignored) {}
        }
    }

    /**
     * V5.0 型号改为「按参数即时生成」：目录不再预置 84 行清单。
     * 老库里已预置过的行只要没被设备档案引用就清掉；演示数据与总监自建类型不受影响。
     */
    private void pruneSeededHeaderModels() {
        int n = db.delete("catalog_type",
                "created_by=? AND NOT EXISTS " +
                        "(SELECT 1 FROM device d WHERE d.type_id=catalog_type.type_id)",
                new String[]{"V5.0 标头资料"});
        if (n > 0) {
            log("catalog_type", "V5", "PRUNE", "", "",
                    "型号改为按参数生成，清理未被引用的预置清单 " + n
                            + " 行（84 种组合规则不变，不含价格）");
        }
    }

    /** 登记时按参数生成的型号：同型号只入档一次，返回 type_id 供设备档案引用。 */
    public String ensureHeaderModel(String model, String name, String spec) {
        if (model == null || model.trim().isEmpty()) return null;
        Map<String, String> t = one(
                "SELECT * FROM catalog_type WHERE model=? ORDER BY active DESC LIMIT 1",
                model.trim());
        if (t != null) return t.get("type_id");
        String id = uuid();
        ContentValues v = new ContentValues();
        v.put("type_id", id);
        v.put("name", name == null ? model.trim() : name.trim());
        v.put("model", model.trim());
        v.put("spec", spec == null ? "" : spec.trim());
        v.put("image_path", "");
        v.put("active", 1);
        v.put("created_by", "参数选型号");
        v.put("created_at", now());
        db.insert("catalog_type", null, v);
        log("catalog_type", id, "GENERATE", "", model.trim(),
                "按参数生成标头型号并按需入档：" + model.trim());
        enqueue("catalog_type", id, "UPSERT", v);
        return id;
    }

    public SyncGateway gateway() { return gateway; }

    // ==================================================================
    // 服务端下行：把云端台账落进本机，界面只读这一份
    //
    // 这里刻意不走 log() / enqueue()：这些行是"服务器告诉我的事实"，不是本机操作，
    // 再记一遍审计、再排一次上传队列，会造成自己推自己、审计里一堆"同步"噪声。
    // ==================================================================

    /** 允许接收的表 → 业务主键。表名走白名单，任何拼 SQL 的入口都不会被外部字符串污染。 */
    private static final Map<String, String> REMOTE_PK = new LinkedHashMap<>();

    static {
        REMOTE_PK.put("staff", "staff_id");
        REMOTE_PK.put("catalog_type", "type_id");
        REMOTE_PK.put("accessory", "acc_id");
        REMOTE_PK.put("orders", "order_id");
        REMOTE_PK.put("device", "device_id");
        REMOTE_PK.put("iot_id_alias", "alias_id");
        REMOTE_PK.put("device_event", "event_id");
        REMOTE_PK.put("scan_log", "scan_id");
        REMOTE_PK.put("software_version", "version_id");
        REMOTE_PK.put("component_catalog", "catalog_id");
        REMOTE_PK.put("device_component", "comp_id");
        REMOTE_PK.put("component_compat", "rule_id");
        REMOTE_PK.put("device_order_binding", "binding_id");
        REMOTE_PK.put("handover_doc", "doc_id");
        REMOTE_PK.put("commissioning", "record_id");
        REMOTE_PK.put("shipment", "shipment_id");
        REMOTE_PK.put("aftersales", "ticket_id");
        REMOTE_PK.put("aftersales_track", "track_id");
        REMOTE_PK.put("acceptance", "acceptance_id");
        REMOTE_PK.put("assignment", "assignment_id");
        REMOTE_PK.put("refresh_request", "req_id");
        REMOTE_PK.put("model_photo", "photo_id");
        REMOTE_PK.put("audit_log", "log_id");
    }

    /** 本机表的列信息缓存：表名 → (列名 → 是否非空 / 默认值)。首次用到时读一次 PRAGMA。 */
    private final Map<String, Map<String, String[]>> colCache = new LinkedHashMap<>();

    private Map<String, String[]> localColumns(String table) {
        Map<String, String[]> cached = colCache.get(table);
        if (cached != null) return cached;
        Map<String, String[]> cols = new LinkedHashMap<>();
        Cursor cur = null;
        try {
            cur = db.rawQuery("PRAGMA table_info(" + table + ")", null);
            while (cur.moveToNext()) {
                String name = cur.getString(cur.getColumnIndexOrThrow("name")).toLowerCase(Locale.ROOT);
                int notNull = cur.getInt(cur.getColumnIndexOrThrow("notnull"));
                String dflt = cur.isNull(cur.getColumnIndexOrThrow("dflt_value"))
                        ? null : cur.getString(cur.getColumnIndexOrThrow("dflt_value"));
                String type = cur.getString(cur.getColumnIndexOrThrow("type"));
                // [0]=notnull  [1]=默认值  [2]=类型
                cols.put(name, new String[]{String.valueOf(notNull), dflt, type});
            }
        } catch (Exception ignored) {
        } finally {
            if (cur != null) cur.close();
        }
        colCache.put(table, cols);
        return cols;
    }

    /**
     * 应用一条服务端变更。
     *
     * @param entity  表名（必须在 {@link #REMOTE_PK} 白名单内）
     * @param id      业务主键值
     * @param row     整行数据；null 表示该行已删除
     * @param deleted 是否删除
     * @param rev     服务端版本号，写进 sync_rev 供后续 push 做乐观锁
     * @return true = 已落到本机；false = 本机没有这张表或写入失败
     */
    public boolean applyRemote(String entity, String id, JSONObject row, boolean deleted, int rev) {
        String pk = REMOTE_PK.get(entity);
        if (pk == null || id == null || id.trim().isEmpty()) return false;
        Map<String, String[]> cols = localColumns(entity);
        if (cols.isEmpty()) {
            android.util.Log.w("DbRemote", "本机没有表：" + entity);
            return false;                                 // 本机没有这张表（如 aftersales_track）
        }

        if (deleted || row == null) {
            db.delete(entity, pk + "=?", new String[]{id});
            db.delete("sync_rev", "entity=? AND entity_id=?", new String[]{entity, id});
            return true;
        }

        ContentValues v = new ContentValues();
        java.util.Iterator<String> it = row.keys();
        while (it.hasNext()) {
            String rawKey = it.next();
            String k = rawKey.toLowerCase(Locale.ROOT);
            if (!cols.containsKey(k)) continue;           // 云端有、本机没有的列直接忽略
            Object o = row.opt(rawKey);
            if (o == null || o == JSONObject.NULL) {
                v.putNull(k);
            } else if (o instanceof Boolean) {
                v.put(k, ((Boolean) o) ? 1 : 0);
            } else if (o instanceof Number) {
                v.put(k, ((Number) o).longValue());
            } else {
                v.put(k, String.valueOf(o));
            }
        }
        if (v.size() == 0) return false;

        // 本机 NOT NULL 且没写默认值的列，云端这一版可能还没有：补空值，避免整行插不进去。
        for (Map.Entry<String, String[]> e : cols.entrySet()) {
            String col = e.getKey();
            String[] meta = e.getValue();
            if (v.containsKey(col)) continue;
            if (!"1".equals(meta[0]) || meta[1] != null) continue;
            String type = meta[2] == null ? "" : meta[2].toUpperCase(Locale.ROOT);
            if (type.contains("INT") || type.contains("REAL") || type.contains("NUM")) v.put(col, 0L);
            else v.put(col, "");
        }

        try {
            int n = db.update(entity, v, pk + "=?", new String[]{id});
            if (n == 0) {
                v.put(pk, id);
                try {
                    db.insertOrThrow(entity, null, v);
                } catch (Exception dup) {
                    // 唯一键撞车（典型：device.iot_id 已经在本地存在，但 device_id 不同）
                    String iot = v.getAsString("iot_id");
                    if ("device".equals(entity) && iot != null && !iot.isEmpty()) {
                        if (db.update(entity, v, "iot_id=?", new String[]{iot}) > 0) {
                            return stampRev(entity, id, rev);
                        }
                    }
                    return false;
                }
            }
            return stampRev(entity, id, rev);
        } catch (Exception e) {
            android.util.Log.w("DbRemote", entity + " 写入失败：" + e.getMessage()
                    + " 列=" + v.keySet());
            return false;
        }
    }

    /** 记录某行在服务端的版本号，push 时用它判断「我改的这版是不是还最新」。 */
    private boolean stampRev(String entity, String id, int rev) {
        try {
            ContentValues v = new ContentValues();
            v.put("entity", entity);
            v.put("entity_id", id);
            v.put("rev", rev);
            v.put("synced_at", System.currentTimeMillis());
            db.insertWithOnConflict("sync_rev", null, v, SQLiteDatabase.CONFLICT_REPLACE);
            return true;
        } catch (Exception e) {
            return true;   // rev 记不上不影响这一行已经落库
        }
    }

    /** 本机某张表现在有多少行（同步后用来核对"到底拉下来没有"）。 */
    public int tableCount(String table) {
        if (!REMOTE_PK.containsKey(table)) return 0;
        Map<String, String> m = one("SELECT COUNT(*) AS n FROM " + table);
        return m == null ? 0 : num(m.get("n"));
    }

    // ---------- 上行队列：本机改完 → 送到服务器 ----------

    /** 还没送上去的本地变更，按入队顺序。失败 5 次的不再自动重试，等人看。 */
    public List<Map<String, String>> pendingQueue(int limit) {
        return rows("SELECT seq, entity, entity_id, op, payload, tries FROM sync_queue " +
                "WHERE synced_at IS NULL AND tries < 5 ORDER BY seq LIMIT " + Math.max(1, limit));
    }

    /** 用户主动点「立即同步」时把失败计数清零，等于"再给它一次机会"。 */
    public void resetQueueTries() {
        try {
            db.execSQL("UPDATE sync_queue SET tries=0 WHERE synced_at IS NULL");
        } catch (Exception ignored) {}
    }

    public int pendingQueueCount() {
        Map<String, String> m = one(
                "SELECT COUNT(*) AS n FROM sync_queue WHERE synced_at IS NULL");
        return m == null ? 0 : num(m.get("n"));
    }

    /** 某行在服务端的版本号；没有记录就是 0（服务端按"不校验"处理）。 */
    public int revOf(String entity, String entityId) {
        Map<String, String> m = one(
                "SELECT rev FROM sync_rev WHERE entity=? AND entity_id=?",
                entity, entityId);
        try {
            return m == null || m.get("rev") == null ? 0 : Integer.parseInt(m.get("rev"));
        } catch (Exception e) {
            return 0;
        }
    }

    /** 服务端收下了这一条：队列标记已同步，同时把新 rev 记下来。 */
    public void markQueueSynced(long seq, String entity, String entityId, int rev) {
        ContentValues v = new ContentValues();
        v.put("synced_at", now());
        v.put("last_error", "");
        db.update("sync_queue", v, "seq=?", new String[]{String.valueOf(seq)});
        if (rev > 0) stampRev(entity, entityId, rev);
    }

    /** 服务端拒了：累加失败次数并留一句话，供"数据来源"卡展示。 */
    public void markQueueError(long seq, String msg) {
        try {
            db.execSQL("UPDATE sync_queue SET tries=tries+1, last_error=? WHERE seq=?",
                    new Object[]{msg == null ? "" : msg, seq});
        } catch (Exception ignored) {}
    }

    /** 队列里最新一条错误，用于界面提示"为什么没传上去"。 */
    public String lastQueueError() {
        Map<String, String> m = one(
                "SELECT last_error FROM sync_queue WHERE synced_at IS NULL " +
                        "AND last_error IS NOT NULL AND last_error<>'' ORDER BY seq DESC LIMIT 1");
        return m == null ? "" : m.getOrDefault("last_error", "");
    }

    // ---------- 基础工具 ----------

    public static String uuid() { return UUID.randomUUID().toString(); }
    public static long now() { return System.currentTimeMillis(); }

    private static final SimpleDateFormat FMT =
            new SimpleDateFormat("yyyy-MM-dd HH:mm", Locale.getDefault());

    public static String fmt(String epoch) {
        if (epoch == null || epoch.isEmpty()) return "—";
        try {
            long t = Long.parseLong(epoch.trim());
            // 0 / 负数表示「这个时间点还没发生」：以前会格式化成 1970-01-01 08:00，看着像填错了
            return t <= 0 ? "—" : FMT.format(new Date(t));
        } catch (Exception e) {
            return epoch;
        }
    }

    public static String fmt(long epoch) {
        return epoch <= 0 ? "—" : FMT.format(new Date(epoch));
    }

    public static String daysSince(String epoch) {
        if (epoch == null || epoch.isEmpty()) return "";
        try {
            long d = (now() - Long.parseLong(epoch)) / 86400000L;
            return d < 0 ? "" : "已等待 " + d + " 天";
        } catch (Exception e) { return ""; }
    }

    public List<Map<String, String>> rows(String sql, String... args) {
        List<Map<String, String>> out = new ArrayList<>();
        Cursor c = db.rawQuery(sql, args);
        try {
            String[] cols = c.getColumnNames();
            while (c.moveToNext()) {
                Map<String, String> m = new LinkedHashMap<>();
                for (String col : cols) {
                    int i = c.getColumnIndex(col);
                    m.put(col, c.isNull(i) ? "" : c.getString(i));
                }
                out.add(m);
            }
        } finally { c.close(); }
        return out;
    }

    public Map<String, String> one(String sql, String... args) {
        List<Map<String, String>> r = rows(sql, args);
        return r.isEmpty() ? null : r.get(0);
    }

    public String scalar(String sql, String... args) {
        Map<String, String> m = one(sql.replace("*", "COUNT(*) AS n"), args);
        return m == null ? "0" : m.get("n");
    }

    private String toJson(ContentValues v) {
        JSONObject o = new JSONObject();
        for (String k : v.keySet()) {
            try { o.put(k, v.get(k) == null ? JSONObject.NULL : v.get(k)); }
            catch (JSONException ignored) {}
        }
        return o.toString();
    }

    /** 所有写操作统一入口：审计流水 + 同步队列，业务层不会漏记。 */
    public void log(String entity, String entityId, String action,
                    String before, String after, String remark) {
        ContentValues v = new ContentValues();
        v.put("log_id", uuid());
        v.put("at", now());
        v.put("staff_id", Session.id());
        v.put("staff_name", Session.name());
        v.put("role", Session.role());
        v.put("entity", entity);
        v.put("entity_id", entityId);
        v.put("action", action);
        v.put("before_json", before == null ? "" : before);
        v.put("after_json", after == null ? "" : after);
        v.put("remark", remark == null ? "" : remark);
        db.insert("audit_log", null, v);
    }

    /**
     * 写操作统一出口：先落本地（断网也不丢），再立刻推一次 API。
     *
     * V10.1 起回到纯本机：写操作只落 SQLite 并记一条 sync_queue（留作将来接 ERP / 云端用），
     * 不联网、不重试，车间断网也不影响保存。
     */
    private void enqueue(String entity, String entityId, String op, ContentValues payload) {
        // 入队统一用服务端的表名：本机图省事写过 order / ticket / user 这些简称，
        // 服务端白名单认的是 orders / aftersales / app_user，直接用会「未知实体」。
        String ent = syncEntity(entity);
        ContentValues v = new ContentValues();
        v.put("entity", ent);
        v.put("entity_id", entityId);
        v.put("op", op);
        v.put("payload", payload == null ? "" : toJson(payload));
        v.put("created_at", now());
        db.insert("sync_queue", null, v);
        gateway.onLocalChange(ent, entityId, op, v.getAsString("payload"));
    }

    /** 本机入队简称 → 服务端同步表名。服务端 SyncTableRegistry 就是这个口径。 */
    private static final Map<String, String> ENTITY_ALIAS = new LinkedHashMap<>();

    static {
        ENTITY_ALIAS.put("order", "orders");
        ENTITY_ALIAS.put("ticket", "aftersales");
        ENTITY_ALIAS.put("user", "app_user");
        ENTITY_ALIAS.put("binding", "device_order_binding");
        ENTITY_ALIAS.put("component", "device_component");
        ENTITY_ALIAS.put("catalog", "catalog_type");
        ENTITY_ALIAS.put("doc", "handover_doc");
    }

    public static String syncEntity(String entity) {
        if (entity == null) return "";
        String v = ENTITY_ALIAS.get(entity);
        return v == null ? entity : v;
    }

    private void touch(String table, String idColumn, String id) {
        ContentValues v = new ContentValues();
        v.put("updated_at", now());
        db.update(table, v, idColumn + "=?", new String[]{id});
    }

    // ---------- 草稿（V11）：改先暂存，页面底部「提交」才落库 ----------

    /**
     * 写一条草稿。同一个账号、同一页面、同一实体、同一字段只留一条：
     * 反复改同一项就覆盖旧值，不会攒成一串无效草稿。
     */
    public String draftPut(String staffId, String page, String kind, String entityId,
                           String field, String label, String before, String after,
                           String payload) {
        String f = field == null ? "" : field;
        String eid = entityId == null ? "" : entityId;
        Map<String, String> exists = one(
                "SELECT draft_id FROM edit_draft WHERE staff_id=? AND page=? AND kind=? " +
                        "AND COALESCE(entity_id,'')=? AND COALESCE(field,'')=? LIMIT 1",
                staffId, page, kind, eid, f);
        long t = now();
        ContentValues v = new ContentValues();
        v.put("label", label == null ? "" : label);
        v.put("before_value", before == null ? "" : before);
        v.put("after_value", after == null ? "" : after);
        v.put("payload", payload == null ? "" : payload);
        v.put("updated_at", t);
        if (exists != null) {
            String id = exists.get("draft_id");
            db.update("edit_draft", v, "draft_id=?", new String[]{id});
            return id;
        }
        String id = uuid();
        v.put("draft_id", id);
        v.put("staff_id", staffId);
        v.put("page", page);
        v.put("kind", kind);
        v.put("entity_id", eid);
        v.put("field", f);
        v.put("created_at", t);
        db.insert("edit_draft", null, v);
        return id;
    }

    public List<Map<String, String>> drafts(String staffId, String page) {
        return rows("SELECT * FROM edit_draft WHERE staff_id=? AND page=? " +
                "ORDER BY created_at, rowid", staffId, page);
    }

    public int draftsCount(String staffId, String page) {
        try {
            // 注意：不能走 scalar()，它会把 "*" 再包一层 COUNT()，拼出 COUNT(COUNT(*) AS n) 的坏 SQL
            Map<String, String> m = one(
                    "SELECT COUNT(*) AS n FROM edit_draft WHERE staff_id=? AND page=?",
                    staffId, page);
            return m == null ? 0 : Integer.parseInt(m.get("n"));
        } catch (Exception e) {
            return 0;
        }
    }

    public void draftDelete(String draftId) {
        if (draftId == null || draftId.isEmpty()) return;
        db.delete("edit_draft", "draft_id=?", new String[]{draftId});
    }

    public void draftClear(String staffId, String page) {
        db.delete("edit_draft", "staff_id=? AND page=?", new String[]{staffId, page});
    }

    /** 表单再次打开时用草稿值回填，避免"改了一半退出，回来看到的是旧值"。 */
    public String draftValue(String staffId, String page, String kind, String entityId,
                             String field) {
        Map<String, String> m = one(
                "SELECT after_value FROM edit_draft WHERE staff_id=? AND page=? AND kind=? " +
                        "AND COALESCE(entity_id,'')=? AND COALESCE(field,'')=? LIMIT 1",
                staffId, page, kind, entityId == null ? "" : entityId,
                field == null ? "" : field);
        return m == null ? null : m.get("after_value");
    }

    // ---------- 初始化 ----------

    /** V2 账号全部由首次引导或注册创建，不再预置演示角色。 */
    /**
     * 登录成功后把「服务器认过的这个账号」落到本机，返回本机的 user_id 给 Session 用。
     *
     * 只写登录的这一个，不铺演示账号：账号源在服务器，本机这份只是为了
     * 审计流的 user_id / 指派人下拉 / 用户管理页能显示名字。
     * 已经存在同名账号时只更新姓名、角色、状态，不动 user_id ——
     * 主键一改，历史上记在这个人名下的审计与指派就断了。
     */
    public String upsertLoginUser(Map<String, String> u) {
        String username = u.getOrDefault("username", "");
        if (username == null || username.trim().isEmpty()) return u.getOrDefault("user_id", "");
        String name = u.getOrDefault("name", username);
        String role = u.getOrDefault("role", Schema.R_TECH);
        String hash = u.getOrDefault("password_hash", "");

        Map<String, String> exist = userByName(username);
        if (exist != null) {
            ContentValues p = new ContentValues();
            p.put("name", name);
            p.put("role", role);
            p.put("status", Schema.U_ACTIVE);
            if (hash != null && !hash.isEmpty()) p.put("password_hash", hash);
            db.update("app_user", p, "username=?", new String[]{username});
            return exist.get("user_id");
        }

        String id = u.getOrDefault("user_id", "");
        if (id == null || id.trim().isEmpty()) id = uuid();
        ContentValues v = new ContentValues();
        v.put("user_id", id);
        v.put("username", username);
        v.put("name", name);
        v.put("role", role);
        v.put("password_hash", hash == null ? "" : hash);
        v.put("status", Schema.U_ACTIVE);
        v.put("created_at", now());
        try {
            db.insert("app_user", null, v);
        } catch (Exception e) {
            return id;
        }
        return id;
    }

    private void seedStaff() { }

    public List<Map<String, String>> staff() {
        return rows("SELECT user_id AS staff_id, username, name, role FROM app_user " +
                "WHERE status='ACTIVE' ORDER BY created_at");
    }

    // ---------- 设备主档 ----------

    public Map<String, String> deviceByIot(String iotId) {
        return one("SELECT * FROM device WHERE iot_id=?", iotId);
    }

    public Map<String, String> device(String deviceId) {
        return one("SELECT * FROM device WHERE device_id=?", deviceId);
    }

    public List<Map<String, String>> devices(String keyword, String status) {
        return devices(keyword, status, false);
    }

    /** V3：搜索支持铭牌号 / 存量设备旧订单号 / 客户，可只看存量补录设备。 */
    public List<Map<String, String>> devices(String keyword, String status, boolean legacyOnly) {
        return devices(keyword, status, legacyOnly, 0, 0);
    }

    /**
     * 台账分页（V15.9）：limit &lt;= 0 时不翻页（沿用旧的 300 条上限）。
     *
     * <p>原来一次全查 300 条，几百台机器光建 View 就卡；现在按页取 20 条，配合
     * {@link #deviceCount} 显示「第 x/y 页 · 共 N 台」。
     */
    public List<Map<String, String>> devices(String keyword, String status, boolean legacyOnly,
                                             int limit, int offset) {
        String kw = "%" + (keyword == null ? "" : keyword.trim()) + "%";
        String where = whereDevices(status, legacyOnly);
        String tail = limit > 0
                ? "ORDER BY d.created_at DESC LIMIT " + limit + " OFFSET " + Math.max(0, offset)
                : "ORDER BY d.created_at DESC LIMIT 300";
        String head = "SELECT d.*, b.order_no_snapshot AS bound_order, " +
                "(SELECT COUNT(*) FROM device_component c WHERE c.device_id=d.device_id " +
                " AND c.status='CURRENT') AS component_count " +
                "FROM device d LEFT JOIN device_order_binding b " +
                "ON b.device_id=d.device_id AND b.unbound_at IS NULL ";
        List<String> args = deviceArgs(status, kw);
        return rows(head + where + tail, args.toArray(new String[0]));
    }

    /** 当前筛选下总共有多少台（分页用，不受 LIMIT 影响）。 */
    public int deviceCount(String keyword, String status, boolean legacyOnly) {
        String kw = "%" + (keyword == null ? "" : keyword.trim()) + "%";
        // 注意别用 scalar()：它会把 SQL 里的 * 替换成 COUNT(*) AS n，这里已经手写 COUNT(*)，
        // 替换后语法就坏了（表现为永远统计出 0 台）。
        String sql = "SELECT COUNT(*) AS n FROM device d LEFT JOIN device_order_binding b " +
                "ON b.device_id=d.device_id AND b.unbound_at IS NULL " + whereDevices(status, legacyOnly);
        try {
            Map<String, String> m = one(sql, deviceArgs(status, kw).toArray(new String[0]));
            return m == null ? 0 : Integer.parseInt(m.getOrDefault("n", "0"));
        } catch (Exception e) {
            return 0;
        }
    }

    /** 台账两个查询共用的 WHERE：搜索 8 个字段 + 状态 + 只看存量。 */
    private static String whereDevices(String status, boolean legacyOnly) {
        String legacy = legacyOnly ? "AND d.is_legacy=1 " : "";
        String st = (status == null || status.isEmpty()) ? "" : "d.status=? AND ";
        return "WHERE " + st + "(d.iot_id LIKE ? OR d.model LIKE ? OR d.screen_sn LIKE ? " +
                "OR d.plate_no LIKE ? OR b.order_no_snapshot LIKE ? " +
                "OR d.legacy_order_no LIKE ? OR d.legacy_customer LIKE ? " +
                "OR d.legacy_receiver LIKE ?) " + legacy;
    }

    /**
     * 台账分页 + 安装人 / 登记时间筛选（V15.25）。
     *
     * @param installer 安装人（模糊，空=不限）
     * @param from      登记时间起（含），0=不限
     * @param to        登记时间止（不含，调用方传次日 0 点），0=不限
     */
    public List<Map<String, String>> devices(String keyword, String status, boolean legacyOnly,
                                             int limit, int offset, String installer,
                                             long from, long to) {
        String kw = "%" + (keyword == null ? "" : keyword.trim()) + "%";
        StringBuilder where = new StringBuilder(whereDevices(status, legacyOnly));
        List<String> args = deviceArgs(status, kw);
        if (installer != null && !installer.trim().isEmpty()) {
            where.append("AND d.installed_by LIKE ? ");
            args.add("%" + installer.trim() + "%");
        }
        if (from > 0) {
            where.append("AND d.created_at>=? ");
            args.add(String.valueOf(from));
        }
        if (to > 0) {
            where.append("AND d.created_at<? ");
            args.add(String.valueOf(to));
        }
        String tail = limit > 0
                ? "ORDER BY d.created_at DESC LIMIT " + limit + " OFFSET " + Math.max(0, offset)
                : "ORDER BY d.created_at DESC LIMIT 300";
        String head = "SELECT d.*, b.order_no_snapshot AS bound_order, " +
                "(SELECT COUNT(*) FROM device_component c WHERE c.device_id=d.device_id " +
                " AND c.status='CURRENT') AS component_count " +
                "FROM device d LEFT JOIN device_order_binding b " +
                "ON b.device_id=d.device_id AND b.unbound_at IS NULL ";
        return rows(head + where + tail, args.toArray(new String[0]));
    }

    /** 同上，只取总数（分页用）。 */
    public int deviceCount(String keyword, String status, boolean legacyOnly,
                           String installer, long from, long to) {
        String kw = "%" + (keyword == null ? "" : keyword.trim()) + "%";
        StringBuilder where = new StringBuilder(whereDevices(status, legacyOnly));
        List<String> args = deviceArgs(status, kw);
        if (installer != null && !installer.trim().isEmpty()) {
            where.append("AND d.installed_by LIKE ? ");
            args.add("%" + installer.trim() + "%");
        }
        if (from > 0) {
            where.append("AND d.created_at>=? ");
            args.add(String.valueOf(from));
        }
        if (to > 0) {
            where.append("AND d.created_at<? ");
            args.add(String.valueOf(to));
        }
        String sql = "SELECT COUNT(*) AS n FROM device d LEFT JOIN device_order_binding b " +
                "ON b.device_id=d.device_id AND b.unbound_at IS NULL " + where;
        try {
            Map<String, String> m = one(sql, args.toArray(new String[0]));
            return m == null ? 0 : Integer.parseInt(m.getOrDefault("n", "0"));
        } catch (Exception e) {
            return 0;
        }
    }

    /** 参数顺序必须和 {@link #whereDevices} 的占位符一致：状态在前，关键词 8 个在后。 */
    private static List<String> deviceArgs(String status, String kw) {
        List<String> a = new ArrayList<>();
        if (status != null && !status.isEmpty()) a.add(status);
        for (int i = 0; i < 8; i++) a.add(kw);
        return a;
    }

    /** 安装登记。iot_id 重复时返回 null，由界面引导打开已有档案。 */
    public String registerDevice(String iotId, String model, String screenSn, String location) {
        if (iotId == null || iotId.trim().isEmpty()) return null;
        iotId = iotId.trim();
        if (deviceByIot(iotId) != null) return null;
        String id = uuid();
        long t = now();
        ContentValues v = new ContentValues();
        v.put("device_id", id);
        v.put("iot_id", iotId);
        v.put("model", model == null ? "" : model);
        v.put("screen_sn", screenSn == null ? "" : screenSn);
        v.put("status", Schema.S_INSTALLED);
        v.put("installed_at", t);
        v.put("installed_by", Session.name());
        v.put("location", location == null ? "" : location);
        v.put("source", Schema.SRC_MANUAL);
        v.put("created_at", t);
        v.put("updated_at", t);
        db.insert("device", null, v);
        ContentValues a = new ContentValues();
        a.put("alias_id", uuid());
        a.put("device_id", id);
        a.put("iot_id", iotId);
        a.put("is_current", 1);
        a.put("created_at", t);
        a.put("created_by", Session.name());
        db.insert("iot_id_alias", null, a);
        log("device", id, "CREATE", "", toJson(v), "安装登记：" + iotId);
        enqueue("device", id, "CREATE", v);
        return id;
    }

    public boolean setStatus(String deviceId, String status) {
        Map<String, String> before = device(deviceId);
        if (before == null) return false;
        ContentValues v = new ContentValues();
        v.put("status", status);
        if (Schema.S_SHIPPED.equals(status) && before.get("shipped_at") == null
                || Schema.S_SHIPPED.equals(status) && before.getOrDefault("shipped_at", "").isEmpty()) {
            v.put("shipped_at", now());
        }
        db.update("device", v, "device_id=?", new String[]{deviceId});
        touch("device", "device_id", deviceId);
        log("device", deviceId, "UPDATE", "", toJson(v),
                "状态变更为 " + Schema.statusLabel(status));
        enqueue("device", deviceId, "UPDATE", v);
        return true;
    }

    public boolean updateDeviceField(String deviceId, String field, String value) {
        Map<String, String> before = device(deviceId);
        if (before == null) return false;
        ContentValues v = new ContentValues();
        v.put(field, value == null ? "" : value);
        db.update("device", v, "device_id=?", new String[]{deviceId});
        touch("device", "device_id", deviceId);
        log("device", deviceId, "UPDATE", before.getOrDefault(field, ""), value,
                "修改字段 " + field);
        enqueue("device", deviceId, "UPDATE", v);
        return true;
    }

    // ---------- 订单主档 ----------

    public List<Map<String, String>> orders(String keyword) {
        String kw = "%" + (keyword == null ? "" : keyword.trim()) + "%";
        return rows("SELECT * FROM orders WHERE order_no LIKE ? OR customer LIKE ? " +
                        "OR using_dept LIKE ? OR sales_person LIKE ? OR debug_person LIKE ? " +
                        "ORDER BY created_at DESC LIMIT 300", kw, kw, kw, kw, kw);
    }

    public Map<String, String> order(String orderId) {
        return one("SELECT * FROM orders WHERE order_id=?", orderId);
    }

    public Map<String, String> orderByNo(String no) {
        return one("SELECT * FROM orders WHERE order_no=?", no);
    }

    /** 新增或编辑订单台账。返回 order_id；订单号重复时返回 null。 */
    public String saveOrder(String orderId, String no, String customer, String dept,
                            String sales, String debug, String note) {
        if (no == null || no.trim().isEmpty()) return null;
        no = no.trim();
        Map<String, String> dup = orderByNo(no);
        if (dup != null && !dup.get("order_id").equals(orderId)) return null;
        long t = now();
        ContentValues v = new ContentValues();
        v.put("order_no", no);
        v.put("customer", customer == null ? "" : customer);
        v.put("using_dept", dept == null ? "" : dept);
        v.put("sales_person", sales == null ? "" : sales);
        v.put("debug_person", debug == null ? "" : debug);
        v.put("note", note == null ? "" : note);
        v.put("source", Schema.SRC_MANUAL);
        v.put("updated_at", t);
        if (orderId == null || orderId.isEmpty()) {
            orderId = uuid();
            v.put("order_id", orderId);
            v.put("created_at", t);
            db.insert("orders", null, v);
            log("order", orderId, "CREATE", "", toJson(v), "新建订单台账：" + no);
            enqueue("order", orderId, "CREATE", v);
        } else {
            db.update("orders", v, "order_id=?", new String[]{orderId});
            log("order", orderId, "UPDATE", "", toJson(v), "编辑订单台账：" + no);
            enqueue("order", orderId, "UPDATE", v);
        }
        return orderId;
    }

    /** 单独维护 ERP 外部ID，避免编辑订单时被覆盖。 */
    public void saveOrderExternalId(String orderId, String externalId) {
        ContentValues v = new ContentValues();
        v.put("external_id", externalId == null ? "" : externalId);
        v.put("updated_at", now());
        db.update("orders", v, "order_id=?", new String[]{orderId});
        log("order", orderId, "UPDATE", "", toJson(v), "设置 ERP 外部ID");
        enqueue("order", orderId, "UPDATE", v);
    }

    // ---------- 绑定历史 ----------

    public Map<String, String> activeBinding(String deviceId) {
        return one("SELECT * FROM device_order_binding WHERE device_id=? " +
                "AND unbound_at IS NULL ORDER BY bound_at DESC LIMIT 1", deviceId);
    }

    public List<Map<String, String>> bindingHistory(String deviceId) {
        return rows("SELECT * FROM device_order_binding WHERE device_id=? ORDER BY bound_at DESC",
                deviceId);
    }

    /** 绑定 / 改绑：先解绑当前生效关系，再插入一条带订单快照的新关系。 */
    public String bindOrder(String deviceId, String orderId, String reason) {
        Map<String, String> o = order(orderId);
        if (o == null || device(deviceId) == null) return null;
        String id = uuid();
        long t = now();
        db.beginTransaction();
        try {
            ContentValues close = new ContentValues();
            close.put("unbound_at", t);
            close.put("reason", reason == null ? "改绑" : reason);
            db.update("device_order_binding", close,
                    "device_id=? AND unbound_at IS NULL", new String[]{deviceId});

            ContentValues v = new ContentValues();
            v.put("binding_id", id);
            v.put("device_id", deviceId);
            v.put("order_id", orderId);
            v.put("order_no_snapshot", o.getOrDefault("order_no", ""));
            v.put("customer_snapshot", o.getOrDefault("customer", ""));
            v.put("using_dept_snapshot", o.getOrDefault("using_dept", ""));
            v.put("sales_person_snapshot", o.getOrDefault("sales_person", ""));
            v.put("debug_person_snapshot", o.getOrDefault("debug_person", ""));
            v.put("bound_at", t);
            v.put("reason", reason == null ? "" : reason);
            v.put("bound_by", Session.name());
            v.put("source", Schema.SRC_MANUAL);
            db.insert("device_order_binding", null, v);
            db.setTransactionSuccessful();
            log("binding", id, "BIND", "", toJson(v),
                    "设备绑定订单 " + o.getOrDefault("order_no", ""));
            enqueue("binding", id, "CREATE", v);
            return id;
        } finally {
            db.endTransaction();
        }
    }

    public boolean unbindOrder(String deviceId, String reason) {
        ContentValues v = new ContentValues();
        v.put("unbound_at", now());
        v.put("reason", reason == null ? "手动解绑" : reason);
        int n = db.update("device_order_binding", v,
                "device_id=? AND unbound_at IS NULL", new String[]{deviceId});
        if (n == 0) return false;
        log("binding", deviceId, "UNBIND", "", toJson(v), "解除订单绑定");
        enqueue("binding", deviceId, "UPDATE", v);
        return true;
    }

    // ---------- 交接资料 ----------

    /** 只落本地（未上传）—— 兼容老调用。 */
    public String addDoc(String deviceId, String docType, String fileName, String filePath,
                         String mime, long size, String sha, String note) {
        return addDoc(deviceId, docType, fileName, filePath, mime, size, sha, note, "", "");
    }

    /**
     * 附件归档（V12）：同时记服务端文件号与资源路径。
     * resourcePath 是后端落盘的绝对路径（如 C:////Users////...////resource////photo////2026////12////xxx.jpg），
     * 大小屏 / 后台都能直接照着这个路径找文件；fileId 用于 App 带着令牌回下载。
     */
    public String addDoc(String deviceId, String docType, String fileName, String filePath,
                         String mime, long size, String sha, String note,
                         String fileId, String resourcePath) {
        Map<String, String> b = activeBinding(deviceId);
        String id = uuid();
        ContentValues v = new ContentValues();
        v.put("doc_id", id);
        v.put("device_id", deviceId);
        v.put("binding_id", b == null ? "" : b.get("binding_id"));
        v.put("doc_type", docType);
        v.put("file_name", fileName == null ? "" : fileName);
        v.put("file_path", filePath == null ? "" : filePath);
        v.put("mime", mime == null ? "" : mime);
        v.put("size_bytes", size);
        v.put("sha256", sha == null ? "" : sha);
        v.put("note", note == null ? "" : note);
        v.put("file_id", fileId == null ? "" : fileId);
        v.put("resource_path", resourcePath == null ? "" : resourcePath);
        v.put("uploaded_by", Session.name());
        v.put("uploaded_at", now());
        v.put("source", Schema.SRC_MANUAL);
        db.insert("handover_doc", null, v);
        log("doc", id, "CREATE", "", toJson(v), "归档交接资料：" + docType);
        enqueue("doc", id, "CREATE", v);
        return id;
    }

    /**
     * 软删除一条已归档附件（V15.8）。
     *
     * <p>「软」体现在三处：本机文件不删（归档证据还能找回）、服务端只置 deleted=1（同步队列发
     * DELETE，RuoYi 侧的 handover_doc 自带 deleted/rev，不做物理删除）、审计流水留一条 DELETE。
     * 本机行删掉是为了让列表与其它设备保持一致 —— 拉取到 DELETE 时各端也是这么处理的。
     */
    public boolean retireDoc(String docId) {
        if (docId == null || docId.isEmpty()) return false;
        Map<String, String> d = one("SELECT * FROM handover_doc WHERE doc_id=?", docId);
        if (d == null) return false;
        ContentValues v = new ContentValues();
        v.put("doc_id", docId);
        v.put("device_id", d.getOrDefault("device_id", ""));
        v.put("doc_type", d.getOrDefault("doc_type", ""));
        log("doc", docId, "DELETE", d.getOrDefault("device_id", ""), "",
                "删除附件：" + d.getOrDefault("file_name", "") + "（原件保留，服务端仅标记删除）");
        enqueue("doc", docId, "DELETE", v);
        db.delete("handover_doc", "doc_id=?", new String[]{docId});
        return true;
    }

    public List<Map<String, String>> docs(String deviceId) {
        return rows("SELECT * FROM handover_doc WHERE device_id=? ORDER BY uploaded_at DESC",
                deviceId);
    }

    // ---------- 调试记录 ----------

    public String addCommissioning(String deviceId, String debugPerson,
                                   String result, String summary) {
        Map<String, String> b = activeBinding(deviceId);
        String id = uuid();
        ContentValues v = new ContentValues();
        v.put("record_id", id);
        v.put("device_id", deviceId);
        v.put("binding_id", b == null ? "" : b.get("binding_id"));
        v.put("debug_person", debugPerson == null ? "" : debugPerson);
        v.put("order_no_snapshot", b == null ? "" : b.getOrDefault("order_no_snapshot", ""));
        v.put("using_dept_snapshot", b == null ? "" : b.getOrDefault("using_dept_snapshot", ""));
        v.put("result", result == null ? "PASS" : result);
        v.put("summary", summary == null ? "" : summary);
        v.put("finished_at", now());
        v.put("created_by", Session.name());
        v.put("created_at", now());
        db.insert("commissioning", null, v);
        log("commissioning", id, "CREATE", "", toJson(v), "登记调试结果");
        enqueue("commissioning", id, "CREATE", v);
        return id;
    }

    public List<Map<String, String>> commissioning(String deviceId) {
        return rows("SELECT * FROM commissioning WHERE device_id=? ORDER BY created_at DESC",
                deviceId);
    }

    // ---------- 售后工单 ----------

    public String addTicket(String deviceId, String issueType, String issue, String owner) {
        Map<String, String> b = activeBinding(deviceId);
        String id = uuid();
        ContentValues v = new ContentValues();
        v.put("ticket_id", id);
        // V15.16：工单号（人看/口头报的那串），一台设备可以有多张，各自一个号
        v.put("ticket_no", nextTicketNo());
        v.put("device_id", deviceId);
        v.put("order_no_snapshot", b == null ? "" : b.getOrDefault("order_no_snapshot", ""));
        v.put("issue_type", issueType == null ? "" : issueType);
        v.put("issue", issue == null ? "" : issue);
        v.put("owner", owner == null ? Session.name() : owner);
        v.put("status", "OPEN");
        v.put("opened_at", now());
        v.put("follow_up", "");
        v.put("created_by", Session.name());
        v.put("source", Schema.SRC_MANUAL);
        db.insert("aftersales", null, v);
        log("ticket", id, "CREATE", "", toJson(v), "新建售后工单");
        enqueue("ticket", id, "CREATE", v);
        return id;
    }

    /**
     * 生成下一个售后工单号：AS-20261214-001。
     *
     * <p>按天编号，当天已有几张就往下排。同一台设备可以多张工单，各自独立编号；
     * 号码在提交时于本地生成（离线不能开单，必须先在线），服务端只当普通字段存，不同端撞号概率极低，
     * 真撞了还有 ticket_id 兜底。
     */
    public String nextTicketNo() {
        String day = new java.text.SimpleDateFormat("yyyyMMdd", Locale.CHINA)
                .format(new java.util.Date(now()));
        String prefix = "AS-" + day + "-";
        int seq = 1;
        String no = prefix + String.format(Locale.CHINA, "%03d", seq);
        while (one("SELECT 1 AS x FROM aftersales WHERE ticket_no=?", no) != null) {
            seq++;
            no = prefix + String.format(Locale.CHINA, "%03d", seq);
        }
        return no;
    }

    /**
     * 给历史工单补编号（V15.16）：老版本开的工单 ticket_no 是空的。
     *
     * <p>按开单时间从早到晚补，幂等，进售后页前调一次即可。
     */
    public int ensureTicketNos() {
        List<Map<String, String>> list = rows(
                "SELECT ticket_id FROM aftersales WHERE ticket_no IS NULL OR ticket_no='' "
                        + "ORDER BY opened_at ASC");
        int n = 0;
        for (Map<String, String> t : list) {
            String no = nextTicketNo();
            ContentValues v = new ContentValues();
            v.put("ticket_no", no);
            db.update("aftersales", v, "ticket_id=?", new String[]{t.get("ticket_id")});
            ContentValues e = new ContentValues();
            e.put("ticket_id", t.get("ticket_id"));
            e.put("ticket_no", no);
            enqueue("ticket", t.get("ticket_id"), "UPDATE", e);
            n++;
        }
        return n;
    }

    public boolean appendFollowUp(String ticketId, String text) {        Map<String, String> t = one("SELECT * FROM aftersales WHERE ticket_id=?", ticketId);
        if (t == null) return false;
        String merged = t.getOrDefault("follow_up", "")
                + (t.getOrDefault("follow_up", "").isEmpty() ? "" : "\n")
                + "[" + fmt(now()) + " " + Session.name() + "] " + text;
        ContentValues v = new ContentValues();
        v.put("follow_up", merged);
        v.put("status", "PROCESSING");
        db.update("aftersales", v, "ticket_id=?", new String[]{ticketId});
        log("ticket", ticketId, "UPDATE", "", text, "追加售后跟踪记录");
        enqueue("ticket", ticketId, "UPDATE", v);
        return true;
    }

    public boolean closeTicket(String ticketId) {
        ContentValues v = new ContentValues();
        v.put("status", "CLOSED");
        v.put("closed_at", now());
        db.update("aftersales", v, "ticket_id=?", new String[]{ticketId});
        log("ticket", ticketId, "UPDATE", "", toJson(v), "关闭售后工单");
        enqueue("ticket", ticketId, "UPDATE", v);
        return true;
    }

    public List<Map<String, String>> tickets(String deviceId) {
        return rows("SELECT * FROM aftersales WHERE device_id=? ORDER BY opened_at DESC", deviceId);
    }

    public List<Map<String, String>> openTickets() {
        return rows("SELECT t.*, d.iot_id FROM aftersales t JOIN device d " +
                "ON d.device_id=t.device_id WHERE t.status!='CLOSED' " +
                "ORDER BY t.opened_at DESC LIMIT 200");
    }

    // ---------- 审计与统计 ----------

    public List<Map<String, String>> audit(String deviceId, int limit) {
        if (deviceId == null) {
            return rows("SELECT * FROM audit_log ORDER BY at DESC LIMIT " + limit);
        }
        return rows("SELECT * FROM audit_log WHERE entity_id=? " +
                "OR entity_id IN (SELECT binding_id FROM device_order_binding WHERE device_id=?) " +
                "OR entity_id IN (SELECT doc_id FROM handover_doc WHERE device_id=?) " +
                "OR entity_id IN (SELECT ticket_id FROM aftersales WHERE device_id=?) " +
                "ORDER BY at DESC LIMIT " + limit, deviceId, deviceId, deviceId, deviceId);
    }

    public Map<String, String> stats() {
        Map<String, String> s = new LinkedHashMap<>();
        s.put("total", one("SELECT COUNT(*) AS n FROM device").get("n"));
        s.put("normal", one("SELECT COUNT(*) AS n FROM device WHERE is_legacy=0").get("n"));
        s.put("legacy", one("SELECT COUNT(*) AS n FROM device WHERE is_legacy=1").get("n"));
        s.put("waiting", one("SELECT COUNT(*) AS n FROM device WHERE is_legacy=0 AND status IN " +
                "('INSTALLED','BOUND','COMMISSIONED','ACCEPTED')").get("n"));
        s.put("bound", one("SELECT COUNT(DISTINCT device_id) AS n FROM device_order_binding " +
                "WHERE unbound_at IS NULL").get("n"));
        s.put("orders", one("SELECT COUNT(*) AS n FROM orders").get("n"));
        s.put("tickets", one("SELECT COUNT(*) AS n FROM aftersales WHERE status!='CLOSED'").get("n"));
        s.put("scans", one("SELECT COUNT(*) AS n FROM scan_log").get("n"));
        s.put("component_missing", one("SELECT COUNT(*) AS n FROM device d WHERE " +
                "(SELECT COUNT(*) FROM device_component c WHERE c.device_id=d.device_id " +
                " AND c.status='CURRENT') < 5").get("n"));
        s.put("version_library", one("SELECT COUNT(*) AS n FROM software_version " +
                "WHERE status='ACTIVE'").get("n"));
        // V5：整机软件版本已取消，首页改看「待主管验收」「待指派负责人」
        s.put("pending_accept", one("SELECT COUNT(*) AS n FROM device d WHERE d.is_legacy=0 " +
                "AND d.status NOT IN ('SHIPPED','DELIVERED','SCRAPPED') " +
                "AND d.status!='ACCEPTED' AND NOT EXISTS (SELECT 1 FROM acceptance a " +
                " WHERE a.device_id=d.device_id AND a.result='PASS')").get("n"));
        s.put("pending_assign", one("SELECT COUNT(*) AS n FROM device d WHERE d.is_legacy=0 " +
                "AND d.status NOT IN ('SHIPPED','DELIVERED','SCRAPPED') " +
                "AND NOT EXISTS (SELECT 1 FROM assignment a WHERE a.device_id=d.device_id " +
                " AND a.kind='DELIVERY' AND a.status='ACTIVE')").get("n"));
        s.put("assignments", one("SELECT COUNT(*) AS n FROM assignment WHERE status='ACTIVE'").get("n"));
        s.put("pending_sync", one("SELECT COUNT(*) AS n FROM sync_queue WHERE synced_at IS NULL").get("n"));
        return s;
    }

    /** 导出全部业务数据为 JSON（管理员/销售可用，导出动作本身留痕）。 */
    public String exportAll() {
        JSONObject root = new JSONObject();
        String[] tables = {"app_user", "catalog_type", "accessory", "orders", "device",
                "iot_id_alias", "device_event", "scan_log", "device_order_binding",
                "handover_doc", "commissioning", "shipment", "aftersales", "audit_log",
                "sync_queue", "component_catalog", "device_component", "component_compat",
                "software_version", "acceptance", "assignment"};
        try {
            root.put("exported_at", fmt(now()));
            root.put("source", "HeaderRegistry/1.0 本机导出");
            for (String t : tables) {
                JSONArray arr = new JSONArray();
                for (Map<String, String> row : rows("SELECT * FROM " + t)) {
                    JSONObject o = new JSONObject();
                    for (Map.Entry<String, String> e : row.entrySet()) o.put(e.getKey(), e.getValue());
                    arr.put(o);
                }
                root.put(t, arr);
            }
        } catch (JSONException e) {
            return "{\"error\":\"" + e.getMessage() + "\"}";
        }
        log("data", "ALL", "EXPORT", "", "", "导出全量 JSON");
        return root.toString();
    }

    // ==================== V2：账号 / 目录 / 三段流程 / 刷新管理 ====================

    // ---------- 用户注册与审批 ----------

    public boolean hasAnyUser() {
        Map<String, String> m = one("SELECT COUNT(*) AS n FROM app_user");
        return m != null && !"0".equals(m.get("n"));
    }

    public List<Map<String, String>> users() {
        return rows("SELECT * FROM app_user ORDER BY created_at DESC");
    }

    public Map<String, String> userByName(String username) {
        return one("SELECT * FROM app_user WHERE username=?", username);
    }

    public Map<String, String> userById(String id) {
        return one("SELECT * FROM app_user WHERE user_id=?", id);
    }

    public Map<String, String> userByLogin(String username, String pwdHash) {
        Map<String, String> u = one("SELECT * FROM app_user WHERE username=? AND password_hash=? " +
                "AND status='ACTIVE'", username, pwdHash);
        if (u != null) return u;
        // 支持用中文角色名登录演示账号：总监 / 主管 / 技术员 / 客户
        String alias = ROLE_ALIAS.get(username);
        if (alias == null) return null;
        return one("SELECT * FROM app_user WHERE username=? AND password_hash=? " +
                "AND status='ACTIVE'", alias, pwdHash);
    }

    /** 中文角色名 → 演示账号映射。 */
    private static final java.util.Map<String, String> ROLE_ALIAS = new java.util.HashMap<>();
    static {
        ROLE_ALIAS.put("总监", "super");
        ROLE_ALIAS.put("主管", "admin");
        ROLE_ALIAS.put("技术员", "tech");
        ROLE_ALIAS.put("客户", "public");
        ROLE_ALIAS.put("公开账户", "public");
    }

    /** 把「总监 / 主管 / 技术员 / 客户」这类中文别名换成真实账号名，其它原样返回。 */
    public static String resolveAccount(String input) {
        if (input == null) return "";
        String s = input.trim();
        String alias = ROLE_ALIAS.get(s);
        return alias == null ? s : alias;
    }

    /** 公开账户注册即生效；技术员 / 主管需总监审批。返回 user_id，重名返回 null。 */
    public String createUser(String username, String name, String pwdHash, String role) {
        if (username == null || username.trim().isEmpty()) return null;
        username = username.trim();
        if (userByName(username) != null) return null;
        String id = uuid();
        String status = Schema.R_PUBLIC.equals(role) ? Schema.U_ACTIVE : Schema.U_PENDING;
        ContentValues v = new ContentValues();
        v.put("user_id", id);
        v.put("username", username);
        v.put("name", name == null || name.trim().isEmpty() ? username : name.trim());
        v.put("password_hash", pwdHash);
        v.put("role", role);
        v.put("status", status);
        v.put("created_at", now());
        db.insert("app_user", null, v);
        log("user", id, "REGISTER", "", "", "注册 " + username + "（"
                + Schema.roleLabel(role) + "）"
                + (Schema.U_PENDING.equals(status) ? "，待总监审批" : "，公开账户免审批"));
        enqueue("user", id, "CREATE", v);
        return id;
    }

    /** 首次启动引导：创建唯一总监账号。 */
    public String createFirstSuper(String username, String name, String pwdHash) {
        if (hasAnyUser()) return null;
        if (username == null || username.trim().isEmpty()) return null;
        String id = uuid();
        ContentValues v = new ContentValues();
        v.put("user_id", id);
        v.put("username", username.trim());
        v.put("name", name == null || name.trim().isEmpty() ? username.trim() : name.trim());
        v.put("password_hash", pwdHash);
        v.put("role", Schema.R_SUPER);
        v.put("status", Schema.U_ACTIVE);
        v.put("created_at", now());
        db.insert("app_user", null, v);
        log("user", id, "INIT", "", "", "首次启动创建总监账号 " + username.trim());
        // V9.1：账号也要上行，服务端按 username 合并，这样多台机器 + 后台看到的是同一套人
        enqueue("user", id, "CREATE", v);
        return id;
    }

    public boolean approveUser(String uid, String role) {
        ContentValues v = new ContentValues();
        v.put("status", Schema.U_ACTIVE);
        v.put("role", role);
        v.put("approved_by", Session.name());
        int n = db.update("app_user", v, "user_id=?", new String[]{uid});
        if (n == 0) return false;
        log("user", uid, "APPROVE", "", "", "批准账号，角色 " + Schema.roleLabel(role));
        enqueueUser(uid);        // 账号表以服务器为准，改完必须上行
        return true;
    }

    /**
     * 改账号显示名（V15.27）：只有总监能在「账号审批」里改。返回 null=成功，否则是给人看的原因。
     */
    public String renameUser(String uid, String newName) {
        String name = newName == null ? "" : newName.trim();
        if (name.isEmpty()) return "名字不能为空";
        if (name.length() > 20) return "名字最多 20 个字";
        ContentValues v = new ContentValues();
        v.put("name", name);
        int n = db.update("app_user", v, "user_id=?", new String[]{uid});
        if (n == 0) return "本机没有这个账号";
        log("user", uid, "RENAME", "", name, "账号显示名改为 " + name);
        enqueueUser(uid);
        return null;
    }

    /**
     * 改登录用户名（V15.27）：只有总监能用。
     *
     * <p>注意：服务端 app_user 是按 username 合并的，改名后等于换了个账号往上推，
     * 旧用户名的服务端行会留在那儿不动；本机登录状态里存的还是旧名字，需重新登录。
     */
    public String renameUsername(String uid, String newUsername) {
        String u = newUsername == null ? "" : newUsername.trim();
        if (u.isEmpty()) return "用户名不能为空";
        if (u.length() < 3 || u.length() > 20) return "用户名要 3–20 位";
        if (!u.matches("[A-Za-z0-9_.@-]+")) return "用户名只能用字母 / 数字 / _ . @ -";
        Map<String, String> exists = userByName(u);
        if (exists != null && !uid.equals(exists.get("user_id"))) {
            return "用户名「" + u + "」已被占用";
        }
        ContentValues v = new ContentValues();
        v.put("username", u);
        int n = db.update("app_user", v, "user_id=?", new String[]{uid});
        if (n == 0) return "本机没有这个账号";
        log("user", uid, "RENAME", "", u, "登录用户名改为 " + u);
        enqueueUser(uid);
        return null;
    }

    public boolean setUserStatus(String uid, String status) {
        ContentValues v = new ContentValues();
        v.put("status", status);
        int n = db.update("app_user", v, "user_id=?", new String[]{uid});
        if (n == 0) return false;
        log("user", uid, "STATUS", "", "", "账号状态改为 " + status);
        enqueueUser(uid);
        return true;
    }

    /**
     * 把账号整行快照入队，供 `sync/push` 上行。
     *
     * 服务端的 app_user 走「按 username 合并」，所以 payload 里必须有 username；
     * 不带 user_id 也能落库，但带上便于服务端回执与本地 rev 对账。
     */
    private void enqueueUser(String uid) {
        Map<String, String> u = one("SELECT user_id, username, name, role, status, " +
                "password_hash, approved_by FROM app_user WHERE user_id=?", uid);
        if (u == null) return;
        ContentValues v = new ContentValues();
        v.put("user_id", u.get("user_id"));
        v.put("username", u.get("username"));
        v.put("name", u.get("name"));
        v.put("role", u.get("role"));
        v.put("status", u.get("status"));
        v.put("password_hash", u.getOrDefault("password_hash", ""));
        v.put("approved_by", u.getOrDefault("approved_by", ""));
        enqueue("app_user", uid, "UPDATE", v);
    }

    /** 一键载入演示账号与预置目录，方便现场立刻体验全流程。口令统一 123456。 */
    public void seedDemoUsers() {
        String[][] d = {
                {"super", "周总监", Schema.R_SUPER},
                {"admin", "李主管", Schema.R_ADMIN},
                {"tech", "张技术", Schema.R_TECH},
                {"public", "体验客户", Schema.R_PUBLIC}
        };
        String h = Session.hash("123456");
        for (String[] x : d) {
            Map<String, String> exist = userByName(x[0]);
            if (exist != null) {
                // 已存在就校正角色（旧版本把 public 写成过 TECH）
                if (!x[2].equals(exist.getOrDefault("role", ""))) {
                    ContentValues fix = new ContentValues();
                    fix.put("role", x[2]);
                    fix.put("name", x[1]);
                    db.update("app_user", fix, "username=?", new String[]{x[0]});
                    log("user", exist.get("user_id"), "UPDATE", "", "",
                            "载入演示账号时校正角色：" + x[0] + " → " + x[2]);
                }
                continue;
            }
            ContentValues v = new ContentValues();
            v.put("user_id", uuid());
            v.put("username", x[0]);
            v.put("name", x[1]);
            v.put("password_hash", h);
            v.put("role", x[2]);
            v.put("status", Schema.U_ACTIVE);
            v.put("created_at", now());
            db.insert("app_user", null, v);
            enqueue("user", v.getAsString("user_id"), "CREATE", v);
        }
        pruneSeededHeaderModels(); // 型号按参数即时生成，不再预置 84 行清单
        Map<String, String> m2 = one("SELECT COUNT(*) AS n FROM accessory");
        if (m2 != null && "0".equals(m2.get("n"))) {
            String[][] a = {
                    {"触摸屏", "TP-07i", "7 寸工业触摸屏"},
                    {"物联模块", "IOT-4G", "4G 通讯模组"},
                    {"支架组件", "BR-A1", "可调角度支架"},
                    {"编码器", "EN-1024", "1024 线增量编码器"}
            };
            for (String[] x : a) {
                ContentValues v = new ContentValues();
                v.put("acc_id", uuid());
                v.put("name", x[0]); v.put("model", x[1]); v.put("spec", x[2]);
                v.put("image_path", ""); v.put("active", 1);
                v.put("created_by", "演示数据"); v.put("created_at", now());
                db.insert("accessory", null, v);
            }
        }
        seedComponentCatalog();
        seedSoftwareVersions();
        log("data", "DEMO", "SEED", "", "",
                "载入演示账号、类型配件目录、五大部件型号库与主管登记的软件版本库");
    }

    // ---------- 型号与配件目录（V10 拆成四个子页面，共用一套取数 / 存数）----------

    /** 四个子页面的数据种类：标头类型 / 配件 / 核心部件型号 / 版本兼容规则。 */
    public static final String KIND_TYPE = "TYPE";
    public static final String KIND_ACC = "ACC";
    public static final String KIND_COMP = "COMP";
    public static final String KIND_RULE = "RULE";

    /** 种类 → 表名，四个子页面只认这一个映射，避免各页面各写一份。 */
    public static String catalogTable(String kind) {
        if (KIND_ACC.equals(kind)) return "accessory";
        if (KIND_COMP.equals(kind)) return "component_catalog";
        if (KIND_RULE.equals(kind)) return "component_compat";
        return "catalog_type";
    }

    /** 种类 → 主键列。 */
    public static String catalogPk(String kind) {
        if (KIND_ACC.equals(kind)) return "acc_id";
        if (KIND_COMP.equals(kind)) return "catalog_id";
        if (KIND_RULE.equals(kind)) return "rule_id";
        return "type_id";
    }

    /**
     * 取某一个子页面的条目。
     *
     * 排序口径：手工填了排序号的排前面（越小越前），没填的按名称 / 型号兜底，
     * 这样「临时加的一条」不会莫名插到最上面。
     */
    public List<Map<String, String>> catalogEntries(String kind, boolean onlyActive) {
        String table = catalogTable(kind);
        String where = onlyActive ? " WHERE active=1" : "";
        boolean grouped = KIND_COMP.equals(kind) || KIND_RULE.equals(kind);
        String order = grouped
                ? " ORDER BY category, CASE WHEN sort_no=0 THEN 1 ELSE 0 END, sort_no, model"
                : " ORDER BY CASE WHEN sort_no=0 THEN 1 ELSE 0 END, sort_no, name";
        if (!onlyActive) order = order.replace(" ORDER BY ", " ORDER BY active DESC, ");
        return rows("SELECT * FROM " + table + where + order);
    }

    /** 子页面计数：启用 / 停用分别多少条。 */
    public int catalogCount(String kind, boolean onlyActive) {
        Map<String, String> m = one("SELECT COUNT(*) AS n FROM " + catalogTable(kind)
                + (onlyActive ? " WHERE active=1" : " WHERE active=0"));
        return m == null ? 0 : num(m.get("n"));
    }

    public List<Map<String, String>> catalogTypes() {
        return catalogEntries(KIND_TYPE, true);
    }

    public List<Map<String, String>> accessories() {
        return catalogEntries(KIND_ACC, true);
    }

    public Map<String, String> catalogItem(boolean isType, String id) {
        return catalogItem(isType ? KIND_TYPE : KIND_ACC, id);
    }

    public Map<String, String> catalogItem(String kind, String id) {
        return one("SELECT * FROM " + catalogTable(kind) + " WHERE " + catalogPk(kind) + "=?", id);
    }

    /** 标头类型 / 配件的存盘：名称必填，排序号留空按 0（名称排序）。 */
    public String saveCatalogEntry(String kind, String id, String name, String model,
                                   String spec, String imagePath, int sortNo) {
        if (name == null || name.trim().isEmpty()) return null;
        String table = catalogTable(kind);
        String pk = catalogPk(kind);
        boolean isType = !KIND_ACC.equals(kind);
        ContentValues v = new ContentValues();
        v.put("name", name.trim());
        v.put("model", model == null ? "" : model.trim());
        v.put("spec", spec == null ? "" : spec.trim());
        v.put("image_path", imagePath == null ? "" : imagePath);
        v.put("sort_no", sortNo);
        v.put("active", 1);
        if (id == null || id.isEmpty()) {
            id = uuid();
            v.put(pk, id);
            v.put("created_by", Session.name());
            v.put("created_at", now());
            db.insert(table, null, v);
            log("catalog", id, "CREATE", "", toJson(v),
                    "新增" + (isType ? "标头类型" : "配件") + "：" + name);
        } else {
            v.put("updated_by", Session.name());
            v.put("updated_at", now());
            db.update(table, v, pk + "=?", new String[]{id});
            log("catalog", id, "UPDATE", "", toJson(v),
                    "编辑" + (isType ? "标头类型" : "配件") + "：" + name);
        }
        enqueue("catalog", id, "UPSERT", v);
        return id;
    }

    /** 兼容旧调用：不排序号。 */
    public String saveCatalogItem(boolean isType, String id, String name, String model,
                                  String spec, String imagePath) {
        return saveCatalogEntry(isType ? KIND_TYPE : KIND_ACC, id, name, model, spec,
                imagePath, 0);
    }

    /** 停用 / 恢复统一入口：停用不删行，恢复后条目回到列表。 */
    public boolean setCatalogActive(String kind, String id, boolean active) {
        ContentValues v = new ContentValues();
        v.put("active", active ? 1 : 0);
        v.put("updated_by", Session.name());
        v.put("updated_at", now());
        int n = db.update(catalogTable(kind), v, catalogPk(kind) + "=?", new String[]{id});
        if (n == 0) return false;
        log("catalog", id, active ? "ENABLE" : "DISABLE", "", "",
                (active ? "恢复" : "停用") + "目录项");
        return true;
    }

    public boolean disableCatalogItem(boolean isType, String id) {
        return setCatalogActive(isType ? KIND_TYPE : KIND_ACC, id, false);
    }

    /** 把选中的配件写成登记当时的快照（名称 + 型号），目录日后改了不影响历史。 */
    public String buildAccessorySnapshot(List<String> accIds) {
        JSONArray arr = new JSONArray();
        try {
            for (String aid : accIds) {
                Map<String, String> a = catalogItem(false, aid);
                if (a == null) continue;
                JSONObject o = new JSONObject();
                o.put("acc_id", aid);
                o.put("name", a.getOrDefault("name", ""));
                o.put("model", a.getOrDefault("model", ""));
                arr.put(o);
            }
        } catch (JSONException ignored) {}
        return arr.toString();
    }

    public static String accessoryText(String json) {
        if (json == null || json.isEmpty()) return "无";
        StringBuilder sb = new StringBuilder();
        try {
            JSONArray arr = new JSONArray(json);
            for (int i = 0; i < arr.length(); i++) {
                JSONObject o = arr.getJSONObject(i);
                if (sb.length() > 0) sb.append("、");
                sb.append(o.optString("name", "")).append(" ").append(o.optString("model", ""));
            }
        } catch (Exception e) { return json; }
        return sb.length() == 0 ? "无" : sb.toString();
    }

    /** 配件快照里的 acc_id 列表，用于「勾选配件」时回显当前已选的几项。 */
    public static List<String> accessoryIds(String json) {
        List<String> out = new java.util.ArrayList<>();
        if (json == null || json.isEmpty()) return out;
        try {
            JSONArray arr = new JSONArray(json);
            for (int i = 0; i < arr.length(); i++) {
                JSONObject o = arr.getJSONObject(i);
                String id = o.optString("acc_id", "");
                if (!id.isEmpty()) out.add(id);
            }
        } catch (Exception ignored) {}
        return out;
    }

    /**
     * 档案里补选标头类型 / 配件（V10.2）。
     *
     * 业务上「用哪个标头、配哪些配件」由总监定：登记时技术员可能先扫机身码把机器建出来，
     * 类型和配件事后才定；也可能目录里当时还没有这个型号。所以这里是单独的一步，
     * 传 null 表示这一项不动。改完写事件 + 审计，档案里的型号快照同步刷新。
     */
    public boolean setDeviceCatalog(String deviceId, String typeId, String accSnapshot) {
        Map<String, String> d = one("SELECT * FROM device WHERE device_id=?", deviceId);
        if (d == null) return false;
        ContentValues v = new ContentValues();
        StringBuilder note = new StringBuilder();
        if (typeId != null) {
            Map<String, String> t = typeId.isEmpty() ? null : catalogItem(true, typeId);
            v.put("type_id", typeId);
            v.put("type_name_snapshot", t == null ? "" : t.getOrDefault("name", ""));
            v.put("type_model_snapshot", t == null ? "" : t.getOrDefault("model", ""));
            if (t != null && !t.getOrDefault("model", "").isEmpty()) {
                v.put("model", t.getOrDefault("model", ""));
            }
            note.append("标头类型 ").append(t == null ? "清空"
                    : t.getOrDefault("name", "") + " " + t.getOrDefault("model", ""));
        }
        if (accSnapshot != null) {
            v.put("accessory_snapshot", accSnapshot);
            if (note.length() > 0) note.append("；");
            note.append("配件 ").append(accessoryText(accSnapshot));
        }
        // device 表没有 updated_by 列（谁改的看审计流水 / 事件记录），这里只更新时间
        v.put("updated_at", now());
        db.update("device", v, "device_id=?", new String[]{deviceId});
        insertEvent(deviceId, Schema.E_CATALOG, "总监补选标头类型 / 配件", note.toString(), now());
        log("device", deviceId, "CATALOG", "", toJson(v), "补选：" + note);
        enqueue("device", deviceId, "UPDATE", v);
        return true;
    }

    // ---------- 设备身份：别名 / 事件 / 系统刷新 ----------

    /** 扫码查设备：先查当前物联ID，再查历史别名，命中任一都回同一主档。 */
    public Map<String, String> deviceByIotOrAlias(String iot) {
        if (iot == null || iot.trim().isEmpty()) return null;
        Map<String, String> d = deviceByIot(iot.trim());
        if (d != null) return d;
        Map<String, String> a = one("SELECT device_id FROM iot_id_alias WHERE iot_id=?", iot.trim());
        return a == null ? null : device(a.get("device_id"));
    }

    public Map<String, String> deviceByPlate(String plate) {
        return one("SELECT * FROM device WHERE plate_no=? LIMIT 1",
                plate == null ? "" : plate.trim());
    }

    public List<Map<String, String>> aliases(String deviceId) {
        return rows("SELECT * FROM iot_id_alias WHERE device_id=? ORDER BY created_at DESC", deviceId);
    }

    public List<Map<String, String>> events(String deviceId) {
        return rows("SELECT * FROM device_event WHERE device_id=? ORDER BY at DESC LIMIT 60", deviceId);
    }

    public Map<String, String> docById(String docId) {
        return one("SELECT * FROM handover_doc WHERE doc_id=?", docId);
    }

    private void insertAlias(String deviceId, String iot, String note, int current, long t) {
        if (iot == null || iot.trim().isEmpty()) return;
        Map<String, String> ex = one("SELECT alias_id FROM iot_id_alias WHERE iot_id=?", iot.trim());
        if (ex != null) return;
        ContentValues v = new ContentValues();
        v.put("alias_id", uuid());
        v.put("device_id", deviceId);
        v.put("iot_id", iot.trim());
        v.put("is_current", current);
        v.put("note", note == null ? "" : note);
        v.put("created_at", t);
        v.put("created_by", Session.name());
        db.insert("iot_id_alias", null, v);
    }

    private String insertEvent(String deviceId, String type, String title, String detail, long t) {
        String id = uuid();
        ContentValues v = new ContentValues();
        v.put("event_id", id);
        v.put("device_id", deviceId);
        v.put("event_type", type);
        v.put("title", title == null ? "" : title);
        v.put("detail", detail == null ? "" : detail);
        v.put("at", t);
        v.put("by_name", Session.name());
        v.put("role", Session.role());
        db.insert("device_event", null, v);
        return id;
    }

    // ---------- V7 复机申请：技术员先申请，主管 / 总监批准后才能复机 ----------

    /** 技术员对某台设备提交复机申请（PENDING）。返回 req_id；同设备已有待审批申请时返回 null。 */
    public String requestRefresh(String deviceId, String reason) {
        Map<String, String> d = device(deviceId);
        if (d == null) return null;
        Map<String, String> dup = one("SELECT * FROM refresh_request " +
                "WHERE device_id=? AND status='PENDING' LIMIT 1", deviceId);
        if (dup != null) return dup.get("req_id");
        String id = uuid();
        ContentValues v = new ContentValues();
        v.put("req_id", id);
        v.put("device_id", deviceId);
        v.put("device_iot", d.getOrDefault("iot_id", ""));
        v.put("reason", reason == null ? "" : reason.trim());
        v.put("status", Schema.RR_PENDING);
        v.put("requested_by", Session.name());
        v.put("requested_by_id", Session.id());
        v.put("requested_at", now());
        db.insert("refresh_request", null, v);
        log("refresh_request", id, "REQUEST", "", "PENDING",
                "复机申请：" + d.getOrDefault("iot_id", "") + "（等待主管 / 总监审批）");
        enqueue("refresh_request", id, "UPSERT", v);
        return id;
    }

    /** 该设备最近一条「已批准但还没用于复机」的申请；没有则返回 null。 */
    public Map<String, String> approvedRefreshRequest(String deviceId) {
        return one("SELECT * FROM refresh_request WHERE device_id=? AND status='APPROVED' " +
                "ORDER BY reviewed_at DESC LIMIT 1", deviceId);
    }

    /** 该设备当前待审批的申请（有则说明不用重复提）。 */
    public Map<String, String> pendingRefreshRequest(String deviceId) {
        return one("SELECT * FROM refresh_request WHERE device_id=? AND status='PENDING' " +
                "ORDER BY requested_at DESC LIMIT 1", deviceId);
    }

    /** 待审批的复机申请清单（主管 / 总监审批页用）。 */
    public List<Map<String, String>> pendingRefreshRequests() {
        return rows("SELECT * FROM refresh_request WHERE status='PENDING' ORDER BY requested_at");
    }

    /** 待审批数量，供首页角标 / 待办提醒。 */
    public String pendingRefreshCount() {
        return scalar("SELECT * FROM refresh_request WHERE status='PENDING'");
    }

    /** 主管 / 总监审批：approved=true 通过，否则驳回。写审计。 */
    /** 审批是否已处理完（用来判断草稿提交是否真的生效）。 */
    public boolean isRefreshRequestHandled(String reqId) {
        Map<String, String> r = one("SELECT status FROM refresh_request WHERE req_id=?", reqId);
        return r != null && !Schema.RR_PENDING.equals(r.get("status"));
    }

    public void reviewRefreshRequest(String reqId, boolean approved, String note) {
        Map<String, String> r = one("SELECT * FROM refresh_request WHERE req_id=?", reqId);
        if (r == null || !Schema.RR_PENDING.equals(r.get("status"))) return;
        ContentValues v = new ContentValues();
        v.put("status", approved ? Schema.RR_APPROVED : Schema.RR_REJECTED);
        v.put("reviewed_by", Session.name());
        v.put("reviewed_at", now());
        v.put("review_note", note == null ? "" : note.trim());
        db.update("refresh_request", v, "req_id=?", new String[]{reqId});
        log("refresh_request", reqId, approved ? "APPROVE" : "REJECT",
                "PENDING", approved ? "APPROVED" : "REJECTED",
                "复机申请审批：" + r.getOrDefault("device_iot", "")
                        + (note == null || note.trim().isEmpty() ? "" : " · " + note.trim()));
        enqueue("refresh_request", reqId, "UPSERT", v);
    }

    /** 复机登记提交成功后，把已批准的申请标记为已使用。 */
    public void consumeRefreshRequest(String reqId) {
        if (reqId == null || reqId.isEmpty()) return;
        Map<String, String> r = one("SELECT * FROM refresh_request WHERE req_id=?", reqId);
        if (r == null || !Schema.RR_APPROVED.equals(r.get("status"))) return;
        ContentValues v = new ContentValues();
        v.put("status", Schema.RR_USED);
        db.update("refresh_request", v, "req_id=?", new String[]{reqId});
        log("refresh_request", reqId, "CONSUME", "APPROVED", "USED",
                "已按批准完成复机登记：" + r.getOrDefault("device_iot", ""));
        enqueue("refresh_request", reqId, "UPSERT", v);
    }

    // ---------- V8 型号图片库：按型号上传设备图片，选型成功后显示对应图片 ----------

    /** 某型号的图片清单（seq 小的在前，seq=0 为主图）。 */
    public List<Map<String, String>> modelPhotos(String modelCode) {
        if (modelCode == null || modelCode.trim().isEmpty()) return new ArrayList<>();
        return rows("SELECT * FROM model_photo WHERE model_code=? AND active=1 " +
                "ORDER BY seq, uploaded_at", modelCode.trim());
    }

    /** 某型号的主图（选型成功后第一眼看到的图）；没有则返回 null。 */
    public Map<String, String> primaryModelPhoto(String modelCode) {
        if (modelCode == null || modelCode.trim().isEmpty()) return null;
        return one("SELECT * FROM model_photo WHERE model_code=? AND active=1 " +
                "ORDER BY seq, uploaded_at LIMIT 1", modelCode.trim());
    }

    public String modelPhotoCount(String modelCode) {
        return scalar("SELECT * FROM model_photo WHERE model_code=? AND active=1",
                modelCode == null ? "" : modelCode.trim());
    }

    /** 上传一张型号图片：先传的自动成为主图，并回写目录的 image_path。 */
    public String addModelPhoto(String modelCode, String modelName,
                                AttachmentHelper.Info info, String note) {
        if (modelCode == null || modelCode.trim().isEmpty() || info == null) return null;
        String code = modelCode.trim();
        int n = 0;
        try { n = Integer.parseInt(modelPhotoCount(code)); } catch (Exception ignored) {}
        String id = uuid();
        ContentValues v = new ContentValues();
        v.put("photo_id", id);
        v.put("model_code", code);
        v.put("model_name", modelName == null ? "" : modelName.trim());
        v.put("file_path", info.path == null ? "" : info.path);
        v.put("file_name", info.name == null ? "" : info.name);
        v.put("file_sha256", info.sha256 == null ? "" : info.sha256);
        v.put("file_size", info.size);
        v.put("note", note == null ? "" : note.trim());
        v.put("seq", n);
        v.put("active", 1);
        v.put("uploaded_by", Session.name());
        v.put("uploaded_by_id", Session.id());
        v.put("uploaded_at", now());
        db.insert("model_photo", null, v);
        if (n == 0) {
            ContentValues up = new ContentValues();
            up.put("image_path", v.getAsString("file_path"));
            db.update("catalog_type", up, "model=?", new String[]{code});
        }
        log("model_photo", id, "UPLOAD", "", code,
                "上传型号图片：" + code + "（第 " + (n + 1) + " 张"
                        + (note == null || note.trim().isEmpty() ? "" : " · " + note.trim()) + "）");
        enqueue("model_photo", id, "UPSERT", v);
        return id;
    }

    /** 停用一张型号图片（只停用不物理删除，历史可追溯）；主图被停用时自动顺延下一张。 */
    public void deleteModelPhoto(String photoId) {
        if (photoId == null || photoId.isEmpty()) return;
        Map<String, String> p = one("SELECT * FROM model_photo WHERE photo_id=?", photoId);
        if (p == null || "0".equals(p.get("active"))) return;
        ContentValues v = new ContentValues();
        v.put("active", 0);
        db.update("model_photo", v, "photo_id=?", new String[]{photoId});
        Map<String, String> next = primaryModelPhoto(p.get("model_code"));
        ContentValues up = new ContentValues();
        up.put("image_path", next == null ? "" : next.getOrDefault("file_path", ""));
        db.update("catalog_type", up, "model=?", new String[]{p.get("model_code")});
        log("model_photo", photoId, "DISABLE", p.get("model_code"), "",
                "停用型号图片：" + p.getOrDefault("model_code", "")
                        + "（还剩 " + modelPhotoCount(p.get("model_code")) + " 张）");
        enqueue("model_photo", photoId, "UPSERT", v);
    }

    /** 删错了彻底删除：删行 + 删文件；主图被删则顺延下一张。 */
    public boolean removeModelPhotoForever(String photoId) {
        if (photoId == null || photoId.isEmpty()) return false;
        Map<String, String> p = one("SELECT * FROM model_photo WHERE photo_id=?", photoId);
        if (p == null) return false;
        String path = p.getOrDefault("file_path", "");
        db.delete("model_photo", "photo_id=?", new String[]{photoId});
        if (!path.isEmpty()) {
            try { new java.io.File(path).delete(); } catch (Exception ignored) {}
        }
        Map<String, String> next = primaryModelPhoto(p.get("model_code"));
        ContentValues up = new ContentValues();
        up.put("image_path", next == null ? "" : next.getOrDefault("file_path", ""));
        db.update("catalog_type", up, "model=?", new String[]{p.get("model_code")});
        log("model_photo", photoId, "DELETE", p.getOrDefault("model_code", ""), "",
                "删除型号图片：" + p.getOrDefault("model_code", "")
                        + "（还剩 " + modelPhotoCount(p.get("model_code")) + " 张）");
        ContentValues del = new ContentValues();
        del.put("photo_id", photoId);
        del.put("model_code", p.getOrDefault("model_code", ""));
        enqueue("model_photo", photoId, "DELETE", del);
        return true;
    }

    /** 图片库列表：型号 + 图数 + 封面图。photos=0 的型号也能列出来（提示补图）。 */
    public List<Map<String, String>> modelPhotoLibrary() {
        return rows("SELECT c.model AS model, MAX(c.name) AS name, " +
                "(SELECT COUNT(*) FROM model_photo p " +
                "   WHERE p.model_code=c.model AND p.active=1) AS photos, " +
                "(SELECT p.file_path FROM model_photo p " +
                "   WHERE p.model_code=c.model AND p.active=1 " +
                "   ORDER BY p.seq, p.uploaded_at LIMIT 1) AS cover " +
                "FROM catalog_type c WHERE c.active=1 AND COALESCE(c.model,'')<>'' " +
                "GROUP BY c.model ORDER BY photos DESC, c.model");
    }

    /** 供首页提示：已有图的型号数 / 型号总数。 */
    public String[] modelPhotoStats() {
        String withPhoto = scalar("SELECT * FROM (SELECT DISTINCT model_code FROM model_photo " +
                "WHERE active=1)");
        String total = scalar("SELECT * FROM (SELECT DISTINCT model FROM catalog_type " +
                "WHERE active=1 AND COALESCE(model,'')<>'')");
        return new String[]{withPhoto, total};
    }

    /**
     * 系统刷新 / 复机登记：绝不新建设备档案。
     * 若物联ID 变了，旧码降级为历史别名、新码成为当前值，刷新次数 +1，全部写事件与审计。
     */
    public boolean applyRefresh(String deviceId, String newIot, String fwBefore,
                                String fwAfter, String reason, String checklist) {
        Map<String, String> d = device(deviceId);
        if (d == null) return false;
        String oldIot = d.getOrDefault("iot_id", "");
        long t = now();
        boolean changed = newIot != null && !newIot.trim().isEmpty()
                && !newIot.trim().equals(oldIot);
        int count = 0;
        try { count = Integer.parseInt(d.getOrDefault("refresh_count", "0")); }
        catch (NumberFormatException ignored) {}
        db.beginTransaction();
        try {
            if (changed) {
                Map<String, String> clash = deviceByIotOrAlias(newIot.trim());
                if (clash != null && !deviceId.equals(clash.get("device_id"))) return false;
                db.execSQL("UPDATE iot_id_alias SET is_current=0 WHERE device_id=?",
                        new Object[]{deviceId});
            }
            ContentValues ch = new ContentValues();
            if (changed) ch.put("iot_id", newIot.trim());
            // 软件版本为选填：留空时保留原值，不把历史版本清掉
            if (fwAfter != null && !fwAfter.trim().isEmpty()) {
                ch.put("fw_version", fwAfter.trim());
            }
            ch.put("refresh_count", count + 1);
            ch.put("last_refresh_at", t);
            ch.put("updated_at", t);
            db.update("device", ch, "device_id=?", new String[]{deviceId});
            if (changed) {
                insertAlias(deviceId, oldIot, "刷新前物联ID", 0, t);
                insertAlias(deviceId, newIot.trim(), "刷新后物联ID", 1, t);
                insertEvent(deviceId, Schema.E_ALIAS, "物联ID 变更",
                        oldIot + " → " + newIot.trim() + "（同一台设备，档案未重建）", t);
            }
            String eid = insertEvent(deviceId, Schema.E_REFRESH, "系统刷新 / 复机登记",
                    "固件 " + (fwBefore == null ? "" : fwBefore) + " → "
                            + (fwAfter == null ? "" : fwAfter) + "；" + (reason == null ? "" : reason), t);
            ContentValues ck = new ContentValues();
            ck.put("checklist", checklist == null ? "" : checklist);
            ck.put("old_iot_id", oldIot);
            ck.put("new_iot_id", changed ? newIot.trim() : oldIot);
            ck.put("fw_before", fwBefore == null ? "" : fwBefore);
            ck.put("fw_after", fwAfter == null ? "" : fwAfter);
            ck.put("reason", reason == null ? "" : reason);
            db.update("device_event", ck, "event_id=?", new String[]{eid});
            db.setTransactionSuccessful();
        } finally {
            db.endTransaction();
        }
        log("device", deviceId, "REFRESH", oldIot, changed ? newIot.trim() : oldIot,
                "系统刷新复机登记" + (changed ? "（物联ID 已变更，旧码保留为别名）" : ""));
        return true;
    }

    // ---------- 流程 1：技术员扫码登记 ----------

    public String registerDeviceV2(String iot, String plateNo, String typeId,
                                   String accSnapshot, String screenSn, String location) {
        return registerDeviceV2(iot, plateNo, typeId, accSnapshot, screenSn, location, "");
    }

    /** V3 重载：登记时一并写入五大核心部件的出厂版本，日后维护可追溯。 */
    public String registerDeviceV2(String iot, String plateNo, String typeId,
                                   String accSnapshot, String screenSn, String location,
                                   String componentJson) {
        return registerDeviceV2(iot, plateNo, typeId, accSnapshot, screenSn, location,
                componentJson, "");
    }

    /** V4 重载：整机软件版本为技术员选填，只能引用主管登记且启用的版本库条目。 */
    public String registerDeviceV2(String iot, String plateNo, String typeId,
                                   String accSnapshot, String screenSn, String location,
                                   String componentJson, String swVersionId) {
        if (iot == null || iot.trim().isEmpty()) return null;
        iot = iot.trim();
        if (deviceByIotOrAlias(iot) != null) return null;
        Map<String, String> t = catalogItem(true, typeId);
        String id = uuid();
        long ts = now();
        ContentValues v = new ContentValues();
        v.put("device_id", id);
        v.put("iot_id", iot);
        v.put("plate_no", plateNo == null ? "" : plateNo.trim());
        v.put("type_id", typeId == null ? "" : typeId);
        v.put("type_name_snapshot", t == null ? "" : t.getOrDefault("name", ""));
        v.put("type_model_snapshot", t == null ? "" : t.getOrDefault("model", ""));
        v.put("accessory_snapshot", accSnapshot == null ? "[]" : accSnapshot);
        v.put("model", t == null ? "" : t.getOrDefault("model", ""));
        v.put("screen_sn", screenSn == null ? "" : screenSn.trim());
        v.put("status", Schema.S_INSTALLED);
        v.put("installed_at", ts);
        v.put("installed_by", Session.name());
        v.put("location", location == null ? "" : location.trim());
        v.put("source", Schema.SRC_MANUAL);
        // V5：业务上不存在「整机软件版本」，软件版本只挂在五大核心部件上。
        // swVersionId 参数仅为兼容旧调用而保留，一律忽略；旧库里的历史列只读保留、不回改。
        v.put("created_at", ts);
        v.put("updated_at", ts);
        db.insert("device", null, v);
        insertAlias(id, iot, "初始物联ID", 1, ts);
        insertEvent(id, Schema.E_REGISTER, "技术员扫码登记新设备",
                "标头类型 " + (t == null ? "未选" : t.getOrDefault("name", "") + " "
                        + t.getOrDefault("model", "")) + "；配件 "
                        + accessoryText(accSnapshot) + "；安装完成时间已记录", ts);
        log("device", id, "CREATE", "", toJson(v), "扫码登记：" + iot);
        enqueue("device", id, "CREATE", v);
        saveAsBuiltComponents(id, componentJson);
        return id;
    }

    /** 有订单：拍照上传订单并绑定，订单不存在时先建最简台账（部门/人员由主管补全）。 */
    public String bindOrderWithPhoto(String deviceId, String orderNo, String photoDocId) {
        if (orderNo == null || orderNo.trim().isEmpty()) return null;
        String no = orderNo.trim();
        Map<String, String> o = orderByNo(no);
        String orderId = o == null ? null : o.get("order_id");
        if (orderId == null) {
            orderId = saveOrder(null, no, "", "", "", "",
                    "技术员扫码登记时按订单号建档，使用部门/销售/调试人员待主管补全");
            if (orderId == null) return null;
        }
        String bid = bindOrder(deviceId, orderId, "技术员扫码登记 · 订单拍照绑定");
        if (bid == null) return null;
        if (photoDocId != null && !photoDocId.isEmpty()) {
            ContentValues up = new ContentValues();
            up.put("order_photo_doc", photoDocId);
            db.update("device_order_binding", up, "binding_id=?", new String[]{bid});
        }
        setStatus(deviceId, Schema.S_BOUND);
        insertEvent(deviceId, Schema.E_BIND, "订单绑定",
                "订单号 " + no + (photoDocId == null || photoDocId.isEmpty()
                        ? "" : "，已上传订单照片"), now());
        return bid;
    }

    /** 无订单：保持待出货，写明原因，方便日后统计滞留时长。 */
    public boolean markWaiting(String deviceId, String location) {
        if (location != null && !location.trim().isEmpty()) {
            updateDeviceField(deviceId, "location", location.trim());
        }
        insertEvent(deviceId, Schema.E_REGISTER, "无订单 · 待出货",
                "安装完成但未绑定订单，等待配单", now());
        log("device", deviceId, "WAITING", "", "", "标记待出货");
        return true;
    }

    // ---------- 旧版调试登记：V5 起主流程不再经过这里，仅为历史数据兼容保留 ----------

    /** @deprecated V5 技术员登记时设备已调试好，主管直接验收；此方法只服务历史数据。 */
    @Deprecated
    public String saveCommissionV2(String deviceId, String result, String summary,
                                   AttachmentHelper.Info video) {
        if (video == null || video.path == null || video.path.isEmpty()) return null;
        String vid = addDoc(deviceId, Schema.D_COMMISSION_VIDEO, video.name, video.path,
                video.mime, video.size, video.sha256, "调试视频");
        Map<String, String> b = activeBinding(deviceId);
        String id = uuid();
        long t = now();
        ContentValues v = new ContentValues();
        v.put("record_id", id);
        v.put("device_id", deviceId);
        v.put("binding_id", b == null ? "" : b.get("binding_id"));
        v.put("debug_person", Session.name());
        v.put("order_no_snapshot", b == null ? "" : b.getOrDefault("order_no_snapshot", ""));
        v.put("result", result == null ? "PASS" : result);
        v.put("summary", summary == null ? "" : summary);
        v.put("video_doc_id", vid);
        v.put("video_path", video.path);
        v.put("video_name", video.name);
        v.put("finished_at", t);
        v.put("created_by", Session.name());
        v.put("created_at", t);
        db.insert("commissioning", null, v);
        setStatus(deviceId, Schema.S_COMMISSIONED);
        insertEvent(deviceId, Schema.E_COMMISSION, "主管调试登记",
                "结论 " + (result == null ? "PASS" : result) + "；调试视频 "
                        + video.name + " 已归档", t);
        log("commissioning", id, "CREATE", "", toJson(v), "调试登记（含视频）");
        enqueue("commissioning", id, "CREATE", v);
        return id;
    }

    // ---------- 流程 3：出货交接（三件附件 + 手写签名）----------

    public Map<String, String> shipment(String deviceId) {
        return one("SELECT * FROM shipment WHERE device_id=? ORDER BY received_at DESC LIMIT 1",
                deviceId);
    }

    /**
     * V5.2：接货人已经手写签名，姓名能自动带出就不用再敲一遍。
     * 优先本设备历史交接 → 存量补录的历史接货人 → 全库最近一次交接的接货人。
     */
    public String suggestReceiver(String deviceId) {
        Map<String, String> r = one("SELECT receiver FROM shipment WHERE device_id=? " +
                "AND COALESCE(receiver,'')<>'' ORDER BY received_at DESC LIMIT 1", deviceId);
        if (r != null && !r.getOrDefault("receiver", "").trim().isEmpty()) {
            return r.get("receiver").trim();
        }
        Map<String, String> d = one("SELECT legacy_receiver FROM device WHERE device_id=?",
                deviceId);
        if (d != null && !d.getOrDefault("legacy_receiver", "").trim().isEmpty()) {
            return d.get("legacy_receiver").trim();
        }
        Map<String, String> g = one("SELECT receiver FROM shipment " +
                "WHERE COALESCE(receiver,'')<>'' ORDER BY received_at DESC LIMIT 1");
        return g == null ? "" : g.getOrDefault("receiver", "").trim();
    }

    public String saveShipment(String deviceId, String receiver, String phone, String note,
                               AttachmentHelper.Info goods, AttachmentHelper.Info outbound,
                               String signaturePath) {
        // V5 硬门禁：主管验收通过之前，一律不允许出货交接
        if (!isAccepted(deviceId)) return null;
        // V10 硬门禁：五大部件的固件 / 程序版本必须补齐，才能出货（存量补录设备除外）
        Map<String, String> dv = device(deviceId);
        if (dv != null && !"1".equals(dv.getOrDefault("is_legacy", "0"))) {
            // 不能用 scalar()：它会把 "*" 再包一层，拼出 COUNT(COUNT(*)) 的坏 SQL 并抛异常，
            // 结果 n 恒为 0 —— V10 的出货硬门禁会一直把交接挡回去。
            int n = componentCountCurrent(deviceId);
            if (n < Schema.COMPONENT_CATEGORIES.length) return null;
        }
        if (goods == null || outbound == null || signaturePath == null
                || signaturePath.isEmpty() || receiver == null || receiver.trim().isEmpty()) {
            return null;
        }
        String g = addDoc(deviceId, Schema.D_GOODS_PHOTO, goods.name, goods.path,
                goods.mime, goods.size, goods.sha256, "货物照片");
        String o = addDoc(deviceId, Schema.D_OUTBOUND, outbound.name, outbound.path,
                outbound.mime, outbound.size, outbound.sha256, "出库单");
        java.io.File sf = new java.io.File(signaturePath);
        String s = addDoc(deviceId, Schema.D_SIGNATURE, "receiver_sign.png", signaturePath,
                "image/png", sf.length(), "", "接货人手写签名存档");
        String id = uuid();
        long t = now();
        ContentValues v = new ContentValues();
        v.put("shipment_id", id);
        v.put("device_id", deviceId);
        v.put("goods_photo_doc", g);
        v.put("outbound_doc", o);
        v.put("signature_doc", s);
        v.put("receiver", receiver.trim());
        v.put("receiver_phone", phone == null ? "" : phone.trim());
        v.put("note", note == null ? "" : note.trim());
        v.put("received_at", t);
        v.put("created_by", Session.name());
        v.put("created_at", t);
        db.insert("shipment", null, v);
        ContentValues ch = new ContentValues();
        ch.put("status", Schema.S_SHIPPED);
        ch.put("shipped_at", t);
        ch.put("updated_at", t);
        db.update("device", ch, "device_id=?", new String[]{deviceId});
        insertEvent(deviceId, Schema.E_SHIP, "出货交接完成",
                "接货人 " + receiver.trim() + "；货物照片 / 出库单 / 手写签名已存档", t);
        log("shipment", id, "CREATE", "", toJson(v), "出货交接：" + receiver.trim());
        enqueue("shipment", id, "CREATE", v);
        return id;
    }

    // ---------- 公开账户扫码报修 → 自动开工单 ----------

    public String createTicketV2(String deviceId, String issueType, String issue,
                                 String contact, String phone) {
        Map<String, String> b = activeBinding(deviceId);
        String id = uuid();
        long t = now();
        Map<String, String> cnt = one("SELECT COUNT(*) AS n FROM aftersales");
        int seq = 1;
        try { seq = Integer.parseInt(cnt == null ? "0" : cnt.get("n")) + 1; }
        catch (NumberFormatException ignored) {}
        String no = "AS" + new SimpleDateFormat("yyyyMMdd", Locale.getDefault()).format(new Date(t))
                + "-" + String.format(Locale.US, "%04d", seq);
        ContentValues v = new ContentValues();
        v.put("ticket_id", id);
        v.put("ticket_no", no);
        v.put("device_id", deviceId);
        v.put("order_no_snapshot", b == null ? "" : b.getOrDefault("order_no_snapshot", ""));
        v.put("issue_type", issueType == null ? "" : issueType);
        v.put("issue", issue == null ? "" : issue);
        v.put("contact", contact == null ? "" : contact);
        v.put("contact_phone", phone == null ? "" : phone);
        v.put("owner", "待指派");
        v.put("status", "OPEN");
        v.put("opened_at", t);
        v.put("follow_up", "");
        v.put("created_by", Session.name());
        v.put("created_by_id", Session.id());
        v.put("source", Schema.SRC_MANUAL);
        db.insert("aftersales", null, v);
        insertEvent(deviceId, Schema.E_TICKET, "公开账户扫码报修",
                no + " · " + (issueType == null ? "" : issueType) + "：" + (issue == null ? "" : issue), t);
        log("ticket", id, "CREATE", "", toJson(v), "扫码报修自动开工单 " + no);
        enqueue("ticket", id, "CREATE", v);
        return no;
    }

    public List<Map<String, String>> myTickets() {
        return rows("SELECT t.*, d.iot_id FROM aftersales t JOIN device d " +
                "ON d.device_id=t.device_id WHERE t.created_by_id=? " +
                "ORDER BY t.opened_at DESC LIMIT 200", Session.id());
    }

    public boolean assignTicket(String ticketId, String owner) {
        ContentValues v = new ContentValues();
        v.put("owner", owner);
        v.put("status", "PROCESSING");
        int n = db.update("aftersales", v, "ticket_id=?", new String[]{ticketId});
        if (n == 0) return false;
        log("ticket", ticketId, "ASSIGN", "", owner, "指派售后负责人");
        return true;
    }

    // ==================== V5：主管验收 / 任务分配 / 未完成事项 ====================

    /** 验收通过是出货交接的硬前置条件；历史已出货设备视为已通过。 */
    public boolean isAccepted(String deviceId) {
        Map<String, String> d = one("SELECT status FROM device WHERE device_id=?", deviceId);
        if (d != null) {
            String st = d.getOrDefault("status", "");
            if (Schema.S_ACCEPTED.equals(st) || Schema.S_SHIPPED.equals(st)
                    || Schema.S_DELIVERED.equals(st)) return true;
        }
        return one("SELECT acceptance_id FROM acceptance WHERE device_id=? " +
                "AND result='PASS' LIMIT 1", deviceId) != null;
    }

    public List<Map<String, String>> acceptances(String deviceId) {
        return rows("SELECT * FROM acceptance WHERE device_id=? ORDER BY accepted_at DESC",
                deviceId);
    }

    /** 兼容旧调用（退回整改等不需要附件的场景）。 */
    public String acceptDevice(String deviceId, String result, String summary, String checkItems) {
        return acceptDevice(deviceId, result, summary, checkItems, null, null);
    }

    /**
     * V6：主管验收通过必须归档「验收视频 + 验收照片」两个附件（沿用 handover_doc，带 SHA-256）。
     * 缺任一件一律拒绝通过并写 DENIED 审计；退回整改不需要附件。
     */
    public String acceptDevice(String deviceId, String result, String summary, String checkItems,
                               AttachmentHelper.Info video, AttachmentHelper.Info photo) {
        if (!Session.can(Schema.OP_ACCEPT)) {
            log("permission", "acceptance", "DENIED", "", deviceId,
                    Schema.roleLabel(Session.role()) + " 无权做主管验收");
            return null;
        }
        if (deviceId == null || deviceId.isEmpty()) return null;
        boolean pass = !"REJECT".equals(result);
        if (pass && (video == null || photo == null)) {
            log("permission", "acceptance", "DENIED", "", deviceId,
                    "验收通过缺少「验收视频」或「验收照片」，未放行");
            return null;
        }
        String videoDoc = "", photoDoc = "", videoFile = "", photoFile = "";
        if (video != null) {
            videoFile = video.name == null ? "" : video.name;
            videoDoc = addDoc(deviceId, Schema.D_ACCEPT_VIDEO, videoFile, video.path,
                    video.mime, video.size, video.sha256, "主管验收视频");
        }
        if (photo != null) {
            photoFile = photo.name == null ? "" : photo.name;
            photoDoc = addDoc(deviceId, Schema.D_ACCEPT_PHOTO, photoFile, photo.path,
                    photo.mime, photo.size, photo.sha256, "主管验收照片");
        }
        String id = uuid();
        long t = now();
        ContentValues v = new ContentValues();
        v.put("acceptance_id", id);
        v.put("device_id", deviceId);
        v.put("result", pass ? "PASS" : "REJECT");
        v.put("summary", summary == null ? "" : summary.trim());
        v.put("check_items", checkItems == null ? "" : checkItems.trim());
        v.put("accepted_by", Session.name());
        v.put("accepted_by_role", Session.role());
        v.put("accepted_at", t);
        v.put("created_at", t);
        v.put("video_doc", videoDoc);
        v.put("photo_doc", photoDoc);
        v.put("video_file", videoFile);
        v.put("photo_file", photoFile);
        db.insert("acceptance", null, v);
        if (pass) {
            ContentValues ch = new ContentValues();
            ch.put("status", Schema.S_ACCEPTED);
            ch.put("updated_at", t);
            db.update("device", ch, "device_id=?", new String[]{deviceId});
            insertEvent(deviceId, Schema.E_ACCEPT, "主管验收通过 · 待出货交接",
                    "验收人 " + Session.name() + "；核对项 "
                            + (checkItems == null ? "" : checkItems) + "；"
                            + (summary == null ? "" : summary)
                            + "；验收视频 " + videoFile + " / 验收照片 " + photoFile, t);
            log("acceptance", id, "ACCEPT", "", toJson(v), "主管验收通过：" + deviceId);
        } else {
            insertEvent(deviceId, Schema.E_ACCEPT, "主管验收退回整改",
                    "验收人 " + Session.name() + "；原因 " + (summary == null ? "" : summary), t);
            log("acceptance", id, "REJECT", "", toJson(v), "主管验收退回：" + deviceId);
        }
        enqueue("acceptance", id, "CREATE", v);
        return id;
    }

    /**
     * 可以指派的在职人员。
     *
     * 口径：只取服务器同步下来的账号表（app_user），在职、且不是「公开账户 / 客户」——
     * 客户是来报修的，不能当交货 / 售后负责人。排序按 总监 → 主管 → 技术员，同角色按姓名。
     * 这个人名列表是「任务分配」「指派负责人」等所有选人下拉的唯一来源。
     */
    public List<Map<String, String>> activeUsers() {
        return rows("SELECT user_id, username, name, role FROM app_user " +
                "WHERE status='ACTIVE' AND role<>'PUBLIC' " +
                "ORDER BY CASE role WHEN 'SUPER' THEN 0 WHEN 'ADMIN' THEN 1 " +
                "WHEN 'TECH' THEN 2 ELSE 3 END, name");
    }

    /**
     * 服务端账号下行：按 username 合并，不按 user_id。
     *
     * 两端 user_id 天生不同（本机登录时生成 / 服务端初始化），按主键同步必然撞 username 唯一键，
     * 所以只更新姓名 / 角色 / 状态，保留本机已有的 user_id，历史上记在这个人名下的审计不断。
     */
    public boolean mergeRemoteUser(JSONObject row, boolean deleted) {
        if (row == null || deleted) return false;
        String username = row.optString("username", "").trim();
        if (username.isEmpty()) return false;
        String name = row.optString("name", username);
        String role = row.optString("role", Schema.R_PUBLIC);
        String status = row.optString("status", Schema.U_ACTIVE);

        Map<String, String> exist = userByName(username);
        if (exist != null) {
            ContentValues p = new ContentValues();
            p.put("name", name);
            p.put("role", role);
            p.put("status", status);
            db.update("app_user", p, "username=?", new String[]{username});
            return true;
        }
        String id = row.optString("user_id", "");
        if (id.isEmpty()) id = uuid();
        ContentValues v = new ContentValues();
        v.put("user_id", id);
        v.put("username", username);
        v.put("name", name);
        v.put("role", role);
        v.put("status", status);
        v.put("password_hash", row.optString("password_hash", ""));
        v.put("created_at", row.optLong("created_at", now()));
        try {
            db.insert("app_user", null, v);
            return true;
        } catch (Exception e) {
            return false;
        }
    }

    public List<Map<String, String>> assignments(String deviceId) {
        return rows("SELECT * FROM assignment WHERE device_id=? AND status='ACTIVE' " +
                "ORDER BY assigned_at DESC", deviceId);
    }

    /** 主管分配「谁售后 / 谁交货」；同类旧指派置 SUPERSEDED，历史仍可导出追溯。 */
    public String assignTask(String deviceId, String kind, String assignee,
                             String note, String ticketId) {
        if (!Session.can(Schema.OP_ASSIGN)) {
            log("permission", "assignment", "DENIED", "", deviceId,
                    Schema.roleLabel(Session.role()) + " 无权指派售后 / 交货负责人");
            return null;
        }
        if (deviceId == null || deviceId.isEmpty() || assignee == null
                || assignee.trim().isEmpty()) return null;
        String k = Schema.K_DELIVERY.equals(kind) ? Schema.K_DELIVERY : Schema.K_AFTERSALES;
        long t = now();
        ContentValues old = new ContentValues();
        old.put("status", "SUPERSEDED");
        db.update("assignment", old, "device_id=? AND kind=? AND status='ACTIVE'",
                new String[]{deviceId, k});
        String id = uuid();
        ContentValues v = new ContentValues();
        v.put("assignment_id", id);
        v.put("device_id", deviceId);
        v.put("ticket_id", ticketId == null ? "" : ticketId);
        v.put("kind", k);
        v.put("assignee", assignee.trim());
        v.put("assigned_by", Session.name());
        v.put("assigned_by_role", Session.role());
        v.put("assigned_at", t);
        v.put("note", note == null ? "" : note.trim());
        v.put("status", Schema.V_ACTIVE);
        db.insert("assignment", null, v);
        if (Schema.K_AFTERSALES.equals(k) && ticketId != null && !ticketId.isEmpty()) {
            assignTicket(ticketId, assignee.trim());
        }
        insertEvent(deviceId, Schema.E_ASSIGN, "指派" + Schema.assignKindLabel(k),
                assignee.trim() + "（指派人 " + Session.name() + "）", t);
        log("assignment", id, "ASSIGN", "", toJson(v),
                "指派" + Schema.assignKindLabel(k) + "：" + assignee.trim());
        enqueue("assignment", id, "CREATE", v);
        return id;
    }

    /**
     * 待办中心的数据源：一条 SQL 算出每台设备的缺口，再拼成一条条待办。
     *
     * 为什么不逐台调 pendingItems()：那个方法每台设备要发 6 条查询，
     * 二十台就是一百多条，首页一进来就卡。这里固定 1 条查询，多少台都一样。
     *
     * 返回的每一行：device_id / iot_id / kind（BIND|COMP|ACCEPT|SHIP|ASSIGN）/ text
     */
    public List<Map<String, String>> todoItems() {
        List<Map<String, String>> out = new java.util.ArrayList<>();
        List<Map<String, String>> ds = rows(
                "SELECT d.device_id, d.iot_id, d.type_id, d.accessory_snapshot, " +
                        "(SELECT COUNT(*) FROM device_order_binding b " +
                        "  WHERE b.device_id=d.device_id AND b.unbound_at IS NULL) AS bind_n, " +
                        "(SELECT COUNT(*) FROM device_component c " +
                        "  WHERE c.device_id=d.device_id AND c.status='CURRENT') AS comp_n, " +
                        "(SELECT COUNT(*) FROM acceptance a " +
                        "  WHERE a.device_id=d.device_id AND a.result='PASS') AS acc_n, " +
                        "(SELECT COUNT(*) FROM shipment s WHERE s.device_id=d.device_id) AS ship_n, " +
                        "(SELECT COUNT(*) FROM assignment g " +
                        "  WHERE g.device_id=d.device_id AND g.status='ACTIVE') AS asg_n " +
                        "FROM device d WHERE d.is_legacy=0 ORDER BY d.created_at DESC");
        for (Map<String, String> d : ds) {
            String did = d.get("device_id");
            String iot = d.get("iot_id");
            int bind = num(d.get("bind_n"));
            int comp = num(d.get("comp_n"));
            int acc = num(d.get("acc_n"));
            int ship = num(d.get("ship_n"));
            int asg = num(d.get("asg_n"));

            if (bind == 0) out.add(todo(did, iot, "BIND", "尚未绑定订单"));
            // 标头类型 / 配件：只有总监能补，其它角色的待办里不会出现（见文末按角色过滤）
            if (d.getOrDefault("type_id", "").isEmpty()) {
                out.add(todo(did, iot, "TYPE", "标头类型待选"));
            }
            if (accessoryIds(d.get("accessory_snapshot")).isEmpty()) {
                out.add(todo(did, iot, "PART", "配件待勾选"));
            }
            if (comp < Schema.COMPONENT_CATEGORIES.length) {
                out.add(todo(did, iot, "COMP", "部件版本 " + comp + "/5 待补齐"));
            }
            if (acc == 0) out.add(todo(did, iot, "ACCEPT", "待主管验收"));
            else if (ship == 0) out.add(todo(did, iot, "SHIP", "验收已通过，待出货交接"));
            if (asg == 0) out.add(todo(did, iot, "ASSIGN", "尚未指派负责人"));
        }

        // 未结售后工单也算待办：客户报修没人跟，比"没绑订单"更要紧
        for (Map<String, String> t : rows(
                "SELECT t.ticket_id, t.device_id, t.issue_type, d.iot_id FROM aftersales t " +
                        "LEFT JOIN device d ON d.device_id=t.device_id " +
                        "WHERE t.status!='CLOSED' ORDER BY t.opened_at DESC")) {
            out.add(todo(t.get("device_id"), t.get("iot_id"), "TICKET",
                    "售后未结 · " + (t.get("issue_type") == null ? "待处理" : t.get("issue_type"))));
        }

        // 只留「该我这个角色去做」的事项（Session.todoOwner 按角色分工过滤）。
        // V12.3：总监权限已放开到全集，但待办分派不变 —— 验收 / 交接 / 指派 / 售后仍算主管的活，
        // 登记补录 / 绑单 / 部件版本仍算技术员的活，总监这里只看标头类型与配件（外加复机审批）。
        // 待办口径＝"本来该谁动手"，不是"谁有权限"也不是"系统里所有缺口"。
        for (int i = out.size() - 1; i >= 0; i--) {
            if (!Session.canTodo(out.get(i).get("kind"))) out.remove(i);
        }
        return out;
    }

    private static Map<String, String> todo(String id, String iot, String kind, String text) {
        Map<String, String> m = new java.util.LinkedHashMap<>();
        m.put("device_id", id);
        m.put("iot_id", iot == null ? "" : iot);
        m.put("kind", kind);
        m.put("text", text);
        return m;
    }

    private static int num(String s) {
        try {
            return Integer.parseInt(String.valueOf(s).trim());
        } catch (Exception e) {
            return 0;
        }
    }

    /** 档案页「未完成事项」提醒：技术员扫码直达录入、主管验收前都能看到。 */
    public List<String> pendingItems(String deviceId) {
        List<String> out = new java.util.ArrayList<>();
        Map<String, String> d = one("SELECT * FROM device WHERE device_id=?", deviceId);
        if (d == null) return out;
        if ("1".equals(d.getOrDefault("is_legacy", "0"))) return out; // 存量设备不补造流程
        // V10.2：标头类型与配件由总监在「设备进度」里补 —— 登记时可能赶时间没选，或者当时目录里还没有
        if (d.getOrDefault("type_id", "").isEmpty()) {
            out.add("标头类型未选（由总监在设备信息 / 进度里挑）");
        }
        if (accessoryIds(d.get("accessory_snapshot")).isEmpty()) {
            out.add("配件未勾选（由总监在设备信息 / 进度里选）");
        }
        if (activeBinding(deviceId) == null) out.add("尚未绑定订单（有订单时登记直接绑定）");
        int n = componentCountCurrent(deviceId);
        if (n < Schema.COMPONENT_CATEGORIES.length) {
            out.add("固件 / 程序版本未补齐（" + n + "/5，补齐才能出货）");
        }
        if (!isAccepted(deviceId)) out.add("待主管验收（验收通过后才能出货交接）");
        else if (shipment(deviceId) == null) out.add("验收已通过，待出货交接");
        if (assignments(deviceId).isEmpty()) out.add("尚未指派售后 / 交货负责人");
        return out;
    }

    // ---------- 导出宽表 ----------

    public List<Map<String, String>> exportDevices() {
        return rows("SELECT d.iot_id, d.plate_no, d.type_name_snapshot, d.type_model_snapshot, " +
                "d.accessory_snapshot, d.status, d.installed_at, d.installed_by, d.shipped_at, " +
                "b.order_no_snapshot, b.customer_snapshot, b.using_dept_snapshot, " +
                "b.sales_person_snapshot, b.debug_person_snapshot, " +
                "(SELECT MAX(a.accepted_at) FROM acceptance a WHERE a.device_id=d.device_id " +
                " AND a.result='PASS') AS accepted_at, " +
                "(SELECT a.accepted_by FROM acceptance a WHERE a.device_id=d.device_id " +
                " AND a.result='PASS' ORDER BY a.accepted_at DESC LIMIT 1) AS accepted_by, " +
                "(SELECT s.receiver FROM shipment s WHERE s.device_id=d.device_id " +
                " ORDER BY s.received_at DESC LIMIT 1) AS receiver, " +
                "d.refresh_count, d.fw_version, d.location, " +
                "d.is_legacy, d.legacy_source, d.legacy_order_no, d.legacy_customer, " +
                "d.legacy_receiver, d.legacy_ship_date, d.legacy_install_date, " +
                "d.legacy_registered_by, d.legacy_note, " +
                "(SELECT c.model || ' / ' || COALESCE(c.hw_version,'') || ' / ' || " +
                " COALESCE(c.fw_version,'') || ' / ' || COALESCE(c.program_version,'') " +
                " FROM device_component c WHERE c.device_id=d.device_id " +
                " AND c.category='MAINBOARD' AND c.status='CURRENT' LIMIT 1) AS comp_mainboard, " +
                "(SELECT c.model || ' / ' || COALESCE(c.fw_version,'') " +
                " FROM device_component c WHERE c.device_id=d.device_id " +
                " AND c.category='REWIND' AND c.status='CURRENT' LIMIT 1) AS comp_rewind, " +
                "(SELECT c.model || ' / ' || COALESCE(c.fw_version,'') " +
                " FROM device_component c WHERE c.device_id=d.device_id " +
                " AND c.category='UNWIND' AND c.status='CURRENT' LIMIT 1) AS comp_unwind, " +
                "(SELECT c.model || ' / ' || COALESCE(c.fw_version,'') || ' / ' || " +
                " COALESCE(c.program_version,'') " +
                " FROM device_component c WHERE c.device_id=d.device_id " +
                " AND c.category='PLC' AND c.status='CURRENT' LIMIT 1) AS comp_plc, " +
                "(SELECT c.model || ' / ' || COALESCE(c.fw_version,'') || ' / ' || " +
                " COALESCE(c.program_version,'') " +
                " FROM device_component c WHERE c.device_id=d.device_id " +
                " AND c.category='HMI' AND c.status='CURRENT' LIMIT 1) AS comp_hmi " +
                "FROM device d LEFT JOIN device_order_binding b " +
                "ON b.device_id=d.device_id AND b.unbound_at IS NULL " +
                "ORDER BY d.created_at DESC");
    }

    public List<Map<String, String>> exportTable(String table) {
        return rows("SELECT * FROM " + table + " LIMIT 5000");
    }

    // ==================== V3：扫码流水 / 存量补录 / 核心部件版本 ====================

    // ---------- 扫码命中与流水 ----------

    /** 多键命中：当前物联ID → 历史别名 → 物理铭牌号 → 存量设备旧订单号。 */
    public Map<String, String> lookup(String code) {
        if (code == null || code.trim().isEmpty()) return null;
        String c = code.trim();
        Map<String, String> d = deviceByIotOrAlias(c);
        String match = Schema.M_CURRENT;
        if (d != null && !c.equals(d.getOrDefault("iot_id", ""))) match = Schema.M_ALIAS;
        if (d == null) { d = deviceByPlate(c); match = Schema.M_PLATE; }
        if (d == null) {
            d = one("SELECT * FROM device WHERE legacy_order_no=? LIMIT 1", c);
            match = Schema.M_LEGACY_ORDER;
        }
        if (d == null) return null;
        Map<String, String> out = new LinkedHashMap<>(d);
        out.put("match_type", match);
        out.put("scanned_code", c);
        return out;
    }

    /**
     * 每次扫码统一留痕：谁、何时、扫了什么、用途、查到方式、查到的设备。
     * V9.2：没查到的扫码不再写流水（用户定调：要么直接去登记，要么当没发生），
     * 扫描记录里只留查到机器的有效扫码，避免一堆 MISS 干扰过滤。
     */
    public Map<String, String> logScan(String code, String purpose, String inputMethod) {
        String c = code == null ? "" : code.trim();
        Map<String, String> d = lookup(c);
        String match = d == null ? Schema.M_NONE : d.getOrDefault("match_type", Schema.M_CURRENT);
        String result = d == null ? "MISS" : "HIT";
        String deviceId = d == null ? "" : d.getOrDefault("device_id", "");
        String curIot = d == null ? "" : d.getOrDefault("iot_id", "");
        String scanId = "";
        if (d != null) {
            scanId = uuid();
            ContentValues v = new ContentValues();
            v.put("scan_id", scanId);
            v.put("iot_id", c);
            v.put("match_type", match);
            v.put("matched_device_id", deviceId);
            v.put("matched_iot_id", curIot);
            v.put("purpose", purpose == null ? "LOOKUP" : purpose);
            v.put("result", result);
            v.put("operator_id", Session.id());
            v.put("operator_name", Session.name());
            v.put("role", Session.role());
            v.put("input_method", inputMethod == null ? "CAMERA" : inputMethod);
            v.put("note", "查到 " + Schema.matchLabel(match) + " · " + curIot);
            v.put("at", now());
            db.insert("scan_log", null, v);
        }

        Map<String, String> out = new LinkedHashMap<>();
        out.put("scan_id", scanId);
        out.put("iot_id", c);
        out.put("match_type", match);
        out.put("result", result);
        out.put("device_id", deviceId);
        out.put("current_iot_id", curIot);
        return out;
    }

    /** filter: "" 全部 / HIT / MISS / ALIAS；技术员只看自己的扫码。 */
    public List<Map<String, String>> scanLogs(String keyword, String filter, boolean onlyMine) {
        return scanLogs(keyword, filter, onlyMine, "", "", 0, 0);
    }

    /**
     * 扫描记录查询（V15.21）：多了「扫码人 / 设备 / 时间区间」三个筛选维度。
     *
     * @param operator 扫码人（姓名模糊匹配，空=不限）
     * @param device   设备（扫到的码或命中的码模糊匹配，空=不限）
     * @param from     起始时间（含），0=不限
     * @param to       结束时间（不含，调用方传次日 0 点），0=不限
     */
    public List<Map<String, String>> scanLogs(String keyword, String filter, boolean onlyMine,
                                              String operator, String device, long from, long to) {
        String kw = "%" + (keyword == null ? "" : keyword.trim()) + "%";
        StringBuilder sql = new StringBuilder("SELECT * FROM scan_log WHERE 1=1 ");
        List<String> args = new ArrayList<>();
        if (keyword != null && !keyword.trim().isEmpty()) {
            sql.append("AND (iot_id LIKE ? OR matched_iot_id LIKE ? OR note LIKE ?) ");
            args.add(kw); args.add(kw); args.add(kw);
        }
        if ("HIT".equals(filter) || "MISS".equals(filter)) {
            sql.append("AND result=? ");
            args.add(filter);
        } else if ("ALIAS".equals(filter)) {
            sql.append("AND match_type IN ('ALIAS','PLATE','LEGACY_ORDER') ");
        }
        if (operator != null && !operator.trim().isEmpty()) {
            sql.append("AND operator_name LIKE ? ");
            args.add("%" + operator.trim() + "%");
        }
        if (device != null && !device.trim().isEmpty()) {
            String dv = "%" + device.trim() + "%";
            sql.append("AND (iot_id LIKE ? OR matched_iot_id LIKE ?) ");
            args.add(dv); args.add(dv);
        }
        if (from > 0) {
            sql.append("AND at>=? ");
            args.add(String.valueOf(from));
        }
        if (to > 0) {
            sql.append("AND at<? ");
            args.add(String.valueOf(to));
        }
        if (onlyMine) {
            sql.append("AND operator_id=? ");
            args.add(Session.id());
        }
        sql.append("ORDER BY at DESC LIMIT 300");
        return rows(sql.toString(), args.toArray(new String[0]));
    }

    public List<Map<String, String>> scanLogsForDevice(String deviceId) {
        return rows("SELECT * FROM scan_log WHERE matched_device_id=? ORDER BY at DESC LIMIT 30",
                deviceId);
    }

    // ---------- 存量设备补录（上系统之前就已出货）----------

    /** 宽松日期解析：支持 2023-05-12 / 2023-05 / 2023 / 2023-05-12 14:30；不能解析返回 0。 */
    public static long parseLooseDate(String s) {
        if (s == null || s.trim().isEmpty()) return 0;
        String v = s.trim().replace('/', '-');
        String[] patterns = {"yyyy-MM-dd HH:mm", "yyyy-MM-dd", "yyyy-MM", "yyyy"};
        for (String p : patterns) {
            try {
                SimpleDateFormat f = new SimpleDateFormat(p, Locale.getDefault());
                f.setLenient(false);
                return f.parse(v).getTime();
            } catch (Exception ignored) {}
        }
        return 0;
    }

    /**
     * 存量设备补录：不补造调试记录与出货交接签字，只用一条 LEGACY_IMPORT 事件说明历史来源。
     * componentJson 形如 [{"category":"MAINBOARD","model":"...","hw_version":"...",...}]。
     * 返回 device_id；物联ID 已存在返回 null。
     */
    public String registerLegacy(String iot, String plate, String typeName, String model,
                                 String installDate, String shipDate, String orderNo,
                                 String customer, String receiver, String legacySource,
                                 String note, String status, AttachmentHelper.Info evidence,
                                 String componentJson) {
        if (iot == null || iot.trim().isEmpty()) return null;
        iot = iot.trim();
        if (lookup(iot) != null) return null;
        String id = uuid();
        long t = now();
        long inst = parseLooseDate(installDate);
        String st = (status == null || status.isEmpty()) ? Schema.S_SHIPPED : status;
        // 补录成「已入库」的机器还没出厂：出货时间留空，别把历史出货日期写进去，否则台账看板会算成已出货
        boolean inStock = Schema.S_IN_STOCK.equals(st);
        long ship = inStock ? 0L : parseLooseDate(shipDate);

        ContentValues v = new ContentValues();
        v.put("device_id", id);
        v.put("iot_id", iot);
        v.put("plate_no", plate == null ? "" : plate.trim());
        v.put("type_name_snapshot", typeName == null ? "" : typeName.trim());
        v.put("type_model_snapshot", model == null ? "" : model.trim());
        v.put("model", model == null ? "" : model.trim());
        v.put("accessory_snapshot", "[]");
        v.put("status", st);
        v.put("installed_at", inst);
        v.put("installed_by", "（上系统前，历史记录）");
        v.put("shipped_at", ship);
        v.put("source", Schema.SRC_LEGACY);
        v.put("is_legacy", 1);
        v.put("legacy_source", legacySource == null ? "" : legacySource.trim());
        v.put("legacy_note", note == null ? "" : note.trim());
        v.put("legacy_order_no", orderNo == null ? "" : orderNo.trim());
        v.put("legacy_customer", customer == null ? "" : customer.trim());
        v.put("legacy_receiver", receiver == null ? "" : receiver.trim());
        v.put("legacy_ship_date", inStock || shipDate == null ? "" : shipDate.trim());
        v.put("legacy_install_date", installDate == null ? "" : installDate.trim());
        v.put("legacy_registered_at", t);
        v.put("legacy_registered_by", Session.name());
        v.put("created_at", t);
        v.put("updated_at", t);
        db.insert("device", null, v);
        insertAlias(id, iot, "存量设备补录时的物联ID", 1, t);

        if (evidence != null && evidence.path != null && !evidence.path.isEmpty()) {
            String docId = addDoc(id, Schema.D_LEGACY_EVIDENCE, evidence.name, evidence.path,
                    evidence.mime, evidence.size, evidence.sha256,
                    "存量设备纸质台账 / 铭牌 / 出库单凭证");
            ContentValues ev = new ContentValues();
            ev.put("legacy_evidence_doc", docId);
            db.update("device", ev, "device_id=?", new String[]{id});
        }

        // 历史订单号：建最简台账并绑定，快照用补录时填的客户，不伪造照片与签字
        if (orderNo != null && !orderNo.trim().isEmpty()) {
            Map<String, String> o = orderByNo(orderNo.trim());
            String orderId = o == null ? null : o.get("order_id");
            if (orderId == null) {
                orderId = saveOrder(null, orderNo.trim(),
                        customer == null ? "" : customer.trim(), "", "", "",
                        "上系统前已出货的存量设备补录，历史订单信息待补全");
            }
            if (orderId != null) {
                bindOrder(id, orderId, "存量设备补录 · 历史订单");
            }
        }

        StringBuilder missing = new StringBuilder();
        if (inst == 0) missing.append("历史安装日期缺失；");
        if (ship == 0) missing.append("历史出货日期缺失；");
        if (evidence == null) missing.append("无纸质凭证；");
        int compCount = insertComponentsFromJson(id, componentJson, Schema.CP_LEGACY, t);
        if (compCount < Schema.COMPONENT_CATEGORIES.length) {
            missing.append("核心部件版本仅补录 ").append(compCount).append("/5 项；");
        }
        insertEvent(id, Schema.E_LEGACY, "存量设备补录（上系统前已出货）",
                "来源 " + (legacySource == null ? "" : legacySource)
                        + "；历史安装 " + (installDate == null || installDate.isEmpty() ? "不详" : installDate)
                        + "；历史出货 " + (shipDate == null || shipDate.isEmpty() ? "不详" : shipDate)
                        + "；客户 " + (customer == null ? "" : customer)
                        + "；" + (missing.length() == 0 ? "资料齐全" : "待补全：" + missing),
                t);
        log("device", id, "LEGACY_IMPORT", "", toJson(v),
                "补录上系统前已出货的存量设备 " + iot + "（不补造调试与交接记录）");
        enqueue("device", id, "CREATE", v);
        return id;
    }

    public List<Map<String, String>> legacyDevices() {
        return rows("SELECT * FROM device WHERE is_legacy=1 ORDER BY legacy_registered_at DESC");
    }

    // ---------- 核心部件版本台账 ----------

    public List<Map<String, String>> componentCatalog(String category) {
        if (category == null || category.isEmpty()) {
            return catalogEntries(KIND_COMP, true);
        }
        return rows("SELECT * FROM component_catalog WHERE active=1 AND category=? " +
                "ORDER BY CASE WHEN sort_no=0 THEN 1 ELSE 0 END, sort_no, model", category);
    }

    /** 存部件型号：V10 起同时记图片、排序号与最后修改人 / 时间。 */
    public String saveComponentCatalog(String id, String category, String model,
                                       String defaultVersion, String spec,
                                       String imagePath, int sortNo) {
        if (category == null || model == null || model.trim().isEmpty()) return null;
        ContentValues v = new ContentValues();
        v.put("category", category);
        v.put("model", model.trim());
        v.put("default_version", defaultVersion == null ? "" : defaultVersion.trim());
        v.put("spec", spec == null ? "" : spec.trim());
        v.put("image_path", imagePath == null ? "" : imagePath);
        v.put("sort_no", sortNo);
        v.put("active", 1);
        if (id == null || id.isEmpty()) {
            id = uuid();
            v.put("catalog_id", id);
            v.put("created_by", Session.name());
            v.put("created_at", now());
            db.insert("component_catalog", null, v);
            log("component_catalog", id, "CREATE", "", toJson(v),
                    "新增部件型号 " + Schema.componentLabel(category) + " " + model);
        } else {
            v.put("updated_by", Session.name());
            v.put("updated_at", now());
            db.update("component_catalog", v, "catalog_id=?", new String[]{id});
            log("component_catalog", id, "UPDATE", "", toJson(v), "编辑部件型号");
        }
        enqueue("component_catalog", id, "UPSERT", v);
        return id;
    }

    public boolean disableComponentCatalog(String id) {
        return setCatalogActive(KIND_COMP, id, false);
    }

    /** 首次载入演示目录：五大部件常用型号，方便登记时直接选。 */
    public void seedComponentCatalog() {
        Map<String, String> m = one("SELECT COUNT(*) AS n FROM component_catalog");
        if (m != null && !"0".equals(m.get("n"))) return;
        String[][] seed = {
                {Schema.C_MAINBOARD, "MB-V2", "HW 2.1", "主控板，双编码器接口"},
                {Schema.C_MAINBOARD, "MB-V3", "HW 3.0", "主控板，支持 4G 物联"},
                {Schema.C_REWIND, "RW-S200", "FW 1.8", "伺服收卷组件"},
                {Schema.C_UNWIND, "UW-S200", "FW 1.8", "伺服放卷组件"},
                {Schema.C_PLC, "S7-1200", "V4.5", "西门子 PLC 程序版本"},
                {Schema.C_PLC, "FX5U", "V1.2", "三菱 PLC 程序版本"},
                {Schema.C_HMI, "TP-07i", "FW 3.2", "7 寸工业触摸屏"},
                {Schema.C_HMI, "TP-10i", "FW 4.0", "10 寸工业触摸屏"}
        };
        for (String[] x : seed) {
            ContentValues v = new ContentValues();
            v.put("catalog_id", uuid());
            v.put("category", x[0]);
            v.put("model", x[1]);
            v.put("default_version", x[2]);
            v.put("spec", x[3]);
            v.put("image_path", "");
            v.put("active", 1);
            v.put("created_by", "演示数据");
            v.put("created_at", now());
            db.insert("component_catalog", null, v);
        }
    }

    /** 当前生效的五大部件（按类别排序）。 */
    public List<Map<String, String>> components(String deviceId) {
        return rows("SELECT * FROM device_component WHERE device_id=? AND status='CURRENT' " +
                "ORDER BY CASE category WHEN 'MAINBOARD' THEN 1 WHEN 'UNWIND' THEN 2 " +
                "WHEN 'REWIND' THEN 3 WHEN 'PLC' THEN 4 WHEN 'HMI' THEN 5 ELSE 9 END",
                deviceId);
    }

    /** 全部部件记录（含被换下的），按时间倒序 = 版本变更历史。 */
    public List<Map<String, String>> componentHistory(String deviceId) {
        return rows("SELECT * FROM device_component WHERE device_id=? " +
                "ORDER BY recorded_at DESC LIMIT 200", deviceId);
    }

    /** 已登记的当前部件类数（0~5）。别用 scalar() 包 COUNT(*)，会拼出坏 SQL。 */
    public int componentCountCurrent(String deviceId) {
        try {
            Map<String, String> m = one(
                    "SELECT COUNT(*) AS n FROM device_component WHERE device_id=? AND status='CURRENT'",
                    deviceId);
            return m == null ? 0 : Integer.parseInt(m.get("n"));
        } catch (Exception e) {
            return 0;
        }
    }

    public Map<String, String> componentRow(String deviceId, String category) {
        return one("SELECT * FROM device_component WHERE device_id=? AND category=? " +
                "AND status='CURRENT' LIMIT 1", deviceId, category);
    }

    /**
     * V10.4：删除某类部件的当前登记（录入有误时才用）。
     *
     * 不物理删行 —— 软删成 DELETED，变更历史与审计流水都留着，事后还能追「谁在什么时候录错了」。
     * 删完这一类回到「版本待补全」，出货前的硬条件会重新提醒。
     */
    public boolean deleteComponent(String deviceId, String category) {
        Map<String, String> cur = componentRow(deviceId, category);
        if (cur == null) return false;
        long t = now();
        ContentValues v = new ContentValues();
        v.put("status", "DELETED");
        v.put("replaced_at", t);
        v.put("replace_reason", "删除登记（录入有误）");
        db.update("device_component", v, "comp_id=?", new String[]{cur.get("comp_id")});
        insertEvent(deviceId, Schema.E_COMPONENT,
                Schema.componentLabel(category) + " 删除登记",
                "原 " + componentText(cur) + "；记录软删，变更历史仍可查", t);
        log("component", cur.get("comp_id"), "DELETE", componentText(cur), "",
                Schema.componentLabel(category) + " 删除登记（软删，历史保留）");
        enqueue("component", cur.get("comp_id"), "DELETE", null);
        return true;
    }

    /** 一行摘要，供扫码调档 / 台账列表显示。 */
    public static String componentText(Map<String, String> c) {
        if (c == null) return "未登记";
        StringBuilder sb = new StringBuilder(c.getOrDefault("model", ""));
        String hw = c.getOrDefault("hw_version", "");
        String fw = c.getOrDefault("fw_version", "");
        String pg = c.getOrDefault("program_version", "");
        if (!hw.isEmpty()) sb.append(" 硬件 ").append(hw);
        if (!fw.isEmpty()) sb.append(" 固件 ").append(fw);
        if (!pg.isEmpty()) sb.append(" 程序 ").append(pg);
        String vn = c.getOrDefault("version_no", "");
        if (!vn.isEmpty()) sb.append(" 软件版本 ").append(vn)
                .append(Schema.VS_LIBRARY.equals(c.get("version_source"))
                        ? "（版本库选填）" : "（历史手填）");
        String sn = c.getOrDefault("serial_no", "");
        if (!sn.isEmpty()) sb.append(" SN ").append(sn);
        return sb.toString();
    }

    public String componentSummary(String deviceId) {
        StringBuilder sb = new StringBuilder();
        for (String cat : Schema.COMPONENT_CATEGORIES) {
            if (sb.length() > 0) sb.append("；");
            sb.append(Schema.componentLabel(cat)).append(" ")
                    .append(componentText(componentRow(deviceId, cat)));
        }
        return sb.toString();
    }

    /** 兼容旧调用（存量补录等）：手填版本统一标记为只读的「历史手填 / 存量补录」。 */
    private String insertComponent(String deviceId, String category, String model,
                                   String hw, String fw, String prog, String serial,
                                   String vendor, String source, long t) {
        boolean manual = (fw != null && !fw.trim().isEmpty())
                || (prog != null && !prog.trim().isEmpty());
        return insertComponent(deviceId, category, model, hw, fw, prog, serial, vendor,
                source, t, "", "", manual ? Schema.VS_MANUAL_LEGACY : Schema.VS_NONE);
    }

    private String insertComponent(String deviceId, String category, String model,
                                   String hw, String fw, String prog, String serial,
                                   String vendor, String source, long t,
                                   String versionId, String versionNo, String versionSource) {
        String id = uuid();
        boolean fromLibrary = Schema.VS_LIBRARY.equals(versionSource);
        ContentValues v = new ContentValues();
        v.put("comp_id", id);
        v.put("device_id", deviceId);
        v.put("category", category);
        v.put("model", model == null ? "" : model.trim());
        v.put("hw_version", hw == null ? "" : hw.trim());
        v.put("fw_version", fw == null ? "" : fw.trim());
        v.put("program_version", prog == null ? "" : prog.trim());
        v.put("serial_no", serial == null ? "" : serial.trim());
        v.put("vendor", vendor == null ? "" : vendor.trim());
        v.put("status", "CURRENT");
        v.put("source", source);
        v.put("installed_at", t);
        v.put("recorded_by", Session.name());
        v.put("recorded_at", t);
        v.put("version_id", versionId == null ? "" : versionId);
        v.put("version_no", versionNo == null ? "" : versionNo);
        v.put("version_source", versionSource == null ? "" : versionSource);
        v.put("version_selected_by", fromLibrary ? Session.name() : "");
        v.put("version_selected_at", fromLibrary ? t : 0);
        db.insert("device_component", null, v);
        return id;
    }

    /** 从登记 / 补录表单的 JSON 数组写入出厂部件，返回有效条数。 */
    public int insertComponentsFromJson(String deviceId, String json, String source, long t) {
        if (json == null || json.isEmpty()) return 0;
        int n = 0;
        try {
            JSONArray arr = new JSONArray(json);
            for (int i = 0; i < arr.length(); i++) {
                JSONObject o = arr.optJSONObject(i);
                if (o == null) continue;
                String cat = o.optString("category", "");
                String model = o.optString("model", "");
                if (cat.isEmpty() || model.trim().isEmpty()) continue;
                boolean valid = false;
                for (String c : Schema.COMPONENT_CATEGORIES) {
                    if (c.equals(cat)) { valid = true; break; }
                }
                if (!valid) continue;
                // V4：软件版本只能来自主管登记的版本库；留空＝未选填，存量补录的历史手填只读保留。
                String versionId = o.optString("version_id", "");
                String versionNo = "";
                String versionSource = Schema.VS_NONE;
                String fw = o.optString("fw_version", "");
                String prog = o.optString("program_version", "");
                if (!versionId.isEmpty()) {
                    Map<String, String> sv = resolveVersion(versionId, cat);
                    if (sv == null) {
                        log("permission", deviceId, "DENIED", "", versionId,
                                Schema.componentLabel(cat)
                                        + " 软件版本引用了版本库中不存在或已停用的条目，已跳过");
                        continue;
                    }
                    versionNo = sv.getOrDefault("version_no", "");
                    versionSource = Schema.VS_LIBRARY;
                    if (Schema.VT_FIRMWARE.equals(sv.getOrDefault("version_type", ""))) {
                        fw = versionNo; prog = "";
                    } else {
                        prog = versionNo; fw = "";
                    }
                } else if (Schema.VS_MANUAL_LEGACY.equals(o.optString("version_source", ""))) {
                    versionSource = Schema.VS_MANUAL_LEGACY;
                } else {
                    fw = ""; prog = "";
                }
                if (componentRow(deviceId, cat) == null) {
                    insertComponent(deviceId, cat, model, o.optString("hw_version", ""),
                            fw, prog, o.optString("serial_no", ""), o.optString("vendor", ""),
                            source, t, versionId, versionNo, versionSource);
                    n++;
                }
            }
        } catch (JSONException ignored) {}
        return n;
    }

    /** 登记新设备时写入出厂配置（同类别已有记录则跳过，避免覆盖）。 */
    public int saveAsBuiltComponents(String deviceId, String componentJson) {
        int n = insertComponentsFromJson(deviceId, componentJson, Schema.CP_AS_BUILT, now());
        if (n > 0) {
            insertEvent(deviceId, Schema.E_COMPONENT, "出厂核心部件版本登记",
                    n + " 项：" + componentSummary(deviceId), now());
            log("component", deviceId, "CREATE", "", componentJson,
                    "登记出厂核心部件版本 " + n + " 项");
        }
        return n;
    }

    /** 兼容旧调用：手填的软件版本标记为只读的「历史手填 / 存量补录」。 */
    public String replaceComponent(String deviceId, String category, String model,
                                   String hw, String fw, String prog, String serial,
                                   String vendor, String reason) {
        return replaceComponent(deviceId, category, model, hw, fw, prog, serial,
                vendor, reason, "");
    }

    /** V4：软件版本从主管登记的版本库选填（可留空）；旧条置 REPLACED 保留历史，新条 CURRENT。 */
    public String replaceComponent(String deviceId, String category, String model,
                                   String hw, String fw, String prog, String serial,
                                   String vendor, String reason, String versionId) {
        if (device(deviceId) == null || category == null || category.isEmpty()) return null;
        if (model == null || model.trim().isEmpty()) return null;
        long t = now();
        String versionNo = "";
        String versionSource = Schema.VS_NONE;
        if (versionId != null && !versionId.trim().isEmpty()) {
            Map<String, String> sv = resolveVersion(versionId, category);
            if (sv == null) {
                log("permission", deviceId, "DENIED", "", versionId,
                        Schema.componentLabel(category)
                                + " 软件版本引用了版本库中不存在或已停用的条目，按未选填处理");
                versionId = ""; fw = ""; prog = "";
            } else {
                versionId = sv.get("version_id");
                versionNo = sv.getOrDefault("version_no", "");
                versionSource = Schema.VS_LIBRARY;
                if (Schema.VT_FIRMWARE.equals(sv.getOrDefault("version_type", ""))) {
                    fw = versionNo; prog = "";
                } else {
                    prog = versionNo; fw = "";
                }
            }
        } else {
            versionId = "";
            if ((fw != null && !fw.trim().isEmpty()) || (prog != null && !prog.trim().isEmpty())) {
                versionSource = Schema.VS_MANUAL_LEGACY;
            }
        }
        Map<String, String> old = componentRow(deviceId, category);
        db.beginTransaction();
        String id;
        try {
            if (old != null) {
                ContentValues close = new ContentValues();
                close.put("status", "REPLACED");
                close.put("replaced_at", t);
                close.put("replace_reason", reason == null ? "" : reason);
                db.update("device_component", close, "comp_id=?",
                        new String[]{old.get("comp_id")});
            }
            id = insertComponent(deviceId, category, model, hw, fw, prog, serial, vendor,
                    Schema.CP_REPLACED, t, versionId, versionNo, versionSource);
            db.setTransactionSuccessful();
        } finally {
            db.endTransaction();
        }
        insertEvent(deviceId, Schema.E_COMPONENT,
                Schema.componentLabel(category) + (old == null ? " 版本补录" : " 更换 / 版本变更"),
                (old == null ? "原先未登记" : "原 " + componentText(old))
                        + " → 现 " + componentText(one("SELECT * FROM device_component WHERE comp_id=?", id))
                        + "；原因 " + (reason == null ? "" : reason), t);
        log("component", id, old == null ? "CREATE" : "REPLACE",
                old == null ? "" : componentText(old), componentText(
                        one("SELECT * FROM device_component WHERE comp_id=?", id)),
                Schema.componentLabel(category) + " 版本变更（旧记录保留为历史）");
        enqueue("component", id, "CREATE", null);
        return id;
    }

    // ---------- 版本兼容规则 ----------

    public List<Map<String, String>> compatRules() {
        return catalogEntries(KIND_RULE, true);
    }

    /** 存兼容规则：V10 起同时记参考图、排序号与最后修改人 / 时间。 */
    public String saveCompatRule(String id, String category, String model,
                                 String partnerCategory, String allowed, String note,
                                 String imagePath, int sortNo) {
        if (category == null || partnerCategory == null || model == null
                || model.trim().isEmpty()) return null;
        ContentValues v = new ContentValues();
        v.put("category", category);
        v.put("model", model.trim());
        v.put("partner_category", partnerCategory);
        v.put("allowed_versions", allowed == null ? "" : allowed.trim());
        v.put("note", note == null ? "" : note.trim());
        v.put("image_path", imagePath == null ? "" : imagePath);
        v.put("sort_no", sortNo);
        v.put("active", 1);
        if (id == null || id.isEmpty()) {
            id = uuid();
            v.put("rule_id", id);
            v.put("created_by", Session.name());
            v.put("created_at", now());
            db.insert("component_compat", null, v);
        } else {
            v.put("updated_by", Session.name());
            v.put("updated_at", now());
            db.update("component_compat", v, "rule_id=?", new String[]{id});
        }
        log("component_compat", id, "UPSERT", "", toJson(v), "维护版本兼容规则");
        enqueue("component_compat", id, "UPSERT", v);
        return id;
    }

    public boolean deleteCompatRule(String id) {
        return setCatalogActive(KIND_RULE, id, false);
    }

    private static boolean versionAllowed(String allowed, String actual) {
        if (allowed == null || allowed.trim().isEmpty()) return true;
        if (actual == null || actual.trim().isEmpty()) return false;
        String a = actual.trim();
        for (String one : allowed.split("[,，;；]")) {
            String p = one.trim();
            if (p.isEmpty()) continue;
            if (p.endsWith("*")) {
                if (a.startsWith(p.substring(0, p.length() - 1))) return true;
            } else if (p.equalsIgnoreCase(a) || a.startsWith(p)) {
                return true;
            }
        }
        return false;
    }

    /** 更换部件前的兼容检查：返回警告文本，空串表示无冲突。不强制阻断现场操作。 */
    public String checkCompatibility(String deviceId, String category, String model,
                                     String newVersion) {
        StringBuilder warn = new StringBuilder();
        for (Map<String, String> r : rows(
                "SELECT * FROM component_compat WHERE active=1 AND category=? AND model=?",
                category, model)) {
            String partner = r.getOrDefault("partner_category", "");
            Map<String, String> pc = componentRow(deviceId, partner);
            if (pc == null) continue;
            String pv = pc.getOrDefault("fw_version", "");
            if (pv.isEmpty()) pv = pc.getOrDefault("program_version", "");
            if (pv.isEmpty()) pv = pc.getOrDefault("hw_version", "");
            String allowed = r.getOrDefault("allowed_versions", "");
            if (!versionAllowed(allowed, pv)) {
                warn.append("规则：").append(Schema.componentLabel(category)).append(" ")
                        .append(model).append(" 要求 ").append(Schema.componentLabel(partner))
                        .append(" 版本 ").append(allowed).append("，当前为 ")
                        .append(pv.isEmpty() ? "未登记" : pv).append("；");
            }
        }
        // 反向：其它部件的规则约束了本次填写的类别版本（规则主体型号须与设备当前型号一致）
        for (Map<String, String> r : rows(
                "SELECT * FROM component_compat WHERE active=1 AND partner_category=?", category)) {
            String ownerCat = r.getOrDefault("category", "");
            Map<String, String> own = componentRow(deviceId, ownerCat);
            if (own == null) continue;
            if (!r.getOrDefault("model", "").equalsIgnoreCase(
                    own.getOrDefault("model", ""))) continue;
            if (!versionAllowed(r.getOrDefault("allowed_versions", ""), newVersion)) {
                warn.append("规则：").append(Schema.componentLabel(ownerCat)).append(" ")
                        .append(own.getOrDefault("model", "")).append(" 要求 ")
                        .append(Schema.componentLabel(category)).append(" 版本 ")
                        .append(r.getOrDefault("allowed_versions", ""))
                        .append("，本次填写 ").append(newVersion).append("；");
            }
        }
        return warn.toString();
    }

    /** 部件版本宽表，供 Excel 导出。 */
    public List<Map<String, String>> exportComponents() {
        return rows("SELECT c.*, d.iot_id, d.is_legacy FROM device_component c " +
                "JOIN device d ON d.device_id=c.device_id ORDER BY c.recorded_at DESC");
    }

    // ==================== V4：软件版本库（主管上传登记）/ 技术员选填 ====================

    /** 版本库清单：主管登记的全部版本（含已停用，停用不删除，历史档案仍可回溯）。 */
    public List<Map<String, String>> softwareVersions(String category, boolean activeOnly) {
        String where = activeOnly ? "WHERE status='ACTIVE' " : "";
        if (category == null || category.isEmpty()) {
            return rows("SELECT * FROM software_version " + where
                    + "ORDER BY category, version_no DESC, created_at DESC");
        }
        return rows("SELECT * FROM software_version " + where
                + "AND category=? ORDER BY version_no DESC, created_at DESC", category);
    }

    public Map<String, String> softwareVersion(String versionId) {
        return one("SELECT * FROM software_version WHERE version_id=?", versionId);
    }

    /** V5：软件版本只按五大核心部件选填，不再有「整机 / 通用」版本。 */
    public List<Map<String, String>> selectableVersions(String category) {
        return rows("SELECT * FROM software_version WHERE status='ACTIVE' "
                + "AND category=? ORDER BY version_no DESC", category);
    }

    /** V5 选填校验：版本必须存在、启用，且类别必须是五大核心部件之一并与目标部件一致。
     *  历史 WHOLE「整机系统」条目已停用，不再允许跨类别套用，杜绝技术员塞入任意版本号。 */
    public Map<String, String> resolveVersion(String versionId, String category) {
        if (versionId == null || versionId.trim().isEmpty()) return null;
        boolean validCat = false;
        for (String c : Schema.SOFTWARE_CATEGORIES) {
            if (c.equals(category)) { validCat = true; break; }
        }
        if (!validCat) return null;
        Map<String, String> sv = one(
                "SELECT * FROM software_version WHERE version_id=? AND status='ACTIVE'",
                versionId.trim());
        if (sv == null) return null;
        return category.equals(sv.getOrDefault("category", "")) ? sv : null;
    }

    /** 主管上传登记软件版本（含版本包归档与 SHA-256）。数据层再次校验权限，双保险。 */
    public String saveSoftwareVersion(String id, String category, String model,
                                      String versionNo, String versionType,
                                      String releaseDate, String releaseNote,
                                      String compatNote, AttachmentHelper.Info pkg) {
        if (!Session.can(Schema.OP_VERSION_MANAGE)) {
            log("permission", "software_version", "DENIED", "", versionNo,
                    Schema.roleLabel(Session.role()) + " 无权上传登记软件版本");
            return null;
        }
        if (category == null || category.isEmpty()) return null;
        if (versionNo == null || versionNo.trim().isEmpty()) return null;
        String mo = model == null ? "" : model.trim();
        String no = versionNo.trim();
        String oldId = id == null ? "" : id;
        Map<String, String> dup = one("SELECT version_id FROM software_version WHERE "
                        + "category=? AND COALESCE(model,'')=? AND version_no=? "
                        + "AND status='ACTIVE' AND version_id<>?",
                category, mo, no, oldId);
        if (dup != null) return null;

        ContentValues v = new ContentValues();
        v.put("category", category);
        v.put("model", mo);
        v.put("version_no", no);
        v.put("version_type", versionType == null ? Schema.VT_FIRMWARE : versionType);
        v.put("release_date", releaseDate == null ? "" : releaseDate.trim());
        v.put("release_note", releaseNote == null ? "" : releaseNote.trim());
        v.put("compat_note", compatNote == null ? "" : compatNote.trim());
        v.put("status", Schema.V_ACTIVE);
        if (pkg != null) {
            // V15.31：package_path 存服务端 fileId（附件下载走 /app/file/{fileId}），
            // 不再存本机路径 —— 本机路径换一台 PDA 打不开。本机原件仍由 AttachmentHelper 归档。
            v.put("package_name", pkg.name);
            v.put("package_path", pkg.fileId == null ? "" : pkg.fileId);
            v.put("package_mime", pkg.mime);
            v.put("package_size", pkg.size);
            v.put("package_sha256", pkg.sha256);
        }
        if (oldId.isEmpty()) {
            id = uuid();
            v.put("version_id", id);
            v.put("created_by", Session.name());
            v.put("created_by_role", Session.role());
            v.put("created_at", now());
            db.insert("software_version", null, v);
            log("software_version", id, "CREATE", "", toJson(v),
                    "主管上传登记软件版本 " + no + "（" + Schema.componentLabel(category) + "）");
            enqueue("software_version", id, "CREATE", v);
        } else {
            v.put("updated_by", Session.name());
            v.put("updated_at", now());
            int n = db.update("software_version", v, "version_id=?", new String[]{oldId});
            if (n == 0) return null;
            log("software_version", oldId, "UPDATE", "", toJson(v), "编辑软件版本 " + no);
            enqueue("software_version", oldId, "UPDATE", v);
        }
        return id;
    }

    /**
     * 版本包的服务端文件号（V15.31）。package_path 存的是 fileId（UUID，不带路径分隔符）；
     * 老数据里可能存的是本机路径，这种拿不到 fileId，返回空串（下载时再提示）。
     */
    public static String versionPackageFileId(Map<String, String> v) {
        String p = v == null ? "" : v.getOrDefault("package_path", "");
        p = p == null ? "" : p.trim();
        if (p.isEmpty() || p.contains("/") || p.contains("\\")) return "";
        return p;
    }

    /** 只停用不删除：已写入设备档案的版本快照不受影响。 */
    public boolean setSoftwareVersionStatus(String id, String status) {
        if (!Session.can(Schema.OP_VERSION_MANAGE)) {
            log("permission", id, "DENIED", "", "", "无权变更软件版本状态");
            return false;
        }
        if (id == null || id.isEmpty()) return false;
        String st = Schema.V_DISABLED.equals(status) ? Schema.V_DISABLED : Schema.V_ACTIVE;
        ContentValues v = new ContentValues();
        v.put("status", st);
        v.put("updated_by", Session.name());
        v.put("updated_at", now());
        int n = db.update("software_version", v, "version_id=?", new String[]{id});
        if (n == 0) return false;
        log("software_version", id, st.equals(Schema.V_ACTIVE) ? "ENABLE" : "DISABLE",
                "", "", (st.equals(Schema.V_ACTIVE) ? "启用 " : "停用 ") + "软件版本 " + id);
        return true;
    }

    // V5：业务上已取消「整机软件版本」，设备级版本选填接口整体移除。
    // 软件版本一律挂在五大核心部件台账上，走 replaceComponent / addComponent 的受控选填。

    /** 演示版本库：由「主管」预置，便于技术员体验按部件选填；真实使用时由主管逐条上传登记。 */
    public void seedSoftwareVersions() {
        Map<String, String> m = one("SELECT COUNT(*) AS n FROM software_version");
        if (m != null && !"0".equals(m.get("n"))) return;
        // V5：只登记五大核心部件的软件版本，不再有「整机系统软件」
        String[][] seed = {
                {Schema.C_HMI, "TP-07i", "HMI-3.2.1", Schema.VT_HMI_PROGRAM,
                        "2026-08-11", "7 寸触摸屏程序 3.2.1", "须配主板 MB-V2"},
                {Schema.C_HMI, "TP-10i", "HMI-4.0.2", Schema.VT_HMI_PROGRAM,
                        "2026-10-08", "10 寸触摸屏程序 4.0.2", "须配主板 MB-V3"},
                {Schema.C_PLC, "S7-1200", "PLC-V4.5.1", Schema.VT_PLC_PROGRAM,
                        "2026-07-02", "西门子 S7-1200 程序 V4.5.1", "收卷固件须 1.x"},
                {Schema.C_PLC, "FX5U", "PLC-V1.2.0", Schema.VT_PLC_PROGRAM,
                        "2026-03-15", "三菱 FX5U 程序 V1.2.0", "—"},
                {Schema.C_MAINBOARD, "MB-V2", "MB-FW-1.4.2", Schema.VT_FIRMWARE,
                        "2026-06-28", "主板 V2 固件 1.4.2", "—"},
                {Schema.C_MAINBOARD, "MB-V3", "MB-FW-2.0.1", Schema.VT_FIRMWARE,
                        "2026-09-30", "主板 V3 固件 2.0.1", "支持 4G 物联"},
                {Schema.C_REWIND, "RW-S200", "RW-FW-1.8", Schema.VT_FIRMWARE,
                        "2026-04-12", "收卷伺服固件 1.8", "—"},
                {Schema.C_UNWIND, "UW-S200", "UW-FW-1.8", Schema.VT_FIRMWARE,
                        "2026-04-12", "放卷伺服固件 1.8", "—"}
        };
        for (String[] x : seed) {
            ContentValues v = new ContentValues();
            v.put("version_id", uuid());
            v.put("category", x[0]);
            v.put("model", x[1]);
            v.put("version_no", x[2]);
            v.put("version_type", x[3]);
            v.put("release_date", x[4]);
            v.put("release_note", x[5]);
            v.put("compat_note", x[6]);
            v.put("package_name", "");
            v.put("package_path", "");
            v.put("package_mime", "");
            v.put("package_size", 0);
            v.put("package_sha256", "");
            v.put("status", Schema.V_ACTIVE);
            v.put("created_by", "李主管（演示数据）");
            v.put("created_by_role", Schema.R_ADMIN);
            v.put("created_at", now());
            db.insert("software_version", null, v);
        }
    }

    public Context context() { return app; }
}
