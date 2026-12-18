#!/usr/bin/env python3
# SPDX-License-Identifier: MIT
"""Draws BentoBar's icons as Android vector drawables.

The mark is a bento box seen from above: a long compartment on top that is a status bar (a ‹ and
three item dots cut out of it), and three compartments below for the items it holds. Mint
compartments in a deep-teal box. The ‹ and dots are real holes (evenOdd), so the
single-colour versions (themed icon, header, Quick Settings tile) keep them. Everything sits
inside the adaptive icon's 66 dp safe zone.

For the holiday season (HOLIDAY below) the launcher's foreground also has snow on the bar's compartment, a bauble
hanging under the ‹ over the tall one and a few flakes around the box (one speck of them outside the safe zone,
inside the 72 dp a mask shows); nothing else changes.

Writes app/src/main/res/drawable/:
  ic_launcher_background.xml   the ink gradient
  ic_launcher_foreground.xml   the compartments (adaptive icon, 108 dp), with the holiday look while HOLIDAY
  ic_launcher_monochrome.xml   the compartments in one colour (themed icons)
  ic_bentobar.xml              the mark at 24 dp (settings header, About, the ‹ menu)
  ic_tile_bar.xml              the mark at 24 dp for the Quick Settings tile
and docs/images/icon.png (512 px, for the README) when rsvg-convert is available.

    python3 tools/logo.py
"""
import math
import os
import pathlib
import shutil
import subprocess
import tempfile

ROOT = pathlib.Path(__file__).resolve().parent.parent
RES = ROOT / "app/src/main/res/drawable"
INK = ("#FF133F43", "#FF133F43")  # box: deep teal, flat (it was an ink-blue gradient until 1.0.2)
# Compartments top to bottom: the bar, the tall one, two small ones. One hue, mint on teal: no set of colours
# that reads as another brand (Play took 1.0's rice, salmon, tamago and edamame on blue for a third party's).
FOOD = [("#FFF2FAF7", "#FFF2FAF7"), ("#FFCDE7DE", "#FFCDE7DE"), ("#FFA6D3C6", "#FFA6D3C6"), ("#FF82BEAE", "#FF82BEAE")]
# The grid on the 108 dp canvas, drawn at 0.92 around the centre for breathing room in round masks.
X0, X1, Y0, Y1, GAP, BAR, R, SCALE = 29, 79, 30, 78, 4, 12, 6, 0.92

# The holiday icon (2.4), on the launcher's foreground only: the themed icon, the mark (settings header, About, the
# ‹ menu) and the tile stay the usual ones. The January update sets this back to False and runs the script again,
# which writes the usual icon, byte for byte.
HOLIDAY = True
SNOW, BERRY, BERRY_DARK, GOLD = "#FFFFFFFF", "#FFD23A44", "#FFA3262F", "#FFE8B64A"


def rrect(x, y, w, h, r):
    return (f"M{x + r:.2f},{y:.2f}H{x + w - r:.2f}A{r:.2f},{r:.2f} 0 0 1 {x + w:.2f},{y + r:.2f}V{y + h - r:.2f}"
            f"A{r:.2f},{r:.2f} 0 0 1 {x + w - r:.2f},{y + h:.2f}H{x + r:.2f}A{r:.2f},{r:.2f} 0 0 1 {x:.2f},{y + h - r:.2f}"
            f"V{y + r:.2f}A{r:.2f},{r:.2f} 0 0 1 {x + r:.2f},{y:.2f}Z")


def circle(cx, cy, r):
    return f"M{cx - r:.2f},{cy:.2f}a{r:.2f},{r:.2f} 0 1,0 {2 * r:.2f},0a{r:.2f},{r:.2f} 0 1,0 {-2 * r:.2f},0Z"


def chevron(x, cy, a, t):
    """The outline of a round-capped ‹ stroke: tip at (x, cy), arms [a] long in x and y, [t] thick.
    One closed path, so it can be a hole (strokes can't)."""
    h = t / 2
    k = h / math.sqrt(2)
    p0, p1, p2 = (x + a, cy - a), (x, cy), (x + a, cy + a)
    n1, n2 = (-k, -k), (-k, k)  # outward normals of the two arms

    def at(p, n, s=1):
        return f"{p[0] + s * n[0]:.2f},{p[1] + s * n[1]:.2f}"
    arc = f"A{h:.2f},{h:.2f} 0 0 0 "
    return (f"M{at(p0, n1)}L{at(p1, n1)}{arc}{at(p1, n2)}L{at(p2, n2)}{arc}{at(p2, n2, -1)}"
            f"L{x + h * math.sqrt(2):.2f},{cy:.2f}L{at(p0, n1, -1)}{arc}{at(p0, n1)}Z")


