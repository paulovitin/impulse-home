# Rendering and boot

## Native Android startup

The Android launcher goes straight to the dashboard after vehicle selection. It can show
the last transparent vehicle image during a cold start. See the [cache and camera
lifecycle](../architecture/android-shell.md#runtime-design) and [Android 9
measurements](performance-android-9.md).

The model worker prepares the first body while the dashboard, saved photo and Filament
initialize. A separate worker reads the HDR lighting. Only a matching body can use
the prepared GLB, and the first request clears the buffer even if the trim changed.

With a valid photo, the renderer waits for the model, wheels, lighting and appearance
before submitting the restored frame. Each load completion schedules a draw. This
avoids filling the GPU queue with incomplete images behind the photo. The renderer
tags frames with their presentation time, camera pose and restore request.
The Android view matches that time to the buffer actually latched by the TextureView.
It removes the preview after the draw traversal. On API 28 a static scene can deliver
its last update before the new timestamp becomes visible, so the view also checks on
subsequent display ticks. A five-second timeout lets the user recover from a missing frame.

The X-ray dissolve takes an in-memory copy of the outgoing texture before
requesting the layer change. The texture can advance during this copy when
the camera is moving. Only a complete frame with the new layer starts the
450 ms dissolve. The five-second loading timeout ends when that frame arrives.
Saving a restart image still requires a stable timestamp with a matching pose.

On Android 8 and later, automatic X-ray orbit can detect a backed-up window.
The observer runs on the existing renderer handler. Five consecutive window
frames must exceed one display period, with buffer swaps accounting for more
than half a period each. A missing sample breaks the sequence. The renderer
can then wait one tick to let HWUI present its queued buffer. The next update
includes the full elapsed time. A recovery expires after four periods and
requires at least 65 further samples before another. Touch, inertia, camera
flights, model restoration and opening animations take priority. Leaving the
mode or pausing the viewer removes the observer.

`deferredFrames` counts these waits within the measurement. `deferredBefore`
counts them earlier in the renderer's lifetime, including warm-up.
`skippedFrames` separately counts rejected Filament frame requests.

The material pass rewrites the GLB JSON chunk. Android's JSON encoder can escape
the slash in `image/ktx2`. Filament matches the raw MIME token against its texture
providers. `NativeSceneAssets` restores the literal slash for image types before
padding the chunk. The original binary chunk stays intact. The `textures` Android
test checks the running process for decoder errors. A model can reach its first
frame even when the decoder has skipped textures.

## Native camera and airflow

Automatic opening views and the camera picker use the same WebView radius
and vertical center. The horizontal center stays between widgets. A door
takes priority over a tailgate, which takes priority over the roof. After
motion settles and the two-second hold expires, the return takes 1.05 s for
a selected preset or 1.15 s for a free view. The `power3d` capture uses
`frontTopSide` for both the body and its X-ray.

Orthographic zoom changes the framing while keeping the eye outside the
body. Returning to perspective reapplies the orbit limits immediately,
from 2 to 120 units for a body five units long. The saved zoom follows the
bounded distance. The introduction and the exact first frame used to
match a saved image keep their own poses.

The vignette uses a cached elliptical gradient above the live vehicle or its
saved image and below the dashboard. Zero intensity skips the draw. A separate
view draws the projected controls above the gradient and follows the vehicle's
opacity during desktop changes.

Alongside Filament bloom and the floor beams, `NativeSceneGlow` renders
visible emitters into a depth-tested R8 mask at 70% of the viewport
dimensions. Opaque parts occlude the lenses. The mask uses the current
camera, fog assignments and vehicle geometry. Original materials are
restored before the main pass.

The mask encodes red, amber and daytime running lights at 0.25, 0.5 and
0.75. Low and high beams, reverse and front fog use 1.0. Four neighboring
texels create a compact halo. Only the last group crosses the directional
filter's 0.96 threshold. This filter samples 28 pairs of points eight
screen pixels apart. The shader skips that loop for frames with only
non-directional sources. Both effects share the same mask, cache and
additive overlay, preserving the alpha of the live vehicle texture.

The lamp filter divides the eight-pixel step by the logical view width.
The filter targets still follow the smaller render buffer during motion.
Lens selection keeps the original touch coordinates until the render
thread knows the actual viewport. Multiplying by the buffer size before
dividing by the layout size keeps a touch on the same row at full scale.
On a 720-pixel display the center rear lens can be just one row tall.

During camera and opening motion, the filter updates every third frame and
again at the settled pose. A change of lights, ride height, viewport or mask
bindings invalidates the cache. The effect schedules no animation frames.
Turning off the last source hides it immediately and releases its resources
after five seconds. Only instrumentation reads the resulting pixels back.
Camera thumbnails and mask diagnostics use the row order returned by the
Filament OpenGL driver, which already flips the readback vertically.

The X-ray cell material shapes the upper face of each live module inside
its original footprint. The rim and fill share a draw call and use the
existing depth test. The model loader reads the compiled material on the
asset worker.

In X-ray mode the same passes use a different mask and filter. Only the
visible battery modules contribute green emission, with opaque drivetrain
parts writing black at their real depth. At 35% of the viewport dimensions,
a nine-sample filter softens the edges and adds the result with strength
0.075. The mask uses the same vertex deformation as the visible modules.
The last pass mixes the green core inside each cell and adds a softer
halo outside, preserving the scene's alpha. The charging ring and motor
casings stay out of the glow. Emission changes follow the same update
cadence even when the camera stays still.

