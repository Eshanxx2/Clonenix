package com.eshan.clonenix;

import com.android.apksig.ApkSigner;

import java.io.BufferedInputStream;
import java.io.BufferedOutputStream;
import java.io.ByteArrayOutputStream;
import java.io.DataOutputStream;
import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.math.BigInteger;
import java.nio.charset.StandardCharsets;
import java.security.KeyPair;
import java.security.KeyPairGenerator;
import java.security.MessageDigest;
import java.security.PrivateKey;
import java.security.Signature;
import java.security.cert.CertificateFactory;
import java.security.cert.X509Certificate;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.Date;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.zip.CRC32;
import java.util.zip.ZipEntry;
import java.util.zip.ZipFile;
import java.util.zip.ZipOutputStream;

/**
 * Clonenix clone engine (original code).
 *
 * How a clone is made:
 *  1. A new package name of the SAME length as the original is derived
 *     (e.g. com.eshan.downnix -> com.eshan.downniy). Same length lets us
 *     patch strings in place inside binary AndroidManifest.xml,
 *     resources.arsc and classes*.dex without rebuilding those formats.
 *  2. The manifest is parsed properly (binary AXML) so class-name
 *     attributes (activity/service/application android:name, ...) are
 *     NEVER rewritten - the classes keep their original names - while
 *     the package attribute, provider authorities, custom permissions
 *     and intent actions ARE rewritten to the new package.
 *  3. Dex strings are rewritten with the same rules and the dex
 *     SHA-1 signature + Adler32 checksum are recomputed.
 *  4. The zip is rewritten entry by entry (streaming, low memory),
 *     old signature files are dropped, stored entries are aligned
 *     (resources.arsc 4-byte, .so 4096-byte) and the result is signed
 *     with apksig (Apache-2.0, AOSP) using an on-device generated key.
 *
 * Split APKs: every split is patched the same way and the caller
 * installs them together in one PackageInstaller session.
 */
public final class CloneEngine {

    public interface Progress {
        void onProgress(int percent, String stageBn);
    }

    public static class CloneException extends Exception {
        public CloneException(String msg) { super(msg); }
        public CloneException(String msg, Throwable t) { super(msg, t); }
        /** True when trying a different clone package name may succeed. */
        public boolean retryable() { return false; }
    }

    private CloneEngine() {}

    // ------------------------------------------------------------------
    // Package name derivation
    // ------------------------------------------------------------------

    private static final Set<String> JAVA_KEYWORDS = new HashSet<>(Arrays.asList(
            "abstract","assert","boolean","break","byte","case","catch","char","class",
            "const","continue","default","do","double","else","enum","extends","final",
            "finally","float","for","goto","if","implements","import","instanceof","int",
            "interface","long","native","new","package","private","protected","public",
            "return","short","static","strictfp","super","switch","synchronized","this",
            "throw","throws","transient","try","void","volatile","while","true","false","null"));

    public static boolean isValidPackage(String p) {
        if (p == null || p.length() < 3 || !p.contains(".")) return false;
        for (String seg : p.split("\\.", -1)) {
            if (seg.isEmpty() || JAVA_KEYWORDS.contains(seg)) return false;
            char c0 = seg.charAt(0);
            if (!((c0 >= 'a' && c0 <= 'z') || (c0 >= 'A' && c0 <= 'Z') || c0 == '_')) return false;
            for (int i = 1; i < seg.length(); i++) {
                char c = seg.charAt(i);
                if (!((c >= 'a' && c <= 'z') || (c >= 'A' && c <= 'Z')
                        || (c >= '0' && c <= '9') || c == '_')) return false;
            }
        }
        return true;
    }

    /**
     * Derive candidate clone package names: same length as the original,
     * valid, different from the original. Caller picks the first one that
     * is not already installed.
     */
    public static List<String> candidatePackages(String oldPkg, int count) {
        List<String> out = new ArrayList<>();
        int dot = oldPkg.lastIndexOf('.');
        if (dot < 0) return out;
        String head = oldPkg.substring(0, dot + 1);
        String last = oldPkg.substring(dot + 1);
        // Mutate the last up-to-2 characters as a base-26 counter over a-z.
        // This keeps the total length identical, which the in-place
        // string patching depends on.
        for (int n = 1; out.size() < count && n < 26 * 26 + 26; n++) {
            String cand;
            if (last.length() >= 2) {
                char[] c = last.toCharArray();
                int v = n;
                c[c.length - 1] = (char) ('a' + (v % 26));
                v /= 26;
                if (v > 0) c[c.length - 2] = (char) ('a' + (v % 26));
                cand = head + new String(c);
            } else {
                cand = head + (char) ('a' + (n % 26));
            }
            if (!cand.equals(oldPkg) && isValidPackage(cand) && !out.contains(cand)) {
                out.add(cand);
            }
        }
        return out;
    }

    // ------------------------------------------------------------------
    // String transform rules (shared by manifest / arsc / dex)
    // ------------------------------------------------------------------

    /**
     * Decide how one string changes when oldPkg becomes newPkg.
     *  - exact package string           -> new package
     *  - authority / permission / action (suffix starts lowercase,
     *    or contains a "permission" segment) -> prefix rewritten
     *  - content:// authority            -> rewritten
     *  - class name (suffix segment starts with uppercase, e.g.
     *    com.x.y.MainActivity)           -> LEFT ALONE, classes keep
     *                                       their original names
     * Strings in {@code protect} are never changed; strings in
     * {@code force} are always rewritten.
     */
    static String transform(String s, String oldPkg, String newPkg,
                            Set<String> protect, Set<String> force) {
        if (s == null || !s.contains(oldPkg)) return s;
        if (protect != null && protect.contains(s)) return s;
        if (force != null && force.contains(s)) return s.replace(oldPkg, newPkg);
        StringBuilder sb = null;
        int idx = 0;
        while (true) {
            int at = s.indexOf(oldPkg, idx);
            if (at < 0) break;
            boolean beforeOk = at == 0 || !isPkgChar(s.charAt(at - 1));
            int after = at + oldPkg.length();
            boolean replace = false;
            if (beforeOk) {
                if (after >= s.length()) {
                    replace = true;                       // exact package
                } else {
                    char c = s.charAt(after);
                    if (c == '/' || c == ':' || c == ';' || c == '"' || c == '\''
                            || c == ' ' || c == ')' || c == ']' || c == ',') {
                        // content://com.x.y.provider/... , "com.x.y:process"
                        // but NOT meta-data registrar "a:b" handled by protect set
                        replace = (c != ':') || s.substring(0, at).endsWith("://")
                                || after + 1 >= s.length()
                                || !Character.isUpperCase(s.charAt(after + 1));
                        if (c == ':' && at > 0) replace = false; // registrar style a:com.x.y.Class
                    } else if (c == '.') {
                        String suffix = s.substring(after + 1);
                        replace = !looksLikeClassSuffix(suffix);
                    }
                }
            }
            if (replace) {
                if (sb == null) { sb = new StringBuilder(); sb.append(s, 0, at); }
                else sb.append(s, idx, at);
                sb.append(newPkg);
                idx = after;
            } else {
                idx = at + 1;
            }
        }
        if (sb == null) return s;
        sb.append(s, idx, s.length());
        return sb.toString();
    }

