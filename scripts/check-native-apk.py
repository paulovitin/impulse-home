"""Check compiled launcher APKs for legacy web dependencies and matching assets."""

import argparse
import hashlib
from pathlib import Path
import re
import struct
import subprocess
from xml.etree import ElementTree
from zipfile import ZipFile


WEB_FILES = (".html", ".htm", ".js", ".mjs", ".cjs", ".wasm", ".css", "/app-splash.mp4")
WEB_TYPES = (b"Landroid/webkit/", b"Landroidx/webkit/", b"Lorg/chromium/",
             b"Ljavax/script/", b"Lorg/mozilla/javascript/")
MODELS = ("haval-h6-hev-lite.glb", "haval-h6-gt-lite.glb",
          "haval-h6-hev-ghost.glb", "haval-h6-gt-ghost.glb", "power/haval-powertrain.glb")


def dex_types(data):
    # Only follow type descriptors. Backup paths and package filters can
    # legitimately contain the word WebView in ordinary string literals.
    if not data.startswith(b"dex\n"):
        raise ValueError("Unexpected DEX header")
    strings, string_table, types, type_table = struct.unpack_from("<4I", data, 56)
    if not strings or not types:
        raise ValueError("Missing DEX tables")
    for i in range(types):
        index, = struct.unpack_from("<I", data, type_table + 4 * i)
        if index >= strings:
            raise ValueError("Invalid DEX descriptor index")
        offset, = struct.unpack_from("<I", data, string_table + 4 * index)
        # Skip the ULEB128 UTF-16 length. The prefixes we check are ASCII.
        while data[offset] & 128:
            offset += 1
        offset += 1
        yield data[offset:data.index(b"\0", offset)].lstrip(b"[")


def inspect_apk(path, with_models):
    with ZipFile(path) as apk:
        names = apk.namelist()
        dex = [name for name in names if re.fullmatch(r"classes\d*\.dex", name)]
        if not dex or len(set(names)) != len(names):
            raise ValueError(f"{path.name}: missing DEX or duplicate ZIP entry")
        web = [name for name in names if name.lower().endswith(WEB_FILES)]
        refs = {t for name in dex for t in dex_types(apk.read(name)) if t.startswith(WEB_TYPES)}
        if web or refs:
            raise ValueError(f"{path.name}: web files {web[:3]}, web types {sorted(refs)[:3]}")
        if with_models:
            for model in MODELS:
                with apk.open("assets/www/assets/" + model) as data:
                    if data.read(4) != b"glTF":
                        raise ValueError(f"Invalid model header: {model}")
        assets = {name: hashlib.sha256(apk.read(name)).digest() for name in names
                  if name.startswith("assets/") and not name.endswith("/")}
        if not assets:
            raise ValueError(f"{path.name}: no packaged assets")
        print(f"{path.name}: {len(dex)} DEX, {len(assets)} assets, "
              f"{sum(name.endswith('.glb') for name in assets)} GLBs")
        return assets


ANDROID = "{http://schemas.android.com/apk/res/android}"
NATIVE = "com.havalh6.impulsenative"
COMPANION = "br.com.redesurftank.havalshisuku"
COMMAND_ACTIONS = ("ACTION_VEHICLE_COMMAND", "ACTION_UPDATE_CAR_DATA")


def manifest(path, package):
    data = subprocess.check_output(["apkanalyzer", "manifest", "print", str(path.resolve())])
    root = ElementTree.fromstring(data)
    app = root.find("application")
    if root.get("package") != package or app is None:
        raise ValueError(f"{path.name}: expected {package}")
    if app.get(ANDROID + "enabled", "true") != "true" or app.get(ANDROID + "testOnly", "false") != "false":
        raise ValueError(f"{path.name}: disabled or test-only application")
    sdk = root.find("uses-sdk")
    minimum = sdk.get(ANDROID + "minSdkVersion", "1") if sdk is not None else "1"
    if not minimum.isdecimal() or int(minimum) > 28:
        raise ValueError(f"{path.name}: minSdkVersion={minimum} incompatible with Android 9")
    # Android 9 reports the long version code, including versionCodeMajor.
    low = root.get(ANDROID + "versionCode", "0")
    major = root.get(ANDROID + "versionCodeMajor", "0")
    if not low.isdecimal() or not major.isdecimal():
        raise ValueError(f"{path.name}: invalid versionCode")
    return app, (int(major) << 32) | int(low)


def signers(path):
    output = subprocess.check_output(["apksigner", "verify", "--min-sdk-version", "28",
                                      "--max-sdk-version", "28", "--print-certs", str(path.resolve())], text=True)
    result = set(re.findall(r"^Signer #\d+ certificate SHA-256 digest: ([a-fA-F0-9]{64})\s*$", output, re.M))
    if not result:
        raise ValueError(f"{path.name}: no Android 9 signer")
    return result


