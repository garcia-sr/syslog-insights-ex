#!/usr/bin/env python3
"""
Draws the charts in docs/performance.md from the raw data in docs/performance-data/.
Plain SVG, no libraries:  python3 tools/benchmark/make_charts.py
"""
import csv
import os
import statistics as st

ROOT = os.path.dirname(os.path.dirname(os.path.dirname(os.path.abspath(__file__))))
DATA = os.path.join(ROOT, "docs", "performance-data")
OUT = os.path.join(ROOT, "docs", "images")

# Palette (light surface; the images carry their own white background)
SURFACE, INK, INK2, GRID, AXIS, BAND = "#ffffff", "#191919", "#666666", "#e7e7e7", "#c2c2c2", "#f4f4f4"
BLUE, ORANGE, GRAY = "#257de0", "#f47230", "#8a8a8a"
FONT = "-apple-system, BlinkMacSystemFont, 'Segoe UI', Roboto, Helvetica, Arial, sans-serif"

STEP_NAMES = ["Idle", "500/min", "25/s", "50/s", "100/s", "150/s", "200/s"]

# ---------------------------------------------------------------- data
metrics = list(csv.DictReader(open(os.path.join(DATA, "metrics.csv"))))
sender_rows = [r for r in csv.reader(l for l in open(os.path.join(DATA, "sender.csv")) if not l.startswith("#"))][1:]
probes = list(csv.DictReader(open(os.path.join(DATA, "plugin.csv"))))

T0 = int(sender_rows[0][0]) - 10            # sender start (first log line is written after 10 s)
STEP_S = 600
BASELINE_S = 300
STEP_EDGES = [-BASELINE_S] + [i * STEP_S for i in range(7)]   # minutes: -5, 0, 10, ... 60


def minutes(ts):
    return (int(ts) - T0) / 60.0


m_t = [minutes(r["ts"]) for r in metrics]
m_rows = [(t, r) for t, r in zip(m_t, metrics) if -BASELINE_S / 60 <= t <= 60.5]


def rolling(values, n):
    out = []
    for i in range(len(values)):
        win = values[max(0, i - n + 1): i + 1]
        out.append(sum(win) / len(win))
    return out


# ---------------------------------------------------------------- svg helpers
class Chart:
    def __init__(self, title, subtitle, w=760, h=350, left=64, right=24, top=100, bottom=48):
        self.w, self.h = w, h
        self.l, self.r, self.t, self.b = left, right, top, bottom
        self.parts = []
        self.title, self.subtitle = title, subtitle

    # plot area
    @property
    def pw(self):
        return self.w - self.l - self.r

    @property
    def ph(self):
        return self.h - self.t - self.b

    def scales(self, x0, x1, y0, y1):
        self.x0, self.x1, self.y0, self.y1 = x0, x1, y0, y1

    def X(self, v):
        return self.l + (v - self.x0) / (self.x1 - self.x0) * self.pw

    def Y(self, v):
        return self.t + self.ph - (v - self.y0) / (self.y1 - self.y0) * self.ph

    def add(self, s):
        self.parts.append(s)

    def text(self, x, y, s, size=12, color=INK2, anchor="start", weight=400):
        self.add(f'<text x="{x:.1f}" y="{y:.1f}" font-size="{size}" fill="{color}" text-anchor="{anchor}" '
                 f'font-weight="{weight}">{s}</text>')

    def step_bands(self):
        for i in range(len(STEP_EDGES) - 1):
            a, b = STEP_EDGES[i] / 60, STEP_EDGES[i + 1] / 60
            if i % 2 == 0:
                self.add(f'<rect x="{self.X(a):.1f}" y="{self.t}" width="{self.X(b) - self.X(a):.1f}" '
                         f'height="{self.ph}" fill="{BAND}"/>')
            self.text((self.X(a) + self.X(b)) / 2, self.t - 8, STEP_NAMES[i], size=11, anchor="middle")

    def y_grid(self, ticks, fmt=lambda v: f"{v:,.0f}", label=None):
        for v in ticks:
            y = self.Y(v)
            color = AXIS if v == self.y0 else GRID
            self.add(f'<line x1="{self.l}" x2="{self.l + self.pw}" y1="{y:.1f}" y2="{y:.1f}" stroke="{color}" '
                     f'stroke-width="1"/>')
            self.text(self.l - 8, y + 4, fmt(v), size=11, anchor="end")
        if label:
            self.add(f'<text transform="translate(16,{self.t + self.ph / 2:.1f}) rotate(-90)" font-size="11" '
                     f'fill="{INK2}" text-anchor="middle">{label}</text>')

    def x_ticks(self, ticks, fmt, label):
        for v in ticks:
            self.text(self.X(v), self.t + self.ph + 18, fmt(v), size=11, anchor="middle")
        self.text(self.l + self.pw / 2, self.h - 8, label, size=11, anchor="middle")

    def line(self, pts, color, width=2, dash=None):
        d = " ".join(f"{'M' if i == 0 else 'L'}{self.X(x):.1f},{self.Y(y):.1f}" for i, (x, y) in enumerate(pts))
        extra = f' stroke-dasharray="{dash}"' if dash else ""
        self.add(f'<path d="{d}" fill="none" stroke="{color}" stroke-width="{width}" stroke-linejoin="round" '
                 f'stroke-linecap="round"{extra}/>')

    def legend(self, items):
        x = self.l
        for name, color, kind in items:
            y = 74
            if kind == "line":
                self.add(f'<line x1="{x}" x2="{x + 18}" y1="{y - 4}" y2="{y - 4}" stroke="{color}" stroke-width="2" '
                         f'stroke-linecap="round"/>')
            else:
                self.add(f'<rect x="{x}" y="{y - 10}" width="12" height="12" rx="2" fill="{color}"/>')
            self.text(x + 24, y, name, size=12, color=INK)
            x += 24 + len(name) * 6.8 + 24

    def save(self, name, alt):
        head = (f'<svg xmlns="http://www.w3.org/2000/svg" width="{self.w}" height="{self.h}" '
                f'viewBox="0 0 {self.w} {self.h}" font-family="{FONT}" role="img" aria-label="{alt}">'
                f'<title>{alt}</title>'
                f'<rect width="{self.w}" height="{self.h}" rx="8" fill="{SURFACE}"/>')
        self.parts.insert(0, f'<text x="{self.l}" y="26" font-size="15" font-weight="600" fill="{INK}">{self.title}</text>'
                             f'<text x="{self.l}" y="46" font-size="12" fill="{INK2}">{self.subtitle}</text>')
        with open(os.path.join(OUT, name), "w") as f:
            f.write(head + "".join(self.parts) + "</svg>\n")
        print("wrote", name)


