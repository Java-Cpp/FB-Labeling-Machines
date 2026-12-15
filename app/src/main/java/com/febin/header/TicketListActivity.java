package com.febin.header;

import android.app.Activity;
import android.content.Intent;
import android.graphics.Typeface;
import android.os.Bundle;
import android.text.TextUtils;
import android.view.Gravity;
import android.view.ViewGroup;
import android.widget.LinearLayout;
import android.widget.TextView;

import java.util.List;
import java.util.Map;

/**
 * 售后工单：公开账户只看自己的报修；主管 / 总监可指派、追加跟踪、关闭。
 *
 * 【V13.4 视觉】
 * 一条工单 = 一张卡：第一行「工单号 + 状态徽标」，第二行「设备 · 报修时间」，
 * 第三行问题类型徽标 + 描述（最多两行），底部一条细分割线，下面是负责人 / 跟踪条数与最近一条记录。
 * 处理动作改成贴底的动作面板，每项带一句说明，不再用系统列表弹窗。
 */
public class TicketListActivity extends Activity {

    private Ui.Screen screen;
    private LinearLayout listBox;
    private boolean mine;

    @Override protected void onCreate(Bundle b) {
        super.onCreate(b);
        boolean manage = Session.can(Schema.OP_TICKET_EDIT);
        mine = getIntent().getBooleanExtra("mine", false) || Session.isPublic() || !manage;
        screen = Ui.screen(this, mine ? "我的报修" : "售后工单",
                mine ? "只看自己提交的工单，点进去看处理进度" : "点一张卡直接处理：指派 / 跟踪 / 关单", true)
                .crumb(mine ? "首页 › 我的报修" : "首页 › 售后工单");
        listBox = new LinearLayout(this);
        listBox.setOrientation(LinearLayout.VERTICAL);
        screen.body.addView(listBox);
        if (Session.can(Schema.OP_TICKET_CREATE)) {
            screen.body.addView(Ui.button(this, "继续扫码报修", R.color.brand, R.color.surface,
                    v -> startActivity(Ui.top(this, RepairActivity.class))));
        }
    }

    @Override protected void onResume() {
        super.onResume();
        // 下拉刷新（V15.4）
        if (screen != null) Ui.bindPullDown(this, screen, this::reload);
        reload();
    }

    private void reload() {
        if (listBox == null) return;
        Draft.setRefresh(this::reload);   // 提交成功后就地刷新本页
        listBox.removeAllViews();

        Db db = Db.get(this);
        List<Map<String, String>> list = mine ? db.myTickets() : db.openTickets();
        if (list.isEmpty()) {
            LinearLayout c = Ui.card(this);
            c.addView(Ui.text(this, "暂无工单", 13, R.color.text_sub));
            c.addView(Ui.text(this, mine
                            ? "扫机身码报修后，这里会显示处理进度。"
                            : "所有工单都已关闭。新报修会出现在这里。",
                    12, R.color.text_sub));
            listBox.addView(c);
            return;
        }

        listBox.addView(Ui.text(this, (mine ? "共 " : "未结 ") + list.size() + " 张",
                12, R.color.text_sub));
        for (Map<String, String> t : list) {
            listBox.addView(ticketCard(t));
        }
    }

