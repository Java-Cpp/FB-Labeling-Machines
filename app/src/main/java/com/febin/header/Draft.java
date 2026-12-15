package com.febin.header;

import android.content.Context;

import org.json.JSONArray;
import org.json.JSONObject;

import java.util.List;
import java.util.Map;

/**
 * 草稿层（V11）：所有修改先暂存，页面底部点「提交」才写业务表。
 *
 * 为什么要这一层：原来很多动作是"点一下就落库"——停用目录条目、改设备状态、
 * 补部件版本、勾配件、归档附件。点错了只能翻审计流水解释，现场也没有"我再想想"的余地。
 * 现在统一成：改动先按「账号 + 页面」存进 edit_draft，页面底部出现
 * 「待提交 N 项 · 提交 / 放弃」，提交时才调用 Db 里原来的写方法
 * （事件、审计、同步队列一样不少，只是晚一步写）。
 *
 * 几种约定：
 *  - page：页面标识（同一页面内的改动一起提交、一起放弃），见下面的 PAGE_* 常量。
 *  - kind：提交时走哪条分发分支，决定调哪个 Db 方法。
 *  - field：字段级草稿用它做覆盖键；动作级草稿留空。
 *  - payload：JSON，提交时需要的完整参数（含 deviceId 这类不展示的字段）。
 */
final class Draft {

    static final String PAGE_DEVICE = "device";       // 设备档案（三个页签共用一份）
    static final String PAGE_CATALOG = "catalog";     // 型号与配件子页
    static final String PAGE_COMPONENT = "component"; // 部件版本页
    static final String PAGE_ORDERS = "orders";       // 订单台账
    static final String PAGE_TICKETS = "tickets";     // 售后工单
    static final String PAGE_USERS = "users";         // 用户管理
    static final String PAGE_APPROVAL = "approval";   // 复机审批
    static final String PAGE_VERSIONS = "versions";   // 软件版本库

    // ---------- 页面侧调用（V14.6：不再暂存，改成「一事一确认，确定即发送」） ----------

    /** 提交成功后页面怎么刷新自己：默认 Activity 重建，页面可覆盖成更轻的 render()。 */
    private static Runnable refreshHook;

    /** 只有一笔在飞，连点两下不会重复提交同一条。 */
    private static volatile boolean submitting = false;

    /** 最近一次失败的具体原因（上传失败多半是网络或地址不对，直接让人看见）。 */
    static volatile String lastError = "";

    /** 这一笔是什么时候开始的：卡太久要允许重开，不能被 submitting 永久锁住。 */
    private static volatile long submitStartAt = 0L;

    static void setRefresh(Runnable r) {
        refreshHook = r;
    }

    private static void runRefresh() {
        if (refreshHook != null) refreshHook.run();
    }

    /**
     * 字段级修改：确认后立即提交。
     *
     * 原来是「改动先入 edit_draft，页面底部点提交才落库」，现场用起来多一步；
     * 现在每次改完弹一个确认框，点「确定」就发送，失败也只影响这一条。
     */
    static void field(Context c, String page, String kind, String entityId, String field,
                      String label, String before, String after, JSONObject payload) {
        action(c, page, kind, entityId, label, before, after, payload);
    }

    /** 动作级修改：先确认，确定就走 {@link #submitNow}，不再写草稿。 */
    static void action(Context c, String page, String kind, String entityId,
                       String label, String before, String after, JSONObject payload) {
        if (!Session.loggedIn()) return;
        if (!(c instanceof android.app.Activity)) return;
        final android.app.Activity a = (android.app.Activity) c;
        Ui.confirm(a, "确认提交？",
                summaryText(label, before, after) + "\n\n点「确定」立即发送，不用再点提交。",
                () -> submitNow(a, kind, label, payload));
    }

    /** 确认框里那一句人话：从哪改到哪。 */
    private static String summaryText(String label, String before, String after) {
        String b = orEmpty(before);
        String af = orEmpty(after);
        if (b.isEmpty() && af.isEmpty()) return label;
        if (b.isEmpty()) return label + "：" + af;
        if (af.isEmpty()) return label + "：" + b + " → （清空）";
        return label + "：" + b + " → " + af;
    }

