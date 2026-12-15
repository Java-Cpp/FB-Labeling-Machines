package com.febin.header;

import android.app.Activity;
import android.content.Intent;
import android.os.Bundle;
import android.view.ViewGroup;
import android.widget.LinearLayout;
import android.widget.TextView;

import java.util.List;
import java.util.Map;

/**
 * 核心部件版本台账 + 软件版本库（V5 起合并为一个页面）：
 * 主板 / 收卷 / 放卷 / PLC / HMI 逐台逐条记录，版本库条目也在本页登记 / 停用。
 * 更换部件时旧记录保留为 REPLACED，新记录追加为 CURRENT。
 */
public class ComponentActivity extends Activity {

    private Ui.Screen screen;
    private String deviceId = "";

    @Override protected void onCreate(Bundle b) {
        super.onCreate(b);
        if (!Session.can(Schema.OP_COMPONENT_EDIT) && !Session.can(Schema.OP_VERSION_VIEW)) {
            Ui.toast(this, "当前账号无权查看部件版本，已记入审计流水");
            finish();
            return;
        }
        deviceId = getIntent().getStringExtra("device_id");
        if (deviceId == null) deviceId = "";
        screen = Ui.screen(this, "部件版本",
                "一台机器装了哪五个部件、什么版本；换件在这里留记录", true)
                .crumb("首页 › 设备台账 › 部件版本");
    }

    @Override protected void onResume() {
        super.onResume();
        render();
    }

