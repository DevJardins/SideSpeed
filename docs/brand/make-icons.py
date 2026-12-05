#!/usr/bin/env python3
"""Generate SideSpeed 2026 obsidian-emerald lightning bolt icons, TV banner, and desktop bundles."""

from __future__ import annotations

import math
import shutil
import subprocess
import tempfile
from pathlib import Path
from PIL import Image, ImageChops, ImageDraw, ImageFilter, ImageFont

ROOT = Path(__file__).resolve().parents[2]
BRAND = ROOT / "docs" / "brand"
FONT_BOLD = BRAND / "fonts" / "PlusJakartaSans-Bold.ttf"

# Revision 5 Obsidian & Emerald-Cyan palette
OBSIDIAN_BG = (8, 12, 17, 255)        # #080C11
SURFACE_DEEP = (16, 22, 31, 255)      # #10161F
EMERALD = (52, 211, 153, 255)         # #34D399
EMERALD_BRIGHT = (134, 239, 172, 255) # #86EFAC
EMERALD_DEEP = (16, 185, 129, 255)    # #10B981
CYAN = (56, 189, 248, 255)            # #38BDF8
LOGO_TEAL = (20, 184, 166, 255)       # #14B8A6 — SsTokens.LOGO_TEAL, logo gradient deep stop
INK_PRIMARY = (238, 242, 247, 255)    # #EEF2F7

# Canonical lightning bolt vertices in 24x24 viewBox (2-facet crisp geometric silhouette)
BOLT_POINTS_24 = [
    (13.6, 2.4),
    (4.6, 13.4),
    (11.1, 13.4),
    (10.4, 21.6),
    (19.4, 10.6),
    (12.9, 10.6),
]

DENSITIES = {
    "mdpi": (48, 108),
    "hdpi": (72, 162),
    "xhdpi": (96, 216),
    "xxhdpi": (144, 324),
    "xxxhdpi": (192, 432),
}


def lerp_color(c1: tuple[int, ...], c2: tuple[int, ...], t: float) -> tuple[int, int, int, int]:
    t = max(0.0, min(1.0, t))
    return tuple(int(round(c1[i] + (c2[i] - c1[i]) * t)) for i in range(4))


def radial_glow(size: tuple[int, int], center: tuple[float, float], radius: float, color: tuple[int, int, int], max_alpha: int) -> Image.Image:
    w, h = size
    cx, cy = center
    img = Image.new("RGBA", (w, h), (0, 0, 0, 0))
    px = img.load()
    r2 = radius * radius
    for y in range(h):
        dy = y - cy
        dy2 = dy * dy
        if dy2 >= r2:
            continue
        for x in range(w):
            dx = x - cx
            d2 = dx * dx + dy2
            if d2 < r2:
                falloff = 1.0 - math.sqrt(d2) / radius
                a = int(max_alpha * (falloff ** 2.1))
                if a > 0:
                    px[x, y] = (color[0], color[1], color[2], a)
    return img


def make_obsidian_canvas(width: int, height: int) -> Image.Image:
    base = Image.new("RGBA", (width, height), OBSIDIAN_BG)
    min_dim = min(width, height)
    g1 = radial_glow((width, height), (width * 0.28, height * 0.22), min_dim * 0.85, EMERALD[:3], 42)
    g2 = radial_glow((width, height), (width * 0.78, height * 0.76), min_dim * 0.75, CYAN[:3], 24)
    out = Image.alpha_composite(base, g1)
    out = Image.alpha_composite(out, g2)
    return out


def render_bolt_rgba(size: int, pad_ratio: float = 0.0) -> Image.Image:
    """Render 4x supersampled gradient-sheen lightning bolt centered in a `size x size` RGBA image."""
    ss = max(size * 4, 256)
    usable = ss * (1.0 - 2.0 * pad_ratio)
    offset = ss * pad_ratio

    pts = [(offset + (px / 24.0) * usable, offset + (py / 24.0) * usable) for px, py in BOLT_POINTS_24]

    # Mask from supersampled polygon
    mask = Image.new("L", (ss, ss), 0)
    ImageDraw.Draw(mask).polygon(pts, fill=255)

    # Diagonal emerald-to-cyan sheen gradient across the bolt
    grad = Image.new("RGBA", (ss, ss), (0, 0, 0, 0))
    gpx = grad.load()
    for y in range(ss):
        ty = y / max(1, ss - 1)
        row_c = lerp_color(EMERALD_BRIGHT, EMERALD, ty * 1.15)
        if ty > 0.65:
            row_c = lerp_color(row_c, LOGO_TEAL, (ty - 0.65) / 0.35 * 0.45)
        for x in range(ss):
            gpx[x, y] = row_c

    bolt = Image.new("RGBA", (ss, ss), (0, 0, 0, 0))
    bolt.paste(grad, (0, 0), mask)

    # Subtle ambient emerald halo behind bolt
    glow = Image.new("RGBA", (ss, ss), (EMERALD[0], EMERALD[1], EMERALD[2], 95))
    glow_layer = Image.new("RGBA", (ss, ss), (0, 0, 0, 0))
    glow_layer.paste(glow, (0, 0), mask)
    glow_layer = glow_layer.filter(ImageFilter.GaussianBlur(radius=ss * 0.055))

    composed = Image.alpha_composite(glow_layer, bolt)
    return composed.resize((size, size), Image.Resampling.LANCZOS)


