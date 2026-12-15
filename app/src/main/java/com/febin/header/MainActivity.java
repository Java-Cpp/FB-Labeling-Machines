package com.febin.header;

import android.app.Activity;
import android.content.Intent;
import android.os.Bundle;
import android.view.ViewGroup;
import android.widget.LinearLayout;
import android.widget.TextView;

import java.io.File;
import java.io.FileOutputStream;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;

/** 主入口：未登录先登录；公开账户自动跳扫码报修；其余按角色显示菜单。 */
public class MainActivity extends Activity {

    private Ui.Screen screen;
    /** V5.1：默认极简首页；点「更多功能」才展开完整菜单。 */
    private boolean showMore = false;

    @Override protected void onCreate(Bundle b) {
        super.onCreate(b);
        if (!Session.loggedIn()) {
            startActivity(new Intent(this, LoginActivity.class)
                    .addFlags(Intent.FLAG_ACTIVITY_CLEAR_TOP | Intent.FLAG_ACTIVITY_NEW_TASK));
            finish();
            return;
        }
        screen = Ui.screen(this, "FB Labeling Machines",
                Session.label() + " · 跟着按钮点就行", false, R.drawable.logo);
        if (Session.isPublic() && Session.consumePublicAutoScan()) {
            startActivity(Ui.top(this, RepairActivity.class));
        }
        build();
    }

    @Override protected void onResume() {
        super.onResume();
        if (screen == null) return;
        screen.headerSub.setText(CloudSync.badge(this));
        // 下拉刷新（V15.4）：顶部下拉 → 从服务器拉一次 → 重绘首页
        // 注意必须自己清空 body：build() 是往 body 里 addView，不清就会在旧内容下面再叠一份整页。
        Ui.bindPullDown(this, screen, () -> {
            screen.body.removeAllViews();
            build();
        });
        screen.body.removeAllViews();
        build();
        // 数据以服务器为准：进首页先拉一次增量，拉完再用新数据重建一遍。
        // 20 秒内不重复拉（切来切去不打服务器），手动同步见「更多功能 · 立即同步」。
        syncThenRebuild();
    }

    private void syncThenRebuild() {
        final android.content.Context app = getApplicationContext();
        new Thread(() -> {
            // 登录那一刻已经在拉了：这里等它拉完，别在"拉到一半"的空库上画界面。
            for (int i = 0; i < 40 && CloudSync.running(); i++) {
                try {
                    Thread.sleep(250);
                } catch (Exception ignored) {}
            }
            if (!CloudSync.running() && CloudSync.due(app)) CloudSync.pull(app);
            runOnUiThread(() -> {
                if (isFinishing() || screen == null) return;
                screen.headerSub.setText(CloudSync.badge(this));
                screen.body.removeAllViews();
                build();
            });
        }).start();
    }

    /**
     * 首页「待办中心」卡片：只给数字，不铺明细。
     *
     * 以前这里直接列三台设备和它们的缺口，问题是——列三行等于"只告诉你最前面三条"，
     * 后面的看不到，而且每行都是一个按钮，把首页压得很长。现在改成一张汇总卡：
     * 显示总共几件、按类型各几件，点进去才是逐条明细（TodoCenterActivity）。
     */
    private void addTodoCard() {
        Db db = Db.get(this);
        List<Map<String, String>> items = db.todoItems();

        int refresh = 0;
        if (Session.can(Schema.OP_REFRESH_APPROVE)) {
            try { refresh = Integer.parseInt(db.pendingRefreshCount()); } catch (Exception ignored) {}
        }

        int accept = 0, ship = 0, comp = 0, bind = 0, assign = 0, ticket = 0, type = 0, part = 0;
        java.util.Set<String> devices = new java.util.HashSet<>();
        for (Map<String, String> x : items) {
            devices.add(x.get("device_id"));
            String k = x.get("kind");
            if ("ACCEPT".equals(k)) accept++;
            else if ("SHIP".equals(k)) ship++;
            else if ("TICKET".equals(k)) ticket++;
            else if ("COMP".equals(k)) comp++;
            else if ("BIND".equals(k)) bind++;
            else if ("ASSIGN".equals(k)) assign++;
            else if ("TYPE".equals(k)) type++;
            else if ("PART".equals(k)) part++;
        }
        int total = items.size() + refresh;

        LinearLayout card = Ui.card(this);
        card.addView(Ui.section(this, "待办中心"));

        if (total == 0) {
            card.addView(Ui.text(this, "当前角色 " + Schema.roleLabel(Session.role())
                    + " 没有需要你办的事。", 13, R.color.brand));
            screen.body.addView(card);
            return;
        }

        // 大数字：一眼看到"还有多少件"
        LinearLayout numRow = new LinearLayout(this);
        numRow.setOrientation(LinearLayout.HORIZONTAL);
        numRow.setGravity(android.view.Gravity.CENTER_VERTICAL);
        TextView big = Ui.text(this, String.valueOf(total), 30, R.color.warn);
        big.setTypeface(null, android.graphics.Typeface.BOLD);
        numRow.addView(big);
        TextView unit = Ui.text(this, "件待处理", 14, R.color.text_main);
        unit.setPadding(Ui.dp(this, 6), Ui.dp(this, 10), 0, 0);
        numRow.addView(unit);
        card.addView(numRow);

        StringBuilder detail = new StringBuilder();
        if (refresh > 0) detail.append("复机审批 ").append(refresh).append(" · ");
        if (accept > 0) detail.append("待验收 ").append(accept).append(" · ");
        if (ship > 0) detail.append("待交接 ").append(ship).append(" · ");
        if (ticket > 0) detail.append("售后未结 ").append(ticket).append(" · ");
        if (comp > 0) detail.append("部件不齐 ").append(comp).append(" · ");
        if (type > 0) detail.append("标头待选 ").append(type).append(" · ");
        if (part > 0) detail.append("配件待选 ").append(part).append(" · ");
        if (bind > 0) detail.append("未绑订单 ").append(bind).append(" · ");
        if (assign > 0) detail.append("未指派 ").append(assign).append(" · ");
        String line = detail.toString();
        if (line.endsWith(" · ")) line = line.substring(0, line.length() - 3);
        card.addView(Ui.text(this, "涉及 " + devices.size() + " 台设备 · " + line,
                12, R.color.text_sub));

        card.addView(Ui.button(this, "查看全部 " + total + " 件",
                R.color.brand, R.color.surface,
                v -> startActivity(Ui.top(this, TodoCenterActivity.class))));
        screen.body.addView(card);
    }