    private static boolean isPkgChar(char c) {
        return (c >= 'a' && c <= 'z') || (c >= 'A' && c <= 'Z')
                || (c >= '0' && c <= '9') || c == '_' || c == '.';
    }

    /** "MainActivity", "ui.MainActivity", "ui.sub.Foo$Bar" -> class-like.
     *  "fileprovider", "permission.C2D_MESSAGE", "action.BOOT" -> not. */
    static boolean looksLikeClassSuffix(String suffix) {
        if (suffix.isEmpty()) return false;
        String[] segs = suffix.split("\\.", -1);
        for (String seg : segs) {
            if (seg.equals("permission") || seg.equals("action")
                    || seg.equals("provider") || seg.equals("intent")) return false;
        }
        String last = segs[segs.length - 1];
        // strip trailing non-identifier chars (e.g. "MainActivity;")
        int end = 0;
        while (end < last.length() && (isPkgChar(last.charAt(end)) || last.charAt(end) == '$')) end++;
        if (end == 0) return false;
        char c0 = last.charAt(0);
        return c0 >= 'A' && c0 <= 'Z';
    }

    // ------------------------------------------------------------------
    // Binary XML (AXML) manifest parsing + in-place string pool patch
    // ------------------------------------------------------------------

    static final class StringPool {
        int chunkStart;      // offset of chunk header
        int headerSize;
        int stringCount;
        int flags;
        int stringsStart;    // relative to chunkStart
        int[] offsets;       // per string, relative to stringsStart
        boolean utf8;
        String[] values;
    }

    private static int u16(byte[] b, int o) {
        return (b[o] & 0xFF) | ((b[o + 1] & 0xFF) << 8);
    }
    private static int u32(byte[] b, int o) {
        return (b[o] & 0xFF) | ((b[o + 1] & 0xFF) << 8)
                | ((b[o + 2] & 0xFF) << 16) | ((b[o + 3] & 0xFF) << 24);
    }

    static StringPool parseStringPool(byte[] b, int chunkStart) throws CloneException {
        if (chunkStart + 28 > b.length || u16(b, chunkStart) != 0x0001) {
            throw new CloneException("String pool পাওয়া যায়নি (নষ্ট ফাইল?)");
        }
        StringPool p = new StringPool();
        p.chunkStart = chunkStart;
        p.headerSize = u16(b, chunkStart + 2);
        p.stringCount = u32(b, chunkStart + 8);
        p.flags = u32(b, chunkStart + 16);
        p.stringsStart = u32(b, chunkStart + 20);
        p.utf8 = (p.flags & 0x100) != 0;
        if (p.stringCount < 0 || p.stringCount > 2_000_000) {
            throw new CloneException("String pool অস্বাভাবিক বড়");
        }
        p.offsets = new int[p.stringCount];
        p.values = new String[p.stringCount];
        int offBase = chunkStart + p.headerSize;
        for (int i = 0; i < p.stringCount; i++) {
            p.offsets[i] = u32(b, offBase + i * 4);
            p.values[i] = readPoolString(b, p, i);
        }
        return p;
    }

    private static String readPoolString(byte[] b, StringPool p, int i) {
        int pos = p.chunkStart + p.stringsStart + p.offsets[i];
        try {
            if (p.utf8) {
                // two length fields: utf16 length, then utf8 length
                int[] r = readUtf8Len(b, pos); pos = r[1];
                r = readUtf8Len(b, pos); int len = r[0]; pos = r[1];
                return new String(b, pos, len, StandardCharsets.UTF_8);
            } else {
                int len = u16(b, pos); pos += 2;
                if ((len & 0x8000) != 0) {
                    len = ((len & 0x7FFF) << 16) | u16(b, pos); pos += 2;
                }
                return new String(b, pos, len * 2, StandardCharsets.UTF_16LE);
            }
        } catch (Exception e) {
            return "";
        }
    }

    private static int[] readUtf8Len(byte[] b, int pos) {
        int v = b[pos] & 0xFF;
        if ((v & 0x80) != 0) {
            return new int[]{((v & 0x7F) << 8) | (b[pos + 1] & 0xFF), pos + 2};
        }
        return new int[]{v, pos + 1};
    }

    /** Patch one pool string in place. Replacement MUST have the same
     *  character length (guaranteed by same-length package names and
     *  ASCII-only package strings). Returns false if it cannot. */
    private static boolean patchPoolString(byte[] b, StringPool p, int i, String newVal) {
        String oldVal = p.values[i];
        if (oldVal.length() != newVal.length()) return false;
        int pos = p.chunkStart + p.stringsStart + p.offsets[i];
        try {
            if (p.utf8) {
                int[] r = readUtf8Len(b, pos); pos = r[1];
                r = readUtf8Len(b, pos); int len = r[0]; pos = r[1];
                byte[] nb = newVal.getBytes(StandardCharsets.UTF_8);
                if (nb.length != len) return false;
                System.arraycopy(nb, 0, b, pos, len);
            } else {
                int len = u16(b, pos); pos += 2;
                if ((len & 0x8000) != 0) pos += 2;
                byte[] nb = newVal.getBytes(StandardCharsets.UTF_16LE);
                if (nb.length != newVal.length() * 2) return false;
                System.arraycopy(nb, 0, b, pos, nb.length);
            }
            p.values[i] = newVal;
            return true;
        } catch (Exception e) {
            return false;
        }
    }

    // Attribute names whose value is a CLASS name: never rewrite.
    private static final Set<String> CLASS_ATTRS = new HashSet<>(Arrays.asList(
            "name", "targetActivity", "backupAgent", "manageSpaceActivity",
            "zygotePreloadName", "appComponentFactory", "classLoader"));
    private static final Set<String> CLASS_ELEMENTS = new HashSet<>(Arrays.asList(
            "application", "activity", "activity-alias", "service", "receiver",
            "provider", "instrumentation", "uses-library", "library"));
    // Attribute names whose value must move to the new package.
    private static final Set<String> FORCE_ATTRS = new HashSet<>(Arrays.asList(
            "package", "authorities", "permission", "readPermission",
            "writePermission", "targetPackage", "taskAffinity", "process",
            "sharedUserId", "accountType", "contentAuthority"));

