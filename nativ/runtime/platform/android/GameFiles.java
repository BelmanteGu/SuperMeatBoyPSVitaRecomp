/* The player's own copy of the game, as they have it, into app0: a .7z, .zip or .vpk with the game's folder in it, encrypted (as a
 * NoNpDrm dump leaves it, its licence in sce_sys/package/work.bin or a .rif beside it) or plain. No Android here: the test runs it
 * on a PC (runtime/tests/GameFilesCheck.java).
 *   unpack()    every file of the archive into a folder, checked with the archive's own CRCs
 *   root()      the folder in it that holds this title (sce_sys/param.sfo)
 *   decrypt()   the files in place, sector by sector (PFS; the algorithm is decrypt/vitadecrypt/pfs.py's), each sector's signature checked
 *   verify()    every data file of the version this APK was made for, by path and size (assets/nativ/files.txt) */
package org.projectnativ.app;

import java.io.EOFException;
import java.io.File;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.io.RandomAccessFile;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.nio.channels.FileChannel;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.zip.CRC32;
import java.util.zip.ZipEntry;
import java.util.zip.ZipException;
import java.util.zip.ZipInputStream;

import javax.crypto.Cipher;
import javax.crypto.Mac;
import javax.crypto.spec.IvParameterSpec;
import javax.crypto.spec.SecretKeySpec;

final class GameFiles {
    interface Progress { void at(int thousandths); }
    /** something the player can act on, in both languages */
    static final class Wrong extends IOException { final String pt, en; Wrong(String pt, String en) { super(en); this.pt = pt; this.en = en; } }

    private final String title; private final Map<String, Long> want; private final Progress progress;
    private final byte[] buf = new byte[1 << 16];

    /** want: files.txt ("size path" lines) */
    GameFiles(String title, String want, Progress progress) {
        this.title = title; this.progress = progress; this.want = new LinkedHashMap<>();
        for (String l : want.split("\n")) { int i = l.indexOf(' '); if (i > 0) this.want.put(l.substring(i + 1), Long.parseLong(l.substring(0, i))); }
    }

    private static Wrong other() { return new Wrong("Este arquivo não tem este jogo, ou é de outra versão.", "This file does not hold this game, or it is another version."); }
    private static Wrong damaged(String n) { return new Wrong("O arquivo está danificado: " + n, "The file is damaged: " + n); }

    private int fd;
    /** the archive as the folder app0, through the empty folder tmp (same storage). fd: its descriptor for the C decoder, or -1 */
    void run(FileChannel f, int fd, File tmp, File app0) throws Exception {
        this.fd = fd;
        ByteBuffer m = ByteBuffer.allocate(6); f.position(0); while (m.hasRemaining() && f.read(m) > 0) { }
        byte[] s = m.array(); final boolean seven = s[0] == '7' && s[1] == 'z' && s[2] == (byte) 0xbc && s[3] == (byte) 0xaf;
        if (!seven && !(s[0] == 'P' && s[1] == 'K')) throw new Wrong("Escolha um arquivo .vpk, .7z ou .zip.", "Choose a .vpk, .7z or .zip file.");
        try { if (seven) new Seven(f).unpack(tmp); else unzip(f, tmp); }
        catch (Wrong e) { throw e; }
        catch (EOFException | ZipException | RuntimeException | Lzma.Bad e) { throw damaged(seven ? ".7z" : ".zip"); }
        File root = root(tmp, 0); if (root == null) throw other();
        if (new File(root, "sce_pfs/files.db").isFile()) decrypt(root, licence(root, tmp));
        verify(root);
        if (!root.renameTo(app0)) throw new IOException("rename to " + app0);
        progress.at(1000);
    }

    private File target(File dir, String name) throws IOException {
        name = name.replace('\\', '/'); while (name.startsWith("/")) name = name.substring(1);
        for (String p : name.split("/")) if (p.equals("..")) throw damaged(name);
        return new File(dir, name);
    }

