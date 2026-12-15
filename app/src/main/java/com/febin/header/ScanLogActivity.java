package com.febin.header;

import android.app.Activity;
import android.os.Bundle;
import android.view.inputmethod.EditorInfo;
import android.widget.EditText;
import android.widget.LinearLayout;
import android.widget.TextView;

import java.util.List;
import java.util.Map;

/**
 * 扫描记录台账：每一次扫码（含未命中）谁扫的、扫到什么、是否命中，全部可查。
 *
 * <p>V15.21：筛选改成按「扫码人 / 设备 / 时间区间」三个维度 + 一个显式的「搜索」按钮，
 * 不再边打字边查（现场手抖打半个字就查一遍，列表一直跳）。
 */
public class ScanLogActivity extends Activity {

    private Ui.Screen screen;
    private LinearLayout listBox;
    private TextView filterButton, countLabel;
    private TextView fromBtn, toBtn;
    private EditText fKeyword, fOperator, fDevice;
    private String filter = "";
    private long fromEpoch = 0, toEpoch = 0;

    @Override protected void onCreate(Bundle b) {
        super.onCreate(b);
        if (!Session.guard(this, Schema.OP_SCAN_LOG_VIEW)) {
            Ui.toast(this, "当前账号无权查看扫描记录，已记入审计流水");
            finish();
            return;
        }
        boolean mineOnly = !Session.isSuper() && !Schema.R_ADMIN.equals(Session.role());
        screen = Ui.screen(this, "扫描记录", mineOnly
                ? "只记你本人扫到机器的记录" : "谁在什么时候扫到了哪台机器", true)
                .crumb("首页 › 扫描记录");

        LinearLayout f = Ui.card(this);
        f.addView(Ui.section(this, "筛选"));

        f.addView(Ui.text(this, "扫码值 / 备注", 11, R.color.text_sub));
        fKeyword = Ui.input(this, "扫到的编号、命中编号或备注", "", false);
        f.addView(fKeyword, new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT));

