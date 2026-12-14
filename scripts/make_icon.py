"""Draws the PocketCode mark (same geometry as the Android adaptive icon) and writes the app icons for jpackage: .ico (Windows), .icns (macOS), .png (Linux).

Run: python scripts/make_icon.py   (needs Pillow and numpy)
"""
import sys
from pathlib import Path
import numpy as np
from PIL import Image, ImageDraw

S = 1024                      # render size
V0, V1 = 14, 94               # crop of the 108-unit adaptive viewport: the mark fills more of a desktop icon
k = S / (V1 - V0)
def p(x, y): return ((x - V0) * k, (y - V0) * k)

def hexc(h, a=255): h = h.lstrip('#'); return tuple(int(h[i:i + 2], 16) for i in (0, 2, 4)) + (a,)

def glow(img, cx, cy, r, stops):
    """Radial gradient over img, stops = [(offset, (r,g,b,a))] in viewport units, like the vector drawable."""
    yy, xx = np.mgrid[0:S, 0:S].astype(np.float32)
    ux, uy = p(cx, cy); d = np.sqrt((xx - ux) ** 2 + (yy - uy) ** 2) / (r * k)
    offs = [o for o, _ in stops]; cols = np.array([c for _, c in stops], np.float32)
    layer = np.stack([np.interp(d, offs, cols[:, i]) for i in range(4)], -1)
    base = np.asarray(img, np.float32); a = layer[..., 3:4] / 255
    base[..., :3] = base[..., :3] * (1 - a) + layer[..., :3] * a
    return Image.fromarray(base.astype(np.uint8), 'RGBA')

def render():
    img = Image.new('RGBA', (S, S), hexc('#2E3440'))
    img = glow(img, 20, 12, 100, [(0, hexc('#5E81AC', 0xB3)), (0.5, hexc('#4C6A8A', 0x33)), (1, hexc('#2E3440', 0))])
    img = glow(img, 100, 106, 64, [(0, hexc('#B48EAD', 0x55)), (1, hexc('#2E3440', 0))])
    d = ImageDraw.Draw(img); w = 7.5 * k
    pts = [p(38, 40.5), p(51.5, 54), p(38, 67.5)]
    d.line(pts, fill=hexc('#ECEFF4'), width=round(w), joint='curve')
    for x, y in (pts[0], pts[2]): d.ellipse([x - w / 2, y - w / 2, x + w / 2, y + w / 2], fill=hexc('#ECEFF4'))
    x0, y0 = p(59.75 - 3.75, 60.25); x1, y1 = p(70.25 + 3.75, 67.75)
    d.rounded_rectangle([x0, y0, x1, y1], radius=3.75 * k, fill=hexc('#88C0D0'))
    # Rounded tile with transparent corners, like other Windows app icons.
    mask = Image.new('L', (S, S), 0); ImageDraw.Draw(mask).rounded_rectangle([0, 0, S - 1, S - 1], radius=S * 0.22, fill=255)
    img.putalpha(mask)
    return img

if __name__ == '__main__':
    root = Path(__file__).resolve().parent.parent
    img = render()
    img.save(root / 'bridge/packaging/pocketcode.ico', sizes=[(16, 16), (24, 24), (32, 32), (48, 48), (64, 64), (128, 128), (256, 256)])
    img.save(root / 'bridge/packaging/pocketcode.icns')                                   # macOS app
    img.resize((512, 512), Image.LANCZOS).save(root / 'bridge/packaging/pocketcode.png')  # Linux menu and AppImage
    if len(sys.argv) > 1: img.resize((256, 256), Image.LANCZOS).save(sys.argv[1])  # optional preview PNG