    /** V5.1 极简首页：按角色只给 2-4 个大按钮，长说明和次要菜单全部收起来。 */
    private void buildSimple() {
        Db db = Db.get(this);
        if (Session.isPublic()) {
            screen.body.addView(Ui.heroButton(this, "扫码报修",
                    "扫机器身上的码，问 4 句就提交", R.color.brand, R.color.surface,
                    v -> startActivity(Ui.top(this, RepairActivity.class))));
            screen.body.addView(Ui.heroButton(this, "我的报修",
                    "看售后处理到哪一步了", R.color.brand_pale, R.color.brand,
                    v -> startActivity(Ui.top(this, TicketListActivity.class)
                            .putExtra("mine", true))));
            screen.body.addView(Ui.button(this, "账户中心 / 切换账号",
                    R.color.brand_pale, R.color.brand,
                    v -> startActivity(Ui.top(this, RoleActivity.class))));
            addTodoCard();
            return;
        }

        Map<String, String> s = db.stats();
        LinearLayout hi = Ui.card(this);
        hi.addView(Ui.text(this, "你好，" + Session.name(), 18, R.color.text_main));
        hi.addView(Ui.text(this, "今天做什么？点下面的大按钮就行。", 12, R.color.text_sub));
        screen.body.addView(hi);

        if (Session.isSuper()) {
            screen.body.addView(Ui.heroButton(this, "看设备台账",
                    "全部设备 · 点进去看档案与全过程", R.color.brand, R.color.surface,
                    v -> startActivity(Ui.top(this, DeviceListActivity.class))));
            screen.body.addView(Ui.heroButton(this, "扫码查一台机器",
                    "扫机身码直接调出档案与记录", R.color.brand, R.color.surface,
                    v -> startActivity(Ui.top(this, ScanLookupActivity.class))));
            screen.body.addView(Ui.heroButton(this, "售后工单",
                    "未结 " + s.get("tickets") + " 张", R.color.warn_pale, R.color.warn,
                    v -> startActivity(Ui.top(this, TicketListActivity.class))));
            screen.body.addView(Ui.heroButton(this, "下载台账",
                    "导出 Excel · 15 个 Sheet", R.color.brand_pale, R.color.brand,
                    v -> exportExcel()));
            // V15.28：总监首页精简 —— 「扫码登记新机器 / 老机器补录」两个入口从首页拿掉，
            // 仍在「设备台账」页和「更多功能 › 设备与扫码」里，功能不丢。
        } else if (Session.role().equals(Schema.R_ADMIN)) {
            screen.body.addView(Ui.heroButton(this, "待验收 / 待交接的机器",
                    "待验收 " + s.get("pending_accept") + " 台 · 点进去按大按钮办",
                    R.color.brand, R.color.surface,
                    v -> startActivity(Ui.top(this, DeviceListActivity.class))));
            screen.body.addView(Ui.heroButton(this, "售后工单",
                    "未结 " + s.get("tickets") + " 张", R.color.warn_pale, R.color.warn,
                    v -> startActivity(Ui.top(this, TicketListActivity.class))));
            screen.body.addView(Ui.heroButton(this, "扫码查一台机器",
                    "扫机身码直接调出档案", R.color.brand_pale, R.color.brand,
                    v -> startActivity(Ui.top(this, ScanLookupActivity.class))));
        } else {
            screen.body.addView(Ui.heroButton(this, "扫码登记新机器",
                    "扫到没登记的码，跟着提示一步步建新档",
                    R.color.brand, R.color.surface,
                    v -> startActivity(Ui.top(this, ScanLookupActivity.class)
                            .putExtra("direct_register", true))));
            screen.body.addView(Ui.heroButton(this, "扫码查一台机器",
                    "看档案、看还差什么、接着办下一步",
                    R.color.brand_pale, R.color.brand,
                    v -> startActivity(Ui.top(this, ScanLookupActivity.class))));
            screen.body.addView(Ui.heroButton(this, "老机器补录",
                    "上系统前就出货的机器，扫旧码补个档",
                    R.color.warn_pale, R.color.warn,
                    v -> startActivity(Ui.top(this, LegacyActivity.class))));
        }

        // V15.26：复机登记（触摸屏换了新码，把新码挂回原档案）。
        // V15.28：总监首页不再放这个入口（入口在「设备台账」和「更多功能 › 设备与扫码」），
        // 主管 / 技术员首页保持原位。
        if (!Session.isSuper() && Session.can(Schema.OP_REFRESH)) {
            screen.body.addView(Ui.button(this, "复机登记 · 换码后把新码关联到原档案",
                    R.color.brand_pale, R.color.brand,
                    v -> startActivity(Ui.top(this, RefreshActivity.class))));
        }

        addTodoCard();

        // 入口文案跟着权限走：技术员没有导出权，就别在按钮上写「导出」
        screen.body.addView(Ui.button(this, Session.can(Schema.OP_EXPORT)
                        ? "更多功能 · 台账 / 目录 / 导出 / 账号"
                        : "更多功能 · 台账 / 目录 / 账号",
                R.color.brand_pale, R.color.brand, v -> {
                    showMore = true;
                    screen.body.removeAllViews();
                    build();
                }));

        // V9.1：退出登录直接放首页底部。以前藏在「账户中心」里，现场换班要绕两步。
        screen.body.addView(Ui.button(this, "退出登录", R.color.warn_pale, R.color.warn,
                v -> Ui.confirm(this, "退出登录",
                        "退出后需要重新输入账号口令。本机数据不会丢。",
                        () -> {
                            Db.get(this).log("session", Session.id(), "LOGOUT", "", "", "退出登录");
                            Session.logout(this);
                            startActivity(new Intent(this, LoginActivity.class)
                                    .addFlags(Intent.FLAG_ACTIVITY_CLEAR_TOP | Intent.FLAG_ACTIVITY_NEW_TASK));
                            finish();
                        })));
    }