Rebuild the materials with Filament 1.56.0 from the repository root.

```sh
for material in lamp-mask lamp-streak lamp-blit xray-ghost xray-tire xray-arrow ground-motion; do
  matc -p mobile -a opengl -l 1 \
    -o "app/src/main/assets/materials/$material.filamat" \
    "app/src/main/materials/$material.mat"
done
for material in lamp-cell lamp-cell-blit xray-cell; do
  matc -p mobile -a opengl -l 1 -S \
    -o "app/src/main/assets/materials/$material.filamat" \
    "app/src/main/materials/$material.mat"
done
matc -p mobile -a opengl -l 1 -TPASS=Trail -TGAIN=one -TDEPTH=true \
  -o app/src/main/assets/materials/wind-trail.filamat app/src/main/materials/wind-trail.mat
matc -p mobile -a opengl -l 1 -TPASS=Edge -TGAIN=oneMinusDstAlpha -TDEPTH=false -DOVERLAY \
  -o app/src/main/assets/materials/wind-edge.filamat app/src/main/materials/wind-trail.mat
```

`NativeOrbitDamping` uses the viewport height for both axes. At 1920 × 720 a
180 px left drag turns the camera 90° and a 72 px downward drag lifts it 36°.
Once the drag crosses touch slop, its initial travel counts too. Damping consumes
8% of the remaining travel on each pointer move and again on each animation
tick, matching OrbitControls. Delays between ticks stretch the motion in
time. The renderer applies the last fraction before going idle. A preset or a
restored pose cancels any pending drag. Holding a finger stops automatic
rotation. Releasing it resumes rotation while manual inertia is still active.

During a drag the radius comes from the displayed frame. A pinch scales it
by the previous span divided by the new span. Perspective limits correspond
to 2 and 120 units for a body five units long. The limits also apply when
the fingers reverse direction before the next frame. Orthographic zoom changes
the frustum while the camera stays outside the body. Saved poses keep the
perspective-equivalent framing distance in either projection. On API 28 the
texture timestamp can arrive after the last frame notification, so even a
restore with no completion callback needs the deferred timestamp check.
Saving a view or leaving a desktop reads the latched timestamp on demand
and looks up its completed frame. The startup photo keeps the pose matched
at capture time, even if a newer frame arrives before the cache write.

An automatic opening view pauses orbit during its camera flight. Once it arrives,
continuous orbit resumes at the new elevation. The custom camera cycle waits
until the event is over, including the two-second hold after closing.

The 30° framing includes a depth allowance. Changing the field of view
scales the whole distance by the ratio of the old and new half-angle
tangents. This preserves the apparent size at the camera target. The
`damping` check measures that scale at 25° and 50° both on the front
preset and after releasing a drag.

At 40 km/h the renderer creates three depth-tested airflow trails. They share the
wheel animation's frame requests and disappear below the threshold. The Gradle
asset task samples 56 heights from each body mesh, including the GLB node transforms.
Each 240-byte profile loads on the model worker at the first qualifying speed. A
missing profile leaves only the side trails. Nine control points define a centripetal
Catmull–Rom curve for each path. The Android `wind` test measures the roof and
both side trails separately on the HEV and GT. It also checks that the trails
preserve alpha outside the body. The main pass adds light over the car with
depth testing. A second pass uses the inverse destination alpha to draw the
exposed portions after color grading. Both share the 48 vertices per lane.
The second pass runs only while the trails are visible.

The X-ray shell uses one white material with a smoothed Fresnel ramp. Its
opacity ranges from 2.4% to 6.6%. The ground texture stays visible during
the dissolve. The renderer loads the X-ray shaders on demand.
The open cylinders around active tyres add light on both faces, preserve
alpha and reverse their chevrons during regeneration. Motor halos use
small camera-facing quads. Each active axle draws nine four-sided cones
following the tangent of the high-voltage path. They complete a circuit
in 2.5 seconds. The halos share the camera plane in perspective and
orthographic views. Each axle uses one draw. The `xray-arrow` material
adds light from the halo texels without changing destination alpha and
covers the background under the solid cone texels. If the material is
unavailable the renderer uses the glTF alpha blend for both.

Each update fills one of three reusable 4,860-byte vertex buffers per
active axle. A Filament callback returns the buffer for reuse. If all
three are in flight, the renderer keeps the last geometry until a buffer
is available. The cable mesh itself stays fixed.

## Native lighting and ground contact

The lighting controls mark inferred position and brake lights with
`auto`. Manual selections and their exclusions are the only switch
changes saved by a tap. Braking replaces the dim rear reflection on the
ground with a brighter one while both sets of lenses remain visible.
The HEV and PHEV roof opening has a separate eight-triangle frame. The
shade stays visible up to the last fraction of travel. X-ray hides both.

The build projects the car onto the ground from the key light and from
directly above. Both body types share GLB decoding with lens selection and
airflow. `NativeSceneOpeningAssets.cjs` uses the exported hinges on the HEV
and reconstructs the pivots of the GT. Each of the four doors, the tailgate
and the four doors together get projections at half and full travel.
The filter follows the bounds of each pose. The final projection stays in
the coordinate system of the closed car, keeping the tyre patches stationary.

