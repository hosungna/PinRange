#!/usr/bin/env python3
"""Generate PinRange icons + Play Store feature graphic (Masters Emerald & Gold HUD).

Palette: deep emerald #0D3326 / #17503D / #1E6A52, brushed gold #D8B86A / #EBD7A2,
chalk-white #F8F7F2, flag red #E23B33.

Emblem: a striped putting green with a hole, a crisp chalk flagstick pole with a red
pennant and gold finial, framed by gold HUD corner brackets and a dashed measuring line —
rendered on a canonical 1200 px canvas at 2× and downsampled for crisp edges.

Outputs:
  downloads/pinrange-icon-512.png            (512x512 Play Console icon)
  downloads/pinrange-icon-1024.png           (1024x1024 iOS AppIcon, no alpha)
  downloads/pinrange-feature-1024x500.png    (1024x500 Play feature graphic)
  pinrange-repo/app/src/main/res/mipmap-{mdpi..xxxhdpi}/ic_launcher.png,
      ic_launcher_round.png, ic_launcher_foreground.png
"""
import math
import os

import numpy as np
from PIL import Image, ImageChops, ImageDraw, ImageFilter, ImageFont

REPO = os.path.dirname(os.path.dirname(os.path.abspath(__file__)))
WS = os.path.dirname(REPO)
DOWNLOADS = os.path.join(WS, "downloads")
RES = os.path.join(REPO, "app", "src", "main", "res")

EMERALD_DEEP = (0x0D, 0x33, 0x26)
EMERALD_MID = (0x17, 0x50, 0x3D)
EMERALD_LIGHT = (0x1B, 0x5C, 0x46)
GREEN = (0x1E, 0x6A, 0x52)
GREEN_LINE = (0x8F, 0xD2, 0xB4)
GOLD = (0xD8, 0xB8, 0x6A)
GOLD_HI = (0xEB, 0xD7, 0xA2)
CHALK = (0xF8, 0xF7, 0xF2)
RED = (0xE2, 0x3B, 0x33)
RED_HI = (0xF5, 0xA3, 0x9B)
HOLE = (0x04, 0x12, 0x0C)

FONT_SERIF_BOLD = "/usr/share/fonts/truetype/liberation/LiberationSerif-Bold.ttf"
FONT_SANS_BOLD = "/usr/share/fonts/truetype/liberation/LiberationSans-Bold.ttf"
FONT_SANS = "/usr/share/fonts/truetype/liberation/LiberationSans-Regular.ttf"
FONT_CJK = "/usr/share/fonts/pickle-hwp/NotoSansCJKkr-Regular.ttf"

EMBLEM_C = 1200      # canonical emblem canvas
EMBLEM_R = 500       # disc radius inside the canonical canvas


def emerald_bg(w, h, light_xy=(0.16, 0.08)):
    """Deep emerald diagonal gradient (#17503D top-left → #0D3326 → #0A2A1F bottom-right)."""
    y, x = np.mgrid[0:h, 0:w].astype(np.float32)
    t = np.clip((x / max(1, w) * 0.45 + y / max(1, h) * 0.75), 0, 1)[..., None]
    c0 = np.array(EMERALD_LIGHT, np.float32)
    c1 = np.array(EMERALD_MID, np.float32)
    c2 = np.array((0x0A, 0x2A, 0x1F), np.float32)
    lo = np.clip(t / 0.45, 0, 1)
    hi = np.clip((t - 0.45) / 0.55, 0, 1)
    col = c0 + (c1 - c0) * lo
    col = col + (c2 - col) * hi
    img = Image.fromarray(np.clip(col, 0, 255).astype(np.uint8), "RGB").convert("RGBA")
    # soft radial light
    yy, xx = np.mgrid[0:h, 0:w].astype(np.float32)
    cx, cy = light_xy[0] * w, light_xy[1] * h
    r = np.sqrt((xx - cx) ** 2 + (yy - cy) ** 2) / (max(w, h) * 0.62)
    glow = np.clip(1.0 - r, 0, 1) ** 2 * 34.0
    glow_rgba = Image.fromarray(
        np.dstack([np.full((h, w), 248, np.uint8), np.full((h, w), 247, np.uint8),
                   np.full((h, w), 242, np.uint8), np.clip(glow, 0, 255).astype(np.uint8)]), "RGBA")
    img.alpha_composite(glow_rgba)
    return img


