package com.ananda.idcamera;

import android.content.Context;
import android.graphics.Bitmap;

import java.io.ByteArrayOutputStream;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.util.List;

/** Android wrapper: loads the PaddleOCR models from assets/paddle once, reads a Bitmap. */
final class PaddleOcr {
    private static PaddleCore core;
    private static String error;
    private PaddleOcr() {}

    static synchronized String error() { return error; }

    private static byte[] asset(Context c, String name) throws Exception {
        try (InputStream in = c.getAssets().open(name)) {
            ByteArrayOutputStream bo = new ByteArrayOutputStream();
            byte[] buf = new byte[65536]; int n;
            while ((n = in.read(buf)) > 0) bo.write(buf, 0, n);
            return bo.toByteArray();
        }
    }

    private static synchronized PaddleCore get(Context c) {
        if (core != null || error != null) return core;
        try {
            PaddleCore p = new PaddleCore(asset(c, "paddle/det.onnx"));
            p.addRecognizer("en", asset(c, "paddle/en_rec.onnx"), PaddlePost.parseDict(new String(asset(c, "paddle/en_dict.txt"), StandardCharsets.UTF_8)));
            p.addRecognizer("ta", asset(c, "paddle/ta_rec.onnx"), PaddlePost.parseDict(new String(asset(c, "paddle/ta_dict.txt"), StandardCharsets.UTF_8)));
            core = p;
        } catch (Throwable t) {
            error = "PaddleOCR not available (" + t.getClass().getSimpleName() + ": " + t.getMessage() + ")";
        }
        return core;
    }

    /** @return lines, or null when PaddleOCR could not be used. */
    static List<String> read(Context c, Bitmap src) {
        PaddleCore p = get(c);
        if (p == null) return null;
        try {
            Bitmap b = Math.max(src.getWidth(), src.getHeight()) > 1800 ? ImageUtil.scaleLongEdge(src, 1800) : src;
            int w = b.getWidth(), h = b.getHeight();
            int[] px = new int[w * h];
            b.getPixels(px, 0, w, 0, 0, w, h);
            synchronized (PaddleOcr.class) { return p.read(px, w, h); }
        } catch (Throwable t) {
            return null;
        }
    }
}
