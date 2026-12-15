package com.febin.header;

import android.app.Activity;
import android.content.Context;
import android.content.Intent;
import android.os.Bundle;
import android.text.InputType;
import android.view.ViewGroup;
import android.widget.CheckBox;
import android.widget.EditText;
import android.widget.LinearLayout;
import android.widget.TextView;

import org.json.JSONObject;

import java.util.LinkedHashMap;
import java.util.Map;

/**
 * 登录：账号 + 口令，交给服务器校验（POST /app/auth/login）。
 *
 * 【口径】
 * 账号、口令、台账、工单、订单全部以服务器为准，本机不再生成演示账号、不再本地比对口令。
 * 登录成功后只把「服务器认过的这个人」落一行到本机，用于审计流水与指派人下拉显示名字。
 *
 * 【断网怎么办】
 * 连不上服务器（断网 / 地址失效 / 隧道过期）一律登录未通过，不允许离线进入；
 * 登录成功后若再断网，只能查看本机缓存（离线只读），任何修改都会先校验在线状态。
 *
 * 【「保存密码」勾选框】
 * 勾上就把账号、口令存在应用私有目录的 SharedPreferences，下次打开自动填好；
 * 勾掉立刻删干净。这是现场 PDA 少打字用的便利，不是密钥管理。
 */
public class LoginActivity extends Activity {

    /** 登录按钮，校验期间改成"正在连服务器…"并禁用，防止连点 */
    private TextView loginBtn;
    private boolean busy = false;

    @Override protected void onCreate(Bundle b) {
        super.onCreate(b);
        Ui.Screen screen = Ui.screen(this, "FB Labeling Machines",
                "登录 · 服务器校验", false, R.drawable.logo);
        final Db db = Db.get(this);
        final Context app = getApplicationContext();

        // ---------- 账号 ----------
        LinearLayout box = Ui.card(this);
        box.addView(Ui.section(this, "账号登录"));
        box.addView(Ui.text(this,
                "账号与口令由服务器校验；台账、工单、订单登录后从服务器拉取。",
                12, R.color.text_sub));

        // ---------- 服务器地址（V15.10）----------
        // cpolar 免费隧道每天换域名，必须在登录前就能改，不然换完地址这台机器就再也登不上。
        box.addView(Ui.text(this, "服务器地址（必填 · 只当天有效）", 12, R.color.text_sub));
        String saved = Api.savedBase(this);
        final EditText baseField = Ui.input(this,
                "填今天的地址，如 https://xxxx.r77.cpolar.top 或 http://192.168.1.20:8080",
                saved, false);
        // 昨天填过的地址今天不再生效：明确告诉人"已经过期"，并把输入框留空等重填
        String stale = Api.staleBase(this);
        if (saved.isEmpty() && !stale.isEmpty()) {
            baseField.setText("");
            box.addView(Ui.text(this, "上次用的「" + stale + "」已过期（地址按天有效），请填今天的地址。",
                    11, R.color.warn));
        }
        baseField.setInputType(InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_VARIATION_URI);
        box.addView(baseField, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));
        box.addView(Ui.text(this,
                "地址按天有效：当天所有接口都用这里填的地址；隧道域名一换就回来改这里，不用重装。",
                11, R.color.text_sub));

