# Wheels

Spin, rim fitting, the blur sprite and how to measure any of it without fooling yourself.
This subsystem has burned several agents; most wrong answers came from a broken measurement
that was believed over the user's eyes.

## Native wheel rendering

The picker accepts a binary GLB or a single UTF-8 glTF document with its own
geometry and images. The file grant covers one document. External buffers and
textures require exporting the wheel again with its resources embedded.
Filament instantiates the same asset at all four hubs.

Factory wheels default to 19 inches and other wheels to 21 inches. The driver
can override the diameter, including during a pending selection. Switching
trim restores a saved wheel and diameter for that trim, if present. Otherwise
an aftermarket selection follows the driver and stock rims follow the trim.
The wheel panel adjusts ride height from −40 to +60 mm in 2 mm increments.
Opening it preserves a legacy height outside the current slider range.

For the bundled wheels, the asset build decodes the geometry once and writes
`scene-wheels/catalog.bin`. The table stores each rim's normalization, lip
depth, axial span and first visible surface on the centre ray. It also
contains the front-left tyre measurements for each body at 19–22 inches.
The renderer reads the table on the model I/O worker. A wheel or size change
applies one transform per side and keeps the depth scale independent of the
diameter. The hub measurement moves the brake behind the rim by 30 mm.
The lip sits 3 mm proud of the tyre, or 8 mm on the Haval GT rim. The blur
sprite has its own clearance.

Installing a different measured rim resets the brake depth to its measured
value after installation succeeds. A manual adjustment made while waiting
for the selection wins. Changing the diameter preserves the manual setting.
A direct GT launch uses the GT tyres and brakes. When switching from
the shared HEV and PHEV body to GT, the native renderer reuses the HEV
tyres and brakes at the original GT axle centres. The GT rim selection
and ride height stay independent. If the wheel data cannot be loaded or
aligned, the renderer keeps the original GT assemblies.

`NativeSceneWheelPrefix.cjs` places the relevant buffer views first in
the HEV binary chunk. A small `scene-wheels/hev.whl` index describes
the subset. During a switch the model worker checks the layout and
digest, then reads that prefix to reconstruct a glTF asset with four
brakes and eight tyre bands and their size variants. The APK contains
one copy of the geometry. The render thread owns both loads and releases
the reconstructed asset with the GT body.

The build derives the tyre bore from the same corrected radius used in the
rim fit. `NativeSceneTyreAssets.cjs` calculates two endpoints in local
coordinates. Since each vertex has a fixed radial blend, interpolating the
displacement by the corrected radius gives all four diameters. The intervals
between those radii can differ.

`NativeSceneTyreBands.cjs` separates triangles with at least one moving
vertex from the fixed tread. Each inner ring has its own positions and
area-weighted normals. Boundary vertices keep the tread normals. The
authored ring and all four sizes share the same triangle order. In the
current bodies, 2,520 of the 45,072 triangles in each tread and sidewall
pair are in the ring. The fixed triangles and one ring reproduce the
original triangle count.

`NativeSceneTyreBody.cjs` writes derived GLBs under the Gradle build directory.
The original GLBs remain unchanged. The APK contains one copy per body.
Before packaging, `NativeSceneCompact.cjs` removes unreferenced accessors,
packs the remaining buffer ranges and shares byte-identical data. It keeps
every mesh, including the hidden ring choices. The renderer reads the
result as an ordinary GLB. Unsupported extensions and sparse accessors
keep the uncompressed build output and produce a build warning.

The ring nodes are children of the original tyre and follow its steering and
rotation. `NativeTyreVariants` keeps only the active set in the scene and in
the light mask. Sizes 19 through 22 have dedicated geometry. Legacy fractional
values select the nearest ring. Without a measured fit, the tyre uses its
original ring. A diameter change requires no new asset load or shader variant.

For a local file, the model worker measures the selected glTF scene and
applies node transforms before casting the centre and edge rays. It accepts
ordinary, interleaved, sparse, quantized and Draco triangle meshes. It skips
embedded images during measurement. The direct document buffer remains
available to Filament. The native Draco library is loaded only on a cache
miss that involves Draco. Up to 16 disposable 88-byte profiles live in the
private cache, keyed by the hash of the file contents and the profile version.
Replacing a file at the same URI causes a new measurement.