def emblem_canonical():
    """RGBA flagstick emblem on a 1200x1200 transparent canvas, drawn at 2× then downsampled."""
    S = 2
    C = EMBLEM_C * S
    X = Y = C / 2.0
    k = EMBLEM_C / 1200.0 * S      # 1200-space → canvas px
    layer = Image.new("RGBA", (C, C), (0, 0, 0, 0))
    d = ImageDraw.Draw(layer)

    def P(x, y):
        return (X + (x - 600) * k, Y + (y - 600) * k)

    def L(v):
        return v * k

    # ── Putting green (striped oval) ────────────────────────────────────────
    gx, gy, grx, gry = 640, 800, 430, 140
    green_layer = Image.new("RGBA", (C, C), (0, 0, 0, 0))
    gd = ImageDraw.Draw(green_layer)
    gd.ellipse([P(gx - grx, gy - gry)[0], P(gx - grx, gy - gry)[1],
                P(gx + grx, gy + gry)[0], P(gx + grx, gy + gry)[1]], fill=GREEN + (255,))
    # mowing stripes inside the green
    stripe_mask = Image.new("L", (C, C), 0)
    ImageDraw.Draw(stripe_mask).ellipse(
        [P(gx - grx, gy - gry)[0], P(gx - grx, gy - gry)[1],
         P(gx + grx, gy + gry)[0], P(gx + grx, gy + gry)[1]], fill=255)
    stripes = Image.new("RGBA", (C, C), (0, 0, 0, 0))
    sd = ImageDraw.Draw(stripes)
    stripe_h = L(34)
    y0 = P(0, gy - gry)[1]
    i = 0
    while y0 < P(0, gy + gry)[1]:
        if i % 2 == 1:
            sd.rectangle([P(gx - grx, 0)[0], y0, P(gx + grx, 0)[0], y0 + stripe_h], fill=(255, 255, 255, 30))
        y0 += stripe_h
        i += 1
    # keep the stripes only inside the ellipse: clamp the stripes' alpha by the ellipse mask
    sr, sg, sb, sa = stripes.split()
    stripes.putalpha(ImageChops.multiply(sa, stripe_mask))
    green_layer.alpha_composite(stripes)
    layer.alpha_composite(green_layer)
    d = ImageDraw.Draw(layer)
    d.ellipse([P(gx - grx, gy - gry)[0], P(gx - grx, gy - gry)[1],
               P(gx + grx, gy + gry)[0], P(gx + grx, gy + gry)[1]],
              outline=GREEN_LINE + (150,), width=int(L(7)))

    # ── HUD corner brackets (gold) ──────────────────────────────────────────
    left, top, right, bottom = 438, 140, 952, 872
    arm = 96
    sw = int(L(20))
    gold = GOLD + (255,)

    def bracket(ax, ay, bx, by):
        d.line([P(ax, ay), P(bx, by)], fill=gold, width=sw)
        r = sw / 2
        for (px, py) in (P(ax, ay), P(bx, by)):
            d.ellipse([px - r, py - r, px + r, py + r], fill=gold)

    bracket(left, top + arm, left, top)
    bracket(left, top, left + arm, top)
    bracket(right, top + arm, right, top)
    bracket(right, top, right - arm, top)
    bracket(left, bottom - arm, left, bottom)
    bracket(left, bottom, left + arm, bottom)
    bracket(right, bottom - arm, right, bottom)
    bracket(right, bottom, right - arm, bottom)

    # ── Dashed measuring line left of the pole ──────────────────────────────
    lx = 505
    yy = top + 54
    dash_on, dash_off = 16, 16
    while yy < bottom - 34:
        d.line([P(lx, yy), P(lx, min(yy + dash_on, bottom - 34))], fill=GOLD_HI + (190,), width=int(L(6)))
        yy += dash_on + dash_off

    # ── Hole ────────────────────────────────────────────────────────────────
    d.ellipse([P(625 - 110, 800 - 30)[0], P(625 - 110, 800 - 30)[1],
               P(625 + 110, 800 + 30)[0], P(625 + 110, 800 + 30)[1]],
              fill=HOLE + (255,))
    d.ellipse([P(625 - 110, 800 - 30)[0], P(625 - 110, 800 - 30)[1],
               P(625 + 110, 800 + 30)[0], P(625 + 110, 800 + 30)[1]],
              outline=CHALK + (110,), width=int(L(7)))

    # ── Flagstick pole (soft shadow + chalk pole) ───────────────────────────
    pole_x, pole_top, pole_bot = 625, 232, 800
    d.line([P(pole_x + 14, pole_bot - 4), P(pole_x + 14, pole_top + 16)], fill=(0, 0, 0, 70), width=int(L(30)))
    d.line([P(pole_x, pole_bot), P(pole_x, pole_top)], fill=CHALK + (255,), width=int(L(26)))
    # gold collar at the top of the pole
    d.line([P(pole_x, pole_top + 4), P(pole_x, pole_top + 26)], fill=GOLD + (255,), width=int(L(30)))

    # ── Red pennant ─────────────────────────────────────────────────────────
    pts = [P(pole_x + 6, pole_top - 6), P(pole_x + 300, pole_top + 92), P(pole_x + 6, pole_top + 190)]
    d.polygon(pts, fill=RED + (255,))
    # fold shading + highlight edge
    d.polygon([P(pole_x + 6, pole_top + 96), P(pole_x + 300, pole_top + 92), P(pole_x + 6, pole_top + 190)],
              fill=(0xC0, 0x2A, 0x24, 255))
    d.line([pts[0], pts[1], pts[2]], fill=RED_HI + (255,), width=int(L(7)), joint="curve")

    # ── Gold finial ─────────────────────────────────────────────────────────
    fx, fy, fr = pole_x, pole_top - 10, 30
    d.ellipse([P(fx - fr, fy - fr)[0], P(fx - fr, fy - fr)[1],
               P(fx + fr, fy + fr)[0], P(fx + fr, fy + fr)[1]], fill=GOLD_HI + (255,))
    d.ellipse([P(fx - fr, fy - fr)[0], P(fx - fr, fy - fr)[1],
               P(fx + fr, fy + fr)[0], P(fx + fr, fy + fr)[1]],
              outline=GOLD + (255,), width=int(L(8)))

    return layer.resize((EMBLEM_C, EMBLEM_C), Image.LANCZOS)


