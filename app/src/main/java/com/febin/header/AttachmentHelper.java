package com.febin.header;

import android.app.Activity;
import android.content.ContentValues;
import android.content.Context;
import android.content.Intent;
import android.database.Cursor;
import android.net.Uri;
import android.os.Environment;
import android.provider.MediaStore;
import android.provider.OpenableColumns;

import java.io.File;
import java.io.FileOutputStream;
import java.io.InputStream;
import java.io.OutputStream;
import java.security.MessageDigest;
import java.util.Locale;

/** 交接资料归档：系统相机拍照、系统相机录像、系统文件选择器，统一复制到应用私有目录。 */
public final class AttachmentHelper {

    public static final int REQ_PHOTO = 7101;
    public static final int REQ_VIDEO = 7102;
    public static final int REQ_FILE = 7103;

    public static final class Info {
        public String name = "";
        public String path = "";
        public String mime = "";
        public long size;
        public String sha256 = "";
        /** V15.31：上传到服务端后的文件号（版本包等需要下载的文件用） */
        public String fileId = "";
    }

    private static Uri pendingPhotoUri;
    private static Uri pendingVideoUri;

    /**
     * 运行时权限：清单里声明了 CAMERA，就必须在启动系统相机前拿到授权，
     * 否则系统直接以 "with revoked permission android.permission.CAMERA" 拒绝启动，
     * 表现就是「点了拍照什么都不发生」。
     * Android 8 / 9（API < 29）写 MediaStore 还要 WRITE_EXTERNAL_STORAGE。
     */
    private static final int REQ_PERM = 7110;
    private static Runnable pendingPermAction;

    public static void takePhoto(Activity a) {
        withCamera(a, () -> doTakePhoto(a));
    }

    public static void takeVideo(Activity a) {
        withCamera(a, () -> doTakeVideo(a));
    }

    private static void withCamera(Activity a, Runnable next) {
        java.util.List<String> need = new java.util.ArrayList<>();
        if (a.checkSelfPermission(android.Manifest.permission.CAMERA)
                != android.content.pm.PackageManager.PERMISSION_GRANTED) {
            need.add(android.Manifest.permission.CAMERA);
        }
        if (android.os.Build.VERSION.SDK_INT < 29
                && a.checkSelfPermission(android.Manifest.permission.WRITE_EXTERNAL_STORAGE)
                != android.content.pm.PackageManager.PERMISSION_GRANTED) {
            need.add(android.Manifest.permission.WRITE_EXTERNAL_STORAGE);
        }
        if (need.isEmpty()) {
            next.run();
            return;
        }
        pendingPermAction = next;
        a.requestPermissions(need.toArray(new String[0]), REQ_PERM);
    }

    /** 各页面在 onRequestPermissionsResult 里转发一次即可；返回 true 表示本次是本类处理的。 */
    public static boolean onPermissionResult(Activity a, int req, String[] perms, int[] grants) {
        if (req != REQ_PERM) return false;
        Runnable next = pendingPermAction;
        pendingPermAction = null;
        boolean cameraOk = true, storageOk = true;
        for (int i = 0; i < perms.length; i++) {
            boolean granted = i < grants.length
                    && grants[i] == android.content.pm.PackageManager.PERMISSION_GRANTED;
            if (android.Manifest.permission.CAMERA.equals(perms[i])) cameraOk = granted;
            if (android.Manifest.permission.WRITE_EXTERNAL_STORAGE.equals(perms[i])) storageOk = granted;
        }
        if (cameraOk && storageOk) {
            if (next != null) next.run();
            return true;
        }
        if (!cameraOk) {
            Ui.toast(a, "没有相机权限：请到 系统设置 → 应用 → 权限 里允许相机，"
                    + "或改用右侧「相册选」");
        } else {
            Ui.toast(a, "没有存储权限，照片存不下来：请到系统设置里允许存储，或改用「相册选」");
        }
        return true;
    }

