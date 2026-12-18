package com.ananda.idcamera;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Turns the text of an ID photo (English lines from ML Kit, all lines from Tesseract eng+tam)
 * into name / address / ID number. Pure Java so it can be unit-tested on a PC.
 */
final class IdParser {
    private IdParser() {}

    private static final Pattern PINCODE = Pattern.compile("\\b[1-9]\\d{5}\\b");
    private static final Pattern DATE = Pattern.compile("\\b(\\d{2})\\s*[/\\-.]\\s*(\\d{2})\\s*[/\\-.]\\s*((?:19|20)\\d{2})\\b");
    private static final Pattern AADHAAR_GROUPED = Pattern.compile("(?<![\\dA-Za-z])([\\dOoIl|SB]{4})\\s([\\dOoIl|SB]{4})\\s([\\dOoIl|SB]{4})(?![\\dA-Za-z])");
    private static final Pattern AADHAAR_PLAIN = Pattern.compile("(?<!\\d)(\\d{12})(?!\\d)");
    private static final Pattern PAN = Pattern.compile("\\b([A-Z]{5}\\d{4}[A-Z])\\b");
    private static final Pattern EPIC = Pattern.compile("\\b([A-Z]{3}\\s?\\d{7})\\b");
    private static final Pattern DL = Pattern.compile("\\b([A-Z]{2}[\\s-]?\\d{2}[\\s-]?(?:19|20)?\\d{2}[\\s-]?\\d{7})\\b");
    private static final Pattern PASSPORT = Pattern.compile("\\b([A-Z]\\d{7})\\b");
    private static final Pattern STARTER = Pattern.compile("^(?:to\\b\\s*:?|[sSdDwWcC]\\s*/\\s*[oO]\\b|care\\s*of\\b)", Pattern.CASE_INSENSITIVE);

    static boolean hasTamil(String s) {
        for (int i = 0; i < s.length(); i++) { char c = s.charAt(i); if (c >= 0x0B80 && c <= 0x0BFF) return true; }
        return false;
    }

    static double tamilRatio(String s) {
        int t = 0, l = 0;
        for (int i = 0; i < s.length(); i++) {
            char c = s.charAt(i);
            if (c >= 0x0B80 && c <= 0x0BFF) { t++; l++; } else if (Character.isLetter(c)) l++;
        }
        return l == 0 ? 0 : (double) t / l;
    }

    private static boolean isEnglishLine(String s) {
        if (hasTamil(s)) return false;
        int letters = 0;
        for (int i = 0; i < s.length(); i++) if (Character.isLetter(s.charAt(i))) letters++;
        return letters >= 3 && letters >= s.replace(" ", "").length() * 0.6;
    }

    /** Keep only Tamil letters/digits/punctuation of a mixed OCR line (drops Latin noise Tesseract adds). */
    static String tamilOnly(String s) {
        StringBuilder b = new StringBuilder();
        for (int i = 0; i < s.length(); i++) {
            char c = s.charAt(i);
            boolean tamil = c >= 0x0B80 && c <= 0x0BFF;
            if (tamil || Character.isDigit(c) || " ,./-()".indexOf(c) >= 0) b.append(c);
        }
        return b.toString().replaceAll("\\s+", " ").trim();
    }

    private static String clean(String s) { return s == null ? "" : s.replaceAll("[\\u200B\\u200C\\u200D]", "").replaceAll("\\s+", " ").trim(); }

    private static List<String> cleanLines(List<String> in) {
        List<String> out = new ArrayList<>();
        if (in == null) return out;
        for (String raw : in) for (String piece : String.valueOf(raw).split("\\r?\\n")) { String c = clean(piece); if (!c.isEmpty()) out.add(c); }
        return out;
    }

    private static String titleCase(String s) {
        StringBuilder b = new StringBuilder();
        boolean up = true;
        for (char c : s.toLowerCase(Locale.ROOT).toCharArray()) {
            b.append(up && Character.isLetter(c) ? Character.toUpperCase(c) : c);
            up = c == ' ' || c == '.' || c == '\'' || c == '-';
        }
        return b.toString();
    }

    private static String cleanName(String s) {
        String n = s.replaceAll("[^A-Za-z .'\\-]", " ").replaceAll("\\s+", " ").trim();
        return n.length() < 3 ? "" : titleCase(n);
    }

