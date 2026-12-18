package com.ananda.idcamera;

import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.List;

/**
 * PaddleOCR (PP-OCR) pre/post-processing in plain Java (no Android, no ONNX) so it can be tested on a PC.
 * Mirrors PaddleOCR: DB text detection post-process, CTC greedy decoding, BGR + mean/std normalisation.
 */
final class PaddlePost {
    private PaddlePost() {}

    static final class Box { int x, y, w, h; float score; Box(int x, int y, int w, int h, float s) { this.x = x; this.y = y; this.w = w; this.h = h; score = s; } }
    static final class Text { String text; float score; Text(String t, float s) { text = t; score = s; } }
    static final class Line { Box box; String text; float score; String model; }

    // ------------------------------------------------------------------ image -> tensor
    /** Bilinear sample of an ARGB image; returns {r,g,b}. */
    private static void sample(int[] px, int w, int h, float fx, float fy, float[] out) {
        if (fx < 0) fx = 0; if (fy < 0) fy = 0;
        if (fx > w - 1) fx = w - 1; if (fy > h - 1) fy = h - 1;
        int x0 = (int) fx, y0 = (int) fy, x1 = Math.min(x0 + 1, w - 1), y1 = Math.min(y0 + 1, h - 1);
        float ax = fx - x0, ay = fy - y0;
        int a = px[y0 * w + x0], b = px[y0 * w + x1], c = px[y1 * w + x0], d = px[y1 * w + x1];
        for (int ch = 0; ch < 3; ch++) {
            int sh = 16 - ch * 8;    // r, g, b
            float top = ((a >> sh) & 255) * (1 - ax) + ((b >> sh) & 255) * ax;
            float bot = ((c >> sh) & 255) * (1 - ax) + ((d >> sh) & 255) * ax;
            out[ch] = top * (1 - ay) + bot * ay;
        }
    }

    /** Detection input: resize so the long side is <= maxSide, both sides multiples of 32. Returns NCHW (B,G,R). */
    static float[] detInput(int[] px, int w, int h, int maxSide, int[] outSize) {
        float k = Math.min(1f, maxSide / (float) Math.max(w, h));
        int rw = Math.max(32, Math.round(w * k / 32f) * 32);
        int rh = Math.max(32, Math.round(h * k / 32f) * 32);
        outSize[0] = rw; outSize[1] = rh;
        float[] mean = {0.485f, 0.456f, 0.406f}, std = {0.229f, 0.224f, 0.225f};
        float[] t = new float[3 * rw * rh];
        float[] rgb = new float[3];
        float sx = w / (float) rw, sy = h / (float) rh;
        int plane = rw * rh;
        for (int y = 0; y < rh; y++) {
            for (int x = 0; x < rw; x++) {
                sample(px, w, h, (x + 0.5f) * sx - 0.5f, (y + 0.5f) * sy - 0.5f, rgb);
                int i = y * rw + x;
                // PaddleOCR reads images as BGR: channel 0 = B
                t[i] = (rgb[2] / 255f - mean[0]) / std[0];
                t[plane + i] = (rgb[1] / 255f - mean[1]) / std[1];
                t[2 * plane + i] = (rgb[0] / 255f - mean[2]) / std[2];
            }
        }
        return t;
    }

    /** Recognition input for one text box: height 48, width >= 320, padded with 0. Returns NCHW; outW[0] = width. */
    static float[] recInput(int[] px, int w, int h, Box b, int[] outW) {
        final int H = 48;
        float ratio = b.w / (float) Math.max(1, b.h);
        int resized = Math.max(8, Math.min(1600, (int) Math.ceil(H * ratio)));
        int W = Math.max(320, resized);
        outW[0] = W;
        float[] t = new float[3 * H * W];
        float[] rgb = new float[3];
        int plane = H * W;
        float sx = b.w / (float) resized, sy = b.h / (float) H;
        for (int y = 0; y < H; y++) {
            for (int x = 0; x < resized; x++) {
                sample(px, w, h, b.x + (x + 0.5f) * sx - 0.5f, b.y + (y + 0.5f) * sy - 0.5f, rgb);
                int i = y * W + x;
                t[i] = (rgb[2] / 255f - 0.5f) / 0.5f;
                t[plane + i] = (rgb[1] / 255f - 0.5f) / 0.5f;
                t[2 * plane + i] = (rgb[0] / 255f - 0.5f) / 0.5f;
            }
        }
        return t;
    }

