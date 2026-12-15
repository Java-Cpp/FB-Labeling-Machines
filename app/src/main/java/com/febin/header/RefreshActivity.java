package com.febin.header;

import android.app.Activity;
import android.content.Intent;
import android.os.Bundle;
import android.view.ViewGroup;
import android.widget.EditText;
import android.widget.LinearLayout;
import android.widget.TextView;

import java.util.List;
import java.util.Map;

/** 触摸屏系统刷新 / 复机登记：追加事件、建立新旧物联ID 别名，绝不新建设备档案。 */
public class RefreshActivity extends Activity {

    private Ui.Screen screen;
    private String deviceId = "";
    private String newIotPre = "";
    private String reqId = "";   // V7：批准的复机申请，复机完成后标记为已使用
    private final boolean[] checks = {false, false, false, false, false};
    private EditText fwBefore, reason, newIot, oldKey;
    private TextView checklistLabel;
    // V5：业务上不存在「整机软件版本」；复机只核对五大核心部件的版本台账
    private String fwAfterValue = "";

    private static final String[] CHECK_ITEMS = {
            "标头型号与配件清单核对无误",
            "订单绑定关系仍有效（未改配）",
            "未结售后工单已继承",
            "交接资料 / 验收记录仍可查",
            "五大核心部件版本台账已逐项核对"
    };

    @Override protected void onCreate(Bundle b) {
        super.onCreate(b);
        if (!Session.guard(this, Schema.OP_REFRESH)) {
            Ui.toast(this, "无复机登记权限，已记入审计流水");
            finish();
            return;
        }
        screen = Ui.screen(this, "复机登记",
                "机器换了新码？在这里关联原档案，旧码继续可扫", true)
                .crumb("首页 › 设备台账 › 复机登记");
        deviceId = getIntent().getStringExtra("device_id");
        newIotPre = getIntent().getStringExtra("new_iot");
        if (deviceId == null) deviceId = "";
        if (newIotPre == null) newIotPre = "";
        build();
    }

    /** V7：技术员复机必须先经主管 / 总监批准；主管 / 总监自己操作直接放行。 */
    private boolean needsApproval() {
        return !Session.can(Schema.OP_REFRESH_APPROVE);
    }

    /** 有已批准的申请才能进复机表单；没有就渲染「提交复机申请」卡。 */
    private boolean gateByApproval() {
        if (!needsApproval()) return true;
        Map<String, String> ok = Db.get(this).approvedRefreshRequest(deviceId);
        if (ok != null) {
            reqId = ok.get("req_id");
            return true;
        }
        renderApplyCard();
        return false;
    }

    /** 复机申请卡：一句话说明原因，提交后等主管 / 总监在审批页放行。 */
    private void renderApplyCard() {
        Db db = Db.get(this);
        Map<String, String> pending = db.pendingRefreshRequest(deviceId);
        LinearLayout c = Ui.card(this);
        if (pending != null) {
            c.addView(Ui.section(this, "复机申请审批中"));
            c.addView(Ui.text(this, "申请已于 " + Db.fmt(pending.get("requested_at"))
                    + " 提交。等主管或总监批准后，再来这里复机。", 14, R.color.text_main));
        } else {
            c.addView(Ui.section(this, "复机需要主管 / 总监批准"));
            c.addView(Ui.text(this, "技术员不能直接复机。提交申请，批准后就能办。", 14, R.color.text_main));
            c.addView(Ui.heroButton(this, "提交复机申请", "写一句复机原因，交给主管 / 总监",
                    R.color.brand, R.color.surface, v -> applyForm()));
        }
        screen.body.addView(c);
        screen.body.addView(Ui.button(this, "返回", R.color.brand_pale, R.color.brand,
                v -> finish()));
    }

    private void applyForm() {
        Ui.form(this, "提交复机申请",
                new Ui.Field[]{Ui.Field.of("reason", "复机原因",
                        "如 触摸屏已更换，系统刷新后复机", "")},
                r -> CloudSync.requireOnline(this, "提交复机申请", () -> {
                    String reason = r.getOrDefault("reason", "");
                    String id = Db.get(this).requestRefresh(deviceId, reason);
                    if (id == null) {
                        Ui.toast(this, "申请提交失败，请重试");
                        return;
                    }
                    Ui.info(this, "申请已提交",
                            "已提交给主管 / 总监审批。\n批准后，回到这台机器的档案或扫码页，"
                                    + "点「复机登记」就能直接办了。");
                    finish();
                }));
    }