    private static boolean isNoise(String low) {
        return low.contains("government") || low.contains("india") || low.contains("authority") || low.contains("aadhaar")
            || low.contains("unique") || low.contains("identification") || low.contains("income tax") || low.contains("permanent account")
            || low.contains("election") || low.contains("commission") || low.contains("driving") || low.contains("licen")
            || low.contains("republic") || low.contains("passport") || low.contains("signature") || low.contains("father")
            || low.contains("mother") || low.contains("husband") || low.contains("download") || low.contains("www") || low.contains("help@")
            || low.contains("dob") || low.contains("birth") || low.contains("male") || low.contains("vid") || low.contains("address")
            || low.contains("card") || low.contains("identity") || low.contains("elector") || low.contains("valid");
    }

    private static boolean isFooter(String line) {
        String l = line.toLowerCase(Locale.ROOT);
        return l.contains("www.") || l.contains("help@") || l.contains("uidai") || l.contains("1947") || l.contains("vid") && l.matches(".*\\d{4}\\s?\\d{4}.*")
            || l.contains("unique identification") || l.contains("aadhaar is proof") || l.contains("download") || l.contains("authentication")
            || l.contains("signature") || l.contains("not a proof") || l.contains("proof of identity");
    }

    private static String fixDigits(String s) {
        return s.replace('O', '0').replace('o', '0').replace('I', '1').replace('l', '1').replace('|', '1').replace('S', '5').replace('B', '8');
    }

    /** @param english lines read by ML Kit (Latin);  @param all lines read by Tesseract eng+tam (may be empty) */
    static IdFields parse(List<String> english, List<String> all) {
        List<String> eng = cleanLines(english);
        List<String> tess = cleanLines(all);
        List<String> engAll = new ArrayList<>(eng);
        // Fall back to Tesseract's English when ML Kit read nothing useful.
        if (eng.size() < 3) for (String t : tess) if (isEnglishLine(t) || !hasTamil(t)) engAll.add(t);
        List<String> everything = new ArrayList<>(eng);
        for (String t : tess) everything.add(t);
        String blob = String.join("\n", everything);
        String blobUp = blob.toUpperCase(Locale.ROOT);

        IdFields f = new IdFields();
        detectIdAndNumber(f, blob, blobUp, everything);
        extractDob(f, blob);
        extractGender(f, blob);
        extractName(f, engAll, tess, blobUp);
        extractAddress(f, engAll, tess);
        return f;
    }

    private static void detectIdAndNumber(IdFields f, String blob, String up, List<String> lines) {
        // Aadhaar — number must pass the Verhoeff checksum; try every 12-digit candidate.
        String best = null; boolean verified = false;
        for (String line : lines) {
            if (line.toUpperCase(Locale.ROOT).contains("VID")) continue;           // 16-digit virtual ID
            Matcher m = AADHAAR_GROUPED.matcher(line);
            while (m.find()) {
                String d = fixDigits(m.group(1) + m.group(2) + m.group(3));
                if (!d.matches("\\d{12}")) continue;
                if (Verhoeff.valid(d)) { best = d; verified = true; break; }
                if (best == null && d.charAt(0) != '0' && d.charAt(0) != '1') best = d;
            }
            if (verified) break;
            Matcher p = AADHAAR_PLAIN.matcher(line);
            while (p.find()) {
                String d = p.group(1);
                if (Verhoeff.valid(d)) { best = d; verified = true; break; }
                if (best == null && d.charAt(0) != '0' && d.charAt(0) != '1') best = d;
            }
            if (verified) break;
        }
        boolean aadhaarWords = up.contains("AADHAAR") || up.contains("UNIQUE IDENTIFICATION") || up.contains("ஆதார்");
        if (best != null && (verified || aadhaarWords)) {
            f.idType = "Aadhaar"; f.idNumber = best; f.numberVerified = verified; return;
        }
        Matcher m;
        if (up.contains("INCOME TAX") || up.contains("PERMANENT ACCOUNT")) {
            m = PAN.matcher(up);
            if (m.find()) { f.idType = "PAN"; f.idNumber = m.group(1); return; }
        }
        m = PAN.matcher(up);
        if (m.find() && !up.contains("DRIVING")) { f.idType = "PAN"; f.idNumber = m.group(1); return; }
        if (up.contains("DRIVING") || up.contains("LICENCE") || up.contains("LICENSE")) {
            m = DL.matcher(up);
            if (m.find()) { f.idType = "DL"; f.idNumber = m.group(1).replaceAll("\\s+", " ").trim(); return; }
            f.idType = "DL"; return;
        }
        if (up.contains("ELECTION") || up.contains("ELECTOR") || up.contains("EPIC")) {
            m = EPIC.matcher(up);
            if (m.find()) { f.idType = "Voter ID"; f.idNumber = m.group(1).replace(" ", ""); return; }
            f.idType = "Voter ID"; return;
        }
        if (up.contains("P<IND") || up.contains("PASSPORT") || up.contains("REPUBLIC OF INDIA")) {
            m = PASSPORT.matcher(up);
            if (m.find()) { f.idType = "Passport"; f.idNumber = m.group(1); }
            else f.idType = "Passport";
            parseMrz(f, lines);
            return;
        }
        m = DL.matcher(up);
        if (m.find()) { f.idType = "DL"; f.idNumber = m.group(1).replaceAll("\\s+", " ").trim(); return; }
        if (best != null) { f.idType = "Aadhaar"; f.idNumber = best; f.numberVerified = verified; return; }
        f.idType = "ID";
    }