def paste_emblem(img, cx, cy, size):
    """Composites the canonical emblem (1200 canvas) centered at (cx, cy), scaled to `size` px."""
    layer = emblem_canonical()
    layer = layer.resize((max(8, int(round(size))), max(8, int(round(size)))), Image.LANCZOS)
    img.alpha_composite(layer, (int(round(cx - size / 2)), int(round(cy - size / 2))))
    return img


def make_icon(n=1024):
    img = emerald_bg(n, n).convert("RGBA")
    # thin gold frame ring for a premium badge feel
    ring = Image.new("RGBA", (n, n), (0, 0, 0, 0))
    rd = ImageDraw.Draw(ring)
    pad = n * 0.055
    rd.rounded_rectangle([pad, pad, n - pad, n - pad], radius=n * 0.20,
                         outline=GOLD + (120,), width=max(2, int(n * 0.008)))
    img.alpha_composite(ring)
    paste_emblem(img, n / 2, n / 2 + n * 0.005, n * 1.04)
    return img.convert("RGB")


def circle_alpha(img):
    w, h = img.size
    mask = Image.new("L", (w, h), 0)
    ImageDraw.Draw(mask).ellipse((0, 0, w - 1, h - 1), fill=255)
    out = img.convert("RGBA")
    out.putalpha(mask)
    return out


def make_foreground(size=1080):
    """Adaptive-icon foreground: transparent 108dp canvas; emblem inside the 66% safe zone."""
    fg = Image.new("RGBA", (size, size), (0, 0, 0, 0))
    paste_emblem(fg, size / 2, size / 2, size * 0.86)
    return fg