def render_badge_icon(size: int, margin_ratio: float = 0.06, full_bleed: bool = False) -> Image.Image:
    """Render the obsidian squircle badge with subtle emerald border and centered bolt."""
    ss = max(size * 4, 256)
    canvas = Image.new("RGBA", (ss, ss), (0, 0, 0, 0))

    if full_bleed:
        bg = make_obsidian_canvas(ss, ss)
        bolt = render_bolt_rgba(ss, pad_ratio=0.14)
        out = Image.alpha_composite(bg, bolt)
        return out.resize((size, size), Image.Resampling.LANCZOS)

    m = int(round(ss * margin_ratio))
    box = [m, m, ss - m, ss - m]
    bw = ss - 2 * m
    radius = int(round(bw * 0.235))

    squircle_mask = Image.new("L", (ss, ss), 0)
    ImageDraw.Draw(squircle_mask).rounded_rectangle(box, radius=radius, fill=255)

    inner_bg = make_obsidian_canvas(ss, ss)
    badge = Image.new("RGBA", (ss, ss), (0, 0, 0, 0))
    badge.paste(inner_bg, (0, 0), squircle_mask)

    # Subtle inner border highlight
    stroke_w = max(2, int(round(ss * 0.016)))
    ImageDraw.Draw(badge).rounded_rectangle(
        box,
        radius=radius,
        outline=(52, 211, 153, 72),
        width=stroke_w,
    )

    bolt_size = int(round(bw * 0.72))
    bolt = render_bolt_rgba(bolt_size, pad_ratio=0.04)
    offset = (ss - bolt_size) // 2
    bolt_layer = Image.new("RGBA", (ss, ss), (0, 0, 0, 0))
    bolt_layer.paste(bolt, (offset, offset), bolt)

    canvas = Image.alpha_composite(badge, bolt_layer)
    return canvas.resize((size, size), Image.Resampling.LANCZOS)


def render_tv_banner(width: int = 640, height: int = 360) -> Image.Image:
    """Render xhdpi (320x180dp) Android TV home screen banner."""
    scale = 2
    sw, sh = width * scale, height * scale
    bg = make_obsidian_canvas(sw, sh)

    badge_size = int(round(sh * 0.34))
    font_size = int(round(sh * 0.175))
    gap_badge_text = int(round(sw * 0.028))

    probe = ImageDraw.Draw(bg)

    def measure(b_size: int, f_size: int, gap: int) -> tuple[ImageFont.FreeTypeFont, tuple[int, int, int, int], float, int]:
        f = ImageFont.truetype(str(FONT_BOLD), f_size)
        box = probe.textbbox((0, 0), "SideSpeed", font=f)
        adv = probe.textlength("Side", font=f)
        w = b_size + gap + (box[2] - box[0])
        return f, box, adv, w

    font, full_box, side_adv, total_w = measure(badge_size, font_size, gap_badge_text)
    max_lockup_w = int(round(sw * 0.80))
    if total_w > max_lockup_w:
        shrink = max_lockup_w / total_w
        badge_size = max(1, int(round(badge_size * shrink)))
        font_size = max(1, int(round(font_size * shrink)))
        gap_badge_text = max(1, int(round(gap_badge_text * shrink)))
        font, full_box, side_adv, total_w = measure(badge_size, font_size, gap_badge_text)

    badge = render_badge_icon(badge_size, margin_ratio=0.04, full_bleed=False)

    start_x = (sw - total_w) // 2
    badge_y = (sh - badge_size) // 2
    bg.paste(badge, (start_x, badge_y), badge)

    text_x = start_x + badge_size + gap_badge_text
    text_h = full_box[3] - full_box[1]
    text_y = (sh - text_h) // 2 - full_box[1]

    draw = ImageDraw.Draw(bg)
    origin_x = text_x - full_box[0]
    draw.text((origin_x, text_y), "Side", font=font, fill=INK_PRIMARY)
    draw.text((origin_x + side_adv, text_y), "Speed", font=font, fill=EMERALD)

    return bg.resize((width, height), Image.Resampling.LANCZOS).convert("RGB")


