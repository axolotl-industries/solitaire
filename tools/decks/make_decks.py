#!/usr/bin/env python3
"""Generate the card decks and backs as SVG.

Every card is 250 x 350 units. All text is converted to outlines so the cards render the same
on every device. Court portraits and the ornate ace of spades come from Byron Knoll's public-domain
vector-playing-cards (see source/traditional/UPSTREAM-README.md) and are written once to
assets/art; decks that use them leave the frame empty and the app layers the art in.

Usage: python3 tools/decks/make_decks.py            (writes into app/src/main/assets)
       python3 tools/decks/make_decks.py --preview  (also writes preview PNGs to /tmp/deck-previews)
"""
import math
import os
import re
import sys

from fontTools.pens.boundsPen import BoundsPen
from fontTools.pens.svgPathPen import SVGPathPen
from fontTools.pens.transformPen import TransformPen
from fontTools.ttLib import TTFont

HERE = os.path.dirname(os.path.abspath(__file__))
ROOT = os.path.abspath(os.path.join(HERE, "..", ".."))
ASSETS = os.path.join(ROOT, "app", "src", "main", "assets")
SRC = os.path.join(HERE, "source", "traditional")

W, H = 250.0, 350.0
RANKS = ["A", "2", "3", "4", "5", "6", "7", "8", "9", "10", "J", "Q", "K"]
SUITS = "CDHS"

# Where court art goes on the card, shared with the app (Decks.kt). Aspect matches the source frame.
ART_SRC = (21.6, 21.7, 124.0, 199.7)  # crop of the source card, in its own units
ART_W = 156.0
ART_H = ART_W * ART_SRC[3] / ART_SRC[2]
ART_RECT = ((W - ART_W) / 2, (H - ART_H) / 2, ART_W, ART_H)
ACE_SRC = (30.0, 47.0, 107.3, 138.0)
ACE_W = 160.0
ACE_H = ACE_W * ACE_SRC[3] / ACE_SRC[2]
ACE_RECT = ((W - ACE_W) / 2, (H - ACE_H) / 2, ACE_W, ACE_H)

FONT_DIR = "/usr/share/fonts/truetype/liberation"

# ---------------------------------------------------------------- suit shapes (100 x 100 box)
SUIT_PATH = {
    "H": "M50 97C33 81 3 62 3 33C3 15 16 4 30 4C40 4 47 10 50 20C53 10 60 4 70 4C84 4 97 15 97 33C97 62 67 81 50 97Z",
    "D": "M50 1Q65 28 89 50Q65 72 50 99Q35 72 11 50Q35 28 50 1Z",
    "S": "M50 2C60 20 97 38 97 63C97 79 85 87 73 87C64 87 57 82 54 76C55 87 59 94 68 100L32 100C41 94 45 87 46 76"
         "C43 82 36 87 27 87C15 87 3 79 3 63C3 38 40 20 50 2Z",
    "C": "M29 30A21 21 0 1 1 71 30A21 21 0 1 1 29 30Z"
         "M4 63A21 21 0 1 1 46 63A21 21 0 1 1 4 63Z"
         "M54 63A21 21 0 1 1 96 63A21 21 0 1 1 54 63Z"
         "M50 36L66 62L50 74L34 62Z"
         "M53 66C53 82 58 93 68 100L32 100C42 93 47 82 47 66Z",
}


def suit_shape(suit, cx, cy, size, fill, rotate=False):
    s = size / 100.0
    rot = f" rotate(180 50 50)" if rotate else ""
    return (f'<path transform="translate({cx - size / 2:.2f} {cy - size / 2:.2f}) scale({s:.4f}){rot}" '
            f'd="{SUIT_PATH[suit]}" fill="{fill}"/>')


# ---------------------------------------------------------------- text to outlines
_fonts = {}


def font(name):
    if name not in _fonts:
        _fonts[name] = TTFont(os.path.join(FONT_DIR, name))
    return _fonts[name]