`NativeSceneGroundAssets.cjs` uses a 64-sample filter for each of five
softness levels. Version 2 files in `scene-ground` start with a 16-byte
header and the ten 128 × 128 opacity planes for the closed car. The six
moving poses follow, each with five RGBA tiles. Red and green store the
key and vertical shadows at half travel. Blue and alpha hold the same
pair at full travel.

When the car is closed, the model worker reads only the header and the
160 KiB of base layers. Once TextureView receives the first complete
model, the renderer schedules low-priority compilation of the motion
material. The first opening requests the complete profile on the asset
worker and the material if it is still missing. The renderer keeps the
separate shadows until those resources are ready. It ignores the result
if another body has replaced the requesting profile. A car that starts
with a panel open requests the full profile with its body.

The worker packs the selected softness into one 128 × 896 texture.
The ground material interpolates the seven tiles on one quad. Motion, gain
and contact change uniforms only. Changing softness replaces the texture
contents. The four-door shortcut uses its joint projection. For unequal
door angles, the joint projection covers the smallest opening. Each door
adds the difference between its own angle and that common angle. Overlap
and simultaneous tailgate movement remain approximate. A missing shader
or version 1 profile falls
back to separate opening shadows. If the profile itself is missing, a
rounded footprint with four tyre contact patches covers the closed car.

Daylight in Dyad and Studio uses a 1.25 exposure factor for the main camera,
rim blur and camera thumbnails. Dim night and equirectangular HDR lighting
retain the original exposure. The windshield uses its own instance of the
existing glass material so its diffuse gain can differ from the side glass
without changing the tint curve.

On bodies with two projectors sharing the same headlight label, the inner
pair belongs to the high beams and the outer pair to the low beams. The
streak mask follows the same assignment. The GT names both groups explicitly.
The fog picker and the factory front lenses use the same white emission.

## Animated paint reflections