def generate_icns(master_rgba: Image.Image, out_path: Path) -> None:
    specs = [
        ("icon_16x16.png", 16),
        ("icon_16x16@2x.png", 32),
        ("icon_32x32.png", 32),
        ("icon_32x32@2x.png", 64),
        ("icon_128x128.png", 128),
        ("icon_128x128@2x.png", 256),
        ("icon_256x256.png", 256),
        ("icon_256x256@2x.png", 512),
        ("icon_512x512.png", 512),
        ("icon_512x512@2x.png", 1024),
    ]
    with tempfile.TemporaryDirectory() as tmp:
        iconset = Path(tmp) / "SideSpeed.iconset"
        iconset.mkdir()
        for name, px in specs:
            master_rgba.resize((px, px), Image.Resampling.LANCZOS).save(iconset / name, "PNG")
        subprocess.run(
            ["iconutil", "-c", "icns", str(iconset), "-o", str(out_path)],
            check=True,
        )


def main() -> None:
    if not FONT_BOLD.exists():
        raise FileNotFoundError(f"Missing font {FONT_BOLD}")

    # 1. Master 1024x1024 brand mark
    master_square = render_badge_icon(1024, full_bleed=True)
    master_square.convert("RGB").save(BRAND / "sidespeed-logo-2026.png", "PNG", optimize=True)

    # Squircle badge master for Desktop icons & Linux/Windows
    badge_1024 = render_badge_icon(1024, margin_ratio=0.06, full_bleed=False)

    # 2. Android TV + Companion Android mipmaps
    android_targets = [
        ROOT / "app" / "src" / "main" / "res",
        ROOT / "companion-android" / "src" / "main" / "res",
    ]
    for density, (legacy_px, adaptive_px) in DENSITIES.items():
        legacy = render_badge_icon(legacy_px, full_bleed=True).convert("RGB")
        # Android adaptive foreground puts safe logo inside central 66/108 area (~61%): pad_ratio ~ 0.24
        fg = render_bolt_rgba(adaptive_px, pad_ratio=0.25)
        for res_dir in android_targets:
            d = res_dir / f"mipmap-{density}"
            d.mkdir(parents=True, exist_ok=True)
            legacy.save(d / "ic_sidespeed.png", "PNG", optimize=True)
            fg.save(d / "ic_sidespeed_foreground.png", "PNG", optimize=True)

    # 3. Android TV / Fire TV banner (xhdpi 640x360). Named tv_banner so Fire OS
    # cannot keep a cached copy of the previous drawable/banner resource.
    banner_dir = ROOT / "app" / "src" / "main" / "res" / "drawable-xhdpi"
    banner_dir.mkdir(parents=True, exist_ok=True)
    render_tv_banner(640, 360).save(banner_dir / "tv_banner.png", "PNG", optimize=True)

    # 4. Desktop icons + tray
    icons_dir = ROOT / "companion-desktop" / "src" / "main" / "resources" / "icons"
    icons_dir.mkdir(parents=True, exist_ok=True)
    badge_1024.resize((512, 512), Image.Resampling.LANCZOS).save(icons_dir / "app.png", "PNG", optimize=True)
    badge_1024.save(
        icons_dir / "app.ico",
        format="ICO",
        sizes=[(16, 16), (24, 24), (32, 32), (48, 48), (64, 64), (128, 128), (256, 256)],
    )
    if shutil.which("iconutil"):
        generate_icns(badge_1024, icons_dir / "app.icns")

    # Menu bar / system tray icon: crisp high-contrast squircle badge at 64x64 RGBA
    tray = render_badge_icon(64, margin_ratio=0.06, full_bleed=False)
    tray.save(ROOT / "companion-desktop" / "src" / "main" / "resources" / "tray.png", "PNG", optimize=True)

    print("Generated all SideSpeed 2026 lightning-bolt brand assets.")


if __name__ == "__main__":
    main()
