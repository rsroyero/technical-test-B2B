#!/usr/bin/env python3
"""End-to-end smoke test: Kafka, MongoDB, products-api and clients-api in Docker, order-processor on the host.

Usage: python smoke_test.py [--db-outage] [--keep]
  --db-outage  also stops MongoDB and checks the order reaches the DLT as PERSISTENCE (adds about a minute)
  --keep       leaves containers and order-processor running at the end, for manual exploration
Exit code 1 if any check fails.
"""
import argparse
import glob
import json
import os
import re
import shutil
import socket
import subprocess
import sys
import tempfile
import time
import urllib.request
from pathlib import Path

WINDOWS = os.name == "nt"
KAFKA_BIN = "/opt/kafka/bin"
CONTAINERS = {
    "smoke-kafka": (9092, ["apache/kafka:3.9.1"]),
    "smoke-mongo": (27017, ["mongo:6"]),
    "smoke-products": (8081, ["-e", "FAULT_INJECTION_ENABLED=true", "products-api:local"]),
    "smoke-clients": (8082, ["-e", "FAULT_INJECTION_ENABLED=true", "clients-api:local"]),
}
APPROVED_EVENT_ID = "0381b8fa-7cc9-5124-a3d9-eed783e48d7c"


class SmokeFailure(Exception):
    pass


def repo_root() -> Path:
    here = Path(__file__).resolve().parent
    try:
        return Path(subprocess.run(["git", "rev-parse", "--show-toplevel"], cwd=here, capture_output=True,
                                   text=True, check=True).stdout.strip())
    except (OSError, subprocess.CalledProcessError):
        return here.parents[3]


def find_java() -> str:
    homes = [os.environ.get("JAVA_HOME")]
    for pattern in ["C:/Program Files/Microsoft/jdk-21*", "C:/Program Files/Eclipse Adoptium/jdk-21*",
                    "C:/Program Files/Java/jdk-21*", "/Library/Java/JavaVirtualMachines/*21*/Contents/Home",
                    "/usr/lib/jvm/*21*"]:
        homes.extend(sorted(glob.glob(pattern), reverse=True))
    for home in filter(None, homes):
        java = Path(home, "bin", "java.exe" if WINDOWS else "java")
        if java.exists():
            version = subprocess.run([str(java), "-version"], capture_output=True, text=True).stderr
            match = re.search(r'version "(\d+)', version)
            if match and int(match.group(1)) >= 21:
                return str(java)
    raise SmokeFailure("Java 21 not found (set JAVA_HOME)")


def sh(*args: str, check: bool = True, stdin: str | None = None) -> subprocess.CompletedProcess:
    completed = subprocess.run(list(args), capture_output=True, input=stdin.encode() if stdin else None)
    if check and completed.returncode != 0:
        raise SmokeFailure(f"{' '.join(args[:4])}... failed: {completed.stderr.decode(errors='replace')[-500:]}")
    return completed


def wait_for(description: str, condition, timeout: float, interval: float = 1.0):
    deadline = time.monotonic() + timeout
    while time.monotonic() < deadline:
        result = condition()
        if result:
            return result
        time.sleep(interval)
    raise SmokeFailure(f"timed out after {timeout:.0f}s waiting for {description}")


def port_in_use(port: int) -> bool:
    with socket.socket() as probe:
        probe.settimeout(0.5)
        return probe.connect_ex(("127.0.0.1", port)) == 0


def http_ok(url: str) -> bool:
    try:
        with urllib.request.urlopen(url, timeout=2) as response:
            return response.status == 200
    except OSError:
        return False


def consume(topic: str, with_headers: bool = False) -> str:
    args = ["docker", "exec", "smoke-kafka", f"{KAFKA_BIN}/kafka-console-consumer.sh",
            "--bootstrap-server", "localhost:9092", "--topic", topic, "--from-beginning",
            "--timeout-ms", "4000", "--property", "print.key=true"]
    if with_headers:
        args += ["--property", "print.headers=true"]
    return sh(*args, check=False).stdout.decode("latin-1")


def processed_events() -> list[dict]:
    events = []
    for line in consume("orders.processed.v1").splitlines():
        if "\t" in line:
            events.append(json.loads(line.split("\t", 1)[1]))
    return events