    /**
     * 更多功能：全部入口按四组收纳。
     *
     * V13.4 精简：去掉顶部那段说明、把概览压成 4 列 2 行、每组按钮改成两列小家伙、
     * 底部不再重复放一张待办卡（简洁首页已经有了）。整页从要滑两屏变成一屏多一点。
     */
    private void build() {
        Db db = Db.get(this);
        if (!showMore) { buildSimple(); return; }
        if (Session.isPublic()) {
            LinearLayout c = Ui.card(this);
            c.addView(Ui.section(this, "售后报修"));
            c.addView(Ui.button(this, "扫码报修", R.color.brand, R.color.surface,
                    v -> startActivity(Ui.top(this, RepairActivity.class))));
            c.addView(Ui.button(this, "我的报修", R.color.brand_pale, R.color.brand,
                    v -> startActivity(Ui.top(this, TicketListActivity.class)
                            .putExtra("mine", true))));
            c.addView(Ui.button(this, "账户中心", R.color.warn_pale, R.color.warn,
                    v -> startActivity(Ui.top(this, RoleActivity.class))));
            screen.body.addView(c);
            return;
        }

        Map<String, String> s = db.stats();

        // 概览：4 列 × 2 行，比原来「两列四行 + 一段说明」省掉半屏
        LinearLayout c1 = Ui.card(this);
        c1.addView(Ui.section(this, "台账概览"));
        c1.addView(metrics(new String[]{
                "新登记", s.get("normal"), "存量补录", s.get("legacy"),
                "待出货", s.get("waiting"), "版本待补全", s.get("component_missing"),
                "待验收", s.get("pending_accept"), "待指派交货", s.get("pending_assign"),
                "未结售后", s.get("tickets"), "生效指派", s.get("assignments")}));
        screen.body.addView(c1);

        // ---------- ① 设备与扫码 ----------
        LinearLayout g1 = Ui.card(this);
        g1.addView(Ui.section(this, "① 设备与扫码"));
        g1.addView(tileRow(
                Session.can(Schema.OP_SCAN_LOOKUP)
                        ? Ui.tile(this, "扫码调档", R.color.brand, R.color.surface,
                        v -> startActivity(Ui.top(this, ScanLookupActivity.class))) : null,
                Session.can(Schema.OP_DEVICE_CREATE)
                        ? Ui.tile(this, "扫码登记新机", R.color.brand_pale, R.color.brand,
                        v -> startActivity(Ui.top(this, DeviceRegisterActivity.class))) : null));
        g1.addView(tileRow(
                Ui.tile(this, "设备台账", R.color.brand_pale, R.color.brand,
                        v -> startActivity(Ui.top(this, DeviceListActivity.class))),
                Session.can(Schema.OP_SCAN_LOG_VIEW)
                        ? Ui.tile(this, "扫描记录", R.color.brand_pale, R.color.brand,
                        v -> startActivity(Ui.top(this, ScanLogActivity.class))) : null));
        // V15.27：复机登记（换码后把新码挂回原档案）也放进「设备与扫码」，和老机器补录并排
        if (Session.can(Schema.OP_LEGACY_CREATE) || Session.can(Schema.OP_REFRESH)) {
            g1.addView(tileRow(
                    Session.can(Schema.OP_LEGACY_CREATE)
                            ? Ui.tile(this, "老机器补录", R.color.warn_pale, R.color.warn,
                            v -> startActivity(Ui.top(this, LegacyActivity.class))) : null,
                    Session.can(Schema.OP_REFRESH)
                            ? Ui.tile(this, "复机登记", R.color.brand_pale, R.color.brand,
                            v -> startActivity(Ui.top(this, RefreshActivity.class))) : null));
        }
        screen.body.addView(g1);

        // ---------- ② 流程与单据 ----------
        LinearLayout g2 = Ui.card(this);
        g2.addView(Ui.section(this, "② 流程与单据"));
        g2.addView(tileRow(
                Ui.tile(this, "售后工单", R.color.brand_pale, R.color.brand,
                        v -> startActivity(Ui.top(this, TicketListActivity.class))),
                Session.can(Schema.OP_ORDER_VIEW)
                        ? Ui.tile(this, "订单台账", R.color.brand_pale, R.color.brand,
                        v -> startActivity(Ui.top(this, OrderListActivity.class))) : null));
        if (Session.can(Schema.OP_REFRESH_APPROVE)) {
            g2.addView(tileRow(Ui.tile(this, "复机审批 · " + db.pendingRefreshCount() + " 待批",
                    R.color.warn_pale, R.color.warn,
                    v -> startActivity(Ui.top(this, RefreshApprovalActivity.class))), null));
        }
        screen.body.addView(g2);

        // 主管指派：谁售后 / 谁交货，在这里点一台机器直接派
        if (Session.can(Schema.OP_ASSIGN)) {
            LinearLayout ca = Ui.card(this);
            ca.addView(Ui.section(this, "任务分配 · 主管指派"));
            List<Map<String, String>> todo = db.rows(
                    "SELECT device_id, iot_id, status FROM device WHERE is_legacy=0 " +
                            "AND status NOT IN ('SHIPPED','DELIVERED','SCRAPPED') " +
                            "ORDER BY created_at DESC LIMIT 2");
            if (todo.isEmpty()) {
                ca.addView(Ui.text(this, "暂无待分配设备", 12, R.color.text_sub));
            }
            for (Map<String, String> x : todo) {
                final String did = x.get("device_id");
                final String iot = x.get("iot_id");
                ca.addView(itemRow(iot, Schema.statusLabel(x.get("status")) + " · 点击指派负责人",
                        R.color.text_sub, () -> assignDialog(did, iot)));
            }
            screen.body.addView(ca);
        }

        // ---------- ③ 目录与版本 ----------
        LinearLayout g3 = Ui.card(this);
        g3.addView(Ui.section(this, "③ 目录与版本"));
        g3.addView(tileRow(
                Session.can(Schema.OP_CATALOG_VIEW)
                        ? Ui.tile(this, "标头类型与配件", R.color.brand_pale, R.color.brand,
                        v -> startActivity(Ui.top(this, CatalogActivity.class))) : null,
                // V15.31：软件版本库独立出来，只有主管 / 总监能进维护（技术员从部件版本页只读查看）
                Session.can(Schema.OP_VERSION_MANAGE)
                        ? Ui.tile(this, "软件版本库", R.color.brand_pale, R.color.brand,
                        v -> startActivity(Ui.top(this, VersionLibraryActivity.class))) : null));
        g3.addView(tileRow(
                (Session.can(Schema.OP_COMPONENT_EDIT) || Session.can(Schema.OP_VERSION_VIEW))
                        ? Ui.tile(this, "部件版本（选设备）", R.color.brand_pale, R.color.brand,
                        v -> startActivity(Ui.top(this, ComponentActivity.class))) : null,
                null));
        screen.body.addView(g3);

        // ---------- ④ 账号与系统 ----------
        LinearLayout g4 = Ui.card(this);
        g4.addView(Ui.section(this, "④ 账号与系统"));
        g4.addView(tileRow(
                Ui.tile(this, "账户中心", R.color.brand_pale, R.color.brand,
                        v -> startActivity(Ui.top(this, RoleActivity.class))),
                Session.isSuper()
                        ? Ui.tile(this, "账号审批", R.color.brand_pale, R.color.brand,
                        v -> startActivity(Ui.top(this, UserManageActivity.class))) : null));
        if (Session.can(Schema.OP_EXPORT)) {
            g4.addView(tileRow(
                    Ui.tile(this, "导出 Excel", R.color.brand, R.color.surface, v -> exportExcel()),
                    Ui.tile(this, "导出 JSON 备份", R.color.warn_pale, R.color.warn,
                            v -> exportJson())));
        } else {
            g4.addView(Ui.text(this, "导出台账需要主管 / 总监权限。", 12, R.color.text_sub));
        }
        // 排障入口：连不上 / 传不上文件时，先点这里看是地址不通还是上传被拒。
        // V15.28：地址必须人手填、只当天有效，这里不再「自动重探」，而是请人回登录页重配。。
        // V15.28：地址必须人手填、只当天有效，这里不再「自动重探」，而是请人回登录页重配。。
        // V15.28：地址必须人手填、且只当天有效，所以这里不再「自动重探」，而是请人回登录页重配。
        g4.addView(tileRow(
                Ui.tile(this, "网络自检", R.color.brand_pale, R.color.brand,
                        v -> netSelfCheck(false)),
                Ui.tile(this, "改服务器地址", R.color.warn_pale, R.color.warn,
                        v -> startActivity(Ui.top(this, LoginActivity.class)))));
        g4.addView(tileRow(
                Ui.tile(this, "设后端地址", R.color.brand_pale, R.color.brand,
                        v -> setServerDialog()), null));
        screen.body.addView(g4);

        // 待办不在这里再放一遍：简洁首页底部已有「待办中心」，重复只是让人多滚一屏。

        screen.body.addView(Ui.button(this, "收起 · 回简洁首页",
                R.color.brand_pale, R.color.brand, v -> {
                    showMore = false;
                    screen.body.removeAllViews();
                    build();
                }));
    }

