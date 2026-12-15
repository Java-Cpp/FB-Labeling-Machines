package com.febin.header;

import android.app.Activity;
import android.content.Intent;
import android.os.Bundle;
import android.widget.LinearLayout;
import android.widget.TextView;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;

/**
 * V4 软件版本库：系统里唯一可以「新增软件版本号」的入口。
 *
 * 规则（与用户确认一致）：
 *  · 版本条目由管理员（主管）上传登记，超级管理员（总监）也可维护；
 *  · 技术员只能查看，并在登记设备 / 部件版本 / 复机时从版本库里「选填」（可留空）；
 *  · 技术员不能自己输入版本号，也不能新增 / 编辑 / 停用版本条目；越权尝试写审计流水；
 *  · 公开账户看不到版本库；
 *  · 版本只停用不删除，已写入设备档案的版本快照不受影响；
 *  · 版本包（程序包 / 刷机包 / 发布说明）归档到应用私有目录并记 SHA-256。
 */
public class VersionLibraryActivity extends Activity {

    private Ui.Screen screen;
    private boolean editable;
    private AttachmentHelper.Info pendingPackage;
    private TextView packageLabel;

    @Override protected void onCreate(Bundle b) {
        super.onCreate(b);
        if (!Session.guard(this, Schema.OP_VERSION_VIEW)) {
            Ui.toast(this, "当前账号无权查看软件版本库，已记入审计流水");
            finish();
            return;
        }
        editable = Session.can(Schema.OP_VERSION_MANAGE);
        screen = Ui.screen(this, "软件版本库",
                editable ? "主管上传版本包，只停用不删除"
                        : "技术员只读 · 只能在设备档案里选已有版本", true)
                .crumb("首页 › 目录与版本 › 软件版本库");
    }

    @Override protected void onResume() {
        super.onResume();
        if (screen == null) return;   // 无权进入时 onCreate 已 finish，别再渲染
        render();
    }

    @Override protected void onActivityResult(int req, int result, Intent data) {
        super.onActivityResult(req, result, data);
        AttachmentHelper.Info info = AttachmentHelper.archive(this, req, result, data);
        if (info == null) return;
        pendingPackage = info;
        if (packageLabel != null) {
            packageLabel.setText("版本包已选择：" + info.name + "（"
                    + AttachmentHelper.sizeText(info.size) + "）");
        }
        Ui.toast(this, "版本包已归档，登记时会写入 SHA-256 校验和");
    }