# Spring adds the original partition and offset as binary headers, so records are split on the first header name
# instead of on line breaks.
def dead_letters() -> list[dict]:
    records = []
    for chunk in consume("orders.processing.dlt", with_headers=True).split("kafka_dlt-original-topic:")[1:]:
        headers = dict(re.findall(r"(x-[a-z-]+):([^,\t]*)", chunk))
        after_headers = chunk.split("x-component:order-processor\t", 1)
        if len(after_headers) == 2:
            key, value = after_headers[1].split("\t", 1)
            headers["key"], headers["value"] = key, value.split("\n", 1)[0].rstrip("\r")
        records.append(headers)
    return records


def mongo(script: str) -> str:
    return sh("docker", "exec", "smoke-mongo", "mongosh", "orders", "--quiet", "--eval", script).stdout.decode()


def stored_order(order_id: str) -> dict | None:
    out = mongo(f'EJSON.stringify(db.orders.findOne({{_id: "{order_id}"}}), null, 0, {{relaxed: true}})').strip()
    return None if out in ("", "null") else json.loads(out)


def publish(messages: list[str], work: Path):
    file = work / "messages.txt"
    file.write_text("\n".join(messages) + "\n", encoding="utf-8", newline="\n")
    sh("docker", "cp", str(file), "smoke-kafka:/tmp/messages.txt")
    sh("docker", "exec", "smoke-kafka", "sh", "-c",
       f"{KAFKA_BIN}/kafka-console-producer.sh --bootstrap-server localhost:9092 --topic orders.created.v1 "
       "--property parse.key=true --property 'key.separator=|' < /tmp/messages.txt")


def scenarios(root: Path) -> tuple[list[str], str]:
    example = json.loads((root / "order-processor/contracts/examples/orders.created.v1/valid/order-mx-wholesale.json")
                         .read_text(encoding="utf-8"))

    def message(**changes) -> str:
        order = {**example, **changes}
        return f"{order['orderId']}|{json.dumps(order)}"

    broken = '{"orderId": "ORD-BROKEN", oops'
    return [
        message(),
        message(),
        message(eventId="EVT-CONFLICT"),
        f"ORD-BROKEN|{broken}",
        message(eventId="EVT-CO-1", orderId="ORD-CO-000032", market="CO", currency="COP", clientId="CLI-20417",
                items=[{"productId": "PRD-101", "quantity": 30, "unitPrice": 12.00}]),
        message(eventId="EVT-FAIL-1", orderId="ORD-MX-FAIL",
                items=[{"productId": "PRD-FAIL-503", "quantity": 1, "unitPrice": 1}]),
        message(eventId="EVT-MX-V2", eventVersion=2),
        message(eventId="EVT-MX-V1-LATE", eventVersion=1),
    ], broken


class Checks:
    def __init__(self):
        self.rows: list[tuple[bool, str, str]] = []

    def check(self, name: str, passed: bool, detail: str = ""):
        self.rows.append((bool(passed), name, detail))

    def report(self) -> bool:
        print("\n| Result | Check | Detail |\n|---|---|---|")
        for passed, name, detail in self.rows:
            print(f"| {'PASS' if passed else 'FAIL'} | {name} | {detail} |")
        return all(passed for passed, _, _ in self.rows)


