#!/usr/bin/env python3
"""
Builds the GlitchSword resource pack (animated glitching textures, 3D altars, Windows 98 error screens).
Run:  python3 make_sword_pack.py <output_dir>      Needs: Pillow
"""
import json, math, os, random, shutil, sys, zipfile
from PIL import Image, ImageDraw, ImageFont

OUT = sys.argv[1] if len(sys.argv) > 1 else "pack"
NS = "glitchsword"
ROOT = os.path.join(OUT, "assets", NS)
TEX = os.path.join(ROOT, "textures", "item")
MSC = os.path.join(ROOT, "textures", "misc")
MOD = os.path.join(ROOT, "models", "item")
ITM = os.path.join(ROOT, "items")
for d in (TEX, MSC, MOD, ITM):
    os.makedirs(d, exist_ok=True)

def hexc(h, a=255):
    h = h.lstrip("#")
    return (int(h[0:2], 16), int(h[2:4], 16), int(h[4:6], 16), a)


def shade(c, f):
    return (max(0, min(255, int(c[0] * f))), max(0, min(255, int(c[1] * f))),
            max(0, min(255, int(c[2] * f))), c[3])


def write_json(path, obj):
    os.makedirs(os.path.dirname(path), exist_ok=True)
    with open(path, "w") as f:
        json.dump(obj, f, indent=2)


def save_strip(name, frames, times, folder=TEX):
    """Stack frames vertically into an animated texture + .mcmeta."""
    w, h = frames[0].size
    strip = Image.new("RGBA", (w, h * len(frames)), (0, 0, 0, 0))
    for i, fr in enumerate(frames):
        strip.paste(fr, (0, i * h))
    strip.save(os.path.join(folder, name + ".png"))
    anim = {"animation": {"interpolate": False, "width": w, "height": h,
                          "frames": [{"index": i, "time": t} for i, t in enumerate(times)]}}
    write_json(os.path.join(folder, name + ".png.mcmeta"), anim)


GLITCH_COLORS = [(255, 20, 20, 255), (0, 0, 0, 255), (255, 255, 255, 255),
                 (255, 120, 40, 255), (140, 0, 0, 255)]


