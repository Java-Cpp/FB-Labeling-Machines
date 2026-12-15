package com.febin.header;

import android.app.Activity;
import android.content.Intent;
import android.os.Bundle;
import android.text.InputType;
import android.view.ViewGroup;
import android.widget.EditText;
import android.widget.LinearLayout;
import android.widget.TextView;

import java.util.Map;

/** 用户注册：公开账户免审批直接可用，其余角色提交后等总监批准。 */
public class RegisterActivity extends Activity {

    private String role = Schema.R_PUBLIC;
    private TextView roleBtn;

    @Override protected void onCreate(Bundle b) {
        super.onCreate(b);
        Ui.Screen screen = Ui.screen(this, "注册账号", "公开账户扫码报修 · 其他角色需总监审批", true);
        final Db db = Db.get(this);

        LinearLayout box = Ui.card(this);
        EditText name = field(box, "姓名", "真实姓名", false);
        EditText user = field(box, "账号", "用于登录，字母或数字", false);
        EditText pwd = field(box, "口令", "至少 6 位", true);
        EditText pwd2 = field(box, "确认口令", "再输入一次", true);
        screen.body.addView(box);

        LinearLayout roleCard = Ui.card(this);
        roleCard.addView(Ui.section(this, "申请角色"));
        roleBtn = Ui.button(this, "公开账户（免审批）",
                R.color.brand_pale, R.color.brand, v -> Ui.select(this, "选择申请角色",
                new String[]{"公开账户（免审批，扫码报修）", "技术员（需审批）",
                        "管理员 / 主管（需审批）", "超级管理员 / 总监（需审批）"},
                new String[]{Schema.R_PUBLIC, Schema.R_TECH, Schema.R_ADMIN, Schema.R_SUPER},
                (val, label) -> {
                    role = val;
                    roleBtn.setText(label);
                }));
        roleCard.addView(roleBtn);
        screen.body.addView(roleCard);

        LinearLayout row = Ui.buttonRow(this);
        row.addView(Ui.button(this, "提交注册", R.color.brand, R.color.surface, v -> {
            String u = user.getText().toString().trim();
            String p = pwd.getText().toString().trim();
            if (u.isEmpty() || p.length() < 6) {
                Ui.toast(this, "账号不能为空，口令至少 6 位");
                return;
            }
            if (!p.equals(pwd2.getText().toString().trim())) {
                Ui.toast(this, "两次口令不一致");
                return;
            }
            CloudSync.requireOnline(this, "提交注册", () -> {
                String id = db.createUser(u, name.getText().toString().trim(),
                        Session.hash(p), role);
                if (id == null) {
                    Ui.toast(this, "账号已存在，请换一个账号");
                    return;
                }
                if (Schema.R_PUBLIC.equals(role)) {
                    Map<String, String> created = db.userByName(u);
                    Session.login(this, created);
                    Ui.info(this, "注册成功",
                            "公开账户已生效，现在进入扫码报修。");
                    startActivity(new Intent(this, MainActivity.class)
                            .addFlags(Intent.FLAG_ACTIVITY_CLEAR_TOP | Intent.FLAG_ACTIVITY_NEW_TASK));
                    finish();
                } else {
                    Ui.info(this, "已提交",
                            "账号「" + u + "」待总监审批。批准后才可登录。");
                    finish();
                }
            });
        }));
        screen.body.addView(row);
    }

    private EditText field(LinearLayout box, String label, String hint, boolean password) {
        box.addView(Ui.text(this, label, 12, R.color.text_sub));
        EditText e = Ui.input(this, hint, "", false);
        if (password) e.setInputType(InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_VARIATION_PASSWORD);
        box.addView(e, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));
        return e;
    }
}