    /** 「需要你处理」里的一行：上面设备号，下面一句状态，整行可点。 */
    private LinearLayout itemRow(String title, String note, int noteColor, Runnable onClick) {
        LinearLayout row = new LinearLayout(this);
        row.setOrientation(LinearLayout.VERTICAL);
        row.setBackground(Ui.round(this, getResources().getColor(R.color.window_bg),
                8, R.color.line, 1));
        row.setPadding(Ui.dp(this, 12), Ui.dp(this, 10), Ui.dp(this, 12), Ui.dp(this, 10));
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        lp.bottomMargin = Ui.dp(this, 8);
        row.setLayoutParams(lp);
        row.addView(Ui.text(this, title, 14, R.color.text_main));
        row.addView(Ui.text(this, note, 12, noteColor));
        row.setOnClickListener(v -> onClick.run());
        return row;
    }

    /** 主管在首页直接指派「谁售后 / 谁交货」，不另开页面。 */
    private void assignDialog(String deviceId, String iot) {
        if (!Session.guard(this, Schema.OP_ASSIGN)) {
            Ui.toast(this, "当前角色不能指派任务，已记入审计");
            return;
        }
        // 从账号表（服务器同步下来的 app_user）里选人，不再写死、不再只显示自己
        List<Map<String, String>> users = Db.get(this).activeUsers();
        if (users.isEmpty()) {
            Ui.info(this, "没有可指派的账号",
                    "账号表里没有在职的非客户账号。\n"
                            + "请先在服务器（或用户管理）里加人，再回首页同步一次。");
            return;
        }
        String[] labels = new String[users.size()];
        String[] values = new String[users.size()];
        for (int i = 0; i < users.size(); i++) {
            values[i] = users.get(i).getOrDefault("name", "");
            labels[i] = values[i] + "（" + Schema.roleLabel(users.get(i).get("role")) + "）"
                    + " · " + users.get(i).getOrDefault("username", "");
        }
        Ui.select(this, "指派类型 · " + iot,
                new String[]{"交货负责人", "售后负责人"},
                new String[]{Schema.K_DELIVERY, Schema.K_AFTERSALES},
                (kind, kl) -> Ui.select(this, "指派给谁 · " + kl, labels, values,
                        (who, wl) -> CloudSync.requireOnline(this, "指派负责人", () -> {
                            Db.get(this).assignTask(deviceId, kind, who, "", "");
                            Ui.toast(this, "已指派 " + kl + "：" + who);
                            screen.body.removeAllViews();
                            build();
                        })));
    }