    // ------------------------------------------------------------------ DB post-process
    /** Probability map (mw x mh) -> boxes in ORIGINAL image coordinates (w x h). */
    static List<Box> detBoxes(float[] prob, int mw, int mh, int w, int h, float thresh, float boxThresh, float unclip) {
        boolean[] seen = new boolean[mw * mh];
        int[] stack = new int[mw * mh];
        List<Box> out = new ArrayList<>();
        float sx = w / (float) mw, sy = h / (float) mh;
        for (int start = 0; start < prob.length; start++) {
            if (seen[start] || prob[start] <= thresh) continue;
            int sp = 0; stack[sp++] = start; seen[start] = true;
            int minX = mw, minY = mh, maxX = -1, maxY = -1, n = 0; double sum = 0;
            while (sp > 0) {
                int p = stack[--sp];
                int x = p % mw, y = p / mw;
                n++; sum += prob[p];
                if (x < minX) minX = x; if (x > maxX) maxX = x; if (y < minY) minY = y; if (y > maxY) maxY = y;
                int[] nb = {p - 1, p + 1, p - mw, p + mw};
                boolean[] ok = {x > 0, x < mw - 1, y > 0, y < mh - 1};
                for (int k = 0; k < 4; k++) {
                    int q = nb[k];
                    if (ok[k] && !seen[q] && prob[q] > thresh) { seen[q] = true; stack[sp++] = q; }
                }
            }
            int bw = maxX - minX + 1, bh = maxY - minY + 1;
            if (n < 6 || Math.min(bw, bh) < 3) continue;
            float score = (float) (sum / n);
            if (score < boxThresh) continue;
            float d = bw * bh * unclip / (2f * (bw + bh));        // PaddleOCR "unclip" distance
            float x0 = (minX - d) * sx, y0 = (minY - d) * sy, x1 = (maxX + 1 + d) * sx, y1 = (maxY + 1 + d) * sy;
            int ix0 = Math.max(0, Math.round(x0)), iy0 = Math.max(0, Math.round(y0));
            int ix1 = Math.min(w, Math.round(x1)), iy1 = Math.min(h, Math.round(y1));
            if (ix1 - ix0 < 4 || iy1 - iy0 < 4) continue;
            out.add(new Box(ix0, iy0, ix1 - ix0, iy1 - iy0, score));
        }
        return out;
    }

    // ------------------------------------------------------------------ CTC
    /** Greedy CTC decode of a [T x C] output. Index 0 = blank; index i -> dict[i-1]; an extra last class = space. */
    static Text ctc(float[] out, int T, int C, List<String> dict) {
        boolean needSoftmax = false;
        for (float v : out) if (v < 0f || v > 1.0001f) { needSoftmax = true; break; }
        StringBuilder sb = new StringBuilder();
        double conf = 0; int kept = 0, prev = -1;
        for (int t = 0; t < T; t++) {
            int best = 0; float bv = -Float.MAX_VALUE;
            for (int c = 0; c < C; c++) { float v = out[t * C + c]; if (v > bv) { bv = v; best = c; } }
            float p = bv;
            if (needSoftmax) {
                double s = 0;
                for (int c = 0; c < C; c++) s += Math.exp(out[t * C + c] - bv);
                p = (float) (1.0 / s);
            }
            if (best != 0 && best != prev) {
                int di = best - 1;
                sb.append(di < dict.size() ? dict.get(di) : " ");
                conf += p; kept++;
            }
            prev = best;
        }
        return new Text(sb.toString().trim(), kept == 0 ? 0f : (float) (conf / kept));
    }

    // ------------------------------------------------------------------ reading order
    /** Groups boxes on the same text row (overlapping vertically) and joins them left to right. */
    static List<String> toLines(List<Line> items) {
        List<Line> list = new ArrayList<>();
        for (Line l : items) if (l.text != null && !l.text.trim().isEmpty()) list.add(l);
        Collections.sort(list, new Comparator<Line>() {
            public int compare(Line a, Line b) { return Integer.compare(a.box.y + a.box.h / 2, b.box.y + b.box.h / 2); }
        });
        List<List<Line>> rows = new ArrayList<>();
        for (Line l : list) {
            int cy = l.box.y + l.box.h / 2;
            List<Line> target = null;
            if (!rows.isEmpty()) {
                List<Line> last = rows.get(rows.size() - 1);
                Line ref = last.get(0);
                int rcy = ref.box.y + ref.box.h / 2;
                if (Math.abs(cy - rcy) <= Math.min(ref.box.h, l.box.h) / 2) target = last;
            }
            if (target == null) { target = new ArrayList<>(); rows.add(target); }
            target.add(l);
        }
        List<String> out = new ArrayList<>();
        for (List<Line> r : rows) {
            Collections.sort(r, new Comparator<Line>() { public int compare(Line a, Line b) { return Integer.compare(a.box.x, b.box.x); } });
            StringBuilder sb = new StringBuilder();
            for (Line l : r) { if (sb.length() > 0) sb.append(' '); sb.append(l.text.trim()); }
            out.add(sb.toString());
        }
        return out;
    }

    static List<String> parseDict(String content) {
        List<String> d = new ArrayList<>();
        for (String s : content.split("\n", -1)) {
            if (s.endsWith("\r")) s = s.substring(0, s.length() - 1);
            d.add(s);
        }
        while (!d.isEmpty() && d.get(d.size() - 1).isEmpty()) d.remove(d.size() - 1);
        return d;
    }
}
