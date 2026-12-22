#!/usr/bin/env python3
"""Draws the app icon: sound waves that turn into a text cursor.

Writes the Android vector drawables and the SVG sources of the store images.
"""
import pathlib

ROOT = pathlib.Path(__file__).resolve().parent.parent
RES = ROOT / "app/src/main/res/drawable"
ART = ROOT / "design"

# Bars around the center of a 108x108 canvas: distance from the middle, height.
BARS = [(-24, 14), (-16, 28), (-8, 18), (8, 18), (16, 28), (24, 14)]
WIDTH = 4.6
CURSOR = 44


def rounded(x, y, w, h, r):
    return (f"M{x + r:.2f},{y:.2f}h{w - 2 * r:.2f}a{r:.2f},{r:.2f} 0 0 1 {r:.2f},{r:.2f}v{h - 2 * r:.2f}"
            f"a{r:.2f},{r:.2f} 0 0 1 -{r:.2f},{r:.2f}h-{w - 2 * r:.2f}a{r:.2f},{r:.2f} 0 0 1 -{r:.2f},-{r:.2f}"
            f"v-{h - 2 * r:.2f}a{r:.2f},{r:.2f} 0 0 1 {r:.2f},-{r:.2f}z")


def bars(cx=54, cy=54, scale=1.0):
    w = WIDTH * scale
    return "".join(rounded(cx + dx * scale - w / 2, cy - h * scale / 2, w, h * scale, w / 2 - 0.001) for dx, h in BARS)


def cursor(cx=54, cy=54, scale=1.0):
    """An I-beam: a stem with a serif at each end."""
    w, h, serif = WIDTH * scale, CURSOR * scale, 13 * scale
    stem = rounded(cx - w / 2, cy - h / 2, w, h, w / 2 - 0.001)
    top = rounded(cx - serif / 2, cy - h / 2, serif, w, w / 2 - 0.001)
    bottom = rounded(cx - serif / 2, cy + h / 2 - w, serif, w, w / 2 - 0.001)
    return stem + top + bottom


def vector(paths, size=108, view="108", extra=""):
    body = "\n".join(f'    <path android:fillColor="{color}" android:fillType="nonZero" android:pathData="{data}" />' for color, data in paths)
    return (f'<vector xmlns:android="http://schemas.android.com/apk/res/android"\n    android:width="{size}dp"\n    android:height="{size}dp"\n'
            f'    android:viewportWidth="{view}"\n    android:viewportHeight="{view}">\n{extra}{body}\n</vector>\n')


BACKGROUND = "#006A60"
LIGHT = "#9EF2E4"
WHITE = "#FFFFFF"

if __name__ == "__main__":
    ART.mkdir(exist_ok=True)
    (RES / "ic_launcher_background.xml").write_text(vector([(BACKGROUND, "M0,0h108v108h-108z")]))
    (RES / "ic_launcher_foreground.xml").write_text(vector([(LIGHT, bars()), (WHITE, cursor())]))
    (RES / "ic_launcher_monochrome.xml").write_text(vector([(WHITE, bars() + cursor())]))
    banner = (f'<vector xmlns:android="http://schemas.android.com/apk/res/android"\n    android:width="320dp"\n    android:height="180dp"\n'
              f'    android:viewportWidth="320"\n    android:viewportHeight="180">\n'
              f'    <path android:fillColor="{BACKGROUND}" android:pathData="M0,0h320v180h-320z" />\n'
              f'    <path android:fillColor="{LIGHT}" android:pathData="{bars(160, 90, 2.4)}" />\n'
              f'    <path android:fillColor="{WHITE}" android:pathData="{cursor(160, 90, 2.4)}" />\n</vector>\n')
    (RES / "tv_banner.xml").write_text(banner)
    # Google Play rounds the corners itself.
    scale = 512 / 72
    (ART / "icon.svg").write_text(
        f'<svg xmlns="http://www.w3.org/2000/svg" viewBox="0 0 512 512"><rect width="512" height="512" fill="{BACKGROUND}"/>'
        f'<path fill="{LIGHT}" d="{bars(256, 256, scale)}"/><path fill="{WHITE}" d="{cursor(256, 256, scale)}"/></svg>\n')
