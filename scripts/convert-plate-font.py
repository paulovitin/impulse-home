"""Regenerate Android's TrueType copy of the existing plate subset.

Run with uv run --with fonttools --with brotli scripts/convert-plate-font.py.
Gradle packages the result directly, so a normal build needs neither dependency.
"""
from pathlib import Path
from string import ascii_uppercase, digits

from fontTools.ttLib import TTFont

root = Path(__file__).resolve().parents[1]
source = root / "vendor/fonts/gl-nummernschild-mtl.woff2"
target = root / "app/src/main/assets/fonts/gl-nummernschild-mtl.ttf"
target.parent.mkdir(exist_ok=True, parents=True)
with TTFont(source, recalcTimestamp=False) as font:
    assert "glyf" in font
    assert set(map(ord, ascii_uppercase + digits)) <= font.getBestCmap().keys()
    font.flavor = None
    font.save(target)
