package com.febin.header;

import android.app.Activity;
import android.app.AlertDialog;
import android.content.Intent;
import android.os.Bundle;
import android.view.View;
import android.view.ViewGroup;
import android.widget.EditText;
import android.widget.LinearLayout;
import android.widget.TextView;

import org.json.JSONArray;
import org.json.JSONObject;

import java.util.ArrayList;
import java.util.Iterator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * 流程 1：技术员扫码登记新设备。
 * V9：从 6 步压到 3 步 —— 扫码 → 选型号 → 核对登记；
 *     配件 / 位置 / 订单 / 部件版本全部收进最后一步的「补充信息（选填）」。
 */
public class DeviceRegisterActivity extends Activity {

    private static final int REQ_SCAN = 3001;
    private static final int REQ_MODEL_PHOTO = 3002;

    private static final String[] STEPS = {
            "扫一下机身码", "这台机器是什么型号？", "核对一下，就登记"
    };

    // 状态保存键：扫码 / 选型号会拉起相机和图片页，被系统回收后要能回到原来那一步
    private static final String K_INDEX = "wiz_index";
    private static final String K_IOT = "iot";
    private static final String K_TYPE_ID = "type_id";
    private static final String K_TYPE_LABEL = "type_label";
    private static final String K_TYPE_CODE = "type_code";
    private static final String K_ACC_IDS = "acc_ids";
    private static final String K_ACC_LABEL = "acc_label";
    private static final String K_HAS_ORDER = "has_order";
    private static final String K_LOC = "v_loc";
    private static final String K_ORDER = "v_order";
    private static final String K_COMP = "comp";
    private static final String K_PHOTO = "order_photo";

    private Ui.Screen screen;
    private Ui.Wizard wiz;
    private String iot = "";
    private String typeId = "", typeLabel = "", typeCode = "";
    private final List<String> accIds = new ArrayList<>();
    private String accLabel = "未选配件";
    private AttachmentHelper.Info orderPhoto;
    private TextView photoLabel;
    private EditText location, orderNo;
    private String vLoc = "", vOrder = "";
    private boolean hasOrder = false;
    private boolean autoScanned = false;
    // V5：业务上不存在「整机软件版本」；软件版本只挂在五大核心部件上
    private final Map<String, Map<String, String>> compDraft = new LinkedHashMap<>();

    @Override protected void onCreate(Bundle b) {
        super.onCreate(b);
        if (!Session.guard(this, Schema.OP_DEVICE_CREATE)) {
            Ui.toast(this, "当前角色不能扫码登记新设备，已记入审计流水");
            finish();
            return;
        }
        screen = Ui.screen(this, "登记新设备", "扫码 → 选型号 → 登记完成，七步走完", true).crumb("首页 › 设备与扫码 › 登记新设备");
        if (b != null) restore(b);
        String pre = getIntent().getStringExtra("iot_id");
        if (pre != null && !pre.trim().isEmpty()) iot = pre.trim();
        startWizard();
        // 第一次进来且还没码：直接把扫码页弹出来，少点一下
        if (b == null && iot.isEmpty()) {
            screen.body.postDelayed(() -> { if (!isFinishing() && !autoScanned) {
                autoScanned = true;
                launchScan();
            } }, 350);
        }
    }

    private void startWizard() {
        int at = wiz == null ? 0 : wiz.index;
        if (wiz == null) {
            wiz = new Ui.Wizard(this, screen, STEPS,
                    this::renderStep, this::allowNext, this::submit);
        }
        wiz.index = Math.max(0, Math.min(at, STEPS.length - 1));
        wiz.render();
    }

    private void launchScan() {
        startActivityForResult(Ui.top(this, ScanActivity.class)
                .putExtra(ScanActivity.EXTRA_PURPOSE, "REGISTER"), REQ_SCAN);
    }

