package com.febin.header;

import android.app.Activity;
import android.content.Intent;
import android.os.Bundle;
import android.view.ViewGroup;
import android.widget.HorizontalScrollView;
import android.widget.ImageView;
import android.widget.LinearLayout;

import java.util.List;
import java.util.Map;

/**
 * V8 型号图片：一个型号可以有多张设备实拍图。
 * 选型成功后跳到这里看这个型号对应长什么样；有权限的人可以现场补拍或从相册选。
 */
public class ModelPhotoActivity extends Activity {

    private static final String EXTRA_CODE = "model_code";
    private static final String EXTRA_NAME = "model_name";
    private static final String EXTRA_UPLOAD = "upload";

    private Ui.Screen screen;
    private String code = "", name = "";
    private int index = 0;

    /** 打开某个型号的图片页；uploadNow=true 时直接拉起拍 / 选图。 */
    public static void open(Activity a, String modelCode, String modelName, boolean uploadNow) {
        a.startActivity(new Intent(a, ModelPhotoActivity.class)
                .putExtra(EXTRA_CODE, modelCode == null ? "" : modelCode)
                .putExtra(EXTRA_NAME, modelName == null ? "" : modelName)
                .putExtra(EXTRA_UPLOAD, uploadNow));
    }

    @Override protected void onCreate(Bundle b) {
        super.onCreate(b);
        code = getIntent().getStringExtra(EXTRA_CODE);
        name = getIntent().getStringExtra(EXTRA_NAME);
        if (code == null) code = "";
        if (name == null) name = "";
        screen = Ui.screen(this, "型号图片", "选型成功后显示这个型号对应的设备图片", true);
        if (getIntent().getBooleanExtra(EXTRA_UPLOAD, false)
                && Session.can(Schema.OP_MODEL_PHOTO_EDIT)
                && Db.get(this).primaryModelPhoto(code) == null) {
            screen.body.post(this::pickPhoto);
        }
    }

    @Override protected void onResume() {
        super.onResume();
        render();
    }

