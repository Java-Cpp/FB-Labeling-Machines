package com.febin.header;

import android.app.Activity;
import android.os.Bundle;
import android.widget.LinearLayout;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;

/**
 * 总监专用（账号审批）：批准待审账号、调整角色、停用 / 启用。
 *
 * 【交互口径 V13.2】
 * 这一页的操作全部是「点一下 → 问一句 → 确定即生效」，不再走底部草稿条。
 * 用户管理不是台账填报，改一个人要先去底部点「提交」反而容易以为没生效；
 * 而且账号表以服务器为准，本地改完立刻 `sync/push` 上行，下一次 pull 才不会被覆盖回去。
 */
public class UserManageActivity extends Activity {

    private Ui.Screen screen;
    private LinearLayout listBox;

    @Override protected void onCreate(Bundle b) {
        super.onCreate(b);
        if (!Session.guard(this, Schema.OP_USER_MANAGE)) {
            Ui.toast(this, "只有总监能管理用户，已记入审计流水");
            finish();
            return;
        }
        screen = Ui.screen(this, "账号审批",
                Session.isSuper()
                        ? "批准新账号、调角色、停用、改名字与用户名（仅总监）"
                        : "批准新账号、调角色、停用，确认即生效", true)
                .crumb("首页 › 账号与系统 › 账号审批");
        listBox = new LinearLayout(this);
        listBox.setOrientation(LinearLayout.VERTICAL);
        screen.body.addView(listBox);
    }

    @Override protected void onResume() {
        super.onResume();
        // 老版本在这一页留过草稿：改成「确认即生效」后把这一页的待提交项清掉，
        // 免得上一次的「改角色 / 停用」还挂着，让人以为还要提交一次。
        Db.get(this).draftClear(Session.id(), Draft.PAGE_USERS);
        reload();
    }

    private void reload() {
        if (listBox == null) return;
        listBox.removeAllViews();
        Db db = Db.get(this);
        List<Map<String, String>> users = db.users();
        listBox.addView(Ui.text(this, "共 " + users.size() + " 个账号", 12, R.color.text_sub));

        for (Map<String, String> u : users) {
            final String uid = u.get("user_id");
            final String uname = u.getOrDefault("username", "");
            final String name = u.getOrDefault("name", uname);
            final String status = u.getOrDefault("status", "");
            final String role = u.getOrDefault("role", "");

            LinearLayout c = Ui.card(this);
            c.addView(Ui.text(this, name + "（" + uname + "）", 15, R.color.text_main));
            LinearLayout tags = new LinearLayout(this);
            tags.setOrientation(LinearLayout.HORIZONTAL);
            tags.addView(Ui.chip(this, Schema.roleLabel(role), R.color.brand_pale, R.color.brand));
            tags.addView(Ui.chip(this,
                    Schema.U_PENDING.equals(status) ? "待审批"
                            : Schema.U_ACTIVE.equals(status) ? "已启用" : "已停用",
                    Schema.U_PENDING.equals(status) ? R.color.warn_pale : R.color.brand_pale,
                    Schema.U_PENDING.equals(status) ? R.color.warn : R.color.text_sub));
            c.addView(tags);
            c.addView(Ui.text(this, "注册 " + Db.fmt(u.get("created_at")), 12, R.color.text_sub));
            c.addView(Ui.text(this, "点一下改状态 / 角色", 12, R.color.brand));
            c.setOnClickListener(v -> openActions(db, uid, name, uname, role, status));
            listBox.addView(c);
        }
    }