def verify_scenarios(checks: Checks, broken: str):
    def all_results_arrived():
        events, letters = processed_events(), dead_letters()
        return (events, letters) if len(events) >= 3 and len(letters) >= 3 else None

    events, letters = wait_for("3 processed events and 3 dead letters", all_results_arrived, timeout=90, interval=2)
    by_source = {event["sourceEventId"]: event for event in events}
    by_category = {letter.get("x-error-category"): letter for letter in letters}

    approved = by_source.get("01J8ZP6M5E4RH0K7Y2N9A3TQWX", {})
    checks.check("Statement order is APPROVED with its totals",
                 approved.get("status") == "APPROVED" and approved.get("totals", {}).get("grandTotal") == 2100.11,
                 f"grandTotal={approved.get('totals', {}).get('grandTotal')}")
    checks.check("Output eventId is the one in the contract example", approved.get("eventId") == APPROVED_EVENT_ID,
                 approved.get("eventId", "missing"))
    checks.check("Duplicate event has no second effect",
                 sum(e["sourceEventId"] == "01J8ZP6M5E4RH0K7Y2N9A3TQWX" for e in events) == 1)
    conflict = by_category.get("VERSION_CONFLICT", {})
    checks.check("Same revision from another event goes to the DLT as VERSION_CONFLICT",
                 conflict.get("x-event-id") == "EVT-CONFLICT")
    unreadable = by_category.get("DESERIALIZATION", {})
    checks.check("Broken JSON goes to the DLT unchanged as DESERIALIZATION", unreadable.get("value") == broken)
    rejected = by_source.get("EVT-CO-1", {})
    codes = [v["code"] for v in (rejected.get("reason") or {}).get("violations", [])]
    checks.check("Blocked client is REJECTED with CLIENT_BLOCKED",
                 rejected.get("status") == "REJECTED" and codes == ["CLIENT_BLOCKED"], str(codes))
    transient = by_category.get("EXTERNAL_TRANSIENT", {})
    checks.check("products-api 503 ends in the DLT as EXTERNAL_TRANSIENT after 3 attempts",
                 transient.get("x-order-id") == "ORD-MX-FAIL" and transient.get("x-attempts") == "3",
                 transient.get("x-error-cause", ""))
    failed = stored_order("ORD-MX-FAIL") or {}
    checks.check("The failed order is stored as TECHNICAL_FAILURE", failed.get("status") == "TECHNICAL_FAILURE")
    checks.check("Newer revision is APPROVED and published", by_source.get("EVT-MX-V2", {}).get("eventVersion") == 2)
    order = stored_order("ORD-MX-000147") or {}
    checks.check("Late older revision is ignored", "EVT-MX-V1-LATE" not in by_source
                 and order.get("eventVersion") == 2 and len(order.get("history", [])) == 2,
                 f"stored revision {order.get('eventVersion')}, history {len(order.get('history', []))}")
    checks.check("Published events are marked in the outbox", (order.get("outbox") or {}).get("status") == "PUBLISHED")
    checks.check("Exactly 3 business events were published", len(events) == 3, f"{len(events)} events")


def verify_outbox_relay(checks: Checks):
    rejected = stored_order("ORD-CO-000032") or {}
    event_id = (rejected.get("outbox") or {}).get("eventId")
    mongo('db.orders.updateOne({_id: "ORD-CO-000032"}, '
          '{$set: {"outbox.status": "PENDING", "outbox.createdAt": new Date(Date.now() - 60000)}})')
    try:
        wait_for("the relay to publish the pending event",
                 lambda: ((stored_order("ORD-CO-000032") or {}).get("outbox") or {}).get("status") == "PUBLISHED",
                 timeout=30, interval=2)
        copies = sum(e["eventId"] == event_id for e in processed_events())
        checks.check("Outbox relay republishes a pending event with the same eventId", copies == 2, f"{copies} copies")
    except SmokeFailure as failure:
        checks.check("Outbox relay republishes a pending event with the same eventId", False, str(failure))


def verify_db_outage(checks: Checks, work: Path):
    sh("docker", "stop", "smoke-mongo")
    publish(['ORD-NO-DB|{"eventId":"EVT-NO-DB","eventVersion":1,"orderId":"ORD-NO-DB","market":"MX",'
             '"currency":"MXN","clientId":"CLI-99821","items":[{"productId":"PRD-001","quantity":1,"unitPrice":1}]}'],
            work)
    try:
        letter = wait_for("the PERSISTENCE dead letter",
                          lambda: next((d for d in dead_letters() if d.get("x-error-category") == "PERSISTENCE"), None),
                          timeout=120, interval=3)
        checks.check("MongoDB outage: retries without skipping, then DLT as PERSISTENCE",
                     letter.get("x-order-id") == "ORD-NO-DB" and letter.get("x-attempts") == "5",
                     f"attempts={letter.get('x-attempts')}")
    except SmokeFailure as failure:
        checks.check("MongoDB outage: retries without skipping, then DLT as PERSISTENCE", False, str(failure))


