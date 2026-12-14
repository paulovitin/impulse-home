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

CRITICAL_PREFIXES = {"Session": (8, 5), "Guidance": (9, 5), "Closure": (6, 4)}
# Full graph size, temporal properties, then individual obligations. Each
# obligation gets its own BFS so one violation never masks a different one.
CRITICAL_GRAPHS = {
    "ClimateWrites": (113, ("Ownership", "Settles"), ()),
    "EnvironmentLoad": (78, ("Ownership", "Settles"), ()),
    "TripRecovery": (55, (), ("DiscardStaysClosed", "FirstTripSurvives")),
    "HistoryMerge": (72, (), ("PrunedDetailStaysAbsent", "RangeBound")),
    "PointFlush": (10, (), ("NoLostPoint",)),
    "BackupCopy": (25, ("Settles",), ("ExceptionKeepsBackup", "EmptyKeepsBackup", "ConsistentSnapshot")),
    "InstallUpdate": (11, ("Settles",), ("CarPreserved", "EmulatorPreserved")),
    "FixAge": (12, (), ("NoNegativeAge", "CallbackKeepsAge")),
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


def tlc(module, folder, cp, log, config):
    cfg = folder / (log.stem + ".cfg")
    cfg.write_text(config)
    command = [executable("java"), "-ea:com.havalh6.viewer...", "-XX:+UseParallelGC", "-Xmx512m",
               "-Dtlc2.tool.fp.FPSet.impl=tlc2.tool.fp.MemFPSet", "-cp", cp,
               "tlc2.TLC", "-workers", "1", "-fp", "27", "-metadir", str(folder / log.stem),
               "-config", str(cfg), module]
    with log.open("w") as output:
        result = subprocess.run(command, cwd=folder, stdout=output, stderr=subprocess.STDOUT)
    return result.returncode, log.read_text()


def complete(code, text, log):
    counts = re.search(r"(\d+) states generated, (\d+) distinct states found, 0 states left", text)
    if code or not counts or "Model checking completed. No error" not in text:
        print(text[-4000:])
        raise RuntimeError(f"{log.stem} failed. See {log}")
    return int(counts[2])


def check(name, folder, cp, bounds=BOUNDS, out=OUT):
    log = out / (name + ".log")
    if name in bounds:
        module = "Dashboard"
        config = f'CONSTANT Domain = "{name}"\nINIT Init\nNEXT Next\nINVARIANT Matches\n'
    else:
        module = name
        config = (HERE / (name + ".cfg")).read_text()
    code, text = tlc(module, folder, cp, log, config)
    distinct = complete(code, text, log)
    if name in bounds:
        width, depth = bounds[name]
        if "Loading Observe operator override" not in text:
            raise RuntimeError("Java observation adapter did not load")
        expected = sum(width ** n for n in range(depth + 1))
        if distinct != expected:
            raise RuntimeError(f"{name} covered {distinct} of {expected} prefixes")
    elif distinct != 96 or "Finished checking temporal properties" not in text:
        raise RuntimeError("RestoreLifecycle did not cover its expected temporal graph")
    print(f"{name:18} {distinct:7} distinct states", flush=True)
    return distinct


def source_digest():
    files = [ROOT / "app/build.gradle", Path(__file__).resolve()]
    files.extend(HERE.glob("*.gradle"))
    files.extend(HERE.glob("*.java"))
    files.extend(HERE.glob("*.tla"))
    files.extend(HERE.glob("*.cfg"))
    for tree in ("main", "nativeHome"):
        files.extend((ROOT / "app/src" / tree / "java").rglob("*.java"))
    digest = hashlib.sha256()
    for path in sorted(files):
        digest.update(path.relative_to(ROOT).as_posix().encode() + b"\0")
        digest.update(hashlib.sha256(path.read_bytes()).digest())
    return digest.hexdigest()


def write_summary(path, inputs, results, folder):
    if source_digest() != inputs:
        raise RuntimeError("Sources changed during verification. Run the check again.")
    # Each run starts in a fresh directory. Record the inputs actually passed to TLC.
    results["configs"] = {cfg.stem: cfg.read_text().splitlines() for cfg in sorted(folder.glob("*.cfg"))}
    path.write_text(json.dumps({"source_sha256": inputs, **results}, indent=2) + "\n")


def critical(folder, cp, summary, inputs):
    out = summary.parent
    prefixes = {name: check(name, folder, cp, CRITICAL_PREFIXES, out) for name in CRITICAL_PREFIXES}
    states, violations = {}, {}
    for name, (expected, temporal, obligations) in CRITICAL_GRAPHS.items():
        log = out / (name + ".log")
        config = "SPECIFICATION Spec\nINVARIANT Safety\n"
        if name == "ClimateWrites":
            config += "INVARIANT ClockMatches\n"
        config += "".join(f"PROPERTY {prop}\n" for prop in temporal)
        code, text = tlc(name, folder, cp, log, config)
        states[name] = complete(code, text, log)
        if states[name] != expected or (temporal and "Finished checking temporal properties" not in text):
            raise RuntimeError(f"Incomplete graph or temporal check for {name}. See {log}")
        if name in {"ClimateWrites", "FixAge"} and "Loading Observe operator override" not in text:
            raise RuntimeError(f"Missing Java observation adapter for {name}")
        print(f"{name:18} {states[name]:7} distinct states", flush=True)
        for prop in obligations:
            log = out / (prop + ".log")
            code, text = tlc(name, folder, cp, log, f"SPECIFICATION Spec\nINVARIANT {prop}\n")
            if code == 0:
                if complete(code, text, log) != states[name]:
                    raise RuntimeError(f"Incomplete search for {prop}")
                continue
            # TLC 2.19 returns 12 for an invariant violation. Parse errors,
            # missing overrides and liveness failures are checker failures.
            trace = re.findall(r"^State \d+: <(\w+) ", text, flags=re.MULTILINE)
            if code != 12 or f"Error: Invariant {prop} is violated." not in text or not trace:
                raise RuntimeError(f"Unexpected TLC failure for {prop}. See {log}")
            violations[prop] = {"model": name, "trace": trace}
            print(f"  {prop} violated: {' -> '.join(trace)}", flush=True)
    print(f"{sum(prefixes.values())} Java prefixes, {sum(states.values())} graph states, "
          f"{len(violations)} counterexamples")
    write_summary(summary, inputs, {"prefixes": prefixes, "states": states, "violations": violations}, folder)
    if violations:
        raise SystemExit(1)


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--offline", action="store_true", help="use cached tools and Gradle dependencies")
    mode = parser.add_mutually_exclusive_group()
    mode.add_argument("--inventory-only", action="store_true")
    mode.add_argument("--critical", action="store_true", help="run critical models and report all counterexamples")
    args = parser.parse_args()
    OUT.mkdir(parents=True, exist_ok=True)
    summary = OUT / "critical/results.json" if args.critical else OUT / "verified.json"
    summary.parent.mkdir(parents=True, exist_ok=True)
    # A regenerated inventory cannot certify a previous run on different inputs.
    summary.unlink(missing_ok=True)
    inputs = source_digest()
    gradle = ["bash", "gradlew", "-q", "-I", "scripts/formal/inputs.gradle", ":app:formalInputs"]
    if args.offline:
        gradle.append("--offline")
    subprocess.run(gradle, cwd=ROOT, check=True)
    if not args.critical:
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
        if args.critical:
            # NativePanels needs the Android SDK types for class loading.
            return critical(folder, cp + os.pathsep + (OUT / "analysis.path").read_text(), summary, inputs)
        results = {name: check(name, folder, cp) for name in BOUNDS}
        temporal = check("RestoreLifecycle", folder, cp)
        print(f"{sum(results.values())} prefixes checked against Java, {temporal} lifecycle states")
        write_summary(summary, inputs, {"prefixes": results, "lifecycle": temporal}, folder)


if __name__ == "__main__":
    main()
