package com.febin.header;

import android.app.Activity;
import android.content.Intent;
import android.os.Bundle;
import android.view.ViewGroup;
import android.widget.EditText;
import android.widget.LinearLayout;
import android.widget.TextView;

import java.util.Map;

/** 公开账户报修：扫完码自动进入 4 步向导，问完就提交，提交后自动进售后流程。 */
public class RepairActivity extends Activity {

    private static final int REQ_SCAN = 4001;

    private static final String[] STEPS = {
            "哪里不对劲？", "具体什么情况？", "怎么联系你？", "核对一下，就报修"
    };

    /** 故障类型清单放在 Schema，档案「售后」页新建工单也用这一份。 */
    private static final String[] ISSUES = Schema.TICKET_ISSUES;

    private Ui.Screen screen;
    private Ui.Wizard wiz;
    private String deviceId = "", iot = "";
    private String hitType = Schema.M_CURRENT;
    private String issueType = ISSUES[0];
    private EditText issue, contact, phone;
    private String vIssue = "", vContact = "", vPhone = "";

    @Override protected void onCreate(Bundle b) {
        super.onCreate(b);
        if (!Session.guard(this, Schema.OP_TICKET_CREATE)) {
            Ui.toast(this, "当前账号无报修权限，已记入审计流水");
            finish();
            return;
        }
        screen = Ui.screen(this, "机器报修",
                "扫机身码报修，工单会自动派给售后负责人", true)
                .crumb("首页 › 售后工单 › 机器报修");
        String pre = getIntent().getStringExtra("iot_id");
        if (pre != null && !pre.trim().isEmpty()) handleScan(pre.trim());
        else startWizard(); // 不强制先扫码，任何一步都能补扫
    }

    private void startWizard() {
        if (wiz == null) {
            wiz = new Ui.Wizard(this, screen, STEPS,
                    this::renderStep, this::allowNext, this::submit);
        }
        wiz.render();
    }

    private void launchScan() {
        startActivityForResult(Ui.top(this, ScanActivity.class)
                .putExtra(ScanActivity.EXTRA_PURPOSE, "REPAIR"), REQ_SCAN);
    }

    @Override protected void onActivityResult(int req, int result, Intent data) {
        super.onActivityResult(req, result, data);
        if (req != REQ_SCAN) return;
        if (result != RESULT_OK || data == null) {
            startWizard(); // 取消扫码回到向导，可再补扫
            return;
        }
        String s = data.getStringExtra(ScanActivity.EXTRA_IOT_ID);
        if (s != null && !s.trim().isEmpty()) handleScan(s.trim());
        else startWizard();
    }

    private void handleScan(String code) {
        Map<String, String> d = Db.get(this).lookup(code);
        if (d == null) {
            startWizard();
            Ui.confirm(this, "没找到这台机器",
                    "编号 " + code + " 查不到档案。\n\n"
                            + "可能是老机器还没补录，或者触摸屏刷新换了新码。请重新扫一次，或联系主管核实。",
                    this::launchScan);
            return;
        }
        deviceId = d.get("device_id");
        iot = d.get("iot_id");
        hitType = d.getOrDefault("match_type", Schema.M_CURRENT);
        startWizard();
    }

    /** 每步都能看到扫到的编号；最后一步没扫码也能一键补扫。 */
    private void scanBanner(LinearLayout box) {
        TextView t = Ui.text(this, iot.isEmpty() ? "还没扫码（可随时补扫）" : "已扫码：" + iot,
                iot.isEmpty() ? 14 : 15, iot.isEmpty() ? R.color.warn : R.color.brand);
        t.setTypeface(null, android.graphics.Typeface.BOLD);
        box.addView(t);
        LinearLayout row = Ui.buttonRow(this);
        row.addView(Ui.button(this, iot.isEmpty() ? "去扫码 / 补扫" : "重扫 / 换个码",
                R.color.brand_pale, R.color.brand, v -> launchScan()));
        box.addView(row);
    }