    /**
     * Patch AndroidManifest.xml bytes. Returns the sets of protected /
     * forced strings found, for reuse when patching dex/arsc.
     */
    static String[][] patchManifest(byte[] b, String oldPkg, String newPkg)
            throws CloneException {
        if (b.length < 8 || u16(b, 0) != 0x0003) {
            throw new CloneException("AndroidManifest.xml পড়া যাচ্ছে না");
        }
        // find string pool chunk
        int pos = u16(b, 2);
        StringPool pool = null;
        List<int[]> elements = new ArrayList<>(); // start-element chunk offsets
        while (pos + 8 <= b.length) {
            int type = u16(b, pos);
            int size = u32(b, pos + 4);
            if (size <= 0) break;
            if (type == 0x0001 && pool == null) pool = parseStringPool(b, pos);
            else if (type == 0x0102) elements.add(new int[]{pos, size});
            pos += size;
        }
        if (pool == null) throw new CloneException("Manifest string pool নেই");

        Set<String> protect = new HashSet<>();
        Set<String> force = new HashSet<>();
        // Walk elements/attributes to classify string values.
        for (int[] el : elements) {
            int start = el[0];
            // ResXMLTree_node(16) + attrExt: ns(4) name(4) attributeStart(2)
            // attributeSize(2) attributeCount(2) ...
            int nameIdx = u32(b, start + 20);
            String elName = idx(pool, nameIdx);
            int attrStart = u16(b, start + 24);
            int attrSize = u16(b, start + 26);
            int attrCount = u16(b, start + 28);
            int attrBase = start + 16 + attrStart;
            for (int i = 0; i < attrCount; i++) {
                int a = attrBase + i * attrSize;
                if (a + 20 > b.length) break;
                String attrName = idx(pool, u32(b, a + 4));
                int rawIdx = u32(b, a + 8);
                int dataType = b[a + 15] & 0xFF;
                int data = u32(b, a + 16);
                int valIdx = rawIdx != -1 ? rawIdx : (dataType == 0x03 ? data : -1);
                if (valIdx < 0 || valIdx >= pool.stringCount) continue;
                String val = pool.values[valIdx];
                if (!val.contains(oldPkg)) continue;
                boolean classAttr = CLASS_ATTRS.contains(attrName)
                        && CLASS_ELEMENTS.contains(elName);
                // <permission android:name>, <uses-permission android:name>,
                // <action android:name>, <category android:name> are NOT classes
                if (elName.equals("permission") || elName.equals("uses-permission")
                        || elName.equals("uses-permission-sdk-23")
                        || elName.equals("permission-group")
                        || elName.equals("permission-tree")
                        || elName.equals("action") || elName.equals("category")
                        || elName.equals("data")) {
                    force.add(val);
                } else if (classAttr) {
                    protect.add(val);
                } else if (FORCE_ATTRS.contains(attrName)) {
                    force.add(val);
                } else if (elName.equals("meta-data") && attrName.equals("name")
                        && val.contains(":")) {
                    protect.add(val); // e.g. Firebase registrar list
                }
            }
        }
        force.add(oldPkg);
        protect.removeAll(force);

        boolean sawPackage = false;
        for (int i = 0; i < pool.stringCount; i++) {
            String v = pool.values[i];
            if (!v.contains(oldPkg)) continue;
            String nv = transform(v, oldPkg, newPkg, protect, force);
            if (!nv.equals(v)) {
                if (!patchPoolString(b, pool, i, nv)) {
                    throw new CloneException("Manifest string বদলানো গেল না: " + v);
                }
                if (v.equals(oldPkg)) sawPackage = true;
            }
        }
        if (!sawPackage) {
            // Package string may be shared/deduped differently; verify by scan
            boolean found = false;
            for (String v : pool.values) if (v.equals(newPkg)) { found = true; break; }
            if (!found) throw new CloneException(
                    "Manifest-এ package name খুঁজে পাওয়া যায়নি — এই app clone করা যাবে না");
        }
        return new String[][]{
                protect.toArray(new String[0]), force.toArray(new String[0])};
    }

    private static String idx(StringPool p, int i) {
        return (i >= 0 && i < p.stringCount) ? p.values[i] : "";
    }

    // ------------------------------------------------------------------
    // resources.arsc patch
    // ------------------------------------------------------------------

    static void patchArsc(byte[] b, String oldPkg, String newPkg,
                          Set<String> protect, Set<String> force) {
        if (b.length < 12 || u16(b, 0) != 0x0002) return; // not arsc, leave it
        int pos = u16(b, 2);
        while (pos + 8 <= b.length) {
            int type = u16(b, pos);
            int headerSize = u16(b, pos + 2);
            int size = u32(b, pos + 4);
            if (size <= 0) break;
            if (type == 0x0001) {
                patchPoolInPlace(b, pos, oldPkg, newPkg, protect, force);
            } else if (type == 0x0200) { // ResTable_package
                // id(4) at +8, name char16[128] at +12
                String name = readUtf16Fixed(b, pos + 12, 128);
                if (name.equals(oldPkg)) writeUtf16Fixed(b, pos + 12, 128, newPkg);
                // sub-chunks start after headerSize
                int sub = pos + headerSize;
                int end = Math.min(b.length, pos + size);
                while (sub + 8 <= end) {
                    int st = u16(b, sub);
                    int ss = u32(b, sub + 4);
                    if (ss <= 0) break;
                    if (st == 0x0001) patchPoolInPlace(b, sub, oldPkg, newPkg, protect, force);
                    sub += ss;
                }
            }
            pos += size;
        }
    }

    private static void patchPoolInPlace(byte[] b, int chunkStart, String oldPkg,
                                         String newPkg, Set<String> protect,
                                         Set<String> force) {
        try {
            StringPool p = parseStringPool(b, chunkStart);
            for (int i = 0; i < p.stringCount; i++) {
                String v = p.values[i];
                if (v == null || !v.contains(oldPkg)) continue;
                String nv = transform(v, oldPkg, newPkg, protect, force);
                if (!nv.equals(v)) patchPoolString(b, p, i, nv);
            }
        } catch (Exception ignored) {
            // A pool we cannot parse is left untouched rather than corrupted.
        }
    }

    private static String readUtf16Fixed(byte[] b, int off, int chars) {
        StringBuilder sb = new StringBuilder();
        for (int i = 0; i < chars; i++) {
            int c = u16(b, off + i * 2);
            if (c == 0) break;
            sb.append((char) c);
        }
        return sb.toString();
    }

    private static void writeUtf16Fixed(byte[] b, int off, int chars, String s) {
        for (int i = 0; i < chars; i++) {
            int c = i < s.length() ? s.charAt(i) : 0;
            b[off + i * 2] = (byte) (c & 0xFF);
            b[off + i * 2 + 1] = (byte) ((c >> 8) & 0xFF);
        }
    }

