package com.febin.header;

import android.app.Activity;
import android.content.Intent;
import android.os.Bundle;
import android.view.View;
import android.view.ViewGroup;
import android.widget.EditText;
import android.widget.LinearLayout;
import android.widget.TextView;

import java.io.File;
import java.util.Map;

/**
 * 出货交接：V10 压成单屏 —— 拍两样 + 签名都在一屏，材料齐了点一个大按钮就完成。
 * 仍然保留硬门禁：主管验收通过 + 五大部件固件 / 程序版本补齐，才能出货。
 */
public class HandoverActivity extends Activity {

    private Ui.Screen screen;
    private String deviceId = "";
    private String pendingSlot = "";
    private AttachmentHelper.Info goods, outbound;
    private EditText receiver, phone, note;
    private String vReceiver = "", vPhone = "", vNote = "";
    private boolean receiverAuto = false;
    private SignatureView signature;
    private TextView sigState;
    private String sigPath = "";

    @Override protected void onCreate(Bundle b) {
        super.onCreate(b);
        if (!Session.guard(this, Schema.OP_HANDOVER)) {
            Ui.toast(this, "出货交接需主管权限，已记入审计流水");
            finish();
            return;
        }
        screen = Ui.screen(this, "出货交接",
                "拍货物照片 + 出库单 + 签名，三样齐了才能发货", true)
                .crumb("首页 › 设备台账 › 出货交接");
        deviceId = getIntent().getStringExtra("device_id");
        if (deviceId == null) deviceId = "";
        if (!deviceId.isEmpty() && !Db.get(this).isAccepted(deviceId)) {
            Ui.info(this, "还不能直接交接",
                    "主管要先在设备档案里验收通过（并上传验收视频 / 照片），通过后才能办出货交接。");
            finish();
            return;
        }
        // 自动带入：本设备历史交接 → 存量补录历史接货人 → 最近一次交接的接货人
        vReceiver = Db.get(this).suggestReceiver(deviceId);
        receiverAuto = !vReceiver.isEmpty();
        render();
    }

