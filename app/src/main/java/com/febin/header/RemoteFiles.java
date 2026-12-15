package com.febin.header;

import android.app.Activity;
import android.content.ContentValues;
import android.content.Intent;
import android.net.Uri;
import android.os.Build;
import android.provider.MediaStore;

import java.io.File;
import java.io.FileInputStream;
import java.io.InputStream;
import java.io.OutputStream;

/**
 * 服务端附件取回（V12）。
 *
 * 下载接口要带 X-App-Token，所以不能把 URL 直接丢给系统浏览器 / ImageView：
 * 这里带着令牌把文件取到本地缓存，再按类型展示 ——
 *  - 图片：应用内全屏放大（自带缩放）
 *  - 视频：登记到 MediaStore 后交给系统播放器
 *  - 其它：API 29+ 登记到 Downloads，再用系统应用打开
 *
 * 不用 FileProvider：这个工程是 javac 直编，没有 androidx，FileProvider 拿不到。
 */
final class RemoteFiles {

    private RemoteFiles() {}

    /** 本地暂存文件的预览：照片放大看，视频交系统播放器（不经网络）。 */
    static void openLocal(Activity a, File f, String name, String mime) {
        if (f == null || !f.exists()) {
            Ui.toast(a, "本地文件已不存在");
            return;
        }
        show(a, f, name, mime);
    }

    /**
     * 取回缓存文件（已存在直接用，不重复下载）。调用方必须在后台线程。
     * 缩略图与预览共用这一份缓存，删掉 App 缓存才会重新下。
     */
    static File fetch(Activity a, String fileId, String name, String mime) {
        if (fileId == null || fileId.isEmpty()) return null;
        File dir = new File(a.getCacheDir(), "remote");
        if (!dir.exists() && !dir.mkdirs()) return null;
        File dest = new File(dir, fileId + extOf(name, mime));
        if (dest.exists() && dest.length() > 0) return dest;
        return Api.download(a, fileId, dest) ? dest : null;
    }

    /** 点一条附件：有 fileId 就从服务器取，没有就说明还没提交。 */
    static void open(final Activity a, String fileId, String name, String mime) {
        open(a, fileId, name, mime, null);
    }

    /** @param del 非空时，照片预览底部多一个「删除这张」（会先弹确认） */
    static void open(final Activity a, String fileId, String name, String mime,
                     final Runnable del) {
        if (fileId == null || fileId.isEmpty()) {
            Ui.toast(a, "这个附件只在原设备上（当时没传上去），这台设备看不到");
            return;
        }
        File cached = new File(new File(a.getCacheDir(), "remote"),
                fileId + extOf(name, mime));
        if (cached.exists() && cached.length() > 0) {
            show(a, cached, name, mime, del);
            return;
        }
        Ui.toast(a, "正在从服务器取文件…");
        new Thread(() -> {
            final File got = fetch(a, fileId, name, mime);
            a.runOnUiThread(() -> {
                if (a.isFinishing()) return;
                if (got == null) {
                    Ui.toast(a, "下载失败：网络不可用，或服务端已删除该文件");
                    return;
                }
                show(a, got, name, mime, del);
            });
        }, "file-download").start();
    }

    private static void show(Activity a, File f, String name, String mime) {
        show(a, f, name, mime, null);
    }

    /** @param del 非空时，照片预览底部多一个「删除这张」（会先弹确认） */
    private static void show(Activity a, File f, String name, String mime, Runnable del) {
        String m = mime == null ? "" : mime;
        if (m.startsWith("image/")) {
            Ui.zoomImage(a, f.getPath(), name, del);
            return;
        }
        // 用原始文件名保存到「下载」，别让用户看到缓存里的 UUID 名（V15.31）
        String safe = (name == null || name.trim().isEmpty()) ? f.getName() : name.trim();
        Uri uri = publish(a, f, safe, m);
        if (uri == null) {
            Ui.toast(a, "已下载到 " + f.getPath() + "（系统里没有可直接打开的相册入口）");
            return;
        }
        Intent i = new Intent(Intent.ACTION_VIEW);
        i.setDataAndType(uri, m.isEmpty() ? "*/*" : m);
        i.addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION);
        try {
            a.startActivity(i);
        } catch (Exception e) {
            Ui.toast(a, "已保存到「下载 / FBHeader」：" + safe + "（没有能直接打开的应用）");
        }
    }

    /** 把缓存文件登记进 MediaStore，返回可被别人读取的 content:// 地址；显示名用原始文件名。 */
    private static Uri publish(Activity a, File f, String displayName, String mime) {
        ContentValues v = new ContentValues();
        v.put(MediaStore.MediaColumns.DISPLAY_NAME, displayName);
        v.put(MediaStore.MediaColumns.MIME_TYPE, mime.isEmpty() ? "application/octet-stream" : mime);
        v.put(MediaStore.MediaColumns.SIZE, f.length());
        Uri base;
        if (mime.startsWith("video/")) {
            base = MediaStore.Video.Media.EXTERNAL_CONTENT_URI;
            v.put(MediaStore.Video.Media.RELATIVE_PATH, "Movies/FBHeader");
        } else if (Build.VERSION.SDK_INT >= 29) {
            base = MediaStore.Downloads.EXTERNAL_CONTENT_URI;
            v.put(MediaStore.Downloads.RELATIVE_PATH, "Download/FBHeader");
        } else {
            return null;
        }
        try {
            Uri uri = a.getContentResolver().insert(base, v);
            if (uri == null) return null;
            try (InputStream in = new FileInputStream(f);
                 OutputStream out = a.getContentResolver().openOutputStream(uri)) {
                if (out == null) return null;
                byte[] buf = new byte[16384];
                int n;
                while ((n = in.read(buf)) > 0) out.write(buf, 0, n);
            }
            return uri;
        } catch (Exception e) {
            return null;
        }
    }

    private static String extOf(String name, String mime) {
        String n = name == null ? "" : name;
        int dot = n.lastIndexOf('.');
        if (dot > 0 && n.length() - dot <= 9) return n.substring(dot);
        String m = mime == null ? "" : mime;
        if (m.startsWith("image/")) return "." + m.substring(6).replace("jpeg", "jpg");
        if (m.startsWith("video/")) return "." + m.substring(6);
        if ("application/pdf".equals(m)) return ".pdf";
        return "";
    }
}