    @Override protected void onActivityResult(int req, int result, Intent data) {
        super.onActivityResult(req, result, data);
        if (req == REQ_MODEL_PHOTO) {
            // 从型号图片页回来：刷新本步（型号缩略图 / 是否已上传）
            if (wiz != null) wiz.render();
            return;
        }
        if (req == REQ_SCAN) {
            if (result != RESULT_OK || data == null) {
                // 取消扫码：留在原步，不再从头开始
                if (wiz != null) wiz.render();
                return;
            }
            String s = data.getStringExtra(ScanActivity.EXTRA_IOT_ID);
            if (s != null && !s.trim().isEmpty()) handleScan(s.trim());
            else if (wiz != null) wiz.render();
            return;
        }
        AttachmentHelper.Info info = AttachmentHelper.archive(this, req, result, data);
        if (info != null) {
            orderPhoto = info;
            if (photoLabel != null) photoLabel.setText("订单照片已拍好：" + info.name);
            Ui.toast(this, "订单照片已归档");
            if (wiz != null) wiz.render();
        }
    }

    private void handleScan(String code) {
        Db db = Db.get(this);
        Map<String, String> exist = db.deviceByIotOrAlias(code);
        if (exist != null) {
            final String did = exist.get("device_id");
            new AlertDialog.Builder(this)
                    .setTitle("这台机器已经登记过了")
                    .setMessage("编号 " + code + " 属于设备档案 " + exist.get("iot_id")
                            + "。\n\n系统刷新换了新码也不用重新建档，直接回原档案补一条刷新记录。")
                    .setPositiveButton("查看原档案", (d, w) -> {
                        openDetail(did);
                        finish();
                    })
                    .setNeutralButton("这是刷新后的新码", (d, w) -> {
                        startActivity(Ui.top(this, RefreshActivity.class)
                                .putExtra("device_id", did));
                        finish();
                    })
                    .setNegativeButton("重新扫码", (d, w) -> launchScan())
                    .setOnCancelListener(d -> { if (wiz != null) wiz.render(); })
                    .show();
            return;
        }
        iot = code;
        if (wiz == null) startWizard();
        // 扫到码直接进「选型号」，不用再点下一步
        if (wiz.index == 0) wiz.index = 1;
        wiz.render();
        Ui.toast(this, "已扫码：" + code);
    }

    private boolean allowNext(int i) {
        // V15.15：进判断前先把输入框收一遍（位置 / 订单号都可能是内联输入的），
        // 免得像报修页那样读到进入这一步之前的旧值。
        cacheForm();
        if (i == 0 && iot.trim().isEmpty()) {
            Ui.toast(this, "先扫一下机身码（没有码可以手输）");
            launchScan();
            return false;
        }
        if (i == 1 && typeId.isEmpty()) {
            Ui.toast(this, "先点上面的大按钮选一个型号");
            return false;
        }
        if (i == 2 && hasOrder) {
            // 显式空值判断：分开提示，别让人对着「填了订单就要有订单号，并拍一张订单照片」猜是哪一项缺
            boolean noNumber = vOrder == null || vOrder.trim().isEmpty();
            boolean noPhoto = orderPhoto == null;
            if (noNumber && noPhoto) {
                Ui.toast(this, "这张订单还差两样：订单号、订单照片");
                return false;
            }
            if (noNumber) {
                Ui.toast(this, "订单号还没填，点「改订单」补上");
                return false;
            }
            if (noPhoto) {
                Ui.toast(this, "订单照片还没拍，点「拍一张订单照片」补上");
                return false;
            }
        }
        return true;
    }

    private void renderStep(LinearLayout box, Ui.Wizard w) {
        cacheForm();
        switch (w.index) {
            case 0: stepScan(box, w); break;
            case 1: stepModel(box, w); break;
            default: stepConfirm(box, w); break;
        }
    }

    /** 第 1 步：只干一件事 —— 把机身码拿到。 */
    private void stepScan(LinearLayout box, Ui.Wizard w) {
        if (iot.isEmpty()) {
            box.addView(Ui.text(this, "还没扫码", 17, R.color.warn));
            box.addView(Ui.text(this, "对准机身上的二维码 / 条码；扫不出来就手输编号。",
                    13, R.color.text_sub));
        } else {
            box.addView(Ui.text(this, "已扫码", 13, R.color.text_sub));
            TextView code = Ui.text(this, iot, 22, R.color.brand);
            code.setTypeface(null, android.graphics.Typeface.BOLD);
            box.addView(code);
        }
        box.addView(Ui.heroButton(this,
                iot.isEmpty() ? "扫码 / 手输机身码" : "重扫 · 换一个编号",
                "扫到什么会先显示出来，确认了才用", R.color.brand, R.color.surface,
                v -> launchScan()));
        w.skippable = false;
        w.nextLabel = "扫好了";
    }