def text_path(fontname, text, x, baseline, cap, anchor="middle", squeeze=1.0, tracking=0.0):
    """SVG path data for text whose capital height is `cap` units."""
    f = font(fontname)
    gs = f.getGlyphSet()
    cmap = f.getBestCmap()
    capheight = getattr(f["OS/2"], "sCapHeight", 0) or f["head"].unitsPerEm * 0.7
    sc = cap / capheight
    names = [cmap[ord(ch)] for ch in text]
    widths = [gs[n].width * sc * squeeze for n in names]
    total = sum(widths) + tracking * (len(text) - 1)
    # Use ink bounds for centring so digits centre optically.
    bp = BoundsPen(gs)
    adv = 0.0
    ink = None
    for n, wdt in zip(names, widths):
        b = BoundsPen(gs)
        gs[n].draw(b)
        if b.bounds:
            x0, _, x1, _ = b.bounds
            lo, hi = adv + x0 * sc * squeeze, adv + x1 * sc * squeeze
            ink = (lo, hi) if ink is None else (min(ink[0], lo), max(ink[1], hi))
        adv += wdt + tracking
    if anchor == "middle":
        start = x - (ink[0] + ink[1]) / 2
    elif anchor == "start":
        start = x - ink[0]
    else:
        start = x - ink[1]
    pen = SVGPathPen(gs)
    adv = start
    for n, wdt in zip(names, widths):
        tp = TransformPen(pen, (sc * squeeze, 0, 0, -sc, adv, baseline))
        gs[n].draw(tp)
        adv += wdt + tracking
    return pen.getCommands()


# ---------------------------------------------------------------- pip layouts
def pip_positions(rank):
    """(x, y) fractions within the pip box; y > 0.5 are drawn upside down."""
    L, C, R = 0.0, 0.5, 1.0
    t, b = 0.0, 1.0
    table = {
        1: [(C, 0.5)],
        2: [(C, t), (C, b)],
        3: [(C, t), (C, 0.5), (C, b)],
        4: [(L, t), (R, t), (L, b), (R, b)],
        5: [(L, t), (R, t), (C, 0.5), (L, b), (R, b)],
        6: [(L, t), (R, t), (L, 0.5), (R, 0.5), (L, b), (R, b)],
        7: [(L, t), (R, t), (C, 0.25), (L, 0.5), (R, 0.5), (L, b), (R, b)],
        8: [(L, t), (R, t), (C, 0.25), (L, 0.5), (R, 0.5), (C, 0.75), (L, b), (R, b)],
        9: [(L, t), (R, t), (L, 1 / 3), (R, 1 / 3), (C, 0.5), (L, 2 / 3), (R, 2 / 3), (L, b), (R, b)],
        10: [(L, t), (R, t), (C, 1 / 6), (L, 1 / 3), (R, 1 / 3), (L, 2 / 3), (R, 2 / 3), (C, 5 / 6), (L, b), (R, b)],
    }
    return table[rank]


# ---------------------------------------------------------------- deck styles
class Style:
    def __init__(self, **kw):
        self.__dict__.update(kw)

    def colour(self, suit):
        return self.colours[suit]


TRADITIONAL = Style(
    id="traditional", name="Traditional English",
    face="#fffdf7", border="#8f8a80", border_w=1.6, radius=14,
    colours={"S": "#1b1b1b", "C": "#1b1b1b", "H": "#d10a14", "D": "#d10a14"},
    index_font="LiberationSerif-Regular.ttf", index_cap=36, index_x=27, index_base=48, index_squeeze=0.82,
    index_pip=26, index_pip_y=67,
    pip_box=(70, 66, 110, 218), pip_size=44,
    court_art=True, ornate_ace=True, big_index=False,
)
CLASSIC = Style(
    id="classic", name="Windows Classic",
    face="#ffffff", border="#000000", border_w=1.4, radius=10,
    colours={"S": "#000000", "C": "#000000", "H": "#ff0000", "D": "#ff0000"},
    index_font="LiberationSans-Bold.ttf", index_cap=32, index_x=25, index_base=44, index_squeeze=0.78,
    index_pip=24, index_pip_y=62,
    pip_box=(72, 64, 106, 222), pip_size=40,
    court_art=True, ornate_ace=False, big_index=False,
)
MODERN = Style(
    id="modern", name="Modern Large Index",
    face="#ffffff", border="#b9bec6", border_w=1.4, radius=16,
    colours={"S": "#1f2328", "C": "#1f2328", "H": "#d7263d", "D": "#d7263d"},
    index_font="LiberationSansNarrow-Bold.ttf", index_cap=58, index_x=14, index_base=72, index_squeeze=1.0,
    index_pip=52, index_pip_y=44,
    pip_box=(78, 104, 94, 142), pip_size=36,
    court_art=False, ornate_ace=False, big_index=True,
)
FOURCOLOUR = Style(
    **{**MODERN.__dict__,
       "id": "fourcolour", "name": "Four Colour",
       "colours": {"S": "#1f2328", "C": "#1e8a3a", "H": "#d7263d", "D": "#1767c4"}}
)
STYLES = [TRADITIONAL, CLASSIC, MODERN, FOURCOLOUR]


