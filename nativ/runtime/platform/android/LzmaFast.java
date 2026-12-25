/* Lzma, in C (lzma_fast.c, libgamefiles.so): several times faster on a phone. ready is false where the library isn't there. */
package org.projectnativ.app;

import java.io.InputStream;

final class LzmaFast extends InputStream {
    static final boolean ready;
    static { boolean r = false; try { System.loadLibrary("gamefiles"); r = true; } catch (UnsatisfiedLinkError | SecurityException ignored) { } ready = r; }
    private static native long open0(int fd, long at, long packed, boolean two, byte[] props, long size);
    private static native int read0(long h, byte[] b, int off, int n);
    private static native void close0(long h);
    private long h;

    LzmaFast(int fd, long at, long packed, boolean two, byte[] props, long size) throws Lzma.Bad { h = open0(fd, at, packed, two, props, size); if (h == 0) throw new Lzma.Bad("LZMA properties"); }
    @Override public int read(byte[] b, int off, int n) throws Lzma.Bad {
        if (off < 0 || n < 0 || n > b.length - off || h == 0) throw new IndexOutOfBoundsException();
        if (n == 0) return 0; int k = read0(h, b, off, n); if (k == -2) throw new Lzma.Bad("the archive is damaged"); return k;
    }
    @Override public int read() throws Lzma.Bad { byte[] o = new byte[1]; return read(o, 0, 1) < 0 ? -1 : o[0] & 0xff; }
    @Override public void close() { if (h != 0) close0(h); h = 0; }
}