    /**
     * 立即提交一条：后台线程跑 apply（附件要上传，不能压主线程），
     * 完成后回 UI 提示并刷新页面。失败只丢这一条，不影响其它操作。
     */
    static void submitNow(final Context c, final String kind, final String label,
                          final JSONObject payload) {
        submitNow(c, kind, label, payload, false);
    }

    static void submitNow(final Context c, final String kind, final String label,
                          final JSONObject payload, boolean warned) {
        if (!Session.loggedIn()) return;
        final android.app.Activity a = (android.app.Activity) c;
        // 公网隧道上传大文件基本必失败（实测只有 ~12KB/s），先劝一次，别让人干等
        if (!warned && "doc.add".equals(kind)) {
            long sz = 0;
            try {
                sz = Long.parseLong(payload == null ? "0" : payload.optString("size", "0"));
            } catch (Exception ignored) {}
            String base = Api.currentBase(a);
            if (sz > 512 * 1024 && (base.contains("cpolar") || base.contains("ngrok")
                    || base.contains("natapp") || base.contains("tunnel"))) {
                final long fsz = sz;
                Ui.confirm(a, "当前走公网隧道，大文件很难传上去",
                        "这个文件 " + AttachmentHelper.sizeText(fsz) + "，而隧道实测只有约 12 KB/s："
                                + "2.5MB 要三分钟以上，中途极易被服务器判超时。\n\n"
                                + "建议：手机连电脑同一 WiFi，去「更多功能 · 设后端地址」填 "
                                + "http://192.168.0.122:8080，再传一次（局域网 9MB/s）。\n\n"
                                + "仍要尝试吗？",
                        () -> submitNow(a, kind, label, payload, true));
                return;
            }
        }
        // 兜底：上一笔卡在网络上超过 2 分钟就允许重开，别让后面所有操作都提示"还在提交"
        if (submitting && System.currentTimeMillis() - submitStartAt < 120000) {
            Ui.toast(a, "上一笔还在提交，请稍候");
            return;
        }
        submitting = true;
        submitStartAt = System.currentTimeMillis();

        final Api.UploadControl ctl = new Api.UploadControl();
        // 只有真在传文件的那一笔才给取消；改状态这类一瞬间的事不给按钮，免得闪一下干扰
        final boolean canCancel = "doc.add".equals(kind);

        // 「取消上传」：点按钮、点框外、按返回键都算，立刻把界面退回可用、把这条连接断掉。
        // 先恢复界面再等后台醒来 —— 弱网下 write 不一定马上抛异常，
        // 不能让人对着一个关不掉的框干等。
        final android.content.DialogInterface.OnClickListener stop =
                (dlg, which) -> {
                    if (ctl.cancelled()) return;
                    ctl.cancel();
                    submitting = false;
                    lastError = "";
                    if (dlg != null) dlg.dismiss();
                    Ui.toast(a, ctl.sentAll()
                            ? "已取消等待 · 文件可能已到服务器，但不会记到设备上"
                            : "已取消上传 · 文件没有传到服务器");
                };

        // 用 AlertDialog 而不是 ProgressDialog：只有 builder 阶段设的按钮才稳定显示，
        // ProgressDialog 在 show() 之后 setButton，这类主题下按钮根本不出现（实测踩到）。
        final android.app.AlertDialog pd = new android.app.AlertDialog.Builder(a)
                .setTitle("提交中 · " + label)
                .setMessage("正在发送…")
                .setNegativeButton(canCancel ? "取消上传" : null, canCancel ? stop : null)
                .setCancelable(canCancel)
                .create();
        if (canCancel) {
            pd.setOnCancelListener(d -> stop.onClick(pd,
                    android.content.DialogInterface.BUTTON_NEGATIVE));
        }
        pd.show();

        new Thread(() -> {
            boolean ok;
            Map<String, String> d = new java.util.HashMap<>();
            d.put("kind", kind);
            d.put("label", label);
            d.put("payload", payload == null ? "{}" : payload.toString());
            final long t0 = System.currentTimeMillis();
            Api.UploadProgress prog = new Api.UploadProgress() {
                @Override public void onProgress(long sent, long total, long ms) {
                    a.runOnUiThread(() -> {
                        if (a.isFinishing() || !pd.isShowing()) return;
                        long sec = Math.max(1, ms / 1000);
                        long kbps = sent / 1024 / sec;
                        int pct = total <= 0 ? 0 : (int) (sent * 100 / total);
                        pd.setMessage("已发送 " + AttachmentHelper.sizeText(sent) + " / "
                                + AttachmentHelper.sizeText(total) + " · " + pct + "%\n"
                                + kbps + " KB/s · " + sec + "s · 点下方可取消");
                    });
                }

                @Override public void onSent(long total, long ms) {
                    a.runOnUiThread(() -> {
                        if (a.isFinishing() || !pd.isShowing()) return;
                        pd.setMessage("数据已发出（" + AttachmentHelper.sizeText(total) + "）\n"
                                + "等服务器回执…通道慢时这一步最久");
                    });
                }
            };
            try {
                // V15.30：离线只读，修改必须在线。先 ping 服务器确认可达且令牌有效；
                // 离线直接拒绝，不写本地、不产生 sync_queue 记录（避免离线排队后补传造成覆盖 / ABA）。
                if (!CloudSync.onlineNow(a)) {
                    lastError = "当前离线，无法修改（离线只读，不排队写入）。\n\n"
                            + "请确认手机网络、今天的服务器地址，以及电脑后端 8080 已启动；"
                            + "改好后重新提交。";
                    ok = false;
                } else {
                    ok = apply(a, Db.get(a), d, prog, ctl);
                }
            } catch (Exception e) {
                android.util.Log.e("DraftNow", "提交异常 kind=" + kind + " label=" + label, e);
                ok = false;
            }
            final boolean done = ok;
            final long ms = System.currentTimeMillis() - t0;
            final String why = lastError;
            lastError = "";
            submitting = false;
            a.runOnUiThread(() -> {
                if (ctl.cancelled()) return;   // 取消时已恢复界面并提示过，别再弹一次
                if (pd.isShowing()) pd.dismiss();
                if (a.isFinishing()) return;
                if (done) {
                    Ui.toast(a, "已提交 · " + label + "（" + (ms / 1000) + "s）");
                    runRefresh();
                    // 立刻上行：别的设备/别的账号马上就能看到，不用等回首页才同步
                    CloudSync.pushAsync(a);
                } else if (why.isEmpty()) {
                    Ui.toast(a, "提交失败（" + (ms / 1000) + "s）· 检查网络后重试");
                } else {
                    Ui.info(a, "提交失败 · " + label + "（" + (ms / 1000) + "s）",
                            why + "\n\n当前后端：" + Api.currentBase(a) + "\n"
                                    + "若耗时很长且速度只有几十 KB/s，就是通道太慢（多为公网隧道）；"
                                    + "换成本机局域网地址再试，或用首页「更多功能 · 网络自检」对比。");
                }
            });
        }, "draft-now").start();
    }

