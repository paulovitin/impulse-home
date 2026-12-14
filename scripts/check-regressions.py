#!/usr/bin/env python3
"""Verify the debug and indicator results, both TLC reports and host performance budgets."""
import json
import os
from pathlib import Path
import subprocess
import tempfile
import xml.etree.ElementTree as ET

from formal import check

ROOT = Path(__file__).resolve().parents[1]
RESULTS = ROOT / "app/build/test-results"
# Floors are independent so adding cases to one suite cannot hide a lost suite.
PROPERTIES = {
    "FrameAndGesturePropertyTest": 5, "HandoffPropertyTest": 12,
    "NativePresentationPropertyTest": 12, "RangeLedgerPropertyTest": 8,
    "TripCheckpointPropertyTest": 4, "TripEnginePropertyTest": 51,
    "TripExportPropertyTest": 3, "TripInputPropertyTest": 4,
}


def suite_count(folder, name, minimum):
    full = "com.havalh6.viewer." + name
    report = folder / ("TEST-" + full + ".xml")
    if not report.is_file():
        raise ValueError(f"Missing test report for {name}")
    suite = ET.parse(report).getroot()
    cases = suite.findall("testcase")
    names = {case.get("name") for case in cases if case.get("classname") == full and case.get("name")}
    if (suite.get("name") != full or len(names) != len(cases) or len(names) < minimum
            or suite.get("tests") != str(len(cases))
            or any(suite.get(key) != "0" for key in ("failures", "errors", "skipped"))
            or any(case.find(tag) is not None for case in cases for tag in ("failure", "error", "skipped"))):
        raise ValueError(f"{name} needs at least {minimum} distinct passing tests and no skips")
    return len(cases)


def require_checks(report, model, *clauses):
    actual = report.get("configs", {}).get(model, [])
    missing = set(clauses) - {" ".join(line.split()) for line in actual}
    if missing:
        raise ValueError(f"{model} missing TLC checks: {', '.join(sorted(missing))}")


def check_models(folder, digest):
    standard = json.loads((folder / "verified.json").read_text())
    critical = json.loads((folder / "critical/results.json").read_text())
    if any(report["source_sha256"] != digest for report in (standard, critical)):
        raise ValueError("TLC reports do not match the current sources")
    # The runner checks each bound. Also catch deletion of a model or obligation.
    for values, domains, minimum in [(standard["prefixes"], 20, 577987),
                                     (critical["prefixes"], 3, 105434),
                                     (critical["states"], 8, 376)]:
        if len(values) < domains or sum(values.values()) < minimum:
            raise ValueError(f"Expected at least {minimum} states across {domains} models")
    if standard["lifecycle"] < 96 or critical["violations"] != {}:
        raise ValueError("Incomplete lifecycle or a critical counterexample")

    # Removing a property can leave every state count unchanged.
    for report in (standard, critical):
        for domain in report["prefixes"]:
            require_checks(report, domain, "INVARIANT Matches")
    require_checks(standard, "RestoreLifecycle", "INVARIANT WellFormed",
                   "PROPERTY ReleaseIsFinal", "PROPERTY PausedBudget", "PROPERTY Settles")
    for model in critical["states"]:
        require_checks(critical, model, "INVARIANT Safety")
    require_checks(critical, "ClimateWrites", "INVARIANT ClockMatches")
    for model in ("ClimateWrites", "EnvironmentLoad"):
        require_checks(critical, model, "PROPERTY Ownership", "PROPERTY Settles")
    for model in ("BackupCopy", "InstallUpdate"):
        require_checks(critical, model, "PROPERTY Settles")
    for name in ("DiscardStaysClosed", "FirstTripSurvives", "PrunedDetailStaysAbsent", "RangeBound",
                 "NoLostPoint", "ExceptionKeepsBackup", "EmptyKeepsBackup", "ConsistentSnapshot",
                 "CarPreserved", "EmulatorPreserved", "NoNegativeAge", "CallbackKeepsAge"):
        require_checks(critical, name, "INVARIANT " + name)


def benchmarks():
    cp = (check.OUT / "host.path").read_text()
    source = ROOT / "scripts/benchmarks/ViewerBenchmark.java"
    with tempfile.TemporaryDirectory() as classes:
        subprocess.run([check.executable("javac"), "-proc:none", "-cp", cp, "-d", classes, str(source)],
                       check=True)
        run = subprocess.run([check.executable("java"), "-Xms512m", "-Xmx512m", "-XX:ActiveProcessorCount=2",
                              "-cp", classes + os.pathsep + cp, "com.havalh6.viewer.ViewerBenchmark"],
                             text=True, stdout=subprocess.PIPE, timeout=180)
        print(run.stdout, end="", flush=True)
        run.check_returncode()
        names = [line.split(" median ")[0] for line in run.stdout.splitlines() if " median " in line]
        if sorted(names) != sorted(["desktop", "saved", "trip", "traffic", "frames", "late", "import"]):
            raise ValueError(f"Incomplete or duplicate benchmarks: {names}")


def main():
    count = sum(suite_count(RESULTS / "testDebugUnitTest", name, minimum)
                for name, minimum in PROPERTIES.items())
    indicators = suite_count(RESULTS / "indicatorTest", "ClimateIndicatorTest", 3)
    check_models(check.OUT, check.source_digest())
    print(f"{count} property tests and {indicators} indicator tests passed, both TLC reports verified", flush=True)
    benchmarks()


if __name__ == "__main__":
    main()
