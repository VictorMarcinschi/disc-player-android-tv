"""Generates artwork for the demo discs (posters, backdrops, episode frames, a DVD menu).
All shapes and text are drawn here, so the screenshots contain no third-party artwork."""
import math, random, sys
from pathlib import Path
from PIL import Image, ImageDraw, ImageFilter, ImageFont

OUT = Path(sys.argv[1])
OUT.mkdir(parents=True, exist_ok=True)
FONTS = "/System/Library/Fonts"
SUPP = FONTS + "/Supplemental"


def font(name, size, index=0):
    return ImageFont.truetype(name, size, index=index)


def lerp(a, b, t):
    return tuple(int(a[i] + (b[i] - a[i]) * t) for i in range(3))


def gradient(w, h, top, bottom):
    img = Image.new("RGB", (w, h))
    d = ImageDraw.Draw(img)
    for y in range(h):
        d.line([(0, y), (w, y)], fill=lerp(top, bottom, y / max(h - 1, 1)))
    return img


def glow(img, xy, r, color, strength=0.9):
    layer = Image.new("RGBA", img.size, (0, 0, 0, 0))
    d = ImageDraw.Draw(layer)
    x, y = xy
    for i in range(12, 0, -1):
        rr = r * (1 + i * 0.35)
        a = int(255 * strength * (1 - i / 13) ** 2 * 0.35)
        d.ellipse([x - rr, y - rr, x + rr, y + rr], fill=color + (a,))
    d.ellipse([x - r, y - r, x + r, y + r], fill=color + (255,))
    img.paste(Image.alpha_composite(img.convert("RGBA"), layer.filter(ImageFilter.GaussianBlur(r * 0.15))).convert("RGB"))


def hills(img, base, color, amp, seed, freq=3.0):
    w, h = img.size
    rnd = random.Random(seed)
    phase = [rnd.random() * 6.28 for _ in range(3)]
    pts = [(0, h)]
    for x in range(0, w + 8, 8):
        t = x / w
        y = base + amp * (math.sin(t * freq * 3.1 + phase[0]) * 0.6 + math.sin(t * freq * 7.3 + phase[1]) * 0.25
                          + math.sin(t * freq * 13.1 + phase[2]) * 0.15)
        pts.append((x, y))
    pts.append((w, h))
    ImageDraw.Draw(img).polygon(pts, fill=color)


def waves(img, top, colors, seed):
    w, h = img.size
    d = ImageDraw.Draw(img)
    rnd = random.Random(seed)
    rows = 9
    for i in range(rows):
        y0 = top + (h - top) * i / rows
        c = lerp(colors[0], colors[1], i / rows)
        pts = [(0, h)]
        ph = rnd.random() * 6.28
        for x in range(0, w + 6, 6):
            pts.append((x, y0 + math.sin(x / w * 18 + ph) * (3 + i)))
        pts.append((w, h))
        d.polygon(pts, fill=c)


def aurora(img, seed):
    w, h = img.size
    layer = Image.new("RGBA", img.size, (0, 0, 0, 0))
    d = ImageDraw.Draw(layer)
    rnd = random.Random(seed)
    for band in range(4):
        col = [(80, 255, 170), (60, 200, 255), (160, 120, 255), (90, 255, 210)][band]
        ph = rnd.random() * 6.28
        for x in range(0, w, 3):
            t = x / w
            y = h * (0.18 + band * 0.07) + math.sin(t * 5 + ph) * h * 0.06
            d.line([(x, y), (x, y + h * 0.22)], fill=col + (40,), width=3)
    img.paste(Image.alpha_composite(img.convert("RGBA"), layer.filter(ImageFilter.GaussianBlur(18))).convert("RGB"))


def stars(img, n, seed, top_frac=0.6):
    w, h = img.size
    d = ImageDraw.Draw(img)
    rnd = random.Random(seed)
    for _ in range(n):
        x, y = rnd.random() * w, rnd.random() * h * top_frac
        r = rnd.choice([0.6, 0.8, 1.2, 1.6]) * w / 900
        b = rnd.randint(170, 255)
        d.ellipse([x - r, y - r, x + r, y + r], fill=(b, b, b))


def gears(img, seed):
    w, h = img.size
    d = ImageDraw.Draw(img)
    rnd = random.Random(seed)
    for _ in range(7):
        cx, cy = rnd.random() * w, rnd.random() * h * 0.8
        r = rnd.uniform(0.08, 0.22) * w
        teeth = rnd.randint(10, 18)
        col = (rnd.randint(150, 210), rnd.randint(105, 150), rnd.randint(40, 70))
        pts = []
        for i in range(teeth * 2):
            a = i * math.pi / teeth
            rr = r if i % 2 == 0 else r * 0.86
            pts.append((cx + rr * math.cos(a), cy + rr * math.sin(a)))
        d.polygon(pts, outline=col, width=max(2, int(w / 300)))
        d.ellipse([cx - r * 0.25, cy - r * 0.25, cx + r * 0.25, cy + r * 0.25], outline=col, width=max(2, int(w / 300)))