def card_outline(st):
    return (f'<rect x="{st.border_w / 2}" y="{st.border_w / 2}" width="{W - st.border_w}" height="{H - st.border_w}" '
            f'rx="{st.radius}" fill="{st.face}" stroke="{st.border}" stroke-width="{st.border_w}"/>')


def corner_index(st, rank, suit):
    col = st.colour(suit)
    out = []
    if st.big_index:
        d = text_path(st.index_font, rank, st.index_x, st.index_base, st.index_cap, anchor="start",
                      squeeze=0.86 if rank == "10" else 1.0, tracking=-3 if rank == "10" else 0)
        out.append(f'<path d="{d}" fill="{col}"/>')
        out.append(suit_shape(suit, W - 14 - st.index_pip / 2, st.index_pip_y, st.index_pip, col))
    else:
        sq = st.index_squeeze if rank == "10" else 1.0
        tr = -2.5 if rank == "10" else 0
        d = text_path(st.index_font, rank, st.index_x, st.index_base, st.index_cap, squeeze=sq, tracking=tr)
        out.append(f'<path d="{d}" fill="{col}"/>')
        out.append(suit_shape(suit, st.index_x, st.index_pip_y, st.index_pip, col))
    g = "".join(out)
    return f"<g>{g}</g><g transform=\"rotate(180 {W / 2} {H / 2})\">{g}</g>"


def pips(st, rank_i, suit):
    x0, y0, bw, bh = st.pip_box
    col = st.colour(suit)
    out = []
    for fx, fy in pip_positions(rank_i):
        cx, cy = x0 + fx * bw, y0 + fy * bh
        out.append(suit_shape(suit, cx, cy, st.pip_size, col, rotate=fy > 0.5))
    return "".join(out)


def crown(kind, cx, cy, w, col):
    """Simple geometric headwear for the modern courts."""
    h = w * 0.62
    x, y = cx - w / 2, cy - h / 2
    if kind == "K":
        pts = [(0, 1), (0, 0.25), (0.25, 0.6), (0.5, 0.0), (0.75, 0.6), (1, 0.25), (1, 1)]
        d = "M" + " L".join(f"{x + px * w:.1f} {y + py * h:.1f}" for px, py in pts) + "Z"
        jewels = "".join(f'<circle cx="{x + px * w:.1f}" cy="{y + py * h - 6:.1f}" r="5" fill="{col}"/>'
                         for px, py in [(0, 0.25), (0.5, 0.0), (1, 0.25)])
        band = f'<rect x="{x:.1f}" y="{y + h * 0.78:.1f}" width="{w:.1f}" height="{h * 0.22:.1f}" fill="#ffffff" opacity="0.35"/>'
        return f'<path d="{d}" fill="{col}"/>{jewels}{band}'
    if kind == "Q":
        d = (f"M{x:.1f} {y + h:.1f} L{x + 0.06 * w:.1f} {y + 0.45 * h:.1f} Q{x + 0.28 * w:.1f} {y + 0.75 * h:.1f} "
             f"{x + 0.5 * w:.1f} {y + 0.2 * h:.1f} Q{x + 0.72 * w:.1f} {y + 0.75 * h:.1f} {x + 0.94 * w:.1f} {y + 0.45 * h:.1f} "
             f"L{x + w:.1f} {y + h:.1f}Z")
        gem = f'<circle cx="{cx:.1f}" cy="{y + 0.2 * h - 8:.1f}" r="8" fill="{col}"/>'
        pearls = "".join(f'<circle cx="{x + f * w:.1f}" cy="{y + h * 0.88:.1f}" r="3.2" fill="#ffffff" opacity="0.6"/>'
                         for f in (0.2, 0.35, 0.5, 0.65, 0.8))
        return f'<path d="{d}" fill="{col}"/>{gem}{pearls}'
    # Jack: a peaked cap with a long feather.
    hat = (f"M{x:.1f} {y + h:.1f} L{x + w:.1f} {y + h:.1f} Q{x + 0.86 * w:.1f} {y + 0.42 * h:.1f} {x + 0.42 * w:.1f} {y + 0.08 * h:.1f} "
           f"Q{x + 0.12 * w:.1f} {y + 0.45 * h:.1f} {x:.1f} {y + h:.1f}Z")
    band = f'<rect x="{x - 4:.1f}" y="{y + h * 0.8:.1f}" width="{w + 8:.1f}" height="{h * 0.2:.1f}" rx="3" fill="{col}"/>'
    shine = f'<rect x="{x - 4:.1f}" y="{y + h * 0.8:.1f}" width="{w + 8:.1f}" height="{h * 0.2:.1f}" rx="3" fill="#ffffff" opacity="0.35"/>'
    feather = (f"M{x + 0.3 * w:.1f} {y + 0.85 * h:.1f} C{x + 0.05 * w:.1f} {y + 0.2 * h:.1f} {x - 0.1 * w:.1f} {y - 0.25 * h:.1f} {x - 0.22 * w:.1f} {y - 0.4 * h:.1f} "
               f"C{x + 0.15 * w:.1f} {y - 0.2 * h:.1f} {x + 0.3 * w:.1f} {y + 0.3 * h:.1f} {x + 0.38 * w:.1f} {y + 0.82 * h:.1f}Z")
    return f'<path d="{feather}" fill="{col}" opacity="0.6"/><path d="{hat}" fill="{col}"/>{band}{shine}'