    // ------------------------------------------------------------------
    // Dex patch: rewrite package strings, then RE-SORT string_ids and
    // remap every string index reference. (Simply patching strings in
    // place breaks the dex string_ids sort order, which ART rejects.)
    // ------------------------------------------------------------------

    private static final class DexRetry extends CloneException {
        DexRetry(String m) { super(m); }
        @Override public boolean retryable() { return true; }
    }

    static void patchDex(byte[] b, String oldPkg, String newPkg,
                         Set<String> protect, Set<String> force) throws CloneException {
        if (b.length < 112 || b[0] != 'd' || b[1] != 'e' || b[2] != 'x') {
            throw new CloneException("classes.dex পড়া যাচ্ছে না");
        }
        int stringIdsSize = u32(b, 56), stringIdsOff = u32(b, 60);
        int typeIdsSize = u32(b, 64), typeIdsOff = u32(b, 68);
        int protoIdsSize = u32(b, 72), protoIdsOff = u32(b, 76);
        int fieldIdsSize = u32(b, 80), fieldIdsOff = u32(b, 84);
        int methodIdsSize = u32(b, 88), methodIdsOff = u32(b, 92);
        int classDefsSize = u32(b, 96), classDefsOff = u32(b, 100);
        int mapOff = u32(b, 52);
        if (stringIdsSize < 0 || stringIdsOff < 0
                || (long) stringIdsOff + (long) stringIdsSize * 4 > b.length) {
            throw new CloneException("classes.dex নষ্ট মনে হচ্ছে");
        }

        // 1. Decode all strings, transform the ones that must move.
        int[] dataOffs = new int[stringIdsSize];
        String[] strings = new String[stringIdsSize];
        boolean anyChanged = false;
        for (int i = 0; i < stringIdsSize; i++) {
            int dataOff = u32(b, stringIdsOff + i * 4);
            dataOffs[i] = dataOff;
            strings[i] = readDexString(b, dataOff);
            if (strings[i].contains(oldPkg)) {
                String nv = transform(strings[i], oldPkg, newPkg, protect, force);
                if (!nv.equals(strings[i])) {
                    if (!writeDexString(b, dataOff, nv)) {
                        throw new DexRetry("dex string বদলানো গেল না");
                    }
                    strings[i] = nv;
                    anyChanged = true;
                }
            }
        }
        if (!anyChanged) { fixDexHeader(b); return; }

        // 2. Re-sort string_ids by transformed content (UTF-16 order,
        //    which is what ART's verifier expects).
        Integer[] order = new Integer[stringIdsSize];
        for (int i = 0; i < stringIdsSize; i++) order[i] = i;
        Arrays.sort(order, (x, y) -> strings[x].compareTo(strings[y]));
        int[] remap = new int[stringIdsSize]; // old index -> new index
        for (int newIdx = 0; newIdx < stringIdsSize; newIdx++) {
            remap[order[newIdx]] = newIdx;
        }
        boolean identity = true;
        for (int i = 0; i < stringIdsSize; i++) if (remap[i] != i) { identity = false; break; }
        if (identity) { fixDexHeader(b); return; }
        for (int newIdx = 0; newIdx < stringIdsSize; newIdx++) {
            put32(b, stringIdsOff + newIdx * 4, dataOffs[order[newIdx]]);
        }

        // 3. Remap every string-index reference.
        for (int i = 0; i < typeIdsSize; i++) {
            int o = typeIdsOff + i * 4;
            put32(b, o, remapIdx(remap, u32(b, o)));
        }
        for (int i = 0; i < protoIdsSize; i++) {
            int o = protoIdsOff + i * 12; // shorty_idx
            put32(b, o, remapIdx(remap, u32(b, o)));
        }
        for (int i = 0; i < fieldIdsSize; i++) {
            int o = fieldIdsOff + i * 8 + 4; // name_idx
            put32(b, o, remapIdx(remap, u32(b, o)));
        }
        for (int i = 0; i < methodIdsSize; i++) {
            int o = methodIdsOff + i * 8 + 4; // name_idx
            put32(b, o, remapIdx(remap, u32(b, o)));
        }
        for (int i = 0; i < classDefsSize; i++) {
            int o = classDefsOff + i * 32 + 16; // source_file_idx
            int v = u32(b, o);
            if (v != -1) put32(b, o, remapIdx(remap, v));
        }

        // Sections from map_list: code items, annotations, encoded arrays.
        if (mapOff <= 0 || mapOff + 4 > b.length) {
            throw new CloneException("dex map_list নেই — এই app clone করা যাবে না");
        }
        int mapSize = u32(b, mapOff);
        for (int i = 0; i < mapSize; i++) {
            int e = mapOff + 4 + i * 12;
            if (e + 12 > b.length) break;
            int type = u16(b, e);
            int count = u32(b, e + 4);
            int off = u32(b, e + 8);
            if (type == 0x2001) {          // CODE_ITEM
                patchCodeItems(b, off, count, remap);
            } else if (type == 0x2004) {   // ANNOTATION_ITEM
                int pos = off;
                for (int k = 0; k < count; k++) {
                    pos++; // visibility byte
                    pos = patchEncodedAnnotation(b, pos, remap);
                }
            } else if (type == 0x2005) {   // ENCODED_ARRAY (static values, call sites)
                int pos = off;
                for (int k = 0; k < count; k++) pos = patchEncodedArray(b, pos, remap);
            }
        }
        fixDexHeader(b);
    }

    private static int remapIdx(int[] remap, int idx) throws CloneException {
        if (idx < 0 || idx >= remap.length) {
            throw new CloneException("dex string index নষ্ট");
        }
        return remap[idx];
    }

    private static void put32(byte[] b, int o, int v) {
        b[o] = (byte) v; b[o + 1] = (byte) (v >> 8);
        b[o + 2] = (byte) (v >> 16); b[o + 3] = (byte) (v >> 24);
    }
    private static void put16(byte[] b, int o, int v) {
        b[o] = (byte) v; b[o + 1] = (byte) (v >> 8);
    }

    private static String readDexString(byte[] b, int dataOff) {
        if (dataOff <= 0 || dataOff >= b.length) return "";
        int pos = dataOff;
        while (pos < b.length && (b[pos++] & 0x80) != 0) { /* uleb128 length */ }
        int start = pos, end = start;
        while (end < b.length && b[end] != 0) end++;
        return decodeMutf8(b, start, end - start);
    }

