package com.febin.header;

import android.app.Activity;
import android.content.ContentValues;
import android.content.Context;
import android.content.Intent;
import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.graphics.Color;
import android.graphics.ImageFormat;
import android.graphics.Matrix;
import android.graphics.SurfaceTexture;
import android.hardware.camera2.CameraAccessException;
import android.hardware.camera2.CameraCaptureSession;
import android.hardware.camera2.CameraCharacteristics;
import android.hardware.camera2.CameraDevice;
import android.hardware.camera2.CameraManager;
import android.hardware.camera2.CaptureRequest;
import android.hardware.camera2.params.StreamConfigurationMap;
import android.media.Image;
import android.media.ImageReader;
import android.net.Uri;
import android.os.Bundle;
import android.os.Environment;
import android.os.Handler;
import android.os.HandlerThread;
import android.provider.MediaStore;
import android.util.Size;
import android.view.Gravity;
import android.view.Surface;
import android.view.TextureView;
import android.view.ViewGroup;
import android.view.inputmethod.EditorInfo;
import android.widget.EditText;
import android.widget.FrameLayout;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.TextView;

import com.google.zxing.BarcodeFormat;
import com.google.zxing.BinaryBitmap;
import com.google.zxing.DecodeHintType;
import com.google.zxing.MultiFormatReader;
import com.google.zxing.PlanarYUVLuminanceSource;
import com.google.zxing.RGBLuminanceSource;
import com.google.zxing.ReaderException;
import com.google.zxing.common.HybridBinarizer;

import java.io.InputStream;
import java.nio.ByteBuffer;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.EnumMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.atomic.AtomicBoolean;

/**
 * 扫码取物联ID —— 两条路都留给现场。
 *
 * 【主路：持续预览 + 实时帧回调】
 * 一进页面就开相机，TextureView 持续取景，ImageReader 每帧取 YUV 亮度图交给 ZXing，
 * 认到码自动跳到确认页，不用按快门、也不用再点选照片。这是每天扫几十次时的默认路径。
 *
 * 【辅路：拍照扫码】
 * 码太远 / 反光 / 镜头脏时，点「拍照扫码」调系统相机拍一张，回来再解这张图。
 * 系统相机 App 自己负责对焦和曝光，比预览更容易拍清远处的码。
 *
 * 【兜底】相册选一张、PDA 扫码枪 / 手输（回车即提交）。
 *
 * 对外契约不变：返回 EXTRA_IOT_ID / EXTRA_MATCH_TYPE / EXTRA_RESULT / EXTRA_DEVICE_ID / EXTRA_CURRENT_IOT。
 */
public class ScanActivity extends Activity {

    public static final String EXTRA_IOT_ID = "iot_id";
    /** 扫码用途：REGISTER / LOOKUP / REPAIR / REFRESH / LEGACY，写入流水便于区分。 */
    public static final String EXTRA_PURPOSE = "purpose";
    public static final String EXTRA_MATCH_TYPE = "match_type";
    public static final String EXTRA_DEVICE_ID = "device_id";
    public static final String EXTRA_CURRENT_IOT = "current_iot";
    public static final String EXTRA_RESULT = "scan_result";

    private static final int REQ_PHOTO = 9001;
    private static final int REQ_PICK = 9002;
    private static final int REQ_CAMERA_PERM = 9003;
    /** 拍照 / 相册的图先压到这个边长内再解码：够认码，又不至于大图等半天。 */
    private static final int MAX_SIDE = 1600;
    /** 实时预览区域高度：够摆一个码，又不把下面的按钮挤出屏幕。 */
    private static final int PREVIEW_DP = 320;

    private Ui.Screen screen;
    private String purpose = "LOOKUP";

    // ---------- 实时预览 ----------
    private TextureView preview;
    private TextView previewTip;
    private HandlerThread bgThread;
    private Handler bgHandler;
    private CameraDevice camera;
    private CameraCaptureSession session;
    private ImageReader reader;
    private Surface previewSurface;
    private Surface readerSurface;
    private Size previewSize;
    private String cameraId;
    private final AtomicBoolean decoding = new AtomicBoolean(false);
    private volatile long lastDecodeAt = 0;