    static int count(Context c, String page) {
        if (!Session.loggedIn()) return 0;
        return Db.get(c).draftsCount(Session.id(), page);
    }

    static List<Map<String, String>> list(Context c, String page) {
        return Db.get(c).drafts(Session.id(), page);
    }

    static void remove(Context c, String draftId) {
        Db.get(c).draftDelete(draftId);
    }

    static void clear(Context c, String page) {
        if (!Session.loggedIn()) return;
        Db.get(c).draftClear(Session.id(), page);
    }

    /** 表单回填：有草稿用草稿值，没有就返回 null（调用方用库里的值）。 */
    static String value(Context c, String page, String kind, String entityId, String field) {
        if (!Session.loggedIn()) return null;
        return Db.get(c).draftValue(Session.id(), page, kind, entityId, field);
    }

    /**
     * 某台设备下"还没提交"的附件草稿（kind=doc.add）。
     * 附件卡片用它把暂存在本机的照片 / 录像直接列出来：可预览、可删除，提交后才上传。
     */
    static List<Map<String, String>> docDrafts(Context c, String deviceId) {
        List<Map<String, String>> out = new java.util.ArrayList<>();
        if (!Session.loggedIn()) return out;
        for (Map<String, String> d : Db.get(c).drafts(Session.id(), PAGE_DEVICE)) {
            if (!"doc.add".equals(d.get("kind"))) continue;
            try {
                JSONObject p = new JSONObject(orEmpty(d.get("payload")));
                if (!deviceId.equals(p.optString("deviceId"))) continue;
                Map<String, String> m = new java.util.HashMap<>();
                m.put("draft_id", d.get("draft_id"));
                m.put("name", p.optString("name"));
                m.put("path", p.optString("path"));
                m.put("mime", p.optString("mime"));
                m.put("type", p.optString("type"));
                m.put("size", p.optString("size"));
                m.put("at", d.get("created_at"));
                out.add(m);
            } catch (Exception ignored) {}
        }
        return out;
    }