def planes(img, seed):
    w, h = img.size
    d = ImageDraw.Draw(img)
    rnd = random.Random(seed)
    for _ in range(6):
        x, y = rnd.uniform(0.05, 0.85) * w, rnd.uniform(0.08, 0.55) * h
        s = rnd.uniform(0.05, 0.12) * w
        a = rnd.uniform(-0.5, 0.2)
        def p(dx, dy):
            return (x + dx * math.cos(a) - dy * math.sin(a), y + dx * math.sin(a) + dy * math.cos(a))
        d.polygon([p(0, 0), p(s, s * 0.25), p(s * 0.15, s * 0.35)], fill=(250, 250, 245))
        d.polygon([p(0, 0), p(s * 0.15, s * 0.35), p(s * 0.3, s * 0.18)], fill=(215, 220, 230))


SCENES = {
    # name: (sky top, sky bottom, painter)
    "northern_lights": ((6, 14, 32), (18, 52, 70), lambda im, s: (stars(im, 260, s), aurora(im, s),
                                                                    hills(im, im.size[1] * 0.78, (8, 18, 26), im.size[1] * 0.05, s),
                                                                    hills(im, im.size[1] * 0.86, (4, 10, 14), im.size[1] * 0.04, s + 1))),
    "clockmaker": ((44, 26, 14), (120, 74, 34), lambda im, s: (gears(im, s), glow(im, (im.size[0] * 0.5, im.size[1] * 0.42), im.size[0] * 0.06, (255, 214, 140)))),
    "harbor_lane": ((32, 64, 112), (140, 176, 206), lambda im, s: (glow(im, (im.size[0] * 0.72, im.size[1] * 0.3), im.size[0] * 0.05, (255, 244, 214)),
                                                                     hills(im, im.size[1] * 0.6, (40, 58, 84), im.size[1] * 0.04, s, 1.5),
                                                                     waves(im, int(im.size[1] * 0.66), [(30, 70, 120), (12, 28, 54)], s))),
    "paper_planes": ((150, 200, 236), (250, 214, 190), lambda im, s: (planes(im, s), hills(im, im.size[1] * 0.82, (120, 170, 140), im.size[1] * 0.04, s, 1.2))),
    "moonfield": ((10, 12, 38), (52, 44, 92), lambda im, s: (stars(im, 200, s), glow(im, (im.size[0] * 0.3, im.size[1] * 0.28), im.size[0] * 0.09, (246, 240, 220)),
                                                             hills(im, im.size[1] * 0.72, (30, 40, 60), im.size[1] * 0.05, s, 1.4),
                                                             hills(im, im.size[1] * 0.82, (16, 24, 36), im.size[1] * 0.03, s + 3, 2.0))),
    "saltwater": ((210, 236, 240), (96, 170, 196), lambda im, s: (glow(im, (im.size[0] * 0.5, im.size[1] * 0.38), im.size[0] * 0.07, (255, 250, 230)),
                                                                   waves(im, int(im.size[1] * 0.52), [(60, 140, 180), (16, 60, 96)], s))),
    "coastline": ((60, 40, 96), (250, 150, 96), lambda im, s: (glow(im, (im.size[0] * 0.55, im.size[1] * 0.56), im.size[0] * 0.08, (255, 210, 140)),
                                                                hills(im, im.size[1] * 0.5, (70, 40, 70), im.size[1] * 0.07, s, 1.1),
                                                                waves(im, int(im.size[1] * 0.62), [(110, 70, 110), (30, 24, 54)], s))),
}


def scene(name, w, h, seed=1):
    top, bottom, paint = SCENES[name]
    img = gradient(w, h, top, bottom)
    paint(img, seed)
    return img


def vignette(img, strength=0.55):
    """Darkens towards the corners only; the centre keeps its full brightness."""
    w, h = img.size
    r = Image.radial_gradient("L").resize((w, h))          # 0 at the centre, 255 towards the corners
    mask = r.point(lambda v: int(255 - max(0, v - 110) * strength * 1.6))
    return Image.composite(img, Image.new("RGB", (w, h), (0, 0, 0)), mask)