    /**
     * 一屏办完交接（V13.5 版式）。
     *
     * 改之前：三个 section 直接铺在 body 上，每段都是「两列大按钮 + 一行状态」，
     * 签名板 190dp 下面还跟着一个整行按钮，最后「完成交接」被挤到屏幕外——
     * 现场必须滚到底才能提交，还容易漏拍。现在：
     * · 材料两张照片各一行（左边状态 + 右边「拍照 / 相册」小按钮），不再占两个大按钮行；
     * · 姓名与电话并排，备注折叠（默认收起）；
     * · 签名板带圆角边框，标题行右侧直接给「清除重签」；
     * · 「完成交接」固定在底部，上面一行实时写还缺哪几样，滚到哪都能点。
     */
    /**
     * 一屏办完交接（V13.5 版式）。
     *
     * 改之前：三个 section 直接铺在 body 上，每段都是「两列大按钮 + 一行状态」，
     * 签名板 190dp 下面还跟着一个整行按钮，最后「完成交接」被挤到屏幕外——
     * 现场必须滚到底才能提交，还容易漏拍。现在：
     * · 材料两张照片各一行（左边状态 + 右边「拍照 / 相册」小按钮），不再占两个大按钮行；
     * · 姓名与电话并排，备注折叠（默认收起）；
     * · 签名板带圆角边框，标题行右侧直接给「清除重签」；
     * · 「完成交接」固定在底部，上面一行实时写还缺哪几样，滚到哪都能点。
     */
    private void render() {
        screen.body.removeAllViews();
        Map<String, String> d = Db.get(this).device(deviceId);
        screen.body.addView(Ui.text(this, d == null ? "尚未指定设备"
                : d.get("iot_id") + " · " + d.getOrDefault("type_model_snapshot", "")
                + " · " + Schema.statusLabel(d.get("status")), 12, R.color.text_sub));

        // ---------- ① 材料：一物一行，拍好马上回显 ----------
        LinearLayout mat = Ui.card(this);
        mat.addView(Ui.section(this, "① 材料 · 缺一不可"));
        mat.addView(slotRow("货物照片", goods, "goods"));
        mat.addView(slotRow("出库单", outbound, "outbound"));
        mat.addView(Ui.text(this, "拍照会自动压缩存档；已拍好的点名字可以直接预览。",
                11, R.color.text_sub));
        tight(mat);
        screen.body.addView(mat);

        // ---------- ② 接货人 ----------
        LinearLayout recv = Ui.card(this);
        recv.addView(Ui.section(this, "② 接货人"));
        recv.addView(Ui.text(this, receiverAuto
                ? "姓名已从上次交接带入，要改直接改。" : "填一下接货人姓名，姓名会印在交接记录上。",
                11, R.color.text_sub));
        LinearLayout two = new LinearLayout(this);
        two.setOrientation(LinearLayout.HORIZONTAL);
        two.setPadding(0, Ui.dp(this, 6), 0, 0);
        receiver = addInputCol(two, "接货人姓名", "如 陈师傅", vReceiver);
        phone = addInputCol(two, "联系电话（选填）", "手机号", vPhone);
        recv.addView(two);
        Ui.fold(this, recv, "交接备注（选填）· 随货附件清单等", false,
                body -> note = addInputCol(body, "备注", "如 随机说明书 2 份", vNote));
        tight(recv);
        screen.body.addView(recv);

        // ---------- ③ 签名：标题行 + 右侧清除，画板带边框 ----------
        LinearLayout sig = Ui.card(this);
        LinearLayout sigHead = new LinearLayout(this);
        sigHead.setOrientation(LinearLayout.HORIZONTAL);
        sigHead.setGravity(android.view.Gravity.CENTER_VERTICAL);
        TextView sigTitle = Ui.section(this, "③ 接货人签名");
        sigTitle.setLayoutParams(new LinearLayout.LayoutParams(
                0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
        sigHead.addView(sigTitle);
        sigHead.addView(Ui.miniButton(this, "清除重签", R.color.warn_pale, R.color.warn, v -> {
            if (signature != null) signature.clear();
            sigPath = "";
            render();
        }));
        sig.addView(sigHead);

        LinearLayout sigBox = new LinearLayout(this);
        sigBox.setBackground(Ui.round(this, Ui.color(this, R.color.surface),
                10, R.color.line, 1));
        sigBox.setPadding(Ui.dp(this, 1), Ui.dp(this, 1), Ui.dp(this, 1), Ui.dp(this, 1));
        LinearLayout.LayoutParams sbp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, Ui.dp(this, 138));
        sigBox.setLayoutParams(sbp);
        signature = new SignatureView(this);
        signature.setLayoutParams(new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));
        // 签完立刻更新底部「还缺什么」（不重建页面，否则笔画会被清掉）
        signature.setOnTouchListener((v, e) -> {
            if (e.getAction() == android.view.MotionEvent.ACTION_UP) refreshFooter();
            return false;
        });
        sigBox.addView(signature);
        sig.addView(sigBox);
        sigState = Ui.text(this, "", 11, R.color.warn);
        sigState.setPadding(0, Ui.dp(this, 6), 0, 0);
        sig.addView(sigState);
        tight(sig);
        screen.body.addView(sig);

        renderFooter();
    }

    /** 卡片间距从 12dp 收到 8dp：三张卡省 12dp，正好让整页落在一屏内。 */
    private void tight(LinearLayout card) {
        LinearLayout.LayoutParams lp = (LinearLayout.LayoutParams) card.getLayoutParams();
        lp.bottomMargin = Ui.dp(this, 8);
        card.setLayoutParams(lp);
    }