    private void build() {
        screen.body.removeAllViews();
        Db db = Db.get(this);

        if (deviceId.isEmpty()) {
            LinearLayout find = Ui.card(this);
            find.addView(Ui.section(this, "第 1 步：找到原设备档案"));
            find.addView(Ui.text(this,
                    "刷新后生成的新物联ID：" + (newIotPre.isEmpty() ? "（未扫码）" : newIotPre)
                            + "\n\n输入刷新前的旧物联ID 或物联ID号，把新码关联回原档案。",
                    13, R.color.text_sub));
            oldKey = addInput(find, "旧物联ID", "如 IOT-0001", "");
            find.addView(Ui.button(this, "查找原档案", R.color.brand, R.color.surface, v -> {
                String k = oldKey.getText().toString().trim();
                if (k.isEmpty()) { Ui.toast(this, "请输入旧物联ID"); return; }
                Map<String, String> d = db.deviceByIotOrAlias(k);
                if (d == null) d = db.deviceByPlate(k);
                if (d == null) { Ui.toast(this, "没找到原档案，请换一个编号"); return; }
                deviceId = d.get("device_id");
                Ui.toast(this, "已找到原档案：" + d.get("iot_id"));
                build();
            }));
            screen.body.addView(find);
            return;
        }

        Map<String, String> d = db.device(deviceId);
        if (d == null) { Ui.toast(this, "档案不存在"); finish(); return; }
        if (!gateByApproval()) return;

        LinearLayout head = Ui.card(this);
        head.addView(Ui.section(this, "原设备档案（保持不变）"));
        TextView t = Ui.text(this, d.get("iot_id"), 18, R.color.text_main);
        t.setTypeface(null, android.graphics.Typeface.BOLD);
        head.addView(t);
        Ui.kv(head, this, "标头类型", d.getOrDefault("type_name_snapshot", "")
                + " " + d.getOrDefault("type_model_snapshot", ""));
        Ui.kv(head, this, "配件", Db.accessoryText(d.get("accessory_snapshot")));
        Ui.kv(head, this, "当前固件", d.getOrDefault("fw_version", ""));
        Ui.kv(head, this, "刷新次数", d.getOrDefault("refresh_count", "0"));
        Ui.kv(head, this, "当前状态", Schema.statusLabel(d.get("status")));
        screen.body.addView(head);

        List<Map<String, String>> als = db.aliases(deviceId);
        LinearLayout aliasCard = Ui.card(this);
        aliasCard.addView(Ui.section(this, "历史物联ID（任一个都能扫到本档案）"));
        for (Map<String, String> a : als) {
            aliasCard.addView(Ui.text(this, a.get("iot_id")
                    + ("1".equals(a.get("is_current")) ? "  · 当前" : "  · 历史")
                    + "  " + a.getOrDefault("note", ""), 12, R.color.text_sub));
        }
        screen.body.addView(aliasCard);

        LinearLayout form = Ui.card(this);
        form.addView(Ui.section(this, "刷新信息"));
        fwBefore = addInput(form, "刷新前固件版本（历史记录，不改）", "",
                d.getOrDefault("fw_version", ""));
        fwBefore.setEnabled(false);
        newIot = addInput(form, "新物联ID（ID 没变就留空）", "刷新后屏幕上显示的新码", newIotPre);
        reason = addInput(form, "刷新原因", "如 固件升级 / 恢复出厂 / 更换触摸屏", "");
        screen.body.addView(form);

        LinearLayout chk = Ui.card(this);
        chk.addView(Ui.section(this, "复机核对清单"));
        checklistLabel = Ui.button(this, checklistText(), R.color.brand_pale, R.color.brand,
                v -> Ui.multiSelect(this, "逐项核对", CHECK_ITEMS, checks,
                        state -> {
                            System.arraycopy(state, 0, checks, 0, state.length);
                            checklistLabel.setText(checklistText());
                        }));
        chk.addView(checklistLabel);
        screen.body.addView(chk);

        screen.body.addView(Ui.button(this, "确认复机并追加刷新事件",
                R.color.brand, R.color.surface, v -> submit()));

        // V10：时间轴不再直接铺在页面上，需要查的时候到档案页点「查这台机器的全部记录」。
    }

    private String checklistText() {
        int n = 0;
        for (boolean b : checks) if (b) n++;
        return "已核对 " + n + " / " + checks.length + " 项（点击逐项勾选）";
    }

    private EditText addInput(LinearLayout box, String label, String hint, String value) {
        box.addView(Ui.text(this, label, 12, R.color.text_sub));
        EditText e = Ui.input(this, hint, value, false);
        box.addView(e, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));
        return e;
    }

    private void submit() {
        CloudSync.requireOnline(this, "复机登记", this::doSubmit);
    }

    private void doSubmit() {
        StringBuilder sb = new StringBuilder();
        for (int i = 0; i < checks.length; i++) {
            if (sb.length() > 0) sb.append("；");
            sb.append(checks[i] ? "✓" : "✗").append(CHECK_ITEMS[i]);
        }
        boolean ok = Db.get(this).applyRefresh(deviceId,
                newIot.getText().toString().trim(),
                fwBefore.getText().toString().trim(),
                fwAfterValue,
                reason.getText().toString().trim(), sb.toString());
        if (!ok) {
            Ui.toast(this, "登记失败：新物联ID 可能已被其他设备占用");
            return;
        }
        Ui.info(this, "复机登记完成",
                "原档案未重建，全部历史保留。\n"
                        + (newIot.getText().toString().trim().isEmpty()
                        ? "物联ID 未变化。" : "新物联ID 已设为当前值，旧码保留为历史别名。")
                        + "\n五大核心部件版本请在「核心部件版本」页逐项核对 / 选填。"
                        + "\n刷新事件与核对清单已写入设备时间轴和审计流水。");
        Db.get(this).consumeRefreshRequest(reqId);
        finish();
        startActivity(Ui.top(this, DeviceDetailActivity.class)
                .putExtra("device_id", deviceId));
    }
}