    // ---------- 拍照 / 相册 ----------
    private Uri pendingPhoto;
    private Bitmap lastShot;
    private EditText manualInput;

    private String pendingCode = "";
    private String pendingMethod = "";   // CAMERA / MANUAL，写进扫描流水
    private String pendingSource = "";   // 结果页展示用：实时预览 / 拍照·相册 / 手输
    private boolean delivered = false;
    private boolean showingResult = false;

    private final MultiFormatReader decoder = new MultiFormatReader();
    private final Map<DecodeHintType, Object> hints = new EnumMap<>(DecodeHintType.class);

    @Override
    protected void onCreate(Bundle b) {
        super.onCreate(b);
        String p = getIntent().getStringExtra(EXTRA_PURPOSE);
        if (p != null && !p.trim().isEmpty()) purpose = p.trim();

        hints.put(DecodeHintType.POSSIBLE_FORMATS, new ArrayList<BarcodeFormat>(Arrays.asList(
                BarcodeFormat.QR_CODE, BarcodeFormat.CODE_128, BarcodeFormat.CODE_39,
                BarcodeFormat.CODE_93, BarcodeFormat.EAN_13, BarcodeFormat.EAN_8,
                BarcodeFormat.DATA_MATRIX, BarcodeFormat.PDF_417)));
        hints.put(DecodeHintType.TRY_HARDER, Boolean.TRUE);
        hints.put(DecodeHintType.CHARACTER_SET, "UTF-8");

        screen = Ui.screen(this, "扫描物联ID · " + Schema.purposeLabel(purpose),
                "对准就扫 · 认到码自动跳转", true)
                .crumb("首页 › 扫码登记 › 扫描物联ID");
        renderForm("");

        // 从别的应用「打开 / 分享图片」进来（ACTION_VIEW 带图片 Uri）：直接解这一张。
        Uri incoming = getIntent() == null ? null : getIntent().getData();
        if (incoming != null) decodeUri(incoming, false);
    }

    // ==================== 表单页 ====================

    private void renderForm(String prefill) {
        delivered = false;
        showingResult = false;
        pendingCode = "";
        pendingMethod = "";
        pendingSource = "";
        recycleLastShot();
        closeCamera();
        screen.body.removeAllViews();

        // ---------- 实时预览 ----------
        LinearLayout live = Ui.card(this);
        live.addView(Ui.section(this, "对准即扫 · 不用按快门"));
        FrameLayout holder = new FrameLayout(this);
        holder.setBackground(Ui.round(this, Color.BLACK, 12, R.color.line, 0));
        LinearLayout.LayoutParams hp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, Ui.dp(this, PREVIEW_DP));
        hp.bottomMargin = Ui.dp(this, 8);
        holder.setLayoutParams(hp);

