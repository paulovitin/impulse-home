"""Offline checks for the optional native launcher and companion pairing test."""

import hashlib
from pathlib import Path
import runpy
import subprocess
from tempfile import TemporaryDirectory
import unittest
from unittest.mock import patch


module = runpy.run_path(str(Path(__file__).with_name("check-native-apk.py")))
check = module["check_companion"]
LAUNCHER = Path("launcher.apk")
SERVICE = Path("service.apk")
TARGET = "br.com.redesurftank.havalshisuku"


def manifest(package, declarations=""):
    return (f'<manifest package="{package}" xmlns:android="http://schemas.android.com/apk/res/android">'
            f'<application>{declarations}</application></manifest>').encode()


def receiver(action):
    return ('<receiver android:exported="true"><intent-filter>'
            f'<action android:name="{TARGET}.{action}"/></intent-filter></receiver>')


class PairTest(unittest.TestCase):
    def setUp(self):
        self.launcher = manifest("com.havalh6.impulsenative")
        self.service = manifest(TARGET, '<meta-data android:name="impulse.native.commands" android:value="1"/>'
                                + receiver("ACTION_VEHICLE_COMMAND") + receiver("ACTION_UPDATE_CAR_DATA"))
        self.signers = {LAUNCHER: "a", SERVICE: "a"}
        sdk = patch.object(subprocess, "check_output", side_effect=self.sdk_output)
        sdk.start()
        self.addCleanup(sdk.stop)

    def sdk_output(self, args, **kwargs):
        path = Path(args[-1]).name
        if args[0] == "apkanalyzer":
            return self.launcher if path == LAUNCHER.name else self.service
        self.assertEqual(args[:6], ["apksigner", "verify", "--min-sdk-version", "28", "--max-sdk-version", "28"])
        return "Signer #1 certificate SHA-256 digest: " + self.signers[Path(path)] * 64

    def test_pair(self):
        self.launcher = self.launcher.replace(b"<manifest ", b'<manifest android:versionCode="5" ')
        self.service = self.service.replace(b"<manifest ", b'<manifest android:versionCode="47" android:versionCodeMajor="1" ')
        self.assertEqual(check(LAUNCHER, SERVICE), {module["NATIVE"]: 5, TARGET: (1 << 32) + 47})

    def test_missing_receivers_are_reported_together(self):
        self.service = self.service.replace(b'android:exported="true"', b'android:exported="false"')
        with self.assertRaises(ValueError) as error:
            check(LAUNCHER, SERVICE)
        for action in ("ACTION_VEHICLE_COMMAND", "ACTION_UPDATE_CAR_DATA"):
            self.assertIn(action, str(error.exception))

    def test_receiver_permission_is_not_implied_by_matching_signers(self):
        original = self.service
        for element, count in [(b"receiver", 1), (b"application", 2)]:
            with self.subTest(element=element):
                self.service = original.replace(b"<" + element, b"<" + element + b' android:permission="example.PRIVATE"', 1)
                with self.assertRaisesRegex(ValueError, "example.PRIVATE") as error:
                    check(LAUNCHER, SERVICE)
                self.assertIn("ACTION_VEHICLE_COMMAND", str(error.exception))
                self.assertEqual("ACTION_UPDATE_CAR_DATA" in str(error.exception), count == 2)
        self.service = self.service.replace(b"<receiver ", b'<receiver android:permission="" ')
        check(LAUNCHER, SERVICE)

    def test_android_9_min_sdk(self):
        for target in ("launcher", "service"):
            with self.subTest(target=target), patch.object(self, target, getattr(self, target).replace(
                    b"<application>", b'<uses-sdk android:minSdkVersion="29"/><application>')):
                with self.assertRaisesRegex(ValueError, "minSdkVersion"):
                    check(LAUNCHER, SERVICE)

    def test_legacy_companion_reports_version(self):
        self.service = self.service.replace(b"<manifest ", b'<manifest android:versionCode="47" ')
        self.service = self.service.replace(b'impulse.native.commands', b'other')
        with self.assertRaisesRegex(ValueError, "versionCode=47"):
            check(LAUNCHER, SERVICE)

    def test_mismatched_signer(self):
        self.signers[SERVICE] = "b"
        with self.assertRaisesRegex(ValueError, "signers"):
            check(LAUNCHER, SERVICE)

    def test_wrong_launcher(self):
        self.launcher = manifest("com.havalh6.viewer.nativepreview")
        with self.assertRaisesRegex(ValueError, "expected"):
            check(LAUNCHER, SERVICE)

    def test_unusable_service(self):
        original = self.service
        for old, replacement in [
            (b"<application>", b'<application android:testOnly="true">'),
            (b'android:value="1"', b'android:value="0"'),
            (b'android:exported="true"', b'android:exported="false"'),
            (b"<receiver ", b'<receiver android:enabled="false" '),
            (b"ACTION_UPDATE_CAR_DATA", b"OTHER_ACTION"),
            (b"ACTION_VEHICLE_COMMAND", b"OTHER_ACTION"),
            (b"</application>", receiver("ACTION_VEHICLE_COMMAND").encode() + b"</application>"),
        ]:
            with self.subTest(replacement=replacement), self.assertRaises(ValueError):
                self.service = original.replace(old, replacement, 1)
                check(LAUNCHER, SERVICE)


