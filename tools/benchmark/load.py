#!/usr/bin/env python3
"""
Constant-rate syslog sender for the load test. Runs on the Mac, sends to the VM over UDP.
Messages carry the current time and one of 60 device hostnames; message mix reuses the
templates from tools/send-test-syslog.py. Stops early if /tmp/si-bench/STOP appears on the server
(written by monitor.sh) or if OpenNMS falls behind.

Example (500/min, then 25, 50, 100, 150, 200 per second, 10 minutes each):
  python3 load.py --host <opennms-ip> --ssh-config ssh.cfg --log sender.csv --start-id <max eventid> \
      --steps "8.333:600,25:600,50:600,100:600,150:600,200:600"
"""
import argparse, importlib.util, random, socket, subprocess, sys, time

ap = argparse.ArgumentParser()
ap.add_argument("--host", required=True, help="OpenNMS server address")
ap.add_argument("--port", type=int, default=10514)
ap.add_argument("--rate", type=int, default=4000)
ap.add_argument("--steps", default="", help="rate:seconds,rate:seconds,... (overrides --rate/--duration)")
ap.add_argument("--duration", type=int, default=3600)
ap.add_argument("--templates", default=__import__("os").path.join(__import__("os").path.dirname(__import__("os").path.abspath(__file__)), "..", "send-test-syslog.py"), help="path to tools/send-test-syslog.py")
ap.add_argument("--ssh-config", required=True)
ap.add_argument("--log", required=True)
ap.add_argument("--start-id", type=int, required=True, help="max eventid before the test")
ap.add_argument("--max-lag-s", type=int, default=120, help="stop if OpenNMS is this many seconds of traffic behind and falling further")
args = ap.parse_args()
steps = [tuple(float(x) for x in st.split(":")) for st in args.steps.split(",")] if args.steps else [(args.rate, args.duration)]
args.duration = sum(d for _, d in steps)
def rate_at(t):
    for rt, d in steps:
        if t < d:
            return rt
        t -= d
    return steps[-1][0]

spec = importlib.util.spec_from_file_location("gen", args.templates)
gen = importlib.util.module_from_spec(spec)
spec.loader.exec_module(gen)
T = gen.TEMPLATES
weights = [t[0] for t in T]
hosts = [f"sw-{i:02d}" for i in range(1, 41)] + [f"rtr-{i:02d}" for i in range(1, 11)] + [f"srv-{i:02d}" for i in range(1, 11)]

sock = socket.socket(socket.AF_INET, socket.SOCK_DGRAM)
sock.setsockopt(socket.SOL_SOCKET, socket.SO_SNDBUF, 4 * 1024 * 1024)
log = open(args.log, "w", buffering=1)
log.write("ts,sent_total,rate_last_10s,send_errors,target_rate\n")

tick = 0.01                      # send in 10 ms slices
start = time.monotonic()
next_t = start
sent = errors = 0
carry = 0.0
last_log, last_sent, last_stop_check = start, 0, start
stopped = None
lag_hist = []
while True:
    now = time.monotonic()
    if now - start >= args.duration:
        break
    if now - last_stop_check >= 30:
        last_stop_check = now
        try:
            r = subprocess.run(["ssh", "-F", args.ssh_config, "opennms",
                                "cat /tmp/si-bench/STOP 2>/dev/null; echo ID=$(tail -1 /tmp/si-bench/metrics.csv | cut -d, -f20)"],
                               capture_output=True, text=True, timeout=20)
        except subprocess.TimeoutExpired:
            continue
        lines = [l for l in r.stdout.splitlines() if l.strip()]
        stop_lines = [l for l in lines if not l.startswith("ID=")]
        if stop_lines:
            stopped = stop_lines[0]
            break
        ids = [l[3:] for l in lines if l.startswith("ID=") and l[3:].isdigit()]
        if ids:
            lag = sent - (int(ids[0]) - args.start_id)
            lag_hist.append(lag)
            log.write(f"# {int(time.time())} lag={lag}\n")
            if len(lag_hist) >= 3 and lag_hist[-1] > max(rate_at(now - start) * args.max_lag_s, 3000) and lag_hist[-1] > lag_hist[-2] > lag_hist[-3]:
                stopped = f"OpenNMS fell behind: {lag} messages not stored yet and growing"
                break
    cur_rate = rate_at(now - start)
    carry += cur_rate * tick
    n = int(carry)
    carry -= n
    stamp = time.strftime("%b %d %H:%M:%S")
    for _ in range(n):
        _, fac, sev, proc, make = random.choices(T, weights=weights)[0]
        pri = gen.FACILITY[fac] * 8 + gen.SEVERITY[sev]
        tag = f"{proc}[{random.randint(100, 32000)}]: " if proc else ""
        line = f"<{pri}>{stamp} {random.choice(hosts)} {tag}{make()}"
        try:
            sock.sendto(line.encode(), (args.host, args.port))
            sent += 1
        except OSError:
            errors += 1
    if now - last_log >= 10:
        log.write(f"{int(time.time())},{sent},{(sent - last_sent) / (now - last_log):.0f},{errors},{cur_rate:g}\n")
        last_log, last_sent = now, sent
    next_t += tick
    delay = next_t - time.monotonic()
    if delay > 0:
        time.sleep(delay)
    elif delay < -1:             # fell far behind (e.g. Mac was busy): don't burst to catch up
        next_t = time.monotonic()

elapsed = time.monotonic() - start
log.write(f"{int(time.time())},{sent},{sent / elapsed:.0f},{errors}\n")
print(f"sent={sent} in {elapsed:.0f}s avg={sent / elapsed:.0f}/s errors={errors} stopped={stopped}")