    // ---- .zip / .vpk   (buffered: ZipInputStream itself reads 512 bytes at a time)
    private void unzip(FileChannel f, File dir) throws IOException {
        f.position(0); final long all = Math.max(1, f.size());
        try (ZipInputStream z = new ZipInputStream(new java.io.BufferedInputStream(new At(f, 0, all), 1 << 18))) {
            for (ZipEntry e; (e = z.getNextEntry()) != null; ) {
                File o = target(dir, e.getName()); if (e.isDirectory()) { o.mkdirs(); continue; }
                o.getParentFile().mkdirs();
                try (OutputStream out = new FileOutputStream(o)) { for (int k; (k = z.read(buf)) > 0; ) { out.write(buf, 0, k); progress.at((int) (f.position() * 850 / all)); } }
            }
        }
    }

    /* part of the file as a stream */
    private static final class At extends InputStream {
        private final FileChannel f; private long left; private final ByteBuffer one = ByteBuffer.allocate(1);
        At(FileChannel f, long at, long n) throws IOException { this.f = f; f.position(at); left = n; }
        @Override public int read(byte[] b, int off, int n) throws IOException {
            if (left <= 0) return -1; int k = f.read(ByteBuffer.wrap(b, off, (int) Math.min(n, left))); if (k > 0) left -= k; return k;
        }
        @Override public int read() throws IOException { one.clear(); if (left <= 0 || f.read(one) <= 0) return -1; left--; return one.get(0) & 0xff; }
    }

    // ---- .7z
    private static final class Folder { byte[] id, props; long size; Long crc; int subs = 1; }
    private final class Seven {
        private final FileChannel f; private ByteBuffer h;
        private long packAt; private long[] packs = {}; private final List<Folder> folders = new ArrayList<>();
        private final List<Long> sizes = new ArrayList<>(); private final List<Long> crcs = new ArrayList<>();
        private String[] names = {}; private boolean[] empty = {}, file = {};

        Seven(FileChannel f) throws IOException {
            this.f = f; ByteBuffer s = bytes(0, 32); long at = s.getLong(12), n = s.getLong(20);
            if (at < 0 || n <= 0 || n > 64 << 20 || 32 + at + n > f.size()) throw damaged(".7z");
            h = bytes(32 + at, (int) n); if (crc(h.array()) != (s.getInt(28) & 0xffffffffL)) throw damaged(".7z");
            int t = u8();
            while (t == 0x17) {   // (the header itself is packed)
                streams(); if (folders.isEmpty()) throw damaged(".7z"); Folder d = folders.get(0); byte[] b = new byte[(int) d.size];
                try (InputStream in = open(0)) { full(in, b, b.length); }
                if (d.crc != null && crc(b) != d.crc) throw damaged(".7z");
                h = ByteBuffer.wrap(b).order(ByteOrder.LITTLE_ENDIAN); folders.clear(); sizes.clear(); crcs.clear(); t = u8();
            }
            if (t != 1) throw damaged(".7z");
            for (t = u8(); t != 0; t = u8()) {
                if (t == 4) streams(); else if (t == 5) files(); else if (t == 2) { while (u8() != 0) skip(num()); } else throw damaged(".7z");
            }
        }
        private ByteBuffer bytes(long at, int n) throws IOException {
            ByteBuffer b = ByteBuffer.allocate(n).order(ByteOrder.LITTLE_ENDIAN); while (b.hasRemaining()) if (f.read(b, at + b.position()) <= 0) throw damaged(".7z"); b.flip(); return b;
        }
        private int u8() throws IOException { if (!h.hasRemaining()) throw damaged(".7z"); return h.get() & 0xff; }
        private void skip(long n) throws IOException { if (n < 0 || n > h.remaining()) throw damaged(".7z"); h.position(h.position() + (int) n); }
        private long num() throws IOException {
            int b = u8(), mask = 0x80; long v = 0;
            for (int i = 0; i < 8; i++, mask >>= 1) { if ((b & mask) == 0) return v | (long) (b & mask - 1) << 8 * i; v |= (long) u8() << 8 * i; }
            return v;
        }
        private int small() throws IOException { long v = num(); if (v < 0 || v > 1 << 20) throw damaged(".7z"); return (int) v; }
        private boolean[] bits(int n) throws IOException { boolean[] r = new boolean[n]; for (int i = 0, b = 0; i < n; i++) { if ((i & 7) == 0) b = u8(); r[i] = (b >> 7 - (i & 7) & 1) != 0; } return r; }
        private Long[] digests(int n) throws IOException { boolean[] d; if (u8() != 0) { d = new boolean[n]; Arrays.fill(d, true); } else d = bits(n); Long[] r = new Long[n]; for (int i = 0; i < n; i++) if (d[i]) r[i] = h.getInt() & 0xffffffffL; return r; }