    /** 概览数字：4 列网格，2 行放 8 项；标签 11sp、数字 18sp，比原来两列省一半高度。 */
    private LinearLayout metrics(String[] kv) {
        LinearLayout outer = new LinearLayout(this);
        outer.setOrientation(LinearLayout.VERTICAL);
        for (int i = 0; i < kv.length; i += 8) {
            LinearLayout row = new LinearLayout(this);
            row.setOrientation(LinearLayout.HORIZONTAL);
            for (int j = i; j < Math.min(i + 8, kv.length); j += 2) {
                LinearLayout box = new LinearLayout(this);
                box.setOrientation(LinearLayout.VERTICAL);
                box.setLayoutParams(new LinearLayout.LayoutParams(
                        0, ViewGroup.LayoutParams.WRAP_CONTENT, 1));
                box.setPadding(Ui.dp(this, 6), Ui.dp(this, 3), Ui.dp(this, 6), Ui.dp(this, 3));
                box.addView(Ui.text(this, kv[j], 11, R.color.text_sub));
                box.addView(Ui.text(this, kv[j + 1] == null ? "0" : kv[j + 1],
                        18, R.color.text_main));
                row.addView(box);
            }
            outer.addView(row);
        }
        return outer;
    }

    /** 两列小按钮行；第二个传 null 时补一个透明占位，保证第一个不被拉成整行。 */
    private LinearLayout tileRow(android.view.View a, android.view.View b) {
        LinearLayout r = Ui.buttonRow(this);
        if (a != null) r.addView(a);
        if (b != null) {
            r.addView(b);
        } else {
            android.view.View sp = new android.view.View(this);
            sp.setLayoutParams(new LinearLayout.LayoutParams(0, 1, 1f));
            r.addView(sp);
        }
        return r;
    }