        preview = new TextureView(this);
        holder.addView(preview, new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));

        previewTip = new TextView(this);
        previewTip.setText("正在打开相机…");
        previewTip.setTextColor(Color.WHITE);
        previewTip.setTextSize(13);
        previewTip.setGravity(Gravity.CENTER);
        previewTip.setBackgroundColor(0x66000000);
        previewTip.setPadding(Ui.dp(this, 12), Ui.dp(this, 8), Ui.dp(this, 12), Ui.dp(this, 8));
        FrameLayout.LayoutParams tp = new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        tp.gravity = Gravity.TOP;
        tp.topMargin = Ui.dp(this, 10);
        holder.addView(previewTip, tp);

        live.addView(holder);
        live.addView(Ui.text(this, "镜头脏、码太远或者反光，就用下面「拍照扫码」，"
                + "系统相机会自己对焦，拍完回来自动识别。", 12, R.color.text_sub));
        screen.body.addView(live);

        preview.setSurfaceTextureListener(new TextureView.SurfaceTextureListener() {
            @Override public void onSurfaceTextureAvailable(SurfaceTexture st, int w, int h) {
                startBackground();
                if (hasCameraPermission()) openCamera();
            }
            @Override public void onSurfaceTextureSizeChanged(SurfaceTexture s, int w, int h) {}
            @Override public boolean onSurfaceTextureDestroyed(SurfaceTexture s) {
                closeCamera();
                return true;
            }
            @Override public void onSurfaceTextureUpdated(SurfaceTexture s) {}
        });

        // ---------- 两条备选 ----------
        LinearLayout row = Ui.buttonRow(this);
        row.addView(Ui.button(this, "拍照扫码", R.color.brand_pale, R.color.brand,
                v -> takePhoto()));
        row.addView(Ui.button(this, "从相册选一张", R.color.brand_pale, R.color.brand,
                v -> pickFromAlbum()));
        screen.body.addView(row);

        // ---------- 扫码枪 / 手输 ----------
        LinearLayout manual = Ui.card(this);
        manual.addView(Ui.section(this, "扫码枪 / 手输"));
        manual.addView(Ui.text(this, "工业 PDA 的扫码枪扫完会自己回车，不用点确定。",
                12, R.color.text_sub));
        manualInput = Ui.input(this, "输入物联ID，如 IOT-0001", prefill, false);
        manualInput.setSingleLine(true);
        manualInput.setImeOptions(EditorInfo.IME_ACTION_DONE);
        manualInput.setOnEditorActionListener((v, action, ev) -> {
            if (action == EditorInfo.IME_ACTION_DONE
                    || (ev != null && ev.getAction() == android.view.KeyEvent.ACTION_DOWN
                    && ev.getKeyCode() == android.view.KeyEvent.KEYCODE_ENTER)) {
                deliver(manualInput.getText().toString(), "MANUAL");
                return true;
            }
            return false;
        });
        manual.addView(manualInput);
        manual.addView(Ui.button(this, "用这个编号", R.color.brand, R.color.surface,
                v -> deliver(manualInput.getText().toString(), "MANUAL")));
        screen.body.addView(manual);

        if (hasCameraPermission()) {
            if (preview.isAvailable()) {
                startBackground();
                openCamera();
            }
            // 故意不自动聚焦输入框：一聚焦就弹键盘，把上面的预览压掉一半。
            // 扫码枪用户点一下输入框即可，点之前键盘不占地方。
        } else {
            requestPermissions(new String[]{android.Manifest.permission.CAMERA}, REQ_CAMERA_PERM);
        }
    }

    private boolean hasCameraPermission() {
        return checkSelfPermission(android.Manifest.permission.CAMERA)
                == android.content.pm.PackageManager.PERMISSION_GRANTED;
    }

    // ==================== Camera2：持续预览 + 实时帧 ====================

    private void startBackground() {
        if (bgThread != null) return;
        bgThread = new HandlerThread("scan-camera");
        bgThread.start();
        bgHandler = new Handler(bgThread.getLooper());
    }

    private void stopBackground() {
        if (bgThread != null) {
            bgThread.quitSafely();
            try { bgThread.join(500); } catch (InterruptedException ignored) {}
            bgThread = null;
            bgHandler = null;
        }
    }

    private void openCamera() {
        if (camera != null || bgHandler == null || preview == null) return;
        try {
            CameraManager cm = (CameraManager) getSystemService(Context.CAMERA_SERVICE);
            if (cm == null) return;
            String[] ids = cm.getCameraIdList();
            if (ids.length == 0) {
                setTip("本机没有可用相机：请用「拍照扫码」或扫码枪", false);
                return;
            }
            cameraId = ids[0];
            for (String id : ids) {
                CameraCharacteristics cc = cm.getCameraCharacteristics(id);
                Integer f = cc.get(CameraCharacteristics.LENS_FACING);
                if (f != null && f == CameraCharacteristics.LENS_FACING_BACK) {
                    cameraId = id;
                    break;
                }
            }
            CameraCharacteristics cc = cm.getCameraCharacteristics(cameraId);
            StreamConfigurationMap map = cc.get(CameraCharacteristics.SCALER_STREAM_CONFIGURATION_MAP);
            Size[] sizes = map == null ? new Size[0] : map.getOutputSizes(ImageFormat.YUV_420_888);
            previewSize = pickSize(sizes);
            if (previewSize == null) {
                setTip("这台机器的相机不支持扫码取帧：请用「拍照扫码」", false);
                return;
            }
            cm.openCamera(cameraId, new CameraDevice.StateCallback() {
                @Override public void onOpened(CameraDevice cd) {
                    camera = cd;
                    startPreview();
                }
                @Override public void onDisconnected(CameraDevice cd) {
                    cd.close();
                    camera = null;
                }
                @Override public void onError(CameraDevice cd, int error) {
                    cd.close();
                    camera = null;
                    runOnUiThread(() -> setTip("相机打开失败（" + error + "）：请用「拍照扫码」", false));
                }
            }, bgHandler);
        } catch (CameraAccessException | SecurityException e) {
            setTip("相机不可用：请用「拍照扫码」或扫码枪", false);
        }
    }

    /** 优先 720p：太小认不出远处的码，太大每帧解码会拖慢。 */
    private Size pickSize(Size[] sizes) {
        if (sizes == null || sizes.length == 0) return null;
        Size best = sizes[0];
        long target = 1280L * 720L;
        long bestDiff = Long.MAX_VALUE;
        for (Size s : sizes) {
            long area = (long) s.getWidth() * s.getHeight();
            if (area > 2560L * 1440L) continue;
            long d = Math.abs(area - target);
            if (d < bestDiff) { bestDiff = d; best = s; }
        }
        return best;
    }

    private void startPreview() {
        try {
            SurfaceTexture st = preview == null ? null : preview.getSurfaceTexture();
            if (st == null || camera == null || previewSize == null || bgHandler == null) return;
            int w = previewSize.getWidth(), h = previewSize.getHeight();
            st.setDefaultBufferSize(w, h);
            previewSurface = new Surface(st);
            reader = ImageReader.newInstance(w, h, ImageFormat.YUV_420_888, 3);
            readerSurface = reader.getSurface();
            reader.setOnImageAvailableListener(r -> onFrame(r), bgHandler);

            List<Surface> targets = Arrays.asList(previewSurface, readerSurface);
            camera.createCaptureSession(targets, new CameraCaptureSession.StateCallback() {
                @Override public void onConfigured(CameraCaptureSession s) {
                    session = s;
                    try {
                        CaptureRequest.Builder cb =
                                camera.createCaptureRequest(CameraDevice.TEMPLATE_PREVIEW);
                        cb.addTarget(previewSurface);
                        cb.addTarget(readerSurface);
                        cb.set(CaptureRequest.CONTROL_AF_MODE,
                                CaptureRequest.CONTROL_AF_MODE_CONTINUOUS_PICTURE);
                        s.setRepeatingRequest(cb.build(), null, bgHandler);
                        runOnUiThread(() -> setTip("把二维码 / 条码放进取景框\n认到码会自动跳到确认页", true));
                    } catch (Exception e) {
                        runOnUiThread(() -> setTip("预览失败：请用「拍照扫码」", false));
                    }
                }
                @Override public void onConfigureFailed(CameraCaptureSession s) {
                    runOnUiThread(() -> setTip("相机预览不可用：请用「拍照扫码」", false));
                }
            }, bgHandler);
        } catch (Exception e) {
            setTip("预览初始化失败：请用「拍照扫码」", false);
        }
    }

    /** 实时帧回调：亮度平面直接喂 ZXing，250ms 最多解一次，避免占满 CPU。 */
    private void onFrame(ImageReader r) {
        if (delivered) return;
        long t = System.currentTimeMillis();
        if (t - lastDecodeAt < 250 || !decoding.compareAndSet(false, true)) return;
        lastDecodeAt = t;
        Image image = null;
        try {
            image = r.acquireLatestImage();
            if (image == null) return;
            Image.Plane y = image.getPlanes()[0];
            ByteBuffer buf = y.getBuffer();
            int w = image.getWidth(), h = image.getHeight();
            int rowStride = y.getRowStride(), pixelStride = y.getPixelStride();
            byte[] lum = new byte[w * h];
            for (int row = 0; row < h; row++) {
                int src = row * rowStride;
                int dst = row * w;
                for (int col = 0; col < w; col++) {
                    lum[dst + col] = buf.get(src + col * pixelStride);
                }
            }
            PlanarYUVLuminanceSource source =
                    new PlanarYUVLuminanceSource(lum, w, h, 0, 0, w, h, false);
            com.google.zxing.Result res =
                    decoder.decode(new BinaryBitmap(new HybridBinarizer(source)), hints);
            String code = res.getText();
            if (code != null && !code.trim().isEmpty()) {
                runOnUiThread(() -> deliver(code, "LIVE"));
            }
        } catch (ReaderException ignored) {
            // 当前帧没有码，继续预览
        } catch (Exception ignored) {
        } finally {
            if (image != null) image.close();
            decoder.reset();
            decoding.set(false);
        }
    }

    private void setTip(String text, boolean ok) {
        if (previewTip == null) return;
        previewTip.setText(text);
        previewTip.setBackgroundColor(ok ? 0x66000000 : 0x99B00020);
    }

    private void closeCamera() {
        try { if (session != null) { session.close(); session = null; } } catch (Exception ignored) {}
        try { if (camera != null) { camera.close(); camera = null; } } catch (Exception ignored) {}
        try { if (reader != null) { reader.close(); reader = null; } } catch (Exception ignored) {}
        if (previewSurface != null) { previewSurface.release(); previewSurface = null; }
        readerSurface = null;
    }

    // ==================== 拍照 / 相册 ====================

    /** 拍照扫码：先把预览的相机关掉，不然系统相机拿不到摄像头。 */
    private void takePhoto() {
        if (!hasCameraPermission()) {
            requestPermissions(new String[]{android.Manifest.permission.CAMERA}, REQ_CAMERA_PERM);
            return;
        }
        closeCamera();
        startSystemCamera();
    }

    private void startSystemCamera() {
        try {
            pendingPhoto = createImageRow();
            Intent i = new Intent(MediaStore.ACTION_IMAGE_CAPTURE);
            if (pendingPhoto != null) {
                i.putExtra(MediaStore.EXTRA_OUTPUT, pendingPhoto);
                i.addFlags(Intent.FLAG_GRANT_WRITE_URI_PERMISSION
                        | Intent.FLAG_GRANT_READ_URI_PERMISSION);
            }
            startActivityForResult(i, REQ_PHOTO);
        } catch (android.content.ActivityNotFoundException e) {
            discardPending();
            Ui.toast(this, "本机没有可用的相机应用，改用「从相册选一张」或扫码枪");
        } catch (Exception e) {
            discardPending();
            Ui.toast(this, "打不开相机：" + e.getMessage());
        }
    }

    /**
     * Android 13+ 优先用系统「照片选择器」（PhotoPicker）：只把选中的那一张授权给我们，
     * 不用读整个相册；低版本或机型没有 PhotoPicker 时退回 ACTION_OPEN_DOCUMENT。
     */
    private void pickFromAlbum() {
        if (android.os.Build.VERSION.SDK_INT >= 33) {
            try {
                Intent i = new Intent(MediaStore.ACTION_PICK_IMAGES);
                i.setType("image/*");
                i.putExtra(MediaStore.EXTRA_PICK_IMAGES_MAX, 1);
                startActivityForResult(i, REQ_PICK);
                return;
            } catch (android.content.ActivityNotFoundException ignored) {
            } catch (Exception ignored) {
            }
        }
        try {
            Intent i = new Intent(Intent.ACTION_OPEN_DOCUMENT);
            i.addCategory(Intent.CATEGORY_OPENABLE);
            i.setType("image/*");
            i.addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION);
            startActivityForResult(Intent.createChooser(i, "选一张带码的照片"), REQ_PICK);
        } catch (Exception e) {
            Ui.toast(this, "打不开相册：" + e.getMessage());
        }
    }

    /** 在系统相册里占一行，相机把全分辨率照片直接写进去。 */
    private Uri createImageRow() {
        try {
            ContentValues v = new ContentValues();
            v.put(MediaStore.Images.Media.DISPLAY_NAME,
                    "SCAN_" + System.currentTimeMillis() + ".jpg");
            v.put(MediaStore.Images.Media.MIME_TYPE, "image/jpeg");
            if (android.os.Build.VERSION.SDK_INT >= 29) {
                v.put(MediaStore.Images.Media.RELATIVE_PATH,
                        Environment.DIRECTORY_PICTURES + "/HeaderScan");
            }
            return getContentResolver().insert(
                    MediaStore.Images.Media.EXTERNAL_CONTENT_URI, v);
        } catch (Exception e) {
            return null;
        }
    }

    private void discardPending() {
        Uri u = pendingPhoto;
        pendingPhoto = null;
        if (u == null) return;
        try { getContentResolver().delete(u, null, null); } catch (Exception ignored) {}
    }

    @Override
    protected void onActivityResult(int req, int result, Intent data) {
        super.onActivityResult(req, result, data);
        if (req == REQ_PHOTO) {
            Uri shot = pendingPhoto;
            pendingPhoto = null;
            if (result != RESULT_OK) {
                if (shot != null) {
                    try { getContentResolver().delete(shot, null, null); }
                    catch (Exception ignored) {}
                }
                return;
            }
            // 我们给了 EXTRA_OUTPUT，全分辨率照片就在 shot 里；相机没按约定写盘时才退回它回传的 Uri
            Uri uri = shot != null ? shot
                    : (data != null && data.getData() != null ? data.getData() : null);
            if (uri == null) return;
            decodeUri(uri, true);
            return;
        }
        if (req == REQ_PICK) {
            if (result != RESULT_OK || data == null || data.getData() == null) return;
            decodeUri(data.getData(), false);
        }
    }

    @Override
    public void onRequestPermissionsResult(int req, String[] perms, int[] grants) {
        super.onRequestPermissionsResult(req, perms, grants);
        if (req != REQ_CAMERA_PERM) return;
        if (grants.length > 0
                && grants[0] == android.content.pm.PackageManager.PERMISSION_GRANTED) {
            startBackground();
            if (preview != null && preview.isAvailable()) openCamera();
            else startSystemCamera();
        } else {
            setTip("没给相机权限：可用「从相册选一张」或扫码枪", false);
            Ui.toast(this, "没给相机权限：可以用「从相册选一张」或扫码枪");
        }
    }

    // ==================== 图片解码（拍照 / 相册 / 外部打开） ====================

    private void decodeUri(Uri uri, boolean dropAfter) {
        Ui.toast(this, "正在识别…");
        new Thread(() -> {
            Bitmap bm = loadBitmap(uri, MAX_SIDE);
            String code = bm == null ? null : decodeAll(bm);
            if (dropAfter) dropRow(uri);   // 扫码照片不留相册
            final String found = code;
            runOnUiThread(() -> {
                if (found == null || found.trim().isEmpty()) {
                    if (bm != null && !bm.isRecycled()) bm.recycle();
                    Ui.toast(ScanActivity.this,
                            "这张没认出码：试试用上面的实时预览对准扫，或用扫码枪输入");
                    return;
                }
                lastShot = bm;
                deliver(found, "PHOTO");
            });
        }, "scan-decode").start();
    }

    private void dropRow(Uri uri) {
        try { getContentResolver().delete(uri, null, null); } catch (Exception ignored) {}
    }

    private Bitmap loadBitmap(Uri uri, int maxSide) {
        try {
            BitmapFactory.Options bounds = new BitmapFactory.Options();
            bounds.inJustDecodeBounds = true;
            try (InputStream in = getContentResolver().openInputStream(uri)) {
                BitmapFactory.decodeStream(in, null, bounds);
            }
            if (bounds.outWidth <= 0 || bounds.outHeight <= 0) return null;
            int sample = 1;
            while (bounds.outWidth / sample > maxSide || bounds.outHeight / sample > maxSide) {
                sample *= 2;
            }
            BitmapFactory.Options opt = new BitmapFactory.Options();
            opt.inSampleSize = sample;
            try (InputStream in = getContentResolver().openInputStream(uri)) {
                return BitmapFactory.decodeStream(in, null, opt);
            }
        } catch (Exception e) {
            return null;
        }
    }

    /** 0° / 90° / 270° / 180° 依次试：1D 条码拍歪了只有转正才能认。 */
    private String decodeAll(Bitmap bm) {
        for (int deg : new int[]{0, 90, 270, 180}) {
            Bitmap cur = deg == 0 ? bm : rotate(bm, deg);
            String s = decodeOnce(cur);
            if (deg != 0 && cur != null && !cur.isRecycled()) cur.recycle();
            if (s != null && !s.trim().isEmpty()) return s;
        }
        return null;
    }

    private String decodeOnce(Bitmap bm) {
        if (bm == null || bm.isRecycled()) return null;
        int w = bm.getWidth(), h = bm.getHeight();
        if (w <= 0 || h <= 0) return null;
        try {
            int[] pixels = new int[w * h];
            bm.getPixels(pixels, 0, w, 0, 0, w, h);
            RGBLuminanceSource src = new RGBLuminanceSource(w, h, pixels);
            return decoder.decode(new BinaryBitmap(new HybridBinarizer(src)), hints).getText();
        } catch (ReaderException e) {
            return null;
        } catch (Exception e) {
            return null;
        } finally {
            decoder.reset();
        }
    }

    private Bitmap rotate(Bitmap src, int deg) {
        try {
            Matrix m = new Matrix();
            m.postRotate(deg);
            return Bitmap.createBitmap(src, 0, 0, src.getWidth(), src.getHeight(), m, true);
        } catch (Exception e) {
            return null;
        }
    }

    // ==================== 结果确认 ====================

    /** src：LIVE 实时预览 / PHOTO 拍照·相册 / MANUAL 手输·扫码枪。 */
    private void deliver(String code, String src) {
        if (delivered) return;
        String s = code == null ? "" : code.trim();
        if (s.isEmpty()) {
            Ui.toast(this, "请先把码对准镜头，或输入物联ID");
            return;
        }
        delivered = true;
        showingResult = true;
        pendingCode = s;
        pendingMethod = "MANUAL".equals(src) ? "MANUAL" : "CAMERA";
        pendingSource = "LIVE".equals(src) ? "实时预览"
                : ("PHOTO".equals(src) ? "拍照 / 相册识别" : "手输 / 扫码枪");
        closeCamera();   // 结果页不看预览，先关掉省电
        // 扫码枪的回车 / 键盘的「完成」会紧跟着一个 key-up，如果焦点还留在原来那个按钮上，
        // 结果页刚建好就被这一下"顺手"点掉（表现为没看确认页就回到上一屏）。先收键盘、清焦点。
        hideKeyboard();
        if (getCurrentFocus() != null) getCurrentFocus().clearFocus();

        Map<String, String> hit = Db.get(this).lookup(s);
        screen.body.removeAllViews();

        LinearLayout card = Ui.card(this);
        card.addView(Ui.section(this, "扫到了这个编号"));
        if (lastShot != null && !lastShot.isRecycled()) {
            ImageView thumb = new ImageView(this);
            thumb.setImageBitmap(lastShot);
            // FIT_CENTER：照片多半不是 2:1，用 CENTER_CROP 会把上下（或左右）裁掉
            thumb.setScaleType(ImageView.ScaleType.FIT_CENTER);
            thumb.setAdjustViewBounds(true);
            thumb.setBackground(Ui.round(this,
                    getResources().getColor(R.color.window_bg), 10, R.color.line, 1));
            LinearLayout.LayoutParams tp = new LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT, Ui.dp(this, 220));
            tp.bottomMargin = Ui.dp(this, 12);
            thumb.setLayoutParams(tp);
            card.addView(thumb);
        }
        TextView codeText = Ui.text(this, s, 24, R.color.brand);
        codeText.setTypeface(null, android.graphics.Typeface.BOLD);
        codeText.setPadding(0, Ui.dp(this, 6), 0, Ui.dp(this, 10));
        card.addView(codeText);
        card.addView(Ui.text(this, "用途：" + Schema.purposeLabel(purpose)
                + "   ·   来源：" + pendingSource, 12, R.color.text_sub));
        card.addView(Ui.text(this, hit == null
                ? "台账里还没有这个编号：可以直接登记新机器，或补录上系统前已出货的老机器。"
                : "查到了这台机器：" + hit.getOrDefault("iot_id", "")
                + "（" + Schema.matchLabel(hit.getOrDefault("match_type", "")) + "）"
                + "\n当前状态：" + Schema.statusLabel(hit.get("status")), 14, R.color.text_main));
        screen.body.addView(card);

        screen.body.addView(Ui.heroButton(this, "用这个编号", "确认后回到刚才的流程",
                R.color.brand, R.color.surface, v -> confirmResult()));

        LinearLayout row = Ui.buttonRow(this);
        row.addView(Ui.button(this, "重新扫", R.color.brand_pale, R.color.brand,
                v -> renderForm("")));
        row.addView(Ui.button(this, "改一下编号", R.color.warn_pale, R.color.warn,
                v -> renderForm(pendingCode)));
        screen.body.addView(row);
    }

    private void hideKeyboard() {
        try {
            android.view.inputmethod.InputMethodManager imm =
                    (android.view.inputmethod.InputMethodManager)
                            getSystemService(Context.INPUT_METHOD_SERVICE);
            if (imm != null && getCurrentFocus() != null) {
                imm.hideSoftInputFromWindow(getCurrentFocus().getWindowToken(), 0);
            }
        } catch (Exception ignored) {}
    }

    private void recycleLastShot() {
        if (lastShot != null && !lastShot.isRecycled()) lastShot.recycle();
        lastShot = null;
    }

    /** 确认使用：统一留痕（命中/未命中都写 scan_log），把编号与命中信息回传给调用方。 */
    private void confirmResult() {
        if (pendingCode.isEmpty()) return;
        Map<String, String> hit = Db.get(this).logScan(pendingCode, purpose, pendingMethod);
        Intent i = new Intent();
        i.putExtra(EXTRA_IOT_ID, pendingCode);
        i.putExtra(EXTRA_MATCH_TYPE, hit.getOrDefault("match_type", Schema.M_NONE));
        i.putExtra(EXTRA_RESULT, hit.getOrDefault("result", "MISS"));
        i.putExtra(EXTRA_DEVICE_ID, hit.getOrDefault("device_id", ""));
        i.putExtra(EXTRA_CURRENT_IOT, hit.getOrDefault("current_iot_id", ""));
        setResult(RESULT_OK, i);
        finish();
    }

    // ==================== 生命周期 ====================

    @Override protected void onPause() {
        closeCamera();
        stopBackground();
        super.onPause();
    }

    @Override protected void onResume() {
        super.onResume();
        if (!showingResult) {
            startBackground();
            if (preview != null && preview.isAvailable() && hasCameraPermission()) openCamera();
        }
    }

    @Override
    protected void onDestroy() {
        recycleLastShot();
        super.onDestroy();
    }
}