    /** 第 2 步：选型号（5 项参数即时生成）。 */
    private void stepModel(LinearLayout box, Ui.Wizard w) {
        box.addView(Ui.text(this, "编号 " + iot, 13, R.color.text_sub));
        box.addView(Ui.text(this, typeLabel.isEmpty()
                ? "还没选型号" : "已选：" + typeLabel, 17, R.color.brand));
        // 选好型号后才显示这个型号对应的设备图片
        if (!typeCode.isEmpty()) {
            box.addView(Ui.modelPhotoBlock(this, typeCode, typeLabel, 170));
        }
        box.addView(Ui.heroButton(this, "选型号（5 项参数，点一下就选）",
                "系列 / 速度 / 方向 / 标签宽 / 料盘外径",
                R.color.brand, R.color.surface, v -> pickModelByParams()));
        w.skippable = false;
        w.nextLabel = "型号选好了";
    }

    /** 第 3 步：核对 + 提交；选填项全部收在这一屏，不占步骤。 */
    private void stepConfirm(LinearLayout box, Ui.Wizard w) {
        Ui.kv(box, this, "编号", iot);
        Ui.kv(box, this, "型号", typeLabel.isEmpty() ? "未选" : typeLabel);
        Ui.kv(box, this, "配件", accLabel);
        Ui.kv(box, this, "位置", vLoc.isEmpty() ? "未填" : vLoc);
        Ui.kv(box, this, "订单", hasOrder
                ? (vOrder.trim().isEmpty() ? "有订单（还没填单号）" : vOrder)
                : "无订单 · 待出货");
        Ui.kv(box, this, "固件 / 程序版本", compDraft.size() + "/5 类");

        box.addView(Ui.text(this, "下面都可以不填，以后在档案里补：", 12, R.color.text_sub));
        LinearLayout r1 = Ui.buttonRow(this);
        r1.addView(Ui.button(this, accIds.isEmpty() ? "补配件" : "改了配件",
                R.color.brand_pale, R.color.brand, v -> pickAccessories()));
        r1.addView(Ui.button(this, vLoc.isEmpty() ? "填位置" : "改位置",
                R.color.brand_pale, R.color.brand, v -> editPlace()));
        box.addView(r1);
        LinearLayout r2 = Ui.buttonRow(this);
        r2.addView(Ui.button(this, hasOrder ? "改订单" : "有订单要绑",
                R.color.brand_pale, R.color.brand, v -> pickOrder()));
        r2.addView(Ui.button(this, "固件 / 程序 " + compDraft.size() + "/5",
                R.color.brand_pale, R.color.brand, v -> pickComponents()));
        box.addView(r2);
        if (hasOrder) {
            box.addView(Ui.text(this, vOrder.trim().isEmpty()
                    ? "订单号还没填" : "订单号 " + vOrder, 12,
                    vOrder.trim().isEmpty() ? R.color.warn : R.color.text_sub));
            box.addView(Ui.button(this, orderPhoto == null ? "拍一张订单照片（必填）"
                            : "订单照片已拍好 · 可重拍",
                    orderPhoto == null ? R.color.warn_pale : R.color.brand_pale,
                    orderPhoto == null ? R.color.warn : R.color.brand,
                    v -> AttachmentHelper.takePhoto(this)));
            photoLabel = null;
        }
        box.addView(Ui.text(this, "点「完成」建档，之后主管验收、出货交接在档案里办。",
                12, R.color.text_sub));
        w.skippable = false;
    }

