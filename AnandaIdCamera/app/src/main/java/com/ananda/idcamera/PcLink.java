package com.ananda.idcamera;

import java.io.ByteArrayOutputStream;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.HttpURLConnection;
import java.net.Inet4Address;
import java.net.InetAddress;
import java.net.InterfaceAddress;
import java.net.NetworkInterface;
import java.net.URL;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Base64;
import java.util.Collections;
import java.util.Enumeration;
import java.util.List;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicReference;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/** Talks to the Ananda FDMS desktop app: finds it on the cable/Wi-Fi network, pairs, sends ID photos. Pure Java (no Android classes). */
final class PcLink {
    static final int PORT = 8787;
    private PcLink() {}

    static final class Image { String side; byte[] jpeg; Image(String s, byte[] j) { side = s; jpeg = j; } }

    // ---------------------------------------------------------------- discovery
    /** Candidate addresses: loopback (adb reverse) first, then every host of each local /24 (USB tethering, Wi-Fi, Ethernet). */
    static List<String> candidates() {
        List<String> out = new ArrayList<>();
        out.add("127.0.0.1");
        try {
            Enumeration<NetworkInterface> ifs = NetworkInterface.getNetworkInterfaces();
            if (ifs == null) return out;
            for (NetworkInterface ni : Collections.list(ifs)) {
                if (!ni.isUp() || ni.isLoopback()) continue;
                for (InterfaceAddress ia : ni.getInterfaceAddresses()) {
                    InetAddress a = ia.getAddress();
                    if (!(a instanceof Inet4Address)) continue;
                    byte[] b = a.getAddress();
                    String base = (b[0] & 255) + "." + (b[1] & 255) + "." + (b[2] & 255) + ".";
                    String self = a.getHostAddress();
                    for (int i = 1; i < 255; i++) { String h = base + i; if (!h.equals(self) && !out.contains(h)) out.add(h); }
                }
            }
        } catch (Exception ignored) { /* no network */ }
        return out;
    }

    static boolean ping(String host, int port, int timeoutMs) {
        try {
            HttpURLConnection c = (HttpURLConnection) new URL("http://" + host + ":" + port + "/api/ping").openConnection();
            c.setConnectTimeout(timeoutMs); c.setReadTimeout(timeoutMs + 600);
            if (c.getResponseCode() != 200) return false;
            return readAll(c.getInputStream()).contains("AnandaFDMS");
        } catch (Exception e) { return false; }
    }

    /** @return the PC's address, or null. Tries {@code preferred} first, then scans in parallel. */
    static String discover(String preferred, int port) {
        if (preferred != null && !preferred.isEmpty() && ping(preferred, port, 700)) return preferred;
        final AtomicReference<String> found = new AtomicReference<>();
        ExecutorService ex = Executors.newFixedThreadPool(64);
        for (final String h : candidates()) {
            ex.execute(() -> { if (found.get() == null && ping(h, port, 350)) found.compareAndSet(null, h); });
        }
        ex.shutdown();
        try { ex.awaitTermination(25, TimeUnit.SECONDS); } catch (InterruptedException ignored) { Thread.currentThread().interrupt(); }
        ex.shutdownNow();
        return found.get();
    }

    // ---------------------------------------------------------------- pairing + sending
    /** @return the access token. @throws Exception with a readable message. */
    static String pair(String host, int port, String code, String deviceName) throws Exception {
        String body = "{\"code\":" + q(code) + ",\"deviceName\":" + q(deviceName) + "}";
        String resp = post(host, port, "/api/pair", null, body.getBytes(StandardCharsets.UTF_8));
        Matcher m = Pattern.compile("\"token\"\\s*:\\s*\"([0-9a-f]+)\"").matcher(resp);
        if (!m.find()) throw new Exception(errorOf(resp, "Pairing failed"));
        return m.group(1);
    }

    static void send(String host, int port, String token, List<Image> images, String qrText, IdFields f) throws Exception {
        StringBuilder sb = new StringBuilder(1 << 20);
        sb.append("{\"qrText\":").append(q(qrText == null ? "" : qrText)).append(",\"ocr\":{");
        sb.append("\"idType\":").append(q(f.idType)).append(",\"idNumber\":").append(q(f.idNumber))
          .append(",\"name\":").append(q(f.name)).append(",\"nameTamil\":").append(q(f.nameTamil))
          .append(",\"address\":").append(q(f.address)).append(",\"addressTamil\":").append(q(f.addressTamil))
          .append(",\"dob\":").append(q(f.dob)).append(",\"gender\":").append(q(f.gender)).append("},\"images\":[");
        for (int i = 0; i < images.size(); i++) {
            if (i > 0) sb.append(',');
            sb.append("{\"side\":").append(q(images.get(i).side)).append(",\"data\":\"")
              .append(Base64.getEncoder().encodeToString(images.get(i).jpeg)).append("\"}");
        }
        sb.append("]}");
        String resp = post(host, port, "/api/capture", token, sb.toString().getBytes(StandardCharsets.UTF_8));
        if (!resp.contains("\"ok\":true")) throw new Exception(errorOf(resp, "The PC did not accept the photos"));
    }

    private static String post(String host, int port, String path, String token, byte[] body) throws Exception {
        HttpURLConnection c = (HttpURLConnection) new URL("http://" + host + ":" + port + path).openConnection();
        c.setRequestMethod("POST"); c.setDoOutput(true);
        c.setConnectTimeout(4000); c.setReadTimeout(60000);
        c.setFixedLengthStreamingMode(body.length);
        c.setRequestProperty("Content-Type", "application/json; charset=utf-8");
        if (token != null) c.setRequestProperty("X-Token", token);
        try (OutputStream os = c.getOutputStream()) { os.write(body); }
        int code = c.getResponseCode();
        InputStream is = code >= 400 ? c.getErrorStream() : c.getInputStream();
        String resp = is == null ? "" : readAll(is);
        if (code == 401) throw new Exception("This phone is no longer paired — pair again.");
        return resp;
    }

    private static String errorOf(String resp, String fallback) {
        Matcher m = Pattern.compile("\"error\"\\s*:\\s*\"([^\"]*)\"").matcher(resp);
        return m.find() ? m.group(1) : fallback;
    }

    private static String readAll(InputStream is) throws Exception {
        ByteArrayOutputStream bo = new ByteArrayOutputStream();
        byte[] buf = new byte[8192]; int n;
        while ((n = is.read(buf)) > 0) bo.write(buf, 0, n);
        is.close();
        return new String(bo.toByteArray(), StandardCharsets.UTF_8);
    }

    static String q(String s) {
        StringBuilder b = new StringBuilder("\"");
        for (int i = 0; i < s.length(); i++) {
            char c = s.charAt(i);
            switch (c) {
                case '"': b.append("\\\""); break;
                case '\\': b.append("\\\\"); break;
                case '\n': b.append("\\n"); break;
                case '\r': b.append("\\r"); break;
                case '\t': b.append("\\t"); break;
                default: if (c < 0x20) b.append(String.format("\\u%04x", (int) c)); else b.append(c);
            }
        }
        return b.append('"').toString();
    }
}
