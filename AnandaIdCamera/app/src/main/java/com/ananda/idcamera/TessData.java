package com.ananda.idcamera;

import android.content.Context;

import java.io.File;
import java.io.FileOutputStream;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.HttpURLConnection;
import java.net.URL;

/** Makes sure eng.traineddata and tam.traineddata are in filesDir/tessdata (from the APK, or downloaded once). */
final class TessData {
    private TessData() {}
    private static final String BASE = "https://github.com/tesseract-ocr/tessdata_fast/raw/main/";
    private static final String[] LANGS = {"eng", "tam"};

    static File root(Context c) { return c.getFilesDir(); }

    /** @return null when ready, otherwise a readable problem. */
    static synchronized String ensure(Context c) {
        File dir = new File(root(c), "tessdata");
        dir.mkdirs();
        StringBuilder problem = new StringBuilder();
        for (String lang : LANGS) {
            File f = new File(dir, lang + ".traineddata");
            if (f.exists() && f.length() > 100000) continue;
            if (copyFromAssets(c, lang + ".traineddata", f)) continue;
            String err = download(BASE + lang + ".traineddata", f);
            if (err != null) problem.append(lang).append(": ").append(err).append(' ');
        }
        return problem.length() == 0 ? null : problem.toString().trim();
    }

    private static boolean copyFromAssets(Context c, String name, File dest) {
        try (InputStream in = c.getAssets().open("tessdata/" + name); OutputStream out = new FileOutputStream(dest)) {
            byte[] buf = new byte[65536]; int n;
            while ((n = in.read(buf)) > 0) out.write(buf, 0, n);
            return dest.length() > 100000;
        } catch (Exception e) { dest.delete(); return false; }
    }

    private static String download(String url, File dest) {
        File tmp = new File(dest.getPath() + ".part");
        try {
            HttpURLConnection h = (HttpURLConnection) new URL(url).openConnection();
            h.setConnectTimeout(15000); h.setReadTimeout(60000); h.setInstanceFollowRedirects(true);
            if (h.getResponseCode() != 200) return "download failed (HTTP " + h.getResponseCode() + ")";
            try (InputStream in = h.getInputStream(); OutputStream out = new FileOutputStream(tmp)) {
                byte[] buf = new byte[65536]; int n;
                while ((n = in.read(buf)) > 0) out.write(buf, 0, n);
            }
            if (tmp.length() < 100000 || !tmp.renameTo(dest)) { tmp.delete(); return "bad download"; }
            return null;
        } catch (Exception e) { tmp.delete(); return "no internet to download (" + e.getClass().getSimpleName() + ")"; }
    }
}
