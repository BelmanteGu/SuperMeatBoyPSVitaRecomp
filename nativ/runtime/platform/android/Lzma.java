/* LZMA and LZMA2 as an InputStream: what .7z files hold (GameFiles). The window is the dictionary itself, so a solid block of
 * gigabytes needs its 16 MB or so and no more. Written from the format's public specification (Igor Pavlov, public domain). */
package org.projectnativ.app;

import java.io.EOFException;
import java.io.IOException;
import java.io.InputStream;
import java.util.Arrays;

final class Lzma extends InputStream {
    static final class Bad extends IOException { Bad(String s) { super(s); } }
    private static final int HALF = 1024;
    private final InputStream in;
    private final byte[] ib = new byte[1 << 16];
    private int ip, in_;                      // the input's buffer: next byte, end
    private final byte[] dict;
    private int pos, from, full;              // the window: next byte written, next byte read, bytes in it (up to its size)
    private int range, code;
    private int lc, lp, pb;
    private short[] lit;
    private final short[] isMatch = new short[192], isRep = new short[12], isRepG0 = new short[12], isRepG1 = new short[12], isRepG2 = new short[12],
            isRep0Long = new short[192], slot = new short[256], spec = new short[128], align = new short[16], len = new short[514], rlen = new short[514];
    private int state, r0, r1, r2, r3, pending;
    private long left;                        // bytes still to come (LZMA); < 0: until the end mark
    private final boolean two;                // LZMA2: in chunks
    private int chunk; private boolean raw, end;

    /** one coder of a .7z: props as the archive keeps them; size: the bytes it unpacks to */
    Lzma(InputStream in, boolean two, byte[] props, long size) throws IOException {
        this.in = in; this.two = two; long d;
        if (two) { int b = props[0] & 0xff; if (b > 40) throw new Bad("LZMA2 dictionary"); d = b == 40 ? 0xffffffffL : (2L | b & 1) << (b / 2 + 11); left = Long.MAX_VALUE; }
        else { props(props[0] & 0xff); d = (props[1] & 0xff) | (props[2] & 0xff) << 8 | (props[3] & 0xff) << 16 | (props[4] & 0xffL) << 24; left = size; }
        d = Math.max(4096, Math.min(d, Math.max(size, 4096)));
        if (d > 256 << 20) throw new Bad("a dictionary of " + (d >> 20) + " MB");
        dict = new byte[(int) d];
        if (!two) { fresh(); start(); }
    }

    private void props(int b) throws IOException {
        if (b >= 225) throw new Bad("LZMA properties");
        lc = b % 9; b /= 9; lp = b % 5; pb = b / 5; lit = new short[0x300 << (lc + lp)];
    }

    private void fresh() {
        for (short[] a : new short[][] {lit, isMatch, isRep, isRepG0, isRepG1, isRepG2, isRep0Long, slot, spec, align, len, rlen}) Arrays.fill(a, (short) HALF);
        state = r0 = r1 = r2 = r3 = pending = 0;
    }

    private int next() throws IOException {
        if (ip == in_) { in_ = in.read(ib, 0, ib.length); ip = 0; if (in_ <= 0) { in_ = 0; throw new EOFException("the archive ends early"); } }
        return ib[ip++] & 0xff;
    }

    private void start() throws IOException { range = -1; code = 0; if (next() != 0) throw new Bad("LZMA start"); for (int i = 0; i < 4; i++) code = code << 8 | next(); }

    private int bit(short[] p, int i) throws IOException {
        if ((range & 0xff000000) == 0) { range <<= 8; code = code << 8 | next(); }
        int v = p[i], bound = (range >>> 11) * v;
        if (code + Integer.MIN_VALUE < bound + Integer.MIN_VALUE) { range = bound; p[i] = (short) (v + ((2048 - v) >> 5)); return 0; }
        range -= bound; code -= bound; p[i] = (short) (v - (v >> 5)); return 1;
    }

    private int tree(short[] p, int base, int bits) throws IOException { int m = 1; for (int i = 0; i < bits; i++) m = m << 1 | bit(p, base + m); return m - (1 << bits); }
    private int back(short[] p, int base, int bits) throws IOException { int m = 1, s = 0; for (int i = 0; i < bits; i++) { int b = bit(p, base + m); m = m << 1 | b; s |= b << i; } return s; }

    private int length(short[] p, int ps) throws IOException {   // p: choice, choice2, low[16][8], mid[16][8], high[256]
        if (bit(p, 0) == 0) return tree(p, 2 + ps * 8, 3);
        if (bit(p, 1) == 0) return 8 + tree(p, 130 + ps * 8, 3);
        return 16 + tree(p, 258, 8);
    }

    /* a literal: the bulk of encrypted files, so with everything in locals */
    private int literal(int base, int match) throws IOException {
        final short[] p = lit; int rg = range, cd = code, m = 1;
        if (match >= 0) {
            do {
                int mb = match >> 7 & 1; match <<= 1; int i = base + ((1 + mb) << 8) + m;
                if ((rg & 0xff000000) == 0) { rg <<= 8; cd = cd << 8 | (ip < in_ ? ib[ip++] & 0xff : next()); }
                int v = p[i], bd = (rg >>> 11) * v, b;
                if (cd + Integer.MIN_VALUE < bd + Integer.MIN_VALUE) { rg = bd; p[i] = (short) (v + ((2048 - v) >> 5)); b = 0; } else { rg -= bd; cd -= bd; p[i] = (short) (v - (v >> 5)); b = 1; }
                m = m << 1 | b; if (mb != b) break;
            } while (m < 0x100);
        }
        while (m < 0x100) {
            int i = base + m;
            if ((rg & 0xff000000) == 0) { rg <<= 8; cd = cd << 8 | (ip < in_ ? ib[ip++] & 0xff : next()); }
            int v = p[i], bd = (rg >>> 11) * v;
            if (cd + Integer.MIN_VALUE < bd + Integer.MIN_VALUE) { rg = bd; p[i] = (short) (v + ((2048 - v) >> 5)); m <<= 1; } else { rg -= bd; cd -= bd; p[i] = (short) (v - (v >> 5)); m = m << 1 | 1; }
        }
        range = rg; code = cd; return m & 0xff;
    }