    private void exportExcel() {
        if (!Session.guard(this, Schema.OP_EXPORT)) {
            Ui.toast(this, "当前角色无导出权限，已记入审计流水");
            return;
        }
        try {
            Db db = Db.get(this);
            List<XlsxExporter.Sheet> sheets = new ArrayList<>();

            XlsxExporter.Sheet s1 = new XlsxExporter.Sheet("设备台账", new String[]{
                    "物联ID", "标头类型", "型号", "配件", "状态", "安装完成", "安装人",
                    "订单号", "客户", "使用部门", "销售人员", "调试人员", "验收时间", "验收人", "出货时间",
                    "接货人", "刷新次数", "固件版本",
                    "存放位置", "存量补录", "资料来源", "历史安装日期", "历史出货日期", "历史订单号",
                    "存量客户", "存量接货人", "补录人", "资料缺失说明",
                    "主板版本", "收卷版本", "放卷版本", "PLC版本", "HMI版本"});
            String[] k1 = {"iot_id", "type_name_snapshot", "type_model_snapshot",
                    "accessory_snapshot", "status", "installed_at", "installed_by",
                    "order_no_snapshot", "customer_snapshot", "using_dept_snapshot",
                    "sales_person_snapshot", "debug_person_snapshot", "accepted_at", "accepted_by",
                    "shipped_at", "receiver", "refresh_count", "fw_version", "location",
                    "is_legacy", "legacy_source", "legacy_install_date", "legacy_ship_date",
                    "legacy_order_no", "legacy_customer", "legacy_receiver",
                    "legacy_registered_by", "legacy_note",
                    "comp_mainboard", "comp_rewind", "comp_unwind", "comp_plc", "comp_hmi"};
            for (Map<String, String> r : db.exportDevices()) s1.add(r, k1);
            sheets.add(s1);

            XlsxExporter.Sheet s2 = new XlsxExporter.Sheet("订单台账", new String[]{
                    "订单号", "客户", "使用部门", "销售人员", "调试人员", "备注", "来源", "创建时间"});
            String[] k2 = {"order_no", "customer", "using_dept", "sales_person",
                    "debug_person", "note", "source", "created_at"};
            for (Map<String, String> r : db.exportTable("orders")) s2.add(r, k2);
            sheets.add(s2);

            // V5：不再有调试登记环节，这里导出主管验收记录
            XlsxExporter.Sheet s3 = new XlsxExporter.Sheet("主管验收", new String[]{
                    "物联ID", "结论", "验收说明", "核对项", "验收视频", "验收照片",
                    "验收人", "验收角色", "验收时间"});
            String[] k3 = {"iot_id", "result", "summary", "check_items", "video_file",
                    "photo_file", "accepted_by", "accepted_by_role", "accepted_at"};
            for (Map<String, String> r : db.rows("SELECT a.*, d.iot_id FROM acceptance a " +
                    "JOIN device d ON d.device_id=a.device_id ORDER BY a.accepted_at DESC")) {
                s3.add(r, k3);
            }
            sheets.add(s3);

            XlsxExporter.Sheet s4 = new XlsxExporter.Sheet("出货交接", new String[]{
                    "物联ID", "接货人", "联系电话", "货物照片", "出库单", "签字图片", "备注",
                    "出货时间", "经办人"});
            String[] k4 = {"iot_id", "receiver", "receiver_phone", "goods_file",
                    "outbound_file", "signature_file", "note", "received_at", "created_by"};
            for (Map<String, String> r : db.rows("SELECT s.*, d.iot_id, " +
                    "(SELECT file_name FROM handover_doc h WHERE h.doc_id=s.goods_photo_doc) AS goods_file, " +
                    "(SELECT file_name FROM handover_doc h WHERE h.doc_id=s.outbound_doc) AS outbound_file, " +
                    "(SELECT file_name FROM handover_doc h WHERE h.doc_id=s.signature_doc) AS signature_file " +
                    "FROM shipment s JOIN device d ON d.device_id=s.device_id " +
                    "ORDER BY s.received_at DESC")) {
                s4.add(r, k4);
            }
            sheets.add(s4);

            XlsxExporter.Sheet s5 = new XlsxExporter.Sheet("售后工单", new String[]{
                    "工单号", "物联ID", "订单号", "问题类型", "问题描述", "联系人", "电话",
                    "负责人", "状态", "报修时间", "关闭时间", "跟踪记录"});
            String[] k5 = {"ticket_no", "iot_id", "order_no_snapshot", "issue_type", "issue",
                    "contact", "contact_phone", "owner", "ticket_status", "opened_at",
                    "closed_at", "follow_up"};
            for (Map<String, String> r : db.rows("SELECT t.*, d.iot_id, t.status AS ticket_status " +
                    "FROM aftersales t JOIN device d ON d.device_id=t.device_id " +
                    "ORDER BY t.opened_at DESC")) s5.add(r, k5);
            sheets.add(s5);

            XlsxExporter.Sheet s6 = new XlsxExporter.Sheet("审计流水", new String[]{
                    "时间", "操作人", "角色", "动作", "对象", "对象ID", "备注"});
            String[] k6 = {"at", "staff_name", "role", "action", "entity", "entity_id", "remark"};
            for (Map<String, String> r : db.exportTable("audit_log")) s6.add(r, k6);
            sheets.add(s6);

            XlsxExporter.Sheet s7 = new XlsxExporter.Sheet("设备事件", new String[]{
                    "时间", "物联ID", "事件", "说明", "操作人", "角色"});
            String[] k7 = {"at", "iot_id", "title", "detail", "by_name", "role"};
            for (Map<String, String> r : db.rows("SELECT e.*, d.iot_id FROM device_event e " +
                    "JOIN device d ON d.device_id=e.device_id ORDER BY e.at DESC")) s7.add(r, k7);
            sheets.add(s7);

            XlsxExporter.Sheet s8 = new XlsxExporter.Sheet("物联ID历史", new String[]{
                    "物联ID", "所属设备", "是否当前", "说明", "登记时间"});
            String[] k8 = {"iot_id", "cur_iot", "is_current", "note", "created_at"};
            for (Map<String, String> r : db.rows("SELECT a.*, d.iot_id AS cur_iot " +
                    "FROM iot_id_alias a JOIN device d ON d.device_id=a.device_id " +
                    "ORDER BY a.created_at DESC")) s8.add(r, k8);
            sheets.add(s8);

            XlsxExporter.Sheet s9 = new XlsxExporter.Sheet("扫描记录", new String[]{
                    "扫码时间", "扫入编号", "查到方式", "结果", "查到的设备", "用途",
                    "操作人", "角色", "录入方式", "说明"});
            String[] k9 = {"at", "iot_id", "match_type", "result", "matched_iot_id",
                    "purpose", "operator_name", "role", "input_method", "note"};
            for (Map<String, String> r : db.exportTable("scan_log")) s9.add(r, k9);
            sheets.add(s9);

            XlsxExporter.Sheet s10 = new XlsxExporter.Sheet("核心部件版本", new String[]{
                    "物联ID", "存量设备", "部件类别", "型号", "硬件版本", "固件版本",
                    "程序版本", "所选软件版本", "版本来源", "版本选填人",
                    "序列号", "供应商", "状态", "来源", "安装时间",
                    "换下时间", "更换原因", "登记人", "登记时间"});
            String[] k10 = {"iot_id", "is_legacy", "category", "model", "hw_version",
                    "fw_version", "program_version", "version_no", "version_source",
                    "version_selected_by", "serial_no", "vendor", "status",
                    "source", "installed_at", "replaced_at", "replace_reason",
                    "recorded_by", "recorded_at"};
            for (Map<String, String> r : db.exportComponents()) s10.add(r, k10);
            sheets.add(s10);

            XlsxExporter.Sheet s11 = new XlsxExporter.Sheet("版本兼容规则", new String[]{
                    "主体部件", "主体型号", "被约束部件", "允许版本", "说明", "维护人", "创建时间"});
            String[] k11 = {"category", "model", "partner_category", "allowed_versions",
                    "note", "created_by", "created_at"};
            for (Map<String, String> r : db.exportTable("component_compat")) s11.add(r, k11);
            sheets.add(s11);

            XlsxExporter.Sheet s12 = new XlsxExporter.Sheet("软件版本库", new String[]{
                    "类别", "适用型号", "版本号", "版本类型", "状态", "发布日期",
                    "发布说明", "兼容说明", "版本包文件", "包大小(B)", "SHA-256",
                    "登记人", "登记角色", "登记时间", "最后修改人", "最后修改时间"});
            String[] k12 = {"category", "model", "version_no", "version_type", "status",
                    "release_date", "release_note", "compat_note", "package_name",
                    "package_size", "package_sha256", "created_by", "created_by_role",
                    "created_at", "updated_by", "updated_at"};
            for (Map<String, String> r : db.exportTable("software_version")) s12.add(r, k12);
            sheets.add(s12);

            // V5.0 标头型号：只导出参数字典 + 生成规则 + 已生成型号，不再铺 84 行清单
            XlsxExporter.Sheet s13 = new XlsxExporter.Sheet("标头型号参数字典", new String[]{
                    "参数项", "可选值", "编码", "说明", "备注"});
            for (String[] p : HeaderModels.paramRows()) {
                s13.add(new String[]{p[0], p[1], p[2], p[3], ""});
            }
            s13.add(new String[]{"标准组合数",
                    "2 系列 × 7 速度 × 2 方向 × 3 标签宽 × 1 种标准料盘 = "
                            + HeaderModels.combinationCount() + " 种",
                    "—", "型号由 5 项参数即时生成（含料盘外径），不预置清单",
                    "料盘外径三种：300MM 标准 84 组合；400 / 500MM 非标定制也可选，另生成型号"});
            s13.add(new String[]{"命名规则", "FB400-30R-08300", "—",
                    HeaderModels.RULE, HeaderModels.SOURCE});
            s13.add(new String[]{"特殊说明", "非标定制料盘外径", "—",
                    HeaderModels.NOTE, "价格不录入系统"});
            List<Map<String, String>> usedTypes = db.catalogTypes();
            StringBuilder used = new StringBuilder();
            for (Map<String, String> t : usedTypes) {
                if (used.length() > 0) used.append("、");
                used.append(t.getOrDefault("model", ""));
            }
            s13.add(new String[]{"已生成型号（按需入档）", usedTypes.size() + " 个",
                    used.toString(), "登记时按参数生成，设备台账另存型号快照",
                    "目录只保留用过的型号"});
            sheets.add(s13);

            // V5：主管指派「谁售后 / 谁交货」的留痕
            XlsxExporter.Sheet s14 = new XlsxExporter.Sheet("任务分配", new String[]{
                    "物联ID", "任务类别", "负责人", "指派人", "指派角色", "指派时间", "说明", "状态"});
            String[] k14 = {"iot_id", "kind", "assignee", "assigned_by", "assigned_by_role",
                    "assigned_at", "note", "status"};
            for (Map<String, String> r : db.rows("SELECT a.*, d.iot_id FROM assignment a " +
                    "JOIN device d ON d.device_id=a.device_id ORDER BY a.assigned_at DESC")) {
                s14.add(r, k14);
            }
            sheets.add(s14);

            // V7：复机申请与审批留痕
            XlsxExporter.Sheet s15 = new XlsxExporter.Sheet("复机审批", new String[]{
                    "物联ID", "申请人", "申请时间", "复机原因", "状态",
                    "审批人", "审批时间", "审批意见"});
            String[] k15 = {"device_iot", "requested_by", "requested_at", "reason",
                    "status", "reviewed_by", "reviewed_at", "review_note"};
            for (Map<String, String> r : db.rows(
                    "SELECT * FROM refresh_request ORDER BY requested_at DESC")) {
                r.put("status", Schema.refreshRequestLabel(r.get("status")));
                s15.add(r, k15);
            }
            sheets.add(s15);

            String path = XlsxExporter.export(this, sheets);
            db.log("data", "ALL", "EXPORT_XLSX", "", "", "导出 Excel（15 个 Sheet）：" + path);
            Ui.info(this, "导出完成",
                    "Excel 文件：" + path + "\n\n包含设备台账、订单、主管验收、出货交接、售后工单、"
                            + "审计流水、设备事件、物联ID历史、扫描记录、核心部件版本、版本兼容规则、"
                            + "软件版本库、标头型号参数字典、任务分配、复机审批"
                            + "共 15 个工作表。\n"
                            + "设备台账带「验收时间 / 验收人」；部件版本表带「所选软件版本 + 版本来源 + 选填人」。\n"
                            + "整机软件版本已取消；标头型号表只列参数字典与已生成型号。\n"
                            + "可在系统「下载 / HeaderRegistry」目录中找到，用 Excel 或 WPS 打开。");
        } catch (Exception e) {
            Ui.toast(this, "导出失败：" + e.getMessage());
        }
    }