Measurement is bounded independently of rendering. Limits include 200,000
vertices, 350,000 triangles, 512 primitives, 1 MiB of JSON metadata excluding
inline data and 12 MiB of decoded inline geometry. When a profile cannot
be measured, a file that Filament can render still uses its asset bounds and
the manual brake control. A failed import leaves the previous wheel in place.

The Filament renderer captures a 128×128 rim under scene lighting and a second
view with a uniform white environment. The neutral capture uses the rim's
original material, so this approximates the browser's unlit pass. The worker
matches brightness and divides the filtered images to recover a lighting
map. Counter-rotation keeps the lighting on its original axis. If the two
captures disagree on coverage the renderer uses only the lit image. Captures
run after a rim or appearance change, outside the steady animation loop.

The installed rims cast shadows. They ignore shadows projected by the tire,
matching the browser's cloned wheel meshes. Compatible factory metals use
[adjusted glTF material factors](rendering-and-boot.md#animated-paint-reflections)
to approximate the reflection strength. The adjustment runs when the finish
or lighting changes. Imported wheels without matching material metadata
keep their original shading.

Between 6 and 9 km/h the moving image fades in with 12 symmetric samples.
The worker multiplies the sharp image's linear RGB by coverage before
encoding it as sRGB. This lets the GPU interpolate edge colours and
coverage together. The prefiltered rim keeps its straight alpha.
Angular travel and a speed-dependent lower bound determine the shutter angle.
Like the browser, Android caps the interval at 100 ms. The first moving
frame initializes the interval used for roll and the blur crossover.
Each following moving frame contributes 8% to that average. Opening a
panel or rotating the camera while parked leaves the average unchanged.
The handoff to the prefiltered rim starts at the aliasing speed, clamped to
8–27 km/h, and spans 3 km/h. Once the spokes are hidden and the prefiltered
image dominates, the static hub and brake geometry are hidden too. Stopping
restores the meshes. The Android `rimmotion` scenario samples both sides of
the PHEV 34, comparing local contrast inside the annulus of each rim. It
averages 16 moving frames at staggered intervals for each speed to reduce the effect of the spoke
angle on individual pixels. The two stationary checks use one frame each.
The main view avoids full-screen FXAA. At the reference display size it
softened the spokes even at walking speed and reduced the visible change
between 10 and 20 km/h. The shutter still takes all 12 angular samples.

Rebuild the wheel material with Filament 1.56.0.

```sh
matc -p mobile -a opengl -l 1 \
  -o app/src/main/assets/materials/wheel-shutter.filamat \
  app/src/main/materials/wheel-shutter.mat
```

## Wheel alignment and motion checks

Compare front-on images at the same trim, diameter, camera position and ride height.
Check the tyre band above and below the rim, then inspect both sides through a rotation.
Use the [tyre size checks](testing.md#tyre-size-checks) for the size transitions.
Run `npm run verify:wheel-thumbnails` with the asset bundle to check every factory
and aftermarket thumbnail listed in `NativeControls.WHEELS`.

To regenerate the three factory thumbnails, use a disposable checkout with
the assets in `assets/` and a static server serving the repository root.
Playwright is optional. Install it there with
`npm install --no-save --package-lock=false playwright`, then run
`npx playwright install chromium` and
`node scripts/render-wheel-thumbs-pw.mjs <server-url>`. This writes into
`assets/wheel-thumbnails/`. Review the files before updating the bundle.

The offline script `scripts/analyze-rim-symmetry.mjs` measures rotational symmetry
and first-harmonic runout. Keep the original catalog measurements as a baseline.
Measured tilt, bbox axle vs true axis: under 0.5 deg for most of the catalogue,
but **11.3 deg on Vorsteiner V-FF109**, 3.9 on Vossen VPS 310T, 3.7 on VPS
315T, 3.5 on Forgiato Multato, 2.8 on VFS4, 1.6 on HF-5, 1.1 on Rotiform KPS. Those are exactly the rims that read as
unbalanced. Corrections under 0.5 deg are skipped and over 20 deg are refused —
past that the bbox axle was probably not the axle at all.

The experimental correction increased residual lateral runout in these measurements.

| Rim | Correction on | Correction off |
|---|---|---|
| Vorsteiner V-FF109 | 19.98 deg | 9.47 |
| Forgiato Multato | 24.47 deg | 5.04 |
| Vossen VPS 310T | 13.50 deg | 1.97 |
| Vossen HF-5 | 3.34 deg | 1.34 |
| Rotiform KPS | 1.76 deg | 1.00 |
