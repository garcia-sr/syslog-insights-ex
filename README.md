# Syslog Insights for OpenNMS

When Syslogd receives a message that no rule in `syslogd-configuration` matches, OpenNMS files it as a generic
event (`uei.opennms.org/syslogd/<facility>/<severity>`). The text is only visible by opening each event. On a busy
system thousands of these pile up, and real problems get lost in the noise.

Syslog Insights adds a **Plugins → Syslog Insights** page to the OpenNMS web UI. It groups those events by what
the message says and counts them:

- **Top messages:** top 5 / 10 / 25 / 100 / 250 messages with counts, share of all syslog events, number of
  sending nodes, severities, last seen, and a trend line. Click a row for an example message and the nodes
  sending it.
- **Group similar messages** (default on): messages that differ only in an IP address, interface name, MAC
  address, number or timestamp are counted together, e.g. `Interface <IF>, changed state to down`. Turn it off
  to count only identical message text.
- **Over time** and **By node:** heatmaps that show when each message happens and which devices send it.
- **Time range:** last hour, 24 hours, 7 days, 30 days, custom, or *Everything* (asks for confirmation first,
  because it reads every stored event).
- **Export:** Excel (`.xlsx`, with Summary, Top messages, By node and Over time sheets) or CSV.

Each frequent message on the list is a candidate for a `syslogd-configuration` rule (its own UEI, alarm data
or discard), which is the long-term fix for the noise.

## Supported versions

| OpenNMS | Java | Status |
|---|---|---|
| Horizon 36 | 17, 21 | Tested on 36.0.6 with OpenJDK 21, PostgreSQL 16 |
| Horizon 37 | 17, 21 | Expected to work; not yet tested |
| Meridian 2025 | 17 | Expected to work; not yet tested |
| Meridian 2026 | 17, 21 | Expected to work; not yet tested |

## Build

Build on the OpenNMS server itself (or any Linux/macOS machine). You need:

- **A Java JDK, version 17 or newer.** OpenNMS only needs the Java *runtime*. Building also needs the
  compiler (`javac`). Install it with `sudo dnf install java-17-openjdk-devel` (RHEL/Rocky/Alma) or
  `sudo apt install openjdk-17-jdk-headless` (Debian/Ubuntu). `build.sh` tells you if it is missing.
- **Internet access** during the build.

```bash
git clone <this repository> syslog-insights
cd syslog-insights
./build.sh --install
```

Then open the OpenNMS web UI and choose **Plugins → Syslog Insights**.

### What the build does

The plugin is Java code (it reads the database and serves the report) plus a web page (written with Vue, the
framework the OpenNMS UI uses). OpenNMS cannot load either directly: it loads one packaged file, a **`.kar`**.
**Maven** is the standard Java build tool that turns the source into that file. It follows the recipe in the
`pom.xml` files:

1. Downloads the libraries the code needs (into `~/.m2`).
2. Downloads Node.js into `plugin/ui/node` and builds the web page.
3. Compiles the Java code and runs the tests.
4. Packages everything into `assembly/target/syslog-insights.kar`.

You don't install Maven: `./mvnw` (the *Maven Wrapper*) downloads the right version on first use. `build.sh`
just runs `./mvnw clean install` with sensible memory settings, and with `--install` copies the `.kar` into
`/opt/opennms/deploy`.

## Install and uninstall

```bash
sudo cp assembly/target/syslog-insights.kar /opt/opennms/deploy/     # install or upgrade; no restart
sudo rm /opt/opennms/deploy/syslog-insights.kar                      # uninstall
```

OpenNMS watches the `deploy` folder and loads or unloads the plugin within seconds. To check its state, open
the Karaf shell (`ssh -p 8101 admin@localhost`) and run `feature:list | grep syslog-insights`.

## Settings

The defaults suit most installations. To change them, create `/opt/opennms/etc/org.opennms.plugins.sysloginsights.cfg`;
changes apply within seconds, without a restart:

```properties
# Longest a single report query may run before PostgreSQL stops it (seconds)
statementTimeoutSeconds = 180
# Grouped rows read before stopping; the report is then marked "partial"
maxRows = 500000
# How long a result is reused before the database is queried again (seconds)
cacheTtlSeconds = 300
# false removes the "Everything" time range
allowEverything = true
```

## Impact on the database

The plugin uses OpenNMS' own database connection pool: no extra connections and no credentials to configure.
It is built to stay light even when PostgreSQL runs on the same server as OpenNMS:

- **PostgreSQL does the counting.** One query groups the events and returns one row per distinct
  (message, UEI, node, time slot). It never sends one row per event.
- **Indexed lookups only.** Queries are bounded by time on the indexed `events.eventtime` column. Generic
  syslog UEIs are matched by an exact list so the UEI index stays usable, and each message is fetched from
  `event_parameters` by its primary key.
- **Safety limits.** Read-only transaction, a statement timeout, and a row cap.
- **Caching.** Results are reused for 5 minutes, so refreshing, changing Top N, toggling grouping or exporting
  doesn't query again.
- **One at a time.** Only one report query runs at a time across all users.

On a test system 4,000 syslog events over 24 hours report in about 20–40 ms.

## Trying it on a test system

`tools/send-test-syslog.py` sends realistic Cisco/Linux-style syslog messages to OpenNMS, backdated over the
last 24 hours. Use it only on a test server, with Syslogd enabled (`CORE_SERVICE_SYSLOGD_ENABLED=true`, or
`service-configuration.xml`):

```bash
python3 tools/send-test-syslog.py --count 4000 --port 10514
```
