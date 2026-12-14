#!/usr/bin/env python3
"""Check the Android logic on the host with TLC and generate the Java state inventory."""
import argparse
import hashlib
import json
import os
from pathlib import Path
import re
import shutil
import subprocess
import tempfile
import urllib.request

HERE = Path(__file__).resolve().parent
ROOT = HERE.parents[1]
OUT = ROOT / "build/formal"
URL = "https://github.com/tlaplus/tlaplus/releases/download/v1.7.4/tla2tools.jar"
SHA256 = "936a262061c914694dfd669a543be24573c45d5aa0ff20a8b96b23d01e050e88"
# Check the size of each search independently. A missing branch must fail CI.
BOUNDS = {
    "Preview": (5, 6), "Prefetch": (5, 6), "Corners": (6, 6), "Power": (5, 6),
    "Climate": (7, 5), "Pacing": (5, 7), "Editor": (4, 7), "Window": (7, 5),
    "Roof": (7, 5), "Trip": (7, 5), "TripLoad": (3, 8), "Playback": (5, 6),
    "Camera": (5, 6), "Frames": (5, 6), "Weather": (4, 7), "Restore": (4, 7),
    "Queue": (4, 7), "Rail": (6, 6), "Setup": (5, 6), "Import": (6, 6),
}


def executable(name):
    home = os.getenv("JAVA_HOME")
    return str(Path(home) / "bin" / name) if home else name


def tools_jar(offline):
    override = os.getenv("TLA2TOOLS_JAR")
    jar = Path(override).resolve() if override else OUT / "tla2tools.jar"
    if not jar.is_file() and not offline and not override:
        with urllib.request.urlopen(URL, timeout=60) as response:
            content = response.read()
        if hashlib.sha256(content).hexdigest() != SHA256:
            raise SystemExit("Unexpected TLC download digest")
        jar.write_bytes(content)
    if not jar.is_file() or hashlib.sha256(jar.read_bytes()).hexdigest() != SHA256:
        raise SystemExit("Set TLA2TOOLS_JAR to the verified v1.7.4 tla2tools.jar")
    return jar


def check(name, folder, cp):
    module = "Dashboard" if name in BOUNDS else name
    cfg = folder / (name + ".cfg")
    if module == "Dashboard":
        cfg.write_text(f'CONSTANT Domain = "{name}"\nINIT Init\nNEXT Next\nINVARIANT Matches\n')
    else:
        shutil.copyfile(HERE / cfg.name, cfg)
    command = [executable("java"), "-XX:+UseParallelGC", "-Xmx512m",
               "-Dtlc2.tool.fp.FPSet.impl=tlc2.tool.fp.MemFPSet", "-cp", cp,
               "tlc2.TLC", "-workers", "1", "-fp", "27", "-metadir", str(folder / name),
               "-config", str(cfg), module]
    log = OUT / (name + ".log")
    with log.open("w") as output:
        result = subprocess.run(command, cwd=folder, stdout=output, stderr=subprocess.STDOUT)
    text = log.read_text()
    counts = re.search(r"(\d+) states generated, (\d+) distinct states found, 0 states left", text)
    if result.returncode or not counts or "Model checking completed. No error" not in text:
        print(text[-4000:])
        raise RuntimeError(f"{name} failed. See {log}")
    distinct = int(counts[2])
    if name in BOUNDS:
        width, depth = BOUNDS[name]
        if "Loading Observe operator override" not in text:
            raise RuntimeError("Java observation adapter did not load")
        expected = sum(width ** n for n in range(depth + 1))
        if distinct != expected:
            raise RuntimeError(f"{name} covered {distinct} of {expected} prefixes")
    elif distinct != 96 or "Finished checking temporal properties" not in text:
        raise RuntimeError("RestoreLifecycle did not cover its expected temporal graph")
    print(f"{name:18} {distinct:7} distinct states", flush=True)
    return distinct


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--offline", action="store_true", help="use cached tools and Gradle dependencies")
    parser.add_argument("--inventory-only", action="store_true")
    args = parser.parse_args()
    OUT.mkdir(parents=True, exist_ok=True)
    summary = OUT / "verified.json"
    if not args.inventory_only:
        summary.unlink(missing_ok=True)
    gradle = ["bash", "gradlew", "-q", "-I", "scripts/formal/inputs.gradle", ":app:formalInputs"]
    if args.offline:
        gradle.append("--offline")
    subprocess.run(gradle, cwd=ROOT, check=True)
    subprocess.run([executable("java"), str(HERE / "Inventory.java"), str(OUT),
                    "app/src/main/java/com", "app/src/nativeHome/java"], cwd=ROOT, check=True)
    if args.inventory_only:
        return
    jar = tools_jar(args.offline)
    with tempfile.TemporaryDirectory(dir=OUT) as work:
        folder = Path(work)
        for source in HERE.glob("*.tla"):
            shutil.copy(source, folder)
        cp = os.pathsep.join([work, str(jar), (OUT / "host.path").read_text()])
        subprocess.run([executable("javac"), "-proc:none", "-cp", cp, "-d", work,
                        str(HERE / "NativeTrace.java"), str(HERE / "Replay.java")], check=True)
        results = {name: check(name, folder, cp) for name in BOUNDS}
        temporal = check("RestoreLifecycle", folder, cp)
        print(f"{sum(results.values())} prefixes checked against Java, {temporal} lifecycle states")
        summary.write_text(json.dumps({"prefixes": results, "lifecycle": temporal}, indent=2) + "\n")


if __name__ == "__main__":
    main()