    private void render() {
        Draft.setRefresh(this::render);   // 提交成功后就地刷新本页
        screen.body.removeAllViews();
        Db db = Db.get(this);

        LinearLayout intro = Ui.card(this);
        intro.addView(Ui.text(this,
                "版本由主管在这里登记，技术员只能选填、不能自建。",
                13, R.color.text_sub));
        screen.body.addView(intro);

        List<Map<String, String>> all = db.softwareVersions(null, false);
        int active = 0;
        for (Map<String, String> v : all) {
            if (Schema.V_ACTIVE.equals(v.getOrDefault("status", ""))) active++;
        }

        LinearLayout stat = Ui.card(this);
        stat.addView(Ui.section(this, "版本库概览"));
        stat.addView(Ui.text(this, "共 " + all.size() + " 个版本 · 启用 " + active
                + " 个 · 停用 " + (all.size() - active) + " 个", 15, R.color.text_main));
        screen.body.addView(stat);

        if (editable) {
            LinearLayout actions = Ui.card(this);
            actions.addView(Ui.section(this, "主管操作"));
            LinearLayout r1 = Ui.buttonRow(this);
            r1.addView(Ui.button(this, "选择版本包文件（可选）", R.color.brand_pale, R.color.brand,
                    v -> AttachmentHelper.pickFile(this, "*/*", AttachmentHelper.REQ_FILE)));
            r1.addView(Ui.button(this, "＋ 上传登记软件版本", R.color.brand, R.color.surface,
                    v -> edit(null)));
            actions.addView(r1);
            packageLabel = Ui.text(this, pendingPackage == null
                    ? "尚未选择版本包（程序包 / 刷机包 / 发布说明均可）"
                    : "版本包已选择：" + pendingPackage.name + "（"
                    + AttachmentHelper.sizeText(pendingPackage.size) + "）",
                    12, R.color.text_sub);
            actions.addView(packageLabel);
            screen.body.addView(actions);
        } else {
            LinearLayout readonly = Ui.card(this);
            readonly.addView(Ui.section(this, "技术员权限边界"));
            readonly.addView(Ui.text(this, "新增 / 编辑 / 停用版本请找主管。", 13, R.color.text_sub));
            LinearLayout row = Ui.buttonRow(this);
            row.addView(Ui.button(this, "尝试登记新版本（演示越权拦截）",
                    R.color.warn_pale, R.color.warn, v -> {
                        if (Session.guard(this, Schema.OP_VERSION_MANAGE)) edit(null);
                        else Ui.toast(this, "仅主管 / 总监可上传登记版本，本次尝试已记入审计流水");
                    }));
            readonly.addView(row);
            screen.body.addView(readonly);
        }

        for (String cat : Schema.SOFTWARE_CATEGORIES) {
            List<Map<String, String>> list = new ArrayList<>();
            for (Map<String, String> v : all) {
                if (cat.equals(v.getOrDefault("category", ""))) list.add(v);
            }
            LinearLayout group = Ui.card(this);
            group.addView(Ui.section(this, Schema.componentLabel(cat) + "（" + list.size() + "）"));
            if (list.isEmpty()) {
                group.addView(Ui.text(this, "该类别暂无登记版本"
                                + (editable ? "，点上方「上传登记软件版本」新增。" : "，请联系主管登记。"),
                        12, R.color.text_sub));
            } else {
                for (Map<String, String> v : list) group.addView(versionCard(v));
            }
            screen.body.addView(group);
        }

        LinearLayout nav = Ui.card(this);
        LinearLayout r2 = Ui.buttonRow(this);
        r2.addView(Ui.button(this, "返回首页", R.color.brand_pale, R.color.brand,
                v -> {
                    startActivity(Ui.top(this, MainActivity.class));
                    finish();
                }));
        if (Session.isSuper()) {
            r2.addView(Ui.button(this, "部件型号库 / 兼容规则", R.color.warn_pale, R.color.warn,
                    v -> startActivity(Ui.top(this, CatalogActivity.class))));
        }
        nav.addView(r2);
        screen.body.addView(nav);
    }

    private LinearLayout versionCard(Map<String, String> v) {
        LinearLayout c = Ui.card(this);
        boolean on = Schema.V_ACTIVE.equals(v.getOrDefault("status", ""));
        TextView title = Ui.text(this, v.getOrDefault("version_no", "")
                + "  ·  " + Schema.versionTypeLabel(v.get("version_type")), 15,
                on ? R.color.text_main : R.color.text_sub);
        title.setTypeface(null, android.graphics.Typeface.BOLD);
        c.addView(title);
        Ui.kv(c, this, "适用型号", v.getOrDefault("model", "").isEmpty()
                ? "通用（不限型号）" : v.get("model"));
        Ui.kv(c, this, "状态", Schema.versionStatusLabel(v.get("status")));
        Ui.kv(c, this, "发布日期", v.getOrDefault("release_date", ""));
        Ui.kv(c, this, "发布说明", v.getOrDefault("release_note", ""));
        Ui.kv(c, this, "兼容说明", v.getOrDefault("compat_note", ""));
        String pkg = v.getOrDefault("package_name", "");
        Ui.kv(c, this, "版本包", pkg.isEmpty() ? "未上传" : pkg
                + "（" + AttachmentHelper.sizeText(Long.parseLong(
                v.getOrDefault("package_size", "0").isEmpty()
                        ? "0" : v.getOrDefault("package_size", "0"))) + "）");
        String sha = v.getOrDefault("package_sha256", "");
        if (!sha.isEmpty()) {
            Ui.kv(c, this, "SHA-256", sha.length() > 20 ? sha.substring(0, 20) + "…" : sha);
        }
        Ui.kv(c, this, "登记人", v.getOrDefault("created_by", "") + " / "
                + Schema.roleLabel(v.get("created_by_role")));
        Ui.kv(c, this, "登记时间", Db.fmt(v.get("created_at")));
        if (editable) {
            final String id = v.get("version_id");
            LinearLayout row = Ui.buttonRow(this);
            row.addView(Ui.button(this, "编辑", R.color.brand_pale, R.color.brand,
                    x -> edit(v)));
            row.addView(Ui.button(this, on ? "停用" : "重新启用",
                    R.color.warn_pale, R.color.warn, x -> Ui.confirm(this,
                            on ? "停用软件版本" : "重新启用软件版本",
                            on ? "停用后技术员选填列表里不再出现该版本；已写入设备档案的历史快照不受影响。"
                                    : "启用后该版本重新出现在技术员选填列表里。",
                            () -> {
                                org.json.JSONObject p = Draft.put(
                                        Draft.put(Draft.json(), "versionId", id),
                                        "category", v.get("category"));
                                Draft.action(this, Draft.PAGE_VERSIONS,
                                        on ? "version.disable" : "version.enable", id,
                                        (on ? "停用版本 " : "启用版本 ")
                                                + v.getOrDefault("version_no", ""),
                                        on ? "启用中" : "已停用", on ? "已停用" : "启用中", p);
                                render();
                            })));
            c.addView(row);
        }
        return c;
    }