def make_feature():
    W, H = 1024, 500
    img = emerald_bg(W, H, light_xy=(0.2, 0.0)).convert("RGBA")

    # Left emblem
    paste_emblem(img, 196, 250, 392)

    d = ImageDraw.Draw(img)
    f_title = ImageFont.truetype(FONT_SERIF_BOLD, 78)
    f_sub = ImageFont.truetype(FONT_SANS_BOLD, 34)
    f_body = ImageFont.truetype(FONT_CJK, 22)
    f_body_b = ImageFont.truetype(FONT_SANS_BOLD, 22)
    f_small = ImageFont.truetype(FONT_SANS, 17)

    x0 = 388
    d.text((x0, 52), "PinRange", font=f_title, fill=CHALK)
    # "Pin it. Know it." with gold accent
    w1 = d.textlength("Pin it. ", font=f_sub)
    d.text((x0, 150), "Pin it. ", font=f_sub, fill=CHALK)
    d.text((x0 + w1, 150), "Know it.", font=f_sub, fill=GOLD)
    d.line((x0, 212, x0 + 96, 212), fill=GOLD, width=5)

    lines = [
        ("Flagstick photo distance", " — honest yardage range"),
        ("Slope Plays-Like", " + club suggestion from your bag"),
        ("Zoom loupe · 1 px nudge", " · 1-tap calibration · EN | KO"),
    ]
    y = 242
    for bold, rest in lines:
        d.text((x0, y), bold, font=f_body_b, fill=CHALK)
        wb = d.textlength(bold, font=f_body_b)
        d.text((x0 + wb, y), rest, font=f_body, fill=(0xA9, 0xC2, 0xB6))
        y += 42
    d.text((x0, 406), "yds ↔ m · offline · estimates only — not tournament-legal", font=f_small, fill=(0xA9, 0xC2, 0xB6))

    # Gold yardage chip top-right
    chip = "118–132 yds"
    tw = d.textlength(chip, font=f_body_b)
    d.rounded_rectangle([W - 28 - tw - 36, 56, W - 28, 100], radius=22, fill=(0x0A, 0x2A, 0x1F)
                        , outline=GOLD, width=2)
    d.text((W - 28 - tw - 18, 63), chip, font=f_body_b, fill=GOLD_HI)
    return img.convert("RGB")


def main():
    os.makedirs(DOWNLOADS, exist_ok=True)
    master = make_icon(1024)
    assert master.size == (1024, 1024)
    master.resize((512, 512), Image.LANCZOS).save(os.path.join(DOWNLOADS, "pinrange-icon-512.png"), "PNG", optimize=True)
    master.save(os.path.join(DOWNLOADS, "pinrange-icon-1024.png"), "PNG", optimize=True)

    densities = {"mdpi": (48, 108), "hdpi": (72, 162), "xhdpi": (96, 216), "xxhdpi": (144, 324), "xxxhdpi": (192, 432)}
    round_master = circle_alpha(master)
    fg_master = make_foreground(1080)
    for name, (legacy_px, fg_px) in densities.items():
        d = os.path.join(RES, f"mipmap-{name}")
        os.makedirs(d, exist_ok=True)
        master.resize((legacy_px, legacy_px), Image.LANCZOS).convert("RGB").save(os.path.join(d, "ic_launcher.png"), "PNG", optimize=True)
        round_master.resize((legacy_px, legacy_px), Image.LANCZOS).save(os.path.join(d, "ic_launcher_round.png"), "PNG", optimize=True)
        fg_master.resize((fg_px, fg_px), Image.LANCZOS).save(os.path.join(d, "ic_launcher_foreground.png"), "PNG", optimize=True)
        print(f"mipmap-{name}: ic_launcher {legacy_px}px, round {legacy_px}px, foreground {fg_px}px")

    feat = make_feature()
    feat.save(os.path.join(DOWNLOADS, "pinrange-feature-1024x500.png"), "PNG", optimize=True)
    print("downloads/pinrange-icon-512.png (512x512), pinrange-icon-1024.png, pinrange-feature-1024x500.png (1024x500)")


if __name__ == "__main__":
    main()