    private static void parseMrz(IdFields f, List<String> lines) {
        for (String l : lines) {
            String s = l.replace(" ", "").toUpperCase(Locale.ROOT);
            if (s.startsWith("P<IND") && s.contains("<<")) {
                String names = s.substring(5);
                String[] p = names.split("<<", 2);
                String sur = p[0].replace('<', ' ').trim();
                String given = p.length > 1 ? p[1].replace('<', ' ').trim() : "";
                f.name = cleanName((given + " " + sur).trim());
                return;
            }
        }
    }

    private static void extractDob(IdFields f, String blob) {
        Matcher m = DATE.matcher(blob);
        if (m.find()) { f.dob = m.group(1) + "/" + m.group(2) + "/" + m.group(3); return; }
        Matcher y = Pattern.compile("(?i)year\\s*of\\s*birth\\s*[:\\-]?\\s*((?:19|20)\\d{2})").matcher(blob);
        if (y.find()) f.dob = y.group(1);
    }

    private static void extractGender(IdFields f, String blob) {
        String up = blob.toUpperCase(Locale.ROOT);
        if (up.contains("FEMALE") || blob.contains("பெண்")) f.gender = "Female";
        else if (up.matches("(?s).*\\bMALE\\b.*") || blob.contains("ஆண்")) f.gender = "Male";
        else if (up.contains("TRANSGENDER")) f.gender = "Transgender";
    }

    private static final Pattern NAME_LABEL = Pattern.compile("(?i)^(?:elector'?s?\\s+|candidate'?s?\\s+|card\\s*holder'?s?\\s+|holder'?s?\\s+)?name\\s*[:\\-=]?\\s*(.*)$");

    private static void extractName(IdFields f, List<String> eng, List<String> tess, String up) {
        if (!f.name.isEmpty()) { f.nameTamil = tamilNameNearDob(tess); return; }
        // 1. an explicit "Name:" label (Voter ID, Driving Licence, PAN, ...)
        for (int i = 0; i < eng.size(); i++) {
            String low = eng.get(i).toLowerCase(Locale.ROOT);
            if (low.contains("father") || low.contains("mother") || low.contains("husband") || low.contains("spouse")) continue;
            Matcher m = NAME_LABEL.matcher(eng.get(i));
            if (m.matches()) {
                String v = cleanName(m.group(1));
                if (v.isEmpty() && i + 1 < eng.size()) {
                    String nx = eng.get(i + 1);
                    if (isEnglishLine(nx) && !isNoise(nx.toLowerCase(Locale.ROOT))) v = cleanName(nx);
                }
                if (!v.isEmpty()) { f.name = v; break; }
            }
        }
        // 2. Aadhaar front: the English name sits right above the date-of-birth line
        if (f.name.isEmpty()) {
            int dobIdx = -1;
            for (int i = 0; i < eng.size(); i++) {
                String low = eng.get(i).toLowerCase(Locale.ROOT);
                if (DATE.matcher(eng.get(i)).find() || low.contains("dob") || low.contains("birth")) { dobIdx = i; break; }
            }
            for (int i = dobIdx - 1; i >= 0 && dobIdx > 0; i--) {
                String line = eng.get(i);
                if (isEnglishLine(line) && !isNoise(line.toLowerCase(Locale.ROOT))) { String v = cleanName(line); if (!v.isEmpty()) { f.name = v; break; } }
            }
        }
        f.nameTamil = tamilNameNearDob(tess);
        // 3. Tamil-only card: use the Tamil name if no English one was found (handled by the PC panel)
    }

