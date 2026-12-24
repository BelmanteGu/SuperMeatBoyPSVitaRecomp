"""bmfont_ttf.py <font.fnt> <page.png> <out.ttf> <name>: a game's bitmap font (BMFont, text or binary) as a TrueType one, each
glyph traced at half coverage. Made from the player's copy: theirs, never shared."""
import struct, sys, re, unicodedata
import numpy as np
from PIL import Image
from fontTools.fontBuilder import FontBuilder
from fontTools.pens.ttGlyphPen import TTGlyphPen
sys.setrecursionlimit(9999)

def read_fnt(p):
    d = open(p, 'rb').read(); C = {}
    if d[:3] == b'BMF':
        o = 4
        while o < len(d):
            t, n = d[o], struct.unpack_from('<I', d, o + 1)[0]; b = d[o + 5:o + 5 + n]; o += 5 + n
            if t == 2: line, base, sw, sh = struct.unpack_from('<4H', b)
            if t == 4:
                for i in range(0, n, 20):
                    c = struct.unpack_from('<I4H3hBB', b, i)
                    if c[8] == 0 and c[0] < 0x110000: C[c[0]] = c[1:8]
    else:
        for l in d.decode('latin1').splitlines():
            v = {k: int(x) for k, x in re.findall(r'(\w+)=(-?\d+)', l)}
            if l.startswith('common'): line, base, sw, sh = v['lineHeight'], v['base'], v['scaleW'], v['scaleH']
            if l.startswith('char '): C[v['id']] = tuple(v[k] for k in ('x', 'y', 'width', 'height', 'xoffset', 'yoffset', 'xadvance'))
    return line, base, sw, sh, C

def contours(a, lv):
    a = np.pad(a, 1); seg = {}; b = a >= lv
    def e(x0, y0, x1, y1):
        p, q = a[y0, x0], a[y1, x1]; t = (lv - p) / (q - p); return (round(x0 + (x1 - x0) * t - 1, 4), round(y0 + (y1 - y0) * t - 1, 4))
    c = b[:-1, :-1] * 1 + b[:-1, 1:] * 2 + b[1:, 1:] * 4 + b[1:, :-1] * 8
    for y, x in zip(*np.nonzero((c > 0) & (c < 15))):
        T = lambda: e(x, y, x + 1, y); R = lambda: e(x + 1, y, x + 1, y + 1); B = lambda: e(x, y + 1, x + 1, y + 1); L = lambda: e(x, y, x, y + 1)
        for s, t in {1: [(L, T)], 2: [(T, R)], 3: [(L, R)], 4: [(R, B)], 5: [(L, T), (R, B)], 6: [(T, B)], 7: [(L, B)], 8: [(B, L)], 9: [(B, T)],
                     10: [(T, R), (B, L)], 11: [(B, R)], 12: [(R, L)], 13: [(R, T)], 14: [(T, L)]}[c[y, x]]:
            p, q = s(), t()
            if p != q: seg.setdefault(p, []).append(q)
    out = []
    while seg:
        p0 = next(iter(seg)); p = p0; poly = []
        while p in seg:
            poly.append(p); n = seg[p].pop()
            if not seg[p]: del seg[p]
            p = n
            if p == p0: break
        if len(poly) > 3: out.append(poly)
    return out

def simplify(P, eps):
    P = np.array(P)
    def dp(i, j):
        if j <= i + 1: return []
        a, b = P[i], P[j % len(P)]; d = b - a; n = np.hypot(*d); q = P[i + 1:j] - a
        h = np.abs(q[:, 0] * d[1] - q[:, 1] * d[0]) / n if n > 1e-6 else np.hypot(q[:, 0], q[:, 1]); k = int(h.argmax())
        if h[k] < eps: return []
        k += i + 1; return dp(i, k) + [k] + dp(k, j)
    m = int(np.hypot(*(P - P[0]).T).argmax()); return P[[0] + dp(0, m) + [m] + dp(m, len(P))]