def modern_court(st, rank, suit):
    col = st.colour(suit)
    x, y, w, h = 40, 100, 170, 150
    panel = (f'<rect x="{x}" y="{y}" width="{w}" height="{h}" rx="12" fill="{col}" fill-opacity="0.09" '
             f'stroke="{col}" stroke-opacity="0.55" stroke-width="2"/>')
    return panel + crown(rank, W / 2, y + 44, 82, col) + suit_shape(suit, W / 2, y + 108, 62, col)


def court_frame_placeholder():
    x, y, w, h = ART_RECT
    return f'<rect x="{x:.2f}" y="{y:.2f}" width="{w:.2f}" height="{h:.2f}" fill="#ffffff"/>'


def card_svg(st, rank, suit):
    ri = RANKS.index(rank) + 1
    body = [card_outline(st)]
    if rank in "JQK":
        body.append(court_frame_placeholder() if st.court_art else modern_court(st, rank, suit))
    elif rank == "A":
        if suit == "S" and st.ornate_ace:
            pass  # ornate art layered in by the app
        else:
            size = 96 if st.big_index else (82 if suit != "S" else 104)
            cy = H / 2 + (22 if st.big_index else 0)
            body.append(suit_shape(suit, W / 2, cy, size, st.colour(suit)))
    else:
        body.append(pips(st, ri, suit))
    body.append(corner_index(st, rank, suit))
    return wrap("".join(body))


def wrap(inner, w=W, h=H):
    return f'<svg xmlns="http://www.w3.org/2000/svg" viewBox="0 0 {w:g} {h:g}">{inner}</svg>\n'


# ---------------------------------------------------------------- art
def write_art():
    os.makedirs(os.path.join(ASSETS, "art"), exist_ok=True)
    for name in [f"{r}{s}" for r in "JQK" for s in SUITS] + ["AS"]:
        src = open(os.path.join(SRC, f"{name}.svg")).read()
        src = re.sub(r"<text\b.*?</text>", "", src, flags=re.S)
        # Drop the source card's own background and outline so the art sits on our card face.
        src = re.sub(r'<path\b[^>]*\bd="m166\.8 235\.5c0 3\.777[^"]*"[^>]*/>', "", src)
        crop = ACE_SRC if name == "AS" else ART_SRC
        vb = " ".join(f"{v:g}" for v in crop)
        src = re.sub(r'<svg\b[^>]*>', lambda m: re.sub(r'\s(width|height|viewBox)="[^"]*"', "", m.group(0)).replace(
            "<svg", f'<svg viewBox="{vb}" preserveAspectRatio="none"', 1), src, count=1)
        with open(os.path.join(ASSETS, "art", f"{name}.svg"), "w") as f:
            f.write(src)


