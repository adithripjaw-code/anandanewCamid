package com.ananda.idcamera;

import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.graphics.Matrix;

import java.io.ByteArrayOutputStream;

/** Bitmap helpers (Android). */
final class ImageUtil {
    private ImageUtil() {}

    /** Decode a JPEG, applying the camera's rotation, with the long edge capped at maxEdge. */
    static Bitmap decode(byte[] jpeg, int rotationDegrees, int maxEdge) {
        BitmapFactory.Options o = new BitmapFactory.Options();
        o.inJustDecodeBounds = true;
        BitmapFactory.decodeByteArray(jpeg, 0, jpeg.length, o);
        int sample = 1;
        while (Math.max(o.outWidth, o.outHeight) / sample > maxEdge * 1.5) sample *= 2;
        BitmapFactory.Options d = new BitmapFactory.Options();
        d.inSampleSize = sample;
        d.inPreferredConfig = Bitmap.Config.ARGB_8888;
        Bitmap b = BitmapFactory.decodeByteArray(jpeg, 0, jpeg.length, d);
        if (b == null) return null;
        return rotate(b, rotationDegrees);
    }

    static Bitmap rotate(Bitmap b, int degrees) {
        if (degrees % 360 == 0) return b;
        Matrix m = new Matrix();
        m.postRotate(degrees);
        return Bitmap.createBitmap(b, 0, 0, b.getWidth(), b.getHeight(), m, true);
    }

    static Bitmap scaleLongEdge(Bitmap b, int edge) {
        int longEdge = Math.max(b.getWidth(), b.getHeight());
        if (longEdge == edge) return b;
        float k = (float) edge / longEdge;
        return Bitmap.createScaledBitmap(b, Math.max(1, Math.round(b.getWidth() * k)), Math.max(1, Math.round(b.getHeight() * k)), true);
    }

    static byte[] toJpeg(Bitmap b, int maxEdge, int quality) {
        Bitmap s = Math.max(b.getWidth(), b.getHeight()) > maxEdge ? scaleLongEdge(b, maxEdge) : b;
        ByteArrayOutputStream bo = new ByteArrayOutputStream();
        s.compress(Bitmap.CompressFormat.JPEG, quality, bo);
        return bo.toByteArray();
    }

    /** Grey-scale + contrast stretch (2nd..98th percentile) at a size Tesseract likes. Helps with glossy, faded or low-light cards. */
    static Bitmap forTesseract(Bitmap src) {
        Bitmap b = scaleLongEdge(src, 2400);
        int w = b.getWidth(), h = b.getHeight();
        int[] px = new int[w * h];
        b.getPixels(px, 0, w, 0, 0, w, h);
        int[] hist = new int[256];
        for (int i = 0; i < px.length; i++) {
            int c = px[i];
            int g = (int) (0.299f * ((c >> 16) & 255) + 0.587f * ((c >> 8) & 255) + 0.114f * (c & 255));
            px[i] = g; hist[g]++;
        }
        int total = px.length, lo = 0, hi = 255, acc = 0;
        for (int i = 0; i < 256; i++) { acc += hist[i]; if (acc >= total * 0.02) { lo = i; break; } }
        acc = 0;
        for (int i = 255; i >= 0; i--) { acc += hist[i]; if (acc >= total * 0.02) { hi = i; break; } }
        if (hi - lo < 20) { lo = 0; hi = 255; }
        float k = 255f / (hi - lo);
        for (int i = 0; i < px.length; i++) {
            int v = Math.min(255, Math.max(0, Math.round((px[i] - lo) * k)));
            px[i] = 0xFF000000 | (v << 16) | (v << 8) | v;
        }
        Bitmap out = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888);
        out.setPixels(px, 0, w, 0, 0, w, h);
        return out;
    }
}
