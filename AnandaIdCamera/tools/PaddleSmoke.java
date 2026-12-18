package com.ananda.idcamera;

import java.awt.Color;
import java.awt.Font;
import java.awt.Graphics2D;
import java.awt.RenderingHints;
import java.awt.image.BufferedImage;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Paths;
import java.util.List;

/** Build-time check: renders a fake ID card and runs the real PaddleOCR Java code on it. */
public class PaddleSmoke {
    public static void main(String[] a) throws Exception {
        String dir = a.length > 0 ? a[0] : "app/src/main/assets/paddle";
        PaddleCore p = new PaddleCore(Files.readAllBytes(Paths.get(dir, "det.onnx")));
        p.addRecognizer("en", Files.readAllBytes(Paths.get(dir, "en_rec.onnx")), PaddlePost.parseDict(new String(Files.readAllBytes(Paths.get(dir, "en_dict.txt")), StandardCharsets.UTF_8)));
        p.addRecognizer("ta", Files.readAllBytes(Paths.get(dir, "ta_rec.onnx")), PaddlePost.parseDict(new String(Files.readAllBytes(Paths.get(dir, "ta_dict.txt")), StandardCharsets.UTF_8)));

        BufferedImage img = new BufferedImage(1200, 760, BufferedImage.TYPE_INT_RGB);
        Graphics2D g = img.createGraphics();
        g.setRenderingHint(RenderingHints.KEY_TEXT_ANTIALIASING, RenderingHints.VALUE_TEXT_ANTIALIAS_ON);
        g.setColor(Color.WHITE); g.fillRect(0, 0, 1200, 760);
        g.setColor(Color.BLACK);
        Font en = new Font("DejaVu Sans", Font.PLAIN, 40);
        Font ta = new Font("Lohit Tamil", Font.PLAIN, 40);
        g.setFont(en); g.drawString("Government of India", 300, 90);
        g.setFont(ta); g.drawString("\u0bb0\u0bae\u0bc7\u0bb7\u0bcd \u0b95\u0bc1\u0bae\u0bbe\u0bb0\u0bcd", 380, 220);   // ரமேஷ் குமார்
        g.setFont(en); g.drawString("Ramesh Kumar", 380, 290);
        g.drawString("DOB: 14/03/1985", 380, 360);
        g.drawString("MALE", 380, 430);
        g.setFont(new Font("DejaVu Sans", Font.BOLD, 52)); g.drawString("2345 6789 0124", 330, 620);
        g.dispose();
        int w = img.getWidth(), h = img.getHeight();
        int[] px = img.getRGB(0, 0, w, h, null, 0, w);

        long t0 = System.currentTimeMillis();
        List<String> lines = p.read(px, w, h);
        System.out.println("PaddleOCR: " + p.lastBoxes + " text boxes, " + (System.currentTimeMillis() - t0) + " ms");
        for (String l : lines) System.out.println("  | " + l);
        String all = String.join("\n", lines).toLowerCase();
        boolean ok = all.contains("ramesh") && all.contains("1985");
        boolean tamil = all.contains("\u0bb0\u0bae") || all.contains("\u0b95\u0bc1");
        System.out.println(ok ? "ENGLISH OK" : "ENGLISH NOT READ");
        System.out.println(tamil ? "TAMIL OK" : "TAMIL NOT READ (font may be missing on the build machine)");
        if (!ok) System.exit(1);
    }
}