    private static boolean writeDexString(byte[] b, int dataOff, String nv) {
        int pos = dataOff;
        while (pos < b.length && (b[pos++] & 0x80) != 0) { }
        int start = pos, end = start;
        while (end < b.length && b[end] != 0) end++;
        byte[] nb = nv.getBytes(StandardCharsets.UTF_8);
        if (nb.length != end - start) return false;
        System.arraycopy(nb, 0, b, start, nb.length);
        return true;
    }

    /** MUTF-8 decode good enough for ordering/comparison: standard UTF-8
     *  plus the C0 80 NUL encoding and surrogate pairs (which UTF-8
     *  decoding of CESU-8 style data reproduces as surrogate chars). */
    private static String decodeMutf8(byte[] b, int off, int len) {
        StringBuilder sb = new StringBuilder(len);
        int i = off, end = off + len;
        while (i < end) {
            int c = b[i] & 0xFF;
            if (c < 0x80) { sb.append((char) c); i++; }
            else if ((c & 0xE0) == 0xC0 && i + 1 < end) {
                sb.append((char) (((c & 0x1F) << 6) | (b[i + 1] & 0x3F)));
                i += 2;
            } else if ((c & 0xF0) == 0xE0 && i + 2 < end) {
                sb.append((char) (((c & 0x0F) << 12) | ((b[i + 1] & 0x3F) << 6)
                        | (b[i + 2] & 0x3F)));
                i += 3;
            } else { sb.append((char) c); i++; }
        }
        return sb.toString();
    }

    // --- encoded values / annotations ---

    private static int[] readUleb(byte[] b, int pos) {
        int result = 0, shift = 0, p = pos;
        while (p < b.length) {
            int v = b[p++] & 0xFF;
            result |= (v & 0x7F) << shift;
            if ((v & 0x80) == 0) break;
            shift += 7;
            if (shift > 35) break;
        }
        return new int[]{result, p};
    }

    private static int ulebLen(int v) {
        int n = 1;
        while ((v >>>= 7) != 0) n++;
        return n;
    }

    /** Patch a uleb128 string index in place; retryable if length changes. */
    private static int patchUlebStringIdx(byte[] b, int pos, int[] remap)
            throws CloneException {
        int[] r = readUleb(b, pos);
        int newIdx = remapIdx(remap, r[0]);
        if (ulebLen(newIdx) != r[1] - pos) {
            throw new DexRetry("dex annotation index আকার বদলে যাচ্ছে");
        }
        int v = newIdx, p = pos;
        while (true) {
            int cur = v & 0x7F;
            v >>>= 7;
            if (v == 0) { b[p++] = (byte) cur; break; }
            b[p++] = (byte) (cur | 0x80);
        }
        return r[1];
    }

    private static int patchEncodedArray(byte[] b, int pos, int[] remap)
            throws CloneException {
        int[] r = readUleb(b, pos);
        pos = r[1];
        for (int i = 0; i < r[0]; i++) pos = patchEncodedValue(b, pos, remap);
        return pos;
    }

    private static int patchEncodedAnnotation(byte[] b, int pos, int[] remap)
            throws CloneException {
        int[] r = readUleb(b, pos); // type_idx (not a string)
        pos = r[1];
        r = readUleb(b, pos);       // element count
        pos = r[1];
        for (int i = 0; i < r[0]; i++) {
            pos = patchUlebStringIdx(b, pos, remap); // element name_idx
            pos = patchEncodedValue(b, pos, remap);
        }
        return pos;
    }

    private static int patchEncodedValue(byte[] b, int pos, int[] remap)
            throws CloneException {
        int header = b[pos] & 0xFF;
        int type = header & 0x1F;
        int arg = (header >> 5) & 0x7;
        pos++;
        switch (type) {
            case 0x17: { // VALUE_STRING
                int size = arg + 1;
                int idx = 0;
                for (int i = 0; i < size; i++) idx |= (b[pos + i] & 0xFF) << (8 * i);
                int newIdx = remapIdx(remap, idx);
                int need = 1;
                while ((newIdx >>> (8 * need)) != 0) need++;
                if (need > size) throw new DexRetry("dex string value আকার বদলে যাচ্ছে");
                for (int i = 0; i < size; i++) b[pos + i] = (byte) (newIdx >> (8 * i));
                return pos + size;
            }
            case 0x1C: // VALUE_ARRAY
                return patchEncodedArray(b, pos, remap);
            case 0x1D: // VALUE_ANNOTATION
                return patchEncodedAnnotation(b, pos, remap);
            case 0x1E: // VALUE_NULL
            case 0x1F: // VALUE_BOOLEAN (arg holds value)
                return pos;
            default:   // numeric / type / field / method / enum: arg+1 bytes
                return pos + arg + 1;
        }
    }

    // --- code items: patch const-string, strip debug info ---

    // Instruction lengths in 16-bit code units, by opcode (dex spec).
    private static final byte[] OP_LEN = new byte[256];
    static {
        int[] lens = {
            1,1,2,3,1,2,3,1,2,3,1,1,1,1,1,1, // 00-0f
            1,1,1,2,3,2,2,3,5,2,2,3,2,1,1,2, // 10-1f
            2,1,2,2,3,3,3,1,1,2,3,3,3,2,2,2, // 20-2f
            2,2,2,2,2,2,2,2,2,2,2,2,2,1,1,1, // 30-3f (3e-3f unused)
            1,1,1,1,2,2,2,2,2,2,2,2,2,2,2,2, // 40-4f (40-43 unused)
            2,2,2,2,2,2,2,2,2,2,2,2,2,2,2,2, // 50-5f
            2,2,2,2,2,2,2,2,2,2,2,2,2,2,3,3, // 60-6f
            3,3,3,1,3,3,3,3,3,1,1,1,1,1,1,1, // 70-7f (73,79,7a unused)
            1,1,1,1,1,1,1,1,1,1,1,1,1,1,1,1, // 80-8f
            2,2,2,2,2,2,2,2,2,2,2,2,2,2,2,2, // 90-9f
            2,2,2,2,2,2,2,2,2,2,2,2,2,2,2,2, // a0-af
            1,1,1,1,1,1,1,1,1,1,1,1,1,1,1,1, // b0-bf
            1,1,1,1,1,1,1,1,1,1,1,1,1,1,1,1, // c0-cf
            2,2,2,2,2,2,2,2,2,2,2,2,2,2,2,1, // d0-df (df is lit8, fixed below)
            1,1,2,1,1,1,1,1,1,1,1,1,1,1,1,1, // e0-ef (e2 lit8)
            1,1,1,1,1,1,1,1,1,1,4,4,3,3,2,2  // f0-ff
        };
        for (int i = 0; i < 256; i++) OP_LEN[i] = (byte) lens[i];
        OP_LEN[0x3D] = 2; OP_LEN[0xDF] = 2; OP_LEN[0xE0] = 2; OP_LEN[0xE1] = 2; OP_LEN[0xE2] = 2;
    }