    /** 一张工单卡：信息分层，动作交给点击后的底部面板。 */
    private LinearLayout ticketCard(final Map<String, String> t) {
        LinearLayout c = Ui.card(this);
        final String tid = t.get("ticket_id");
        final String iot = t.getOrDefault("iot_id", "");
        final String no = t.getOrDefault("ticket_no", "");
        final String follow = t.getOrDefault("follow_up", "");

        // 第一行：工单号（左，粗）+ 状态徽标（右）
        LinearLayout head = new LinearLayout(this);
        head.setOrientation(LinearLayout.HORIZONTAL);
        head.setGravity(Gravity.CENTER_VERTICAL);

        TextView noTv = Ui.text(this, no.isEmpty() ? "工单" : no, 15, R.color.text_main);
        noTv.setTypeface(null, Typeface.BOLD);
        noTv.setLayoutParams(new LinearLayout.LayoutParams(
                0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
        head.addView(noTv);
        head.addView(statusChip(t.get("status")));
        c.addView(head);

        // 第二行：设备 · 报修时间
        c.addView(Ui.text(this, (iot.isEmpty() ? "未关联设备" : iot)
                + "  ·  " + Db.fmt(t.get("opened_at")), 12, R.color.text_sub));

        // 第三行：问题类型徽标 + 描述（最多两行）
        String type = t.getOrDefault("issue_type", "");
        String issue = t.getOrDefault("issue", "");
        if (!type.isEmpty()) {
            LinearLayout tagRow = new LinearLayout(this);
            tagRow.setOrientation(LinearLayout.HORIZONTAL);
            tagRow.setPadding(0, Ui.dp(this, 8), 0, 0);
            tagRow.addView(Ui.chip(this, type, R.color.brand_pale, R.color.brand));
            c.addView(tagRow);
        }
        if (!issue.isEmpty()) {
            TextView desc = Ui.text(this, issue, 13, R.color.text_main);
            desc.setMaxLines(2);
            desc.setEllipsize(TextUtils.TruncateAt.END);
            c.addView(desc);
        }

        c.addView(Ui.line(this));

        // 底部：负责人 + 跟踪条数
        LinearLayout foot = new LinearLayout(this);
        foot.setOrientation(LinearLayout.HORIZONTAL);
        foot.setGravity(Gravity.CENTER_VERTICAL);
        TextView owner = Ui.text(this, "负责人 "
                + (t.getOrDefault("owner", "").isEmpty() ? "待指派" : t.get("owner")),
                12, R.color.text_sub);
        owner.setLayoutParams(new LinearLayout.LayoutParams(
                0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
        foot.addView(owner);

        int follows = countFollow(follow);
        foot.addView(Ui.chip(this, follows == 0 ? "暂无跟踪" : "跟踪 " + follows + " 条",
                follows == 0 ? R.color.muted_pale : R.color.ok_pale,
                follows == 0 ? R.color.text_sub : R.color.ok));
        c.addView(foot);

        // 最近一条跟踪（只留一行，完整内容进弹窗 / 设备档案）
        String last = lastFollow(follow);
        if (!last.isEmpty()) {
            TextView lastTv = Ui.text(this, "最近：" + last, 12, R.color.text_sub);
            lastTv.setMaxLines(1);
            lastTv.setEllipsize(TextUtils.TruncateAt.END);
            c.addView(lastTv);
        }

        c.addView(Ui.text(this, mine ? "点一下看处理进度" : "点一下处理这张工单",
                12, R.color.brand));

        c.setOnClickListener(v -> {
            if (!mine) manage(tid, iot);
            else Ui.info(this, "报修进度",
                    "工单 " + no + "\n状态 " + statusLabel(t.get("status"))
                            + "\n负责人 " + (t.getOrDefault("owner", "").isEmpty()
                            ? "待指派" : t.get("owner")) + "\n\n"
                            + (follow.isEmpty() ? "主管尚未追加跟踪记录" : follow));
        });
        return c;
    }

    /** 状态色：待处理=橙、处理中=品牌蓝、已关闭=灰。 */
    private TextView statusChip(String s) {
        if ("OPEN".equals(s)) return Ui.chip(this, "待处理", R.color.warn_pale, R.color.warn);
        if ("CLOSED".equals(s)) return Ui.chip(this, "已关闭", R.color.muted_pale, R.color.text_sub);
        return Ui.chip(this, "处理中", R.color.brand_pale, R.color.brand);
    }

    /** 跟踪记录按换行分隔，每条形如「[2026-12-12 13:26 李主管] 内容」。 */
    private static int countFollow(String follow) {
        if (follow == null || follow.trim().isEmpty()) return 0;
        int n = 0;
        for (String line : follow.split("\n")) {
            if (!line.trim().isEmpty()) n++;
        }
        return n;
    }

    /** 取最后一条跟踪的正文，去掉「[时间 姓名]」前缀，卡片上只显示一句话。 */
    private static String lastFollow(String follow) {
        if (follow == null || follow.trim().isEmpty()) return "";
        String last = "";
        for (String line : follow.split("\n")) {
            if (!line.trim().isEmpty()) last = line.trim();
        }
        int cut = last.indexOf("] ");
        return cut > 0 ? last.substring(cut + 2).trim() : last;
    }

    private String statusLabel(String s) {
        if ("OPEN".equals(s)) return "待处理";
        if ("PROCESSING".equals(s)) return "处理中";
        if ("CLOSED".equals(s)) return "已关闭";
        return s == null ? "" : s;
    }

    private void manage(final String tid, final String iot) {
        Map<String, String> t = Db.get(this).one(
                "SELECT ticket_no, issue_type FROM aftersales WHERE ticket_id=?", tid);
        String no = t == null ? "" : t.getOrDefault("ticket_no", "");
        String type = t == null ? "" : t.getOrDefault("issue_type", "");
        String sub = (no.isEmpty() ? "这张工单" : no)
                + (iot == null || iot.isEmpty() ? "" : " · " + iot)
                + (type.isEmpty() ? "" : " · " + type);

        Ui.sheet(this, "处理工单", sub,
                new String[]{"指派 / 改派负责人", "追加跟踪记录", "关闭工单", "查看设备档案"},
                new String[]{"把这张工单交给谁跟进",
                        "写一句处理进展，状态自动变成「处理中」",
                        "问题解决后归档，历史记录仍然可查",
                        "看这台机器的档案、验收与全部记录"},
                new String[]{"assign", "follow", "close", "device"},
                (val, label) -> {
                    Db db = Db.get(this);
                    if (!Session.guard(this, Schema.OP_TICKET_EDIT)) {
                        Ui.toast(this, "无工单处理权限，已记入审计流水");
                        return;
                    }
                    if ("assign".equals(val)) {
                        Ui.form(this, "指派负责人",
                                new Ui.Field[]{Ui.Field.of("owner", "负责人姓名", "如 售后 赵工", "")},
                                r -> {
                                    if (r.get("owner").isEmpty()) {
                                        Ui.toast(this, "请填姓名");
                                        return;
                                    }
                                    org.json.JSONObject p = Draft.put(
                                            Draft.put(Draft.json(), "ticketId", tid),
                                            "owner", r.get("owner"));
                                    Draft.action(this, Draft.PAGE_TICKETS, "ticket.assign", tid,
                                            "指派工单负责人", "待指派", r.get("owner"), p);
                                    Ui.toast(this, "已指派");
                                    reload();
                                });
                    } else if ("follow".equals(val)) {
                        Ui.form(this, "追加跟踪记录",
                                new Ui.Field[]{Ui.Field.area("text", "处理记录",
                                        "如 已远程复位，观察 3 天", "")},
                                r -> {
                                    if (r.get("text").isEmpty()) return;
                                    org.json.JSONObject p = Draft.put(
                                            Draft.put(Draft.json(), "ticketId", tid),
                                            "text", r.get("text"));
                                    Draft.action(this, Draft.PAGE_TICKETS, "ticket.follow", tid,
                                            "追加跟踪", "", r.get("text"), p);
                                    Ui.toast(this, "已追加跟踪");
                                    reload();
                                });
                    } else if ("close".equals(val)) {
                        Ui.confirm(this, "关闭工单",
                                "确认问题已解决并关闭？\n关闭后不再出现在未结列表，历史与跟踪都保留。\n"
                                        + "点「确定」立即关闭，点「取消」不动。",
                                () -> {
                                    org.json.JSONObject p = Draft.put(
                                            Draft.put(Draft.json(), "ticketId", tid), "deviceId", "");
                                    Draft.action(this, Draft.PAGE_TICKETS, "ticket.close", tid,
                                            "关闭工单", "处理中", "已关闭", p);
                                    Ui.toast(this, "工单已关闭");
                                    reload();
                                });
                    } else {
                        startActivity(Ui.top(this, DeviceDetailActivity.class)
                                .putExtra("device_id", deviceOfTicket(tid)));
                    }
                });
    }

    private String deviceOfTicket(String tid) {
        Map<String, String> t = Db.get(this).one(
                "SELECT device_id FROM aftersales WHERE ticket_id=?", tid);
        return t == null ? "" : t.get("device_id");
    }
}