def main() -> int:
    if hasattr(sys.stdout, "reconfigure"):
        sys.stdout.reconfigure(encoding="utf-8", errors="replace")
    parser = argparse.ArgumentParser(description=__doc__.splitlines()[0])
    parser.add_argument("--db-outage", action="store_true")
    parser.add_argument("--keep", action="store_true")
    options = parser.parse_args()

    root = repo_root()
    work = Path(tempfile.mkdtemp(prefix="smoke-test-"))
    app_log = work / "order-processor.log"
    app = None
    checks = Checks()
    try:
        if shutil.which("docker") is None or sh("docker", "info", check=False).returncode != 0:
            raise SmokeFailure("Docker is not running")
        busy = [str(port) for port, _ in CONTAINERS.values() if port_in_use(port)]
        if busy:
            raise SmokeFailure(f"ports already in use: {', '.join(busy)} (stop whatever is using them)")

        for image, folder in [("products-api:local", "products-api"), ("clients-api:local", "clients-api")]:
            if sh("docker", "image", "inspect", image, check=False).returncode != 0:
                print(f"... building {image}", flush=True)
                sh("docker", "build", "-t", image, str(root / folder))

        print("... packaging order-processor", flush=True)
        java = find_java()
        mvnw = [str(root / "order-processor/mvnw.cmd")] if WINDOWS else ["sh", "mvnw"]
        env = dict(os.environ, JAVA_HOME=str(Path(java).parents[1]))
        built = subprocess.run(mvnw + ["-B", "-q", "package", "-DskipTests"], cwd=root / "order-processor", env=env,
                               capture_output=True)
        if built.returncode != 0:
            raise SmokeFailure("order-processor does not build: " + built.stdout.decode(errors="replace")[-800:])
        jar = next((root / "order-processor/target").glob("order-processor-*.jar"))

        print("... starting Kafka, MongoDB, products-api and clients-api", flush=True)
        for name, (port, image_args) in CONTAINERS.items():
            sh("docker", "run", "-d", "--rm", "--name", name, "-p", f"{port}:{port}", *image_args)
        wait_for("products-api", lambda: http_ok("http://localhost:8081/health"), 30)
        wait_for("clients-api", lambda: http_ok("http://localhost:8082/health"), 30)
        wait_for("MongoDB", lambda: sh("docker", "exec", "smoke-mongo", "mongosh", "--quiet", "--eval",
                                       "db.runCommand({ping: 1}).ok", check=False).returncode == 0, 60)
        wait_for("Kafka", lambda: sh("docker", "exec", "smoke-kafka", f"{KAFKA_BIN}/kafka-topics.sh",
                                     "--bootstrap-server", "localhost:9092", "--list", check=False).returncode == 0, 60)

        print("... starting order-processor", flush=True)
        with app_log.open("wb") as log:
            app = subprocess.Popen([java, "-jar", str(jar), "--orders.outbox.min-age=2s",
                                    "--orders.outbox.relay-interval=2s"], stdout=log, stderr=subprocess.STDOUT)

        def assigned():
            if app.poll() is not None:
                raise SmokeFailure("order-processor stopped while starting; see " + str(app_log))
            return "partitions assigned" in app_log.read_text(encoding="utf-8", errors="replace")
        wait_for("order-processor to join the consumer group", assigned, 90)

        print("... publishing the scenarios", flush=True)
        messages, broken = scenarios(root)
        publish(messages, work)
        verify_scenarios(checks, broken)
        verify_outbox_relay(checks)
        if options.db_outage:
            print("... stopping MongoDB (about a minute)", flush=True)
            verify_db_outage(checks, work)
    except SmokeFailure as failure:
        checks.check("Environment", False, str(failure))
    finally:
        if options.keep:
            print("\nLeft running. Stop with: docker stop " + " ".join(CONTAINERS)
                  + (f" ; and end order-processor (PID {app.pid})" if app else ""))
        else:
            if app:
                app.terminate()
                try:
                    app.wait(timeout=20)
                except subprocess.TimeoutExpired:
                    app.kill()
            sh("docker", "stop", *CONTAINERS, check=False)

    passed = checks.report()
    print(f"\nLogs: {work}")
    return 0 if passed else 1


if __name__ == "__main__":
    sys.exit(main())
