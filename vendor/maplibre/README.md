# MapLibre GL JS 4.7.1 (vendored)

Used by the idle face of the MAPA widget (a 3D OpenStreetMap view around the car while no
navigation stream is coming from Impulse). Loaded lazily, only when such a card is on screen.

- Source: `https://cdn.jsdelivr.net/npm/maplibre-gl@4.7.1/dist/` (`maplibre-gl.js`, `maplibre-gl.css`),
  npm integrity `sha512-lgL7XpIwsgICiL82ITplfS7IGwrB1OJIw...`; license BSD-3-Clause (`LICENSE.txt`).
- Why 4.7.1 and not 5.x / 6.x: the car's WebView is Chrome 91. 4.x is the last line that does not
  assume newer browsers; it still needs WebGL2, which the Adreno 640 WebView has.

## Local patch

One change, so it runs on Chrome 91 (no `Array.prototype.at` before Chrome 92, and a page polyfill
would not reach MapLibre's worker):

```
[e.at(i)]   ->   [e[i<0?e.length+i:i]]
```

(symbol placement, text-justification index). Re-apply after any upgrade, and re-scan the new
bundle for APIs newer than Chrome 91 (`structuredClone`, `.at(`, `Object.hasOwn`, `findLast`,
`AbortSignal.timeout`, `crypto.randomUUID`, class static blocks).

Tiles and styles come from OpenFreeMap (`tiles.openfreemap.org`, OpenStreetMap data, no key). The
card must show "© OpenStreetMap".