# ---------------------------------------------------------------- backs
def back_frame(fill, border="#ffffff"):
    return (f'<rect x="0.8" y="0.8" width="{W - 1.6}" height="{H - 1.6}" rx="14" fill="{border}" stroke="#9a9a9a" stroke-width="1.6"/>'
            f'<rect x="12" y="12" width="{W - 24}" height="{H - 24}" rx="8" fill="{fill}"/>')


def clip_inner():
    return f'<defs><clipPath id="in"><rect x="12" y="12" width="{W - 24}" height="{H - 24}" rx="8"/></clipPath></defs>'


def back_lattice():
    lines = []
    step = 14
    for i in range(-30, 40):
        x = i * step
        lines.append(f"M{x} 0L{x + H} {H}")
        lines.append(f"M{x + H} 0L{x} {H}")
    lat = f'<path d="{"".join(lines)}" stroke="#ffffff" stroke-opacity="0.55" stroke-width="2.2" fill="none"/>'
    dots = "".join(f'<circle cx="{12 + 7 + i * step:.1f}" cy="{12 + 7 + j * step:.1f}" r="1.9" fill="#ffffff" fill-opacity="0.8"/>'
                   for i in range(17) for j in range(24))
    inner = f'<rect x="20" y="20" width="{W - 40}" height="{H - 40}" rx="5" fill="none" stroke="#ffffff" stroke-width="2"/>'
    return wrap(clip_inner() + back_frame("#1d4f9c") + f'<g clip-path="url(#in)">{lat}</g>' + inner)


def back_crimson():
    parts = []
    s = 25
    for i in range(-1, 11):
        for j in range(-1, 15):
            cx, cy = 12 + i * s + (s / 2 if j % 2 else 0), 12 + j * s
            parts.append(f"M{cx} {cy - 9}L{cx + 9} {cy}L{cx} {cy + 9}L{cx - 9} {cy}Z")
    grid = f'<path d="{"".join(parts)}" fill="#ffffff" fill-opacity="0.13"/>'
    ros = []
    for k in range(12):
        a = k * math.pi / 6
        ros.append(f'<ellipse cx="{W / 2 + 30 * math.cos(a):.1f}" cy="{H / 2 + 30 * math.sin(a):.1f}" rx="20" ry="8" '
                   f'transform="rotate({k * 30} {W / 2 + 30 * math.cos(a):.1f} {H / 2 + 30 * math.sin(a):.1f})" fill="#f5d28a" fill-opacity="0.85"/>')
    rosette = (f'<circle cx="{W / 2}" cy="{H / 2}" r="62" fill="#8e0f1c"/>' + "".join(ros) +
               f'<circle cx="{W / 2}" cy="{H / 2}" r="16" fill="#f5d28a"/><circle cx="{W / 2}" cy="{H / 2}" r="7" fill="#8e0f1c"/>')
    inner = f'<rect x="20" y="20" width="{W - 40}" height="{H - 40}" rx="5" fill="none" stroke="#f5d28a" stroke-width="2"/>'
    return wrap(clip_inner() + back_frame("#b3172b") + f'<g clip-path="url(#in)">{grid}</g>' + inner + rosette)


def back_midnight():
    rays = []
    cx, cy = W / 2, H / 2
    for k in range(48):
        a = k * math.pi / 24
        rays.append(f"M{cx} {cy}L{cx + 400 * math.cos(a):.1f} {cy + 400 * math.sin(a):.1f}")
    sun = f'<path d="{"".join(rays)}" stroke="#d8b25a" stroke-opacity="0.32" stroke-width="1.6"/>'
    rings = "".join(f'<circle cx="{cx}" cy="{cy}" r="{r}" fill="none" stroke="#d8b25a" stroke-width="{sw}"/>'
                    for r, sw in [(46, 2.5), (54, 1.2), (104, 1.2)])
    deco = f'<circle cx="{cx}" cy="{cy}" r="44" fill="#1b2230"/>' + suit_shape("S", cx - 16, cy - 16, 24, "#d8b25a") + \
        suit_shape("H", cx + 16, cy - 16, 24, "#d8b25a") + suit_shape("D", cx - 16, cy + 16, 24, "#d8b25a") + \
        suit_shape("C", cx + 16, cy + 16, 24, "#d8b25a")
    inner = (f'<rect x="20" y="20" width="{W - 40}" height="{H - 40}" rx="5" fill="none" stroke="#d8b25a" stroke-width="2"/>'
             f'<rect x="26" y="26" width="{W - 52}" height="{H - 52}" rx="3" fill="none" stroke="#d8b25a" stroke-width="0.8"/>')
    return wrap(clip_inner() + back_frame("#1b2230", "#efe6d2") + f'<g clip-path="url(#in)">{sun}{rings}</g>' + inner + deco)