def glitch(img, rnd, power, split=True, scan=True, missing=False):
    """Apply a glitch pass to an RGBA image. power in 0..1"""
    w, h = img.size
    px = img.load()
    out = img.copy()

    # horizontal band displacement
    bands = int(1 + power * 6)
    for _ in range(bands):
        y0 = rnd.randrange(0, h)
        bh = rnd.randint(1, max(1, int(h * 0.18 * (0.4 + power))))
        dx = rnd.randint(-int(w * 0.3 * power) - 1, int(w * 0.3 * power) + 1)
        band = img.crop((0, y0, w, min(h, y0 + bh)))
        out.paste((0, 0, 0, 0), (0, y0, w, min(h, y0 + bh)))
        out.paste(band, (dx, y0), band)
        if dx > 0:
            out.paste(band, (dx - w, y0), band)
        else:
            out.paste(band, (dx + w, y0), band)

    # rgb channel split
    if split and power > 0.25:
        r, g, b, a = out.split()
        s = max(1, int(w * 0.04 * power))
        r = Image.merge("L", (r,)).transform(r.size, Image.AFFINE, (1, 0, s, 0, 1, 0))
        b = Image.merge("L", (b,)).transform(b.size, Image.AFFINE, (1, 0, -s, 0, 1, 0))
        a2 = Image.eval(a, lambda v: v)
        out = Image.merge("RGBA", (r, g, b, a2))

    # noisy pixels
    op = out.load()
    for _ in range(int(w * h * 0.03 * power)):
        x, y = rnd.randrange(w), rnd.randrange(h)
        if op[x, y][3] > 0:
            op[x, y] = rnd.choice(GLITCH_COLORS)

    # solid corrupted blocks
    for _ in range(int(power * 3)):
        bw, bh = rnd.randint(2, max(3, w // 6)), rnd.randint(1, max(2, h // 8))
        x0, y0 = rnd.randrange(w), rnd.randrange(h)
        col = rnd.choice(GLITCH_COLORS)
        for x in range(x0, min(w, x0 + bw)):
            for y in range(y0, min(h, y0 + bh)):
                if op[x, y][3] > 0:
                    op[x, y] = col

    # 'missing texture' magenta/black checker
    if missing and power > 0.3:
        cs = max(2, w // 16)
        x0, y0 = rnd.randrange(w - cs * 2), rnd.randrange(h - cs * 2)
        for i in range(2):
            for j in range(2):
                col = (255, 0, 255, 255) if (i + j) % 2 == 0 else (0, 0, 0, 255)
                for x in range(x0 + i * cs, x0 + (i + 1) * cs):
                    for y in range(y0 + j * cs, y0 + (j + 1) * cs):
                        if op[x, y][3] > 0:
                            op[x, y] = col

    # scanlines
    if scan and power > 0.5:
        for y in range(0, h, 2):
            for x in range(w):
                p = op[x, y]
                if p[3] > 0:
                    op[x, y] = shade(p, 0.7)
    return out


def anim_schedule(rnd, n):
    """Per frame (power, time): mostly calm with sudden glitch bursts."""
    seq = []
    for i in range(n):
        if i % 5 == 0:
            seq.append((0.0, rnd.randint(6, 14)))
        else:
            seq.append((rnd.uniform(0.35, 1.0), rnd.randint(1, 3)))
    return seq


# --------------------------------------------------------------------------
# Glitch Sword sprites (32x32, blade pointing up-right like a vanilla sword)
# --------------------------------------------------------------------------
def sword_base(pal, deleted=False, seed=0):
    rnd = random.Random(seed)
    S = 32
    im = Image.new("RGBA", (S, S), (0, 0, 0, 0))
    d = ImageDraw.Draw(im)
    dark, mid, light, accent, glow = pal
    # blade: a wide diagonal strip from the guard (9,23) to the tip (29,3)
    ax, ay, bx, by = 9, 23, 29, 3
    dx, dy = bx - ax, by - ay
    L = math.hypot(dx, dy)
    ux, uy = dx / L, dy / L
    nx, ny = -uy, ux
    def pt(t, w):
        return (ax + ux * L * t + nx * w, ay + uy * L * t + ny * w)
    # outline, body, bright edge, centre fuller
    d.polygon([pt(0, -3.4), pt(0.9, -3.0), pt(1.08, 0), pt(0.9, 3.0), pt(0, 3.4)], fill=shade(dark, 0.7))
    d.polygon([pt(0.02, -2.6), pt(0.88, -2.2), pt(1.03, 0), pt(0.88, 2.2), pt(0.02, 2.6)], fill=mid)
    d.polygon([pt(0.02, 0.2), pt(0.88, 0.2), pt(1.03, 0), pt(0.88, 2.2), pt(0.02, 2.6)], fill=light)
    d.line([pt(0.05, 0), pt(0.95, 0)], fill=glow, width=1)
    # jagged "corrupted code" teeth on the lower edge
    for k in range(1, 8):
        t = k / 8.0
        x, y = pt(t, 3.6)
        d.rectangle([x - 1, y - 1, x + 1, y + 1], fill=shade(dark, 0.7) if k % 2 else accent)
    # cross guard
    g1, g2 = pt(-0.03, -6.0), pt(-0.03, 6.0)
    d.line([g1, g2], fill=shade(dark, 0.7), width=4)
    d.line([g1, g2], fill=accent, width=2)
    # grip + pommel
    gx, gy = ax - ux * 2.5, ay - uy * 2.5
    px, py = 3.5, 28.5
    d.line([(gx, gy), (px, py)], fill=shade(dark, 0.6), width=4)
    d.line([(gx, gy), (px, py)], fill=mid, width=2)
    for t in (0.25, 0.5, 0.75):
        x, y = gx + (px - gx) * t, gy + (py - gy) * t
        d.rectangle([x - 2, y - 2, x + 2, y + 2], outline=accent)
    d.ellipse([0, 26, 6, 32], fill=accent, outline=dark)
    d.point((2, 28), fill=glow)
    if deleted:
        # parts of the blade have been deleted: missing chunks, strike-through lines, pixel dust
        px_ = im.load()
        for _ in range(7):
            t = rnd.uniform(0.08, 0.98)
            cx, cy = pt(t, rnd.uniform(-2.5, 2.5))
            bw, bh = rnd.randint(2, 5), rnd.randint(2, 4)
            for x in range(int(cx), int(cx) + bw):
                for y in range(int(cy), int(cy) + bh):
                    if 0 <= x < S and 0 <= y < S:
                        px_[x, y] = (0, 0, 0, 0)
        d = ImageDraw.Draw(im)
        for _ in range(9):
            t = rnd.uniform(0.05, 1.1)
            x, y = pt(t, rnd.uniform(-6, 6))
            if 0 <= x < S - 1 and 0 <= y < S - 1 and px_[int(x), int(y)][3] == 0:
                d.rectangle([x, y, x + 1, y + 1], fill=rnd.choice([accent, glow, (255, 255, 255, 255)]))
    return im


def sword_corrupted(seed=0):
    """Mode 1 (Corrupted) sprite: shaded blade with a white-hot core, serrated + bitten edges, broken guard."""
    rnd = random.Random(seed)
    S = 32
    im = Image.new("RGBA", (S, S), (0, 0, 0, 0))
    px = im.load()
    ax, ay, bx, by = 10.0, 22.0, 30.0, 2.0
    dx, dy = bx - ax, by - ay
    L = math.hypot(dx, dy)
    ux, uy = dx / L, dy / L
    nx, ny = -uy, ux                      # w < 0 is the upper-left edge, w > 0 the lower-right edge
    OUT = hexc("1c0005")
    EDGE_HI = hexc("ffb08a")
    HOT = hexc("ffffff")
    CORE = hexc("ffd9a8")
    R1 = hexc("ff3b3b")
    R2 = hexc("d4101f")
    R3 = hexc("96081a")
    R4 = hexc("5e0412")
    ORG = hexc("ff9a3b")

    def hw(t):
        if t < 0 or t > 1.0:
            return -1
        if t < 0.80:
            return 3.7
        k = (t - 0.80) / 0.20
        return 3.7 * (1 - k ** 1.3)

    bites = [(0.50, 1), (0.66, -1)]        # chunks of the blade that have been bitten out
    for y in range(S):
        for x in range(S):
            rx, ry = x + 0.5 - ax, y + 0.5 - ay
            t = (rx * ux + ry * uy) / L
            w = rx * nx + ry * ny
            h = hw(t)
            if h < 0:
                continue
            # serrated lower edge: little teeth made of code blocks
            tooth = 0.22 < t < 0.70 and int(t * L) % 5 in (0, 1) and h < abs(w) <= h + 1.3 and w > 0
            if abs(w) > h and not tooth:
                continue
            # bite marks on the edges
            bitten = False
            for bt, side in bites:
                if abs(t - bt) < 0.02 and (w * side) > h - 1.4:
                    bitten = True
            if bitten:
                continue
            if tooth:
                px[x, y] = R4 if int(t * L) % 8 < 4 else ORG
                continue
            e = h - abs(w)                      # distance from the edge, 0 at the edge
            if e < 1.0:
                col = OUT
            elif w < 0 and e < 2.0:
                col = EDGE_HI
            elif abs(w) < 0.8:
                col = HOT if int(t * L) % 6 != 3 else CORE
            elif abs(w) < 1.7:
                col = R1 if w < 0 else R2
            elif w < 0:
                col = R2
            else:
                col = R3 if e > 2.0 else R4
            # data lines on the dark half
            if w > 1.9 and e > 1.8 and 0.12 < t < 0.7 and int(t * L) % 7 == 1:
                col = R2
            px[x, y] = col
    # glitched rows: shift a couple of horizontal strips of the blade
    for row, sh in ():
        line = [px[x, row] for x in range(S)]
        for x in range(S):
            px[x, row] = (0, 0, 0, 0)
        for x in range(S):
            nxp = x + sh
            if 0 <= nxp < S and line[x][3]:
                px[nxp, row] = line[x]
    d = ImageDraw.Draw(im)
    # broken cross guard: stepped wings with an orange trim and a black gem
    def gp(t, w):
        return (ax + ux * L * t + nx * w, ay + uy * L * t + ny * w)
    for w_ in range(-8, 9):
        c = gp(-0.015, w_)
        thick = 2 if abs(w_) > 5 else 3
        for k in range(thick):
            cx_, cy_ = int(c[0] - ux * k), int(c[1] - uy * k)
            if 0 <= cx_ < S and 0 <= cy_ < S:
                px[cx_, cy_] = OUT if (k == thick - 1 or abs(w_) == 8) else (ORG if k == 0 else R2)
    c = gp(-0.03, 0)
    for ox in (-1, 0, 1):
        for oy in (-1, 0, 1):
            xx, yy = int(c[0]) + ox, int(c[1]) + oy
            if 0 <= xx < S and 0 <= yy < S:
                px[xx, yy] = hexc("050005") if (ox, oy) != (0, 0) else R1
    # grip with red wrap and a glowing pommel
    gx, gy = ax - ux * 2.5, ay - uy * 2.5
    ex, ey = 4.0, 28.0
    for i in range(0, 15):
        t = i / 14.0
        x, y = int(gx + (ex - gx) * t), int(gy + (ey - gy) * t)
        for ox, oy in ((0, 0), (1, 0), (0, 1)):
            xx, yy = x + ox, y + oy
            if 0 <= xx < S and 0 <= yy < S:
                px[xx, yy] = OUT if (ox, oy) == (1, 1) else (R3 if i % 3 else R1)
    d.ellipse([0, 26, 6, 31], fill=R2, outline=OUT)
    px[2, 28] = HOT
    px[3, 28] = R1
    px[2, 29] = R1
    # loose pixels flying off the blade
    for (x, y, col) in ((27, 9, HOT), (30, 8, ORG), (16, 11, R1), (21, 21, ORG)):
        if px[x, y][3] == 0:
            px[x, y] = col
    return im


def make_sword(name, pal, seed, deleted):
    rnd = random.Random(seed)
    base = sword_base(pal, deleted, seed) if deleted else sword_corrupted(seed)
    frames, times = [], []
    for power, t in anim_schedule(rnd, 24):
        frames.append(glitch(base, rnd, power, missing=deleted) if power > 0 else base.copy())
        times.append(t)
    save_strip(name, frames, times)


make_sword("glitch_sword",
           (hexc("1a0000"), hexc("a00814"), hexc("ff4a4a"), hexc("ff1f1f"), hexc("ffd0a0")), 21, False)
make_sword("glitch_sword_deleted",
           (hexc("2a1a1a"), hexc("b8a0a0"), hexc("ffffff"), hexc("ff2030"), hexc("ff2030")), 22, True)

# --------------------------------------------------------------------------
# Glitched Fragments: torn pages of corrupted files (8 different tears / colours)
# --------------------------------------------------------------------------
FRAG_COLORS = ["FF3B3B", "FF7A3B", "FF3B8A", "D0103C", "FFA0A0", "8A1010", "FFD13B", "FFFFFF"]


def fragment_base(n, col):
    S = 32
    im = Image.new("RGBA", (S, S), (0, 0, 0, 0))
    d = ImageDraw.Draw(im)
    rnd = random.Random(300 + n)
    c = hexc(col)
    x0, x1, y0 = 7 + (n % 3), 24 - (n % 2), 4 + (n % 3)
    # torn bottom edge
    bottom = []
    x = x0
    while x <= x1:
        bottom.append((x, 27 - rnd.randint(0, 6)))
        x += rnd.randint(2, 4)
    bottom.append((x1, 27 - rnd.randint(0, 6)))
    corner = 6
    pts = [(x0, y0), (x1 - corner, y0), (x1, y0 + corner), (x1, bottom[-1][1])] + list(reversed(bottom)) + [(x0, bottom[0][1])]
    d.polygon(pts, fill=shade(c, 0.5), outline=hexc("120000"))
    inner = [(x + (1 if x < 16 else -1), y + (1 if y < 16 else 0)) for x, y in pts]
    d.polygon(inner, fill=shade(c, 0.9))
    # dog-ear
    d.polygon([(x1 - corner, y0), (x1 - corner, y0 + corner), (x1, y0 + corner)], fill=shade(c, 1.25), outline=hexc("120000"))
    # lines of corrupted text
    ytxt = y0 + 4
    for i in range(3 + n % 3):
        w = rnd.randint(6, x1 - x0 - 4)
        if ytxt + 1 < min(b[1] for b in bottom) - 1:
            d.rectangle([x0 + 3, ytxt, x0 + 3 + w, ytxt + 1], fill=hexc("120000") if i % 2 else shade(c, 0.4))
        ytxt += 3
    # a big X on the page
    cx, cy = (x0 + x1) // 2, 17
    d.line([(cx - 3, cy - 3), (cx + 3, cy + 3)], fill=hexc("ffffff"), width=1)
    d.line([(cx - 3, cy + 3), (cx + 3, cy - 3)], fill=hexc("ffffff"), width=1)
    # tally marks so each fragment is readable
    for i in range(n if n < 5 else 5):
        d.line([(4 + i * 2, 29), (4 + i * 2, 31)], fill=(255, 255, 255, 220))
    if n > 5:
        d.rectangle([20, 29, 20 + (n - 5) * 2, 31], fill=(255, 255, 255, 220))
    return im


for n in range(1, 9):
    rnd = random.Random(600 + n)
    base = fragment_base(n, FRAG_COLORS[n - 1])
    frames, times = [], []
    for power, t in anim_schedule(rnd, 20):
        frames.append(glitch(base, rnd, power, missing=(n % 2 == 1)) if power > 0 else base.copy())
        times.append(t)
    save_strip("fragment_%d" % n, frames, times)

# --------------------------------------------------------------------------
# Altar texture atlas, 32x32: casing | screen / hazard trim | lamp   (animated)
# --------------------------------------------------------------------------
def altar_atlas(col, n, seed):
    rnd = random.Random(seed)
    S = 32
    c = hexc(col)
    im = Image.new("RGBA", (S, S), hexc("100505"))
    d = ImageDraw.Draw(im)
    # TL: casing - dark metal, panel seams, vents, rivets
    d.rectangle([0, 0, 15, 15], fill=hexc("1c0a0a"))
    for y in (3, 7, 11):
        d.line([(2, y), (13, y)], fill=hexc("0a0303"))
        d.line([(2, y + 1), (13, y + 1)], fill=shade(c, 0.28))
    d.rectangle([0, 0, 15, 15], outline=shade(c, 0.45))
    for rx, ry in ((1, 1), (14, 1), (1, 14), (14, 14)):
        d.point((rx, ry), fill=shade(c, 0.9))
    # TR: screen - a tiny Windows 98 error dialog on a dark red desktop
    d.rectangle([16, 0, 31, 15], fill=hexc("5a0000"))
    d.rectangle([18, 2, 29, 13], fill=hexc("c0c0c0"), outline=hexc("000000"))
    d.rectangle([19, 3, 28, 5], fill=shade(c, 0.9))
    d.point((27, 4), fill=hexc("ffffff"))
    d.ellipse([20, 7, 23, 10], fill=hexc("c00000"))
    d.line([(21, 8), (22, 9)], fill=hexc("ffffff"))
    d.line([(21, 9), (22, 8)], fill=hexc("ffffff"))
    d.line([(24, 8), (27, 8)], fill=hexc("000000"))
    d.line([(24, 10), (26, 10)], fill=hexc("000000"))
    for y in range(0, 16, 2):
        d.line([(16, y), (31, y)], fill=(0, 0, 0, 70))
    d.rectangle([16, 0, 31, 15], outline=shade(c, 0.8))
    # BL: hazard stripes
    for i in range(0, 32, 4):
        d.polygon([(i, 31), (i + 2, 31), (i + 10, 16), (i + 8, 16)], fill=c if (i // 4) % 2 == 0 else hexc("050000"))
    d.rectangle([0, 16, 15, 31], outline=hexc("050000"))
    d.rectangle([16, 16, 31, 31], fill=hexc("050000"))
    # BR: lamp - bright, hot centre
    d.rectangle([16, 16, 31, 31], fill=shade(c, 1.0))
    d.rectangle([18, 18, 29, 29], fill=shade(c, 1.25))
    d.rectangle([21, 21, 26, 26], fill=hexc("ffffff"))
    d.rectangle([16, 16, 31, 31], outline=shade(c, 0.5))
    return im


ALTAR_COLORS = FRAG_COLORS + ["FF2020"]
for i, col in enumerate(ALTAR_COLORS):
    name = "altar_%d" % (i + 1) if i < 8 else "altar_forge"
    rnd = random.Random(900 + i)
    base = altar_atlas(col, i + 1, 700 + i)
    frames, times = [], []
    for power, t in anim_schedule(rnd, 16):
        fr = glitch(base, rnd, power * 0.6, scan=False, split=False) if power > 0 else base.copy()
        frames.append(fr)
        times.append(t)
    save_strip(name, frames, times)

# --------------------------------------------------------------------------
# Windows 98 style error screen for the sky (128x72 frames, four stages)
# --------------------------------------------------------------------------
W, H = 128, 72
try:
    FONT = ImageFont.load_default(size=7)
    FONT_B = ImageFont.load_default(size=8)
except TypeError:
    FONT = ImageFont.load_default()
    FONT_B = FONT
GRAY = (192, 192, 192, 255)
RED_BG = (170, 8, 8, 255)


def bevel(d, box, raised=True):
    x0, y0, x1, y1 = box
    hi, lo = ((255, 255, 255, 255), (64, 64, 64, 255)) if raised else ((64, 64, 64, 255), (255, 255, 255, 255))
    d.rectangle(box, fill=GRAY)
    d.line([(x0, y0), (x1, y0)], fill=hi)
    d.line([(x0, y0), (x0, y1)], fill=hi)
    d.line([(x0, y1), (x1, y1)], fill=lo)
    d.line([(x1, y0), (x1, y1)], fill=lo)


def win98(rnd, corrupt=0.0, blink=True):
    im = Image.new("RGBA", (W, H), RED_BG)
    d = ImageDraw.Draw(im)
    bevel(d, (6, 6, 121, 58))
    for x in range(8, 120):            # title bar gradient: dark red -> bright red
        t = (x - 8) / 112.0
        d.line([(x, 8), (x, 14)], fill=(int(110 + 145 * t), int(10 + 20 * t), int(10 + 20 * t), 255))
    d.text((10, 7), "Red Screen", fill=(255, 255, 255, 255), font=FONT_B)
    bevel(d, (110, 8, 118, 14))
    d.text((112, 7), "x", fill=(0, 0, 0, 255), font=FONT)
    # icon
    d.ellipse([11, 22, 23, 34], fill=(200, 0, 0, 255), outline=(0, 0, 0, 255))
    d.line([(14, 25), (20, 31)], fill=(255, 255, 255, 255), width=1)
    d.line([(14, 31), (20, 25)], fill=(255, 255, 255, 255), width=1)
    lines = ["A fatal exception 0E", "has occurred at", "0028:C0034B03 in VXD", "VMM(01). Terminating."]
    y = 18
    for ln in lines:
        txt = ln
        if corrupt > 0:
            txt = "".join(c if rnd.random() > corrupt * 0.6 else rnd.choice("#@%&01?/\\|") for c in ln)
        d.text((29, y), txt, fill=(0, 0, 0, 255), font=FONT)
        y += 7
    bevel(d, (50, 47, 78, 55))
    d.text((59, 46), "OK", fill=(0, 0, 0, 255), font=FONT)
    d.text((6, 63), "Press any key to continue" + ("_" if blink else " "), fill=(255, 255, 255, 255), font=FONT)
    return im


def stage_frames(stage, count, seed):
    rnd = random.Random(seed)
    frames, times = [], []
    for i in range(count):
        if stage == 1:
            fr = win98(rnd, blink=(i % 2 == 0))
            if i % 5 == 4:
                fr = glitch(fr, rnd, 0.25, split=False, scan=False)
            t = 5
        elif stage == 2:
            fr = win98(rnd, 0.25)
            fr = glitch(fr, rnd, rnd.uniform(0.3, 0.7))
            if rnd.random() < 0.15:
                fr = Image.new("RGBA", (W, H), (0, 0, 0, 255))
            t = rnd.randint(1, 3)
        elif stage == 3:
            fr = win98(rnd, 0.7)
            fr = glitch(fr, rnd, rnd.uniform(0.8, 1.0), missing=True)
            fr = glitch(fr, rnd, 0.6)
            t = rnd.randint(1, 2)
        else:
            fr = win98(rnd, 1.0)
            fr = glitch(fr, rnd, 1.0, missing=True)
            d = ImageDraw.Draw(fr)
            for _ in range(6):
                x, y = rnd.randrange(W), rnd.randrange(H)
                pts = [(x, y)]
                for _ in range(8):
                    x += rnd.randint(-14, 14)
                    y += rnd.randint(-10, 10)
                    pts.append((x, y))
                d.line(pts, fill=(0, 0, 0, 0), width=2)
            for _ in range(int(i * 2 + 2)):
                x, y = rnd.randrange(W - 12), rnd.randrange(H - 8)
                d.rectangle([x, y, x + rnd.randint(4, 16), y + rnd.randint(3, 10)], fill=(0, 0, 0, 0))
            t = 2
        frames.append(fr)
        times.append(t)
    return frames, times


for s in range(1, 5):
    fr, tm = stage_frames(s, 16, 5000 + s)
    save_strip("red_screen_%d" % s, fr, tm)

# --------------------------------------------------------------------------
# Full-screen overlays (1920x1080): classic Windows 98 text screen in red
# --------------------------------------------------------------------------
OW, OH = 1920, 1080
MONO = "/usr/share/fonts/truetype/dejavu/DejaVuSansMono.ttf"
MONO_B = "/usr/share/fonts/truetype/dejavu/DejaVuSansMono-Bold.ttf"


def rsod(pct):
    im = Image.new("RGB", (OW, OH), (178, 0, 0))
    d = ImageDraw.Draw(im)
    fb, f = ImageFont.truetype(MONO_B, 54), ImageFont.truetype(MONO, 40)
    title = " Windows "
    tw = d.textlength(title, font=fb)
    d.rectangle([(OW - tw) / 2, 150, (OW + tw) / 2, 215], fill=(255, 255, 255))
    d.text(((OW - tw) / 2, 150), title, font=fb, fill=(178, 0, 0))
    lines = ["A fatal exception 0E has occurred at 0028:C0034B03 in VXD VMM(01) +",
             "000A1F3C. The current application will be terminated.", "",
             "*  Press any key to terminate the current application.",
             "*  Press CTRL+ALT+DEL again to restart your world. You will",
             "   lose any unsaved reality in all applications.", "",
             "Collecting error data... %d%% complete" % pct, "",
             "Stop code: RED_SCREEN_OF_DEATH"]
    y = 300
    for ln in lines:
        d.text((190, y), ln, font=f, fill=(255, 255, 255))
        y += 58
    d.text((190, y + 30), "Press any key to continue _", font=f, fill=(255, 255, 255))
    return im


def rglitch(im, seed):
    r = random.Random(seed)
    out = im.copy()
    for _ in range(14):
        y = r.randrange(0, OH - 60); h = r.randrange(8, 90); dx = r.randrange(-220, 220)
        out.paste(im.crop((0, y, OW, y + h)), (dx, y))
    ch = list(out.split())
    ch[1] = ch[1].transform(out.size, Image.AFFINE, (1, 0, 14, 0, 1, 0))
    ch[2] = ch[2].transform(out.size, Image.AFFINE, (1, 0, -14, 0, 1, 0))
    out = Image.merge("RGB", ch)
    dd = ImageDraw.Draw(out)
    for _ in range(6):
        y = r.randrange(0, OH)
        dd.rectangle([0, y, OW, y + r.randrange(2, 8)], fill=r.choice([(0, 0, 0), (255, 255, 255), (255, 40, 40)]))
    return out


for i, pct in enumerate([0, 25, 50, 75, 100]):
    rsod(pct).save(os.path.join(MSC, "rsod_%d.png" % i), optimize=True)
rglitch(rsod(100), 1).save(os.path.join(MSC, "rsod_g1.png"), optimize=True)
rglitch(rsod(50), 2).save(os.path.join(MSC, "rsod_g2.png"), optimize=True)
bars = Image.new("RGBA", (OW, OH), (0, 0, 0, 0))
bd = ImageDraw.Draw(bars)
bh = int(OH * 0.12)
bd.rectangle([0, 0, OW, bh], fill=(0, 0, 0, 255))
bd.rectangle([0, OH - bh, OW, OH], fill=(0, 0, 0, 255))
bars.save(os.path.join(MSC, "cine_bars.png"), optimize=True)

# --------------------------------------------------------------------------
# Models + item definitions
# --------------------------------------------------------------------------
def model_item(name, parent, tex):
    write_json(os.path.join(MOD, name + ".json"),
               {"parent": parent, "textures": {"layer0": "%s:item/%s" % (NS, tex)}})


def item_def(name):
    write_json(os.path.join(ITM, name + ".json"),
               {"model": {"type": "minecraft:model", "model": "%s:item/%s" % (NS, name)}})


for nm in ("glitch_sword", "glitch_sword_deleted"):
    model_item(nm, "minecraft:item/handheld", nm)
    item_def(nm)
for n in range(1, 9):
    nm = "fragment_%d" % n
    model_item(nm, "minecraft:item/generated", nm)
    item_def(nm)

CASING, SCREEN, TRIM, LAMP = [0, 0, 8, 8], [8, 0, 16, 8], [0, 8, 8, 16], [8, 8, 16, 16]


def cube(f, t, faces):
    return {"from": f, "to": t, "faces": {k: {"uv": list(v), "texture": "#0"} for k, v in faces.items()}}


def all_faces(uv):
    return {k: uv for k in ("north", "south", "east", "west", "up", "down")}


def terminal(n, forge=False):
    """A broken CRT terminal obelisk with a glowing error screen on all four sides and n lamps on top."""
    els = [cube([1, 0, 1], [15, 2, 15], all_faces(TRIM)),
           cube([3, 2, 3], [13, 4, 13], all_faces(CASING)),
           cube([6, 4, 6], [10, 8, 10], all_faces(CASING))]
    monitor = {"north": SCREEN, "south": SCREEN, "east": SCREEN, "west": SCREEN, "up": CASING, "down": CASING}
    els.append(cube([3, 8, 3], [13, 15, 13], monitor))
    els.append(cube([4, 15, 4], [12, 16, 12], all_faces(CASING)))
    count = 8 if forge else n
    for i in range(count):
        els.append(cube([4 + i, 16, 7.5], [5 + i, 17, 8.5], all_faces(LAMP)))
    if forge:
        els.append(cube([0, 0, 0], [16, 1, 16], all_faces(TRIM)))
        els.append(cube([7.5, 17, 7.5], [8.5, 23, 8.5], all_faces(CASING)))
        els.append(cube([6, 23, 6], [10, 27, 10], all_faces(LAMP)))
        els.append(cube([2, 8, 2], [3, 15, 3], all_faces(TRIM)))
        els.append(cube([13, 8, 13], [14, 15, 14], all_faces(TRIM)))
    return els


for n in range(1, 9):
    nm = "altar_%d" % n
    write_json(os.path.join(MOD, nm + ".json"),
               {"textures": {"0": "%s:item/%s" % (NS, nm), "particle": "%s:item/%s" % (NS, nm)},
                "elements": terminal(n)})
    item_def(nm)
write_json(os.path.join(MOD, "altar_forge.json"),
           {"textures": {"0": "%s:item/altar_forge" % NS, "particle": "%s:item/altar_forge" % NS},
            "elements": terminal(8, True)})
item_def("altar_forge")

for s in range(1, 5):
    nm = "red_screen_%d" % s
    write_json(os.path.join(MOD, nm + ".json"),
               {"textures": {"0": "%s:item/%s" % (NS, nm), "particle": "%s:item/%s" % (NS, nm)},
                "elements": [{"from": [0, 3.5, 7.9], "to": [16, 12.5, 8.1],
                              "faces": {"north": {"uv": [16, 0, 0, 16], "texture": "#0"},
                                        "south": {"uv": [0, 0, 16, 16], "texture": "#0"}}}]})
    item_def(nm)

# --------------------------------------------------------------------------
# pack.mcmeta + icon + zip
# --------------------------------------------------------------------------
write_json(os.path.join(OUT, "pack.mcmeta"),
           {"pack": {"description": "§cGlitch Sword §8| §4The Last of the Corrupted Code",
                     "min_format": 75, "max_format": 1000}})
ic = Image.new("RGBA", (64, 64), (30, 0, 0, 255))
sp = Image.open(os.path.join(TEX, "glitch_sword.png")).crop((0, 0, 32, 32)).resize((64, 64), Image.NEAREST)
ic.paste(sp, (0, 0), sp)
ic.save(os.path.join(OUT, "pack.png"))

zip_path = OUT.rstrip("/") + ".zip"
with zipfile.ZipFile(zip_path, "w", zipfile.ZIP_DEFLATED) as z:
    for folder, _, files in os.walk(OUT):
        for f in files:
            full = os.path.join(folder, f)
            z.write(full, os.path.relpath(full, OUT))
print("wrote", zip_path)
