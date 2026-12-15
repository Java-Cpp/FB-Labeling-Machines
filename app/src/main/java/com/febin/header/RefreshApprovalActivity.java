package com.febin.header;

import android.app.Activity;
import android.app.AlertDialog;
import android.os.Bundle;
import android.view.ViewGroup;
import android.widget.EditText;
import android.widget.LinearLayout;
import android.widget.TextView;

import java.util.List;
import java.util.Map;

/** V7：复机申请审批（主管 / 总监）。技术员提交的复机申请在这里逐条批准或驳回。 */
public class RefreshApprovalActivity extends Activity {

    private Ui.Screen screen;

    @Override protected void onCreate(Bundle b) {
        super.onCreate(b);
        if (!Session.guard(this, Schema.OP_REFRESH_APPROVE)) {
            Ui.toast(this, "只有主管或总监能审批复机申请，已记入审计流水");
            finish();
            return;
        }
        screen = Ui.screen(this, "复机审批",
                "技术员复机前必须经这里批准", true);
        build();
    }

    @Override protected void onResume() {
        super.onResume();
        if (screen == null) return;   // 无权进入时 onCreate 已 finish，别再渲染
        build();
    }

    private void build() {
        Draft.setRefresh(this::build);   // 提交成功后就地刷新本页
        screen.body.removeAllViews();
        Db db = Db.get(this);
        List<Map<String, String>> pend = db.pendingRefreshRequests();

        LinearLayout head = Ui.card(this);
        head.addView(Ui.section(this, "待审批（" + pend.size() + "）"));
        head.addView(Ui.text(this, "批准后技术员才能给这台机器复机登记。", 12, R.color.text_sub));
        screen.body.addView(head);

        if (pend.isEmpty()) {
            LinearLayout c = Ui.card(this);
            c.addView(Ui.text(this, "暂时没有待审批的复机申请。", 13, R.color.text_sub));
            screen.body.addView(c);
        }
        for (Map<String, String> r : pend) {
            screen.body.addView(requestCard(r));
        }

        // 已处理的最近申请：留痕可查
        List<Map<String, String>> done = db.rows(
                "SELECT * FROM refresh_request WHERE status IN ('APPROVED','REJECTED','USED') " +
                        "ORDER BY COALESCE(reviewed_at, requested_at) DESC LIMIT 10");
        if (!done.isEmpty()) {
            LinearLayout c = Ui.card(this);
            c.addView(Ui.section(this, "最近已处理"));
            for (Map<String, String> r : done) {
                c.addView(Ui.text(this, r.getOrDefault("device_iot", "") + " · "
                        + Schema.refreshRequestLabel(r.get("status")) + " · "
                        + r.getOrDefault("requested_by", "") + " 申请 · "
                        + r.getOrDefault("reviewed_by", "") + " 审批", 12, R.color.text_sub));
            }
            screen.body.addView(c);
        }
    }

    private LinearLayout requestCard(Map<String, String> r) {
        LinearLayout c = Ui.card(this);
        c.addView(Ui.section(this, r.getOrDefault("device_iot", "（无编号）")));
        TextView t = Ui.text(this, r.getOrDefault("requested_by", "") + " 于 "
                + Db.fmt(r.get("requested_at")) + " 申请复机", 14, R.color.text_main);
        t.setTypeface(null, android.graphics.Typeface.BOLD);
        c.addView(t);
        String reason = r.getOrDefault("reason", "");
        if (!reason.isEmpty()) {
            c.addView(Ui.text(this, "复机原因：" + reason, 13, R.color.text_sub));
        }
        LinearLayout row = Ui.buttonRow(this);
        row.addView(Ui.button(this, "批准", R.color.brand, R.color.surface,
                v -> confirm(r, true)));
        row.addView(Ui.button(this, "驳回", R.color.warn_pale, R.color.warn,
                v -> confirm(r, false)));
        c.addView(row, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));
        return c;
    }

    private void confirm(Map<String, String> r, boolean approved) {
        final String reqId = r.get("req_id");
        final String iot = r.getOrDefault("device_iot", "");
        if (approved) {
            new AlertDialog.Builder(this)
                    .setTitle("批准复机申请")
                    .setMessage("批准后，" + iot + " 的登记人就能进复机登记页办复机。确认批准？")
                    .setPositiveButton("批准", (d, w) -> {
                        org.json.JSONObject p = Draft.put(Draft.put(
                                Draft.put(Draft.json(), "reqId", reqId), "approve", true),
                                "note", "");
                        Draft.action(this, Draft.PAGE_APPROVAL, "refresh.review", reqId,
                                "复机审批 · " + iot, "待审批", "已批准", p);
                        build();
                    })
                    .setNegativeButton("再想想", null)
                    .show();
        } else {
            Ui.form(this, "驳回复机申请（" + iot + "）",
                    new Ui.Field[]{Ui.Field.of("note", "驳回原因", "如 资料没齐 / 先补工单", "")},
                    note -> {
                        org.json.JSONObject p = Draft.put(Draft.put(
                                Draft.put(Draft.json(), "reqId", reqId), "approve", false),
                                "note", note.getOrDefault("note", ""));
                        Draft.action(this, Draft.PAGE_APPROVAL, "refresh.review", reqId,
                                "复机审批 · " + iot, "待审批",
                                "已驳回（" + note.getOrDefault("note", "") + "）", p);
                        build();
                    });
        }
    }
}