    private static void patchCodeItems(byte[] b, int off, int count, int[] remap)
            throws CloneException {
        int pos = off;
        for (int k = 0; k < count; k++) {
            if (pos + 16 > b.length) throw new CloneException("dex code item নষ্ট");
            int triesSize = u16(b, pos + 6);
            int insnsSize = u32(b, pos + 12);
            int insnsOff = pos + 16;
            // Strip debug info: it contains string indices in variable
            // length form; losing line numbers is harmless at runtime.
            put32(b, pos + 8, 0);
            int pc = 0;
            while (pc < insnsSize) {
                int at = insnsOff + pc * 2;
                int unit = u16(b, at);
                int op = unit & 0xFF;
                if (op == 0x00 && (unit >> 8) != 0) { // payload pseudo-insn
                    int ident = unit >> 8;
                    if (ident == 1) {          // packed-switch
                        pc += 4 + 2 * u16(b, at + 2);
                    } else if (ident == 2) {   // sparse-switch
                        pc += 2 + 4 * u16(b, at + 2);
                    } else if (ident == 3) {   // fill-array-data
                        int width = u16(b, at + 2);
                        int size = u32(b, at + 4);
                        pc += 4 + (int) (((long) size * width + 1) / 2);
                    } else {
                        throw new CloneException("dex payload অজানা");
                    }
                    continue;
                }
                if (op == 0x1A) {              // const-string (16-bit idx)
                    int idx = u16(b, at + 2);
                    int newIdx = remapIdx(remap, idx);
                    if (newIdx > 0xFFFF) throw new DexRetry("const-string index বড় হয়ে যাচ্ছে");
                    put16(b, at + 2, newIdx);
                } else if (op == 0x1B) {       // const-string/jumbo
                    int idx = u32(b, at + 2);
                    put32(b, at + 2, remapIdx(remap, idx));
                }
                pc += OP_LEN[op];
            }
            int end = insnsOff + insnsSize * 2;
            if (triesSize > 0) {
                if ((insnsSize & 1) != 0) end += 2; // padding
                end += triesSize * 8;               // try items
                // encoded catch handler list: uleb count, then handlers
                int[] r = readUleb(b, end);
                end = r[1];
                for (int h = 0; h < r[0]; h++) {
                    int[] hr = readSleb(b, end);
                    end = hr[1];
                    int pairs = Math.abs(hr[0]);
                    for (int p = 0; p < pairs; p++) {
                        end = readUleb(b, end)[1]; // type_idx
                        end = readUleb(b, end)[1]; // address
                    }
                    if (hr[0] <= 0) end = readUleb(b, end)[1]; // catch-all addr
                }
            }
            // code items are 4-byte aligned
            pos = (end + 3) & ~3;
        }
    }

    private static int[] readSleb(byte[] b, int pos) {
        int result = 0, shift = 0, p = pos;
        while (p < b.length) {
            int v = b[p++] & 0xFF;
            result |= (v & 0x7F) << shift;
            shift += 7;
            if ((v & 0x80) == 0) {
                if (shift < 32 && (v & 0x40) != 0) result |= -(1 << shift);
                break;
            }
        }
        return new int[]{result, p};
    }

    private static void fixDexHeader(byte[] b) throws CloneException {
        try {
            MessageDigest sha1 = MessageDigest.getInstance("SHA-1");
            sha1.update(b, 32, b.length - 32);
            byte[] digest = sha1.digest();
            System.arraycopy(digest, 0, b, 12, 20);
            java.util.zip.Adler32 adler = new java.util.zip.Adler32();
            adler.update(b, 12, b.length - 12);
            long v = adler.getValue();
            b[8] = (byte) v; b[9] = (byte) (v >> 8);
            b[10] = (byte) (v >> 16); b[11] = (byte) (v >> 24);
        } catch (Exception e) {
            throw new CloneException("Dex checksum ঠিক করা গেল না", e);
        }
    }

    // ------------------------------------------------------------------
    // Whole-APK clone (one file: base or one split)
    // ------------------------------------------------------------------

    private static boolean isSignatureFile(String name) {
        String up = name.toUpperCase();
        if (!up.startsWith("META-INF/")) return false;
        String leaf = up.substring("META-INF/".length());
        return leaf.equals("MANIFEST.MF") || leaf.endsWith(".SF")
                || leaf.endsWith(".RSA") || leaf.endsWith(".DSA")
                || leaf.endsWith(".EC") || leaf.startsWith("SIG-");
    }

    private static boolean isDex(String name) {
        return name.matches("classes[0-9]*\\.dex");
    }

