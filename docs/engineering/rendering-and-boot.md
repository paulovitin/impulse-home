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