minute_ticks = [-5, 0, 10, 20, 30, 40, 50, 60]
fmt_min = lambda v: f"{v:.0f}"
X_LABEL = "Minutes since syslog started"

# ---------------------------------------------------------------- 1. ramp: sent vs stored
c = Chart("OpenNMS stored every message at every step",
          "Syslog messages per second: sent, and written to the database by OpenNMS (30-second average)")
c.scales(-5, 60, 0, 250)
c.step_bands()
c.y_grid([0, 50, 100, 150, 200, 250], label="Messages per second")
c.x_ticks(minute_ticks, fmt_min, X_LABEL)
sent = [(-5, 0), (0, 0)]
rates = [500 / 60, 25, 50, 100, 150, 200]
for i, rt in enumerate(rates):
    sent += [(i * 10, rt), ((i + 1) * 10, rt)]
c.line(sent, GRAY, width=2, dash="5 4")
stored = []
win = 6  # 6 x 5 s = 30 s
for i in range(win, len(m_rows), 2):
    (ta, ra), (tb, rb) = m_rows[i - win], m_rows[i]
    if ra["max_eventid"] and rb["max_eventid"]:
        rate = (int(rb["max_eventid"]) - int(ra["max_eventid"])) / ((tb - ta) * 60)
        if tb <= 60:
            stored.append((tb, max(rate, 0)))
c.line(stored, BLUE)
c.legend([("Rate sent", GRAY, "line"), ("Stored by OpenNMS", BLUE, "line")])
c.save("perf-ramp.svg", "Line chart: syslog rate sent stepping from 0 to 200 per second over an hour, "
                        "with the rate stored by OpenNMS tracking it at every step")

# ---------------------------------------------------------------- 2. CPU: OpenNMS vs PostgreSQL
c = Chart("CPU used by OpenNMS and PostgreSQL",
          "Percent of one CPU core, 1-minute average. The bumps every 5 minutes are OpenNMS' own scheduled jobs.")
c.scales(-5, 60, 0, 100)
c.step_bands()
c.y_grid([0, 25, 50, 75, 100], fmt=lambda v: f"{v:.0f}%", label="% of one CPU core")
c.x_ticks(minute_ticks, fmt_min, X_LABEL)
ts = [t for t, _ in m_rows]
onms = rolling([int(r["java_cpu"]) for _, r in m_rows], 12)
pg = rolling([int(r["pg_cpu"]) for _, r in m_rows], 12)
c.line(list(zip(ts, pg)), ORANGE)
c.line(list(zip(ts, onms)), BLUE)
c.legend([("OpenNMS", BLUE, "line"), ("PostgreSQL", ORANGE, "line")])
c.save("perf-cpu.svg", "Line chart: OpenNMS CPU rises from about 5% to 19% of one core and PostgreSQL from 0% to "
                       "12% as syslog goes from none to 200 per second")


