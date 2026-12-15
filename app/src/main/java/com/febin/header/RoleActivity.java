package com.febin.header;

import android.app.Activity;
import android.content.Intent;
import android.os.Bundle;
import android.widget.LinearLayout;

import java.util.List;
import java.util.Map;

/** 账户中心：当前身份、四角色权限矩阵、切换账号、退出与账号审批入口。 */
public class RoleActivity extends Activity {

    private Ui.Screen screen;

    @Override protected void onCreate(Bundle b) {
        super.onCreate(b);
        screen = Ui.screen(this, "账户中心", "当前账号、切换角色、退出登录", true).crumb("首页 › 账号与系统 › 账户中心");
    }

    @Override protected void onResume() {
        super.onResume();
        screen.body.removeAllViews();
        build();
    }

    private void build() {
        LinearLayout cur = Ui.card(this);
        cur.addView(Ui.section(this, "当前登录"));
        cur.addView(Ui.text(this, Session.label(), 17, R.color.text_main));
        screen.body.addView(cur);

        LinearLayout grants = Ui.card(this);
        grants.addView(Ui.section(this, "权限矩阵"));
        grants.addView(Ui.text(this, "没列到的按钮就是不给你显示，不是「点了没反应」。",
                12, R.color.text_sub));
        Ui.kv(grants, this, "总监", "全部功能（登记 / 补录 / 绑单 / 部件 / 复机 / 验收 / 交接 / 指派 / 售后 + 目录 / 版本库 / 账号 / 审计 / 导出）");
        Ui.kv(grants, this, "主管", "验收（视频+照片）· 出货交接 · 指派 · 售后 · 订单台账 · 版本库");
        Ui.kv(grants, this, "技术员", "扫码登记 · 存量补录 · 绑订单 · 部件版本 · 复机申请");
        Ui.kv(grants, this, "公开账户", "扫码报修 · 我的工单");
        screen.body.addView(grants);

        LinearLayout row0 = Ui.buttonRow(this);
        row0.addView(Ui.button(this, "注册新账号", R.color.brand_pale, R.color.brand,
                v -> startActivity(Ui.top(this, RegisterActivity.class))));
        row0.addView(Ui.button(this, "退出登录", R.color.warn_pale, R.color.warn,
                v -> Ui.confirm(this, "退出登录", "确定退出当前账号？", () -> {
                    Session.logout(this);
                    startActivity(new Intent(this, LoginActivity.class)
                            .addFlags(Intent.FLAG_ACTIVITY_CLEAR_TOP | Intent.FLAG_ACTIVITY_NEW_TASK));
                    finish();
                })));
        screen.body.addView(row0);

        if (Session.isSuper()) {
            // 账号一切都由服务器管：这里只留「账号审批」，不再有本机演示账号的入口
            screen.body.addView(Ui.button(this, "账号审批（批准 / 角色 / 停用）",
                    R.color.brand, R.color.surface,
                    v -> startActivity(Ui.top(this, UserManageActivity.class))));
        }

        // 直接切角色等于绕过登录，只留给总监做演示；
        // 其他角色要换人请走「退出登录」，不然权限体系就形同虚设。
        if (!Session.isSuper()) {
            LinearLayout tip = Ui.card(this);
            tip.addView(Ui.text(this, "要换一个人使用？点上面的「退出登录」，用对方账号口令登录。",
                    12, R.color.text_sub));
            screen.body.addView(tip);
            return;
        }

        screen.body.addView(Ui.section(this, "快速切换账号（仅总监可见 · 换角色看效果用）"));
        List<Map<String, String>> users = Db.get(this).staff();
        for (Map<String, String> u : users) {
            LinearLayout c = Ui.card(this);
            c.addView(Ui.text(this, u.get("name") + "  ·  " + u.get("username"),
                    15, R.color.text_main));
            c.addView(Ui.text(this, Schema.roleLabel(u.get("role"))
                    + (Session.id().equals(u.get("staff_id")) ? "   · 当前使用中" : ""),
                    12, R.color.text_sub));
            final String id = u.get("staff_id"), name = u.get("name"), role = u.get("role");
            c.setOnClickListener(v -> Ui.confirm(this, "切换账号",
                    "切换为 " + name + "（" + Schema.roleLabel(role) + "）？",
                    () -> {
                        Session.switchTo(this, id, name, role);
                        Ui.toast(this, "已切换：" + Session.label());
                        startActivity(new Intent(this, MainActivity.class)
                                .addFlags(Intent.FLAG_ACTIVITY_CLEAR_TOP | Intent.FLAG_ACTIVITY_NEW_TASK));
                        finish();
                    }));
            screen.body.addView(c);
        }
    }
}