    /** 按当前状态只给能做的动作：待审批给「批准」，已启用给「停用」，已停用给「启用」。 */
    private void openActions(Db db, String uid, String name, String uname,
                             String role, String status) {
        boolean pending = Schema.U_PENDING.equals(status);
        boolean disabled = Schema.U_DISABLED.equals(status);

        List<String> labels = new ArrayList<>();
        List<String> values = new ArrayList<>();

        if (pending) {
            labels.add("批准（保持申请角色）");
            values.add("approve");
        } else {
            labels.add(disabled ? "启用账号" : "停用账号");
            values.add(disabled ? "enable" : "disable");
        }

        // V15.27：改显示名 / 改登录用户名只对总监开放（现场只有总监能改别人的账号信息）
        if (Session.isSuper()) {
            labels.add("改显示名（现在：" + name + "）");
            values.add("rename");
            labels.add("改登录用户名（现在：" + uname + "）");
            values.add("renameUser");
        }

        addRole(labels, values, "改为技术员", Schema.R_TECH, role);
        addRole(labels, values, "改为主管", Schema.R_ADMIN, role);
        addRole(labels, values, "改为总监", Schema.R_SUPER, role);
        addRole(labels, values, "改为公开账户（只能报修）", Schema.R_PUBLIC, role);

        Ui.select(this, "操作：" + name,
                labels.toArray(new String[0]), values.toArray(new String[0]),
                (val, label) -> {
                    if ("disable".equals(val)) {
                        Ui.confirm(this, "停用账号",
                                "确定停用「" + name + "」？\n\n"
                                        + "停用后这个账号不能登录，历史记录与审计都保留。\n"
                                        + "点「确定」立即生效，点「取消」不动。",
                                () -> CloudSync.requireOnline(this, "停用账号", () -> {
                                    boolean ok = db.setUserStatus(uid, Schema.U_DISABLED);
                                    Ui.toast(this, ok ? "已停用 " + name : "停用失败：本机没有这个账号");
                                    reload();
                                }));
                    } else if ("enable".equals(val)) {
                        Ui.confirm(this, "启用账号",
                                "确定重新启用「" + name + "」？\n\n"
                                        + "启用后可以正常登录，角色还是「" + Schema.roleLabel(role) + "」。\n"
                                        + "点「确定」立即生效，点「取消」不动。",
                                () -> CloudSync.requireOnline(this, "启用账号", () -> {
                                    boolean ok = db.setUserStatus(uid, Schema.U_ACTIVE);
                                    Ui.toast(this, ok ? "已启用 " + name : "启用失败：本机没有这个账号");
                                    reload();
                                }));
                    } else if ("rename".equals(val)) {
                        Ui.form(this, "改显示名", new Ui.Field[]{
                                Ui.Field.of("name", "显示名", "如 周总监", name)
                        }, r -> CloudSync.requireOnline(this, "修改显示名", () -> {
                            String err = db.renameUser(uid, r.get("name"));
                            Ui.toast(this, err == null ? "已改名：" + r.get("name") : err);
                            reload();
                        }));
                    } else if ("renameUser".equals(val)) {
                        Ui.form(this, "改登录用户名", new Ui.Field[]{
                                Ui.Field.of("u", "登录用户名", "3–20 位字母 / 数字", uname)
                        }, r -> {
                            final String nu = r.get("u") == null ? "" : r.get("u").trim();
                            Ui.confirm(this, "确认改登录用户名",
                                    "把「" + name + "」的登录名从「" + uname + "」改成「" + nu + "」？\n\n"
                                            + "改完这个账号要用新用户名登录；如果是你自己，请退出后重新登录。\n"
                                            + "点「确定」立即生效，点「取消」不动。",
                                    () -> CloudSync.requireOnline(this, "修改登录用户名", () -> {
                                        String err = db.renameUsername(uid, nu);
                                        Ui.toast(this, err == null ? "已改用户名：" + nu : err);
                                        reload();
                                    }));
                        });
                    } else {
                        final String newRole = "approve".equals(val) ? role : val;
                        Ui.confirm(this, pending ? "批准账号" : "改角色",
                                "确定把「" + name + "」" + (pending ? "批准为" : "改为")
                                        + "「" + Schema.roleLabel(newRole) + "」？\n\n"
                                        + (pending ? "批准后账号立即可登录。\n" : "")
                                        + "权限立即按新角色生效，历史审计不动。\n"
                                        + "点「确定」立即生效，点「取消」不动。",
                                () -> CloudSync.requireOnline(this, "审批账号 / 改角色", () -> {
                                    boolean ok = db.approveUser(uid, newRole);
                                    Ui.toast(this, ok
                                            ? (pending ? "已批准：" : "已改为：")
                                            + name + " · " + Schema.roleLabel(newRole)
                                            : "操作失败：本机没有这个账号");
                                    reload();
                                }));
                    }
                });
    }

    /** 当前已经是这个角色就别再列一遍，免得点了个「改成技术员」发现本来就是他。 */
    private static void addRole(List<String> labels, List<String> values,
                                String label, String role, String current) {
        if (role.equals(current)) return;
        labels.add(label);
        values.add(role);
    }
}
