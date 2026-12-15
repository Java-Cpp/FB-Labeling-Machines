package com.febin.header;

import android.app.Activity;
import android.os.Bundle;
import android.view.Gravity;
import android.widget.LinearLayout;

import java.util.List;
import java.util.Map;

/**
 * V8 型号图片库：后期按型号上传设备图片的地方。
 * 一个型号一张主图（可多张），选型成功后登记页 / 档案页自动显示。
 */
public class ModelPhotosActivity extends Activity {

    private Ui.Screen screen;

    @Override protected void onCreate(Bundle b) {
        super.onCreate(b);
        screen = Ui.screen(this, "型号图片库",
                "按型号传图，登记选型后自动显示", true)
                .crumb("首页 › 目录与版本 › 型号图片库");
    }

    @Override protected void onResume() {
        super.onResume();
        render();
    }

    private void render() {
        screen.body.removeAllViews();
        Db db = Db.get(this);
        List<Map<String, String>> lib = db.modelPhotoLibrary();
        String[] stat = db.modelPhotoStats();

        LinearLayout sum = Ui.card(this);
        sum.addView(Ui.text(this, "已有图片 " + stat[0] + " 个型号 · 共 " + stat[1] + " 个型号",
                16, R.color.text_main));
        sum.addView(Ui.text(this,
                Session.can(Schema.OP_MODEL_PHOTO_EDIT)
                        ? "点一个型号进去拍 / 选图。先传的那张就是主图，登记选到该型号时显示它。"
                        : "这里只读；上传图片请找主管或总监。",
                12, R.color.text_sub));
        screen.body.addView(sum);

        if (lib.isEmpty()) {
            LinearLayout empty = Ui.card(this);
            empty.addView(Ui.text(this, "还没有生成过型号", 15, R.color.text_main));
            empty.addView(Ui.text(this,
                    "技术员先用参数选一次型号（系列 / 速度 / 方向 / 标签宽 / 料盘外径），"
                            + "生成过的型号会出现在这里。", 12, R.color.text_sub));
            screen.body.addView(empty);
            return;
        }

        for (Map<String, String> m : lib) {
            final String model = m.getOrDefault("model", "");
            final String name = m.getOrDefault("name", "");
            final int photos = parseInt(m.get("photos"));
            LinearLayout row = Ui.card(this);
            row.setOrientation(LinearLayout.HORIZONTAL);
            row.setGravity(Gravity.CENTER_VERTICAL);
            row.setPadding(Ui.dp(this, 12), Ui.dp(this, 10), Ui.dp(this, 12), Ui.dp(this, 10));

            row.addView(Ui.thumb(this, m.getOrDefault("cover", ""), 56));

            LinearLayout col = new LinearLayout(this);
            col.setOrientation(LinearLayout.VERTICAL);
            LinearLayout.LayoutParams cp = new LinearLayout.LayoutParams(
                    0, LinearLayout.LayoutParams.WRAP_CONTENT, 1);
            cp.leftMargin = Ui.dp(this, 10);
            col.setLayoutParams(cp);
            col.addView(Ui.text(this, model, 15, R.color.text_main));
            if (!name.isEmpty()) col.addView(Ui.text(this, name, 12, R.color.text_sub));
            col.addView(Ui.text(this, photos == 0 ? "还没图片 · 点这里上传"
                            : (photos + " 张图片 · 点这里查看 / 补拍"),
                    photos == 0 ? 12 : 11, photos == 0 ? R.color.warn : R.color.text_sub));
            row.addView(col);

            row.setOnClickListener(v ->
                    ModelPhotoActivity.open(this, model, name, photos == 0));
            screen.body.addView(row);
        }
    }

    private static int parseInt(String s) {
        try { return Integer.parseInt(s == null ? "0" : s.trim()); }
        catch (NumberFormatException e) { return 0; }
    }
}