    private void put(int b) { dict[pos++] = (byte) b; if (full < dict.length) full++; }
    private int at(int back) { int i = pos - back - 1; return dict[i < 0 ? i + dict.length : i] & 0xff; }

    /* up to n more bytes into the window, never past its end */
    private void run(int n) throws IOException {
        final int stop = pos + n, pm = (1 << pb) - 1, lm = (1 << lp) - 1;
        while (pos < stop) {
            if (pending > 0) {
                int k = Math.min(pending, stop - pos), s = pos - r0 - 1; if (s < 0) s += dict.length;
                pending -= k; full = Math.min(dict.length, full + k);
                while (k-- > 0) { dict[pos++] = dict[s++]; if (s == dict.length) s = 0; }
                continue;
            }
            final int ps = (int) (count + pos) & pm;
            if (bit(isMatch, (state << 4) + ps) == 0) {
                int prev = full > 0 ? at(0) : 0, base = 0x300 * ((((int) (count + pos) & lm) << lc) + (prev >> (8 - lc)));
                put(literal(base, state >= 7 ? at(r0) : -1));
                state = state < 4 ? 0 : state < 10 ? state - 3 : state - 6; continue;
            }
            int l;
            if (bit(isRep, state) == 0) {
                r3 = r2; r2 = r1; r1 = r0; l = length(len, ps); state = state < 7 ? 7 : 10;
                int s = tree(slot, Math.min(l, 3) << 6, 6);
                if (s < 4) r0 = s;
                else {
                    int d = (s >> 1) - 1; r0 = (2 | s & 1) << d;
                    if (s < 14) r0 += back(spec, r0 - s, d);
                    else { int v = 0; for (int i = d - 4; i > 0; i--) { if ((range & 0xff000000) == 0) { range <<= 8; code = code << 8 | next(); } range >>>= 1; int t = (code - range) >>> 31; code -= range & (t - 1); v = v << 1 | 1 - t; } r0 += v << 4; r0 += back(align, 0, 4); }
                    if (r0 == -1) { if (left >= 0 && !two && left != Long.MAX_VALUE) throw new Bad("LZMA ends early"); end = true; return; }
                }
            } else {
                if (bit(isRepG0, state) == 0) {
                    if (bit(isRep0Long, (state << 4) + ps) == 0) { check(); state = state < 7 ? 9 : 11; put(at(r0)); continue; }
                } else { int d; if (bit(isRepG1, state) == 0) d = r1; else { if (bit(isRepG2, state) == 0) d = r2; else { d = r3; r3 = r2; } r2 = r1; } r1 = r0; r0 = d; }
                l = length(rlen, ps); state = state < 7 ? 8 : 11;
            }
            check(); pending = l + 2;
        }
    }
    private void check() throws IOException { if (r0 < 0 || r0 >= full) throw new Bad("the archive is damaged"); }
    private long count;   // bytes written before the window's current turn (for the position bits)

    private void more() throws IOException {   // the window's next stretch
        if (pos == dict.length) { count += pos; pos = from = 0; }
        int n = Math.min(dict.length - pos, 1 << 16);
        if (!two) { n = (int) Math.min(n, left); if (n == 0) { end = true; return; } int p = pos; run(n); left -= pos - p; return; }
        if (chunk == 0) {
            int c = next(); if (c == 0) { end = true; return; }
            if (c == 1 || c >= 0xe0) { count = -(long) pos; full = 0; } else if (c > 2 && c < 0x80) throw new Bad("LZMA2 chunk");
            if (c < 0x80) { raw = true; chunk = (next() << 8 | next()) + 1; }
            else {
                raw = false; chunk = ((c & 31) << 16 | next() << 8 | next()) + 1; next(); next();
                if (c >= 0xc0) props(next()); if (c >= 0xa0) fresh(); start();
            }
        }
        n = Math.min(n, chunk);
        if (raw) { if (ip == in_) { ib[0] = (byte) next(); ip = 0; } n = Math.min(n, in_ - ip); System.arraycopy(ib, ip, dict, pos, n); ip += n; pos += n; full = Math.min(dict.length, full + n); chunk -= n; }
        else {
            int p = pos; run(n); chunk -= pos - p;
            if (chunk == 0 && (range & 0xff000000) == 0) { range <<= 8; code = code << 8 | next(); }   // (the chunk's last byte, or the next header would start with it)
        }
    }

    @Override public int read(byte[] b, int off, int n) throws IOException {
        if (n == 0) return 0;
        while (from == pos) { if (end) return -1; more(); }
        n = Math.min(n, pos - from); System.arraycopy(dict, from, b, off, n); from += n; return n;
    }
    @Override public int read() throws IOException { byte[] o = new byte[1]; return read(o, 0, 1) < 0 ? -1 : o[0] & 0xff; }
}