    /**
     * 网络与上传自检：一句话告诉现场「到底是地址不通，还是上传被拒」。
     *
     * 1) 先 ping 一次当前后端（4s 超时），能拿到 http 码说明地址通；
     * 2) 再造一个 256KB 的临时文件真传一次 —— 走和附件完全相同的接口与报文；
     * 3) 把地址、耗时、http 码、后端 msg 一起列出来，附上三种常见原因的判断方法。
     */
    private void netSelfCheck(boolean redetect) {
        if (redetect) Api.forgetBase(this);
        final String base = Api.currentBase(this);
        Ui.toast(this, redetect ? "重新探测服务器…" : "正在自检…");
        new Thread(() -> {
            Api.Result ping = Api.ping(this);
            String pingLine = ping.netError
                    ? "连通性：连不上（" + ping.error + "）"
                    : "连通性：通 · http=" + ping.http + " · " + ping.ms + "ms";

            java.io.File tmp = new java.io.File(getCacheDir(), "netcheck.bin");
            String sizeText = "0B";
            try {
                byte[] buf = new byte[256 * 1024];
                new java.util.Random(7).nextBytes(buf);
                try (java.io.FileOutputStream fo = new java.io.FileOutputStream(tmp)) {
                    fo.write(buf);
                }
                sizeText = AttachmentHelper.sizeText(tmp.length());
            } catch (Exception ignored) {}

            Api.Result up = Api.upload(this, tmp, "application/octet-stream", "netcheck", "");
            String upLine;
            if (up.ok()) {
                upLine = "上传：" + sizeText + " 测试文件成功 · " + up.ms + "ms · fileId="
                        + (up.fileId.isEmpty() ? "（空）" : up.fileId);
            } else if (up.netError) {
                upLine = "上传：连不上（" + up.error + "）";
            } else {
                upLine = "上传：被拒 http=" + up.http + " code=" + up.code + " · " + up.msg;
            }

            String msg = "后端地址：" + base + "\n"
                    + pingLine + "\n" + upLine + "\n\n"
                    + "怎么判断：\n"
                    + "① 连通性就失败 → 手机没连到这台电脑的局域网，或者电脑 8080 被防火墙拦了；"
                    + "先确认手机与电脑同一个 WiFi，再把电脑 IP 加进 Api.CANDIDATES 重新打包。\n"
                    + "② 通但上传失败、地址是 cpolar.cn → 免费隧道传不了文件，必须走局域网地址。\n"
                    + "③ 上传返回 401 → 令牌过期，退出重新登录。\n"
                    + "④ 返回 400/500 且带后端 msg → 是后端存储目录或权限问题，把这段原文发给开发。";
            runOnUiThread(() -> Ui.info(this, "网络与上传自检", msg));
        }, "net-self-check").start();
    }

