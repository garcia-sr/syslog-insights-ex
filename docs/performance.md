# Syslog Insights: performance test report

This page answers two questions customers ask before installing the plugin:

1. **Does the plugin slow down OpenNMS or the database?**
2. **How long does a report take on a busy system?**

Short answers: the plugin uses no resources unless someone has its page open, and a report over a quarter of a
million syslog events took about 2.5 seconds on a deliberately small server.

## Test server

The server was smaller than most production OpenNMS installations on purpose. Bigger servers will do better.

| | |
|---|---|
| OpenNMS | Horizon 36.0.6, OpenJDK 21, 1.9 GB Java heap |
| PostgreSQL | 16, on the same server as OpenNMS, default settings |
| Hardware | 2 CPUs, 3.4 GB RAM, virtual machine |
| Plugin | Syslog Insights 0.1.0, default settings |

**Syslog traffic.** A second machine sent a realistic mix of syslog messages from 60 device names: Cisco
link and line-protocol changes, SSH login failures, firewall denies, BGP, NTP, kernel and other messages. Each
message carried random IP addresses, ports and interface numbers, so almost every event had a different message
text. That is harder on the plugin than real traffic.

**How it ran.** Five minutes with no syslog, to measure the idle baseline. Then the rate went up in six steps of
10 minutes each, from 500 messages per minute to 200 per second. Every 5 seconds the server's CPU, memory, disk
and network use were recorded, plus the CPU of OpenNMS and PostgreSQL. Every 5 minutes the plugin ran a fresh
(not cached) report for the last hour and the last 24 hours.

## Result 1: OpenNMS kept up at every step

![Rate sent vs rate stored, stepping from 0 to 200 per second](images/perf-ramp.svg)

All 320,000 messages sent were received and stored. None were dropped, and OpenNMS never fell behind by
more than about 15 seconds.

| Syslog rate | Per day | Server CPU busy | OpenNMS CPU | PostgreSQL CPU | Disk writes |
|---|---|---|---|---|---|
| none (baseline) | | 2% | 5% | 0% | 0.4 MB/s |
| 500 per minute | 0.7 million | 7% | 10% | 1% | 0.2 MB/s |
| 25 per second | 2.2 million | 7% | 8% | 3% | 0.4 MB/s |
| 50 per second | 4.3 million | 9% | 10% | 4% | 0.9 MB/s |
| 100 per second | 8.6 million | 15% | 14% | 8% | 2.3 MB/s |
| 150 per second | 13 million | 16% | 17% | 10% | 3.8 MB/s |
| 200 per second | 17 million | 18% | 19% | 12% | 4.9 MB/s |

*Server CPU busy* is the share of both CPUs together. *OpenNMS* and *PostgreSQL* are a percentage of one CPU
core. Free memory stayed above 1 GB throughout, nothing was swapped, and disk was never a bottleneck. Every
5 minutes OpenNMS ran its own scheduled work for about 5 seconds; that is OpenNMS' normal behaviour, also
present with no syslog at all, so those moments are left out of the averages.

Even at 200 messages per second, the small test server was more than 80% idle:

![Average server CPU busy per step: 2% idle, rising to 18% at 200 per second](images/perf-headroom.svg)

![CPU of OpenNMS and PostgreSQL over the hour](images/perf-cpu.svg)

![Available memory over the hour, flat at about 1.1 to 1.25 GB](images/perf-memory.svg)

Each stored syslog event took about **2.1 KB** of database space, including indexes. At 200 per second that is
about 36 GB per day. OpenNMS' own event retention settings decide how long events are kept.

## Result 2: reports stay fast

The plugin ran a fresh report every 5 minutes while the traffic was flowing. Report time grew with the number
of events in the time range, and stayed low:

| Syslog events in the report | Distinct messages | Fresh report, while syslog was arriving |
|---|---|---|
| 12,000 | 3,500 | 0.1 seconds |
| 47,000 | 13,500 | 0.4–0.5 seconds |
| 98,000 | 28,000 | 1 second |
| 173,000 | 49,000 | 1.9–2.4 seconds |
| 220,000 | 62,000 | 2.4–2.9 seconds |
| 248,000 (after the test, server quiet) | 70,000 | 2.5 seconds |

The ranges are the last-hour and last-24-hours reports taken a moment apart.

![Report time against number of events: 0.1 seconds at 12,000 rising to 2.9 seconds at 220,000](images/perf-report-time.svg)

One fresh report over 248,000 events cost about **1.5 CPU-seconds in PostgreSQL** and **1.4 CPU-seconds in
OpenNMS**, and used no measurable extra memory. Reopening the same report, changing Top N, toggling grouping
or switching tabs within 5 minutes reuses the result: **0.01 seconds**. Exporting it to Excel took
**0.03 seconds**.

In an earlier, larger test with **1.13 million** syslog events in the table, a fresh report took about
**12 seconds** (6 CPU-seconds each for PostgreSQL and OpenNMS, about 40 MB of memory while it ran), and the
"Everything" range took 43 seconds.

## What this means for you

- **The plugin is idle unless someone uses it.** It does not run in the background, does not schedule anything,
  and is not involved in receiving or storing syslog. If nobody opens the page, it uses nothing.
- **It only reads.** Reports run in a read-only transaction with a time limit, so the plugin cannot change or
  lose events.
- **One report at a time.** Only one report query runs at a time across all users, so several people opening the
  page together can't pile up queries on the database.
- **Its cost is small and short.** Even on a 2-CPU server, a report over a quarter of a million events is one
  CPU core for about 2 seconds, then nothing for the next 5 minutes while the result is reused.

## A note on very high syslog volume (OpenNMS itself, not this plugin)

We also tried much higher rates, and found limits that have nothing to do with the plugin. They are worth knowing
when you size a server:

- OpenNMS' default syslog events raise **alarms**. Repeats of the same message from the same node share one
  alarm, which OpenNMS updates every time it repeats.
- In our test none of the senders were nodes in OpenNMS, so all traffic piled onto a handful of alarms. Above
  a few hundred messages per second, those few alarms became a bottleneck in PostgreSQL. At 4,000 per second
  OpenNMS fell behind, and after about 6 minutes its syslog listener stopped accepting messages until OpenNMS
  was restarted.
- Real devices are usually provisioned nodes, which spreads alarms out and helps a lot. We did not verify rates
  above 200 per second on this small server.

If your devices send more than a few hundred messages per second, plan for more CPU, or receive syslog on a
Minion. This plugin can help bring the volume down: the top few messages are usually most of the traffic, and a
`syslogd-configuration` rule can turn each into a specific event, or drop it, so it never becomes an alarm.

## Reproducing the test

The raw measurements are in [performance-data/](performance-data/) (`metrics.csv`: server, OpenNMS and
PostgreSQL every 5 seconds; `sender.csv`: the rate sent; `plugin.csv`: each test report). The scripts are in
[tools/benchmark/](../tools/benchmark/): `monitor.sh` and `plugin-probe.sh` run on the OpenNMS server,
`load.py` sends the syslog from another machine, and `make_charts.py` redraws these charts from the data.
Run load tests only against a test system: they fill the event table with test messages.