def compartments():
    """Path data of the four compartments, bar first (with its holes)."""
    cy = Y0 + BAR / 2
    bar = (rrect(X0, Y0, X1 - X0, BAR, BAR / 2) + chevron(X0 + 5.2, cy, 3.4, 2.4)
           + "".join(circle(cx, cy, 2.1) for cx in (X1 - 18, X1 - 11.5, X1 - 5)))
    mid, top = (X0 + X1) / 2, Y0 + BAR + GAP
    half = (Y1 - top - GAP) / 2
    return [bar,
            rrect(X0, top, mid - GAP / 2 - X0, Y1 - top, R),
            rrect(mid + GAP / 2, top, X1 - mid - GAP / 2, half, R),
            rrect(mid + GAP / 2, top + half + GAP, X1 - mid - GAP / 2, half, R)]


def gradient(start, end, x1, y1, x2, y2, pad="    "):
    return (f'{pad}<aapt:attr name="android:fillColor">\n'
            f'{pad}  <gradient android:type="linear" android:startX="{x1}" android:startY="{y1}" android:endX="{x2}" android:endY="{y2}"\n'
            f'{pad}      android:startColor="{start}" android:endColor="{end}"/>\n'
            f'{pad}</aapt:attr>\n')


def mark(fill=None, pivot=54, translate=0.0, scale=SCALE, extra=""):
    """The compartments in a group scaled around the canvas centre. [fill] = one colour, else the food gradients.
    [extra] is drawn over them in the same group (the holiday's snow and bauble)."""
    out = (f'  <group android:pivotX="{pivot}" android:pivotY="{pivot}" android:scaleX="{scale:.4f}" android:scaleY="{scale:.4f}"'
           f' android:translateX="{translate:.2f}" android:translateY="{translate:.2f}">\n')
    for d, (start, end) in zip(compartments(), FOOD):
        if fill:
            out += f'    <path android:fillColor="{fill}" android:fillType="evenOdd" android:pathData="{d}"/>\n'
        else:
            out += (f'    <path android:fillType="evenOdd" android:pathData="{d}">\n'
                    + gradient(start, end, 0, Y0, 0, Y1, pad="      ")
                    + '    </path>\n')
    return out + extra + '  </group>\n'


def solid(d, color, alpha=1.0, pad="    "):
    """A path filled with one colour, [alpha] its opacity."""
    a = f' android:fillAlpha="{alpha:g}"' if alpha < 1 else ""
    return f'{pad}<path android:fillColor="{color}"{a} android:pathData="{d}"/>\n'


def line(d, color, width, alpha=1.0, round_ends=False, pad="    "):
    """A path stroked [width] wide in one colour, not filled."""
    a = f' android:strokeAlpha="{alpha:g}"' if alpha < 1 else ""
    ends = ' android:strokeLineCap="round"' if round_ends else ""
    return (f'{pad}<path android:strokeColor="{color}" android:strokeWidth="{width:g}"{a}{ends}'
            f' android:pathData="{d}"/>\n')


def smooth(points):
    """A Catmull-Rom spline through the points, as cubic Béziers (path data without the M)."""
    out = ""
    n = len(points)
    for i in range(n - 1):
        p0 = points[i - 1] if i > 0 else points[i]
        p1, p2 = points[i], points[i + 1]
        p3 = points[i + 2] if i + 2 < n else points[i + 1]
        c1 = (p1[0] + (p2[0] - p0[0]) / 6, p1[1] + (p2[1] - p0[1]) / 6)
        c2 = (p2[0] - (p3[0] - p1[0]) / 6, p2[1] - (p3[1] - p1[1]) / 6)
        out += f"C{c1[0]:.2f},{c1[1]:.2f} {c2[0]:.2f},{c2[1]:.2f} {p2[0]:.2f},{p2[1]:.2f}"
    return out