    /** 现场换网 / 换电脑：直接填电脑 IP，不用重新打包。 */
    private void setServerDialog() {
        Ui.form(this, "服务器地址 · 填电脑的局域网地址", new Ui.Field[]{
                Ui.Field.of("base", "后端地址",
                        "http://192.168.1.20:8080（手机与电脑要同一个 WiFi）",
                        Api.currentBase(this))},
                r -> {
                    String url = Api.normalize(r.getOrDefault("base", ""));
                    if (url.isEmpty()) {
                        Ui.toast(this, "地址不能为空");
                        return;
                    }
                    Api.setBase(this, url);
                    Ui.toast(this, "已切到 " + Api.currentBase(this));
                    netSelfCheck(false);
                });
    }

    private void exportJson() {
        if (!Session.guard(this, Schema.OP_EXPORT)) {
            Ui.toast(this, "当前角色无导出权限，已记入审计流水");
            return;
        }
        try {
            File dir = getExternalFilesDir(null);
            if (dir == null) dir = getFilesDir();
            File f = new File(dir, "header-backup-" + System.currentTimeMillis() + ".json");
            try (FileOutputStream out = new FileOutputStream(f)) {
                out.write(Db.get(this).exportAll().getBytes(StandardCharsets.UTF_8));
            }
            Ui.info(this, "备份完成", "文件：" + f.getAbsolutePath());
        } catch (Exception e) {
            Ui.toast(this, "导出失败：" + e.getMessage());
        }
    }
}
