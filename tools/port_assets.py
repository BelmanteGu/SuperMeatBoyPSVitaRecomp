"""port_assets.py <smb|spelunky> <repo>: the launcher (private/launcher) and the on-screen buttons (packs/<title>/touch.png), from
the player's own copy: work/arc is its data.arc (unpsarc.py)."""
import os, sys, subprocess, shutil, json
from PIL import Image, ImageDraw, ImageFont, ImageFilter
import numpy as np
GAME, R = sys.argv[1], os.path.abspath(sys.argv[2]); W = R + '/work'; O = R + '/private/launcher'; os.makedirs(O + '/a', exist_ok=True)
sys.path.insert(0, R + '/tools'); import gxt
LEG = os.path.dirname(R) + '/RaymanLegends-PSVitaRecomp'
T = {'smb': 'PCSE00769', 'spelunky': 'PCSE00288'}[GAME]; LIB = os.path.expanduser('~/.local/share/ProjectNativ/Nativ/library/decrypted/') + T + '/app0'
def tex(p): return gxt.decode(open(W + '/arc/' + p, 'rb').read())
def trim(im): return im.crop(im.getchannel('A').point(lambda v: 255 if v > 8 else 0).getbbox())
def ogg(src, name, *a): subprocess.run(['ffmpeg', '-v', 'error', '-y', '-i', src, *a, '-c:a', 'libvorbis', '-q:a', '3', f'{O}/a/{name}.ogg'], check=True)
def ttf(fnt, page, out, *a): subprocess.run([sys.executable, R + '/tools/bmfont_ttf.py', fnt, page, f'{O}/a/{out}.ttf', 'Port ' + out, *a], check=True, stdout=subprocess.DEVNULL)
if GAME == 'smb': ttf(W + '/arc/resources/Fonts/EFIGS.fnt', W + '/arc/resources/Fonts/EFIGS_0.png', 'port')
else:   # the menus' letters, and the journal's
    for f, o in (('fontmain', 'port'), ('fontkid', 'kid')): tex(f'Textures/Vita/{f}_0.gxt').save(f'{W}/tex/{f}_0.png'); ttf(f'{W}/arc/Textures/{f}.fnt', f'{W}/tex/{f}_0.png', o, 'outline')

# ---- the buttons: plain ones
subprocess.run([sys.executable, R + '/tools/touch_plain.py', f'{R}/nativ/packs/{T}/touch.png'] + (['L'] if GAME == 'spelunky' else []), check=True)

# ---- the launcher's pictures and sounds: the game's own menu scene, put together 2800x1080 around its middle (x 1400)
def put(bg, im, x, y, k=1, rot=0, flip=False, bright=1, alpha=1):   # x, y: the top left corner on the 2800x1080 picture; k: the scale
    im = im.convert('RGBA'); im = im.transpose(Image.FLIP_LEFT_RIGHT) if flip else im
    kx, ky = k if isinstance(k, tuple) else (k, k); im = im.resize((round(im.width * kx), round(im.height * ky)), Image.LANCZOS)
    if rot: im = im.rotate(rot, expand=True, resample=Image.BICUBIC)
    if bright != 1 or alpha != 1: v = np.asarray(im, float).copy(); v[..., :3] = np.clip(v[..., :3] * bright, 0, 255); v[..., 3] *= alpha; im = Image.fromarray(v.astype(np.uint8))
    bg.alpha_composite(im, (max(0, round(x)), max(0, round(y))), (max(0, -round(x)), max(0, -round(y))))
if GAME == 'smb':
    t = tex('gamedata_files/pc/Menus/titlescreen.tp'); logo = trim(t.crop((425, 0, 681, 954)).rotate(90, expand=True)); logo.save(O + '/a/logo.png')
    bg = Image.new('RGBA', (2800, 1080), (187, 0, 0, 255)); cur = t.crop((4, 4, 424, 778)); mid = t.crop((686, 4, 822, 778)); dead = t.crop((832, 440, 948, 540))
    for i in range(12):
        for j in range(7): put(bg, dead, 380 + i * 175 + (j % 2) * 60, 170 + j * 128, 1.1, rot=(i * 37 + j * 71) % 50 - 25, alpha=.10)
    for x in (0, 230): put(bg, mid, x, 160, 1.15, alpha=.16); put(bg, mid, 2800 - x - 156, 160, 1.15, flip=True, alpha=.16)
    put(bg, cur, 410, 160, 1.15, alpha=.16); put(bg, cur, 1907, 160, 1.15, flip=True, alpha=.16)
    put(bg, t.crop((688, 786, 924, 1012)), 660, 300, 3.3)                                    # his face: the darker red, the eyes, the grin
    put(bg, t.crop((228, 902, 360, 1016)), 818, 524, 1.45, rot=3); put(bg, t.crop((230, 784, 368, 894)), 1252, 412, 1.45, rot=8)
    put(bg, t.crop((830, 4, 940, 302)).rotate(90, expand=True), 842, 588, 2.05, rot=11)
    d = ImageDraw.Draw(bg); d.polygon([(0, 0), (2800, 0), (2800, 166), (0, 166)], fill=(0, 0, 0)); d.polygon([(0, 1000), (1300, 998), (2800, 1002), (2800, 1080), (0, 1080)], fill=(0, 0, 0))
    d.polygon([(1590, 940), (1628, 940), (1622, 1010), (1590, 1010)], fill=(0, 0, 0)); d.rectangle((2112, 940, 2142, 1010), fill=(0, 0, 0))   # (the board's legs)
    trim(t.crop((948, 4, 1020, 78)).transpose(Image.FLIP_LEFT_RIGHT)).save(O + '/a/arrow.png')
    h = tex('gamedata_files/pc/Menus/howto.tp'); r = h.crop((740, 284, 910, 568)); s = Image.new('RGBA', (340, 284))   # the grey strips over and under a screen
    s.paste(r.transpose(Image.FLIP_LEFT_RIGHT), (0, 0)); s.paste(r, (170, 0)); s.save(O + '/a/strip.png')
    b = tex('gamedata_files/pc/Menus/psButtons_vita.tp'); K = b.width / 200
    for n, q in (('x', (92, 4, 144, 52)), ('o', (4, 90, 58, 146))):
        g = Image.new('RGBA', (96, 96)); disc = trim(b.crop((0, 0, round(86 * K), round(86 * K)))).resize((96, 96), Image.LANCZOS); g.alpha_composite(disc); m = trim(b.crop(tuple(round(v * K) for v in q))).resize((50, 50), Image.LANCZOS); g.alpha_composite(m, (23, 23)); g.save(f'{O}/a/{n}.png')
    A = LIB + '/stream_music_files/audio/'; ogg(A + 'smbtitleloop.wav', 'music')
