# Releasing

Two things are published separately, on purpose:

| What | Where | Changes |
|---|---|---|
| **Code and the APK** | this repository, GitHub Releases | every release |
| **Asset bundle** (3D models, images) | private repo `netseek/haval-h6-assets`, as a release asset | only when the art changes |

`assets.lock.json` is the link between them: it names one bundle by version and
sha256, so a given commit always builds with the same art.

## One-time setup

### 1. The release signing key

Generate it **on your own machine**, once, and never commit it:

```bash
keytool -genkeypair -v -keystore impulse-home-release.jks -alias impulse-home \
  -keyalg RSA -keysize 4096 -validity 10000
```

Keep the `.jks` and its passwords in a password manager, with a second backup:
**if the key is lost, no installed car can ever update again** (Android refuses an
update signed by a different key; the app must be uninstalled first, which wipes
its settings).

Print the certificate fingerprint you will publish and pin:

```bash
keytool -list -v -keystore impulse-home-release.jks -alias impulse-home | grep SHA256
```

### 2. Secrets and variable

The release job runs in the `release` environment (Settings -> Environments), whose deployment
policy accepts `v*` tags only. Everything that signs or ships the APK is an environment secret
there, so a collaborator with write access cannot read it from a branch or a pull request.
`ASSETS_TOKEN` stays a repository secret because CI reads it too.

| Name | Where | Kind | Value |
|---|---|---|---|
| `KEYSTORE_BASE64` | `release` environment | secret | `base64 -w0 impulse-home-release.jks` |
| `KEYSTORE_PASSWORD` | `release` environment | secret | store password |
| `KEY_ALIAS` | `release` environment | secret | `impulse-home` |
| `KEY_PASSWORD` | `release` environment | secret | key password |
| `DRIVE_TV_CLIENT_ID`, `DRIVE_TV_CLIENT_SECRET` | `release` environment | secret | the Google client of type "TVs and limited input devices" (cloud copy); missing, the Nuvem card says Indisponível |
| `DROPBOX_APP_KEY` | `release` environment | secret | the Dropbox app's key (no secret: PKCE) |
| `ASSETS_TOKEN` | repository | secret | fine-grained PAT, **read-only** `Contents` on `haval-h6-assets` only |
| `RELEASE_SIGNER_SHA256` | repository | variable | the fingerprint above, no colons; the workflow refuses to publish if the key differs |

### 3. Branch protection on `main`

Require a pull request, require the `tests` and `android` checks, block force
pushes. `CODEOWNERS` then makes you the required reviewer.

Two rulesets (Settings -> Rules) complete it, both with repository admins as the only bypass:

- **Release tags:** `refs/tags/v*` cannot be created, moved or deleted. Together with the
  environment's tag policy, only an admin can start a signed release.
- **Release branches:** `preview` and `feat/release-*` need a pull request and cannot be deleted
  or force-pushed.

## The key-rotation lineage

The release workflow selects the newest installed Android build tools
directory containing executable copies of both `zipalign` and `apksigner`.
It uses that directory for alignment, signing and verification.

The first builds of this app were signed with a debug key. `release/signing-lineage.bin` proves to
Android that the release key is that key's successor, so a device that still has the old build
updates in place and keeps its data (settings, trip history) instead of having to uninstall.

It was made once with `apksigner rotate` (old signer: the debug keystore; new signer: the release
keystore) and holds certificates and signatures only: nothing secret, so it is committed. The release
workflow applies it to every build with `apksigner sign --lineage` and refuses to publish an APK whose
lineage has fewer than two signers. Only the v3 signature scheme can carry a rotation (v1 and v2 would
demand the old private key), so the APK is **v3-only and needs Android 9 or newer**, which is every
head unit this app targets. Verify such an APK with `apksigner verify --min-sdk-version 28`; the default
check assumes the manifest's minSdk 23 and rejects an APK without v1.

Never delete or regenerate it. A device that has accepted a lineage-signed build only takes updates
signed by the last key in the chain. To rotate again, extend the chain with
`apksigner rotate --in release/signing-lineage.bin --old-signer ... --new-signer ...`.

## Publishing new art

```bash
node scripts/pack-assets.mjs --version 1.1.0 --src <folder with the full assets/> --lock
gh release create assets-v1.1.0 dist/assets-1.1.0.tar.gz -R netseek/haval-h6-assets \
  --title "Assets 1.1.0" --notes "..."
git add assets.lock.json && git commit -m "assets: 1.1.0"
```

The bundle is everything under `assets/` except path segments starting with `_`
(aapt drops those from the APK anyway) and the entries in
`scripts/assets-exclude.txt`.

## Cutting a release

```bash
git tag v1.2.0 && git push origin v1.2.0
```

* `v1.2.0` is a stable release; `v1.2.0-preview.1` is a pre-release.
* Use decimal components without leading zeros. Minor and patch each range from 0 to 99.
  The computed code must be between 1 and 2,147,483,647 inclusive.
* `versionCode` is `major*10000 + minor*100 + patch` (1.2.0 -> 10200). A preview
  and its stable release share a `versionCode`, so promoting `1.2.0-preview.3` to
  `1.2.0` is not an upgrade for Android: bump the patch number instead.
* It publishes `impulse-home.apk` and `latest.json`.

## Channels

| Channel | Branch | Tags | Manifest URL (never changes) |
|---|---|---|---|
| stable | `main` | `v1.2.0` | `https://github.com/netseek/impulse-home/releases/download/channel-stable/latest.json` |
| preview | `preview` | `v1.2.0-preview.1` | `https://github.com/netseek/impulse-home/releases/download/channel-preview/latest.json` |

* A stable tag must be on `main`. A preview tag may be on `preview` or `main`.
* New work lands on `preview`; when it has proven itself, merge `preview` into
  `main` and tag a stable release.
* The workflow overwrites `latest.json` on the `channel-<name>` release after every
  release, so Impulse follows a channel through one fixed URL.
* The asset bundle needs no channel: every commit pins its own bundle in
  `assets.lock.json`. A preview commit pins a newer bundle; `main` adopts it when
  `preview` is merged.

## Updating on the car

Impulse reads `latest.json`, compares `versionCode`, downloads `apkUrl`, and
should check `sha256` and `signerSha256` before installing. (That check lives in
Impulse, not here.)