    private static String orEmpty(String s) {
        return s == null ? "" : s;
    }

    /** 一条草稿的人话摘要，如「存放位置：中试车间 → 一号线」。 */
    static String summary(Map<String, String> d) {
        String label = d.getOrDefault("label", "");
        String before = d.getOrDefault("before_value", "");
        String after = d.getOrDefault("after_value", "");
        if (before.isEmpty() && after.isEmpty()) return label;
        if (before.isEmpty()) return label + "：" + after;
        if (after.isEmpty()) return label + "：" + before + " → （清空）";
        return label + "：" + before + " → " + after;
    }

    /**
     * 提交一整页的草稿。
     *
     * 返回 {成功条数, 失败条数}。失败的草稿留在原地（不会悄悄丢），
     * 页面刷新后底部条上的数字就是还剩下的项数。
     */
    static int[] commit(Context c, String page) {
        int ok = 0, fail = 0;
        if (!Session.loggedIn()) return new int[]{0, 0};
        Db db = Db.get(c);
        // V15.30：离线只读 —— 批量提交也必须先在线
        if (!CloudSync.onlineNow(c)) {
            lastError = "当前离线，无法提交修改（离线只读，不排队写入）。\n请连上服务器后重试。";
            return new int[]{0, db.drafts(Session.id(), page).size()};
        }
        for (Map<String, String> d : db.drafts(Session.id(), page)) {
            boolean done;
            try {
                done = apply(c, db, d);
                if (!done) {
                    android.util.Log.w("DraftCommit", "提交未成功 kind=" + d.get("kind")
                            + " label=" + d.get("label") + " payload=" + d.get("payload"));
                }
            } catch (Exception e) {
                android.util.Log.e("DraftCommit", "提交异常 kind=" + d.get("kind")
                        + " label=" + d.get("label"), e);
                done = false;
            }
            if (done) {
                db.draftDelete(d.get("draft_id"));
                ok++;
            } else {
                fail++;
            }
        }
        return new int[]{ok, fail};
    }

    // ---------- 提交时的分发 ----------

    private static boolean apply(Context c, Db db, Map<String, String> d) throws Exception {
        return apply(c, db, d, null);
    }

    private static boolean apply(Context c, Db db, Map<String, String> d,
                                 Api.UploadProgress cb) throws Exception {
        return apply(c, db, d, cb, null);
    }

