package com.febin.header;

import android.app.Activity;
import android.os.Bundle;
import android.view.ViewGroup;
import android.widget.LinearLayout;
import android.widget.TextView;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * 待办中心：首页那张「共 N 件」的卡片点进来的明细页。
 *
 * 【为什么单独开一页】
 * 首页只负责"还有多少事"，明细放这里有两个好处：
 * 一是首页不被十几行待办撑长，二是这里能按类型分组，一眼看出是哪一类堆着没办。
 *
 * 【分组口径】
 * 复机审批（待批的申请）→ 待主管验收 → 待出货交接 → 部件版本不齐 → 未绑订单 → 未指派负责人。
 * 前两类是"卡流程"的，排在最前面；越靠后越是补登记类的小事。
 */
public class TodoCenterActivity extends Activity {

    private Ui.Screen screen;

    /** 分组顺序与显示名，和 Db.todoItems() 的 kind 对应 */
    private static final String[][] GROUPS = {
            {"ACCEPT", "待主管验收", "验收通过才能出货，这是卡住流程的第一道"},
            {"SHIP", "待出货交接", "已验收，等交接拍照签名"},
            {"TICKET", "未结售后工单", "客户报修还没处理完，优先跟"},
            {"COMP", "部件版本不齐", "五大部件要 5/5 才能出货"},
            {"TYPE", "标头类型待选", "由总监在「设备进度」里挑，目录里没有就先建一个"},
            {"PART", "配件待勾选", "由总监在「设备进度」里勾，勾选即写进档案快照"},
            {"BIND", "未绑定订单", "有订单号时登记就能直接绑定"},
            {"ASSIGN", "未指派负责人", "售后 / 交货责任人不明"}
    };

    @Override protected void onCreate(Bundle b) {
        super.onCreate(b);
        screen = Ui.screen(this, "待办中心",
                "只列当前角色能办的事 · 点一台机器直接进档案",
                true).crumb("首页 › 待办中心");
        render();
    }

    @Override protected void onResume() {
        super.onResume();
        if (screen == null) return;
        // 下拉刷新（V15.4）
        Ui.bindPullDown(this, screen, this::render);
    }

    private void render() {
        screen.body.removeAllViews();
        Db db = Db.get(this);

        // 复机审批单独一组：只有能审批的角色才看得到
        int refresh = 0;
        if (Session.can(Schema.OP_REFRESH_APPROVE)) {
            try { refresh = Integer.parseInt(db.pendingRefreshCount()); } catch (Exception ignored) {}
        }

        List<Map<String, String>> items = db.todoItems();

        // 按 kind 分桶，保持 GROUPS 的顺序
        Map<String, List<Map<String, String>>> buckets = new LinkedHashMap<>();
        for (String[] g : GROUPS) buckets.put(g[0], new ArrayList<>());
        for (Map<String, String> x : items) {
            List<Map<String, String>> bucket = buckets.get(x.get("kind"));
            if (bucket != null) bucket.add(x);
        }

        int total = items.size() + refresh;

        // ---------- 顶部总数 ----------
        // 这里只收「你点得动」的事项（Db.todoItems 已按角色过滤），
        // 所以文案不能再说"所有还没办完的事"，否则总监会以为系统里没活干。
        LinearLayout sum = Ui.card(this);
        sum.addView(Ui.section(this, "一共 " + total + " 件"));
        sum.addView(Ui.text(this,
                total == 0 ? "当前角色 " + Schema.roleLabel(Session.role())
                        + " 没有需要你动手的事。"
                        : "按你的角色筛过一遍：只列你能推进的事，办不了的不会出现在这里。",
                12, R.color.text_sub));
        screen.body.addView(sum);

        if (refresh > 0) {
            LinearLayout g = Ui.card(this);
            g.addView(Ui.section(this, "复机审批 · " + refresh + " 件"));
            g.addView(Ui.text(this, "技术员申请复机，批准后才能进复机登记页。",
                    12, R.color.text_sub));
            g.addView(row("逐台审批", refresh + " 台等批准", R.color.warn,
                    () -> startActivity(Ui.top(this, RefreshApprovalActivity.class))));
            screen.body.addView(g);
        }

        for (String[] meta : GROUPS) {
            List<Map<String, String>> list = buckets.get(meta[0]);
            if (list == null || list.isEmpty()) continue;

            LinearLayout g = Ui.card(this);
            g.addView(Ui.section(this, meta[1] + " · " + list.size() + " 件"));
            g.addView(Ui.text(this, meta[2], 12, R.color.text_sub));

            // 同一台机器在同一组里只会出现一次，所以直接列
            for (Map<String, String> x : list) {
                final String did = x.get("device_id");
                g.addView(row(x.get("iot_id"), x.get("text"), R.color.text_main,
                        () -> startActivity(Ui.top(this, DeviceDetailActivity.class)
                                .putExtra("device_id", did)
                                .putExtra("tab", 1))));
            }
            screen.body.addView(g);
        }

        if (total == 0) {
            LinearLayout g = Ui.card(this);
            g.addView(Ui.text(this, "没有待办。", 13, R.color.text_sub));
            screen.body.addView(g);
        }
    }

    /** 一行待办：标题是机身码，副标题是缺什么；整行可点 */
    private LinearLayout row(String title, String note, int noteColor, Runnable onClick) {
        LinearLayout r = new LinearLayout(this);
        r.setOrientation(LinearLayout.VERTICAL);
        r.setBackground(Ui.round(this, getResources().getColor(R.color.window_bg),
                8, R.color.line, 1));
        r.setPadding(Ui.dp(this, 12), Ui.dp(this, 10), Ui.dp(this, 12), Ui.dp(this, 10));
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        lp.bottomMargin = Ui.dp(this, 8);
        r.setLayoutParams(lp);

        TextView t = Ui.text(this, title, 14, R.color.text_main);
        t.setTypeface(null, android.graphics.Typeface.BOLD);
        r.addView(t);
        r.addView(Ui.text(this, note, 12, noteColor));
        r.setOnClickListener(v -> onClick.run());
        return r;
    }
}