def back_axolotl():
    cx, cy = W / 2, H / 2 + 6
    pink, deep, belly = "#f6a5c0", "#e2799e", "#fcd3e1"
    bubbles = "".join(f'<circle cx="{x}" cy="{y}" r="{r}" fill="none" stroke="#bff3ee" stroke-opacity="0.55" stroke-width="1.6"/>'
                      for x, y, r in [(52, 66, 7), (66, 46, 4), (196, 92, 6), (186, 70, 3.5), (60, 290, 5), (200, 300, 8), (184, 280, 4)])
    weed = "".join(
        f'<path d="M{x} 338 Q{x - 14} {300 - h / 2} {x + 4} {338 - h} Q{x + 12} {320 - h / 2} {x + 8} 338Z" fill="#0f6b64" fill-opacity="0.8"/>'
        for x, h in [(30, 90), (44, 60), (210, 80), (222, 50)])
    # Gills: three feathery fronds each side.
    gills = []
    for side in (-1, 1):
        for k, (ang, ln) in enumerate([(-50, 46), (-20, 52), (10, 44)]):
            a = math.radians(ang)
            bx, by = cx + side * 44, cy - 56 + k * 12
            ex, ey = bx + side * ln * math.cos(a), by + ln * math.sin(a)
            gills.append(f'<path d="M{bx:.1f} {by:.1f} Q{(bx + ex) / 2 + side * 4:.1f} {(by + ey) / 2 - 10:.1f} {ex:.1f} {ey:.1f}" '
                         f'stroke="{deep}" stroke-width="9" stroke-linecap="round" fill="none"/>')
            for t in (0.35, 0.6, 0.85):
                px, py = bx + (ex - bx) * t, by + (ey - by) * t
                gills.append(f'<circle cx="{px:.1f}" cy="{py - 5:.1f}" r="4.2" fill="{deep}"/>'
                             f'<circle cx="{px:.1f}" cy="{py + 5:.1f}" r="4.2" fill="{deep}"/>')
    tail = (f'<path d="M{cx - 6} {cy + 70} Q{cx + 40} {cy + 120} {cx + 74} {cy + 96} Q{cx + 40} {cy + 136} {cx - 14} {cy + 98}Z" '
            f'fill="{pink}"/>')
    body = f'<ellipse cx="{cx}" cy="{cy + 50}" rx="40" ry="52" fill="{pink}"/>' + \
        f'<ellipse cx="{cx}" cy="{cy + 58}" rx="24" ry="36" fill="{belly}"/>'
    legs = "".join(f'<ellipse cx="{cx + dx}" cy="{cy + dy}" rx="9" ry="16" transform="rotate({r} {cx + dx} {cy + dy})" fill="{deep}"/>'
                   for dx, dy, r in [(-40, 30, 40), (40, 30, -40), (-34, 88, 30), (34, 88, -30)])
    head = f'<ellipse cx="{cx}" cy="{cy - 40}" rx="56" ry="44" fill="{pink}"/>'
    eyes = "".join(f'<circle cx="{cx + dx}" cy="{cy - 46}" r="8.5" fill="#1f1a2e"/><circle cx="{cx + dx + 2.6}" cy="{cy - 49}" r="2.8" fill="#ffffff"/>'
                   for dx in (-24, 24))
    cheeks = "".join(f'<ellipse cx="{cx + dx}" cy="{cy - 30}" rx="8" ry="4.5" fill="{deep}" fill-opacity="0.6"/>' for dx in (-34, 34))
    smile = f'<path d="M{cx - 14} {cy - 30} Q{cx} {cy - 18} {cx + 14} {cy - 30}" stroke="#7a2f4a" stroke-width="3" fill="none" stroke-linecap="round"/>'
    inner = f'<rect x="20" y="20" width="{W - 40}" height="{H - 40}" rx="5" fill="none" stroke="#bff3ee" stroke-opacity="0.7" stroke-width="2"/>'
    art = bubbles + weed + tail + legs + body + "".join(gills) + head + eyes + cheeks + smile
    return wrap(clip_inner() + back_frame("#147d74") + f'<g clip-path="url(#in)">{art}</g>' + inner)


