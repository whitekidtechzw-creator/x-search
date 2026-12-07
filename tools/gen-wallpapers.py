#!/usr/bin/env python3
"""Draws the 24 wallpapers bundled in the app (8 styles x 3 colour sets), all original, made by this script.
Output: android/app/src/main/assets/wp/w01..w24.webp (1080x2340) and t01..t24.webp (small previews for the picker).
Run:  python3 tools/gen-wallpapers.py      needs: pip install pillow numpy scipy"""
import os, math
import numpy as np
from PIL import Image, ImageDraw, ImageFilter
from scipy.spatial import Delaunay

W, H = 1080, 2340
OUT = os.path.join(os.path.dirname(__file__), '..', 'android', 'app', 'src', 'main', 'assets', 'wp')
os.makedirs(OUT, exist_ok=True)
PALS = [  # dark -> bright
    ['#041425', '#0b3b66', '#1d7fa8', '#7fd6e0'],   # ocean
    ['#1a0b2e', '#5a1a5e', '#e0457b', '#ffb26b'],   # sunset
    ['#04130f', '#0c3b2e', '#2f8f5b', '#c8f08f'],   # forest
]
def rgb(h): return np.array([int(h[i:i + 2], 16) for i in (1, 3, 5)], dtype=np.float32) / 255
def ramp(t, pal):
    """t in 0..1 (any shape) -> colors along the palette"""
    cols = np.stack([rgb(c) for c in pal]); xs = np.linspace(0, 1, len(pal))
    t = np.clip(t, 0, 1)
    return np.stack([np.interp(t, xs, cols[:, k]) for k in range(3)], -1)
def smooth(rng, scale, shape=(H, W)):
    """smooth random field 0..1: random grid blown up with a bicubic filter"""
    gh, gw = max(2, int(shape[0] / scale)), max(2, int(shape[1] / scale))
    a = rng.random((gh, gw)).astype(np.float32)
    im = Image.fromarray(a).resize((shape[1], shape[0]), Image.BICUBIC)
    r = np.asarray(im, dtype=np.float32)
    return (r - r.min()) / (r.max() - r.min() + 1e-9)
def fractal(rng, base=700, octaves=6):
    out = np.zeros((H, W), np.float32); amp = 1; tot = 0
    for o in range(octaves):
        out += amp * smooth(rng, base / (2 ** o)); tot += amp; amp *= 0.5
    out /= tot
    return (out - out.min()) / (out.max() - out.min())
Y, X = np.mgrid[0:H, 0:W].astype(np.float32)
def stars(img, rng, n, maxr=1.8):
    im = Image.fromarray((np.clip(img, 0, 1) * 255).astype(np.uint8)); d = ImageDraw.Draw(im, 'RGBA')
    for _ in range(n):
        x, y, r, a = rng.random() * W, rng.random() * H * 0.8, 0.5 + rng.random() * maxr, int(80 + rng.random() * 175)
        d.ellipse([x - r, y - r, x + r, y + r], fill=(255, 255, 255, a))
    return np.asarray(im.filter(ImageFilter.GaussianBlur(0.6)), dtype=np.float32) / 255

def aurora(rng, pal):
    sky = ramp((Y / H) ** 1.6 * 0.35, pal)
    img = sky.copy()
    for i in range(5):
        f, ph = 0.0016 + rng.random() * 0.002, rng.random() * 6.28
        warp = (smooth(rng, 500) - 0.5) * 360
        cy = H * (0.22 + i * 0.1) + 140 * np.sin(X * f + ph) + warp
        wd = 70 + rng.random() * 90
        band = np.exp(-((Y - cy) / wd) ** 2)
        streak = 0.55 + 0.45 * smooth(rng, 40, (H, W)) ** 2
        col = ramp(0.45 + 0.5 * (i / 4), pal)
        img += (band * streak * (0.55 - i * 0.06))[..., None] * col
    return stars(np.clip(img, 0, 1), rng, 260)
def mesh(rng, pal):
    pts = [(rng.random() * W, rng.random() * H) for _ in range(6)]
    cols = [ramp(rng.random(), pal) for _ in pts]
    wsum = np.zeros((H, W), np.float32); acc = np.zeros((H, W, 3), np.float32)
    for (px, py), c in zip(pts, cols):
        w = np.exp(-(((X - px) ** 2 + (Y - py) ** 2) / (2 * (520 ** 2))))
        w = w ** 1.4; wsum += w; acc += w[..., None] * c
    return np.clip(acc / (wsum[..., None] + 1e-6), 0, 1) * 0.92