    private void render() {
        screen.body.removeAllViews();
        Db db = Db.get(this);
        List<Map<String, String>> photos = db.modelPhotos(code);

        LinearLayout head = Ui.card(this);
        head.addView(Ui.text(this, code, 18, R.color.text_main));
        if (!name.isEmpty()) head.addView(Ui.text(this, name, 13, R.color.text_sub));
        head.addView(Ui.chip(this, photos.size() + " 张图片", R.color.brand_pale, R.color.brand));
        screen.body.addView(head);

        if (photos.isEmpty()) {
            LinearLayout empty = Ui.card(this);
            empty.addView(Ui.text(this, "这个型号还没有设备图片", 15, R.color.text_main));
            empty.addView(Ui.text(this,
                    "后期按型号上传一次，以后选到这个型号就自动显示。图片存在本机，随台账一起归档。",
                    12, R.color.text_sub));
            if (Session.can(Schema.OP_MODEL_PHOTO_EDIT)) {
                empty.addView(Ui.heroButton(this, "从相册选一张",
                        "拍好的设备图，选一个型号图", R.color.brand, R.color.surface,
                        v -> pickPhoto()));
                empty.addView(Ui.button(this, "现场拍一张", R.color.brand_pale, R.color.brand,
                        v -> shootPhoto()));
            } else {
                empty.addView(Ui.text(this, "上传请找主管或总监。", 12, R.color.text_sub));
            }
            screen.body.addView(empty);
            return;
        }

        if (index >= photos.size()) index = 0;
        Map<String, String> cur = photos.get(index);

        LinearLayout view = Ui.card(this);
        ImageView big = new ImageView(this);
        big.setAdjustViewBounds(true);
        big.setScaleType(ImageView.ScaleType.FIT_CENTER);
        big.setMaxHeight(Ui.dp(this, 380));
        big.setBackground(Ui.round(this, Ui.color(this, R.color.surface), 10, R.color.line, 1));
        android.graphics.Bitmap bm = Ui.decodeBitmap(cur.get("file_path"),
                Ui.dp(this, 900));
        if (bm != null) big.setImageBitmap(bm);
        // 预览里直接能删：能维护这个型号图片的人，点开大图看到角标不对就地删掉，不用退回列表找按钮
        boolean canDelete = Session.can(Schema.OP_MODEL_PHOTO_MANAGE)
                || Session.can(Schema.OP_MODEL_PHOTO_EDIT);
        Ui.zoomable(this, big, cur.get("file_path"), cur.get("model_name"),
                canDelete ? () -> confirmRemove(cur) : null);
        LinearLayout.LayoutParams bp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        bp.bottomMargin = Ui.dp(this, 8);
        big.setLayoutParams(bp);
        view.addView(big);
        view.addView(Ui.text(this, "第 " + (index + 1) + " / " + photos.size() + " 张 · 上传于 "
                + Db.fmt(cur.get("uploaded_at")) + (cur.get("uploaded_by") == null
                || cur.get("uploaded_by").isEmpty() ? "" : " · " + cur.get("uploaded_by")),
                11, R.color.text_sub));
        if (cur.get("note") != null && !cur.get("note").isEmpty()) {
            view.addView(Ui.text(this, "备注：" + cur.get("note"), 12, R.color.text_main));
        }
        screen.body.addView(view);

        if (photos.size() > 1) {
            HorizontalScrollView hs = new HorizontalScrollView(this);
            hs.setHorizontalScrollBarEnabled(false);
            LinearLayout strip = new LinearLayout(this);
            strip.setOrientation(LinearLayout.HORIZONTAL);
            for (int i = 0; i < photos.size(); i++) {
                final int idx = i;
                ImageView t = Ui.thumb(this, photos.get(i).get("file_path"), 62);
                LinearLayout.LayoutParams tp = new LinearLayout.LayoutParams(
                        Ui.dp(this, 62), Ui.dp(this, 62));
                tp.rightMargin = Ui.dp(this, 8);
                t.setLayoutParams(tp);
                if (i == index) {
                    t.setBackground(Ui.round(this, Ui.color(this, R.color.brand_pale),
                            8, R.color.brand, 2));
                }
                t.setOnClickListener(v -> { index = idx; render(); });
                strip.addView(t);
            }
            hs.addView(strip);
            screen.body.addView(hs);
        }

        LinearLayout ops = Ui.card(this);
        if (Session.can(Schema.OP_MODEL_PHOTO_EDIT)) {
            LinearLayout r1 = Ui.buttonRow(this);
            r1.addView(Ui.button(this, "现场拍一张", R.color.brand, R.color.surface,
                    v -> shootPhoto()));
            r1.addView(Ui.button(this, "从相册选", R.color.brand_pale, R.color.brand,
                    v -> pickPhoto()));
            ops.addView(r1);
        }
        // 传错很正常：能上传的人就能删，删掉重拍即可
        boolean canManage = Session.can(Schema.OP_MODEL_PHOTO_MANAGE);
        boolean canEdit = Session.can(Schema.OP_MODEL_PHOTO_EDIT);
        if (canManage || canEdit) {
            ops.addView(Ui.button(this, "删除这张图片",
                    R.color.warn_pale, R.color.warn, v -> confirmRemove(cur)));
        }
        if (!canEdit && !canManage) {
            ops.addView(Ui.text(this, "图片由主管 / 总监 / 技术员维护。", 12, R.color.text_sub));
        }
        screen.body.addView(ops);
    }

    private void pickPhoto() {
        AttachmentHelper.pickImage(this, AttachmentHelper.REQ_FILE);
    }

    private void shootPhoto() {
        AttachmentHelper.takePhoto(this);
    }

    private void confirmRemove(Map<String, String> photo) {
        Ui.confirm(this, "删除这张图片？",
                "删除后不再显示，也不会再出现在选型结果里；原文件仍留在本机归档中，可追溯。", () -> {
                    wipe(photo);
                });
    }

    /** 软删除：把这张图 active 置 0，不删文件；主图被删会自动顺延下一张。 */
    private void wipe(Map<String, String> photo) {
        CloudSync.requireOnline(this, "删除型号图片", () -> {
            Db.get(this).deleteModelPhoto(photo.get("photo_id"));
            index = 0;
            Ui.toast(this, "已删除，不再显示（原始文件仍在本机归档里）");
            render();
        });
    }

    @Override protected void onActivityResult(int req, int result, Intent data) {
        super.onActivityResult(req, result, data);
        AttachmentHelper.Info info = AttachmentHelper.archive(this, req, result, data);
        if (info == null) return;
        if (!Session.guard(this, Schema.OP_MODEL_PHOTO_EDIT)) {
            Ui.toast(this, "没有上传型号图片的权限，已记入审计流水");
            return;
        }
        CloudSync.requireOnline(this, "上传型号图片", () -> {
            Db.get(this).addModelPhoto(code, name, info, "");
            Ui.toast(this, "图片已存到型号 " + code);
            index = 0;
            render();
        });
    }

    /** 相机 / 存储运行时授权结果：统一交给 AttachmentHelper 处理。 */
    @Override public void onRequestPermissionsResult(int req, String[] perms, int[] grants) {
        super.onRequestPermissionsResult(req, perms, grants);
        AttachmentHelper.onPermissionResult(this, req, perms, grants);
    }
}