    private void edit(Map<String, String> old) {
        if (!Session.guard(this, Schema.OP_VERSION_MANAGE)) {
            Ui.toast(this, "仅主管 / 总监可上传登记软件版本，已记入审计流水");
            return;
        }
        String[] cats = new String[Schema.SOFTWARE_CATEGORIES.length];
        for (int i = 0; i < cats.length; i++) {
            cats[i] = Schema.componentLabel(Schema.SOFTWARE_CATEGORIES[i]);
        }
        String[] types = new String[Schema.VERSION_TYPES.length];
        for (int i = 0; i < types.length; i++) {
            types[i] = Schema.versionTypeLabel(Schema.VERSION_TYPES[i]);
        }
        Ui.form(this, old == null ? "上传登记软件版本（主管）" : "编辑软件版本",
                new Ui.Field[]{
                        Ui.Field.pick("category", "适用部件（五大核心部件）", cats,
                                Schema.SOFTWARE_CATEGORIES,
                                old == null ? Schema.C_MAINBOARD : old.get("category")),
                        Ui.Field.of("model", "适用型号（留空＝通用）",
                                "如 TP-07i / S7-1200 / MB-V2",
                                old == null ? "" : old.get("model")),
                        Ui.Field.of("version_no", "版本号（必填）",
                                "如 HMI-3.2.1 / PLC-V4.5.1 / MB-FW-1.4.2",
                                old == null ? "" : old.get("version_no")),
                        Ui.Field.pick("version_type", "版本类型", types,
                                Schema.VERSION_TYPES,
                                old == null ? Schema.VT_FIRMWARE : old.get("version_type")),
                        Ui.Field.of("release_date", "发布日期", "如 2026-09-18",
                                old == null ? "" : old.get("release_date")),
                        Ui.Field.area("release_note", "发布说明 / 变更内容",
                                "本次版本改了什么、适用哪些机器",
                                old == null ? "" : old.get("release_note")),
                        Ui.Field.area("compat_note", "兼容说明",
                                "如 须配主板 MB-V3 / 收卷固件须 1.x",
                                old == null ? "" : old.get("compat_note"))
                }, r -> {
                    String no = r.get("version_no");
                    if (no == null || no.trim().isEmpty()) {
                        Ui.toast(this, "版本号不能为空");
                        return;
                    }
                    org.json.JSONObject p = Draft.put(Draft.put(
                            Draft.put(Draft.put(Draft.put(Draft.put(Draft.put(Draft.json(),
                                    "id", old == null ? "" : old.get("version_id")),
                                    "category", r.get("category")), "model", r.get("model")),
                                    "no", no), "type", r.get("version_type")),
                            "releaseDate", r.get("release_date")), "note", r.get("release_note"));
                    Draft.put(p, "compatNote", r.get("compat_note"));
                    Draft.put(p, "pkg", Draft.pack(old == null ? pendingPackage : null));
                    Draft.action(this, Draft.PAGE_VERSIONS, "version.save",
                            old == null ? Draft.token() : old.get("version_id"),
                            (old == null ? "登记版本 " : "修改版本 ") + no,
                            old == null ? "无" : old.getOrDefault("version_no", ""), no, p);
                    pendingPackage = null;
                    render();
                });
    }
}