    /**
     * 部件版本主页面（V13.6 收紧）。
     *
     * 改之前：五类部件各占一张卡 —— 没登记的就是一段两行长说明 + 一个整行大按钮，
     * 登记了的更夸张，11 行 kv 全铺开；再加水一张「完整度」卡、一张历史卡，
     * 一条设备要滑三四屏，现场只想补一个主板版本得先翻很久。
     * 现在：
     * · 五类合成一张卡、一类一行：名称 + 未登记徽标 + 摘要，右边「补录 / 改版本」；
     * · 点一行看这个部件的全部字段（型号 / 硬件 / 固件 / 程序 / 序列号 / 来源…），不占版面；
     * · 完整度变成标题右侧的「2 / 5」，检查与快速带入收成两个小按钮；
     * · 变更历史默认收起，要看再点开。
     */
    /**
     * 部件版本主页面（V13.6 收紧）。
     *
     * 改之前：五类部件各占一张卡 —— 没登记的就是一段两行长说明 + 一个整行大按钮，
     * 登记了的更夸张，11 行 kv 全铺开；再加水一张「完整度」卡、一张历史卡，
     * 一条设备要滑三四屏，现场只想补一个主板版本得先翻很久。
     * 现在：
     * · 五类合成一张卡、一类一行：名称 + 未登记徽标 + 摘要，右边「补录 / 改版本」；
     * · 点一行看这个部件的全部字段（型号 / 硬件 / 固件 / 程序 / 序列号 / 来源…），不占版面；
     * · 完整度变成标题右侧的「2 / 5」，检查与快速带入收成两个小按钮；
     * · 变更历史默认收起，要看再点开。
     */
    private void render() {
        Draft.setRefresh(this::render);   // 提交成功后就地刷新本页
        screen.body.removeAllViews();
        Db db = Db.get(this);
        Map<String, String> d = deviceId.isEmpty() ? null : db.device(deviceId);
        if (d == null) {
            // 不带 deviceId 进入：本页就是「软件版本库」入口，不再另开一个页面
            renderVersionLibraryOnly(db);
            return;
        }
        boolean legacy = "1".equals(d.getOrDefault("is_legacy", "0"));

        // 机身码 + 状态就够定位；标头型号在设备档案里已经有了，这里不再重复占一行
        screen.body.addView(Ui.text(this, d.get("iot_id")
                + (legacy ? " · 存量补录设备" : "")
                + " · " + Schema.statusLabel(d.get("status")), 12, R.color.text_sub));

        // ---------- ① 五类部件：一张卡、一类一行 ----------
        int total = Schema.COMPONENT_CATEGORIES.length;
        int present = 0;
        for (String cat : Schema.COMPONENT_CATEGORIES) {
            if (db.componentRow(deviceId, cat) != null) present++;
        }
        boolean can = Session.can(Schema.OP_COMPONENT_EDIT);

        LinearLayout comp = Ui.card(this);
        LinearLayout head = new LinearLayout(this);
        head.setOrientation(LinearLayout.HORIZONTAL);
        head.setGravity(android.view.Gravity.CENTER_VERTICAL);
        head.setPadding(0, Ui.dp(this, 2), 0, Ui.dp(this, 2));
        TextView t = Ui.text(this, "核心部件版本", 13, R.color.text_main);
        t.setTypeface(null, android.graphics.Typeface.BOLD);
        head.addView(t, new LinearLayout.LayoutParams(
                0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
        TextView cnt = Ui.text(this, present + " / " + total, 11,
                present < total ? R.color.warn : R.color.brand);
        cnt.setBackground(Ui.round(this, Ui.color(this,
                present < total ? R.color.warn_pale : R.color.brand_pale), 20, 0, 0));
        cnt.setPadding(Ui.dp(this, 9), Ui.dp(this, 3), Ui.dp(this, 9), Ui.dp(this, 3));
        head.addView(cnt);
        comp.addView(head);

        for (String cat : Schema.COMPONENT_CATEGORIES) {
            comp.addView(componentRow(cat, db.componentRow(deviceId, cat), can));
        }

        LinearLayout foot = new LinearLayout(this);
        foot.setOrientation(LinearLayout.HORIZONTAL);
        foot.setGravity(android.view.Gravity.CENTER_VERTICAL);
        foot.setPadding(0, Ui.dp(this, 4), 0, 0);
        TextView tip = Ui.text(this, !can ? "只读 · 补录与更换请找技术员"
                : (present < total ? "出货前必须补齐" : "资料齐全"), 11,
                can && present < total ? R.color.warn : R.color.text_sub);
        foot.addView(tip, new LinearLayout.LayoutParams(
                0, ViewGroup.LayoutParams.WRAP_CONTENT, 1));
        foot.addView(Ui.miniButton(this, "兼容性检查", 0, 0, v -> checkAll()));
        if (can) {
            foot.addView(Ui.miniButton(this, "从型号库带入", R.color.warn_pale,
                    R.color.warn, v -> quickFill()));
        }
        comp.addView(foot);
        if (can && present < total) {
            // 引导语单独一行铺满，别和右边两个按钮挤在一起换行
            comp.addView(Ui.text(this, "未登记的补型号；软件版本可点下方「版本库」查看。",
                    11, R.color.text_sub));
        }
        screen.body.addView(comp);

        // ---------- ② 变更历史：默认收起 ----------
        List<Map<String, String>> history = db.componentHistory(deviceId);
        LinearLayout h = Ui.card(this);
        Ui.fold(this, h, "部件版本变更历史 · " + history.size() + " 条", false,
                body -> {
                    if (history.isEmpty()) {
                        body.addView(Ui.text(this, "暂无部件版本记录", 12, R.color.text_sub));
                        return;
                    }
                    for (Map<String, String> c : history) {
                        String st = c.getOrDefault("status", "CURRENT");
                        boolean current = "CURRENT".equals(st);
                        String tag = current ? "[当前]"
                                : ("DELETED".equals(st) ? "[已删除]" : "[已换下]");
                        body.addView(Ui.text(this, Db.fmt(c.get("recorded_at")) + "  "
                                + Schema.componentLabel(c.get("category")) + "  " + tag,
                                12, current ? R.color.text_main : R.color.text_sub));
                        body.addView(Ui.text(this, Db.componentText(c) + "  ·  "
                                + Schema.componentSourceLabel(c.get("source")) + "  ·  "
                                + c.getOrDefault("recorded_by", "")
                                + (current ? "" : "  ·  原因 "
                                + c.getOrDefault("replace_reason", "")),
                                11, R.color.text_sub));
                    }
                });
        screen.body.addView(h);

        // ---------- ③ 导航：只留一个「版本库」查看 / 跳转入口 ----------
        // V15.31：全局软件版本库已移到「更多功能 · 目录与版本」，这里不再整块铺开，
        // 只保留一个跳转按钮（技术员也可进去只读查看 / 下载版本包）。
        LinearLayout nav = Ui.buttonRow(this);
        nav.addView(Ui.button(this, "返回设备档案", R.color.brand_pale, R.color.brand,
                v -> {
                    startActivity(Ui.top(this, DeviceDetailActivity.class)
                            .putExtra("device_id", deviceId));
                    finish();
                }));
        nav.addView(Ui.button(this, "版本库", R.color.brand_pale, R.color.brand,
                v -> startActivity(Ui.top(this, VersionLibraryActivity.class))));
        screen.body.addView(nav);
    }

    /** 一类部件一行：名称 +（未登记徽标）+ 摘要，右边「补录 / 改版本」；点行看全部字段。 */
    private LinearLayout componentRow(final String cat, final Map<String, String> c,
                                      final boolean can) {
        LinearLayout row = new LinearLayout(this);
        row.setOrientation(LinearLayout.HORIZONTAL);
        row.setGravity(android.view.Gravity.CENTER_VERTICAL);
        row.setPadding(0, Ui.dp(this, 6), 0, Ui.dp(this, 6));

        LinearLayout col = new LinearLayout(this);
        col.setOrientation(LinearLayout.VERTICAL);
        col.setLayoutParams(new LinearLayout.LayoutParams(
                0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));

        LinearLayout line1 = new LinearLayout(this);
        line1.setOrientation(LinearLayout.HORIZONTAL);
        line1.setGravity(android.view.Gravity.CENTER_VERTICAL);
        line1.addView(Ui.text(this, Schema.componentLabel(cat), 13, R.color.text_main));
        if (c == null) {
            TextView miss = Ui.text(this, "未登记", 10, R.color.surface);
            miss.setBackground(Ui.round(this, Ui.color(this, R.color.warn), 20, 0, 0));
            miss.setPadding(Ui.dp(this, 7), Ui.dp(this, 2), Ui.dp(this, 7), Ui.dp(this, 2));
            LinearLayout.LayoutParams mlp = new LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
            mlp.leftMargin = Ui.dp(this, 8);
            miss.setLayoutParams(mlp);
            line1.addView(miss);
        }
        col.addView(line1);

        if (c != null) {
            TextView sub = Ui.text(this, Db.componentText(c) + "  ·  "
                    + Schema.componentSourceLabel(c.getOrDefault("source", "")),
                    11, R.color.text_sub);
            sub.setMaxLines(1);
            sub.setEllipsize(android.text.TextUtils.TruncateAt.END);
            col.addView(sub);
        }
        col.setOnClickListener(v -> showComponent(cat, c, can));
        row.addView(col);

        if (can) {
            row.addView(Ui.miniButton(this, c == null ? "补录" : "改版本", 0, 0,
                    v -> edit(cat, c)));
        }
        return row;
    }

    /** 点一行：没登记就直接进补录表单；已登记则把全部字段摊开看，不占列表版面。 */
    private void showComponent(String cat, Map<String, String> c, boolean can) {
        if (c == null) {
            if (can) edit(cat, null);
            else Ui.toast(this, "该部件还未登记，补录请找技术员");
            return;
        }
        StringBuilder sb = new StringBuilder();
        kvLine(sb, "型号", c.get("model"));
        kvLine(sb, "硬件版本", c.get("hw_version"));
        kvLine(sb, "固件版本", c.get("fw_version"));
        kvLine(sb, "程序版本", c.get("program_version"));
        kvLine(sb, "序列号", c.get("serial_no"));
        kvLine(sb, "供应商", c.get("vendor"));
        kvLine(sb, "来源", Schema.componentSourceLabel(c.getOrDefault("source", "")));
        kvLine(sb, "软件版本", c.getOrDefault("version_no", "").isEmpty()
                ? "未选填" : c.get("version_no"));
        kvLine(sb, "版本来源", Schema.versionSourceLabel(c.get("version_source")));
        kvLine(sb, "版本选填人", c.get("version_selected_by"));
        kvLine(sb, "登记时间", Db.fmt(c.get("recorded_at")));
        Ui.info(this, Schema.componentLabel(cat), sb.toString().trim());
    }

    private static void kvLine(StringBuilder sb, String k, String v) {
        if (v == null || v.trim().isEmpty() || "—".equals(v)) return;
        sb.append(k).append("　").append(v).append('\n');
    }

    /** 不带 deviceId 进入（更多功能 · 部件版本）：只选设备继续维护部件版本，不再铺全局版本库。 */
    private void renderVersionLibraryOnly(Db db) {
        LinearLayout pick = Ui.card(this);
        pick.addView(Ui.section(this, "选择设备维护部件版本"));
        List<Map<String, String>> devs = db.rows(
                "SELECT device_id, iot_id, status FROM device ORDER BY created_at DESC LIMIT 20");
        if (devs.isEmpty()) pick.addView(Ui.text(this, "暂无设备", 12, R.color.text_sub));
        for (Map<String, String> x : devs) {
            LinearLayout item = new LinearLayout(this);
            item.setOrientation(LinearLayout.HORIZONTAL);
            item.setGravity(android.view.Gravity.CENTER_VERTICAL);
            item.setBackground(Ui.round(this, Ui.color(this, R.color.window_bg),
                    8, R.color.window_bg, 0));
            item.setPadding(Ui.dp(this, 10), Ui.dp(this, 9), Ui.dp(this, 10), Ui.dp(this, 9));
            LinearLayout.LayoutParams ilp = new LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
            ilp.bottomMargin = Ui.dp(this, 6);
            item.setLayoutParams(ilp);
            TextView tt = Ui.text(this, x.get("iot_id") + " · "
                    + Schema.statusLabel(x.get("status")), 13, R.color.text_main);
            tt.setLayoutParams(new LinearLayout.LayoutParams(
                    0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
            item.addView(tt);
            item.addView(Ui.text(this, "›", 18, R.color.text_sub));
            final String did = x.get("device_id");
            item.setOnClickListener(v -> {
                startActivity(Ui.top(this, ComponentActivity.class)
                        .putExtra("device_id", did));
                finish();
            });
            pick.addView(item);
        }
        screen.body.addView(pick);
    }

    private void edit(String category, Map<String, String> old) {
        // V10.4：表单收在 CompDialogs 里，与设备信息页共用同一套口径
        CompDialogs.edit(this, Draft.PAGE_COMPONENT, deviceId, category, old, this::render);
    }

    private void checkAll() {
        Db db = Db.get(this);
        StringBuilder sb = new StringBuilder();
        for (Map<String, String> c : db.components(deviceId)) {
            String ver = c.getOrDefault("fw_version", "");
            if (ver.isEmpty()) ver = c.getOrDefault("program_version", "");
            String warn = db.checkCompatibility(deviceId, c.get("category"),
                    c.getOrDefault("model", ""), ver);
            if (!warn.isEmpty()) sb.append(warn).append("\n");
        }
        if (sb.length() == 0) {
            Ui.info(this, "兼容性检查通过",
                    "当前五大部件版本组合未触发任何兼容规则冲突。\n\n" +
                            "若总监尚未维护规则，检查结果会始终为空 —— 建议先在「类型与配件目录 → 版本兼容规则」补齐。");
        } else {
            Ui.info(this, "发现版本冲突", sb.toString());
        }
    }

    private void quickFill() {
        // 写操作：即使按钮已按权限隐藏，这里也再拦一次并留审计
        if (!Session.guard(this, Schema.OP_COMPONENT_EDIT)) {
            Ui.toast(this, "当前角色不能维护部件版本，已记入审计");
            return;
        }
        Db db = Db.get(this);
        int n = 0;
        for (String cat : Schema.COMPONENT_CATEGORIES) {
            if (db.componentRow(deviceId, cat) != null) continue;
            List<Map<String, String>> list = db.componentCatalog(cat);
            if (list.isEmpty()) continue;
            Map<String, String> m = list.get(0);
            // 只带型号：软件版本必须由技术员从主管登记的版本库逐项选填，不能由型号库默认版本带入
            // V11：同样先入草稿，底部提交才写部件台账
            org.json.JSONObject p = Draft.put(Draft.put(
                    Draft.put(Draft.put(Draft.json(), "deviceId", deviceId),
                            "category", cat), "model", m.get("model")), "reason",
                    "从部件型号库快速带入型号（软件版本待选填）");
            Draft.action(this, Draft.PAGE_COMPONENT, "component.replace", deviceId,
                    "部件版本 · " + Schema.componentLabel(cat), "未登记",
                    "型号 " + m.get("model") + "（版本待选填）", p);
            n++;
        }
        Ui.toast(this, n == 0 ? "没有可带入的缺失项"
                : n + " 项型号已带入，确认后逐条提交；软件版本请从版本库选填");
        render();
    }
}
