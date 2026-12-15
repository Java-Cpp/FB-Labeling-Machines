package com.febin.header;

import android.app.Activity;
import android.content.Intent;
import android.net.Uri;
import android.os.Bundle;
import android.view.ViewGroup;
import android.widget.EditText;
import android.widget.LinearLayout;
import android.widget.TextView;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.BufferedReader;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * 老机器补录（上系统之前就已经出货的存量机）。V5.1：一步一问向导。
 * 不补造调试视频与交接签字，只用一条「存量补录」事件说明历史来源与缺失项；
 * 补录后立刻能被售后扫码命中，但不计入本期安装量 / 待出货统计。
 */
public class LegacyActivity extends Activity {

    private static final int REQ_SCAN = 6201;
    private static final int REQ_CSV = 6202;

    private static final String[] STEPS = {
            "先扫老机器身上的码", "这台老机器是什么型号？", "大概什么时候出的货？",
            "客户和旧订单还记得吗？", "有纸质台账吗？", "记一下部件版本", "核对一下，就补录"
    };

    private static final String[][] FIELDS = {
            {"model", "标头型号", "点上面按钮按参数生成；记不清再手填"},
            {"installDate", "历史安装日期", "点这里选日期（记不清就留空）"},
            {"shipDate", "历史出货日期", "点这里选日期（留空 = 不详）"},
            {"orderNo", "历史订单号（选填）", "如 SO-2023-0088"},
            {"customer", "客户 / 使用部门（选填）", "如 华东食品 · 包装一车间"},
            {"receiver", "接货人（选填）", "如 赵收货"},
            {"note", "资料缺失说明 / 非标外径备注", "如 只查到出货年月，调试记录已遗失"}
    };

    /** 每一步要显示的输入项（按 FIELDS 的 key）。 */
    private static final String[][] STEP_FIELDS = {
            {}, {"model"}, {"installDate", "shipDate"},
            {"orderNo", "customer", "receiver", "note"}, {}, {}, {}
    };

    private Ui.Screen screen;
    private Ui.Wizard wiz;
    private final Map<String, String> values = new LinkedHashMap<>();
    private final Map<String, EditText> inputs = new LinkedHashMap<>();
    private final Map<String, Map<String, String>> compDraft = new LinkedHashMap<>();
    private AttachmentHelper.Info evidence;
    private TextView evidenceLabel, compLabel;
    private String legacySource = "纸质台账";
    private String legacyStatus = Schema.S_SHIPPED;

    @Override protected void onCreate(Bundle b) {
        super.onCreate(b);
        if (!Session.guard(this, Schema.OP_LEGACY_CREATE)) {
            Ui.toast(this, "当前账号无权补录老机器，已记入审计流水");
            finish();
            return;
        }
        screen = Ui.screen(this, "老机器补录", "上系统前就出货的老机器，扫旧码补一份档", true).crumb("首页 › 设备与扫码 › 老机器补录");
        String pre = getIntent().getStringExtra("iot_id");
        if (pre != null && !pre.trim().isEmpty()) values.put("iot", pre.trim());
        wiz = new Ui.Wizard(this, screen, STEPS, this::renderStep, this::allowNext, this::submit);
        wiz.skipAsHint = true;   // V15.23：「跳过这步」做成一行小字，不占一块大按钮
        wiz.render();
    }

    private boolean allowNext(int i) {
        if (i == 0 && values.getOrDefault("iot", "").trim().isEmpty()) {
            Ui.toast(this, "先扫机身码，或点下面那行「手输编号」");
            return false;
        }
        return true;
    }

    private void renderStep(LinearLayout box, Ui.Wizard w) {
        cacheForm();
        scanBanner(box);
        switch (w.index) {
            case 0: stepCode(box, w); break;
            case 1: stepModel(box, w); break;
            case 2: case 3: stepFields(box, w); break;
            case 4: stepEvidence(box, w); break;
            case 5: stepComponents(box, w); break;
            default: stepConfirm(box, w); break;
        }
    }

    /** 每一步都能看到扫到的编号；最后一步发现没扫码，一键跳扫码页补扫。 */
    private void scanBanner(LinearLayout box) {
        String code = values.getOrDefault("iot", "").trim();
        TextView t = Ui.text(this, code.isEmpty() ? "还没扫码（可随时补扫）" : "已扫码：" + code,
                code.isEmpty() ? 14 : 15, code.isEmpty() ? R.color.warn : R.color.brand);
        t.setTypeface(null, android.graphics.Typeface.BOLD);
        box.addView(t);
        LinearLayout row = Ui.buttonRow(this);
        row.addView(Ui.button(this, code.isEmpty() ? "去扫码 / 补扫" : "重扫 / 换个码",
                R.color.brand_pale, R.color.brand, v -> launchScan()));
        box.addView(row);
    }