    @Override protected void onSaveInstanceState(Bundle o) {
        super.onSaveInstanceState(o);
        cacheForm();
        o.putInt(K_INDEX, wiz == null ? 0 : wiz.index);
        o.putString(K_IOT, iot);
        o.putString(K_TYPE_ID, typeId);
        o.putString(K_TYPE_LABEL, typeLabel);
        o.putString(K_TYPE_CODE, typeCode);
        o.putStringArrayList(K_ACC_IDS, new ArrayList<>(accIds));
        o.putString(K_ACC_LABEL, accLabel);
        o.putBoolean(K_HAS_ORDER, hasOrder);
        o.putString(K_LOC, vLoc);
        o.putString(K_ORDER, vOrder);
        o.putString(K_COMP, componentJson());
        if (orderPhoto != null) {
            o.putString(K_PHOTO, orderPhoto.name + "\u0001" + orderPhoto.path + "\u0001"
                    + orderPhoto.mime + "\u0001" + orderPhoto.size + "\u0001"
                    + orderPhoto.sha256);
        }
    }

    private void restore(Bundle o) {
        iot = nz(o.getString(K_IOT));
        typeId = nz(o.getString(K_TYPE_ID));
        typeLabel = nz(o.getString(K_TYPE_LABEL));
        typeCode = nz(o.getString(K_TYPE_CODE));
        accLabel = o.getString(K_ACC_LABEL) == null ? "未选配件" : o.getString(K_ACC_LABEL);
        hasOrder = o.getBoolean(K_HAS_ORDER, false);
        vLoc = nz(o.getString(K_LOC));
        vOrder = nz(o.getString(K_ORDER));
        ArrayList<String> ids = o.getStringArrayList(K_ACC_IDS);
        if (ids != null) accIds.addAll(ids);
        String comp = nz(o.getString(K_COMP));
        if (!comp.isEmpty()) {
            try {
                JSONArray arr = new JSONArray(comp);
                for (int i = 0; i < arr.length(); i++) {
                    JSONObject j = arr.optJSONObject(i);
                    if (j == null) continue;
                    Map<String, String> m = new LinkedHashMap<>();
                    Iterator<String> it = j.keys();
                    while (it.hasNext()) {
                        String k = it.next();
                        m.put(k, j.optString(k, ""));
                    }
                    String cat = m.get("category");
                    if (cat != null && !cat.isEmpty()) compDraft.put(cat, m);
                }
            } catch (Exception ignored) {}
        }
        String ph = nz(o.getString(K_PHOTO));
        if (!ph.isEmpty()) {
            String[] p = ph.split("\u0001", -1);
            AttachmentHelper.Info info = new AttachmentHelper.Info();
            info.name = p.length > 0 ? p[0] : "";
            info.path = p.length > 1 ? p[1] : "";
            info.mime = p.length > 2 ? p[2] : "";
            try { info.size = p.length > 3 ? Long.parseLong(p[3]) : 0; } catch (Exception ignored) {}
            info.sha256 = p.length > 4 ? p[4] : "";
            orderPhoto = info;
        }
    }

    private static String nz(String s) { return s == null ? "" : s; }