def cap(x0, x1, top, rise, lumps, drips=(), seed=0.0):
    """Path data of a snow cap along the top edge y=[top] of a compartment from x0 to x1: a lumpy upper edge [rise]
    high and an under edge that hugs the compartment, with drips (x as a share of the width, depth) running down it."""
    w = x1 - x0
    upper = [(x0 + 0.4, top + 1.4)]
    for i in range(lumps + 1):
        t = i / lumps
        x = x0 + 1.6 + t * (w - 3.2)
        wob = 0.55 * math.sin(i * 2.1 + seed) + 0.35 * math.cos(i * 3.7 + seed * 2)
        y = top - rise * (0.72 + 0.28 * math.sin(i * 1.3 + seed)) - wob * 0.5
        upper.append((x, y))
    upper.append((x1 - 0.4, top + 1.4))
    d = f"M{upper[0][0]:.2f},{upper[0][1]:.2f}" + smooth(upper)
    under = [(x1 - 0.4, top + 1.4)]  # right to left
    for (dx, depth) in sorted(drips, reverse=True):
        x = x0 + dx * w
        under += [(x + 1.6, top + 1.0), (x + 0.5, top + depth), (x - 0.5, top + depth), (x - 1.6, top + 1.0)]
    under.append((x0 + 0.4, top + 1.4))
    return d + "L" + "L".join(f"{x:.2f},{y:.2f}" for x, y in under[1:]) + "Z"


def snow(d):
    """A snow cap with its shadow just below it, on the compartments' grid."""
    return ('    <group android:translateY="0.9">\n' + solid(d, INK[0], 0.22, pad="      ") + '    </group>\n'
            + solid(d, SNOW))


def flake(cx, cy, r, alpha=0.9):
    """A six-armed snowflake, in strokes, on the canvas (outside the compartments' group)."""
    segs = []
    for k in range(6):
        a = math.pi / 2 + k * math.pi / 3
        ex, ey = cx + r * math.cos(a), cy - r * math.sin(a)
        segs.append(f"M{cx:.2f},{cy:.2f}L{ex:.2f},{ey:.2f}")
        bx, by = cx + 0.58 * r * math.cos(a), cy - 0.58 * r * math.sin(a)
        for s in (-1, 1):
            b = a + s * math.pi / 4
            segs.append(f"M{bx:.2f},{by:.2f}L{bx + 0.32 * r * math.cos(b):.2f},{by - 0.32 * r * math.sin(b):.2f}")
    return line("".join(segs), SNOW, 0.55, alpha, round_ends=True, pad="  ")


def dot(cx, cy, r, alpha=0.8):
    """A speck of snow on the canvas."""
    return solid(circle(cx, cy, r), SNOW, alpha, pad="  ")


def ellipse(cx, cy, rx, ry):
    # Rounded first, so that the two half arcs meet on the ellipse's own width (else each bulges a little).
    rx, ry = round(rx, 2), round(ry, 2)
    return f"M{cx - rx:.2f},{cy:.2f}a{rx:.2f},{ry:.2f} 0 1,0 {2 * rx:.2f},0a{rx:.2f},{ry:.2f} 0 1,0 {-2 * rx:.2f},0Z"


def bauble(cx=40.5, cy=56.5, r=6.6):
    """A red bauble with a gold cap and band, hanging on a gold thread from the bar's compartment over the tall one."""
    hx, hy = cx - r * 0.38, cy - r * 0.42  # the highlight's centre
    return (line(f"M{cx:.2f},{Y0 + BAR:.2f}L{cx:.2f},{cy - r - 1.2:.2f}", GOLD, 0.7)
            + solid(circle(cx, cy, r + 1.1), INK[0], 0.28)  # a halo that sets it off from the compartment
            + solid(circle(cx, cy, r), BERRY)
            + solid(f"M{cx - r * 0.98:.2f},{cy + 0.6:.2f}A{r:.2f},{r:.2f} 0 0 0 {cx + r * 0.98:.2f},{cy + 0.6:.2f}"
                    f"A{r * 1.2:.2f},{r * 0.55:.2f} 0 0 1 {cx - r * 0.98:.2f},{cy + 0.6:.2f}Z", BERRY_DARK, 0.55)
            + line(f"M{cx - r * 0.95:.2f},{cy - 0.9:.2f}Q{cx:.2f},{cy + 1.6:.2f} {cx + r * 0.95:.2f},{cy - 0.9:.2f}",
                   GOLD, 0.8)
            + f'    <group android:rotation="-35" android:pivotX="{hx:.2f}" android:pivotY="{hy:.2f}">\n'
            + solid(ellipse(hx, hy, r * 0.26, r * 0.17), SNOW, 0.75, pad="      ")
            + '    </group>\n'
            + solid(rrect(cx - 1.9, cy - r - 1.6, 3.8, 2.3, 0.6), GOLD))


def holiday_box():
    """What the holiday adds over the compartments, in their group. The snow's upper left lump reaches the 66 dp
    safe zone's edge (33.0 dp from the centre); everything else is well inside it."""
    bar_cap = cap(X0, X1, Y0, 3.6, 7, drips=[(0.22, 3.4), (0.61, 2.6), (0.83, 3.9)], seed=0.4)
    return snow(bar_cap) + bauble()