        box.addView(Ui.text(this, "账号", 12, R.color.text_sub));
        final EditText user = Ui.input(this, "如 super / admin / tech",
                Session.savedAccount(this), false);
        box.addView(user, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));

        box.addView(Ui.text(this, "口令", 12, R.color.text_sub));
        final EditText pwd = Ui.input(this, "请输入口令", Session.savedPassword(this), false);
        pwd.setInputType(InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_VARIATION_PASSWORD);
        box.addView(pwd, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));

        // 「保存密码」勾选框：下次打开自动填好账号和口令
        final CheckBox remember = new CheckBox(this);
        remember.setText("保存密码（下次自动填好）");
        remember.setTextSize(13);
        remember.setTextColor(getResources().getColor(R.color.text_sub));
        remember.setChecked(Session.rememberCredential(this));
        remember.setPadding(0, dp(6), 0, 0);
        box.addView(remember);

        screen.body.addView(box);

        // ---------- 登录按钮 ----------
        loginBtn = Ui.button(this, "登录", R.color.brand, R.color.surface,
                v -> doLogin(db, user, pwd, remember, baseField));
        screen.body.addView(loginBtn);

        // ---------- 服务器状态 ----------
        LinearLayout srv = Ui.card(this);
        srv.addView(Ui.section(this, "服务器"));
        final TextView line = Ui.text(this, "正在检查服务器地址…", 12, R.color.text_sub);
        srv.addView(line);
        srv.addView(Ui.miniButton(this, "测试上面填的地址", R.color.brand_pale, R.color.brand,
                v -> testBase(baseField, line)));
        srv.addView(Ui.text(this,
                "手机要和服务器在同一网络，或后端已开公网隧道；连不上时只能看上次同步的缓存。"
                        + "cpolar 免费隧道每天换地址，失效了就回到这里改。",
                12, R.color.text_sub));
        screen.body.addView(srv);

        new Thread(() -> {
            // 只检查今天填过的地址；没填就直说，不做任何自动探测
            String addr = Api.savedBase(app);
            if (addr.isEmpty()) {
                String old = Api.staleBase(app);
                runOnUiThread(() -> line.setText(old.isEmpty()
                        ? "今天还没填服务器地址 · 填好点「测试上面填的地址」"
                        : "今天的地址还没填（上次 " + old + " 已过期）"));
                return;
            }
            final String a = addr;
            final boolean ok = Api.probeUrl(app, a);
            runOnUiThread(() -> line.setText((ok ? "已连上：" : "暂时连不上：") + a));
        }).start();

        // ---------- 角色说明 ----------
        LinearLayout tips = Ui.card(this);
        tips.addView(Ui.section(this, "四类角色 · 用服务器上的账号"));
        Ui.kv(tips, this, "总监", "super — 全部功能（现场作业 + 台账 · 导出 · 目录 · 审批 · 审计）");
        Ui.kv(tips, this, "主管", "admin — 验收 · 交接 · 售后 · 部件版本");
        Ui.kv(tips, this, "技术员", "tech — 登记 / 补录 · 选型 · 部件版本");
        Ui.kv(tips, this, "公开账户", "public — 扫码报修，只看自己的工单");
        tips.addView(Ui.text(this,
                "账号由服务器维护。本机不生成演示账号，也不再本地比对口令。",
                12, R.color.text_sub));
        screen.body.addView(tips);
    }

    /** 「测试上面填的地址」：只探测、不改当前生效地址，方便换隧道时先确认能不能通。 */
    private void testBase(final EditText baseField, final TextView out) {
        final String url = Api.normalize(baseField.getText().toString());
        if (url.isEmpty()) {
            Ui.toast(this, "先填服务器地址");
            return;
        }
        out.setText("正在测 " + url + " …");
        final Context app = getApplicationContext();
        new Thread(() -> {
            final boolean ok = Api.probeUrl(app, url);
            runOnUiThread(() -> out.setText(ok
                    ? "已连上：" + url
                    : "连不上：" + url + "\n检查手机网络、隧道是否还在（免费隧道每天换域名）、"
                    + "或电脑 8080 是否开着"));
        }, "probe-base").start();
    }

    private void setBusy(boolean on, String label) {        busy = on;
        if (loginBtn == null) return;
        loginBtn.setEnabled(!on);
        loginBtn.setText(on ? label : "登录");
    }

    /** 点登录：把账号口令发给服务器，服务器认了才放行。 */
    private void doLogin(final Db db, final EditText userField, final EditText pwdField,
                         final CheckBox remember, final EditText baseField) {
        if (busy) return;

        final String base = Api.normalize(baseField.getText().toString());
        // V15.28：地址必须人手填 —— 服务器地址每天失效，自动挑/兜底会让人以为"不填也能用"
        if (base.isEmpty()) {
            Ui.toast(this, "先填今天的服务器地址（按天有效，不能留空）");
            baseField.requestFocus();
            return;
        }
        final String account = Db.resolveAccount(userField.getText().toString());
        final String pwd = pwdField.getText().toString();

        if (account.isEmpty()) {
            Ui.toast(this, "请输入账号，如 super / admin / tech");
            userField.requestFocus();
            return;
        }
        if (pwd.isEmpty()) {
            Ui.toast(this, "请输入口令");
            pwdField.requestFocus();
            return;
        }

        // 立刻落盘并生效：本次请求直接打到这个地址，当天所有 API 都用它
        Api.setBase(this, base);
        baseField.setText(base);

        if (remember.isChecked()) Session.saveCredential(this, account, pwd);
        else Session.forgetCredential(this);

        setBusy(true, "正在连服务器…");
        final Context app = getApplicationContext();
        new Thread(() -> {
            Api.Result r = Api.login(app, account, pwd, Api.clientId());

            // 1) 服务器认了：落一行本地用户，再进首页
            if (r.ok()) {
                Map<String, String> u = readUser(r.raw, account, pwd);
                String localId = db.upsertLoginUser(u);
                if (localId != null && !localId.isEmpty()) u.put("user_id", localId);

                runOnUiThread(() -> {
                    setBusy(false, "登录");
                    Session.login(this, u);
                    Ui.toast(this, "欢迎，" + u.get("name"));
                    goMain();
                });
                CloudSync.pull(app);      // 令牌已在 Api.login 里存好，直接拉台账
                return;
            }

            // 2) 服务器明确拒绝（口令错 / 停用 / 待审批）：原样回显，不放行
            if (!r.netError) {
                runOnUiThread(() -> {
                    setBusy(false, "登录");
                    db.log("session", account, "LOGIN_FAILED", "", "", "服务器拒绝登录：" + r.msg);
                    Ui.toast(this, r.msg.isEmpty() ? "服务器拒绝登录" : r.msg);
                    if (r.code == 401) {
                        pwdField.setText("");
                        pwdField.requestFocus();
                    }
                });
                return;
            }

            // 3) 连不上：地址错 / 隧道过期 / 断网 —— 一律不放行（V15.29）
            // 以前这里允许「本机有缓存账号 + 口令对」就离线进首页，于是填错地址也能"登录成功"，
            // 让人以为服务器是通的，实际后面所有同步都在打一个不存在的地址。
            runOnUiThread(() -> {
                setBusy(false, "登录");
                db.log("session", account, "LOGIN_FAILED", "", "", "连不上服务器：" + r.error);
                Ui.info(this, "连不上服务器，登录未通过",
                        "地址：" + base + "\n错误：" + r.error
                                + "\n\n请确认：\n"
                                + "1) 这个地址是不是今天有效的（隧道每天换域名，过期就填新的）；\n"
                                + "2) 手机浏览器能不能打开 " + base + "/app/auth/ping；\n"
                                + "3) 电脑上的后端（8080）有没有起来。\n\n"
                                + "改好地址后重新点「登录」。");
            });
        }).start();
    }

    /** 从登录响应里取用户；取不到时按账号兜底，避免进主页后名字空白。 */
    private static Map<String, String> readUser(String raw, String account, String pwd) {
        Map<String, String> u = new LinkedHashMap<>();
        u.put("username", account);
        u.put("name", account);
        u.put("role", Schema.R_TECH);
        u.put("password_hash", Session.hash(pwd));
        try {
            JSONObject data = new JSONObject(raw).optJSONObject("data");
            JSONObject o = data == null ? null : data.optJSONObject("user");
            if (o != null) {
                u.put("user_id", o.optString("userId", ""));
                u.put("username", o.optString("username", account));
                u.put("name", o.optString("name", account));
                u.put("role", o.optString("role", Schema.R_TECH));
            }
        } catch (Exception ignored) {}
        return u;
    }

    /** dp 转像素：勾选框上边距用 */
    private int dp(int v) {
        return Math.round(v * getResources().getDisplayMetrics().density);
    }

    private void goMain() {
        startActivity(new Intent(this, MainActivity.class)
                .addFlags(Intent.FLAG_ACTIVITY_CLEAR_TOP | Intent.FLAG_ACTIVITY_NEW_TASK));
        finish();
    }
}
