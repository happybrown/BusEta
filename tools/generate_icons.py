#!/usr/bin/env python3
"""BusEta (버스에타) launcher icon generator.

Source art: downloads/bus_alert_icons/bus04_bell_v2_01_deep_amber.png (v0.5.1,
enlarged deep-amber glass bell). Override with env BUSETA_ICON_SRC / argv[1].
Produces adaptive icon foreground art (432x432, safe-zone fitted, edge-clamped
seamless gradient padding), legacy mipmap PNGs, updates
@color/ic_launcher_background in values/colors.xml, and writes a preview sheet.
Pure Pillow + NumPy.
"""
import os, sys, math, re
import numpy as np
from PIL import Image, ImageDraw, ImageFilter, ImageFont

HERE = os.path.dirname(os.path.abspath(__file__))
REPO = os.path.dirname(HERE)
WORKSPACE = os.path.dirname(REPO)
SRC = os.environ.get(
    "BUSETA_ICON_SRC",
    os.path.join(WORKSPACE, "downloads/bus_alert_icons/bus04_bell_v2_01_deep_amber.png"),
)
RES = os.path.join(REPO, "app/src/main/res")
PREVIEW = os.environ.get(
    "BUSETA_ICON_PREVIEW",
    os.path.join(WORKSPACE, "downloads/bus_alert_icons/preview_bus04_bell_v2_01_adaptive.png"),
)
TITLE = os.environ.get(
    "BUSETA_ICON_TITLE",
    "버스에타 (BusEta) 런처 아이콘 — v0.5.1 · 딥 앰버 큰 유리 종 (deep-amber bell)",
)

CANVAS = 432          # adaptive foreground layer px (108dp @ xxxhdpi)
SAFE_R = 124          # safe circle radius inside fg canvas (66dp safe = 132px, keep 8px margin)
LEGACY_R = 186        # content radius for legacy full-bleed icon (out of 216 half-size)


def load_source():
    im = Image.open(SRC).convert("RGB")
    return np.asarray(im).astype(np.float32)


def content_mask(arr):
    """Strong content (bus + bell) = pixels that differ from the smooth light backdrop."""
    # local background estimate: heavy gaussian blur of the whole image
    pil = Image.fromarray(arr.astype(np.uint8))
    bg = np.asarray(pil.filter(ImageFilter.GaussianBlur(60))).astype(np.float32)
    diff = np.abs(arr - bg).max(axis=2)
    # also catch saturated amber glow / dark glass
    lum = arr.mean(axis=2)
    sat = arr.max(axis=2) - arr.min(axis=2)
    m = (diff > 18) | (lum < 175) | (sat > 40)
    return m


def minimal_enclosing_center(mask):
    ys, xs = np.nonzero(mask)
    cx, cy = (xs.min() + xs.max()) / 2.0, (ys.min() + ys.max()) / 2.0
    # refine center to minimise max distance (a few iterations of farthest-point refinement)
    pts = np.stack([xs, ys], axis=1).astype(np.float32)
    # subsample for speed
    if len(pts) > 60000:
        idx = np.linspace(0, len(pts) - 1, 60000).astype(int)
        pts = pts[idx]
    c = np.array([cx, cy], dtype=np.float32)
    for _ in range(40):
        d = np.linalg.norm(pts - c, axis=1)
        i = int(d.argmax())
        far = pts[i]
        c = c + (far - c) * 0.06
    d = np.linalg.norm(pts - c, axis=1).max()
    return float(c[0]), float(c[1]), float(d)