def holiday_sky():
    """The flakes around the box, on the canvas under the compartments' group. All inside the 66 dp safe zone but
    the speck at the bottom right, which stays inside the 72 dp a mask shows."""
    return (flake(25.8, 54, 2.3) + flake(83.2, 49, 2.0, alpha=0.85) + dot(83.5, 64, 0.85) + dot(26.5, 67, 0.75, 0.6)
            + dot(31, 38.5, 0.7, 0.6) + dot(55, 85.5, 0.8, 0.7) + dot(42, 84, 0.6, 0.5) + dot(69, 84.5, 0.7, 0.6))


def vector(size_dp, viewport, body, tint=False, aapt=False):
    head = ('<?xml version="1.0" encoding="utf-8"?>\n'
            '<!-- Generated by tools/logo.py. -->\n'
            '<vector xmlns:android="http://schemas.android.com/apk/res/android"\n')
    if aapt:
        head += '    xmlns:aapt="http://schemas.android.com/aapt"\n'
    head += f'    android:width="{size_dp}dp" android:height="{size_dp}dp" android:viewportWidth="{viewport}" android:viewportHeight="{viewport}"'
    if tint:
        head += '\n    android:tint="?android:attr/colorControlNormal"'
    return head + ">\n" + body + "</vector>\n"


def svg_icon(size=512):
    """The launcher icon as SVG in a circle mask (what the Googlebook shelf shows)."""
    hexc = lambda c: "#" + c[3:]
    defs = (f'<linearGradient id="bg" x1="18" y1="18" x2="90" y2="90" gradientUnits="userSpaceOnUse">'
            f'<stop offset="0" stop-color="{hexc(INK[0])}"/><stop offset="1" stop-color="{hexc(INK[1])}"/></linearGradient>')
    paths = ""
    for i, (d, (start, end)) in enumerate(zip(compartments(), FOOD)):
        defs += (f'<linearGradient id="f{i}" x1="0" y1="{Y0}" x2="0" y2="{Y1}" gradientUnits="userSpaceOnUse">'
                 f'<stop offset="0" stop-color="{hexc(start)}"/><stop offset="1" stop-color="{hexc(end)}"/></linearGradient>')
        paths += f'<path fill="url(#f{i})" fill-rule="evenodd" d="{d}"/>'
    return (f'<svg xmlns="http://www.w3.org/2000/svg" width="{size}" height="{size}" viewBox="18 18 72 72">'
            f'<defs>{defs}<clipPath id="m"><circle cx="54" cy="54" r="36"/></clipPath></defs>'
            f'<g clip-path="url(#m)"><rect width="108" height="108" fill="url(#bg)"/>'
            f'<g transform="translate(54 54) scale({SCALE}) translate(-54 -54)">{paths}</g></g></svg>')


def main():
    RES.mkdir(parents=True, exist_ok=True)
    (RES / "ic_launcher_background.xml").write_text(vector(108, 108, (
        '  <path android:pathData="M0,0h108v108h-108z">\n' + gradient(*INK, 18, 18, 90, 90) + '  </path>\n'), aapt=True))
    foreground = holiday_sky() + mark(extra=holiday_box()) if HOLIDAY else mark()
    (RES / "ic_launcher_foreground.xml").write_text(vector(108, 108, foreground, aapt=True))
    (RES / "ic_launcher_monochrome.xml").write_text(vector(108, 108, mark("#FFFFFFFF")))
    # 24 dp: the mark (50 x 48 on the 108 grid) scaled to about 21 dp and centred.
    small = mark("@android:color/white", translate=12 - 54, scale=21 / 50)
    (RES / "ic_bentobar.xml").write_text(vector(24, 24, small, tint=True))
    (RES / "ic_tile_bar.xml").write_text(vector(24, 24, small, tint=True))
    for n in ("ic_launcher_background", "ic_launcher_foreground", "ic_launcher_monochrome", "ic_bentobar", "ic_tile_bar"):
        print(f"res/drawable/{n}.xml")

    if shutil.which("rsvg-convert"):
        out = ROOT / "docs/images/icon.png"
        out.parent.mkdir(parents=True, exist_ok=True)
        with tempfile.NamedTemporaryFile("w", suffix=".svg", delete=False) as f:
            f.write(svg_icon())
        subprocess.run(["rsvg-convert", f.name, "-o", str(out)], check=True)
        os.unlink(f.name)
        print(out.relative_to(ROOT))


if __name__ == "__main__":
    main()
