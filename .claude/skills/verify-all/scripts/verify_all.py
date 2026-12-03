#!/usr/bin/env python3
"""Builds, checks formatting and lint, and runs the tests of every service. Prints one summary table.

Usage: python verify_all.py [products-api] [clients-api] [order-processor]
With no arguments it verifies the three services. Exit code 1 if any step fails.
"""
import argparse
import glob
import os
import re
import shutil
import subprocess
import sys
import tempfile
import time
from dataclasses import dataclass, field
from pathlib import Path

SERVICES = ["products-api", "clients-api", "order-processor"]
WINDOWS = os.name == "nt"


def repo_root() -> Path:
    here = Path(__file__).resolve().parent
    try:
        out = subprocess.run(["git", "rev-parse", "--show-toplevel"], cwd=here, capture_output=True, text=True,
                             check=True)
        return Path(out.stdout.strip())
    except (OSError, subprocess.CalledProcessError):
        return here.parents[3]


def find_java_home() -> str | None:
    candidates = [os.environ.get("JAVA_HOME")]
    patterns = [
        "C:/Program Files/Microsoft/jdk-21*", "C:/Program Files/Eclipse Adoptium/jdk-21*",
        "C:/Program Files/Java/jdk-21*", "/Library/Java/JavaVirtualMachines/*21*/Contents/Home",
        "/usr/lib/jvm/*21*",
    ]
    for pattern in patterns:
        candidates.extend(sorted(glob.glob(pattern), reverse=True))
    for home in filter(None, candidates):
        java = Path(home, "bin", "java.exe" if WINDOWS else "java")
        if java.exists() and java_major_version(str(java)) >= 21:
            return home
    return None


def java_major_version(java: str) -> int:
    try:
        out = subprocess.run([java, "-version"], capture_output=True, text=True).stderr
    except OSError:
        return 0
    match = re.search(r'version "(\d+)', out)
    return int(match.group(1)) if match else 0


def find_go() -> str | None:
    found = shutil.which("go")
    if found:
        return found
    for candidate in ["C:/Program Files/Go/bin/go.exe", "/usr/local/go/bin/go", "/opt/homebrew/bin/go"]:
        if Path(candidate).exists():
            return candidate
    return None


@dataclass
class Step:
    service: str
    name: str
    command: list[str]
    cwd: Path
    env: dict = field(default_factory=lambda: dict(os.environ))
    fails_if_output: bool = False
    summary_pattern: str | None = None


@dataclass
class Result:
    step: Step
    passed: bool
    seconds: float
    summary: str
    log: Path


def steps_for(service: str, root: Path) -> list[Step] | str:
    cwd = root / service
    if service == "products-api":
        go = find_go()
        if not go:
            return "Go not found (install it or add it to PATH)"
        gofmt = str(Path(go).with_name("gofmt.exe" if WINDOWS else "gofmt"))
        return [
            Step(service, "gofmt", [gofmt, "-l", "."], cwd, fails_if_output=True),
            Step(service, "go vet", [go, "vet", "./..."], cwd),
            Step(service, "go test", [go, "test", "-count=1", "./..."], cwd, summary_pattern="go"),
        ]
    if service == "clients-api":
        npm, npx = shutil.which("npm"), shutil.which("npx")
        if not npm or not npx:
            return "Node.js/npm not found"
        steps = []
        if not (cwd / "node_modules").exists():
            steps.append(Step(service, "npm ci", [npm, "ci"], cwd))
        return steps + [
            Step(service, "prettier", [npx, "prettier", "--check", "src/**/*.ts", "test/**/*.ts"], cwd),
            Step(service, "typecheck", [npm, "run", "typecheck"], cwd),
            Step(service, "lint", [npm, "run", "lint"], cwd),
            Step(service, "unit tests", [npm, "test"], cwd, summary_pattern="jest"),
            Step(service, "e2e tests", [npm, "run", "test:e2e"], cwd, summary_pattern="jest"),
        ]
    if service == "order-processor":
        java_home = find_java_home()
        if not java_home:
            return "Java 21 not found (set JAVA_HOME)"
        env = dict(os.environ, JAVA_HOME=java_home)
        mvnw = [str(cwd / "mvnw.cmd")] if WINDOWS else ["sh", "mvnw"]
        return [Step(service, "mvn clean verify", mvnw + ["-B", "clean", "verify"], cwd, env=env,
                     summary_pattern="maven")]
    return f"unknown service {service}"


