"""touch_plain.py <touch.png> [L]: plain on-screen buttons (a dark see-through disc, the Vita's symbols in white), 4 x 3 cells in
touch_controls.h's OSB_ART_* order: Cross Square Circle R / pause base knob gear / Triangle L"""
import sys, math
from PIL import Image, ImageDraw, ImageFont
N = 768; C = N // 2; RD = int(C * .82); W = (255, 255, 255, 245)
def disc(fill=(18, 20, 26, 150), ring=(255, 255, 255, 170), r=RD, w=20):
    im = Image.new('RGBA', (N, N)); ImageDraw.Draw(im).ellipse((C - r, C - r, C + r, C + r), fill=fill, outline=ring, width=w); return im
def line(d, P, w, close=False):
    P = P + [P[0]] if close else P
    for a, b in zip(P, P[1:]): d.line((a, b), fill=W, width=w)
    for x, y in P: d.ellipse((x - w / 2, y - w / 2, x + w / 2, y + w / 2), fill=W)
def sym(k):
    im = disc(); d = ImageDraw.Draw(im); s = 118; w = 40
    if k == 'x': line(d, [(C - s, C - s), (C + s, C + s)], w); line(d, [(C - s, C + s), (C + s, C - s)], w)
    elif k == 's': line(d, [(C - s, C - s), (C + s, C - s), (C + s, C + s), (C - s, C + s)], w, True)
    elif k == 'o': d.ellipse((C - 146, C - 146, C + 146, C + 146), outline=W, width=w)
    elif k == 't': line(d, [(C, C - 150), (C + 146, C + 100), (C - 146, C + 100)], w, True)
    elif k == 'pause': [d.rounded_rectangle((C + x - 32, C - 120, C + x + 32, C + 120), 16, fill=W) for x in (-66, 66)]
    elif k == 'gear':
        for i in range(8):
            a = i * math.pi / 4; u, v = math.cos(a), math.sin(a); d.line((C + u * 90, C + v * 90, C + u * 168, C + v * 168), fill=W, width=62)
        d.ellipse((C - 125, C - 125, C + 125, C + 125), fill=W); d.ellipse((C - 54, C - 54, C + 54, C + 54), fill=(18, 20, 26, 255))
    else: d.text((C, C), k, font=ImageFont.truetype('/usr/share/fonts/noto/NotoSans-Black.ttf', 330), fill=W, anchor='mm')
    return im
art = [sym('x'), sym('s'), sym('o'), sym('R'), sym('pause'), disc((18, 20, 26, 120)), disc((235, 238, 245, 215), (255, 255, 255, 255)), sym('gear'), sym('t')] + ([sym('L')] if 'L' in sys.argv else [])
sheet = Image.new('RGBA', (768, 576))
for i, a in enumerate(art): sheet.paste(a.resize((192, 192), Image.LANCZOS), (i % 4 * 192, i // 4 * 192))
sheet.save(sys.argv[1], optimize=True)