        private void streams() throws IOException {
            for (int t = u8(); t != 0; t = u8()) {
                if (t == 6) {
                    packAt = 32 + num(); packs = new long[small()];
                    for (t = u8(); t != 0; t = u8()) if (t == 9) for (int i = 0; i < packs.length; i++) packs[i] = num(); else if (t == 10) digests(packs.length); else throw damaged(".7z");
                } else if (t == 7) {
                    if (u8() != 11) throw damaged(".7z"); int n = small(); if (u8() != 0) throw damaged(".7z");
                    for (int i = 0; i < n; i++) {
                        if (small() != 1) throw unknown(); Folder d = new Folder(); int c = u8(); if ((c & 0xd0) != 0) throw unknown();   // (one simple coder: what LZMA, LZMA2 and Copy archives have)
                        d.id = new byte[c & 15]; h.get(d.id); d.props = new byte[(c & 32) != 0 ? small() : 0]; h.get(d.props); folders.add(d);
                    }
                    if (u8() != 12) throw damaged(".7z"); for (Folder d : folders) d.size = num();
                    for (t = u8(); t != 0; t = u8()) if (t == 10) { Long[] c = digests(n); for (int i = 0; i < n; i++) folders.get(i).crc = c[i]; } else throw damaged(".7z");
                    subs(null);
                } else if (t == 8) { sizes.clear(); crcs.clear(); subs(this); }
                else throw damaged(".7z");
            }
        }
        /* the files in each folder: one each until the archive says otherwise */
        private void subs(Object said) throws IOException {
            int t = said == null ? 0 : u8();
            if (t == 13) { for (Folder d : folders) d.subs = small(); t = u8(); }
            for (Folder d : folders) { long left = d.size; for (int i = 0; i < d.subs; i++) { long n = left; if (i < d.subs - 1) { if (t != 9) throw damaged(".7z"); n = num(); } left -= n; if (n < 0 || left < 0) throw damaged(".7z"); sizes.add(n); } }
            if (t == 9) t = u8();
            int ask = 0; for (Folder d : folders) if (d.subs != 1 || d.crc == null) ask += d.subs;
            Long[] c = new Long[ask]; while (t != 0) { if (t != 10) throw damaged(".7z"); c = digests(ask); t = u8(); }
            int k = 0; for (Folder d : folders) for (int i = 0; i < d.subs; i++) crcs.add(d.subs == 1 && d.crc != null ? d.crc : c[k++]);
        }
        private void files() throws IOException {
            int n = small(), none = 0; names = new String[n]; empty = new boolean[n]; file = new boolean[n];
            for (int t = u8(); t != 0; t = u8()) {
                long size = num(); int end = h.position() + (int) size; if (size < 0 || size > h.remaining()) throw damaged(".7z");
                if (t == 14) { empty = bits(n); none = 0; for (boolean b : empty) if (b) none++; }
                else if (t == 15) { boolean[] b = bits(none); for (int i = 0, k = 0; i < n; i++) if (empty[i]) file[i] = b[k++]; }
                else if (t == 17) {
                    if (u8() != 0) throw unknown();
                    for (int i = 0; i < n; i++) { StringBuilder s = new StringBuilder(); for (char c; (c = h.getChar()) != 0; ) s.append(c); names[i] = s.toString(); }
                }
                h.position(end);
            }
        }
        private Wrong unknown() { return new Wrong("Este .7z usa uma compactação que o app não abre. Extraia e compacte de novo como .zip.", "This .7z is packed in a way the app cannot open. Extract it and pack it again as a .zip."); }