    private static boolean apply(Context c, Db db, Map<String, String> d,
                                 Api.UploadProgress cb, Api.UploadControl ctl) throws Exception {
        String kind = d.getOrDefault("kind", "");
        JSONObject p = new JSONObject(d.getOrDefault("payload", "{}"));

        // ---- 设备档案 ----
        if ("device.field".equals(kind)) {
            return db.updateDeviceField(str(p, "deviceId"), str(p, "field"), str(p, "value"));
        }
        if ("device.type".equals(kind)) {
            return db.setDeviceCatalog(str(p, "deviceId"), str(p, "typeId"), null);
        }
        if ("device.acc".equals(kind)) {
            return db.setDeviceCatalog(str(p, "deviceId"), null, str(p, "accSnapshot"));
        }
        if ("device.status".equals(kind)) {
            return db.setStatus(str(p, "deviceId"), str(p, "status"));
        }
        if ("device.bind".equals(kind)) {
            return db.bindOrder(str(p, "deviceId"), str(p, "orderId"), str(p, "reason")) != null;
        }
        if ("device.unbind".equals(kind)) {
            return db.unbindOrder(str(p, "deviceId"), str(p, "reason"));
        }
        if ("doc.add".equals(kind)) {
            // V12：提交这一步才真正上传 —— 先传文件拿到服务端资源路径，再落本地行。
            // 上传失败就别写行（否则会留下一条"有记录没文件"的附件），草稿留在原地等下次重试。
            java.io.File local = new java.io.File(str(p, "path"));
            if (!local.exists()) {
                android.util.Log.w("DraftUpload", "本地文件已不存在：" + local.getPath());
                return false;
            }
            android.util.Log.i("DraftUpload", "开始上传 " + local.getPath()
                    + " (" + local.length() + "B) mime=" + str(p, "mime"));
            Api.Result up = Api.upload(c, local, str(p, "mime"), str(p, "type"),
                    str(p, "deviceId"), cb, str(p, "name"), ctl);
            android.util.Log.i("DraftUpload", "上传返回 http=" + up.http + " code=" + up.code
                    + " ms=" + up.ms + " fileId=" + up.fileId + " err=" + up.error);
            if (up.cancelled) {
                // 人点了「取消上传」：文件没传完就不登记这一行，别留下"有记录没文件"的附件
                android.util.Log.i("DraftUpload", "上传被取消 sentAll="
                        + (ctl != null && ctl.sentAll()));
                return false;
            }
            if (!up.ok()) {
                lastError = "上传失败：" + (up.netError
                        ? "连不上服务器（" + up.error + "）"
                        : "http=" + up.http + " code=" + up.code + " " + up.msg)
                        + "\n文件：" + local.getName() + "（"
                        + AttachmentHelper.sizeText(local.length()) + "）";
                android.util.Log.w("DraftUpload", "上传失败 code=" + up.code
                        + " msg=" + up.msg + " err=" + up.error);
                // 连不上就当地址失效（隧道每天换域名）：清掉地址，回登录页重填（V15.28 不再自动探测）
                if (up.netError) Api.forgetBase(c);
                return false;
            }
            long size = 0;
            try { size = Long.parseLong(str(p, "size")); } catch (Exception ignored) {}
            return db.addDoc(str(p, "deviceId"), str(p, "type"), str(p, "name"),
                    str(p, "path"), str(p, "mime"), size, str(p, "sha256"), "",
                    up.fileId, up.resourcePath) != null;
        }
        if ("accept".equals(kind)) {
            return db.acceptDevice(str(p, "deviceId"), str(p, "result"), str(p, "summary"),
                    str(p, "checks"), info(p, "video"), info(p, "photo")) != null;
        }
        if ("assign".equals(kind)) {
            return db.assignTask(str(p, "deviceId"), str(p, "taskKind"), str(p, "assignee"),
                    str(p, "note"), str(p, "ticketId")) != null;
        }
        if ("ticket.create".equals(kind)) {
            return db.addTicket(str(p, "deviceId"), str(p, "issueType"), str(p, "issue"),
                    str(p, "owner")) != null;
        }
        if ("ticket.follow".equals(kind)) {
            return db.appendFollowUp(str(p, "ticketId"), str(p, "text"));
        }
        if ("ticket.close".equals(kind)) {
            return db.closeTicket(str(p, "ticketId"));
        }

        // ---- 部件版本 ----
        if ("component.replace".equals(kind)) {
            return db.replaceComponent(str(p, "deviceId"), str(p, "category"),
                    str(p, "model"), "", str(p, "fw"), str(p, "prog"), "", "",
                    str(p, "reason"), "") != null;
        }
        if ("component.delete".equals(kind)) {
            return db.deleteComponent(str(p, "deviceId"), str(p, "category"));
        }

        // ---- 型号与配件目录 ----
        if ("catalog.entry".equals(kind)) {
            return db.saveCatalogEntry(str(p, "kind"), str(p, "id"), str(p, "name"),
                    str(p, "model"), str(p, "spec"), str(p, "imagePath"),
                    intOf(p, "sortNo")) != null;
        }
        if ("catalog.comp".equals(kind)) {
            return db.saveComponentCatalog(str(p, "id"), str(p, "category"), str(p, "model"),
                    str(p, "version"), str(p, "spec"), str(p, "imagePath"),
                    intOf(p, "sortNo")) != null;
        }
        if ("catalog.rule".equals(kind)) {
            return db.saveCompatRule(str(p, "id"), str(p, "category"), str(p, "model"),
                    str(p, "partnerCategory"), str(p, "allowed"), str(p, "note"),
                    str(p, "imagePath"), intOf(p, "sortNo")) != null;
        }
        if ("catalog.image".equals(kind)) {
            String ck = str(p, "kind");
            String cid = str(p, "id");
            Map<String, String> m = db.catalogItem(ck, cid);
            if (m == null) return false;
            String path = str(p, "path");
            int sort = 0;
            try { sort = Integer.parseInt(m.getOrDefault("sort_no", "0")); } catch (Exception ignored) {}
            if (Db.KIND_COMP.equals(ck)) {
                return db.saveComponentCatalog(cid, m.get("category"), m.get("model"),
                        m.get("default_version"), m.get("spec"), path, sort) != null;
            }
            if (Db.KIND_RULE.equals(ck)) {
                return db.saveCompatRule(cid, m.get("category"), m.get("model"),
                        m.get("partner_category"), m.get("allowed_versions"), m.get("note"),
                        path, sort) != null;
            }
            return db.saveCatalogEntry(ck, cid, m.get("name"), m.get("model"),
                    m.get("spec"), path, sort) != null;
        }
        if ("catalog.active".equals(kind)) {
            return db.setCatalogActive(str(p, "kind"), str(p, "id"), p.optBoolean("active", true));
        }
        if ("version.save".equals(kind)) {
            AttachmentHelper.Info pkg = info(p, "pkg");
            if (pkg != null && pkg.path != null && !pkg.path.isEmpty()) {
                // V15.31：版本包真正上传到服务端文件库（而不是只记本机路径），
                // 返回的 fileId 存进 software_version.package_path，其它 PDA 可凭 fileId 下载。
                java.io.File local = new java.io.File(pkg.path);
                if (!local.exists()) {
                    lastError = "版本包文件已不存在：" + pkg.name + "\n请重新选择版本包后再提交。";
                    return false;
                }
                pkg.size = local.length();
                Api.Result up = Api.upload(c, local, pkg.mime, "VERSION_PACKAGE", "",
                        null, pkg.name, null);
                if (!up.ok()) {
                    lastError = "版本包上传失败：" + (up.netError
                            ? "连不上服务器（" + up.error + "）"
                            : "http=" + up.http + " code=" + up.code + " " + up.msg)
                            + "\n文件：" + pkg.name + "（"
                            + AttachmentHelper.sizeText(local.length()) + "）";
                    if (up.netError) Api.forgetBase(c);
                    return false;
                }
                pkg.fileId = up.fileId == null ? "" : up.fileId;
                if (pkg.fileId.isEmpty()) {
                    lastError = "版本包上传成功但服务端没有返回 fileId，无法登记。";
                    return false;
                }
            }
            return db.saveSoftwareVersion(str(p, "id"), str(p, "category"), str(p, "model"),
                    str(p, "no"), str(p, "type"), str(p, "releaseDate"),
                    str(p, "note"), str(p, "compatNote"), pkg) != null;
        }
        if ("version.disable".equals(kind) || "version.enable".equals(kind)) {
            return db.setSoftwareVersionStatus(str(p, "versionId"),
                    "version.enable".equals(kind) ? Schema.V_ACTIVE : Schema.V_DISABLED);
        }

        // ---- 订单台账 ----
        if ("order.save".equals(kind)) {
            String id = db.saveOrder(str(p, "id"), str(p, "no"), str(p, "customer"),
                    str(p, "dept"), str(p, "sales"), str(p, "debug"), str(p, "note"));
            if (id == null) return false;
            String ext = str(p, "ext");
            if (!ext.isEmpty()) db.saveOrderExternalId(id, ext);
            return true;
        }

        // ---- 工单 ----
        if ("ticket.assign".equals(kind)) {
            return db.assignTicket(str(p, "ticketId"), str(p, "owner"));
        }

        // ---- 用户管理 ----
        if ("user.status".equals(kind)) {
            return db.setUserStatus(str(p, "uid"), str(p, "status"));
        }
        if ("user.approve".equals(kind)) {
            return db.approveUser(str(p, "uid"), str(p, "role"));
        }

        // ---- 复机审批 ----
        if ("refresh.review".equals(kind)) {
            String reqId = str(p, "reqId");
            db.reviewRefreshRequest(reqId, p.optBoolean("approve", false), str(p, "note"));
            return db.isRefreshRequestHandled(reqId);
        }

        return false;
    }