The two Android paint packages in `app/src/main/assets/materials` use Filament
1.56.0. Their opaque, map-free paint inputs follow Filament's
[base](https://github.com/google/filament/blob/v1.56.0/libs/gltfio/materials/base.mat.in)
and [specular](https://github.com/google/filament/blob/v1.56.0/libs/gltfio/materials/specular.mat.in)
glTF materials. The build patches only the specular lookup shared by PBR and
clearcoat in the host compiler's
[IBL shader](https://github.com/google/filament/blob/v1.56.0/shaders/src/light_indirect.fs).
The Android Filament libraries and private vehicle assets stay as shipped.

The environment worker masks the ground below the horizon on standard
2:1, top-down Radiance RGBE panoramas. It attenuates each scanline between
vertical texture coordinates 0.44 and 0.52 before Filament filters the
environment. Unsupported encodings pass through unchanged. The paint shader
scrolls reflections in vehicle space, then rotates the lookup to reconcile
the longitude conventions of Three.js and Filament. Dyad and Studio load
directly from cubemaps and skip both operations.

Glass and rims reuse the existing glTF programs. For compatible transparent
glass, the renderer adjusts reflectance while retaining tint and clear coat.
Factory rims use a duplicate material instance with base color and metallic
factor derived from the original or customized finish. Both adjustments
approximate the reflection strength at normal incidence within the supported
range. Glossy edges can still differ from the browser. Unsupported materials
keep their glTF shading. Reusing these programs avoids two shader compilations
on the first frame.

Filament can move components when a different entity is destroyed. Bind
replacement materials to an entity ID and primitive number. Resolve the
current renderable index before restoring the original material. Lamp and
battery masks can reuse that index only within a synchronous mask pass.
The `trimswap` instrumentation case changes bodies and wheels before moving
the door and roof to exercise the next rendered frames.

To rebuild on Apple Silicon with Xcode command-line tools, check out
Filament tag `v1.56.0` and extract the matching
[macOS SDK](https://github.com/google/filament/releases/tag/v1.56.0). Run from the
application repository.

```sh
python3 scripts/generate-native-paint-materials.py --source /path/to/filament-source --sdk /path/to/filament-sdk
```

The generator uses the official host tools and static archives, checks the
pinned source revision and verifies both the warped specular sampler and the
stock diffuse sampler in the resulting GLSL. The license is in `app/src/main/materials/LICENSE.filament`.

The remaining sections describe the WebView version and its browser diagnostics.
See [measuring and performance](measuring-and-performance.md) for that environment.

## The boot intro: a warm reload lies, and "after the intro" needs a real test

**Measured 2026-09-22 on the car.** The intro looked fine on a page reload
(34 fps) and ran at **0.4-3.6 fps on a real cold start**, with a 2-4 s freeze
before the car appeared. A reload keeps the GPU driver's program cache hot;
only a force-stop + launch reproduces a real boot. The probe that does that,
attributes every long task and can A/B, is `scripts/device-boot-probe.mjs`:

```bash
node scripts/device-boot-probe.mjs --cold --arms default,gt,hev --reps 2
node scripts/device-boot-probe.mjs --cold --arms default,default@h6_revealPrewarm=0 --reps 3
node scripts/device-boot-probe.mjs --cold --arms default --profile   # V8 profile per long task
```

It restores `h6_settings_v1`, waits 6 s after any localStorage write before
force-stopping (WebView persists it lazily -- skip that and every "GT" arm
silently boots the saved body), and reports `vis`/focus: if another app has
focus at launch the page stays `hidden` and **boot makes no progress at all**
(no `__app` after 40 s). Measured with YouTube, the OEM HVAC and media windows.

Five separate things were landing in the ~2.5 s intro. All fixed; after, all
three bodies measured **2.5 s, 9-17 fps, worst frame 281-354 ms**:

| Cost in the intro | Fix |
|---|---|
| Car's first visible draw (upload + link): 1.6-2.0 s, clip frozen | `_prewarmCarReveal` draws it in the splash gap (1x1 scissor, REAL framebuffer: in r137 a non-XR render target forces LinearEncoding into the program key, so a scratch target compiles the wrong programs). Off: `localStorage.h6_revealPrewarm='0'` |
| First camera tile render 0.8-1.8 s; light warm-up keys 0.4-0.6 s | gated on `_revealSettled()` |
| X-ray boot desktop: material-clone ghost recompiled every car program, 1.8-2.4 s | `_notifyViewerReady` fetches rig + ghost but shows x-ray only after settle |
| Native layout reply to `revealLauncher()` committed React mid-orbit | held in `_introShellPatch`, flushed by `_endIntroAnimation` |
| `_preloadPowertrain` / `_preloadXrayAssets` on flat timers from model-ready | gated on `_revealSettled()` |

**`!_introActive` does not mean "after the intro".** It is also false for the
4-6 s between the model landing and the clip ending, which is exactly how the
tile render and the warm-up both got in. Use `_revealSettled()`: intro played,
not active, and `REVEAL_SETTLE_MS` since it ended (without the settle, every
held job resumed on the landing frame and froze it 1.1-2.7 s, right as the
widget boards fade in). And a job that re-arms its own timer has to re-check
on every step, not only when the chain starts.

When a long task has no app method in it, profile before guessing. The last
stall here was blamed on the SVG grain layer, which an A/B cleared in one
run; the profile named it at once (`loop > render > ... > Ps`, a program link)
and `renderer.info.programs` diffed per frame named the material.

## Mixed centerFill: additive materials silently destroy the alpha channel

`centerFill: 'mixed'` puts the Bing wallpaper behind a TRANSPARENT WebGL canvas
(`scene.background = null`, `setClearColor(0, 0)`), so the drawing buffer's alpha
is load-bearing: it is the car's coverage mask, and anything that writes alpha
where the car is not paints the wallpaper out.

**`THREE.AdditiveBlending` writes alpha.** It is
`blendFuncSeparate(SRC_ALPHA, ONE, SRC_ALPHA, ONE)`, so `dst.a = src.a^2 + dst.a`
and any additive surface drives alpha to 1 across every pixel it covers —
whether or not it adds visible light there. On an opaque background that is
completely invisible, which is why it survived so long. Two surfaces were doing
it, and each one alone turned the whole car pane opaque black:

- the post-FX **bloom / streak overlay quads**, which are full-screen and whose
  composers run `RenderPass` with `clearAlpha = 1`, so their targets carry
  alpha 1 over the entire frame. Triggered by *any* light being on — the
  reported symptom was "no wallpaper", and the headlights happened to be on.
- the **night floor**, a plane 12x the car's size, once it was allowed to draw
  in mixed mode.

`setAdditiveKeepAlpha(THREE, mat)` is the fix: identical RGB factors, alpha
factors `(Zero, One)` so `dst.a` survives untouched. Reach for it for any new
additive material that can cover background pixels. The canvas is
premultiplied-alpha, so colour written where alpha stayed 0 still composites
additively onto the wallpaper — which is exactly right for a light pool falling
on the ground.

**Shadows and light pools are wanted in mixed mode; only the solid floor is
not.** `shadowCatcher` (`ShadowMaterial`, alpha-only) and `nightFloor` (additive)
both composite correctly over the wallpaper. `floorMesh` is opaque asphalt and
must stay hidden — and it has **three** writers, not one: `_setCarSceneVisible`
plus two in the night-mode path. Miss one and the floor reappears on the next
day/night toggle.

**How to bisect this class of bug** (this is what found it, in about four
captures): stop the loop with `cancelAnimationFrame(__app._raf)`, then re-run
the render loop's passes ONE AT A TIME from devtools, screenshotting after each
with `adb exec-out screencap`. Clear-only, scene-only and scene+vignette all
composited over the wallpaper correctly; adding the overlay quad blacked out the
frame. Note `elementsFromPoint` will NOT show `.hv-wallpaper` — it is
`pointer-events: none` — so it cannot tell you whether that layer is painting;
bump its `z-index` above the canvas instead and look.

## Anything that renders outside the loop inherits `autoClear = true`

The main loop ends every frame with `renderer.autoClear = true` (it flips it
off only around the overlay and vignette passes, and puts it straight back).
Anything that renders from OUTSIDE the loop therefore starts by CLEARING the
panel — and if what it then draws is the additive bloom/streak overlay, the
frame is a full-screen flash. That is a one-frame flicker at 14-22 fps, i.e.
50-70 ms, and it is plainly visible.

`_warmupOverlayOnce` did exactly this. It rendered `overlayScene` to the
DEFAULT framebuffer to force the overlay programs to compile, and it fires on
both warm-up paths — the background one after boot, and the synchronous one
that runs when a second body arrives. Symptom: "the screen flickers while
something is loading", which reads like a shadow or mask problem and is not.

Fix, and the pattern for any future warm-up: render into a **4x4 scratch render
target** and restore the previous target. Shader compilation does not care
about the target's size, so a compile-only render never needs the real one. The
same applies to any diagnostic or capture you add — `_generateBlurredWheelTexture`
already gets this right, saving and restoring both the target and the clear
colour around its work.

## The boot hand-off: three things the panel shows before the car does

All three were measured on the car 2026-09-11 with `adb exec-out screencap`
bursts across a cold start. **`screencap` cannot see the hole-punched <video>**,
so the clip itself reads as pure black in every capture — which is exactly what
makes the bursts useful: anything NON-black during the clip is the page leaking
over it.

- **A promoted page layer draws OVER the clip; ordinary page paint does not.**
  The splash goes `background: transparent` (`hv-splash-playing`) so the video
  overlay can show, and the WebView itself is `setBackgroundColor(0)`. The car
  fill's flat `#efefef` on `#hv-root` is punched away correctly and never
  appeared. `.hv-wallpaper` is not: it animates opacity, so Chromium gives it
  its own compositor layer, and the Bing photo was captured covering the whole
  1920x720 panel **4.6 s into the clip**. `.bg-grain::after` is promoted for the
  same reason (it runs an animation).

  `body.hv-splash-up` (set in the markup, cleared by `HavalSplash.releasePage()`
  from `fadeOut` / `dropNow` / the no-splash paths) holds all three back. Add
  any new full-bleed layer to that rule, not just to `hv-boot` — `hv-boot` is
  removed ~2 s AFTER the fade and is about the widget boards.

- **The loading background was flat, because the vignette lives in a shader.**
  `scene.background` was a flat colour and `vignetteIntensity` sat at 0 until
  `_applyBackground` ran, which happened only once the model landed. Measured
  with SKIP during a cold boot: **8.6 s of 239,239,239 across the whole panel**,
  then a step to the settled 156 in the corners / 222 in the middle. That step
  is the "it goes white while the model loads" report. `_applyBackground` now
  runs at scene init (right after the vignette material exists), and
  `_shellBgCss` puts the matching radial on the CSS shell surface for the frames
  before the canvas draws. Residual after: ~6%, ~1.4 s — see that method.

- **`_applyShellViewOffset(0)` does not mean centred; it adds `_userPanPx`.**
  The intro's splash-matching front pose inherited the pan of whatever camera
  the layout restored at boot. Measured against the clip's last frame, same
  metric on both (dark features, y 120-500): clip cx **964.5** top **246**;
  intro cx **827.5** top **183** — 135 px left, 62 px up, exactly the saved pan.
  Width was identical at 274 px, which is why this read as "the car sits a bit
  far" rather than as a shift, and why chasing `INTRO_FRONT_DIST_MUL` or the FOV
  would have been wasted. The intro now zeroes the pan for the hold and eases it
  back over the orbit: measured after, cx **962.5** top **245**.

  **Measure this one from the clip, not from the camera.** `ffmpeg -sseof -0.2`
  gives the hold frame; both silhouettes then come from one thresholding pass.
  Driving `_parkIntroCamera()` from devtools does NOT reproduce the intro —
  `_tickFitCamera` re-applies the layout's view offset the moment
  `_introActive` is false, so the first measurement taken that way was
  contaminated until `_introActive = true` was set by hand.

## Post-boot swaps are badged, not veiled; a new load path has to opt in

Cold boot hides the car until it is finished (`_pendingIntro` ->
`_finishLoading` -> intro). Post-boot loads had nothing, so a MODEL toggle
showed the new body land in the scene, get drawn by the light warm-up, and then
stand there wheel-less for as long as its stock rim took to fetch.

`_beginCarSwap(kind)` / `_endCarSwap()` bracket that window. **They used to
veil it** — canvas host faded to opacity 0, scene culled behind it, finished car
faded back in. That fade was removed on request: over the light day scene it
read as the whole screen washing out to white. So the rebuild IS visible again,
by choice. What is left is `_endCarSwap`'s flush of the debounced blur capture
(so a new rim never appears wearing the previous rim's smear) and the badge.
The veil's CSS (`.hv-swapping` / `.hv-swap-in`) is still in the file; restoring
it is re-adding the two class toggles in `_beginCarSwap` / `_endCarSwap`.

**The badge is the only feedback a post-boot load has.** `.hv-boot-center`
carries both it and the cold-boot spinner, keyed on `_carSwapLabel`:

- no label (cold boot) — bare ring, flex-centred on the panel, unchanged.
- label — small pill (`.hv-badge`, ring + `LOADING MODEL` / `LOADING WHEEL`)
  placed by `_positionSwapBadge`.

Two things that shipped wrong here, both of which look fine on a dark screen:

- **The bare ring is invisible in day mode.** Its track is
  `rgba(255,255,255,.14)` and the caption 62% white — styled for the dark boot
  shell, then reused over a near-white day scene and, in mixed centerFill, over
  an arbitrary Bing photo. Hence the pill's backing fill. Not
  `backdrop-filter`: that buys nothing a flat fill does not, and costs a blur
  of the live canvas on the MMI.
- **Do not anchor the badge on the world point under the car's centre.** The
  camera looks DOWN at the car, so `(fitCenter.x, bottom, fitCenter.z)`
  projects onto the middle of the bodywork and the badge lands across the
  doors. `_positionSwapBadge` projects all eight fit-box corners and takes the
  lowest one on SCREEN, which is under the car from any angle. Nor is the panel
  centre right — `_shellCameraTarget` shifts the car into whatever gap the
  widget boards leave, so a centred indicator is neither on the car nor
  obviously about it.

**If you add a path that sets `loading: true` after boot, call
`_beginCarSwap`.** The end is usually free — every normal path funnels through
`_finishLoading`, which calls `_endCarSwap` — but a path that clears `loading`
on its own must call it too. A 25 s safety timer clears the badge if one is
missed, so the failure mode is a stuck badge for 25 s, not forever.

**`loading: true` is not what raises the badge — `_carSwapLabel` is.** So a
path that fetches something WITHOUT touching `loading` still has to opt in,
and the X-RAY toggle is exactly that one: `_applyPowertrainVisibility` pulls
its own GLB + manifest the first time it is opened and had no feedback of any
kind. It now calls `_beginCarSwap('xray')` and deliberately does NOT set
`loading` — `_syncCarSceneForShell` reads `loading` as "keep the car hidden",
which is the opposite of what a toggle wants. Three things that path has to
get right, and any similar one will too:

- **Badge only when the work is really cold.** `_ensurePowertrain` resolves
  synchronously once the rig exists, so bracketing every press would flash the
  badge for `MIN_BADGE_MS` on every toggle. Test the thing itself
  (`!this._powertrainRig`), not whether a toggle happened.
- **Do not adopt someone else's swap.** `_beginCarSwap` early-returns when one
  is already active; without also testing `!this._carSwapActive` the caller
  would go on to `_endCarSwap` a swap it never started.
- **Give the promise a rejection handler.** A failed load otherwise leaves the
  badge up until the 25 s safety timer fires.

The badge deliberately outlives `loading: false` (`bootCenterDisplay` also keys
off `_carSwapLabel`, and `MIN_BADGE_MS` holds it 340 ms), so a cached swap
still reads as a transition instead of a one-frame blink.

One thing NOT to gate chrome visibility on: `s.loading`. That is what made the
config dock close and re-open on every rim swap;
`!(s.loading && !this._viewerReady)` is the test the rest of the chrome uses.

## X-ray mode is a second model, not a transparency effect

`xray` is `state.powertrainOn`, and it does three separate expensive things.
Measured on the car, interleaved pairs, rig confirmed visible in every ON arm:

| | x-ray off | x-ray on |
|---|---|---|
| draw calls | 178 | **383** |
| triangles | 344,716 | **497,362** |
| `submitMs` | 27.3 | 35.9 |
| GPU backlog (`gl.finish`) | 0.1 ms | 0.1 ms |

1. **It adds the powertrain rig** — 131 meshes, 115,328 triangles. "The car is
   almost transparent so it should be cheap" is backwards: transparency removes
   early-Z and *adds* a whole drivetrain behind the shell.
2. **It never lets the scene idle.** `_tickPowertrainFx` returns true whenever
   the rig is animating, i.e. always. Camera still, nothing moving, three
   interleaved pairs: **4.74 renders/s with x-ray off, 9.69 with it on**, and
   `timerLagP50` 49.3 ms → 105.9 ms.
3. **It used to rebuild post-FX on every single frame.** The tell is
   `postFxPerSec` exactly equalling `rendersPerSec` (9.69 = 9.69 in all three
   arms) while x-ray off ran 1.58 rebuilds against 4.74 renders.

   **`requestRender()` sets `_postFxDirty` unconditionally**, so throttling at
   the call site does nothing — the very next line undoes it. Measured with a
   trap on the flag: `requestRender` was setting it 17.45x/s against the
   throttle's intended 4.49x/s. Hence `requestRender(n, keepPostFx)`; the x-ray
   tick passes `true` and a 5 Hz throttle (`PT_POSTFX_HZ`) is then the only
   thing that invalidates the overlay.

### The ghost body

`_setBodyGhost` used to keep the whole body and clone all ~42 materials into
transparent ones — full draw-call count, no early-Z, and ~44 transparent meshes
in the per-frame depth sort. It is now a purpose-built asset,
`scripts/build-xray-ghost.mjs` (`npm run build:xray-ghost`):

| | draw calls | triangles | size |
|---|---|---|---|
| HEV ghost | 132 → **2** | 142,332 → 58,766 | 12.9 MB → **0.29 MB** |
| GT ghost | 99 → **2** | 128,581 → 48,305 | 6.6 MB → **0.20 MB** |

**Merging matters more than decimating.** The GPU is idle here (backlog
0.1 ms), so the cost is CPU-side draw submission — a 5k-triangle ghost split
across 40 draw calls would be WORSE than a 100k-triangle ghost in one. One
material, no textures, Draco (legitimate: x-ray is not boot-critical).

`window.__xrayGhost(false)` reverts to the material-clone path for A/B.

Three classifier traps, all caught by `--dry` before anything was written:

- a bare `/disc/` matches **"discoloration"** and threw three body panels out.
- the HEV spells its brake discs **`Break_Disks`**, and its meshes are
  **unnamed** — only the node name identifies them. The GT's wheels are
  identifiable **only by material name** (`Wheel`).
- consulting material names then breaks lamps: a GT rear cluster carries
  `Chrome | BrakeLight | PositionLight_Rear`. Structural names decide first;
  materials are a fallback, must ALL read as wheel parts, and a
  `light|lamp|lens` match vetoes.

And two integration bugs worth not repeating:

- **hide the ghost unconditionally when x-ray closes**, not inside the
  "did we hide the shell" branch — the asset arriving mid-toggle re-runs the
  pair and leaves a second see-through car inside the real one.
- **guard the "asset not ready yet" retry.** With `__xrayGhost(false)`,
  `_useGhostBodyModel()` always returns false, the cached promise resolves
  instantly, and the retry re-enters `_setBodyGhost(true)` forever. That hangs
  the page and the WebView reloads under it — which reads as random crashes
  during an A/B, not as a loop.

## X-ray is a draw-call problem, and rendering harder does not help

Measured on the car 2026-09-11, parked, interleaved arms so drift cancels
(`window.__xrayGhost(false)` reverts to the material-clone ghost):

| | material ghost | single-mesh ghost |
|---|---|---|
| frame | 20.94 / 22.99 fps | **46.00 / 46.17 fps** |
| submit | 23.5 / 41.0 ms | 8.0 / 10.9 ms |
| draw calls | 380 | **118** |
| triangles | 497,356 | 271,426 |

The old ghost kept the whole body and cloned all 42 materials into
transparent ones, so x-ray paid the full draw-call count AND lost early-Z AND
added ~44 transparent meshes to the per-frame depth sort. The replacement is a
purpose-built asset -- ONE mesh, ONE material, no textures
(`scripts/build-xray-ghost.mjs`) -- and 141 shell meshes are hidden behind it.

**Optimise draw calls here, not polygons.** `gl.finish()` measures 0.1 ms, so
the GPU is idle and triangle throughput is not the constraint; a 5k-triangle
ghost split across 40 draw calls would be WORSE than a 100k-triangle ghost in
one.

### "Make the loop infinite so it always renders at max FPS" does not work

Frame rate is frame COST, not frame DEMAND. X-ray already renders continuously
(`_tickPowertrainFx` returns true every frame, so the beads and glow keep
asking), and it still sat at 21 fps with the old ghost -- asking more often
could not have helped, because each frame genuinely cost ~45 ms.

Measured the other way round too: parked and idle with x-ray off, a bare rAF
ticks at **59/s with 16.7 ms p50 and 5.1 ms timer lag**. The browser is already
offering ~60 frames a second; the on-demand loop uses one of them because
nothing changed. There is no headroom to unlock by looping -- the frames are
on offer and being declined on purpose.

Rendering unconditionally would cost real things: the main thread is the
bottleneck (GPU idle at 0.1 ms), this SoC is shared with Android Auto and
navigation, and the unit already drifts ~2x thermally over minutes, so
sustained load trades a stable frame rate for a decaying one. A continuous
mode is a BENCH tool -- drive the camera so every frame renders and demand
stops being a variable -- not a shipping mode.

## A tone grade does not need a render target

ENV → TONE (contrast, whites) is Levels, and Levels is affine, so it runs
entirely in the BLEND stage over the default framebuffer: a REVERSE_SUBTRACT
quad lifts the black point, then a `(DST_COLOR, ONE)` quad multiplies. No
texture read, so the 4x MSAA that FXAA would forfeit survives, and the cost is
three cheap draws. See `_applyGrade` for the pass order (lift BEFORE gain, or
every white is clipped then pulled down), the alpha handling for mixed
centerFill, and the 2x ceiling on one gain pass. Anything non-affine (an S-curve,
saturation) cannot be done this way and would need a real target.

It grades the car only. The quads sit at depth 1.0 with `GREATER`, so anything
with `depthWrite: false` (background, shadow planes, night pools) is skipped for
free. The floor does write depth, so it is re-rasterised into stencil on
`GRADE_MASK_LAYER` just before the grade. **Do not replace that pass with a
stencil flag on the floor material:** part roots carry `renderOrder` (lit lamps
go to 14), so car parts drawn after the floor would inherit its mark. A new
ground-like surface that writes depth has to join `GRADE_MASK_LAYER`.

**Not yet measured on the car.** Verified visually on desktop only. Ships at
0/0, which skips every pass.

## Do not set `needsUpdate` on a render target's texture

`_rtSource` / `_rtBlurred` are `WebGLRenderTarget`s. Setting `.texture
.needsUpdate = true` tells three to re-upload the texture from `texture.image`,
which for a render target is empty — it wipes the GL texture. The symptom is
brutal to debug: `readRenderTargetPixels` still returns the old contents, the
mesh still draws (a flat colour test passes), the material still points at the
right texture object, and the sprite renders **pure black**. Two hours went into
chasing a "regression" that was one debug line. If a capture looks wrong,
reload the page before believing any measurement taken after you have poked at
texture state from devtools.

## Wallpaper-only scene suspension

Once loading finishes, the main 3D loop returns before wheel, aperture, camera,
shadow and post-processing work when `_shouldShowCar()` is false. Its lightweight
rAF callback stays scheduled, updates its time origin and keeps the FPS label
alive, so showing the car again resumes normally. Vehicle telemetry and widget
timers are independent and remain active. Model/renderer resources remain in
memory, and initial model loading is unchanged; this is a suspension of ongoing
scene work, not a removal of 3D RAM or startup cost. The hidden-scene test checks
suspension, visible resume and loading, with a negative control.

Suspension leaves the renderer's last pixels intact. `_syncCanvasPointerEvents`
therefore sets only the renderer canvas opacity to `0` whenever `_shouldShowCar()`
is false, synchronously before another frame, and restores the empty inline
opacity when the car returns. The host retains its existing pointer policy:
wallpaper mode still receives canvas gestures, including when the wallpaper is
missing or fails to load; apps-only does not intercept background input.
`test-canvas-scene-visibility.mjs` checks these DOM behaviors in Chromium and
exercises the real frame-request/suspension code with drawing replaced by a
canvas painter. It does not validate GPU rendering or head-unit performance.

On the car, a four-second idle wallpaper sample before the guard recorded 240
camera-animation ticks and zero renderer calls. After installation, the same
observation recorded zero camera ticks and zero renderer calls, including an
explicit request for 20 render frames. These counts verify suspension only;
they are not an interleaved FPS benchmark or a measured swipe speedup.

## Desktop gestures and the restored boot

Normal boot loads the model and renderer and runs the splash/intro handoff above.
The temporary no-3D boot bypass is removed. Desktop fill still controls car
visibility: the shipped Drive desktop uses `mixed`, Focus uses `car`, and Lounge
uses `wallpaper`. Saved camera positions and widget layouts are independent of
that choice. `test-3d-boot.mjs` checks preload reuse, renderer setup and visibility.

The earlier profiling preview reached loading=false on the car with no Three
global, renderer, model or GLB/HDR/Three/powertrain requests. It provided a
baseline for UI measurements, not a total-memory reduction percentage. Those
no-3D measurements do not establish the restored scene's frame rate.

Background touch/mouse gestures bind directly to the renderer canvas through
native listeners. This keeps touchmove/mousemove delivery independent of template event-name casing.
The incoming wallpaper pane uses the live viewport's exact size and cover crop;
the former 30% enlarged feather-mask pane changed crop and jumped at handoff.
The slide and widget fades remain animated. Unchanged automatic theme samples
no longer force an extra desktop commit.

Two fingers capture desktop navigation in the same zone as a one-finger swipe:
the background, widgets, controls and card popups, and not the car orbit disc.
A two-finger press on the car is left for OrbitControls (pan and dolly). The
midpoint drives the existing slide; ending uses the last midpoint so lifting
one finger cannot jump the image. The capture prevents controls receiving the
two-finger move/end and suppresses its trailing click. Existing editing/modal
blockers remain. One-finger background navigation and interactive controls
keep their normal behavior. Touch listeners are removed on unmount. Test:
`test-desktop-slide.mjs` (crop, native gesture delivery, two-finger midpoint
on and off the car, and negative controls).

The splash video, held-frame canvas and native skip button use the original
handoff. `test-splash.mjs` checks clip completion, skip, failure fallback,
decoder-element cleanup and the explicit `nosplash` diagnostic path, with
negative controls. Existing music keeps the clip muted.

The clip can be turned off. `h6_settings_v1.introVideo === false` never assigns
the file (same hand-off as `?nosplash`, and the native PULAR button comes down
at once). The switch is in the layout manager: Aparência → Vídeo de abertura.
Skipping the clip asks once, in Portuguese, whether to turn it off. A skip
while the boot spinner is still up waits: the question opens only after that
load has finished and the cards and widgets are up. Letting the clip play out
does not ask. Sim stores `introVideo: false`. Não leaves it on and may ask again.
Não perguntar de novo stores `introVideoPrompt: false` and keeps the clip. A missing
key means the clip plays and the question is allowed. `test-intro-video.mjs`
covers the offer rule, the setting and the three answers.

On-device verification of 1.0.25-preview.1 confirmed decoded splash frames,
intro completion, video removal and a loaded model with no application error.
Switching through Drive, Lounge and Focus settled with one active widget page
and the car visible only in the two car layouts. This was a functional check,
not a frame-rate comparison against the earlier no-3D build.

A four-run old/new/new/old crop comparison on the no-3D car preview recorded
a 150 ms maximum rAF gap in both new runs; the comparable old return direction
recorded 183 ms. The old forward run had a 1.55-second late task, so it cannot
establish a clean paired speedup. Desktop React commits still produced 53–101 ms
tasks. This change fixes image geometry and input delivery; it does not establish
that all main-thread stalls are gone.


### Visited desktop widget cache (1.0.17 preview)

The widget board has one template, compiled once into a memoized React child.
Reading a template's `innerHTML` lowercases its attribute names before the
runtime compiler sees them. `support.js` maps mouse, touch and pointer events
(including pointer capture) back to React's canonical prop names. The raw-HTML
path still preserves camel-case attributes. `test-template-events.mjs` executes
the real compiler through both paths in Chromium, checking every template event
binding plus each explicit event mapping for prop name, handler identity and
invocation; each mapping has a negative control.
Each visited desktop retains its own keyed page and last view; inactive pages
remain mounted, invisible, with CSS animations paused. Deleted desktops evict
their pages. The active view freezes during a slide and refreshes after teardown.
Pages translate with the wallpaper; the native bottom strip keeps its existing
fade. First visits still mount widgets. Configuration and telemetry refresh on
activation. Imperative climate, power, graph, media and energy painters select
active pages only; the shared clock runtime excludes inactive pages.

Device verification retained the identical clock and page DOM nodes across a
round trip: zero hidden clock refreshes, refreshes resumed on activation, no
application error. Local retention tests include a negative control that removes
the slide freeze.

A five-second trace of a first visit measured a 17 ms median and p95 frame
interval, but a 329 ms maximum and five intervals above 50 ms. This is not an
A/B speed claim: root commits, native strip updates and first visits still cause
long tasks. Retention removes remounts on revisits, not all remaining stalls.