def ridges(rng, pal, layers, sun=True, soft=1.0):
    sky = ramp(0.25 + 0.75 * (1 - Y / H) ** 1.2, pal) * 0.95
    img = sky.copy()
    if sun:
        sx, sy = W * (0.3 + rng.random() * 0.4), H * (0.28 + rng.random() * 0.1)
        d = np.sqrt((X - sx) ** 2 + (Y - sy) ** 2)
        img += np.exp(-(d / 260) ** 2)[..., None] * rgb('#ffffff') * 0.55
        img = np.where((d < 95)[..., None], np.clip(rgb('#fffbe8') * 1.0, 0, 1), img)
    for i in range(layers):
        base = H * (0.42 + 0.5 * i / layers)
        y = base + sum((70 - i * 6) / (k + 1) * np.sin(X * (0.0035 * (k + 1) * soft) + rng.random() * 6.28) for k in range(4))
        shade = ramp(0.05 + 0.16 * (layers - i) / layers + 0.0, pal)
        haze = 1 - i / layers
        col = shade * (0.35 + 0.65 * (i / layers)) + sky.mean() * 0.0
        mask = ((Y > y[0:1, :]) * 255).astype(np.uint8)
        mask = np.asarray(Image.fromarray(mask).filter(ImageFilter.GaussianBlur(1.2)), dtype=np.float32) / 255
        img = img * (1 - mask[..., None]) + (col * 0.9 + 0.1 * ramp(0.5, pal) * haze)[None, None, :] * mask[..., None]
    return img
def dunes(rng, pal): return ridges(rng, pal, 6, True, 0.9)
def hills(rng, pal): return ridges(rng, pal, 8, True, 1.4)
def topo(rng, pal):
    n = fractal(rng, 900, 5)
    bg = ramp(0.08 + 0.35 * n, pal)
    lines = np.abs(((n * 26) % 1.0) - 0.5)
    mask = np.clip(1 - lines / 0.035, 0, 1)
    bold = np.clip(1 - np.abs(((n * 26 / 5) % 1.0) - 0.5) / 0.012, 0, 1) * 0.5
    c = ramp(0.85, pal)
    return np.clip(bg + (mask * 0.35 + bold)[..., None] * c, 0, 1)
def lowpoly(rng, pal):
    step = 150
    pts = [(x + rng.uniform(-45, 45), y + rng.uniform(-45, 45)) for y in range(-step, H + 2 * step, step) for x in range(-step, W + 2 * step, step)]
    tri = Delaunay(np.array(pts)); im = Image.new('RGB', (W, H)); d = ImageDraw.Draw(im)
    g = smooth(rng, 800)
    for t in tri.simplices:
        p = np.array([pts[i] for i in t]); cx, cy = p.mean(0)
        v = 0.12 + 0.55 * (1 - cy / H) * 0.6 + 0.3 * g[int(np.clip(cy, 0, H - 1)), int(np.clip(cx, 0, W - 1))] + rng.uniform(-0.07, 0.07)
        c = (ramp(v, pal) * 255).astype(np.uint8)
        d.polygon([tuple(q) for q in p], fill=tuple(int(k) for k in c))
    return np.asarray(im, dtype=np.float32) / 255
def bokeh(rng, pal):
    img = ramp(0.04 + 0.28 * (1 - Y / H) ** 1.5, pal)
    layer = Image.new('RGB', (W, H), (0, 0, 0)); d = ImageDraw.Draw(layer, 'RGBA')
    for _ in range(55):
        r = rng.uniform(40, 190); x, y = rng.random() * W, rng.random() * H
        c = (ramp(rng.uniform(0.35, 1), pal) * 255).astype(int)
        d.ellipse([x - r, y - r, x + r, y + r], fill=(int(c[0]), int(c[1]), int(c[2]), int(rng.uniform(25, 75))), outline=(int(c[0]), int(c[1]), int(c[2]), 110), width=3)
    layer = layer.filter(ImageFilter.GaussianBlur(5))
    return np.clip(img + np.asarray(layer, dtype=np.float32) / 255 * 0.9, 0, 1)
def nebula(rng, pal):
    a, b = fractal(rng, 1000, 7), fractal(rng, 600, 6)
    t = np.clip(a * 1.25 - 0.18, 0, 1) ** 1.3
    img = ramp(0.03 + 0.97 * t * (0.55 + 0.45 * b), pal) * (0.25 + 0.75 * t[..., None])
    return stars(np.clip(img, 0, 1), rng, 340, 1.5)
STYLES = [aurora, mesh, dunes, topo, lowpoly, bokeh, nebula, hills]
n = 0
for si, style in enumerate(STYLES):
    for pi, pal in enumerate(PALS):
        n += 1
        rng = np.random.default_rng(1000 + n * 7)
        img = style(rng, pal)
        img = np.clip(img + rng.normal(0, 0.012, img.shape).astype(np.float32), 0, 1)     # film grain hides banding
        im = Image.fromarray((img * 255).astype(np.uint8))
        im.save(os.path.join(OUT, 'w%02d.webp' % n), 'WEBP', quality=90, method=5)
        im.resize((180, 390), Image.LANCZOS).save(os.path.join(OUT, 't%02d.webp' % n), 'WEBP', quality=72)
        print('w%02d %-8s %d KB' % (n, style.__name__, os.path.getsize(os.path.join(OUT, 'w%02d.webp' % n)) // 1024))
