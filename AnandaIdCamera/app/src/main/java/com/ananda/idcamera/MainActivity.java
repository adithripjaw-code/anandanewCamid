package com.ananda.idcamera;

import android.Manifest;
import android.app.AlertDialog;
import android.content.SharedPreferences;
import android.content.pm.PackageManager;
import android.graphics.Bitmap;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.Paint;
import android.graphics.RectF;
import android.os.Build;
import android.os.Bundle;
import android.text.InputType;
import android.view.Gravity;
import android.view.MotionEvent;
import android.view.View;
import android.view.ViewGroup;
import android.widget.Button;
import android.widget.EditText;
import android.widget.FrameLayout;
import android.widget.HorizontalScrollView;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.ProgressBar;
import android.widget.ScrollView;
import android.widget.TextView;
import android.widget.Toast;

import androidx.annotation.NonNull;
import androidx.appcompat.app.AppCompatActivity;
import androidx.camera.core.Camera;
import androidx.camera.core.CameraSelector;
import androidx.camera.core.FocusMeteringAction;
import androidx.camera.core.ImageCapture;
import androidx.camera.core.ImageCaptureException;
import androidx.camera.core.ImageProxy;
import androidx.camera.core.MeteringPoint;
import androidx.camera.core.Preview;
import androidx.camera.lifecycle.ProcessCameraProvider;
import androidx.camera.view.PreviewView;
import androidx.core.app.ActivityCompat;
import androidx.core.content.ContextCompat;

import com.google.common.util.concurrent.ListenableFuture;

import java.nio.ByteBuffer;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;

/** One screen: connection status, camera, thumbnails of the photos taken, detected details, Send. */
public class MainActivity extends AppCompatActivity {

    private static final class Shot {
        String side; byte[] jpeg; Bitmap thumb; IdFields fields; String qr = ""; String warning = "";
    }

    private final ExecutorService bg = Executors.newFixedThreadPool(2);
    private final ExecutorService single = Executors.newSingleThreadExecutor();   // OCR runs one at a time
    private final List<Shot> shots = new java.util.concurrent.CopyOnWriteArrayList<>();
    private SharedPreferences prefs;

    private PreviewView previewView;
    private ImageCapture imageCapture;
    private Camera camera;
    private boolean torch;

    private TextView statusView, summaryView, hintView;
    private LinearLayout thumbRow;
    private Button captureBtn, sendBtn, clearBtn, torchBtn;
    private ProgressBar busyBar;

    private volatile String host = "";
    private volatile boolean busy;

    // =================================================================== UI
    @Override protected void onCreate(Bundle b) {
        super.onCreate(b);
        prefs = getSharedPreferences("idcam", MODE_PRIVATE);
        host = prefs.getString("host", "");
        buildUi();
        if (ContextCompat.checkSelfPermission(this, Manifest.permission.CAMERA) == PackageManager.PERMISSION_GRANTED) startCamera();
        else ActivityCompat.requestPermissions(this, new String[]{Manifest.permission.CAMERA}, 11);
        // fetch the Tamil/English OCR data in the background the first time
        bg.execute(() -> { String p = TessData.ensure(getApplicationContext()); if (p != null) runOnUiThread(() -> toast("Tamil data missing: " + p)); });
    }

    @Override protected void onResume() { super.onResume(); connect(false); }

    @Override protected void onDestroy() { super.onDestroy(); bg.shutdownNow(); single.shutdownNow(); }

    @Override public void onRequestPermissionsResult(int rc, @NonNull String[] p, @NonNull int[] r) {
        super.onRequestPermissionsResult(rc, p, r);
        if (rc == 11 && r.length > 0 && r[0] == PackageManager.PERMISSION_GRANTED) startCamera();
        else if (rc == 11) setStatus("Camera permission is needed to photograph IDs.", false);
    }

    private int dp(int v) { return Math.round(v * getResources().getDisplayMetrics().density); }

    private Button button(String text, int bg, int fg) {
        Button bt = new Button(this);
        bt.setText(text); bt.setAllCaps(false); bt.setTextColor(fg); bt.setBackgroundColor(bg);
        bt.setPadding(dp(10), dp(8), dp(10), dp(8));
        return bt;
    }

    private void buildUi() {
        LinearLayout root = new LinearLayout(this);
        root.setOrientation(LinearLayout.VERTICAL);
        root.setBackgroundColor(Color.parseColor("#0F1B33"));

        // --- top bar
        LinearLayout top = new LinearLayout(this);
        top.setOrientation(LinearLayout.HORIZONTAL);
        top.setGravity(Gravity.CENTER_VERTICAL);
        top.setPadding(dp(12), dp(8), dp(8), dp(8));
        statusView = new TextView(this);
        statusView.setTextColor(Color.WHITE); statusView.setTextSize(14);
        top.addView(statusView, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1));
        Button conn = button("Connect", Color.parseColor("#2A4A80"), Color.WHITE);
        conn.setOnClickListener(v -> connect(true));
        Button addr = button("PC address", Color.parseColor("#2A4A80"), Color.WHITE);
        addr.setOnClickListener(v -> askAddress());
        top.addView(conn); top.addView(addr);
        root.addView(top);