# ---------------------------------------------------------------- 3. headroom: server busy per step (bars)
def near_probe(t_min):
    return any(-5 / 60 <= t_min - minutes(p["ts"]) <= 20 / 60 for p in probes)


busy = []
for i in range(len(STEP_EDGES) - 1):
    a, b = STEP_EDGES[i] / 60, STEP_EDGES[i + 1] / 60
    vals = [100 - int(r["cpu_idle"]) for t, r in m_rows if a <= t < b and not near_probe(t)]
    busy.append(st.mean(vals))
c = Chart("The server stayed more than 80% idle",
          "Average CPU busy across both cores, per step (excluding the moments the plugin's test reports ran)",
          h=330, top=84, bottom=44)
c.scales(0, len(busy), 0, 100)
c.y_grid([0, 25, 50, 75, 100], fmt=lambda v: f"{v:.0f}%", label="Server CPU busy")
slot = c.pw / len(busy)
bw = min(56, slot - 18)
for i, v in enumerate(busy):
    x = c.l + slot * i + (slot - bw) / 2
    y = c.Y(v)
    h = c.Y(0) - y
    # bar with 4px rounded top, square at the baseline
    r = min(4, h)
    c.add(f'<path d="M{x:.1f},{c.Y(0):.1f} V{y + r:.1f} Q{x:.1f},{y:.1f} {x + r:.1f},{y:.1f} H{x + bw - r:.1f} '
          f'Q{x + bw:.1f},{y:.1f} {x + bw:.1f},{y + r:.1f} V{c.Y(0):.1f} Z" fill="{BLUE}"/>')
    c.text(x + bw / 2, y - 6, f"{int(v + 0.5)}%", size=12, color=INK, anchor="middle", weight=600)
    c.text(x + bw / 2, c.t + c.ph + 18, STEP_NAMES[i], size=11, anchor="middle")
c.text(c.l + c.pw / 2, c.h - 6, "Syslog rate", size=11, anchor="middle")
c.save("perf-headroom.svg", "Bar chart: average server CPU busy per step: idle 3%, 500 per minute 7%, 25 per second 7%, "
                            "50 per second 9%, 100 per second 15%, 150 per second 16%, 200 per second 18%")

# ---------------------------------------------------------------- 4. memory
c = Chart("Free memory stayed flat",
          "Memory available to new programs (MB), 1-minute average. The server has 3,452 MB in total.", top=84)
c.scales(-5, 60, 0, 2000)
c.step_bands()
c.y_grid([0, 500, 1000, 1500, 2000], label="MB available")
c.x_ticks(minute_ticks, fmt_min, X_LABEL)
mem = rolling([int(r["mem_avail_mb"]) for _, r in m_rows], 12)
c.line(list(zip(ts, mem)), BLUE)
c.save("perf-memory.svg", "Line chart: available memory stays between about 1,100 and 1,250 MB for the whole test")

# ---------------------------------------------------------------- 5. plugin: report time vs events
pts = [(int(p["events"]), float(p["http_s"])) for p in probes if p["range"] == "1h" and p["events"] and int(p["events"]) > 0]
pts.sort()
c = Chart("Report time grows gently with the number of events",
          "Time for a fresh (not cached) last-hour report while syslog was arriving; each dot is one report", h=330, top=76)
c.scales(0, 250000, 0, 3.5)
c.y_grid([0, 1, 2, 3], fmt=lambda v: f"{v:.0f} s", label="Seconds")
c.x_ticks([0, 50000, 100000, 150000, 200000, 250000], lambda v: f"{v / 1000:.0f}K" if v else "0",
          "Syslog events in the report")
c.line(pts, BLUE)
for x, y in pts:
    c.add(f'<circle cx="{c.X(x):.1f}" cy="{c.Y(y):.1f}" r="4" fill="{BLUE}" stroke="{SURFACE}" stroke-width="2"/>')
lx, ly = pts[-1]
c.text(c.X(lx) + 8, c.Y(ly) - 30, f"{ly:.1f} s for {lx:,} events", size=12, color=INK, anchor="end", weight=600)
c.text(c.X(lx) + 8, c.Y(ly) - 14, "The same report reopened: 0.01 s", size=11, anchor="end")
c.save("perf-report-time.svg", "Line chart: fresh report time rises from 0.1 seconds at 12,000 events to about "
                               "2.9 seconds at 220,000 events")
