#!/usr/bin/env python3
"""
Send realistic test syslog messages to OpenNMS so Syslog Insights Ex has something to show.

Run it ON a test OpenNMS server (it only uses the Python standard library):

    python3 tools/send-test-syslog.py                 # 4000 messages spread over the last 24 hours
    python3 tools/send-test-syslog.py --count 500 --hours 1 --port 514

Messages are backdated (the syslog timestamp becomes the event time) and sent from every local IPv4
address, so the "Over time" and "By node" views have some shape. Do not point this at production.
"""
import argparse
import random
import socket
import subprocess
import time

FACILITY = {"user": 1, "daemon": 3, "auth": 4, "authpriv": 10, "local0": 16, "local4": 20, "local7": 23}
SEVERITY = {"Emergency": 0, "Alert": 1, "Critical": 2, "Error": 3, "Warning": 4, "Notice": 5, "Informational": 6, "Debug": 7}


def rip():
    return f"{random.choice([10, 172, 192])}.{random.randint(0, 255)}.{random.randint(0, 255)}.{random.randint(1, 254)}"


def port():
    return random.randint(1024, 65535)


# (weight, facility, severity, process, message factory). A few rare-but-serious ones are mixed into
# the noise on purpose: that is the kind of message the report should surface.
TEMPLATES = [
    (30, "local7", "Notice", None, lambda: f"%LINK-3-UPDOWN: Interface GigabitEthernet1/0/{random.randint(1, 48)}, changed state to {random.choice(['down', 'up'])}"),
    (18, "local7", "Notice", None, lambda: f"%LINEPROTO-5-UPDOWN: Line protocol on Interface Gi1/0/{random.randint(1, 48)}, changed state to down"),
    (22, "auth", "Warning", "sshd", lambda: f"Failed password for {random.choice(['root', 'admin', 'oracle', 'test'])} from {rip()} port {port()} ssh2"),
    (12, "local0", "Notice", None, lambda: f"%SEC-6-IPACCESSLOGP: list 101 denied tcp {rip()}({port()}) -> {rip()}({random.choice([22, 23, 445, 3389])}), 1 packet"),
    (8, "daemon", "Informational", "ntpd", lambda: "kernel reports TIME_ERROR: 0x41: Clock Unsynchronized"),
    (6, "local7", "Error", None, lambda: f"%SYS-3-CPUHOG: Task is running for ({random.randint(2001, 9000)})msecs, more than (2000)msecs ({random.randint(1, 900)}/{random.randint(1, 900)}),process = Exec."),
    (5, "local7", "Warning", None, lambda: f"%BGP-5-ADJCHANGE: neighbor {rip()} Down BGP Notification sent"),
    (5, "user", "Debug", "kernel", lambda: f"[{random.randint(1000, 999999)}.{random.randint(100000, 999999)}] eth{random.randint(0, 3)}: link up, 1000 Mbps, full duplex"),
    (4, "authpriv", "Informational", "sudo", lambda: "vagrant : TTY=pts/0 ; PWD=/home/vagrant ; USER=root ; COMMAND=/bin/systemctl status opennms"),
    (2, "local7", "Notice", None, lambda: f"%DOT1X-5-FAIL: Authentication failed for client ({random.randint(0, 0xffff):04x}.{random.randint(0, 0xffff):04x}.{random.randint(0, 0xffff):04x}) on Interface Gi1/0/{random.randint(1, 48)}"),
    (1, "local4", "Critical", None, lambda: f"%PLATFORM_ENV-1-FAN: Faulty fan{random.randint(1, 4)} detected"),
    (1, "local7", "Alert", None, lambda: f"%ENVMON-1-OVERTEMP: Temperature {random.randint(70, 95)}C exceeds threshold on module {random.randint(1, 4)}"),
    (1, "auth", "Emergency", "kernel", lambda: "Out of memory: Killed process 4242 (java) total-vm:8123456kB"),
]


def local_ipv4s():
    out = subprocess.run(["ip", "-4", "-o", "addr"], capture_output=True, text=True).stdout
    return [line.split()[3].split("/")[0] for line in out.splitlines() if line.split()[3]] or ["127.0.0.1"]


def main():
    ap = argparse.ArgumentParser(description=__doc__, formatter_class=argparse.RawDescriptionHelpFormatter)
    ap.add_argument("--host", default="127.0.0.1")
    ap.add_argument("--port", type=int, default=10514, help="OpenNMS syslog port (syslogd-configuration.xml)")
    ap.add_argument("--count", type=int, default=4000)
    ap.add_argument("--hours", type=float, default=24)
    ap.add_argument("--rate", type=int, default=200, help="messages per second")
    args = ap.parse_args()

    sources = local_ipv4s()
    weights = [t[0] for t in TEMPLATES]
    now = time.time()
    socks = {}
    for ip in sources:
        s = socket.socket(socket.AF_INET, socket.SOCK_DGRAM)
        try:
            s.bind((ip, 0))
        except OSError:
            continue
        socks[ip] = s
    print(f"Sending {args.count} messages to {args.host}:{args.port} from {', '.join(socks)}")

    # A burst one third of the way back makes the time heatmap show a "storm".
    storm_center = now - args.hours * 3600 / 3
    for i in range(args.count):
        _, fac, sev, proc, make = random.choices(TEMPLATES, weights=weights)[0]
        if random.random() < 0.25:
            ts = storm_center + random.uniform(-900, 900)
        else:
            ts = now - random.uniform(0, args.hours * 3600)
        pri = FACILITY[fac] * 8 + SEVERITY[sev]
        stamp = time.strftime("%b %d %H:%M:%S", time.localtime(ts))
        tag = f"{proc}[{random.randint(100, 32000)}]: " if proc else ""
        src = random.choice(list(socks))
        host = {"127.0.0.1": "localhost"}.get(src, f"dev-{src.split('.')[-1]}")
        line = f"<{pri}>{stamp} {host} {tag}{make()}"
        socks[src].sendto(line.encode(), (args.host, args.port))
        if args.rate and i % args.rate == args.rate - 1:
            time.sleep(1)
    print("Done. Events appear in OpenNMS within a few seconds.")


if __name__ == "__main__":
    main()