def render_layer(arr, src_center, src_radius, canvas, out_radius, bg_fill=None):
    """Scale source so content (src_center, src_radius) fits out_radius on canvas.
    Coordinates outside source are edge-clamped -> seamless gradient extension."""
    h, w, _ = arr.shape
    s = out_radius / src_radius
    cc = canvas / 2.0
    # inverse affine: src = (dst - cc)/s + src_center
    xs = (np.arange(canvas, dtype=np.float32) + 0.5 - cc) / s + src_center[0] - 0.5
    ys = (np.arange(canvas, dtype=np.float32) + 0.5 - cc) / s + src_center[1] - 0.5
    xg, yg = np.meshgrid(xs, ys)
    xg = np.clip(xg, 0, w - 1.001)
    yg = np.clip(yg, 0, h - 1.001)
    x0 = np.floor(xg).astype(np.int32); y0 = np.floor(yg).astype(np.int32)
    fx = (xg - x0)[..., None]; fy = (yg - y0)[..., None]
    x1 = np.minimum(x0 + 1, w - 1); y1 = np.minimum(y0 + 1, h - 1)
    out = (arr[y0, x0] * (1 - fx) * (1 - fy) + arr[y0, x1] * fx * (1 - fy) +
           arr[y1, x0] * (1 - fx) * fy + arr[y1, x1] * fx * fy)
    return out


def mask_shape(size, shape, ss=4):
    """Return anti-aliased mask L image for 'rounded' | 'squircle' | 'circle'."""
    S = size * ss
    m = Image.new("L", (S, S), 0)
    d = ImageDraw.Draw(m)
    if shape == "circle":
        d.ellipse([0, 0, S - 1, S - 1], fill=255)
    elif shape == "rounded":
        d.rounded_rectangle([0, 0, S - 1, S - 1], radius=int(S * 0.225), fill=255)
    elif shape == "squircle":
        # superellipse |x|^n + |y|^n = 1 with n=4.2
        n = 4.2
        yy, xx = np.mgrid[0:S, 0:S].astype(np.float32)
        x = (xx + 0.5) / S * 2 - 1; y = (yy + 0.5) / S * 2 - 1
        r = (np.abs(x) ** n + np.abs(y) ** n) ** (1.0 / n)
        # soft edge
        a = np.clip((1.0 - r) / (2.0 / S) + 0.5, 0, 1)
        return Image.fromarray((a * 255).astype(np.uint8)).resize((size, size), Image.LANCZOS)
    m = m.resize((size, size), Image.LANCZOS)
    return m


def compose_icon(art_img, out_size, shape, crop_frac=72 / 108):
    """Adaptive icon rendered at out_size: take center crop_frac of the 432 art, mask shape."""
    W = art_img.size[0]
    inner = int(round(W * crop_frac))
    off = (W - inner) // 2
    crop = art_img.crop((off, off, off + inner, off + inner))
    # supersample
    ss = 4
    big = crop.resize((out_size * ss, out_size * ss), Image.LANCZOS)
    mask = mask_shape(out_size * ss, shape, ss=1)
    if shape == "squircle":
        mask = mask_shape(out_size, shape)
        mask = mask.resize((out_size * ss, out_size * ss), Image.LANCZOS)
    rgba = big.convert("RGBA")
    rgba.putalpha(mask)
    return rgba.resize((out_size, out_size), Image.LANCZOS)