BACKS = {"lattice": back_lattice, "crimson": back_crimson, "midnight": back_midnight, "axolotl": back_axolotl}


# ---------------------------------------------------------------- main
def main():
    write_art()
    for st in STYLES:
        d = os.path.join(ASSETS, "decks", st.id)
        os.makedirs(d, exist_ok=True)
        for s in SUITS:
            for r in RANKS:
                with open(os.path.join(d, f"{r}{s}.svg"), "w") as f:
                    f.write(card_svg(st, r, s))
    bd = os.path.join(ASSETS, "backs")
    os.makedirs(bd, exist_ok=True)
    for name, fn in BACKS.items():
        with open(os.path.join(bd, f"{name}.svg"), "w") as f:
            f.write(fn())
    print("art rect", [round(v, 3) for v in ART_RECT], "ace rect", [round(v, 3) for v in ACE_RECT])
    if "--preview" in sys.argv:
        preview()


def composed(st, code):
    """Full SVG of a card with any art layered in, as the app draws it (for previews only)."""
    svg = open(os.path.join(ASSETS, "decks", st.id, f"{code}.svg")).read()
    art = None
    if st.court_art and code[0] in "JQK":
        art, rect = code, ART_RECT
    elif st.ornate_ace and code == "AS":
        art, rect = "AS", ACE_RECT
    if art:
        a = open(os.path.join(ASSETS, "art", f"{art}.svg")).read()
        a = re.sub(r"<svg\b", f'<svg x="{rect[0]:.2f}" y="{rect[1]:.2f}" width="{rect[2]:.2f}" height="{rect[3]:.2f}"', a, count=1)
        # Insert after the frame placeholder, before the corner indices.
        svg = svg.replace("<g>", a + "<g>", 1)
    return svg


def preview():
    import io
    import resvg_py
    from PIL import Image
    out = "/tmp/deck-previews"
    os.makedirs(out, exist_ok=True)
    pick = ["AS", "AH", "2C", "5D", "7H", "9S", "10C", "10D", "JC", "QH", "KS", "KD"]
    cw = 200
    for st in STYLES:
        sheet = Image.new("RGB", (len(pick) // 2 * (cw + 10) + 10, 2 * (int(cw * 1.4) + 10) + 10), (24, 92, 56))
        for i, code in enumerate(pick):
            png = bytes(resvg_py.svg_to_bytes(svg_string=composed(st, code), width=cw))
            im = Image.open(io.BytesIO(png)).convert("RGBA")
            sheet.paste(im, (10 + (i % 6) * (cw + 10), 10 + (i // 6) * (int(cw * 1.4) + 10)), im)
        sheet.save(f"{out}/{st.id}.png")
    sheet = Image.new("RGB", (4 * (cw + 10) + 10, int(cw * 1.4) + 20), (24, 92, 56))
    for i, name in enumerate(BACKS):
        svg = open(os.path.join(ASSETS, "backs", f"{name}.svg")).read()
        im = Image.open(io.BytesIO(bytes(resvg_py.svg_to_bytes(svg_string=svg, width=cw)))).convert("RGBA")
        sheet.paste(im, (10 + i * (cw + 10), 10), im)
    sheet.save(f"{out}/backs.png")
    # A fanned FreeCell-style column at phone size, to check indices are readable when overlapped.
    small = 110
    for st in STYLES:
        col = Image.new("RGB", (small + 20, int(small * 1.4) + 6 * int(small * 1.4 * 0.24) + 20), (24, 92, 56))
        for i, code in enumerate(["KS", "QH", "JC", "10D", "9S", "8H", "7C"]):
            im = Image.open(io.BytesIO(bytes(resvg_py.svg_to_bytes(svg_string=composed(st, code), width=small)))).convert("RGBA")
            col.paste(im, (10, 10 + i * int(small * 1.4 * 0.24)), im)
        col.save(f"{out}/fan-{st.id}.png")


if __name__ == "__main__":
    main()