    private static void doTakePhoto(Activity a) {
        try {
            pendingPhotoUri = insertMedia(a, false);
            if (pendingPhotoUri == null) {
                Ui.toast(a, "无法在相册里创建照片文件，可改用「相册选」");
                return;
            }
            Intent i = new Intent(MediaStore.ACTION_IMAGE_CAPTURE);
            i.putExtra(MediaStore.EXTRA_OUTPUT, pendingPhotoUri);
            i.addFlags(Intent.FLAG_GRANT_WRITE_URI_PERMISSION
                    | Intent.FLAG_GRANT_READ_URI_PERMISSION);
            a.startActivityForResult(i, REQ_PHOTO);
        } catch (android.content.ActivityNotFoundException e) {
            Ui.toast(a, "本机没有可用的相机应用，请用「相册选」");
        } catch (Exception e) {
            Ui.toast(a, "无法启动相机：" + e.getMessage());
        }
    }

    private static void doTakeVideo(Activity a) {
        try {
            pendingVideoUri = insertMedia(a, true);
            Intent i = new Intent(MediaStore.ACTION_VIDEO_CAPTURE);
            i.putExtra(MediaStore.EXTRA_VIDEO_QUALITY, 1);
            if (pendingVideoUri != null) {
                i.putExtra(MediaStore.EXTRA_OUTPUT, pendingVideoUri);
                i.addFlags(Intent.FLAG_GRANT_WRITE_URI_PERMISSION
                        | Intent.FLAG_GRANT_READ_URI_PERMISSION);
            }
            a.startActivityForResult(i, REQ_VIDEO);
        } catch (android.content.ActivityNotFoundException e) {
            Ui.toast(a, "本机没有可用的录像应用，改从文件里选视频");
            pickFile(a, "video/*", REQ_VIDEO);
        } catch (Exception e) {
            Ui.toast(a, "无法启动录制：" + e.getMessage());
        }
    }

    /** 在系统相册里占一行，相机直接把全分辨率原图/原视频写进去。 */
    private static Uri insertMedia(Activity a, boolean video) {
        try {
            ContentValues v = new ContentValues();
            if (video) {
                v.put(MediaStore.Video.Media.DISPLAY_NAME,
                        "HDR_" + System.currentTimeMillis() + ".mp4");
                v.put(MediaStore.Video.Media.MIME_TYPE, "video/mp4");
                if (android.os.Build.VERSION.SDK_INT >= 29) {
                    v.put(MediaStore.Video.Media.RELATIVE_PATH,
                            Environment.DIRECTORY_MOVIES + "/HeaderRegistry");
                }
                return a.getContentResolver().insert(
                        MediaStore.Video.Media.EXTERNAL_CONTENT_URI, v);
            }
            v.put(MediaStore.Images.Media.DISPLAY_NAME,
                    "HDR_" + System.currentTimeMillis() + ".jpg");
            v.put(MediaStore.Images.Media.MIME_TYPE, "image/jpeg");
            if (android.os.Build.VERSION.SDK_INT >= 29) {
                v.put(MediaStore.Images.Media.RELATIVE_PATH,
                        Environment.DIRECTORY_PICTURES + "/HeaderRegistry");
            }
            return a.getContentResolver().insert(
                    MediaStore.Images.Media.EXTERNAL_CONTENT_URI, v);
        } catch (Exception e) {
            return null;
        }
    }

    /** 用户取消后把相册里那行空记录删掉，免得留一堆 0 字节的 HDR_xxx。 */
    private static void discardPending(Context c, int req) {
        try {
            if (req == REQ_PHOTO && pendingPhotoUri != null) {
                c.getContentResolver().delete(pendingPhotoUri, null, null);
            } else if (req == REQ_VIDEO && pendingVideoUri != null) {
                c.getContentResolver().delete(pendingVideoUri, null, null);
            }
        } catch (Exception ignored) {}
        if (req == REQ_PHOTO) pendingPhotoUri = null;
        if (req == REQ_VIDEO) pendingVideoUri = null;
    }

    public static void pickFile(Activity a, String mime, int req) {
        pickFile(a, mime, req, "选择交接资料");
    }

    /** V8：选设备图片（相册 / 文件管理器），走同一套归档。 */
    public static void pickImage(Activity a, int req) {
        pickFile(a, "image/*", req, "选择设备图片");
    }