        // --- camera area
        FrameLayout cam = new FrameLayout(this);
        previewView = new PreviewView(this);
        previewView.setScaleType(PreviewView.ScaleType.FIT_CENTER);
        cam.addView(previewView, new FrameLayout.LayoutParams(-1, -1));
        cam.addView(new GuideView(), new FrameLayout.LayoutParams(-1, -1));
        hintView = new TextView(this);
        hintView.setTextColor(Color.WHITE); hintView.setBackgroundColor(0x99000000); hintView.setPadding(dp(10), dp(6), dp(10), dp(6));
        hintView.setTextSize(14);
        FrameLayout.LayoutParams hp = new FrameLayout.LayoutParams(-2, -2, Gravity.TOP | Gravity.CENTER_HORIZONTAL);
        hp.topMargin = dp(10);
        cam.addView(hintView, hp);
        busyBar = new ProgressBar(this);
        busyBar.setVisibility(View.GONE);
        cam.addView(busyBar, new FrameLayout.LayoutParams(dp(56), dp(56), Gravity.CENTER));
        previewView.setOnTouchListener((v, ev) -> {
            if (ev.getAction() == MotionEvent.ACTION_UP && camera != null) {
                MeteringPoint pt = previewView.getMeteringPointFactory().createPoint(ev.getX(), ev.getY());
                camera.getCameraControl().startFocusAndMetering(new FocusMeteringAction.Builder(pt).setAutoCancelDuration(4, TimeUnit.SECONDS).build());
                v.performClick();
            }
            return true;
        });
        root.addView(cam, new LinearLayout.LayoutParams(-1, 0, 1));

        // --- thumbnails + details
        HorizontalScrollView hs = new HorizontalScrollView(this);
        thumbRow = new LinearLayout(this);
        thumbRow.setOrientation(LinearLayout.HORIZONTAL);
        thumbRow.setPadding(dp(8), dp(6), dp(8), dp(2));
        hs.addView(thumbRow);
        root.addView(hs, new LinearLayout.LayoutParams(-1, dp(86)));

        ScrollView sv = new ScrollView(this);
        summaryView = new TextView(this);
        summaryView.setTextColor(Color.parseColor("#DCE6F5")); summaryView.setTextSize(13);
        summaryView.setPadding(dp(12), dp(4), dp(12), dp(4));
        sv.addView(summaryView);
        root.addView(sv, new LinearLayout.LayoutParams(-1, dp(120)));

        // --- buttons
        LinearLayout row = new LinearLayout(this);
        row.setOrientation(LinearLayout.HORIZONTAL);
        row.setPadding(dp(8), dp(4), dp(8), dp(10));
        torchBtn = button("Light", Color.parseColor("#2A4A80"), Color.WHITE);
        torchBtn.setOnClickListener(v -> { torch = !torch; if (camera != null) camera.getCameraControl().enableTorch(torch); });
        captureBtn = button("Take photo", Color.parseColor("#C8892B"), Color.BLACK);
        captureBtn.setTextSize(16);
        captureBtn.setOnClickListener(v -> capture());
        sendBtn = button("Send to PC", Color.parseColor("#1E8E5A"), Color.WHITE);
        sendBtn.setOnClickListener(v -> send());
        clearBtn = button("Clear", Color.parseColor("#6B3030"), Color.WHITE);
        clearBtn.setOnClickListener(v -> clearAll());
        row.addView(torchBtn, new LinearLayout.LayoutParams(0, -2, 0.8f));
        row.addView(captureBtn, new LinearLayout.LayoutParams(0, dp(52), 1.6f));
        row.addView(sendBtn, new LinearLayout.LayoutParams(0, -2, 1.2f));
        row.addView(clearBtn, new LinearLayout.LayoutParams(0, -2, 0.8f));
        root.addView(row);

