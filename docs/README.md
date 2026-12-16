# Documentation

How the documentation is organised. Agents: start from [AGENTS.md](AGENTS.md), which holds the rules
for working in this repository. Every document under `docs/` is listed here, and a test
(`scripts/test-docs.mjs`) fails if one is missing or a link is broken.

## Project

| Document | What it covers |
|---|---|
| [AGENTS](AGENTS.md) | The guide for AI agents: where to look and eight ground rules |
| [CONTRIBUTING](CONTRIBUTING.md) | Building, testing and sending a change |
| [SECURITY](SECURITY.md) | Reporting a vulnerability and verifying a release |
| [THIRD_PARTY](THIRD_PARTY.md) | Credits and licenses of everything that is not ours |

## Engineering notes

Measurements identify the device and build used for each result.

| Document | What it covers |
|---|---|
| [measuring-and-performance](engineering/measuring-and-performance.md) | Read-only head unit sampling, frame timing and comparison methodology |
| [rendering-and-boot](engineering/rendering-and-boot.md) | Direct launch, cached frames, camera, Filament lighting and paint materials |
| [wheels](engineering/wheels.md) | Spin as a sampling problem, rim fitting and balance, the blur sprite and its two layers, measuring without fooling yourself |
| [vehicle-data-and-impulse](engineering/vehicle-data-and-impulse.md) | Refuel detection, the fuel-litres derivation, hazard and mirror findings, the navigation card's geocoder, the range forecast ledger |
| [assets-build-and-devices](engineering/assets-build-and-devices.md) | The asset bundle, retiring and editing models, standalone bodies, reaching the car and the emulator |
| [state-machines](engineering/state-machines.md) | Field inventory, TLA+ models, Java replay, regression witnesses and scope |
| [Baseline and audit ledger](LEDGER.md) | Build, coverage, performance samples, module review, open findings and mutation results |
| [testing](engineering/testing.md) | The test base, the lists that shape a run, CI, and how to keep it current |

## Emulator measurements

| Document | What it covers |
|---|---|
| [Android 9 performance](engineering/performance-android-9.md) | Official 1.0.2 and native preview at 1920 × 720 in DEMO mode, including startup, restored camera, 3D rendering, CPU, memory and interactions |

## Architecture

| Document | What it covers |
|---|---|
| [ui-surfaces](architecture/ui-surfaces.md) | The vocabulary: card (native rail), widget (the board), popup (the focused workspace) and how they connect |
| [android-shell](architecture/android-shell.md) | Native Android build, Filament, desktop, broadcasts, preference migration and emulator tests |

## Features

| Document | What it covers |
|---|---|
| [media-card](features/media-card.md) | Now playing, transport and the app behind it |
| [driving-card](features/driving-card.md) | Drive mode, power mode and energy recovery |
| [clock-card](features/clock-card.md) | Four clock faces, settings, Canvas rendering and scheduling |
| [energy-workspace](features/energy-workspace.md) | Instant, trip and history data: the recorder, the maps, the insights |
| [city-and-road-consumption](features/city-and-road-consumption.md) | City / road detection from the speed pattern, consumption and share per class |
| [trips-and-recordings](features/trips-and-recordings.md) | The plan for one trip player joining camera recordings and trip consumption |
| [camera-recordings](features/camera-recordings.md) | Where clips are written, and the copy into the driver's Drive or Dropbox |
| [trip-viewer](features/trip-viewer.md) | The trips, their consumption and their video on a PC: one page on the USB stick or beside the cloud copies |
| [power-flow](features/power-flow.md) | The chassis overlay: data contract, SOC modules, flow and motion |

## Vehicle data

| Document | What it covers |
|---|---|
| [signals-and-limits](vehicle-data/signals-and-limits.md) | What each widget reads, what is simulated, and what it must say about it |
| [oem-reference](vehicle-data/oem-reference/README.md) | A generic reference for the maker's software: packages, properties, evidence levels, open questions |
| [energy-assistant](vehicle-data/oem-reference/energy-assistant.md) | The maker's energy application: screens, keys, and what this app does beyond it |

## Release

| Document | What it covers |
|---|---|
| [RELEASING](release/RELEASING.md) | The signing key, the secrets, the two channels, cutting a release |

## Adding or changing a document

Follow [AGENTS.md](AGENTS.md): add only what is relevant, put each fact in one place, keep personal
data and agent memory out, and add the file to the table above. Screenshots in `docs/images/` come
from an emulator with simulated data.
