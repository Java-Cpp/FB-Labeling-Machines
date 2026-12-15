package com.febin.header;

import android.app.Activity;

import java.util.Map;

/**
 * 核心部件版本的「补录 / 更换 / 删除」对话框（V10.4 起设备信息页与部件版本页共用一套）。
 *
 * V11：对话框本身不再写库，填完只把改动放进草稿区；页面底部点「提交」才真正落库。
 * 这样点错了还能在底部条上看见「部件版本 · 主板：V1 → V2」并逐条撤销。
 */
final class CompDialogs {

    /** 补录 / 更换：固件与程序版本至少填一项，旧记录自动保留为变更历史。 */
    static void edit(final Activity a, final String page, final String deviceId,
                     final String category, final Map<String, String> old,
                     final Runnable after) {
        final Db db = Db.get(a);
        final String label = Schema.componentLabel(category);
        Ui.form(a, label + (old == null ? " · 固件 / 程序版本"
                        : " · 更换（固件 / 程序）"),
                new Ui.Field[]{
                        Ui.Field.of("fw", "固件版本", "如 V1.4.2",
                                old == null ? "" : old.get("fw_version")),
                        Ui.Field.of("prog", "程序版本", "如 P2.0.1",
                                old == null ? "" : old.get("program_version")),
                        Ui.Field.of("reason", "变更原因（选填）",
                                "如 固件升级 / 主板返修更换 / 存量资料补全", "")
                }, r -> {
                    String fw = r.getOrDefault("fw", "").trim();
                    String prog = r.getOrDefault("prog", "").trim();
                    if (fw.isEmpty() && prog.isEmpty()) {
                        Ui.toast(a, "固件版本和程序版本至少填一项");
                        return;
                    }
                    final String model = label;
                    final String before = old == null ? "未登记" : Db.componentText(old);
                    final String afterText = "固件 " + (fw.isEmpty() ? "未填" : fw)
                            + " · 程序 " + (prog.isEmpty() ? "未填" : prog);
                    final String reason = r.getOrDefault("reason", "");
                    final String warn = db.checkCompatibility(
                            deviceId, category, model, fw.isEmpty() ? prog : fw);
                    Runnable doDraft = () -> {
                        org.json.JSONObject p = Draft.put(Draft.put(
                                Draft.put(Draft.put(Draft.put(Draft.json(), "deviceId", deviceId),
                                        "category", category), "model", model), "fw", fw),
                                "prog", prog);
                        Draft.put(p, "reason", reason);
                        Draft.action(a, page, "component.replace", deviceId,
                                "部件版本 · " + label, before, afterText, p);
                        if (after != null) after.run();
                    };
                    String base = (old == null ? "将补录 " : "将替换 ") + label + " 当前配置。\n"
                            + afterText + "\n提交后旧记录保留在变更历史里，不会被覆盖。";
                    if (warn.isEmpty()) {
                        Ui.confirm(a, "确认版本变更", base, doDraft);
                    } else {
                        Ui.confirm(a, "版本兼容性警告",
                                "检测到与兼容规则不一致：\n\n" + warn
                                        + "\n\n" + base
                                        + "\n\n仍要继续吗？（现场紧急维护可继续，但请复核）",
                                doDraft);
                    }
                });
    }

    /** 删除：录入有误时才用。提交后软删成 DELETED，档案里不再算这一类，变更历史仍留底。 */
    static void delete(final Activity a, final String page, final String deviceId,
                       final String category, final Map<String, String> old,
                       final Runnable after) {
        if (!Session.guard(a, Schema.OP_COMPONENT_EDIT)) {
            Ui.toast(a, "当前角色不能删除部件登记，已记入审计");
            return;
        }
        if (old == null) {
            Ui.toast(a, "这一类部件还没有登记，无需删除");
            return;
        }
        // V12.2：删除不走草稿 —— 点「是」立即软删，点「否」什么都不动
        Ui.confirm(a, "删除 " + Schema.componentLabel(category) + " 的登记？",
                "当前：" + Db.componentText(old) + "\n\n"
                        + "点「确定」立即删除，点「取消」不动。\n"
                        + "记录是软删：变更历史里留一条「已删除」，审计流水可查，不会真的消失。",
                () -> CloudSync.requireOnline(a, "删除部件登记", () -> {
                    boolean done = Db.get(a).deleteComponent(deviceId, category);
                    Ui.toast(a, done ? "已删除（历史与审计保留）" : "删除失败，请重试");
                    if (done && after != null) after.run();
                }));
    }

    private CompDialogs() {}
}