        f.addView(Ui.text(this, "扫码人", 11, R.color.text_sub));
        fOperator = Ui.input(this, "姓名，如 周总监（留空=全部人）", "", false);
        f.addView(fOperator, new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT));

        f.addView(Ui.text(this, "设备", 11, R.color.text_sub));
        fDevice = Ui.input(this, "物联ID / 命中编号（留空=全部设备）", "", false);
        f.addView(fDevice, new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT));

        // ---- 时间区间：两个可点日期，点开是中文日历；长按清空 ----
        f.addView(Ui.text(this, "时间", 11, R.color.text_sub));
        LinearLayout dateRow = Ui.buttonRow(this);
        fromBtn = dateChip("起始日期", true);
        toBtn = dateChip("结束日期", false);
        dateRow.addView(fromBtn);
        dateRow.addView(toBtn);
        f.addView(dateRow);

        LinearLayout row = Ui.buttonRow(this);
        row.addView(Ui.button(this, "搜索", R.color.brand, R.color.surface, v -> search()));
        row.addView(Ui.button(this, "重置", R.color.brand_pale, R.color.brand, v -> reset()));
        f.addView(row);

        filterButton = Ui.button(this, "全部结果", R.color.brand_pale, R.color.brand,
                v -> Ui.select(this, "筛选扫码结果",
                        new String[]{"全部结果", "查到了", "别名 / 旧订单查到"},
                        new String[]{"", "HIT", "ALIAS"},
                        (val, label) -> {
                            filter = val;
                            filterButton.setText(label);
                            reload();
                        }));
        f.addView(filterButton, new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT));

        screen.body.addView(f);

        countLabel = Ui.text(this, "", 12, R.color.text_sub);
        countLabel.setPadding(Ui.dp(this, 4), Ui.dp(this, 2), Ui.dp(this, 4), Ui.dp(this, 6));
        screen.body.addView(countLabel);

        listBox = new LinearLayout(this);
        listBox.setOrientation(LinearLayout.VERTICAL);
        screen.body.addView(listBox);

        // 软键盘上的「搜索 / 完成」也能直接查
        TextView.OnEditorActionListener go = (v, actionId, ev) -> {
            if (actionId == EditorInfo.IME_ACTION_SEARCH
                    || actionId == EditorInfo.IME_ACTION_DONE) {
                search();
                return true;
            }
            return false;
        };
        // 从设备档案「扫描记录」进来时预填本机编号，onResume 的 reload 会直接把它查出来
        String preDevice = getIntent().getStringExtra("device");
        if (preDevice != null && !preDevice.trim().isEmpty()) {
            fDevice.setText(preDevice.trim());
        }

        fKeyword.setOnEditorActionListener(go);
        fOperator.setOnEditorActionListener(go);
        fDevice.setOnEditorActionListener(go);
    }

    /** 起始 / 结束日期的可点胶囊。 */
    private TextView dateChip(String label, boolean isFrom) {
        TextView t = Ui.text(this, label, 13, R.color.text_sub);
        t.setGravity(android.view.Gravity.CENTER);
        t.setBackground(Ui.round(this, Ui.color(this, R.color.brand_pale), 8, 0, 0));
        t.setPadding(0, Ui.dp(this, 9), 0, Ui.dp(this, 9));
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f);
        lp.setMargins(Ui.dp(this, 2), 0, Ui.dp(this, 2), 0);
        t.setLayoutParams(lp);
        t.setOnClickListener(v -> Ui.pickDate(this, t.getText().toString(), s -> {
            long e = Db.parseLooseDate(s);
            if (isFrom) fromEpoch = e; else toEpoch = e;
            t.setText(s);
            t.setTextColor(Ui.color(this, R.color.brand));
        }));
        t.setOnLongClickListener(v -> {
            if (isFrom) fromEpoch = 0; else toEpoch = 0;
            t.setText(label);
            t.setTextColor(Ui.color(this, R.color.text_sub));
            Ui.toast(this, "已清空" + label);
            return true;
        });
        return t;
    }

    private void search() {
        reload();
        Ui.toast(this, "已按条件筛选");
    }

    private void reset() {
        filter = "";
        fromEpoch = 0;
        toEpoch = 0;
        fKeyword.setText("");
        fOperator.setText("");
        fDevice.setText("");
        filterButton.setText("全部结果");
        fromBtn.setText("起始日期");
        fromBtn.setTextColor(Ui.color(this, R.color.text_sub));
        toBtn.setText("结束日期");
        toBtn.setTextColor(Ui.color(this, R.color.text_sub));
        reload();
    }

    @Override protected void onResume() {
        super.onResume();
        reload();
    }

    private void reload() {
        if (listBox == null) return;
        listBox.removeAllViews();
        boolean mineOnly = !Session.isSuper() && !Schema.R_ADMIN.equals(Session.role());
        // 结束日期取「当天 23:59:59」，用 < 次日 0 点的写法比较稳
        long toExclusive = toEpoch > 0 ? toEpoch + 86400000L : 0L;
        List<Map<String, String>> list = Db.get(this).scanLogs(
                fKeyword == null ? "" : fKeyword.getText().toString(),
                filter, mineOnly,
                fOperator == null ? "" : fOperator.getText().toString(),
                fDevice == null ? "" : fDevice.getText().toString(),
                fromEpoch, toExclusive);

        countLabel.setText("共 " + list.size() + " 条记录"
                + (mineOnly ? "（技术员仅显示本人扫码）" : "（全部账号）"));

        if (list.isEmpty()) {
            LinearLayout empty = Ui.card(this);
            empty.addView(Ui.text(this, "暂无匹配的扫描记录\n换个条件，或点「重置」看全部。",
                    13, R.color.text_sub));
            listBox.addView(empty);
            return;
        }
        for (Map<String, String> s : list) {
            LinearLayout c = Ui.card(this);
            boolean hit = "HIT".equals(s.get("result"));
            String code = s.get("iot_id");
            TextView head = Ui.text(this, (hit ? "查到了  " : "没查到  ") + code,
                    15, hit ? R.color.text_main : R.color.warn);
            head.setTypeface(null, android.graphics.Typeface.BOLD);
            c.addView(head);
            c.addView(Ui.text(this, Db.fmt(s.get("at")) + " · "
                    + s.getOrDefault("operator_name", "") + "（"
                    + Schema.roleLabel(s.get("role")) + "） · "
                    + Schema.purposeLabel(s.get("purpose")), 12, R.color.text_sub));
            c.addView(Ui.text(this, "查到方式 " + Schema.matchLabel(s.get("match_type"))
                    + " · 录入 " + ("CAMERA".equals(s.get("input_method"))
                    ? "相机扫码" : "手输 / 扫码枪")
                    + (hit ? " · 设备 " + s.getOrDefault("matched_iot_id", "") : ""),
                    12, R.color.text_sub));
            String note = s.getOrDefault("note", "");
            if (!note.isEmpty()) c.addView(Ui.text(this, note, 11, R.color.text_sub));
            final String did = s.getOrDefault("matched_device_id", "");
            if (hit && !did.isEmpty() && Session.can(Schema.OP_DEVICE_VIEW)) {
                c.setOnClickListener(v -> startActivity(Ui.top(this, DeviceDetailActivity.class)
                        .putExtra("device_id", did)));
            }
            listBox.addView(c);
        }
    }
}