    /** 验收视频 / 照片的元数据：文件在点选时已落盘，提交时只补登记。 */
    private static AttachmentHelper.Info info(JSONObject p, String key) {
        if (!p.has(key) || p.isNull(key)) return null;
        JSONObject o = p.optJSONObject(key);
        if (o == null) return null;
        AttachmentHelper.Info i = new AttachmentHelper.Info();
        i.name = str(o, "name");
        i.path = str(o, "path");
        i.mime = str(o, "mime");
        i.sha256 = str(o, "sha256");
        try { i.size = Long.parseLong(str(o, "size")); } catch (Exception ignored) {}
        return i;
    }

    /** 把附件元数据写进 payload，供验收提交时还原。 */
    static JSONObject pack(AttachmentHelper.Info i) {
        if (i == null) return null;
        JSONObject o = new JSONObject();
        try {
            o.put("name", i.name);
            o.put("path", i.path);
            o.put("mime", i.mime);
            o.put("size", i.size);
            o.put("sha256", i.sha256);
        } catch (Exception ignored) {}
        return o;
    }

    static JSONObject json() {
        return new JSONObject();
    }

    /** 新建类草稿需要一个临时实体号：不然后一次新增会覆盖前一条。 */
    static String token() {
        return "new-" + java.util.UUID.randomUUID().toString().substring(0, 8);
    }

    /** 小工具：往 payload 里塞值（吞掉 JSONException，调用处不用套 try）。 */
    static JSONObject put(JSONObject o, String k, String v) {
        try { o.put(k, v == null ? "" : v); } catch (Exception ignored) {}
        return o;
    }

    static JSONObject put(JSONObject o, String k, Object v) {
        try { o.put(k, v); } catch (Exception ignored) {}
        return o;
    }

    /** 勾选配件的 id 列表 → 快照（与 Db.buildAccessorySnapshot 同一套格式）。 */
    static String accSnapshot(Context c, JSONArray ids) {
        java.util.List<String> picked = new java.util.ArrayList<>();
        for (int i = 0; i < ids.length(); i++) picked.add(ids.optString(i, ""));
        return Db.get(c).buildAccessorySnapshot(picked);
    }

    private static String str(JSONObject o, String k) {
        return o == null ? "" : o.optString(k, "");
    }

    private static int intOf(JSONObject o, String k) {
        return o == null ? 0 : o.optInt(k, 0);
    }

    private Draft() {}
}