def main():
    arr = load_source()
    cm = content_mask(arr)
    cx, cy, rad = minimal_enclosing_center(cm)
    print(f"content center=({cx:.1f},{cy:.1f}) radius={rad:.1f} of 1024")
    ys, xs = np.nonzero(cm)
    print(f"content bbox x=[{xs.min()},{xs.max()}] y=[{ys.min()},{ys.max()}]")

    # ── adaptive foreground art 432x432 ──
    fg = render_layer(arr, (cx, cy), rad, CANVAS, SAFE_R)
    fg_img = Image.fromarray(np.clip(fg, 0, 255).astype(np.uint8), "RGB")
    os.makedirs(os.path.join(RES, "drawable-nodpi"), exist_ok=True)
    fg_path = os.path.join(RES, "drawable-nodpi/ic_launcher_fg_art.png")
    fg_img.save(fg_path, optimize=True)

    # background color: average of fg outer ring (radius >= 200)
    a = np.asarray(fg_img).astype(np.float32)
    yy, xx = np.mgrid[0:CANVAS, 0:CANVAS]
    rr = np.hypot(xx - CANVAS / 2 + 0.5, yy - CANVAS / 2 + 0.5)
    ring = a[rr >= 205]
    bg = ring.mean(axis=0)
    bg_hex = "#%02X%02X%02X" % tuple(int(round(v)) for v in bg)
    print("launcher bg", bg_hex, bg.round(1))
    update_colors_xml(bg_hex)

    # ── legacy full-bleed art (content bigger for standalone PNG icons) ──
    legacy = render_layer(arr, (cx, cy), rad, 864, LEGACY_R * 2, )
    legacy_img = Image.fromarray(np.clip(legacy, 0, 255).astype(np.uint8), "RGB")

    mip = {"mdpi": 48, "hdpi": 72, "xhdpi": 96, "xxhdpi": 144, "xxxhdpi": 192}
    for dpi, px in mip.items():
        d = os.path.join(RES, f"mipmap-{dpi}")
        os.makedirs(d, exist_ok=True)
        # rounded square
        ss = 4
        big = legacy_img.resize((px * ss, px * ss), Image.LANCZOS)
        for name, shape in (("ic_launcher", "rounded"), ("ic_launcher_round", "circle")):
            mk = mask_shape(px * ss, shape, ss=1) if shape != "squircle" else None
            if shape == "circle":
                S = px * ss
                mk = Image.new("L", (S, S), 0)
                ImageDraw.Draw(mk).ellipse([0, 0, S - 1, S - 1], fill=255)
            elif shape == "rounded":
                S = px * ss
                mk = Image.new("L", (S, S), 0)
                ImageDraw.Draw(mk).rounded_rectangle([0, 0, S - 1, S - 1], radius=int(S * 0.225), fill=255)
            rgba = big.convert("RGBA"); rgba.putalpha(mk)
            rgba.resize((px, px), Image.LANCZOS).save(os.path.join(d, f"{name}.png"), optimize=True)
    print("mipmaps written")

    # ── adaptive XMLs point to fg art and @color/ic_launcher_background ──
    anydpi = os.path.join(RES, "mipmap-anydpi-v26")
    os.makedirs(anydpi, exist_ok=True)
    xml = """<?xml version="1.0" encoding="utf-8"?>
<adaptive-icon xmlns:android="http://schemas.android.com/apk/res/android">
    <background android:drawable="@color/ic_launcher_background" />
    <foreground android:drawable="@drawable/ic_launcher_fg_art" />
</adaptive-icon>
"""
    for n in ("ic_launcher.xml", "ic_launcher_round.xml"):
        with open(os.path.join(anydpi, n), "w") as f:
            f.write(xml)
    # also monochrome (themed icons, Android 13+) using a vector silhouette generated below
    print("bg_hex", bg_hex)

    # ── preview sheet ──
    make_preview(fg_img, bg_hex, legacy_img)


def update_colors_xml(bg_hex):
    """Match @color/ic_launcher_background in values/colors.xml to the art's outer gradient."""
    path = os.path.join(RES, "values/colors.xml")
    with open(path, encoding="utf-8") as f:
        xml = f.read()
    new = re.sub(
        r'(<color name="ic_launcher_background">)#[0-9A-Fa-f]{6}(</color>)',
        rf"\g<1>{bg_hex}\g<2>",
        xml,
    )
    if new != xml:
        with open(path, "w", encoding="utf-8") as f:
            f.write(new)
        print("colors.xml ic_launcher_background ->", bg_hex)
    else:
        print("colors.xml ic_launcher_background already", bg_hex)