        private InputStream open(int i) throws IOException {
            if (i >= packs.length) throw damaged(".7z"); long at = packAt; for (int k = 0; k < i; k++) at += packs[k]; Folder d = folders.get(i); InputStream in = new At(f, at, packs[i]);
            final boolean one = Arrays.equals(d.id, new byte[] {3, 1, 1}) && d.props.length == 5, two = Arrays.equals(d.id, new byte[] {0x21}) && d.props.length == 1;
            if ((one || two) && fd >= 0 && LzmaFast.ready) return new LzmaFast(fd, at, packs[i], two, d.props, d.size);
            if (one) return new Lzma(in, false, d.props, d.size);
            if (two) return new Lzma(in, true, d.props, d.size);
            if (Arrays.equals(d.id, new byte[] {0})) return in;
            throw unknown();
        }

        void unpack(File dir) throws IOException {
            // the game's big files by name first: the wrong archive is told at once, not minutes later
            for (Map.Entry<String, Long> w : want.entrySet()) if (w.getValue() > 1 << 20) { boolean has = false; for (String n : names) if (n != null && ("/" + n.replace('\\', '/')).endsWith("/" + w.getKey())) { has = true; break; } if (!has) throw other(); }
            long all = 1, done = 0; for (Folder d : folders) all += d.size;
            int next = 0, sub = 0; List<Integer> with = new ArrayList<>();
            for (int i = 0; i < names.length; i++) {
                if (names[i] == null) throw damaged(".7z"); File o = target(dir, names[i]);
                if (!empty[i]) with.add(i); else if (file[i]) { o.getParentFile().mkdirs(); new FileOutputStream(o).close(); } else o.mkdirs();
            }
            for (int k = 0; k < folders.size(); k++) try (InputStream in = open(k)) {
                for (int j = 0; j < folders.get(k).subs; j++, sub++) {
                    if (next >= with.size()) throw damaged(".7z"); String name = names[with.get(next++)]; File o = target(dir, name); o.getParentFile().mkdirs(); CRC32 c = new CRC32();
                    try (OutputStream out = new FileOutputStream(o)) {
                        for (long left = sizes.get(sub); left > 0; ) { int r = in.read(buf, 0, (int) Math.min(buf.length, left)); if (r <= 0) throw damaged(name); out.write(buf, 0, r); c.update(buf, 0, r); left -= r; done += r; progress.at((int) (done * 850 / all)); }
                    }
                    if (crcs.get(sub) != null && crcs.get(sub) != c.getValue()) throw damaged(name);
                }
            }
        }
    }

    private static long crc(byte[] b) { CRC32 c = new CRC32(); c.update(b); return c.getValue(); }
    private static void full(InputStream in, byte[] b, int n) throws IOException { for (int k = 0; k < n; ) { int r = in.read(b, k, n - k); if (r <= 0) throw new EOFException(); k += r; } }

    // ---- which folder, whose licence
    private File root(File d, int depth) throws IOException {
        File s = new File(d, "sce_sys/param.sfo");
        if (s.isFile()) { Map<String, String> v = sfo(Files.readAllBytes(s.toPath())); return title.equals(v.get("TITLE_ID")) && !"gp".equals(v.get("CATEGORY")) ? d : null; }   // (gp: an update's folder)
        File[] l = depth < 5 ? d.listFiles() : null; if (l == null) return null;
        for (File c : l) if (c.isDirectory()) { File r = root(c, depth + 1); if (r != null) return r; }
        return null;
    }

