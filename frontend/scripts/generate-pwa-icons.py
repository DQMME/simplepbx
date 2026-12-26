#!/usr/bin/env python3
"""Generate crisp, deterministic PWA and favicon icons for SimplePBX."""

from pathlib import Path
from PIL import Image, ImageDraw

BG_COLOR = (17, 17, 19, 255)      # #111113
BORDER_COLOR = (39, 39, 42, 255)  # #27272A
FG_WHITE = (250, 250, 250, 255)   # #FAFAFA
FG_EMERALD = (16, 185, 129, 255)  # #10B981

PUBLIC_DIR = Path(__file__).resolve().parent.parent / "public"
ICONS_DIR = PUBLIC_DIR / "icons"

SUPERSAMPLE = 4
GRID = 64.0


def render_icon(size: int, rounded: bool, opaque: bool) -> Image.Image:
    """Render the SimplePBX switchboard duplex mark onto a supersampled canvas."""
    scale = (size * SUPERSAMPLE) / GRID
    px = size * SUPERSAMPLE

    canvas_mode = "RGBA"
    base_fill = BG_COLOR if opaque else (0, 0, 0, 0)
    img = Image.new(canvas_mode, (px, px), base_fill)
    draw = ImageDraw.Draw(img)

    if rounded:
        stroke_w = max(1, round(1.25 * scale))
        inset = stroke_w / 2.0
        draw.rounded_rectangle(
            [inset, inset, px - inset, px - inset],
            radius=15.0 * scale,
            fill=BG_COLOR,
            outline=BORDER_COLOR,
            width=stroke_w,
        )
    elif not opaque:
        draw.rectangle([0, 0, px, px], fill=BG_COLOR)

    # Top-left white pill: x=15, y=20, w=21, h=8, rx=4
    draw.rounded_rectangle(
        [15.0 * scale, 20.0 * scale, 36.0 * scale, 28.0 * scale],
        radius=4.0 * scale,
        fill=FG_WHITE,
    )

    # Top-right emerald active node: cx=44.75, cy=24, r=4.25
    r = 4.25 * scale
    draw.ellipse(
        [44.75 * scale - r, 24.0 * scale - r, 44.75 * scale + r, 24.0 * scale + r],
        fill=FG_EMERALD,
    )

    # Bottom-left white node: cx=19.25, cy=40, r=4.25
    draw.ellipse(
        [19.25 * scale - r, 40.0 * scale - r, 19.25 * scale + r, 40.0 * scale + r],
        fill=FG_WHITE,
    )

    # Bottom-right white pill: x=28, y=36, w=21, h=8, rx=4
    draw.rounded_rectangle(
        [28.0 * scale, 36.0 * scale, 49.0 * scale, 44.0 * scale],
        radius=4.0 * scale,
        fill=FG_WHITE,
    )

    resized = img.resize((size, size), resample=Image.Resampling.LANCZOS)
    if opaque:
        return resized.convert("RGB")
    return resized


def main() -> None:
    ICONS_DIR.mkdir(parents=True, exist_ok=True)

    render_icon(192, rounded=True, opaque=False).save(ICONS_DIR / "icon-192.png", format="PNG", optimize=True)
    render_icon(512, rounded=True, opaque=False).save(ICONS_DIR / "icon-512.png", format="PNG", optimize=True)

    render_icon(192, rounded=False, opaque=True).save(ICONS_DIR / "icon-maskable-192.png", format="PNG", optimize=True)
    render_icon(512, rounded=False, opaque=True).save(ICONS_DIR / "icon-maskable-512.png", format="PNG", optimize=True)

    render_icon(180, rounded=False, opaque=True).save(PUBLIC_DIR / "apple-touch-icon.png", format="PNG", optimize=True)

    # Multi-size favicon.ico from a 256px supersampled rounded RGBA render
    ico_master = render_icon(256, rounded=True, opaque=False)
    ico_master.save(
        PUBLIC_DIR / "favicon.ico",
        format="ICO",
        sizes=[(16, 16), (32, 32), (48, 48)],
    )

    print("Generated SimplePBX icons successfully:")
    for path in [
        PUBLIC_DIR / "favicon.ico",
        PUBLIC_DIR / "apple-touch-icon.png",
        ICONS_DIR / "icon-192.png",
        ICONS_DIR / "icon-512.png",
        ICONS_DIR / "icon-maskable-192.png",
        ICONS_DIR / "icon-maskable-512.png",
    ]:
        with Image.open(path) as im:
            print(f"  {path.relative_to(PUBLIC_DIR)}: {im.size} {im.mode} ({path.stat().st_size} bytes)")


if __name__ == "__main__":
    main()
