"""Disposable integration test. Uses the packaged Java service, the real ARP OAR and custom_topo.py."""
import argparse
import base64
import contextlib
import json
import os
from pathlib import Path
import queue
import re
import secrets
import socket
import subprocess
import threading
import time
import urllib.error
import urllib.request

ROOT = Path(__file__).resolve().parents[1]
JAR = ROOT / "application/target/sdn-application-1.0.0.jar"
OAR = ROOT / "onos-plugin/target/arp-bridge-1.0.0.oar"
OUT = ROOT / "target" / "verification"
AUTH = "Basic " + base64.b64encode(b"onos:rocks").decode()
TOKEN = os.environ.get("SDN_TOKEN") or secrets.token_urlsafe(30)
HTTP = urllib.request.build_opener(urllib.request.ProxyHandler({}))
FLAGS = getattr(subprocess, "CREATE_NO_WINDOW", 0)


def check(ok, message):
    if not ok:
        raise RuntimeError(message)


def docker(*args, env=None, timeout=45):
    result = subprocess.run(["docker", *args], env=env, capture_output=True, text=True,
                            encoding="utf-8", errors="replace", timeout=timeout, creationflags=FLAGS)
    check(result.returncode == 0, result.stderr)
    return result.stdout.strip()


def request(url, headers, body=None, method=None, timeout=20):
    if isinstance(body, dict):
        body = json.dumps(body).encode()
        headers = {**headers, "Content-Type": "application/json"}
    elif isinstance(body, bytes):
        headers = {**headers, "Content-Type": "application/octet-stream"}
    req = urllib.request.Request(url, data=body, headers=headers, method=method)
    try:
        with HTTP.open(req, timeout=timeout) as response:
            raw = response.read()
            return json.loads(raw) if raw else None
    except urllib.error.HTTPError as error:
        raise RuntimeError(f"{url} HTTP {error.code}: {error.read()[:400]!r}") from error


def until(label, predicate, seconds=60):
    deadline = time.monotonic() + seconds
    detail = ""
    while time.monotonic() < deadline:
        try:
            value = predicate()
            if value:
                return value
        except (OSError, ValueError, RuntimeError) as error:
            detail = str(error)
        time.sleep(1)
    raise RuntimeError(f"Timed out: {label}. {detail}")


def stop_process(proc):
    if proc.poll() is None:
        proc.terminate()
        try:
            proc.wait(timeout=8)
        except subprocess.TimeoutExpired:
            proc.kill()
            proc.wait()


def save_log(controller):
    content = docker("exec", controller, "sh", "-c",
                     "tail -n 600 /root/onos/apache-karaf-*/data/log/karaf.log")
    (OUT / "onos.log").write_text(content.replace(TOKEN, "[redacted]"), encoding="utf-8")


def probe(container, stack):
    for file in (ROOT / "mininet/custom_topo.py", ROOT / "mininet/mininet_probe.py"):
        docker("cp", str(file), container + ":/tmp/")
    proc = subprocess.Popen(["docker", "exec", "-i", container, "python3", "-u", "/tmp/mininet_probe.py"],
                            stdin=subprocess.PIPE, stdout=subprocess.PIPE, stderr=subprocess.STDOUT,
                            text=True, encoding="utf-8", errors="replace", creationflags=FLAGS)
    stack.callback(stop_process, proc)
    results = queue.Queue()

    def read():
        with (OUT / "mininet.log").open("w", encoding="utf-8") as log:
            for line in proc.stdout:
                log.write(line)
                log.flush()
                if line.startswith("RESULT "):
                    results.put(json.loads(line[7:]))
        results.put(None)

    threading.Thread(target=read, daemon=True).start()

    def command(name=None):
        if name:
            proc.stdin.write(name + "\n")
            proc.stdin.flush()
        value = results.get(timeout=65)
        check(value is not None, "Mininet exited. See target/verification/mininet.log")
        return value

    check(command() == "ready", "Mininet did not start")
    return command


