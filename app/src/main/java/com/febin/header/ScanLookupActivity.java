package com.febin.header;

import android.app.Activity;
import android.content.Intent;
import android.os.Bundle;
import android.widget.LinearLayout;
import android.widget.TextView;

import java.util.List;
import java.util.Map;

/**
 * 扫码调档：扫任何形式的编号（当前物联ID / 历史别名 / 物理铭牌号 / 存量设备旧订单号）
 * 直接调出这台设备的完整档案摘要与全链路时间轴。未命中时给三个分流，绝不静默新建档案。
 */
public class ScanLookupActivity extends Activity {

    private static final int REQ_SCAN = 6101;
    private Ui.Screen screen;
    private String lastCode = "";
    private Map<String, String> current;
    private boolean directRegister = false;  // V5：技术员扫码未命中直接跳转录入

    @Override protected void onCreate(Bundle b) {
        super.onCreate(b);
        if (!Session.guard(this, Schema.OP_SCAN_LOOKUP)) {
            Ui.toast(this, "当前账号无权扫码调档，已记入审计流水");
            finish();
            return;
        }
        directRegister = getIntent().getBooleanExtra("direct_register", false);
        screen = Ui.screen(this, directRegister ? "扫码直接录入" : "扫码调档",
                directRegister ? "扫到没登记的码，直接带去建新档"
                        : "扫到就打开设备档案（旧码 / 订单号也能认）", true)
                .crumb(directRegister ? "首页 › 设备与扫码 › 直接录入" : "首页 › 扫码调档");
        String pre = getIntent().getStringExtra("iot_id");
        if (pre != null && !pre.trim().isEmpty()) {
            showByCode(pre.trim());
        } else {
            buildIntro();
        }
    }

    private void buildIntro() {
        screen.body.removeAllViews();
        LinearLayout c = Ui.card(this);
        c.addView(Ui.section(this, "扫描调出设备记录"));
        c.addView(Ui.text(this, "对准二维码 / 条码，或用扫码枪扫；查到就直接打开这台设备的档案。",
                13, R.color.text_sub));
        c.addView(Ui.button(this, "开始扫码", R.color.brand, R.color.surface,
                v -> launchScan()));
        screen.body.addView(c);

        LinearLayout tools = Ui.card(this);
        tools.addView(Ui.section(this, "相关台账"));
        tools.addView(Ui.button(this, "查看扫描记录", R.color.brand_pale, R.color.brand,
                v -> startActivity(Ui.top(this, ScanLogActivity.class))));
        screen.body.addView(tools);
    }

    private void launchScan() {
        startActivityForResult(Ui.top(this, ScanActivity.class)
                .putExtra(ScanActivity.EXTRA_PURPOSE, directRegister ? "REGISTER" : "LOOKUP"),
                REQ_SCAN);
    }

    @Override protected void onActivityResult(int req, int result, Intent data) {
        super.onActivityResult(req, result, data);
        if (req != REQ_SCAN || result != RESULT_OK || data == null) return;
        String code = data.getStringExtra(ScanActivity.EXTRA_IOT_ID);
        if (code != null && !code.trim().isEmpty()) showByCode(code.trim());
    }

    private void showByCode(String code) {
        lastCode = code;
        Db db = Db.get(this);
        current = db.lookup(code);

        // V15.19：查到就直接进设备档案 —— 原来还要先铺一屏摘要、再点「打开完整设备档案」，白点一次。
        // V15.20：这里必须用普通 startActivity 且不 finish：
        //  · Ui.top() 带 CLEAR_TOP，会把栈里的调档页一起清掉，返回就回不到调档页了；
        //  · 自己 finish 掉也一样。
        // 跳转前先把本页恢复成「开始扫码」的初始态，返回时看到的是一张干净的调档页。
        if (current != null) {
            buildIntro();
            startActivity(new Intent(this, DeviceDetailActivity.class)
                    .putExtra("device_id", current.get("device_id")));
            return;
        }

        screen.body.removeAllViews();
        LinearLayout scan = Ui.card(this);
        scan.addView(Ui.section(this, "本次扫码（已写入扫描记录）"));
        scan.addView(Ui.text(this, code, 17, R.color.text_main));
        scan.addView(Ui.text(this, "台账里还没查到这台机器", 12, R.color.text_sub));
        scan.addView(Ui.button(this, "继续扫下一台", R.color.brand_pale, R.color.brand,
                v -> launchScan()));
        screen.body.addView(scan);
        buildMiss(code);
    }

    private void buildMiss(String code) {
        // V5：技术员从「扫码直接录入」进来，未命中不再让人选三选一，直接带码跳登记页
        if (directRegister && Session.can(Schema.OP_DEVICE_CREATE)) {
            Ui.toast(this, "台账里还没有这台机器，直接跳去登记（编号已带入）");
            startActivity(Ui.top(this, DeviceRegisterActivity.class)
                    .putExtra("iot_id", code));
            finish();
            return;
        }
        LinearLayout c = Ui.card(this);
        c.addView(Ui.section(this, "未找到档案 · 请选择处理方式"));
        c.addView(Ui.text(this, "可能是：① 新设备未登记；② 存量设备；③ 刷新后换了新码。", 13, R.color.text_sub));
        if (Session.can(Schema.OP_DEVICE_CREATE)) {
            c.addView(Ui.button(this, "① 登记新设备", R.color.brand, R.color.surface,
                    v -> {
                        startActivity(Ui.top(this, DeviceRegisterActivity.class)
                                .putExtra("iot_id", code));
                        finish();
                    }));
        }
        if (Session.can(Schema.OP_LEGACY_CREATE)) {
            c.addView(Ui.button(this, "② 旧设备（上系统前已出货）补录",
                    R.color.warn_pale, R.color.warn, v -> {
                        startActivity(Ui.top(this, LegacyActivity.class)
                                .putExtra("iot_id", code));
                        finish();
                    }));
        }
        if (Session.can(Schema.OP_REFRESH)) {
            c.addView(Ui.button(this, "③ 这是刷新后的新码 · 关联原档案",
                    R.color.brand_pale, R.color.brand, v -> {
                        startActivity(Ui.top(this, RefreshActivity.class)
                                .putExtra("new_iot", code));
                        finish();
                    }));
        }
        if (!Session.can(Schema.OP_DEVICE_CREATE) && !Session.can(Schema.OP_LEGACY_CREATE)) {
            c.addView(Ui.text(this, "本角色只做查阅，登记请找技术员。", 13, R.color.text_sub));
        }
        screen.body.addView(c);
    }

}