def make_preview(fg_img, bg_hex, legacy_img):
    from PIL import ImageFont
    W, H = 1400, 920
    sheet = Image.new("RGB", (W, H), "#FFFFFF")
    d = ImageDraw.Draw(sheet)
    font_path = "/usr/share/fonts/pickle-hwp/NotoSansCJKkr-Regular.ttf"
    try:
        F_TITLE = ImageFont.truetype(font_path, 20)
        F_SUB = ImageFont.truetype(font_path, 14)
        F_SMALL = ImageFont.truetype(font_path, 13)
    except Exception:
        F_TITLE = F_SUB = F_SMALL = ImageFont.load_default()

    def panel(x0, y0, w, h, top, bottom, title, subtitle, dark):
        g = np.linspace(0, 1, h)[:, None]
        c0 = np.array([int(top[i:i+2], 16) for i in (1, 3, 5)], dtype=np.float32)
        c1 = np.array([int(bottom[i:i+2], 16) for i in (1, 3, 5)], dtype=np.float32)
        col = (c0[None, None, :] * (1 - g)[..., None] + c1[None, None, :] * g[..., None])
        col = np.repeat(col, w, axis=1)
        sheet.paste(Image.fromarray(col.astype(np.uint8)), (x0, y0))
        d.rounded_rectangle([x0, y0, x0 + w - 1, y0 + h - 1], radius=28, outline="#C8D3E0" if not dark else "#2A3544", width=2)
        d.text((x0 + 24, y0 + 16), title, font=F_TITLE, fill="#101828" if not dark else "#E8F0FA")
        d.text((x0 + 24, y0 + 44), subtitle, font=F_SUB, fill="#5B6B82" if not dark else "#8B9BB0")

    panel(40, 78, 640, 700, "#EEF3FA", "#DDE8F5", "라이트 홈 화면 · Light", "적응형 아이콘 마스크 미리보기 (rounded-square / squircle / circle)", False)
    panel(720, 78, 640, 700, "#0B1119", "#1B2838", "다크 홈 화면 · Dark", "런처 마스크에 따라 자동으로 잘려 보입니다", True)

    shapes = [("rounded", "rounded-square"), ("squircle", "squircle"), ("circle", "circle")]
    for pi, (px0, py0, dark) in enumerate([(40, 78, False), (720, 78, True)]):
        x = px0 + 40
        for shape, label in shapes:
            ic = compose_icon(fg_img, 128, shape)
            sheet.paste(ic, (x, py0 + 96), ic)
            d.text((x + 12, py0 + 232), label, font=F_SMALL, fill="#344054" if not dark else "#C0CCDA")
            x += 190
        sizes = [96, 72, 48]
        for row_i, (shape, label) in enumerate(shapes):
            x = px0 + 40
            y = py0 + 290 + row_i * 128
            for s in sizes:
                ic = compose_icon(fg_img, s, shape)
                sheet.paste(ic, (x, y), ic)
                x += s + 24
            d.text((x + 12, y + 30), f"{label}: 96 / 72 / 48 px", font=F_SMALL, fill="#344054" if not dark else "#C0CCDA")

    d.text((60, 26), TITLE, font=F_TITLE, fill="#101828")
    # legacy full-bleed icons strip
    y = 806
    x = 60
    d.text((x, y - 8), "Legacy mipmap PNG (full-bleed):", font=F_SMALL, fill="#344054")
    x += 230
    for shape in ("rounded", "circle"):
        ss = 4
        px = 72
        big = legacy_img.resize((px * ss, px * ss), Image.LANCZOS)
        mk = Image.new("L", (px * ss, px * ss), 0)
        if shape == "circle":
            ImageDraw.Draw(mk).ellipse([0, 0, px * ss - 1, px * ss - 1], fill=255)
        else:
            ImageDraw.Draw(mk).rounded_rectangle([0, 0, px * ss - 1, px * ss - 1], radius=int(px * ss * 0.225), fill=255)
        rgba = big.convert("RGBA"); rgba.putalpha(mk)
        ic = rgba.resize((px, px), Image.LANCZOS)
        sheet.paste(ic, (x, y), ic)
        d.text((x + 84, y + 26), f"ic_launcher / ic_launcher_round ({shape}) 48–192px", font=F_SMALL, fill="#344054")
        x += 420
    d.text((60, y + 92), f"adaptive background @color/ic_launcher_background = {bg_hex}  ·  foreground: drawable-nodpi/ic_launcher_fg_art.png (432×432, safe-zone fitted, edge-clamped gradient padding)", font=F_SMALL, fill="#5B6B82")
    sheet.save(PREVIEW, optimize=True)
    print("preview ->", PREVIEW)


if __name__ == "__main__":
    if len(sys.argv) > 1:
        SRC = sys.argv[1]
    if len(sys.argv) > 2:
        PREVIEW = sys.argv[2]
    main()