    public static void pickFile(Activity a, String mime, int req, String title) {
        Intent i = new Intent(Intent.ACTION_OPEN_DOCUMENT);
        i.addCategory(Intent.CATEGORY_OPENABLE);
        i.setType(mime == null ? "*/*" : mime);
        i.addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION);
        a.startActivityForResult(Intent.createChooser(i, title), req);
    }

    /** 在 Activity.onActivityResult 中调用；返回 null 表示用户取消或读取失败。 */
    public static Info archive(Context c, int req, int result, Intent data) {
        if (result != Activity.RESULT_OK) {
            discardPending(c, req);   // 取消：把相册里那行空记录删掉
            return null;
        }
        // 顺序很重要：相册 / 文件选择一定会带 data.getData()，系统相机拍照则不返回 data。
        // 以前无条件优先 pendingPhotoUri，导致「相册选」可能取到上一次拍照的旧图。
        Uri uri = null;
        if (data != null && data.getData() != null) uri = data.getData();
        else if (req == REQ_PHOTO) uri = pendingPhotoUri;
        else if (req == REQ_VIDEO) uri = pendingVideoUri;
        if (uri == null) return null;
        Info info = copyIntoArchive(c, uri);
        if (req == REQ_PHOTO) pendingPhotoUri = null;
        if (req == REQ_VIDEO) pendingVideoUri = null;
        return info;
    }

    private static Info copyIntoArchive(Context c, Uri uri) {
        Info info = new Info();
        info.name = displayName(c, uri);
        info.mime = c.getContentResolver().getType(uri);
        if (info.mime == null) info.mime = guessMime(info.name);
        File dir = new File(c.getFilesDir(), "attachments");
        if (!dir.exists() && !dir.mkdirs()) return null;
        String ext = extOf(info.name, info.mime);
        File dest = new File(dir, Db.uuid() + ext);
        MessageDigest md;
        try {
            md = MessageDigest.getInstance("SHA-256");
            try (InputStream in = c.getContentResolver().openInputStream(uri);
                 OutputStream out = new FileOutputStream(dest)) {
                if (in == null) return null;
                byte[] buf = new byte[16384];
                int n;
                while ((n = in.read(buf)) > 0) {
                    out.write(buf, 0, n);
                    md.update(buf, 0, n);
                    info.size += n;
                }
            }
        } catch (Exception e) {
            return null;
        }
        StringBuilder sb = new StringBuilder();
        for (byte b : md.digest()) sb.append(String.format(Locale.US, "%02x", b & 0xff));
        info.sha256 = sb.toString();
        info.path = dest.getAbsolutePath();

        // 照片顺手压一道：手机原图常有 2~4MB，弱网（公网隧道 ~12KB/s）根本传不上去。
        // 长边压到 1600、JPEG 78，一般落到 200~500KB，画质还看得清铭牌与标签。
        // 解不开（HEIC 等）就保留原图，绝不让压缩把附件弄丢。
        if (info.mime != null && info.mime.startsWith("image/")
                && !"image/png".equals(info.mime) && info.size > 400 * 1024) {
            if (shrinkPhoto(dest)) {
                info.size = dest.length();
                String n = info.name;
                int dot = n.lastIndexOf('.');
                if (dot > 0) n = n.substring(0, dot);
                info.name = n + ".jpg";
                info.mime = "image/jpeg";
                info.sha256 = sha256Of(dest);
            }
        }
        return info;
    }

    /** 把已经落到本机的照片压小（原地覆盖）。返回 true 表示确实换成了压缩版。 */
    private static boolean shrinkPhoto(File f) {
        try {
            android.graphics.BitmapFactory.Options o = new android.graphics.BitmapFactory.Options();
            o.inJustDecodeBounds = true;
            android.graphics.BitmapFactory.decodeFile(f.getAbsolutePath(), o);
            if (o.outWidth <= 0 || o.outHeight <= 0) return false;
            int max = Math.max(o.outWidth, o.outHeight);
            int sample = 1;
            while (max / sample > 1600) sample *= 2;

            android.graphics.BitmapFactory.Options d = new android.graphics.BitmapFactory.Options();
            d.inSampleSize = sample;
            android.graphics.Bitmap bm = android.graphics.BitmapFactory.decodeFile(
                    f.getAbsolutePath(), d);
            if (bm == null) return false;

            int deg = 0;
            try {
                android.media.ExifInterface ex = new android.media.ExifInterface(f.getAbsolutePath());
                int ori = ex.getAttributeInt(android.media.ExifInterface.TAG_ORIENTATION,
                        android.media.ExifInterface.ORIENTATION_NORMAL);
                if (ori == android.media.ExifInterface.ORIENTATION_ROTATE_90) deg = 90;
                else if (ori == android.media.ExifInterface.ORIENTATION_ROTATE_180) deg = 180;
                else if (ori == android.media.ExifInterface.ORIENTATION_ROTATE_270) deg = 270;
            } catch (Exception ignored) {}
            if (deg != 0) {
                android.graphics.Matrix m = new android.graphics.Matrix();
                m.postRotate(deg);
                android.graphics.Bitmap rot = android.graphics.Bitmap.createBitmap(
                        bm, 0, 0, bm.getWidth(), bm.getHeight(), m, true);
                if (rot != bm) { bm.recycle(); bm = rot; }
            }

            File tmp = new File(f.getParentFile(), f.getName() + ".tmp");
            boolean ok;
            try (OutputStream out = new FileOutputStream(tmp)) {
                ok = bm.compress(android.graphics.Bitmap.CompressFormat.JPEG, 78, out);
            }
            bm.recycle();
            if (!ok || tmp.length() <= 0) { tmp.delete(); return false; }
            if (tmp.length() >= f.length()) { tmp.delete(); return false; }  // 压不动就别换
            if (!tmp.renameTo(f)) { tmp.delete(); return false; }
            return true;
        } catch (Exception e) {
            return false;
        }
    }

    private static String sha256Of(File f) {
        try {
            MessageDigest md = MessageDigest.getInstance("SHA-256");
            try (InputStream in = new java.io.FileInputStream(f)) {
                byte[] buf = new byte[16384];
                int n;
                while ((n = in.read(buf)) > 0) md.update(buf, 0, n);
            }
            StringBuilder sb = new StringBuilder();
            for (byte b : md.digest()) sb.append(String.format(Locale.US, "%02x", b & 0xff));
            return sb.toString();
        } catch (Exception e) {
            return "";
        }
    }

    private static String displayName(Context c, Uri uri) {
        try (Cursor cur = c.getContentResolver().query(uri, null, null, null, null)) {
            if (cur != null && cur.moveToFirst()) {
                int i = cur.getColumnIndex(OpenableColumns.DISPLAY_NAME);
                if (i >= 0) {
                    String n = cur.getString(i);
                    if (n != null && !n.isEmpty()) return n;
                }
            }
        } catch (Exception ignored) {}
        String s = uri.getLastPathSegment();
        return s == null ? "attachment" : s;
    }

    private static String guessMime(String name) {
        String n = name.toLowerCase(Locale.US);
        if (n.endsWith(".jpg") || n.endsWith(".jpeg")) return "image/jpeg";
        if (n.endsWith(".png")) return "image/png";
        if (n.endsWith(".mp4")) return "video/mp4";
        if (n.endsWith(".pdf")) return "application/pdf";
        return "application/octet-stream";
    }

    private static String extOf(String name, String mime) {
        int i = name.lastIndexOf('.');
        if (i > 0 && i < name.length() - 1 && i >= name.length() - 6) {
            return name.substring(i).toLowerCase(Locale.US);
        }
        if (mime != null && mime.contains("video")) return ".mp4";
        if (mime != null && mime.contains("image")) return ".jpg";
        return ".bin";
    }

    public static String sizeText(long bytes) {
        if (bytes < 1024) return bytes + " B";
        if (bytes < 1024 * 1024) return String.format(Locale.US, "%.1f KB", bytes / 1024.0);
        return String.format(Locale.US, "%.1f MB", bytes / 1024.0 / 1024.0);
    }

    private AttachmentHelper() {}
}