    static Map<String, String> sfo(byte[] b) {
        Map<String, String> r = new HashMap<>(); ByteBuffer p = ByteBuffer.wrap(b).order(ByteOrder.LITTLE_ENDIAN);
        try {
            if (p.getInt(0) != 0x46535000) return r; int keys = p.getInt(8), data = p.getInt(12), n = p.getInt(16);
            for (int i = 0; i < n; i++) { int e = 20 + 16 * i; if (p.getShort(e + 2) != 0x204) continue; int k = keys + (p.getShort(e) & 0xffff), v = data + p.getInt(e + 12); r.put(text(b, k), text(b, v)); }
        } catch (RuntimeException ignored) { }
        return r;
    }
    private static String text(byte[] b, int at) { int e = at; while (b[e] != 0) e++; return new String(b, at, e - at, StandardCharsets.UTF_8); }

    private byte[] licence(File root, File tmp) throws IOException {
        List<File> l = new ArrayList<>(); l.add(new File(root, "sce_sys/package/work.bin")); find(tmp, 0, l);
        for (File f : l) if (f.isFile() && (f.length() == 512 || f.length() == 1024)) {
            byte[] b = Files.readAllBytes(f.toPath()); if (new String(b, 16, 48, StandardCharsets.US_ASCII).contains(title)) return Arrays.copyOfRange(b, 80, 96);
        }
        throw new Wrong("Falta a licença do jogo neste arquivo (sce_sys/package/work.bin).", "The game's licence is not in this file (sce_sys/package/work.bin).");
    }
    private static void find(File d, int depth, List<File> into) { File[] l = depth < 7 ? d.listFiles() : null; if (l != null) for (File c : l) if (c.isDirectory()) find(c, depth + 1, into); else if (c.getName().endsWith(".rif") || c.getName().equals("work.bin")) into.add(c); }

    // ---- PFS
    private static byte[] hex(String s) { byte[] b = new byte[s.length() / 2]; for (int i = 0; i < b.length; i++) b[i] = (byte) Integer.parseInt(s.substring(2 * i, 2 * i + 2), 16); return b; }
    private static final byte[] KEY0 = hex("E462258B1F3121560745DB62B1436723D2BF80FE"), KEY1 = hex("AFE656BB3C17256A3C809F6E9BF19FDD5A388543"), IV0 = hex("74D20CC39881C213EE770B1010E4BEA7"), WRAP = hex("E12213B48016B0E99AB81F8EC02AD4A2");
    private static final int PAGE = 0x400, SECTOR = 0x8000;
    private final Mac mac; { try { mac = Mac.getInstance("HmacSHA1"); } catch (Exception e) { throw new IllegalStateException(e); } }

    private byte[] hmac(byte[] key, byte[] d, int n) throws Exception { mac.init(new SecretKeySpec(key, "HmacSHA1")); mac.update(d, 0, n); return mac.doFinal(); }
    private static byte[] ecb(int mode, byte[] key, byte[] d, int at) throws Exception { Cipher c = Cipher.getInstance("AES/ECB/NoPadding"); c.init(mode, new SecretKeySpec(key, "AES")); return c.doFinal(d, at, 16); }
    private static byte[] le(int... v) { ByteBuffer b = ByteBuffer.allocate(4 * v.length).order(ByteOrder.LITTLE_ENDIAN); for (int x : v) b.putInt(x); return b.array(); }
    private static byte[] salts(int files, int icv) { return files == 0 ? le(icv) : le(files, icv); }

    private byte[] secret(byte[] drv, int files, int icv) throws Exception {   // the key of every signature
        byte[] c = hmac(KEY1, salts(files, icv), files == 0 ? 4 : 8), o = new byte[20]; Cipher k = Cipher.getInstance("AES/CBC/NoPadding");
        k.init(Cipher.ENCRYPT_MODE, new SecretKeySpec(drv, "AES"), new IvParameterSpec(IV0)); k.doFinal(c, 0, 16, o, 0);
        byte[] m = ecb(Cipher.ENCRYPT_MODE, drv, o, 0); for (int i = 0; i < 4; i++) o[16 + i] = (byte) (c[16 + i] ^ m[i]); return o;
    }