    private static String tamilNameNearDob(List<String> tess) {
        int dobIdx = -1;
        for (int i = 0; i < tess.size(); i++) {
            String low = tess.get(i).toLowerCase(Locale.ROOT);
            if (DATE.matcher(tess.get(i)).find() || low.contains("dob") || low.contains("birth") || tess.get(i).contains("பிறந்த")) { dobIdx = i; break; }
        }
        if (dobIdx <= 0) return "";
        for (int i = dobIdx - 1; i >= 0 && i >= dobIdx - 5; i--) {
            String t = tess.get(i);
            if (tamilRatio(t) < 0.5) continue;
            if (t.contains("அரசு") || t.contains("ஆதார்") || t.contains("இந்திய") || t.contains("ஆணையம்") || t.contains("தனித்துவ")) continue;
            String only = tamilOnly(t).replaceAll("[0-9./,()\\-]", "").trim();
            if (only.length() >= 2) return only;
        }
        return "";
    }

    private static boolean addressStart(String line) {
        return line.toLowerCase(Locale.ROOT).startsWith("address") || line.contains("முகவரி") || STARTER.matcher(line).find();
    }

    private static void extractAddress(IdFields f, List<String> eng, List<String> tess) {
        f.address = collect(eng, false);
        f.addressTamil = collect(tess, true);
    }

    private static String collect(List<String> lines, boolean tamil) {
        int start = -1;
        for (int i = 0; i < lines.size(); i++) {
            String l = lines.get(i);
            String low = l.toLowerCase(Locale.ROOT);
            if (low.startsWith("address") || low.contains("permanent address") || l.contains("முகவரி")) { start = i; break; }
        }
        if (start < 0) for (int i = 0; i < lines.size(); i++) if (STARTER.matcher(lines.get(i)).find()) { start = i - 1; break; }
        if (start < 0) return "";
        StringBuilder out = new StringBuilder();
        int taken = 0;
        boolean headHasPin = !tamil && PINCODE.matcher(lines.get(start)).find() && lines.get(start).replaceAll("(?i)address\\s*[:\\-]?", "").trim().length() > 10;
        for (int i = start + 1; i < lines.size() && taken < 9 && !headHasPin; i++) {
            String l = lines.get(i);
            if (isFooter(l)) break;
            if (DATE.matcher(l).find() || l.matches("(?i)^\\s*(dob|valid|issue|blood|sex|gender|signature|date).*")) break;
            if (tamil ? tamilRatio(l) < 0.4 && !hasTamil(l) : hasTamil(l)) { if (!tamil) continue; else continue; }
            String piece = tamil ? tamilOnly(l) : l.replaceAll("[^A-Za-z0-9 ,./\\-#()]", " ").replaceAll("\\s+", " ").trim();
            // a label on the same line as the text ("Address: S/O ...")
            if (piece.isEmpty() || (!tamil && piece.length() < 2)) continue;
            if (!tamil && Verhoeff.valid(piece.replace(" ", "")) && piece.replace(" ", "").length() == 12) break;
            if (!tamil && AADHAAR_GROUPED.matcher(piece).find() && piece.replaceAll("[^0-9]", "").length() >= 12) break;
            if (out.length() > 0) out.append(", ");
            out.append(piece.replaceAll("[,\\s]+$", ""));
            taken++;
            if (PINCODE.matcher(l).find()) break;
        }
        // text on the "Address:" line itself
        Matcher same = Pattern.compile("(?i)address\\s*[:\\-]\\s*(.+)").matcher(lines.get(start));
        if (!tamil && same.find() && !hasTamil(same.group(1))) {
            String head = same.group(1).replaceAll("\\s+", " ").trim();
            if (!head.isEmpty()) out.insert(0, head + (out.length() > 0 ? ", " : ""));
        }
        String s = out.toString().replaceAll("(,\\s*){2,}", ", ").replaceAll("^,\\s*", "").trim();
        return s.length() < 8 ? "" : s;
    }
}