else:
    v = lambda n: tex(f'Textures/Vita/{n}.gxt'); hud = v('hudelements'); logo = trim(v('spelunkylogo')); logo.save(O + '/a/logo.png')
    bg = Image.new('RGBA', (2800, 1080), (0, 0, 0, 255)); st = v('mainmenu_statuesanddirt'); cv = v('mainmenu_cavesides')
    put(bg, v('mainmenu_doorback'), 990, 100, 1.6, bright=1.3); sand = np.asarray(st.crop((2, 808, 1024, 944)).convert('RGBA'), float).copy(); sand[..., 3] *= np.clip((511 - np.abs(np.arange(1022) - 511)) / 200, 0, 1); put(bg, Image.fromarray(sand.astype(np.uint8)), 540, 900, (1.68, 1.6))
    put(bg, v('mainmenu_arch'), 1400 - 507 * 1.27, -6, 1.27, bright=1.35)
    put(bg, cv.crop((0, 0, 254, 768)), 330, -10, (2.0, 1.5), bright=2.6); put(bg, cv.crop((262, 0, 512, 768)), 1970, -10, (2.0, 1.5), bright=2.6)
    put(bg, st.crop((24, 40, 510, 768)), 578, 92, 1.24, bright=1.25); put(bg, st.crop((512, 40, 1000, 768)), 1618, 92, 1.24, bright=1.25)
    yy, xx = np.mgrid[0:1080, 0:2800]; f = np.asarray(bg, float).copy(); warm = np.clip((yy - 560) / 520, 0, 1)[..., None]; f[..., :3] *= 1 + warm * np.array([.45, .2, -.1])
    f[..., :3] *= np.clip((1060 - np.abs(xx - 1400)) / 260, 0, 1)[..., None]; bg = Image.fromarray(np.clip(f, 0, 255).astype(np.uint8))   # (dark to the sides, as in the game)
    sp = v('mainmenu_menuspear'); trim(sp.crop((0, 12, 506, 52))).save(O + '/a/spear.png'); trim(sp.crop((20, 64, 48, 128))).save(O + '/a/feather.png')
    bk = v('book'); bk.crop((1078, 2, 1996, 512)).save(O + '/a/book.png'); hud.crop((2, 450, 446, 512)).save(O + '/a/ink.png'); trim(hud.crop((322, 130, 386, 192))).save(O + '/a/gem.png')
    trim(hud.crop((196, 2, 254, 62))).save(O + '/a/x.png'); trim(hud.crop((258, 2, 320, 64))).save(O + '/a/o.png'); hud.crop((0, 0, 191, 191)).save(O + '/a/frame.png')
    hud.crop((256, 208, 448, 240)).save(O + '/a/stone.png')
    A = W + '/arc/'; ogg(A + 'Music/menu.ogg', 'music')
    for n, s in (('move', 'menu_ver'), ('ok', 'menu_enter'), ('back', 'menu_ret'), ('check', 'menu_selection')): ogg(f'{A}Sounds2/{s}.wav', n)
bg.convert('RGB').save(O + '/a/bg.jpg', quality=91)
shutil.copy(LIB + '/sce_sys/icon0.png', O + '/a/icon.png'); shutil.copy(LEG + '/private/launcher/a/canal.jpg', O + '/a/canal.jpg')
ic = Image.open(LIB + '/sce_sys/icon0.png').convert('RGBA').resize((512, 512), Image.LANCZOS); ic.save(R + '/private/launcher.png')
shutil.copy(f'{R}/nativ/packs/{T}/launcher/index.html', O + '/index.html'); print(GAME, 'logo', logo.size)