def summarize(pattern: str | None, output: str) -> str:
    if pattern == "maven":
        totals = [line for line in re.findall(r"Tests run: \d+, Failures: \d+, Errors: \d+, Skipped: \d+.*", output)
                  if "Time elapsed" not in line]
        return totals[-1].strip() if totals else ""
    if pattern == "jest":
        match = re.findall(r"^Tests:\s+(.*)$", output, re.M)
        return match[-1].strip() if match else ""
    if pattern == "go":
        ok = len(re.findall(r"^ok\s", output, re.M))
        failed = len(re.findall(r"^FAIL\s", output, re.M))
        return f"{ok} packages ok, {failed} failed"
    return ""


def run(step: Step, logs: Path) -> Result:
    log = logs / f"{step.service}-{re.sub(r'[^a-z0-9]+', '-', step.name.lower())}.log"
    start = time.monotonic()
    try:
        completed = subprocess.run(step.command, cwd=step.cwd, env=step.env, capture_output=True)
        output = (completed.stdout + completed.stderr).decode("utf-8", errors="replace").replace("\r\n", "\n")
        passed = completed.returncode == 0 and not (step.fails_if_output and completed.stdout.strip())
    except OSError as error:
        output, passed = f"could not start {step.command[0]}: {error}", False
    log.write_text(output, encoding="utf-8", newline="")
    summary = summarize(step.summary_pattern, output)
    if step.fails_if_output and not passed and output.strip():
        summary = "not formatted: " + ", ".join(output.split())
    return Result(step, passed, time.monotonic() - start, summary, log)


def main() -> int:
    if hasattr(sys.stdout, "reconfigure"):
        sys.stdout.reconfigure(encoding="utf-8", errors="replace")
    parser = argparse.ArgumentParser(description=__doc__.splitlines()[0])
    parser.add_argument("services", nargs="*", metavar="service", help=" | ".join(SERVICES))
    services = parser.parse_args().services or SERVICES
    unknown = [service for service in services if service not in SERVICES]
    if unknown:
        parser.error(f"unknown service(s): {', '.join(unknown)}; choose from {', '.join(SERVICES)}")

    root = repo_root()
    logs = Path(tempfile.mkdtemp(prefix="verify-all-"))
    results: list[Result] = []
    setup_errors: list[str] = []

    for service in services:
        steps = steps_for(service, root)
        if isinstance(steps, str):
            setup_errors.append(f"{service}: {steps}")
            continue
        for step in steps:
            print(f"... {service}: {step.name}", flush=True)
            results.append(run(step, logs))

    print("\n| Result | Service | Step | Time | Summary |")
    print("|---|---|---|---|---|")
    for r in results:
        print(f"| {'PASS' if r.passed else 'FAIL'} | {r.step.service} | {r.step.name} | {r.seconds:.0f}s | {r.summary} |")
    for error in setup_errors:
        print(f"| FAIL | {error.split(':')[0]} | setup | - | {error.split(': ', 1)[1]} |")

    failures = [r for r in results if not r.passed]
    for r in failures:
        tail = r.log.read_text(encoding="utf-8").splitlines()[-40:]
        print(f"\n--- {r.step.service} / {r.step.name} failed. Last lines of {r.log}:")
        print("\n".join(tail))

    print(f"\nLogs: {logs}")
    return 1 if failures or setup_errors else 0


if __name__ == "__main__":
    sys.exit(main())