def console(api, command, port):
    print(f"Spring Boot: http://127.0.0.1:{port}/api")
    print("Commands: h1-h2, h2-h1, h3-h1, bridge-down, flows, topology,")
    print("          preview <source> <destination>, apply <source> <destination>, exit")
    while True:
        try:
            parts = input("sdn> ").split()
            if not parts:
                continue
            if parts[0] == "exit":
                return
            if parts[0] in ("h1-h2", "h2-h1", "h3-h1", "bridge-down"):
                print(command(parts[0]))
            elif parts[0] in ("flows", "topology"):
                print(json.dumps(api(parts[0]), indent=2))
            elif parts[0] in ("preview", "apply") and len(parts) == 3:
                pair = {"source": parts[1], "destination": parts[2]}
                print(json.dumps(api("paths/" + parts[0], pair), indent=2))
            else:
                print("Example: preview 10.0.0.1 10.0.0.2")
        except (EOFError, KeyboardInterrupt):
            return
        except RuntimeError as error:
            print(error)


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--interactive", action="store_true", help="Open a lab console instead of running checks")
    args = parser.parse_args()
    check(JAR.is_file() and OAR.is_file(), "Run mvn package first")
    OUT.mkdir(parents=True, exist_ok=True)
    name = "sdn-verify-" + secrets.token_hex(5)
    onos, mn = name + "-onos", name + "-mn"
    with socket.socket() as sock:
        sock.bind(("127.0.0.1", 0))
        port = sock.getsockname()[1]
    env = dict(os.environ, SDN_TOKEN=TOKEN, SDN_PORT=str(port), SDN_BIND="0.0.0.0",
               SDN_ARP_URL=f"http://host.docker.internal:{port}/api/report/arp",
               ONOS_USERNAME="onos", ONOS_PASSWORD="rocks")
    with contextlib.ExitStack() as stack:
        docker("network", "create", name)
        stack.callback(docker, "network", "rm", name)
        docker("run", "-d", "--pull=never", "--name", onos, "--network", name, "--network-alias", "onos",
               "-p", "127.0.0.1::8181", "-e", "SDN_ARP_URL", "-e", "SDN_TOKEN",
               "-e", "ONOS_APPS=drivers,openflow,hostprovider,lldpprovider", "onosproject/onos:2.7.0", env=env)
        stack.callback(docker, "rm", "-fv", onos)
        stack.callback(save_log, onos)
        env["ONOS_URL"] = "http://" + docker("port", onos, "8181/tcp").splitlines()[0] + "/onos/v1"

        def controller(path, **kwargs):
            return request(env["ONOS_URL"] + "/" + path, {"Authorization": AUTH}, **kwargs)

        def api(path, body=None, **kwargs):
            return request(f"http://127.0.0.1:{port}/api/" + path, {"X-SDN-Token": TOKEN}, body, **kwargs)

        print("Starting isolated ONOS", name, flush=True)
        until("ONOS REST", lambda: controller("devices", timeout=4), 120)
        for app in controller("applications")["applications"]:
            if app["name"] in ("org.onosproject.fwd", "org.onosproject.proxyarp") and app["state"] == "ACTIVE":
                controller("applications/" + app["name"] + "/active", method="DELETE")
        log = stack.enter_context((OUT / "application.log").open("wb"))
        java = subprocess.Popen(["java", "-jar", str(JAR)], cwd=ROOT, env=env,
                                stdout=log, stderr=subprocess.STDOUT, creationflags=FLAGS)
        stack.callback(stop_process, java)
        until("Spring Boot", lambda: api("topology"), 35)
        controller("applications?activate=true", body=OAR.read_bytes(), timeout=45)
        until("ARP bridge", lambda: docker("exec", onos, "sh", "-c",
              "grep -F 'SDN ARP bridge started' /root/onos/apache-karaf-*/data/log/karaf.log | tail -1"), 35)
        print("Spring Boot and ARP bridge ready", flush=True)
        docker("run", "-di", "--pull=never", "--name", mn, "--network", name,
               "--cap-add=NET_ADMIN", "--cap-add=SYS_ADMIN", "-e", "SDN_CONTROLLER=onos", "sdn-lab:latest")
        stack.callback(docker, "rm", "-fv", mn)
        command = probe(mn, stack)

        def discovered():
            topo = api("topology")
            return (sum(d["available"] for d in topo["devices"]) == 18
                    and sum(l["state"] == "ACTIVE" for l in topo["links"]) == 48)

        until("18 switches and 48 directed links", discovered, 90)
        command("discover")
        until("host discovery", lambda: len(api("topology")["hosts"]) == 3, 25)
        active = {a["name"] for a in controller("applications")["applications"] if a["state"] == "ACTIVE"}
        check(not active.intersection({"org.onosproject.fwd", "org.onosproject.proxyarp"}), "Competing app")
        if args.interactive:
            console(api, command, port)
            return
        path = {"source": "10.0.0.1", "destination": "10.0.0.2"}
        plan = api("paths/preview", path)
        hops = [int(h["deviceId"][3:], 16) for h in plan["route"]["hops"]]
        check(hops == [18, 15, 14, 17], f"Unexpected BFS path: {hops}")
        check(not api("flows"), "Preview must be read-only")
        print("18 switches, 48 directed links, 3 hosts. h1 -> h2:", hops, flush=True)
        evidence = {"topology": api("topology"), "activeApps": sorted(active), "plan": plan, "ping": {}}
        for pair in ("h1-h2", "h2-h1", "h3-h1"):
            result = command(pair)
            print(pair, result.strip(), flush=True)
            check("3 received" in result, f"{pair} failed")
            evidence["ping"][pair] = result
            if pair == "h1-h2":
                rules = api("flows")
                check(len(rules) == 8 and all(r["state"] == "ADDED" for r in rules), "ARP did not install 8 rules")
                repeat = api("paths/apply", path)["result"]
                check(repeat == {"written": 0, "reused": 8, "confirmed": 8}, "Duplicate rules")
                evidence["repeat"] = repeat
        counters = command("counters")
        hits = {}
        for flow in rules:
            device = "s" + str(int(flow["deviceId"][3:], 16))
            cookie = int(flow["id"])
            packets = [int(n) for key, n in re.findall(r"cookie=0x([0-9a-f]+),.*?n_packets=(\d+)", counters[device])
                       if int(key, 16) == cookie]
            check(packets and max(packets) > 0, f"No packet hits: {device} {cookie}")
            hits[f"{device}/{cookie}"] = max(packets)
        evidence.update(hits=hits, flows=api("flows"))
        check(len(hits) == 8, "Expected 8 distinct forwarding entries")
        first = rules[0]
        api(f"flows/{first['deviceId']}/{first['id']}", method="DELETE")
        until("scoped delete", lambda: not any(f["id"] == first["id"] and f["deviceId"] == first["deviceId"]
                                              for f in api("flows")), 20)
        repaired = api("paths/apply", path)["result"]
        check(repaired["written"] == 1 and repaired["reused"] == 7, "Expected one repaired rule")
        evidence["repair"] = repaired
        command("bridge-down")
        until("s14-s15 link withdrawal", lambda: sum(l["state"] == "ACTIVE"
              for l in api("topology")["links"]) == 46, 45)
        reroute = api("paths/apply", path)
        alternate = [int(h["deviceId"][3:], 16) for h in reroute["plan"]["route"]["hops"]]
        check(14 not in alternate or 15 not in alternate or abs(alternate.index(14) - alternate.index(15)) > 1,
              "Broken link still used")
        result = command("h1-h2")
        check("3 received" in result, f"Manual reroute failed: {result}")
        evidence["manualReroute"] = {"switches": alternate, "install": reroute["result"], "ping": result}
        print("Manual reroute after s14-s15 down:", alternate, flush=True)
        (OUT / "result.json").write_text(json.dumps(evidence, indent=2), encoding="utf-8")
        print("PASS: ARP, ping, 8 OVS hits, reuse and scoped repair. Cleaning up.", flush=True)


if __name__ == "__main__":
    main()