        setContentView(root);
        refreshUi();
    }

    /** Card-shaped guide (85.6 x 54 mm = 1.585:1) drawn over the preview. */
    private final class GuideView extends View {
        private final Paint p = new Paint(Paint.ANTI_ALIAS_FLAG);
        GuideView() { super(MainActivity.this); p.setStyle(Paint.Style.STROKE); p.setStrokeWidth(dp(3)); p.setColor(0xCCFFFFFF); setClickable(false); }
        @Override protected void onDraw(Canvas c) {
            float w = getWidth() * 0.92f, h = w / 1.585f;
            if (h > getHeight() * 0.9f) { h = getHeight() * 0.9f; w = h * 1.585f; }
            float l = (getWidth() - w) / 2, t = (getHeight() - h) / 2;
            c.drawRoundRect(new RectF(l, t, l + w, t + h), dp(14), dp(14), p);
        }
        @Override public boolean onTouchEvent(MotionEvent e) { return false; }
    }

    private void setStatus(String s, boolean ok) {
        runOnUiThread(() -> { statusView.setText(s); statusView.setTextColor(ok ? Color.parseColor("#7CE0A8") : Color.parseColor("#FFB38A")); });
    }

    private void toast(String s) { Toast.makeText(this, s, Toast.LENGTH_LONG).show(); }

    private void refreshUi() {
        runOnUiThread(() -> {
            String next = shots.isEmpty() ? "front side" : shots.size() == 1 ? "back side (or tap Send if there is no back)" : "another photo";
            hintView.setText(shots.isEmpty() ? "Fit the ID inside the frame — photograph the FRONT" : "Photograph the " + next);
            captureBtn.setText(shots.isEmpty() ? "Take photo (front)" : shots.size() == 1 ? "Take photo (back)" : "Take another");
            captureBtn.setEnabled(!busy); sendBtn.setEnabled(!busy && !shots.isEmpty()); clearBtn.setEnabled(!busy && !shots.isEmpty());
            busyBar.setVisibility(busy ? View.VISIBLE : View.GONE);
            thumbRow.removeAllViews();
            for (Shot s : shots) {
                ImageView iv = new ImageView(this);
                iv.setImageBitmap(s.thumb); iv.setAdjustViewBounds(true);
                LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(-2, dp(74)); lp.rightMargin = dp(8);
                thumbRow.addView(iv, lp);
            }
            summaryView.setText(summaryText());
        });
    }

    private IdFields combined() {
        IdFields all = new IdFields();
        for (Shot s : shots) all.mergeFrom(s.fields);
        return all;
    }

    private String qr() { for (Shot s : shots) if (!s.qr.isEmpty()) return s.qr; return ""; }

    private String summaryText() {
        if (shots.isEmpty()) return "No photos yet.";
        IdFields f = combined();
        StringBuilder sb = new StringBuilder();
        sb.append("ID: ").append(f.idType.isEmpty() ? "?" : f.idType);
        if (!f.idNumber.isEmpty()) sb.append("  ").append(f.idType.equals("Aadhaar") ? "XXXX XXXX " + f.idNumber.substring(Math.max(0, f.idNumber.length() - 4)) : f.idNumber);
        sb.append(qr().isEmpty() ? "" : "   ✔ QR read");
        sb.append("\nName: ").append(f.name.isEmpty() ? "—" : f.name);
        if (!f.nameTamil.isEmpty()) sb.append("  (").append(f.nameTamil).append(")");
        sb.append("\nAddress: ").append(f.address.isEmpty() ? "—" : f.address);
        if (!f.addressTamil.isEmpty()) sb.append("\nமுகவரி: ").append(f.addressTamil);
        for (Shot s : shots) if (!s.warning.isEmpty()) sb.append("\n⚠ ").append(s.warning);
        sb.append("\nThe PC lets you correct everything before it is saved.");
        return sb.toString();
    }

    // =================================================================== camera
    private void startCamera() {
        final ListenableFuture<ProcessCameraProvider> fut = ProcessCameraProvider.getInstance(this);
        fut.addListener(() -> {
            try {
                ProcessCameraProvider provider = fut.get();
                Preview preview = new Preview.Builder().build();
                preview.setSurfaceProvider(previewView.getSurfaceProvider());
                imageCapture = new ImageCapture.Builder().setCaptureMode(ImageCapture.CAPTURE_MODE_MAXIMIZE_QUALITY).build();
                provider.unbindAll();
                camera = provider.bindToLifecycle(this, CameraSelector.DEFAULT_BACK_CAMERA, preview, imageCapture);
            } catch (Exception e) { setStatus("Camera could not start: " + e.getMessage(), false); }
        }, ContextCompat.getMainExecutor(this));
    }

    private void capture() {
        if (imageCapture == null || busy) return;
        setBusy(true);
        imageCapture.takePicture(bg, new ImageCapture.OnImageCapturedCallback() {
            @Override public void onCaptureSuccess(@NonNull ImageProxy image) {
                final byte[] bytes; final int rot;
                try {
                    ByteBuffer buf = image.getPlanes()[0].getBuffer();
                    byte[] tmp = new byte[buf.remaining()]; buf.get(tmp);
                    bytes = tmp;
                    rot = image.getImageInfo().getRotationDegrees();
                } finally { image.close(); }
                single.execute(() -> process(bytes, rot));
            }
            @Override public void onError(@NonNull ImageCaptureException e) { setBusy(false); runOnUiThread(() -> toast("Photo failed: " + e.getMessage())); }
        });
    }

    private void setBusy(boolean b) { busy = b; refreshUi(); }

    /** Runs QR + OCR on one photo (background thread). */
    private void process(byte[] jpeg, int rotation) {
        try {
            Bitmap bmp = ImageUtil.decode(jpeg, rotation, 4000);
            if (bmp == null) throw new IllegalStateException("could not decode the photo");
            OcrEngine.Result r = OcrEngine.run(getApplicationContext(), bmp);
            Shot s = new Shot();
            s.side = shots.isEmpty() ? "front" : shots.size() == 1 ? "back" : "extra";
            s.jpeg = ImageUtil.toJpeg(r.upright, 2400, 88);
            s.thumb = ImageUtil.scaleLongEdge(r.upright, 240);
            s.qr = r.qr; s.warning = r.warning;
            s.fields = IdParser.parse(r.mlLines, r.tessLines);
            // The QR is more reliable than reading printed text, so tell the user when we have it.
            shots.add(s);
        } catch (Throwable t) {
            runOnUiThread(() -> toast("Could not read that photo: " + t.getMessage()));
        } finally { setBusy(false); }
    }

    private void clearAll() { shots.clear(); refreshUi(); }

    // =================================================================== PC link
    private void connect(final boolean userAsked) {
        setStatus("Looking for the PC…", false);
        bg.execute(() -> {
            String h = PcLink.discover(host, PcLink.PORT);
            if (h == null) {
                setStatus("PC not found. Plug in the USB cable, turn on USB tethering, and make sure Ananda FDMS is open.", false);
                return;
            }
            host = h; prefs.edit().putString("host", h).apply();
            if (prefs.getString("token", "").isEmpty()) { setStatus("PC found (" + h + ") — pairing needed", false); runOnUiThread(this::askPairCode); }
            else setStatus("Connected to PC " + h, true);
        });
    }

    private void askPairCode() {
        final EditText et = new EditText(this);
        et.setInputType(InputType.TYPE_CLASS_NUMBER); et.setHint("6-digit code");
        new AlertDialog.Builder(this)
            .setTitle("Pair with the PC")
            .setMessage("On the PC open Settings → Phone Camera and type the code shown there.")
            .setView(et)
            .setPositiveButton("Pair", (d, w) -> {
                final String code = et.getText().toString().trim();
                bg.execute(() -> {
                    try {
                        String name = (Build.MANUFACTURER + " " + Build.MODEL).trim();
                        String token = PcLink.pair(host, PcLink.PORT, code, name);
                        prefs.edit().putString("token", token).apply();
                        setStatus("Connected to PC " + host, true);
                    } catch (Exception e) { setStatus("Pairing failed: " + e.getMessage(), false); }
                });
            })
            .setNegativeButton("Cancel", null).show();
    }

    private void askAddress() {
        final EditText et = new EditText(this);
        et.setText(host); et.setHint("e.g. 192.168.42.2");
        new AlertDialog.Builder(this).setTitle("PC address").setMessage("Normally found automatically. Type it only if “Connect” fails.")
            .setView(et)
            .setPositiveButton("Use", (d, w) -> { host = et.getText().toString().trim(); prefs.edit().putString("host", host).apply(); connect(true); })
            .setNeutralButton("Forget pairing", (d, w) -> { prefs.edit().remove("token").apply(); connect(true); })
            .setNegativeButton("Cancel", null).show();
    }

    private void send() {
        if (shots.isEmpty() || busy) return;
        final String token = prefs.getString("token", "");
        if (token.isEmpty() || host.isEmpty()) { connect(true); toast("Connect to the PC first."); return; }
        setBusy(true);
        final List<PcLink.Image> imgs = new ArrayList<>();
        for (Shot s : shots) imgs.add(new PcLink.Image(s.side, s.jpeg));
        final IdFields f = combined(); final String q = qr();
        bg.execute(() -> {
            try {
                PcLink.send(host, PcLink.PORT, token, imgs, q, f);
                shots.clear();
                runOnUiThread(() -> toast("Sent to the PC ✔"));
            } catch (Exception e) {
                String m = String.valueOf(e.getMessage());
                runOnUiThread(() -> toast("Could not send: " + m));
                if (m.contains("pair")) prefs.edit().remove("token").apply();
                setStatus("Send failed — check the cable / that FDMS is open", false);
            } finally { setBusy(false); }
        });
    }
}
