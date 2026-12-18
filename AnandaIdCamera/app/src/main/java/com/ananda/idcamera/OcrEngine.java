package com.ananda.idcamera;

import android.content.Context;
import android.graphics.Bitmap;
import android.graphics.Rect;

import com.google.android.gms.tasks.Tasks;
import com.google.mlkit.vision.barcode.BarcodeScanner;
import com.google.mlkit.vision.barcode.BarcodeScannerOptions;
import com.google.mlkit.vision.barcode.BarcodeScanning;
import com.google.mlkit.vision.barcode.common.Barcode;
import com.google.mlkit.vision.common.InputImage;
import com.google.mlkit.vision.text.Text;
import com.google.mlkit.vision.text.TextRecognition;
import com.google.mlkit.vision.text.TextRecognizer;
import com.google.mlkit.vision.text.latin.TextRecognizerOptions;
import com.googlecode.tesseract.android.TessBaseAPI;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.Comparator;
import java.util.List;

/**
 * Reads one ID photo: QR code (ML Kit), English text (ML Kit), English + Tamil text (Tesseract).
 * Must be called on a background thread.
 */
final class OcrEngine {
    static final class Result {
        String qr = "";
        List<String> mlLines = new ArrayList<>();
        List<String> tessLines = new ArrayList<>();
        Bitmap upright;            // the photo, rotated so the text reads normally
        String warning = "";
    }

    private static TessBaseAPI tess;
    private static boolean tessReady;

    private OcrEngine() {}

    static Result run(Context ctx, Bitmap original) {
        Result r = new Result();
        // 1. Which way up is the card? Keep the rotation that yields the most text.
        int[] rots = {0, 90, 270, 180};
        int bestRot = 0, bestLen = -1;
        List<String> bestLines = new ArrayList<>();
        for (int rot : rots) {
            Bitmap b = ImageUtil.rotate(original, rot);
            List<String> lines = mlText(b);
            int len = letters(lines);
            if (len > bestLen) { bestLen = len; bestRot = rot; bestLines = lines; }
            if (rot == 0 && len >= 60) break;           // clearly readable as it is
            if (len >= 120) break;
        }
        r.upright = ImageUtil.rotate(original, bestRot);
        r.mlLines = bestLines;

        // 2. QR code (secure Aadhaar QR is dense — try the whole picture, then enlarged parts)
        r.qr = findQr(r.upright);

        // 3. PaddleOCR (PP-OCRv5, English + Tamil) — the main reader for all text incl. Tamil
        List<String> paddle = PaddleOcr.read(ctx, r.upright);
        if (paddle != null && !paddle.isEmpty()) { r.tessLines = paddle; return r; }
        if (PaddleOcr.error() != null) r.warning = PaddleOcr.error() + " — using Tesseract";

        // 4. Fallback: Tesseract English + Tamil
        String problem = TessData.ensure(ctx);
        if (problem != null) {
            r.warning = (r.warning.isEmpty() ? "" : r.warning + "; ") + "Tamil reading unavailable: " + problem;
        } else {
            try { r.tessLines = tesseract(ctx, ImageUtil.forTesseract(r.upright)); }
            catch (Throwable t) { r.warning = "Tamil reading failed: " + t.getClass().getSimpleName(); }
        }
        return r;
    }

    private static int letters(List<String> lines) {
        int n = 0;
        for (String l : lines) for (int i = 0; i < l.length(); i++) if (Character.isLetterOrDigit(l.charAt(i))) n++;
        return n;
    }

    // ------------------------------------------------------------------ ML Kit text
    private static List<String> mlText(Bitmap b) {
        final List<int[]> rows = new ArrayList<>();
        final List<String> texts = new ArrayList<>();
        TextRecognizer rec = TextRecognition.getClient(TextRecognizerOptions.DEFAULT_OPTIONS);
        try {
            Text t = Tasks.await(rec.process(InputImage.fromBitmap(b, 0)));
            for (Text.TextBlock block : t.getTextBlocks()) {
                for (Text.Line line : block.getLines()) {
                    Rect bb = line.getBoundingBox();
                    rows.add(new int[]{bb == null ? 0 : bb.centerY(), bb == null ? 0 : bb.left, texts.size()});
                    texts.add(line.getText());
                }
            }
        } catch (Exception e) {
            return new ArrayList<>();
        } finally { rec.close(); }
        // reading order: top to bottom, then left to right
        Collections.sort(rows, new Comparator<int[]>() {
            public int compare(int[] a, int[] c) { return a[0] != c[0] ? Integer.compare(a[0], c[0]) : Integer.compare(a[1], c[1]); }
        });
        List<String> out = new ArrayList<>();
        for (int[] r : rows) out.add(texts.get(r[2]));
        return out;
    }

    // ------------------------------------------------------------------ QR
    private static String findQr(Bitmap full) {
        String q = scanQr(full);
        if (!q.isEmpty()) return q;
        int w = full.getWidth(), h = full.getHeight();
        Bitmap[] parts = {
            Bitmap.createBitmap(full, w / 2, h / 2, w - w / 2, h - h / 2),   // bottom-right
            Bitmap.createBitmap(full, w / 2, 0, w - w / 2, h),               // right half
            Bitmap.createBitmap(full, 0, h / 2, w, h - h / 2),               // bottom half
            Bitmap.createBitmap(full, 0, 0, w / 2, h),                       // left half
        };
        for (Bitmap p : parts) {
            q = scanQr(p);
            if (!q.isEmpty()) return q;
            Bitmap up = ImageUtil.scaleLongEdge(p, Math.min(3600, Math.max(p.getWidth(), p.getHeight()) * 2));
            q = scanQr(up);
            if (!q.isEmpty()) return q;
        }
        return "";
    }

    private static String scanQr(Bitmap b) {
        BarcodeScanner sc = BarcodeScanning.getClient(new BarcodeScannerOptions.Builder().setBarcodeFormats(Barcode.FORMAT_QR_CODE).build());
        try {
            List<Barcode> res = Tasks.await(sc.process(InputImage.fromBitmap(b, 0)));
            String best = "";
            for (Barcode c : res) { String v = c.getRawValue(); if (v != null && v.length() > best.length()) best = v; }
            return best;
        } catch (Exception e) { return ""; }
        finally { sc.close(); }
    }

    // ------------------------------------------------------------------ Tesseract
    private static synchronized List<String> tesseract(Context ctx, Bitmap b) {
        if (tess == null || !tessReady) {
            tess = new TessBaseAPI();
            tessReady = tess.init(TessData.root(ctx).getAbsolutePath(), "eng+tam");
            if (!tessReady) { tess.recycle(); tess = null; throw new IllegalStateException("tesseract init"); }
            tess.setPageSegMode(TessBaseAPI.PageSegMode.PSM_AUTO);
        }
        tess.setImage(b);
        String text = tess.getUTF8Text();
        tess.clear();
        if (text == null) return new ArrayList<>();
        return new ArrayList<>(Arrays.asList(text.split("\\r?\\n")));
    }
}