def poster(name, title, tagline, fontspec, seed=1, title_size=86):
    w, h = 600, 900
    img = vignette(scene(name, w, h, seed), 0.35)
    shade = gradient(w, 360, (0, 0, 0), (0, 0, 0))
    mask = Image.linear_gradient("L").resize((w, 360))
    img.paste(shade, (0, h - 360), mask)
    d = ImageDraw.Draw(img)
    f = font(fontspec[0], title_size, fontspec[1])
    lines = title.split("\n")
    y = h - 90 - len(lines) * title_size * 1.05
    for line in lines:
        tw = d.textlength(line, font=f)
        d.text(((w - tw) / 2, y), line, font=f, fill=(250, 246, 236))
        y += title_size * 1.05
    tf = font(f"{FONTS}/Avenir Next.ttc", 22, 5)
    tw = d.textlength(tagline.upper(), font=tf)
    d.text(((w - tw) / 2, h - 62), tagline.upper(), font=tf, fill=(220, 214, 200))
    return img


def save(img, path):
    path.parent.mkdir(parents=True, exist_ok=True)
    img.save(path, quality=90)
    print("wrote", path)


DIDOT = (f"{SUPP}/Didot.ttc", 0)
FUTURA = (f"{SUPP}/Futura.ttc", 2)
GILL = (f"{SUPP}/GillSans.ttc", 1)
OPTIMA = (f"{FONTS}/Optima.ttc", 1)
AVENIR_HEAVY = (f"{FONTS}/Avenir Next.ttc", 8)

DISCS = {
    "northern_lights": ("NORTHERN\nLIGHTS", "A season above the Arctic Circle", FUTURA, 78),
    "clockmaker": ("The\nClockmaker", "Every second counts", DIDOT, 92),
    "harbor_lane": ("HARBOR\nLANE", "The complete first season", GILL, 92),
    "paper_planes": ("Paper\nPlanes", "Some things are meant to fly", OPTIMA, 96),
    "moonfield": ("MOONFIELD", "Nothing grows in the dark. Almost.", FUTURA, 70),
    "saltwater": ("Saltwater", "A summer by the sea", DIDOT, 96),
    "coastline": ("COASTLINE", "Season two", AVENIR_HEAVY, 80),
}

for key, (title, tag, fs, size) in DISCS.items():
    save(poster(key, title, tag, fs, seed=hash(key) % 97, title_size=size), OUT / f"{key}-poster.jpg")
    save(vignette(scene(key, 1920, 1080, seed=hash(key) % 97 + 5), 0.4), OUT / f"{key}-fanart.jpg")

# Episode frames for the Coastline video files (one per episode; no text, the player shows the title).
for ep in range(1, 5):
    save(vignette(scene("coastline", 1280, 720, seed=ep * 11), 0.45), OUT / f"coastline-ep{ep}.png")

# Feature frame for Paper Planes (DVD, 720x576 PAL 4:3).
save(scene("paper_planes", 720, 576, seed=7), OUT / "paper_planes-film.png")

# DVD menu: background with three buttons, plus 3-colour overlays for spumux (normal/highlight/select).
menu = vignette(scene("paper_planes", 720, 576, seed=3), 0.3)
d = ImageDraw.Draw(menu)
tf = font(f"{FONTS}/Optima.ttc", 64, 1)
title = "Paper Planes"
d.text(((720 - d.textlength(title, font=tf)) / 2, 90), title, font=tf, fill=(40, 52, 80))
bf = font(f"{FONTS}/Optima.ttc", 34, 0)
buttons = ["Play film", "Scenes", "Bonus"]
boxes = []
for i, label in enumerate(buttons):
    tw = d.textlength(label, font=bf)
    x, y = (720 - tw) / 2, 300 + i * 70
    d.text((x, y), label, font=bf, fill=(40, 52, 80))
    boxes.append((int(x - 40), int(y - 6), int(x + tw + 40), int(y + 46)))
save(menu, OUT / "menu-bg.png")

for kind, color in [("normal", None), ("highlight", (255, 255, 255)), ("select", (255, 200, 80))]:
    over = Image.new("RGBA", (720, 576), (0, 0, 0, 0))
    od = ImageDraw.Draw(over)
    if color:
        for (x0, y0, x1, y1) in boxes:
            od.polygon([(x0 + 4, y0 + 14), (x0 + 22, y0 + 26), (x0 + 4, y0 + 38)], fill=color + (255,))
            od.line([(x0 + 34, y1 - 2), (x1 - 34, y1 - 2)], fill=color + (255,), width=3)
    # spumux needs a paletted image with at most 4 colours (transparent + 1 here).
    over.convert("P", palette=Image.ADAPTIVE, colors=4).save(OUT / f"menu-{kind}.png", transparency=0)
# Button rectangles for spumux (even coordinates, as DVD subpictures want).
with open(OUT / "menu-buttons.txt", "w") as f:
    for (x0, y0, x1, y1) in boxes:
        f.write(f"{x0 & ~1} {y0 & ~1} {x1 | 1} {y1 | 1}\n")
