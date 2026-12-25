#!/usr/bin/env python3
"""bc_astc.h against texture2ddecoder's BC and ASTC decoders (pip install texture2ddecoder numpy): every kind of block, the worst and mean error."""
import ctypes, os, subprocess, sys, tempfile, numpy as np, texture2ddecoder as T
here = os.path.dirname(os.path.abspath(__file__)); d = tempfile.mkdtemp(); so = d + '/a.so'
open(d + '/a.c', 'w').write('#include "bc_astc.h"\nvoid go(const uint8_t *i, int k, size_t n, uint8_t *o) { bc_astc(i, k, n, o); }\nint ok(const uint8_t *i, size_t n) { return bc_astc_ok(i, n); }\n')
subprocess.check_call(['cc', '-O2', '-Wall', '-shared', '-fPIC', '-I', here + '/../gfx', d + '/a.c', '-o', so]); L = ctypes.CDLL(so)
r = np.random.default_rng(1); W = 256; N = W * W // 16; bad = 0
def img(b): return np.frombuffer(b, np.uint8).reshape(W, W, 4)[:, :, [2, 1, 0, 3]].astype(int)
def near(c):   # a second colour near the first, as pictures' blocks have
    s = lambda sh, m: np.clip(((c >> sh) & m).astype(int) + r.integers(-3, 4, N), 0, m) << sh
    return (s(11, 31) | s(5, 63) | s(0, 31)).astype(np.uint16)
def ordered(b):   # the same BC3 blocks with the larger colour first: the reference reads the other order as BC1's 3-colour mode, which BC3 hasn't
    b = b.copy(); c = b[:, 8:12].copy().view('<u2'); f = c[:, 0] < c[:, 1]; b[f, 8:10], b[f, 10:12] = b[f, 10:12], b[f, 8:10]; b[f, 12:] ^= 0x55
    b[c[:, 0] == c[:, 1], 12:] = 0; return b
def check(name, kind, blocks, lim):
    global bad
    src = blocks.tobytes(); out = ctypes.create_string_buffer(16 * N); L.go(src, kind, ctypes.c_size_t(N), out)
    want = img((T.decode_bc1 if kind == 1 else T.decode_bc3)(src if kind == 1 else ordered(blocks).tobytes(), W, W)); got = img(T.decode_astc(out.raw, W, W, 4, 4)); e = np.abs(want - got)
    f = e.max() > lim; bad += f
    print(f"{'FAIL' if f else 'ok  '} {name:34s} colour: max {e[:,:,:3].max():3d} mean {e[:,:,:3].mean():.2f}   alpha: max {e[:,:,3].max():3d} mean {e[:,:,3].mean():.2f}   (limit {lim})")
def col(c0, c1, idx): b = np.zeros((N, 8), np.uint8); b[:, 0:2] = c0.astype('<u2').view(np.uint8).reshape(N, 2); b[:, 2:4] = c1.astype('<u2').view(np.uint8).reshape(N, 2); b[:, 4:] = idx; return b
def alp(a0, a1, idx): b = np.zeros((N, 8), np.uint8); b[:, 0] = a0; b[:, 1] = a1; b[:, 2:] = idx; return b
c = r.integers(0, 65536, N).astype(np.uint16); d2 = r.integers(0, 65536, N).astype(np.uint16); i4 = r.integers(0, 256, (N, 4)); i6 = r.integers(0, 256, (N, 6))
hi, lo = np.maximum(c, d2), np.minimum(c, d2); hi = np.where(hi == lo, lo | 1, hi).astype(np.uint16); lo = np.where(hi == lo, 0, lo).astype(np.uint16); no3 = i4 & ~((i4 >> 1) & 0x55)
check('BC1, 4 colours', 1, col(hi, lo, i4), 4); check('BC1, 3 colours', 1, col(lo, hi, no3), 3); check('BC1, one colour', 1, col(c, c, i4 * 0), 1)
assert not L.ok(col(lo, hi, i4).tobytes(), ctypes.c_size_t(N)) and L.ok(col(lo, hi, no3).tobytes(), ctypes.c_size_t(N)) and L.ok(col(hi, lo, i4).tobytes(), ctypes.c_size_t(N))
a, b = r.integers(0, 256, N), r.integers(0, 256, N); H, Lw = np.maximum(a, b), np.minimum(a, b)
for nm, A, lim in (('opaque', alp(255, 255, 0), 4), ('one alpha', alp(a, a, 0), 4), ('0 and 255 (index 6 of 255, 255)', alp(255, 255, 0xb6), 6)): check('BC3, ' + nm, 3, np.hstack([A, col(c, d2, i4)]), lim)
check('BC3, one colour, 8 alphas', 3, np.hstack([alp(H, Lw, i6), col(c, c, i4 * 0)]), 20); check('BC3, one colour, 6 alphas, 0, 255', 3, np.hstack([alp(Lw, H, i6), col(c, d2, i4 * 0)]), 20)
check('BC3, both vary (alpha in 4 steps)', 3, np.hstack([alp(H, Lw, i6), col(c, near(c), i4)]), 41); check('BC3, both vary, 6 alphas, 0, 255', 3, np.hstack([alp(Lw, H, i6), col(c, d2, i4)]), 46)
sys.exit(int(bad != 0))