    private EditText addInput(LinearLayout box, String label, String hint, String value) {
        box.addView(Ui.text(this, label, 12, R.color.text_sub));
        EditText e = Ui.input(this, hint, value, false);
        box.addView(e, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));
        return e;
    }

    /** 每步切换前先把输入框内容存下来，避免重建界面时丢失。 */
    private void cacheForm() {
        if (location != null) vLoc = location.getText().toString();
        if (orderNo != null) vOrder = orderNo.getText().toString();
    }

    /** V9：位置改成弹窗里问一次，不占向导步骤。 */
    private void editPlace() {
        Ui.form(this, "机器放在哪儿（选填）", new Ui.Field[]{
                Ui.Field.of("location", "存放位置", "如 成品库 A 区", vLoc)
        }, r -> {
            vLoc = r.getOrDefault("location", "");
            if (wiz != null) wiz.render();
        });
    }

    /** V9：订单做成「先问有没有 → 有就填单号 + 拍照」，不占向导步骤。 */
    private void pickOrder() {
        new AlertDialog.Builder(this)
                .setTitle("这台机器有订单吗？")
                .setPositiveButton("有订单 · 现在绑", (d, w) -> {
                    hasOrder = true;
                    orderForm();
                })
                .setNegativeButton("没有 · 先放仓库", (d, w) -> {
                    hasOrder = false;
                    if (wiz != null) wiz.render();
                })
                .setNeutralButton("取消", null)
                .show();
    }

    private void orderForm() {
        Ui.form(this, "填订单号（下一步拍订单照片）", new Ui.Field[]{
                Ui.Field.of("no", "订单号", "如 SO-2026-0138", vOrder)
        }, r -> {
            vOrder = r.getOrDefault("no", "");
            if (wiz != null) wiz.render();
            if (!vOrder.trim().isEmpty()) {
                Ui.toast(this, "再拍一张订单照片就齐了");
                AttachmentHelper.takePhoto(this);
            }
        });
    }

    /** V9：五大部件版本收成一个弹窗列表，5 项点一下填一项。 */
    private void pickComponents() {
        final String[] cats = Schema.COMPONENT_CATEGORIES;
        String[] labels = new String[cats.length];
        final boolean[] checked = new boolean[cats.length];
        for (int i = 0; i < cats.length; i++) {
            labels[i] = Schema.componentLabel(cats[i])
                    + (compDraft.containsKey(cats[i])
                    ? "  ·  已记 " + compDraft.get(cats[i]).getOrDefault("model", "")
                    : "  ·  未记");
        }
        Ui.multiSelect(this, "固件 / 程序版本（点一行填一项 · 出货前 5 类必须补齐）", labels, checked, state -> {
            for (int i = 0; i < state.length; i++) {
                if (state[i]) editComponent(cats[i]);
            }
        });
    }

    /** V5.1：5 项受控参数（含料盘外径），值只能来自字典，选完即时拼出型号。 */
    static Ui.Field[] modelFields() {
        String[] sLabels = new String[HeaderModels.SERIES.length];
        String[] sValues = new String[HeaderModels.SERIES.length];
        for (int i = 0; i < HeaderModels.SERIES.length; i++) {
            sValues[i] = HeaderModels.SERIES[i][0];
            sLabels[i] = HeaderModels.SERIES[i][0] + " · " + HeaderModels.SERIES[i][1]
                    + "（" + HeaderModels.SERIES[i][2] + "）";
        }
        String[] spLabels = new String[HeaderModels.SPEEDS.length];
        String[] spValues = new String[HeaderModels.SPEEDS.length];
        for (int i = 0; i < HeaderModels.SPEEDS.length; i++) {
            spValues[i] = String.valueOf(HeaderModels.SPEEDS[i]);
            spLabels[i] = HeaderModels.SPEEDS[i] + " M/min";
        }
        String[] dLabels = new String[HeaderModels.DIRECTIONS.length];
        String[] dValues = new String[HeaderModels.DIRECTIONS.length];
        for (int i = 0; i < HeaderModels.DIRECTIONS.length; i++) {
            dValues[i] = HeaderModels.DIRECTIONS[i][0];
            dLabels[i] = HeaderModels.DIRECTIONS[i][0] + " · " + HeaderModels.DIRECTIONS[i][1];
        }
        String[] wLabels = new String[HeaderModels.WIDTHS.length];
        String[] wValues = new String[HeaderModels.WIDTHS.length];
        for (int i = 0; i < HeaderModels.WIDTHS.length; i++) {
            wValues[i] = HeaderModels.WIDTHS[i][0];
            wLabels[i] = "标签宽 " + HeaderModels.WIDTHS[i][1]
                    + "（编码 " + HeaderModels.WIDTHS[i][0] + "）";
        }
        String[] rLabels = new String[HeaderModels.REELS.length];
        String[] rValues = new String[HeaderModels.REELS.length];
        for (int i = 0; i < HeaderModels.REELS.length; i++) {
            rValues[i] = HeaderModels.REELS[i][0];
            rLabels[i] = HeaderModels.REELS[i][1];
        }
        return new Ui.Field[]{
                Ui.Field.pick("series", "① 系列", sLabels, sValues, sValues[0]),
                Ui.Field.pick("speed", "② 出标速度", spLabels, spValues, spValues[0]),
                Ui.Field.pick("dir", "③ 出标方向", dLabels, dValues, dValues[0]),
                Ui.Field.pick("width", "④ 标签宽度", wLabels, wValues, wValues[0]),
                Ui.Field.pick("reel", "⑤ 料盘外径", rLabels, rValues, rValues[0])
        };
    }

    /** 参数预览文案：型号 + 名称 + 技术参数；400 / 500 非标定制会额外提示写备注。 */
    static String modelPreview(Map<String, String> r) {
        String[] d = HeaderModels.describe(r);
        if (d == null) return "参数还没选全，请逐项点上面的大按钮";
        return "型号  " + d[0] + "\n" + d[1] + "\n" + d[2]
                + (HeaderModels.isNonstandardReel(r.get("reel"))
                    ? "\n⚠ 非标定制：请把外径与特殊配置写进订单 / 设备备注" : "");
    }

    /** 技术员按参数生成型号；生成结果按需入档一次，设备档案仍保存型号快照。 */
    private void pickModelByParams() {
        Ui.paramForm(this, "点 5 个大按钮选参数 · 共 "
                        + HeaderModels.combinationCount() + " 种组合",
                modelFields(), DeviceRegisterActivity::modelPreview,
                r -> CloudSync.requireOnline(this, "生成并登记型号", () -> {
                    String[] d = HeaderModels.describe(r);
                    if (d == null) {
                        Ui.toast(this, "参数没选全，未生成型号");
                        return;
                    }
                    String tid = Db.get(this).ensureHeaderModel(d[0], d[1], d[2]);
                    cacheForm();
                    typeId = tid == null ? "" : tid;
                    typeLabel = d[0] + "  " + d[1];
                    typeCode = d[0];
                    if (wiz != null && wiz.index == 1) wiz.index = 2;
                    wiz.refresh();
                    Ui.toast(this, HeaderModels.isNonstandardReel(r.get("reel"))
                            ? "已生成非标定制型号 " + d[0] + "，记得把外径写进备注"
                            : "已生成型号 " + d[0]);
                    // V8：选型成功后跳转到这个型号对应的设备图片（还没上传过就在这里补传）
                    openModelPhoto(d[0], d[1], true);
                }));
    }

    private void openModelPhoto(String code, String name, boolean uploadNow) {
        startActivityForResult(Ui.top(this, ModelPhotoActivity.class)
                .putExtra("model_code", code)
                .putExtra("model_name", name)
                .putExtra("upload", uploadNow), REQ_MODEL_PHOTO);
    }

    private void pickAccessories() {
        final List<Map<String, String>> accs = Db.get(this).accessories();
        if (accs.isEmpty()) {
            Ui.toast(this, "配件目录是空的，可以直接跳过");
            return;
        }
        String[] labels = new String[accs.size()];
        boolean[] checked = new boolean[accs.size()];
        for (int i = 0; i < accs.size(); i++) {
            labels[i] = accs.get(i).get("name") + "  " + accs.get(i).get("model");
            checked[i] = accIds.contains(accs.get(i).get("acc_id"));
        }
        final String[] ids = new String[accs.size()];
        for (int i = 0; i < accs.size(); i++) ids[i] = accs.get(i).get("acc_id");
        Ui.multiSelect(this, "勾选随机器发出的配件", labels, checked, state -> {
            cacheForm();
            accIds.clear();
            StringBuilder sb = new StringBuilder();
            for (int i = 0; i < state.length; i++) {
                if (!state[i]) continue;
                accIds.add(ids[i]);
                if (sb.length() > 0) sb.append("、");
                sb.append(accs.get(i).get("name"));
            }
            accLabel = sb.length() == 0 ? "未选配件" : "已选 " + accIds.size() + " 项：" + sb;
            if (wiz != null) wiz.render();
        });
    }

    /** V10：部件版本就是固件 + 程序，两项填完即算补齐（出货前必须 5 类全齐）。 */
    private void editComponent(String cat) {
        final Db db = Db.get(this);
        Map<String, String> old = compDraft.get(cat);
        Ui.form(this, Schema.componentLabel(cat) + " · 固件 / 程序版本",
                new Ui.Field[]{
                        Ui.Field.of("fw", "固件版本", "如 V1.4.2",
                                old == null ? "" : old.get("fw_version")),
                        Ui.Field.of("prog", "程序版本", "如 P2.0.1",
                                old == null ? "" : old.get("program_version"))
                }, r -> {
                    cacheForm();
                    String fw = r.getOrDefault("fw", "").trim();
                    String prog = r.getOrDefault("prog", "").trim();
                    if (fw.isEmpty() && prog.isEmpty()) {
                        compDraft.remove(cat);
                    } else {
                        Map<String, String> m = new LinkedHashMap<>();
                        m.put("category", cat);
                        m.put("model", Schema.componentLabel(cat));
                        m.put("hw_version", "");
                        m.put("serial_no", "");
                        m.put("version_id", "");
                        m.put("version_no", "");
                        m.put("fw_version", fw);
                        m.put("program_version", prog);
                        compDraft.put(cat, m);
                    }
                    if (wiz != null) wiz.render();
                });
    }

    /** 一键只带型号，软件版本必须逐项从版本库选填。 */
    private void quickFillComponents() {
        Db db = Db.get(this);
        int n = 0;
        for (String cat : Schema.COMPONENT_CATEGORIES) {
            if (compDraft.containsKey(cat)) continue;
            List<Map<String, String>> list = db.componentCatalog(cat);
            if (list.isEmpty()) continue;
            Map<String, String> m = list.get(0);
            Map<String, String> item = new LinkedHashMap<>();
            item.put("category", cat);
            item.put("model", m.getOrDefault("model", ""));
            item.put("hw_version", "");
            item.put("serial_no", "");
            item.put("version_id", "");
            item.put("version_no", "");
            item.put("fw_version", "");
            item.put("program_version", "");
            compDraft.put(cat, item);
            n++;
        }
        cacheForm();
        Ui.toast(this, n == 0 ? "型号库为空或已填齐"
                : "已带入 " + n + " 项型号，软件版本请从版本库选填");
        if (wiz != null) wiz.render();
    }

    private String componentJson() {
        JSONArray arr = new JSONArray();
        for (Map<String, String> m : compDraft.values()) {
            JSONObject o = new JSONObject();
            try {
                for (Map.Entry<String, String> e : m.entrySet()) o.put(e.getKey(), e.getValue());
                arr.put(o);
            } catch (Exception ignored) {}
        }
        return arr.toString();
    }

    private void submit() {
        cacheForm();
        if (iot.trim().isEmpty()) {
            Ui.toast(this, "还没扫码，已打开扫码页；扫完回来接着提交");
            launchScan();
            return;
        }
        if (typeId.isEmpty()) { Ui.toast(this, "请先选型号"); return; }
        String no = hasOrder ? vOrder.trim() : "";
        if (hasOrder && no.isEmpty()) { Ui.toast(this, "有订单就要填订单号"); return; }
        if (!no.isEmpty() && orderPhoto == null) {
            Ui.toast(this, "绑定订单必须拍照上传订单照片");
            return;
        }
        // V15.30：离线只读 —— 登记属于修改，必须先在线
        CloudSync.requireOnline(this, "登记设备", this::doSubmit);
    }

    private void doSubmit() {
        Db db = Db.get(this);
        String no = hasOrder ? vOrder.trim() : "";
        String id = db.registerDeviceV2(iot, iot, typeId,
                db.buildAccessorySnapshot(accIds), "", vLoc, componentJson(), "");
        if (id == null) {
            Ui.toast(this, "登记失败：这个编号可能已经被占用");
            return;
        }
        if (!no.isEmpty()) {
            String photoDoc = db.addDoc(id, Schema.D_ORDER_PHOTO, orderPhoto.name,
                    orderPhoto.path, orderPhoto.mime, orderPhoto.size,
                    orderPhoto.sha256, "技术员登记时拍照上传的订单 " + no);
            String bid = db.bindOrderWithPhoto(id, no, photoDoc);
            Ui.toast(this, bid == null ? "订单绑定失败，设备已建档，可在档案里补绑"
                    : "已绑定订单 " + no);
        } else {
            db.markWaiting(id, vLoc);
            Ui.toast(this, "已建档，暂放仓库等配单");
        }
        openDetail(id);
        finish();
    }

    private void openDetail(String deviceId) {
        startActivity(Ui.top(this, DeviceDetailActivity.class)
                .putExtra("device_id", deviceId));
    }

    /** 相机 / 存储运行时授权结果：统一交给 AttachmentHelper 处理。 */
    @Override public void onRequestPermissionsResult(int req, String[] perms, int[] grants) {
        super.onRequestPermissionsResult(req, perms, grants);
        AttachmentHelper.onPermissionResult(this, req, perms, grants);
    }
}