    private static final class Entry { int parent, type; long size; String name; }
    private static final class Table { int salt, sectors; byte[] seed; byte[][] sigs; }

    private void decrypt(File root, byte[] licence) throws Exception {
        byte[] db = Files.readAllBytes(new File(root, "sce_pfs/files.db").toPath()), uv = Files.readAllBytes(new File(root, "sce_pfs/unicv.db").toPath());
        ByteBuffer d = ByteBuffer.wrap(db).order(ByteOrder.LITTLE_ENDIAN), u = ByteBuffer.wrap(uv).order(ByteOrder.LITTLE_ENDIAN);
        if (db.length < PAGE || !new String(db, 0, 8, StandardCharsets.US_ASCII).equals("SCENGPFS")) throw damaged("files.db");
        final int salt = d.getInt(28); final byte[] drv = ecb(Cipher.DECRYPT_MODE, WRAP, licence, 0);
        byte[] head = Arrays.copyOf(db, 0x160); Arrays.fill(head, 76, 0x160, (byte) 0);
        if (!Arrays.equals(hmac(secret(drv, salt, 0), head, 0x160), Arrays.copyOfRange(db, 76, 96))) throw new Wrong("A licença dentro do arquivo não é a deste jogo.", "The licence in the file is not this game's.");

        // files.db: a tree of pages; the leaves (no page's parent) name the files
        int pages = db.length / PAGE - 1; boolean[] inner = new boolean[pages]; Map<Integer, Entry> all = new HashMap<>();
        for (int p = 0; p < pages; p++) { int up = d.getInt((p + 1) * PAGE); if (up >= 0 && up < pages) inner[up] = true; }
        for (int p = 0; p < pages; p++) if (!inner[p]) {
            int at = (p + 1) * PAGE, n = d.getInt(at + 8); if (n < 0 || n > 9) throw damaged("files.db");
            for (int i = 0; i < n; i++) {
                int nm = at + 16 + 72 * i, in = at + 16 + 72 * 9 + 16 * i; Entry e = new Entry(); e.parent = d.getInt(nm); int k = 0; while (k < 68 && db[nm + 4 + k] != 0) k++;
                e.name = new String(db, nm + 4, k, StandardCharsets.UTF_8); e.type = d.getShort(in + 4) & 0xffff; e.size = d.getInt(in + 8) & 0xffffffffL; if (d.getInt(in) != -1) all.put(d.getInt(in), e);
            }
        }
        // unicv.db: a table of sector signatures for each file, without its name; its place is its salt
        List<Table> tables = new ArrayList<>();
        for (int at = PAGE; at + PAGE <= uv.length; ) {
            if (u.getLong(at) == 0) { at += PAGE; continue; }
            if (!new String(uv, at, 8, StandardCharsets.US_ASCII).equals("SCEIFTBL") || u.getInt(at + 24) != SECTOR) throw damaged("unicv.db");
            Table t = new Table(); t.sectors = u.getInt(at + 20); t.seed = u.getInt(at + 8) == 2 ? Arrays.copyOfRange(uv, at + 52, at + 72) : null; t.salt = at / PAGE; at += PAGE;
            if (t.sectors < 0 || t.sectors > uv.length / 20) throw damaged("unicv.db"); t.sigs = new byte[t.sectors][];
            for (int i = 0; i < t.sectors; at += PAGE) { int n = u.getInt(at + 8); if (n != Math.min(50, t.sectors - i)) throw damaged("unicv.db"); for (int k = 0; k < n; k++) t.sigs[i++] = Arrays.copyOfRange(uv, at + 16 + 20 * k, at + 36 + 20 * k); }
            if (t.sectors > 0) tables.add(t);
        }
        // each file's table: the one whose first signature its first sector gives
        Map<Integer, List<Table>> bySize = new HashMap<>(); for (Table t : tables) bySize.computeIfAbsent(t.sectors, k -> new ArrayList<>()).add(t);
        Map<Table, byte[]> first = new HashMap<>(); long total = 1, done = 0;
        for (Entry e : all.values()) if ((e.type & 0x8000) == 0) total += e.size;
        byte[] sec = new byte[SECTOR];
        for (Entry e : all.values()) {
            if ((e.type & 0x8000) != 0) continue;
            StringBuilder path = new StringBuilder(e.name); int steps = 0; for (int up = e.parent; up != 0; ) { Entry x = all.get(up); if (x == null || ++steps > 64) throw damaged("files.db"); path.insert(0, x.name + "/"); up = x.parent; }
            File f = target(root, path.toString()); if (e.size == 0) { f.getParentFile().mkdirs(); new FileOutputStream(f).close(); continue; }
            if (!f.isFile()) { done += e.size; continue; }   // (verify() tells when it is one the game needs)
            try (RandomAccessFile r = new RandomAccessFile(f, "rw")) {
                int n = (int) Math.min(SECTOR, r.length()), sectors = (int) ((r.length() + SECTOR - 1) / SECTOR); r.readFully(sec, 0, n); Table t = null;
                for (Table c : bySize.getOrDefault(sectors, new ArrayList<>())) {
                    byte[] k = first.get(c); if (k == null) first.put(c, k = hmac(secret(drv, salt, c.salt), le(0), 4));
                    if (Arrays.equals(hmac(k, sec, n), c.sigs[0])) { t = c; break; }
                }
                if (t == null) throw damaged(path.toString()); bySize.get(sectors).remove(t);
                final boolean plain = (e.type & 0x4000) != 0; final byte[] key = secret(drv, salt, t.salt), tw = Arrays.copyOf(t.seed != null ? hmac(KEY0, t.seed, 20) : hmac(KEY0, salts(salt, t.salt), salt == 0 ? 4 : 8), 16);
                final Cipher c = Cipher.getInstance("AES/CBC/NoPadding"); final SecretKeySpec ks = new SecretKeySpec(drv, "AES"); r.seek(0);
                for (int i = 0; i < sectors; i++) {
                    long at = (long) i * SECTOR; n = (int) Math.min(SECTOR, r.length() - at); r.seek(at); r.readFully(sec, 0, n);
                    if (!Arrays.equals(hmac(hmac(key, le(i), 4), sec, n), t.sigs[i])) throw damaged(path.toString());
                    done += n; progress.at((int) (850 + Math.min(done, total) * 145 / total)); if (plain) continue;
                    byte[] iv = tw.clone(); for (int k = 0; k < 8; k++) iv[k] ^= (byte) (at >>> 8 * k);
                    int whole = n & ~15; byte[] mask = n > whole ? ecb(Cipher.ENCRYPT_MODE, drv, whole > 0 ? sec : iv, whole > 0 ? whole - 16 : 0) : null;
                    if (whole > 0) { c.init(Cipher.DECRYPT_MODE, ks, new IvParameterSpec(iv)); c.doFinal(sec, 0, whole, sec, 0); }
                    for (int k = whole; k < n; k++) sec[k] ^= mask[k - whole];
                    r.seek(at); r.write(sec, 0, n);
                }
                if (r.length() > e.size) r.setLength(e.size);
            }
        }
        for (File f : new File(root, "sce_pfs").listFiles()) f.delete(); new File(root, "sce_pfs").delete();
    }

    private void verify(File root) throws IOException {
        for (Map.Entry<String, Long> w : want.entrySet()) { File f = new File(root, w.getKey()); if (!f.isFile() || f.length() != w.getValue()) throw new Wrong("Este arquivo é de outra versão do jogo, ou está incompleto (" + w.getKey() + ").", "This file is another version of the game, or it is incomplete (" + w.getKey() + ")."); }
    }
}