    /**
     * Clone one APK file to {@code outUnsigned} (patched, unsigned).
     * {@code sharedSets} carries protect/force strings learned from the
     * base manifest so splits are patched consistently; pass null for
     * the base APK and reuse the returned value for splits.
     */
    public static String[][] cloneOneApk(File in, File outUnsigned,
                                         String oldPkg, String newPkg,
                                         String[][] sharedSets,
                                         Progress progress, int pctFrom, int pctTo)
            throws CloneException {
        Set<String> protect = new HashSet<>();
        Set<String> force = new HashSet<>();
        if (sharedSets != null) {
            protect.addAll(Arrays.asList(sharedSets[0]));
            force.addAll(Arrays.asList(sharedSets[1]));
        }
        force.add(oldPkg);

        try (ZipFile zip = new ZipFile(in)) {
            List<? extends ZipEntry> entries = Collections.list(zip.entries());
            // First pass: patch manifest first to learn protect/force sets.
            byte[] manifestBytes = null;
            ZipEntry manifestEntry = zip.getEntry("AndroidManifest.xml");
            if (manifestEntry == null) {
                throw new CloneException("APK-তে AndroidManifest.xml নেই");
            }
            manifestBytes = readAll(zip, manifestEntry);
            String[][] sets = patchManifest(manifestBytes, oldPkg, newPkg);
            protect.addAll(Arrays.asList(sets[0]));
            force.addAll(Arrays.asList(sets[1]));
            protect.removeAll(force);

            long totalBytes = 0;
            for (ZipEntry e : entries) totalBytes += Math.max(0, e.getSize());
            long doneBytes = 0;

            CountingOutputStream counting = new CountingOutputStream(
                    new BufferedOutputStream(new FileOutputStream(outUnsigned), 1 << 16));
            try (ZipOutputStream zos = new ZipOutputStream(counting)) {
                zos.setLevel(6);
                byte[] buf = new byte[1 << 16];
                for (ZipEntry e : entries) {
                    String name = e.getName();
                    if (e.isDirectory() || isSignatureFile(name)) continue;
                    boolean patchable = name.equals("AndroidManifest.xml")
                            || name.equals("resources.arsc") || isDex(name);
                    byte[] patched = null;
                    if (name.equals("AndroidManifest.xml")) {
                        patched = manifestBytes;
                    } else if (patchable) {
                        patched = readAll(zip, e);
                        if (name.equals("resources.arsc")) {
                            patchArsc(patched, oldPkg, newPkg, protect, force);
                        } else {
                            patchDex(patched, oldPkg, newPkg, protect, force);
                        }
                    }

                    ZipEntry out = new ZipEntry(name);
                    out.setTime(e.getTime());
                    boolean stored = e.getMethod() == ZipEntry.STORED
                            || name.equals("resources.arsc");
                    if (stored) {
                        long size = patched != null ? patched.length : e.getSize();
                        long crc;
                        if (patched != null) {
                            CRC32 c = new CRC32(); c.update(patched); crc = c.getValue();
                        } else {
                            crc = e.getCrc();
                        }
                        out.setMethod(ZipEntry.STORED);
                        out.setSize(size);
                        out.setCompressedSize(size);
                        out.setCrc(crc);
                        int align = name.endsWith(".so") ? 4096 : 4;
                        out.setExtra(alignmentExtra(counting.count, name, align));
                    } else {
                        out.setMethod(ZipEntry.DEFLATED);
                    }
                    zos.putNextEntry(out);
                    if (patched != null) {
                        zos.write(patched);
                    } else {
                        try (InputStream is = new BufferedInputStream(
                                zip.getInputStream(e), 1 << 16)) {
                            int n;
                            while ((n = is.read(buf)) > 0) zos.write(buf, 0, n);
                        }
                    }
                    zos.closeEntry();
                    doneBytes += Math.max(0, e.getSize());
                    if (progress != null && totalBytes > 0) {
                        int pct = pctFrom + (int) ((pctTo - pctFrom)
                                * Math.min(1.0, (double) doneBytes / totalBytes));
                        progress.onProgress(pct, "Clone তৈরি হচ্ছে…");
                    }
                }
            }
        } catch (CloneException ce) {
            throw ce;
        } catch (IOException ioe) {
            throw new CloneException("APK পড়তে/লিখতে সমস্যা: " + ioe.getMessage(), ioe);
        } catch (OutOfMemoryError oom) {
            throw new CloneException("মেমরি কম — app-টা অনেক বড়, আবার চেষ্টা করো", oom);
        }
        return new String[][]{
                protect.toArray(new String[0]), force.toArray(new String[0])};
    }

    /** Extra field that pads the local header so entry data starts at an
     *  aligned offset (same trick zipalign uses). */
    private static byte[] alignmentExtra(long currentOffset, String name, int align) {
        int nameLen = name.getBytes(StandardCharsets.UTF_8).length;
        long headerEnd = currentOffset + 30 + nameLen + 4; // + extra header itself
        int pad = (int) ((align - (headerEnd % align)) % align);
        byte[] extra = new byte[4 + pad];
        extra[0] = 0x35; extra[1] = (byte) 0xD9; // 0xD935 alignment extra
        extra[2] = (byte) (pad & 0xFF);
        extra[3] = (byte) ((pad >> 8) & 0xFF);
        return extra;
    }

    private static final class CountingOutputStream extends OutputStream {
        private final OutputStream out;
        long count = 0;
        CountingOutputStream(OutputStream out) { this.out = out; }
        @Override public void write(int b) throws IOException { out.write(b); count++; }
        @Override public void write(byte[] b, int off, int len) throws IOException {
            out.write(b, off, len); count += len;
        }
        @Override public void flush() throws IOException { out.flush(); }
        @Override public void close() throws IOException { out.close(); }
    }

    private static byte[] readAll(ZipFile zip, ZipEntry e) throws IOException {
        try (InputStream is = zip.getInputStream(e);
             ByteArrayOutputStream bos = new ByteArrayOutputStream()) {
            byte[] buf = new byte[1 << 16];
            int n;
            while ((n = is.read(buf)) > 0) bos.write(buf, 0, n);
            return bos.toByteArray();
        }
    }

    // ------------------------------------------------------------------
    // Signing key (generated on device, stored in app-private storage)
    // ------------------------------------------------------------------

    public static final class CloneKey {
        public final PrivateKey privateKey;
        public final X509Certificate certificate;
        CloneKey(PrivateKey k, X509Certificate c) { privateKey = k; certificate = c; }
    }

    /** Load the clone-signing key from {@code dir}, creating it on first use.
     *  The same key signs every clone so a clone can later be updated by
     *  re-cloning a newer version of the original app. */
    public static CloneKey loadOrCreateKey(File dir) throws CloneException {
        try {
            // v1.0.0 bug: the "keys" folder was never created, so the
            // first write failed with FileNotFoundException on a real
            // phone. Create it (and fall back to the parent folder if
            // that somehow fails) before touching any file.
            File useDir = ensureDir(dir);
            File keyFile = new File(useDir, "clone-key.pkcs8");
            File certFile = new File(useDir, "clone-cert.der");
            if (keyFile.isFile() && certFile.isFile()
                    && keyFile.length() > 0 && certFile.length() > 0) {
                try {
                    byte[] kb = readFile(keyFile);
                    java.security.KeyFactory kf =
                            java.security.KeyFactory.getInstance("RSA");
                    PrivateKey pk = kf.generatePrivate(
                            new java.security.spec.PKCS8EncodedKeySpec(kb));
                    X509Certificate cert = (X509Certificate) CertificateFactory
                            .getInstance("X.509")
                            .generateCertificate(new java.io.ByteArrayInputStream(
                                    readFile(certFile)));
                    if (pk != null && cert != null) return new CloneKey(pk, cert);
                } catch (Exception corrupt) {
                    // Stored key is unreadable: keep it aside and make a
                    // fresh one instead of failing every clone forever.
                    // (Old clones keep working; only re-clone updates of
                    // those would need uninstall + fresh clone.)
                    keyFile.renameTo(new File(useDir, "clone-key.pkcs8.bad"));
                    certFile.renameTo(new File(useDir, "clone-cert.der.bad"));
                }
            }
            KeyPairGenerator gen = KeyPairGenerator.getInstance("RSA");
            gen.initialize(2048);
            KeyPair kp = gen.generateKeyPair();
            byte[] encoded = kp.getPrivate().getEncoded();
            if (encoded == null || encoded.length == 0) {
                throw new CloneException(
                        "Clone signing key তৈরি করা গেল না (key encoding খালি)");
            }
            byte[] certDer = makeSelfSignedCert(kp);
            X509Certificate cert = (X509Certificate) CertificateFactory
                    .getInstance("X.509")
                    .generateCertificate(new java.io.ByteArrayInputStream(certDer));
            writeFile(keyFile, encoded);
            writeFile(certFile, certDer);
            return new CloneKey(kp.getPrivate(), cert);
        } catch (CloneException ce) {
            throw ce;
        } catch (Exception e) {
            throw new CloneException("Clone signing key তৈরি করা গেল না ("
                    + describe(e) + ")", e);
        }
    }

