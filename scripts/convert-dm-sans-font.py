"""Regenerate Android's TrueType copies of the page's DM Sans (latin subset).

Run with uv run --with fonttools --with brotli scripts/convert-dm-sans-font.py.
Gradle packages the results directly (res/font/dm_sans.xml), so a normal build needs neither dependency.
"""
from pathlib import Path

from fontTools.ttLib import TTFont

root = Path(__file__).resolve().parents[1]
names = {300: "light", 400: "regular", 600: "semibold", 700: "bold"}
for weight, name in names.items():
    source = root / f"vendor/fonts/dm-sans-latin-{weight}.woff2"
    target = root / f"app/src/main/res/font/dm_sans_{name}.ttf"
    with TTFont(source, recalcTimestamp=False) as font:
        assert "glyf" in font
        assert font["OS/2"].usWeightClass == weight
        assert set(map(ord, "ÁÂÃÇÉÊÍÓÔÕÚáâãçéêíóôõú0123456789")) <= font.getBestCmap().keys()
        font.flavor = None
        font.save(target)