class InstalledPairTest(unittest.TestCase):
    def setUp(self):
        temp = TemporaryDirectory()
        self.addCleanup(temp.cleanup)
        native = module["NATIVE"]
        self.apks = {p: Path(temp.name) / (p + ".apk") for p in (native, TARGET)}
        self.replies = {("getprop", "ro.build.version.sdk"): "28", ("am", "get-current-user"): "10"}
        for package, file in self.apks.items():
            file.write_bytes(package.encode())
            path = f"/data/app/{package}-AbC==/base.apk"
            self.replies["pm", "list", "packages", "-e", "-f", "--user", "10", package] = (
                f"package:/data/app/extra/base.apk={package}.test\r\npackage:{path}={package}")
            self.replies["sha256sum", path] = hashlib.sha256(file.read_bytes()).hexdigest() + "  " + path
        for action in ("ACTION_VEHICLE_COMMAND", "ACTION_UPDATE_CAR_DATA"):
            self.replies["cmd", "package", "query-receivers", "--components", "--user", "10",
                         "-a", TARGET + "." + action, "-p", TARGET] = TARGET + "/.Receiver"

    def verify(self):
        # Only these read-only shell calls are allowed, all on the chosen serial.
        def adb(args, **kwargs):
            self.assertEqual(args[:4], ["adb", "-s", "selected", "shell"])
            if "--show-versioncode" in args and tuple(args[4:]) not in self.replies:
                raise subprocess.CalledProcessError(1, args)
            return self.replies[tuple(args[4:])]
        with patch.object(subprocess, "check_output", side_effect=adb):
            module["check_installed"]("selected", *self.apks.values(), {p: 47 for p in self.apks})

    def test_installed_pair(self):
        self.verify()

    def test_older_launcher_does_not_mask_companion_or_receiver_failures(self):
        for key in list(self.replies):
            if key[0] == "sha256sum":
                self.replies[key] = "different"
            if key[0] == "cmd":
                self.replies[key] = ""
        for package, version in zip(self.apks, [46, 42]):
            self.replies["pm", "list", "packages", "--show-versioncode", "--user", "10", package] = (
                f"package:{package} versionCode:{version}")
        with self.assertRaisesRegex(ValueError, "compatibility unverified") as error:
            self.verify()
        message = str(error.exception)
        self.assertIn(f"{module['NATIVE']}: installed versionCode=46", message)
        self.assertIn(f"{TARGET}: installed versionCode=42", message)
        for action in module["COMMAND_ACTIONS"]:
            self.assertIn(action, message)

    def test_missing_launcher_still_checks_companion(self):
        del self.replies["sha256sum", f"/data/app/{module['NATIVE']}-AbC==/base.apk"]
        self.replies["pm", "list", "packages", "-e", "-f", "--user", "10", module["NATIVE"]] = ""
        self.replies["sha256sum", f"/data/app/{TARGET}-AbC==/base.apk"] = "different"
        with self.assertRaisesRegex(ValueError, "compatibility unverified") as error:
            self.verify()
        self.assertIn(f"{module['NATIVE']}: missing", str(error.exception))
        self.assertIn(f"{TARGET}: installed versionCode=unknown", str(error.exception))

    def test_different_apk_never_passes_version_comparison(self):
        digest = next(k for k in self.replies if k[0] == "sha256sum" and TARGET in k[1])
        query = ("pm", "list", "packages", "--show-versioncode", "--user", "10", TARGET)
        for reply, expected in [
            (f"package:{TARGET}.preview versionCode:9\npackage:{TARGET} versionCode:45", "installed versionCode=45"),
            (f"package:{TARGET} versionCode:47", "installed versionCode=47"),
            (f"package:{TARGET}.preview versionCode:45", "installed versionCode=unknown"),
            ("Error: Unknown option", "installed versionCode=unknown"),
        ]:
            with self.subTest(reply=reply), patch.dict(self.replies, {digest: "different", query: reply}):
                with self.assertRaisesRegex(ValueError, "compatibility unverified") as error:
                    self.verify()
                self.assertIn(expected, str(error.exception))
                self.assertIn("expected versionCode=47", str(error.exception))

    def test_missing_channels_are_reported_together(self):
        queries = [key for key in self.replies if key[0] == "cmd"]
        self.assertEqual(len(queries), 2)
        for missing in (queries[:1], queries[1:], queries):
            with self.subTest(missing=missing), patch.dict(self.replies, {key: "" for key in missing}):
                with self.assertRaises(ValueError) as error:
                    self.verify()
                for key in queries:
                    self.assertEqual(key[-3].split(".")[-1] in str(error.exception), key in missing)

    def test_unverified_installations(self):
        for key, reply in self.replies.items():
            if key[0] == "pm":
                invalid = [reply.splitlines()[0], reply.replace("/base.apk", "/bad;path.apk")]
            elif key[0] == "cmd":
                invalid = ["No receivers found", reply + "\n" + reply, "another.package/.Receiver"]
            else:
                invalid = ["", "wrong"]
            for value in invalid:
                with self.subTest(query=key, result=value), patch.dict(self.replies, {key: value}):
                    with self.assertRaises(ValueError):
                        self.verify()


if __name__ == "__main__":
    unittest.main()