def check_companion(launcher, companion):
    _, launcher_code = manifest(launcher, NATIVE)
    app, companion_code = manifest(companion, COMPANION)
    name = ANDROID + "name"
    levels = [m.get(ANDROID + "value", "") for m in app.findall("meta-data")
              if m.get(name) == "impulse.native.commands"]
    if len(levels) != 1 or not levels[0].isdecimal() or int(levels[0]) < 1:
        raise ValueError(f"Missing native command support in companion versionCode={companion_code}")
    unavailable = []
    for action in COMMAND_ACTIONS:
        expected = COMPANION + "." + action
        handlers = [r for r in app.findall("receiver")
                    if r.get(ANDROID + "enabled", "true") == "true"
                    and r.get(ANDROID + "exported") == "true"
                    and any(a.get(name) == expected for a in r.findall("intent-filter/action"))]
        if len(handlers) != 1:
            unavailable.append(action)
        else:
            # Exported components inherit the app permission unless explicitly cleared.
            # Matching signers alone do not prove that the sender holds the grant.
            permission = handlers[0].get(ANDROID + "permission", app.get(ANDROID + "permission"))
            if permission:
                unavailable.append(f"{action} (sender permission {permission} unverified)")
    if unavailable:
        raise ValueError(f"Companion versionCode={companion_code}: expected one accessible, exported receiver "
                         "per action. Check " + ", ".join(unavailable))
    if signers(launcher) != signers(companion):
        raise ValueError("Launcher and companion have different Android 9 signers")
    print(f"Android 9: launcher versionCode={launcher_code}, companion versionCode={companion_code}, "
          "matching APK signers, native capability and both command receivers")
    return {NATIVE: launcher_code, COMPANION: companion_code}


def check_installed(serial, launcher, companion, versions):
    """Compare an already verified pair to the enabled apps for the current user. Read-only."""
    if not serial.strip():
        raise ValueError("Select one Android device by serial")

    def shell(*args):
        return subprocess.check_output(["adb", "-s", serial, "shell", *args],
                                       timeout=30, text=True).strip()

    if shell("getprop", "ro.build.version.sdk") != "28":
        raise ValueError("The installed pair check requires Android 9")
    user = shell("am", "get-current-user")
    if not re.fullmatch(r"\d+", user):
        raise ValueError("Unknown Android user")
    # The launcher is often the first APK to change. Its mismatch must not
    # hide an old Companion or a missing command receiver on the same unit.
    issues = []
    for package, apk in ((NATIVE, launcher), (COMPANION, companion)):
        entries = shell("pm", "list", "packages", "-e", "-f", "--user", user, package).splitlines()
        paths = [line[len("package:"):].rsplit("=", 1)[0] for line in entries
                 if line.startswith("package:") and line.endswith("=" + package)]
        if len(paths) != 1:
            issues.append(f"{package}: missing, disabled or ambiguous for Android user {user}")
            continue
        # adb shell passes arguments through a remote shell. Allow only APK file paths.
        if not re.fullmatch(r"/[a-zA-Z0-9_./+=~-]+\.apk", paths[0]) or ".." in paths[0].split("/"):
            raise ValueError(f"{package}: unexpected APK path")
        digest = shell("sha256sum", paths[0]).split()
        if not digest or digest[0] != hashlib.sha256(apk.read_bytes()).hexdigest():
            # A matching code cannot replace the digest. Older vendor shells may lack this diagnostic.
            installed = "unknown"
            try:
                listing = shell("pm", "list", "packages", "--show-versioncode", "--user", user, package)
                codes = re.findall(r"^package:" + re.escape(package) + r" versionCode:([0-9]+)\r?$", listing, re.M)
                if len(codes) == 1:
                    installed = codes[0]
            except subprocess.SubprocessError:
                pass
            issues.append(f"{package}: installed versionCode={installed}, expected versionCode={versions[package]}. "
                          f"Installed APK differs from {apk.name}")
    unavailable = []
    for action in COMMAND_ACTIONS:
        receivers = shell("cmd", "package", "query-receivers", "--components", "--user", user,
                          "-a", COMPANION + "." + action, "-p", COMPANION).splitlines()
        if len(receivers) != 1 or not re.fullmatch(re.escape(COMPANION) + r"/[\w.$]+", receivers[0]):
            unavailable.append(action)
    if shell("am", "get-current-user") != user:
        raise ValueError("Android user changed during the check")
    if unavailable:
        issues.append("Expected one active companion receiver per action. Check " + ", ".join(unavailable))
    if issues:
        raise ValueError("\n".join(issues + ["Android 9: compatibility unverified"]))
    print("Android 9: both installed APKs match and both actions resolve. No commands sent.")


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--with-models", action="store_true", help="Require vehicle and powertrain GLBs")
    parser.add_argument("--companion", type=Path, help="Verify the companion APK against the first launcher APK")
    parser.add_argument("--installed", metavar="SERIAL", help="Read-only comparison of the verified pair via adb")
    parser.add_argument("apk", type=Path, nargs="+")
    args = parser.parse_args()
    if args.installed is not None and not args.companion:
        parser.error("--installed requires --companion and the matching native launcher APK")
    if args.companion:
        versions = check_companion(args.apk[0], args.companion)
    reference = inspect_apk(args.apk[0], args.with_models)
    for path in args.apk[1:]:
        assets = inspect_apk(path, args.with_models)
        changes = sorted(k for k in reference.keys() | assets.keys() if assets.get(k) != reference.get(k))
        if changes:
            raise ValueError(f"{path.name}: {len(changes)} asset differences, including {changes[:3]}")
    if args.installed is not None:
        check_installed(args.installed, args.apk[0], args.companion, versions)


if __name__ == "__main__":
    main()