    private void launchScan() {
        cacheForm();
        startActivityForResult(Ui.top(this, ScanActivity.class)
                .putExtra(ScanActivity.EXTRA_PURPOSE, "LEGACY"), REQ_SCAN);
    }

    private void stepCode(LinearLayout box, Ui.Wizard w) {
        // 编号已由上面的 scanBanner 显示（已扫码：xxx），这里不再重复一行大字号
        // V15.23：原来「扫机身码 / 手输编号」两个大按钮占了半屏，扫码入口上面已经有了，
        // 这里只留一行小字兜底（扫不出来才用得上）
        TextView manual = Ui.text(this, "扫不出来？点这里手输编号", 12, R.color.brand);
        manual.setPadding(0, Ui.dp(this, 2), 0, Ui.dp(this, 8));
        manual.setOnClickListener(v -> Ui.form(this, "输入物联ID",
                new Ui.Field[]{Ui.Field.of("iot", "物联ID", "屏幕上显示或台账记录", "")},
                res -> {
                    cacheForm();
                    values.put("iot", res.getOrDefault("iot", "").trim());
                    wiz.refresh();
                }));
        box.addView(manual);
        box.addView(Ui.text(this, "有很多台要补？点下面一次性导入旧 Excel 台账。", 12, R.color.text_sub));
        box.addView(Ui.button(this, "CSV 批量导入旧台账", R.color.warn_pale, R.color.warn,
                v -> {
                    cacheForm();
                    Intent i = new Intent(Intent.ACTION_OPEN_DOCUMENT);
                    i.addCategory(Intent.CATEGORY_OPENABLE);
                    i.setType("*/*");
                    i.addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION);
                    startActivityForResult(Intent.createChooser(i, "选择 CSV 台账"), REQ_CSV);
                }));
        w.skippable = false;
    }

    private void stepModel(LinearLayout box, Ui.Wizard w) {
        box.addView(Ui.text(this, "当前型号：" + (values.getOrDefault("model", "").isEmpty()
                ? "还没填" : values.get("model")), 15, R.color.brand));
        box.addView(Ui.heroButton(this, "按 5 项参数生成型号",
                "系列 / 速度 / 方向 / 标签宽 / 料盘外径",
                R.color.brand, R.color.surface, v -> pickLegacyModel()));
        box.addView(Ui.text(this, "记不清型号就直接写。", 12, R.color.text_sub));
        inputs.clear();
        addField(box, "model");
        w.skippable = true;
    }

    private void stepFields(LinearLayout box, Ui.Wizard w) {
        box.addView(Ui.text(this, "留空会标「资料缺失」，都是选填。", 12, R.color.text_sub));
        inputs.clear();
        for (String key : STEP_FIELDS[w.index]) addField(box, key);
        w.skippable = true;
    }

    private void stepEvidence(LinearLayout box, Ui.Wizard w) {
        box.addView(Ui.text(this, "拍旧台账或铭牌，以后好核对。", 12, R.color.text_sub));
        box.addView(Ui.heroButton(this,
                evidence == null ? "拍张凭证照片" : "凭证已归档，可重拍",
                "没有就跳过", R.color.brand_pale, R.color.brand,
                v -> AttachmentHelper.takePhoto(this)));
        evidenceLabel = Ui.text(this, evidence == null ? "暂无凭证"
                : "已归档：" + evidence.name, 12, R.color.text_sub);
        box.addView(evidenceLabel);
        box.addView(Ui.optionButton(this, "资料来源 · " + legacySource,
                "点这里换", false, v -> Ui.select(this, "资料来源",
                Schema.LEGACY_SOURCES, Schema.LEGACY_SOURCES, (val, label) -> {
                    cacheForm(); legacySource = label; wiz.refresh();
                })));
        box.addView(Ui.optionButton(this, "现在状态 · " + Schema.statusLabel(legacyStatus),
                "点这里换", false, v -> Ui.select(this, "当前状态",
                new String[]{"已入库", "已出货", "已交付", "已停用"},
                new String[]{Schema.S_IN_STOCK, Schema.S_SHIPPED, Schema.S_DELIVERED,
                        Schema.S_SCRAPPED},
                (val, label) -> {
                    cacheForm(); legacyStatus = val; wiz.refresh();
                })));
        w.skippable = true;
    }

    private void stepComponents(LinearLayout box, Ui.Wizard w) {
        compLabel = Ui.text(this, "已记 " + compDraft.size() + "/5 类，查不到就跳过。",
                12, R.color.text_sub);
        box.addView(compLabel);
        for (String cat : Schema.COMPONENT_CATEGORIES) {
            final String c = cat;
            box.addView(Ui.optionButton(this, Schema.componentLabel(cat)
                            + (compDraft.containsKey(cat) ? "（已记）" : "（未记）"),
                    "点这里抄台账上的型号 / 版本", compDraft.containsKey(cat),
                    v -> editComponent(c)));
        }
        w.skippable = true;
    }

    private void stepConfirm(LinearLayout box, Ui.Wizard w) {
        cacheForm();
        Ui.kv(box, this, "物联ID", values.getOrDefault("iot", ""));
        Ui.kv(box, this, "型号", values.getOrDefault("model", "未填"));
        Ui.kv(box, this, "现在状态", Schema.statusLabel(legacyStatus));
        // 已入库的机器没有出货日期，这一行就不显示，免得以为漏填
        if (!Schema.S_IN_STOCK.equals(legacyStatus)) {
            Ui.kv(box, this, "出货日期", values.getOrDefault("shipDate", "不详"));
        }
        Ui.kv(box, this, "客户", values.getOrDefault("customer", "未填"));
        Ui.kv(box, this, "凭证", evidence == null ? "无纸质凭证" : evidence.name);
        Ui.kv(box, this, "部件版本", compDraft.size() + "/5 类");
        if (values.getOrDefault("iot", "").trim().isEmpty()) {
            box.addView(Ui.heroButton(this, "还没扫码 · 点这里补扫",
                    "扫完显示编号，确认后回到这一页直接补录",
                    R.color.warn_pale, R.color.warn, v -> launchScan()));
        }
        w.skippable = false;
    }

    private void addField(LinearLayout box, String key) {
        for (String[] f : FIELDS) {
            if (!f[0].equals(key)) continue;
            box.addView(Ui.text(this, f[1], 12, R.color.text_sub));
            EditText e = Ui.input(this, f[2], values.getOrDefault(key, ""),
                    "note".equals(key));
            // V15.11：日期不再手打 —— 现场多半记不住格式，点一下弹日历，少一类录入错误
            if (isDateKey(key)) {
                e.setFocusable(false);
                e.setCursorVisible(false);
                e.setClickable(true);
                e.setOnClickListener(v -> pickDate(key, e));
                e.setOnLongClickListener(v -> {
                    e.setText("");
                    values.put(key, "");
                    cacheForm();
                    Ui.toast(this, "已清空日期");
                    return true;
                });
            }
            box.addView(e, new LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));
            inputs.put(key, e);
            return;
        }
    }

    private static boolean isDateKey(String key) {
        return "installDate".equals(key) || "shipDate".equals(key);
    }

    /**
     * 日历选择日期（V15.11）：选择范围 2000 年 ~ 今天。
     *
     * <p>补录的都是历史机器，不该出现未来日期；出货日期默认跟着已填的安装日期走
     * （同一天出货或晚几天），没填就落到今天。长按输入框可清空。
     */
    private void pickDate(final String key, final EditText field) {
        // 出货日期默认继承已填的安装日期（同一天出货或晚几天），没填就落到今天
        String cur = field.getText().toString();
        if (cur.trim().isEmpty() && "shipDate".equals(key)) {
            cur = values.getOrDefault("installDate", "");
        }
        Ui.pickDate(this, cur, s -> {
            field.setText(s);
            values.put(key, s);
            cacheForm();
        });
    }

    private void cacheForm() {
        for (Map.Entry<String, EditText> e : inputs.entrySet()) {
            values.put(e.getKey(), e.getValue().getText().toString());
        }
    }

    @Override protected void onActivityResult(int req, int result, Intent data) {
        super.onActivityResult(req, result, data);
        if (req == REQ_SCAN) {
            if (result == RESULT_OK && data != null) {
                String code = data.getStringExtra(ScanActivity.EXTRA_IOT_ID);
                if (code != null && !code.trim().isEmpty()) {
                    cacheForm();
                    values.put("iot", code.trim());
                    wiz.refresh();
                }
            }
            return;
        }
        if (req == REQ_CSV) {
            if (result == RESULT_OK && data != null && data.getData() != null) {
                importCsv(data.getData());
            }
            return;
        }
        AttachmentHelper.Info info = AttachmentHelper.archive(this, req, result, data);
        if (info != null) {
            evidence = info;
            if (evidenceLabel != null) evidenceLabel.setText("已归档：" + info.name);
            Ui.toast(this, "凭证已归档");
            wiz.refresh();
        }
    }

    private void editComponent(String cat) {
        Map<String, String> old = compDraft.get(cat);
        Ui.form(this, Schema.componentLabel(cat) + " · 台账抄录",
                new Ui.Field[]{
                        Ui.Field.of("model", "型号", "如 MB-V2 / TP-07i", old == null ? "" : old.get("model")),
                        Ui.Field.of("hw", "硬件版本", "如 HW 2.1", old == null ? "" : old.get("hw_version")),
                        Ui.Field.of("fw", "历史固件版本（只读留档）", "如 FW 3.2", old == null ? "" : old.get("fw_version")),
                        Ui.Field.of("prog", "历史程序版本（只读留档）", "PLC / HMI 程序版本", old == null ? "" : old.get("program_version")),
                        Ui.Field.of("sn", "序列号", "选填", old == null ? "" : old.get("serial_no"))
                }, r -> {
                    cacheForm();
                    if (r.get("model") == null || r.get("model").trim().isEmpty()) {
                        compDraft.remove(cat);
                    } else {
                        Map<String, String> m = new LinkedHashMap<>();
                        m.put("category", cat);
                        m.put("model", r.get("model"));
                        m.put("hw_version", r.get("hw"));
                        m.put("fw_version", r.get("fw"));
                        m.put("program_version", r.get("prog"));
                        m.put("serial_no", r.get("sn"));
                        compDraft.put(cat, m);
                    }
                    wiz.refresh();
                });
    }

    private String componentJson() {
        JSONArray arr = new JSONArray();
        for (Map<String, String> m : compDraft.values()) {
            JSONObject o = new JSONObject();
            try {
                for (Map.Entry<String, String> e : m.entrySet()) o.put(e.getKey(), e.getValue());
                o.put("version_source", Schema.VS_MANUAL_LEGACY);
                arr.put(o);
            } catch (Exception ignored) {}
        }
        return arr.toString();
    }

    /** V5.2：老机器同样按 5 项参数选型，400 / 500 非标定制会生成型号并提示写备注。 */
    private void pickLegacyModel() {
        Ui.paramForm(this, "点 5 个大按钮选参数（老机器补录）",
                DeviceRegisterActivity.modelFields(),
                DeviceRegisterActivity::modelPreview,
                r -> {
                    String[] d = HeaderModels.describe(r);
                    if (d == null) { Ui.toast(this, "参数没选全"); return; }
                    cacheForm();
                    values.put("model", d[0]);
                    if (HeaderModels.isNonstandardReel(r.get("reel"))) {
                        values.put("note", (values.getOrDefault("note", "").isEmpty() ? ""
                                : values.get("note") + "；") + "非标定制料盘：" + d[2]);
                    }
                    wiz.refresh();
                    Ui.toast(this, "已生成型号 " + d[0]
                            + (HeaderModels.isNonstandardReel(r.get("reel")) ? "（非标定制，已写进备注）" : ""));
                });
    }

    private void submit() {
        cacheForm();
        String iot = values.getOrDefault("iot", "").trim();
        if (iot.isEmpty()) {
            Ui.toast(this, "还没扫码，已打开扫码页；扫完回来接着补录");
            launchScan();
            return;
        }
        Db db = Db.get(this);
        if (db.lookup(iot) != null) {
            Ui.info(this, "这个编号已经有档案了",
                    "物联ID / 别名 " + iot + " 已属于一台设备，不能重复补录。\n\n"
                            + "请用「扫码调档」查看原档案。");
            return;
        }
        // V15.30：离线只读 —— 补录属于修改，必须先在线
        CloudSync.requireOnline(this, "补录存量设备", () -> doSubmit(iot));
    }

    private void doSubmit(String iot) {
        Db db = Db.get(this);
        String model = values.getOrDefault("model", "");
        String id = db.registerLegacy(iot,
                iot, model, model,
                values.getOrDefault("installDate", ""),
                values.getOrDefault("shipDate", ""),
                values.getOrDefault("orderNo", ""),
                values.getOrDefault("customer", ""),
                values.getOrDefault("receiver", ""),
                legacySource, values.getOrDefault("note", ""),
                legacyStatus, evidence, componentJson());
        if (id == null) { Ui.toast(this, "补录失败：编号可能已被占用"); return; }
        boolean inStock = Schema.S_IN_STOCK.equals(legacyStatus);
        Ui.info(this, "老机器补录好了",
                "物联ID " + iot + " 已建档（" + (inStock ? "已入库，尚未出货" : "上系统前已出货") + "）。\n\n"
                        + "· 不补造调试视频与交接签字\n"
                        + (inStock
                        ? "· 台账里按「已入库」能筛出来，计入库存台数\n"
                        : "· 不计入本期安装量与待出货统计\n")
                        + "· 客户扫码报修能直接命中这台机器");
        startActivity(Ui.top(this, DeviceDetailActivity.class).putExtra("device_id", id));
        finish();
    }

    // ---------- CSV 批量导入 ----------

    private void importCsv(Uri uri) {
        CloudSync.requireOnline(this, "批量导入旧台账", () -> doImportCsv(uri));
    }

    private void doImportCsv(Uri uri) {
        try {
            List<String[]> rows = new ArrayList<>();
            try (InputStream in = getContentResolver().openInputStream(uri);
                 BufferedReader br = new BufferedReader(
                         new InputStreamReader(in, StandardCharsets.UTF_8))) {
                if (in == null) throw new Exception("无法读取文件");
                String line;
                while ((line = br.readLine()) != null) {
                    if (line.startsWith("\uFEFF")) line = line.substring(1);
                    if (line.trim().isEmpty()) continue;
                    rows.add(parseCsvLine(line));
                }
            }
            if (rows.isEmpty()) { Ui.toast(this, "CSV 为空"); return; }
            int start = 0;
            String[] first = rows.get(0);
            if (first.length > 0 && (first[0].contains("物联") || first[0].toLowerCase().contains("iot"))) {
                start = 1;
            }
            Db db = Db.get(this);
            int ok = 0, dup = 0, bad = 0;
            for (int i = start; i < rows.size(); i++) {
                String[] r = rows.get(i);
                String iot = col(r, 0);
                if (iot.isEmpty()) { bad++; continue; }
                if (db.lookup(iot) != null) { dup++; continue; }
                String id = db.registerLegacy(iot, col(r, 1), col(r, 2), col(r, 2),
                        col(r, 3), col(r, 4), col(r, 5), col(r, 6), col(r, 7),
                        col(r, 8).isEmpty() ? "旧 Excel 台账" : col(r, 8),
                        col(r, 9), Schema.S_SHIPPED, null, "");
                if (id == null) bad++; else ok++;
            }
            db.log("data", "CSV", "LEGACY_IMPORT", "", "",
                    "CSV 批量补录存量设备：成功 " + ok + " / 重复 " + dup + " / 失败 " + bad);
            Ui.info(this, "批量补录结果",
                    "读取 " + (rows.size() - start) + " 行：\n"
                            + "成功 " + ok + " 台\n重复跳过 " + dup + " 台\n失败 " + bad + " 行");
            wiz.refresh();
        } catch (Exception e) {
            Ui.toast(this, "导入失败：" + e.getMessage());
        }
    }

    private static String col(String[] r, int i) {
        return i < r.length && r[i] != null ? r[i].trim() : "";
    }

    /** 支持双引号包裹与字段内逗号的最小 CSV 行解析。 */
    private static String[] parseCsvLine(String line) {
        List<String> out = new ArrayList<>();
        StringBuilder sb = new StringBuilder();
        boolean quoted = false;
        for (int i = 0; i < line.length(); i++) {
            char c = line.charAt(i);
            if (c == '"') {
                if (quoted && i + 1 < line.length() && line.charAt(i + 1) == '"') {
                    sb.append('"'); i++;
                } else quoted = !quoted;
            } else if ((c == ',' || c == '\t') && !quoted) {
                out.add(sb.toString()); sb.setLength(0);
            } else sb.append(c);
        }
        out.add(sb.toString());
        return out.toArray(new String[0]);
    }

    /** 相机 / 存储运行时授权结果：统一交给 AttachmentHelper 处理。 */
    @Override public void onRequestPermissionsResult(int req, String[] perms, int[] grants) {
        super.onRequestPermissionsResult(req, perms, grants);
        AttachmentHelper.onPermissionResult(this, req, perms, grants);
    }
}