    /** Short "ClassName: message" for error dialogs, so a failure on
     *  the phone shows its real cause instead of a generic line. */
    public static String describe(Throwable t) {
        if (t == null) return "অজানা সমস্যা";
        String msg = t.getMessage();
        String s = t.getClass().getSimpleName()
                + (msg == null || msg.isEmpty() ? "" : ": " + msg);
        Throwable cause = t.getCause();
        if (cause != null && cause != t) s += " ← " + describe(cause);
        return s;
    }

    private static File ensureDir(File dir) throws IOException {
        if (dir.isDirectory()) return dir;
        if (dir.mkdirs() && dir.isDirectory()) return dir;
        File parent = dir.getParentFile();
        if (parent != null && (parent.isDirectory() || parent.mkdirs())) {
            return parent;
        }
        throw new IOException("key ফোল্ডার তৈরি করা গেল না: "
                + dir.getAbsolutePath());
    }

    private static byte[] readFile(File f) throws IOException {
        try (InputStream is = new FileInputStream(f);
             ByteArrayOutputStream bos = new ByteArrayOutputStream()) {
            byte[] buf = new byte[8192]; int n;
            while ((n = is.read(buf)) > 0) bos.write(buf, 0, n);
            return bos.toByteArray();
        }
    }

    private static void writeFile(File f, byte[] data) throws IOException {
        File parent = f.getParentFile();
        if (parent != null && !parent.isDirectory()) parent.mkdirs();
        File tmp = new File(parent, f.getName() + ".tmp");
        try (OutputStream os = new FileOutputStream(tmp)) { os.write(data); }
        if (!tmp.renameTo(f)) {
            try (OutputStream os = new FileOutputStream(f)) { os.write(data); }
            tmp.delete();
        }
    }

    // Minimal X.509 self-signed certificate (DER), original code.
    private static byte[] makeSelfSignedCert(KeyPair kp) throws Exception {
        // TBSCertificate
        ByteArrayOutputStream tbs = new ByteArrayOutputStream();
        // version [0] EXPLICIT INTEGER 2 (v3)
        tbs.write(der(0xA0, der(0x02, new byte[]{2})));
        // serial
        BigInteger serial = new BigInteger(64, new java.security.SecureRandom())
                .abs().add(BigInteger.ONE);
        tbs.write(der(0x02, serial.toByteArray()));
        // signature algorithm sha256WithRSAEncryption
        byte[] algId = der(0x30, concat(
                der(0x06, new byte[]{0x2A, (byte) 0x86, 0x48, (byte) 0x86, (byte) 0xF7,
                        0x0D, 0x01, 0x01, 0x0B}),
                der(0x05, new byte[0])));
        tbs.write(algId);
        // issuer = subject CN=Clonenix
        byte[] name = der(0x30, der(0x31, der(0x30, concat(
                der(0x06, new byte[]{0x55, 0x04, 0x03}),
                der(0x0C, "Clonenix".getBytes(StandardCharsets.UTF_8))))));
        tbs.write(name);
        // validity: now-1day .. now+30years (UTCTime / GeneralizedTime)
        long now = System.currentTimeMillis();
        byte[] validity = der(0x30, concat(
                derTime(new Date(now - 86400000L)),
                derTime(new Date(now + 30L * 365 * 86400000L))));
        tbs.write(validity);
        tbs.write(name); // subject
        // subjectPublicKeyInfo (already DER from JCA)
        tbs.write(kp.getPublic().getEncoded());
        byte[] tbsBytes = der(0x30, tbs.toByteArray());

        Signature sig = Signature.getInstance("SHA256withRSA");
        sig.initSign(kp.getPrivate());
        sig.update(tbsBytes);
        byte[] signature = sig.sign();
        byte[] bitString = der(0x03, concat(new byte[]{0}, signature));
        return der(0x30, concat(tbsBytes, algId, bitString));
    }

    private static byte[] derTime(Date d) throws IOException {
        java.util.Calendar cal = java.util.Calendar.getInstance(
                java.util.TimeZone.getTimeZone("UTC"));
        cal.setTime(d);
        int year = cal.get(java.util.Calendar.YEAR);
        String s = String.format(java.util.Locale.US, "%04d%02d%02d%02d%02d%02dZ",
                year, cal.get(java.util.Calendar.MONTH) + 1,
                cal.get(java.util.Calendar.DAY_OF_MONTH),
                cal.get(java.util.Calendar.HOUR_OF_DAY),
                cal.get(java.util.Calendar.MINUTE),
                cal.get(java.util.Calendar.SECOND));
        if (year >= 1950 && year < 2050) {
            return der(0x17, s.substring(2).getBytes(StandardCharsets.US_ASCII));
        }
        return der(0x18, s.getBytes(StandardCharsets.US_ASCII));
    }

    private static byte[] der(int tag, byte[] content) throws IOException {
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        out.write(tag);
        int len = content.length;
        if (len < 128) {
            out.write(len);
        } else if (len < 256) {
            out.write(0x81); out.write(len);
        } else {
            out.write(0x82); out.write(len >> 8); out.write(len & 0xFF);
        }
        out.write(content);
        return out.toByteArray();
    }

    private static byte[] concat(byte[]... parts) throws IOException {
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        for (byte[] p : parts) out.write(p);
        return out.toByteArray();
    }

    /** Sign a patched APK (v1 + v2 + v3) with the clone key. */
    public static void signApk(File inUnsigned, File outSigned, CloneKey key)
            throws CloneException {
        try {
            ApkSigner.SignerConfig signer = new ApkSigner.SignerConfig.Builder(
                    "CLONENIX", key.privateKey,
                    Collections.singletonList(key.certificate)).build();
            new ApkSigner.Builder(Collections.singletonList(signer))
                    .setInputApk(inUnsigned)
                    .setOutputApk(outSigned)
                    .setMinSdkVersion(21)
                    .setV1SigningEnabled(true)
                    .setV2SigningEnabled(true)
                    .setV3SigningEnabled(true)
                    .setV4SigningEnabled(false)
                    .setAlignmentPreserved(true)
                    .setLibraryPageAlignmentBytes(4096)
                    .setCreatedBy("Clonenix")
                    .build()
                    .sign();
        } catch (Exception e) {
            throw new CloneException("Clone sign করা গেল না (" + describe(e) + ")", e);
        }
    }
}