def main(fnt, png, out, name, outline=''):   # outline: the letters carry a grey outline of about half white, which must not count
    line, base, sw, sh, C = read_fnt(fnt); im = np.asarray(Image.open(png).convert('RGBA')).astype(float)
    cov = np.where(im[..., 3] >= 200, im[..., :3].max(2), 0)   # white letters; not the thin edge of their dark outline
    if outline: cov = np.clip((cov - 140) * 255 / 115, 0, 255)
    im = Image.fromarray(cov.astype(np.uint8)); em = 960; K = em / line; U = 4
    polys = {}; adv = {}
    for c, (x, y, w, h, xo, yo, xa) in C.items():
        P = []
        if w > 0 and h > 0 and c not in (32, 160):
            g = Image.new('L', (w + 2, h + 2)); g.paste(im.crop((x, y, x + w, y + h)), (1, 1)); a = np.asarray(g.resize(((w + 2) * U, (h + 2) * U), Image.BICUBIC), float)
            for poly in contours(a, 128):
                q = simplify(poly, .5)
                if len(q) >= 3: P.append([(round((xo - 1 + (px + .5) / U) * K), round((base - yo + 1 - (py + .5) / U) * K)) for px, py in q])
        polys[c] = P; adv[c] = max(0, round(xa * K))
    top = lambda P: max(p[1] for q in P for p in q); wide = lambda P: (min(p[0] for q in P for p in q), max(p[0] for q in P for p in q))
    for c in map(ord, 'ãõÃÕñÑâêôÂÊÔçÇáéíóúÁÉÍÓÚàÀ'):   # what the page needs and the font lacks: its letter, and the mark drawn
        if c in polys and polys[c]: continue
        n = unicodedata.normalize('NFD', chr(c)); b = ord(n[0]); m = ord(n[1])
        if not polys.get(b): continue
        P = [list(q) for q in polys[b]]; x0, x1 = wide(P); t = top(P) + 25; s = (x1 - x0) / 2; mx = (x0 + x1) / 2; e = 70
        if m == 0x303: pts = [(-.8, 0), (-.8, .5), (-.4, 1), (.05, .75), (.45, .5), (.6, 1), (.8, 1), (.8, .5), (.45, 0), (0, .25), (-.4, .5), (-.6, 0)]
        elif m == 0x302: pts = [(-.7, 0), (-.2, 1.2), (.2, 1.2), (.7, 0), (.3, 0), (0, .6), (-.3, 0)]
        elif m == 0x301: pts = [(-.3, 0), (.1, 1.2), (.6, 1.2), (.1, 0)]
        elif m == 0x300: pts = [(.3, 0), (-.1, 1.2), (-.6, 1.2), (-.1, 0)][::-1]
        else: pts = None
        if pts: P.append([(round(mx + a * s), round(t + v * e * 1.6)) for a, v in pts])
        else: P.append([(round(mx + a), round(v)) for a, v in ((-30, 0), (30, 0), (50, -90), (-10, -150), (-60, -130), (0, -90))])
        polys[c] = P; adv[c] = adv[b]
    gl = ['.notdef']; cmap = {}; G = {'.notdef': TTGlyphPen(None).glyph()}; M = {'.notdef': (400, 0)}
    for c, P in sorted(polys.items()):
        pen = TTGlyphPen(None)
        for q in P: pen.moveTo(q[0]); [pen.lineTo(p) for p in q[1:]]; pen.closePath()
        n = 'uni%04X' % c; gl.append(n); cmap[c] = n; G[n] = pen.glyph(); M[n] = (adv[c], 0)
    for miss, has in ((0xa0, 32), (0x2019, 39), (0x2018, 39), (0x2013, 45), (0x2014, 45), (0xb7, 45)):
        if miss not in cmap and has in cmap: cmap[miss] = cmap[has]
    if 32 not in cmap: gl.append('space'); cmap[32] = 'space'; G['space'] = TTGlyphPen(None).glyph(); M['space'] = (260, 0)
    fb = FontBuilder(em, isTTF=True); fb.setupGlyphOrder(gl); fb.setupCharacterMap(cmap); fb.setupGlyf(G)
    for n in gl: M[n] = (M[n][0], getattr(fb.font['glyf'][n], 'xMin', 0) or 0)
    A, D = round(base * K), round((line - base) * K)
    fb.setupHorizontalMetrics(M); fb.setupHorizontalHeader(ascent=A, descent=-D); fb.setupNameTable({'familyName': name, 'styleName': 'Regular'})
    fb.setupOS2(sTypoAscender=A, sTypoDescender=-D, usWinAscent=A, usWinDescent=D); fb.setupPost(); fb.save(out); print(len(gl), 'glyphs', ''.join(chr(c) for c in sorted(cmap) if 32 < c < 0x180))
if __name__ == '__main__': main(*sys.argv[1:])