    private boolean allowNext(int i) {
        // V15.14：先收一次输入框。原来这里直接读 vIssue，而 vIssue 只在 renderStep 进入某步时
        // 才更新（那时输入框还没建），所以第 2 步无论写多少字都判成空 → 永远「简单写一句故障现象就能提交」
        cacheForm();
        if (i == 1 && vIssue.trim().isEmpty()) {
            Ui.toast(this, "简单写一句故障现象就能提交");
            return false;
        }
        return true;
    }

    private void renderStep(LinearLayout box, Ui.Wizard w) {
        cacheForm();
        scanBanner(box);
        switch (w.index) {
            case 0: stepType(box, w); break;
            case 1: stepIssue(box, w); break;
            case 2: stepContact(box, w); break;
            default: stepConfirm(box, w); break;
        }
    }

    private void stepType(LinearLayout box, Ui.Wizard w) {
        box.addView(Ui.text(this, "点一个最像的，选完自动到下一步。", 12, R.color.text_sub));
        for (String s : ISSUES) {
            final String val = s;
            box.addView(Ui.optionButton(this, s, "", val.equals(issueType),
                    v -> {
                        issueType = val;
                        w.next();
                    }));
        }
        w.skippable = false;
    }

    private void stepIssue(LinearLayout box, Ui.Wizard w) {
        box.addView(Ui.text(this, "一句话说清现象，比如「上电后屏幕不亮，电源灯是亮的」。",
                12, R.color.text_sub));
        issue = Ui.input(this, "故障现象", vIssue, true);
        box.addView(issue, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));
        box.addView(Ui.text(this, "问题类型：" + issueType, 12, R.color.brand));
        w.skippable = false;
    }

    private void stepContact(LinearLayout box, Ui.Wizard w) {
        contact = addInput(box, "怎么称呼您", "如 李师傅", vContact);
        phone = addInput(box, "联系电话", "方便售后回访", vPhone);
        box.addView(Ui.text(this, "不方便留也可以跳过。", 12, R.color.text_sub));
        w.skippable = true;
    }

    private void stepConfirm(LinearLayout box, Ui.Wizard w) {
        cacheForm();
        Ui.kv(box, this, "机器", iot);
        Ui.kv(box, this, "问题", issueType);
        Ui.kv(box, this, "现象", vIssue);
        Ui.kv(box, this, "联系人", vContact.isEmpty() ? "未留" : vContact);
        Ui.kv(box, this, "命中方式", deviceId.isEmpty() ? "还没扫码" : Schema.matchLabel(hitType));
        if (deviceId.isEmpty()) {
            box.addView(Ui.heroButton(this, "还没扫码 · 点这里补扫",
                    "扫完显示编号，确认后回到这一页直接报修",
                    R.color.warn_pale, R.color.warn, v -> launchScan()));
        }
        box.addView(Ui.text(this, "点「完成」自动建售后工单。", 12, R.color.text_sub));
        w.skippable = false;
    }

    private EditText addInput(LinearLayout box, String label, String hint, String value) {
        box.addView(Ui.text(this, label, 12, R.color.text_sub));
        EditText e = Ui.input(this, hint, value, false);
        box.addView(e, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));
        return e;
    }

    private void cacheForm() {
        if (issue != null) vIssue = issue.getText().toString();
        if (contact != null) vContact = contact.getText().toString();
        if (phone != null) vPhone = phone.getText().toString();
    }

    private void submit() {
        cacheForm();
        if (deviceId.isEmpty()) {
            Ui.toast(this, "还没扫码，已打开扫码页；扫完回来接着报修");
            launchScan();
            return;
        }
        if (vIssue.trim().isEmpty()) { Ui.toast(this, "请先写一句故障现象"); return; }
        CloudSync.requireOnline(this, "提交报修", this::doSubmit);
    }

    private void doSubmit() {
        String no = Db.get(this).createTicketV2(deviceId, issueType, vIssue.trim(),
                vContact.trim(), vPhone.trim());
        if (no == null) { Ui.toast(this, "提交失败，请重试"); return; }
        Ui.info(this, "报修已提交",
                "售后工单 " + no + " 已自动创建，主管会安排人跟进。\n\n"
                        + "机器 " + iot + " 的档案里也能看到这次报修。");
        startActivity(Ui.top(this, TicketListActivity.class).putExtra("mine", true));
        finish();
    }
}