    /** 材料行：左边名称 + 状态（点名字可预览），右边「拍照 / 相册」两个小按钮。 */
    private LinearLayout slotRow(String label, final AttachmentHelper.Info info, final String slot) {
        LinearLayout row = new LinearLayout(this);
        row.setOrientation(LinearLayout.HORIZONTAL);
        row.setGravity(android.view.Gravity.CENTER_VERTICAL);
        row.setPadding(0, Ui.dp(this, 6), 0, Ui.dp(this, 6));

        LinearLayout col = new LinearLayout(this);
        col.setOrientation(LinearLayout.VERTICAL);
        col.setLayoutParams(new LinearLayout.LayoutParams(
                0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
        col.addView(Ui.text(this, label, 13, R.color.text_main));
        TextView st = Ui.text(this, info == null ? "还没拍" : "已拍好 · " + info.name, 11,
                info == null ? R.color.warn : R.color.brand);
        st.setMaxLines(1);
        st.setEllipsize(android.text.TextUtils.TruncateAt.MIDDLE);
        col.addView(st);
        if (info != null) {
            col.setOnClickListener(v -> RemoteFiles.openLocal(this,
                    new File(info.path), info.name, info.mime));
        }
        row.addView(col);

        row.addView(Ui.miniButton(this, info == null ? "拍照" : "重拍",
                R.color.brand, R.color.surface, v -> {
                    pendingSlot = slot;
                    AttachmentHelper.takePhoto(this);
                }));
        row.addView(Ui.miniButton(this, "相册", 0, 0, v -> {
            pendingSlot = slot;
            AttachmentHelper.pickFile(this, "image/*", AttachmentHelper.REQ_FILE);
        }));
        return row;
    }

    /**
     * 「标签 + 输入框」列。
     *
     * 横向父容器（姓名 / 电话并排）：宽度 0 + 权重 1，各占一半；
     * 竖向父容器（折叠区里的备注）：必须用 MATCH_PARENT —— 竖向布局里
     * 「宽度 0 + 权重 1」会把宽度算成 0，输入框直接看不见也点不到。
     */
    private EditText addInputCol(LinearLayout parent, String label, String hint, String value) {
        LinearLayout col = new LinearLayout(this);
        col.setOrientation(LinearLayout.VERTICAL);
        LinearLayout.LayoutParams cp;
        if (parent.getOrientation() == LinearLayout.HORIZONTAL) {
            cp = new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f);
            cp.rightMargin = Ui.dp(this, 8);
        } else {
            cp = new LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
            cp.topMargin = Ui.dp(this, 4);
        }
        col.setLayoutParams(cp);
        col.addView(Ui.text(this, label, 11, R.color.text_sub));
        EditText e = Ui.input(this, hint, value, false);
        col.addView(e);
        parent.addView(col);
        return e;
    }

    /** 底部固定条：左边「还缺什么」，右边「完成交接」，滚到哪都能点。 */
    private void renderFooter() {
        LinearLayout bar = screen.footer;
        if (bar == null) return;
        bar.removeAllViews();
        bar.setVisibility(View.VISIBLE);
        bar.addView(Ui.line(this));

        LinearLayout row = new LinearLayout(this);
        row.setOrientation(LinearLayout.HORIZONTAL);
        row.setGravity(android.view.Gravity.CENTER_VERTICAL);
        row.setPadding(Ui.dp(this, 12), Ui.dp(this, 8), Ui.dp(this, 12), Ui.dp(this, 8));

        TextView hint = Ui.text(this, "", 11, R.color.warn);
        hint.setId(android.R.id.text1);
        hint.setMaxLines(2);
        hint.setLayoutParams(new LinearLayout.LayoutParams(
                0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
        row.addView(hint);

        TextView go = Ui.button(this, "完成交接", R.color.brand, R.color.surface, v -> submit());
        go.setLayoutParams(new LinearLayout.LayoutParams(
                Ui.dp(this, 128), Ui.dp(this, 44)));
        row.addView(go);
        bar.addView(row);
        refreshFooter();
    }

    /** 只刷新底部那句「还缺什么」，不重建页面（签名笔画不会丢）。 */
    private void refreshFooter() {
        if (screen == null || screen.footer == null) return;
        TextView hint = screen.footer.findViewById(android.R.id.text1);
        String missing = missingItems();
        if (hint != null) {
            hint.setText(missing.isEmpty() ? "材料齐了 · 点右边完成交接" : "还缺：" + missing);
            hint.setTextColor(Ui.color(this,
                    missing.isEmpty() ? R.color.brand : R.color.warn));
        }
        if (sigState != null) {
            boolean signed = sigPath != null && !sigPath.isEmpty()
                    || (signature != null && signature.hasSignature());
            sigState.setText(signed ? "签名已画好，点底部「完成交接」就一起存档"
                    : "在方框里手写签名（手指 / 触控笔都行）");
            sigState.setTextColor(Ui.color(this, signed ? R.color.brand : R.color.warn));
        }
    }

    private void cacheForm() {
        if (receiver != null) {
            String now = receiver.getText().toString();
            if (!now.equals(vReceiver)) receiverAuto = false; // 人工改过就不再标「自动」
            vReceiver = now;
        }
        if (phone != null) vPhone = phone.getText().toString();
        if (note != null) vNote = note.getText().toString();
    }

    private String missingItems() {
        cacheForm();
        StringBuilder sb = new StringBuilder();
        if (goods == null) sb.append("货物照片、");
        if (outbound == null) sb.append("出库单、");
        if (sigPath.isEmpty() && (signature == null || !signature.hasSignature()))
            sb.append("接货人签名、");
        if (vReceiver.trim().isEmpty()) sb.append("接货人姓名、");
        if (sb.length() > 0) sb.setLength(sb.length() - 1);
        return sb.toString();
    }

    @Override protected void onActivityResult(int req, int resultCode, Intent data) {
        super.onActivityResult(req, resultCode, data);
        if (pendingSlot.isEmpty()) return;
        AttachmentHelper.Info info = AttachmentHelper.archive(this, req, resultCode, data);
        String slot = pendingSlot;
        pendingSlot = "";
        if (info == null) return;
        if ("goods".equals(slot)) goods = info; else outbound = info;
        Ui.toast(this, "附件已归档");
        render();
    }

    private void submit() {
        cacheForm();
        if (deviceId.isEmpty()) { Ui.toast(this, "请先从设备档案进入交接"); return; }
        Db db = Db.get(this);
        if (!db.isAccepted(deviceId)) {
            Ui.toast(this, "主管验收通过后才能出货交接");
            return;
        }
        String missing = missingItems();
        if (!missing.isEmpty()) { Ui.toast(this, "还缺：" + missing); return; }
        if (signature != null && signature.hasSignature()) {
            String p = signature.saveTo(new File(getFilesDir(), "signatures"));
            if (p == null) { Ui.toast(this, "签名保存失败，请重签"); return; }
            sigPath = p;
        }
        // V15.30：离线只读 —— 交接属于修改，必须先在线
        CloudSync.requireOnline(this, "出货交接", this::doSubmit);
    }

    private void doSubmit() {
        Db db = Db.get(this);
        String id = db.saveShipment(deviceId, vReceiver.trim(),
                vPhone.trim(), vNote.trim(), goods, outbound, sigPath);
        if (id == null) {
            Ui.toast(this, "交接被拦下：验收必须通过，且五大部件的固件 / 程序版本要补齐");
            return;
        }
        Ui.toast(this, "出货交接完成，附件与签名均已归档");
        startActivity(Ui.top(this, DeviceDetailActivity.class)
                .putExtra("device_id", deviceId));
        finish();
    }

    /** 相机 / 存储运行时授权结果：统一交给 AttachmentHelper 处理。 */
    @Override public void onRequestPermissionsResult(int req, String[] perms, int[] grants) {
        super.onRequestPermissionsResult(req, perms, grants);
        AttachmentHelper.onPermissionResult(this, req, perms, grants);
    }
}
