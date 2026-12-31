# Syslog Insights Ex for OpenNMS

When Syslogd receives a message that no rule in `syslogd-configuration` matches, OpenNMS files it as a generic
event (`uei.opennms.org/syslogd/<facility>/<severity>`). The text is only visible by opening each event. On a busy
system thousands of these pile up, and real problems get lost in the noise.

Syslog Insights Ex adds a **Plugins → Syslog Insights Ex** page to the OpenNMS web UI. It groups those events by what
the message says and counts them, so you can see in a few seconds which messages flood the system, which
devices send them, and when.

![Syslog Insights Ex inside the OpenNMS web UI](docs/images/overview.png)

Each frequent message on the list is a candidate for a `syslogd-configuration` rule (its own UEI, alarm data,
or discard), which is the long-term fix for the noise. **Syslog Insights Ex** builds that rule for you: pick a
message, choose which parts change, test the regular expression on your stored messages, and add the Syslogd rule
and the event definition (with an optional alarm) to the server in two clicks. See
[Creating a definition](#creating-a-definition).

> **Syslog Insights Ex is an experimental fork of Syslog Insights.** It needs **Horizon 36 or Meridian 2026 or
> later**, because those versions keep event definitions in the database and offer the Event Configuration API
> it uses. It installs alongside the original plugin (different name, menu entry, REST path and settings file).

## A tour of the page

*Screenshots are from a Horizon 36 test system with about 4,000 test syslog messages over 24 hours.*

### Summary

The strip at the top summarizes the whole time range (hover over a number for a short explanation):

- **Syslog events:** how many matching events were stored in the range.
- **Distinct messages:** how many different message texts they contain.
- **Patterns:** how many groups remain after grouping similar messages (only shown when grouping is on).
  Here, 1,065 different texts collapse into 31 patterns.
- **Sending nodes:** nodes plus senders OpenNMS couldn't match to a node (shown by IP address or syslog hostname).
- **In top N:** how much of all syslog traffic the rows on screen account for. A high number means a few
  messages make up most of the noise, and a few `syslogd-configuration` rules will clean up most of it.

On the right are the time range covered and how fresh the result is. Results are reused for 5 minutes to spare
the database ("Cached, queried 2 min ago").

### Report options

The toolbar above the list holds the three views on the left (**Top messages**, **Over time**, **By node**,
described below) and the report options on the right. Hover over any of them for a reminder of what it does.

| Option | What it does |
|---|---|
| **Time range** | **1h**, **24h**, **7d**, **30d** (the last hour, 24 hours, 7 or 30 days), or **Custom** (pick a start and end). **Everything** (orange dot) reads every stored event and asks for confirmation first; see [below](#the-everything-time-range). |
| **Top** | How many messages to list: 5, 10, 25, 100 or 250. The summary always covers all messages, not just the ones shown. |
| **Generic events / All syslogd events** | **Generic events** (the default) are the messages no `syslogd-configuration` rule matched: the noise this plugin is for. **All syslogd events** also includes messages a rule already turned into their own event, e.g. OpenNMS' built-in sshd and sudo rules. |
| **Group similar** | On: messages that differ only in an address, interface, number or timestamp are counted as one. Off: only identical text is counted together. See [Grouping](#grouping-similar-messages). |
| **Refresh** (circular arrow) | Queries the database again right away instead of reusing the last result. |

### Export

The **download button** at the top right opens a menu: **Excel** (.xlsx) or **CSV** (.csv). Either downloads
exactly what is on screen. The Excel file has four sheets: *Summary* (the options used and totals), *Top
messages* (including each row's example message, process, facility and severity), *By node*, and *Over time*.
Header rows are frozen and filterable, and counts and dates are real numbers, so you can sort and sum them.
Times are in your browser's time zone.

### Search

**Search** (top right, next to the download button) opens a search page in a new window, so the report stays as
it is (**Back to the report** at the top of the search page turns that window into the report, keeping the
search page's time range and events setting). Paste a complete syslog message or any part of one, such as an interface name, an IP address, a host name
or a few words, and press **Enter** or **Search**. Click one of the examples under the description to try it.

![The search page: matches for "changed state to down", best first](docs/images/search.png)

Results are listed best first, with a label showing how each message matched:

| Match | Meaning |
|---|---|
| **Exact** | The stored message is identical to the search text (case and repeated spaces are ignored). |
| **Contains** | The stored message contains the search text, for example an interface name or IP address. |
| **In text** | The whole stored message appears in the search text, for example a message pasted with its syslog header (`<189>Dec 30 10:01:02 host …`). |
| **Same pattern** | The same message with different values: other IP addresses, interfaces or numbers (the same rules as [Grouping](#grouping-similar-messages)). |
| **All words** | The message contains every word of the search text, in any order. |
| **Some words** | The message contains at least half of the words. |
| **Sender** | The search text is the node label of the sending node, or the IP address of a sender that is not a node. |

Each result shows the full message (search words highlighted), how many events it had, the nodes that sent it
most (linked to their node pages), its severities, when it was last seen, and a **Copy** button. Up to 100
messages are listed; the line above the table gives the total number of matches.

The search covers one time range (**1h**, **24h**, **7d** or **30d**) and either **All syslogd events** or
**Generic events**; the page opens with the report's range and events setting. It searches the same cached
data as the report, so searching right after viewing the report does not query the database again; otherwise
it runs the same single query the report would, with the same limits.

### Top messages

Each row is one message (or pattern), busiest first:

- **Message pattern:** the message with its changing parts replaced by grey placeholder chips (`IF` interface,
  `IP` address, `NUM` number, `MAC`, `TIME`, `HEX`). Below it is a real example (*e.g. …*).
- **Events** and the bar: how many times it arrived. The bar compares rows with each other.
- **Share:** its percentage of all syslog events in the range.
- **Nodes:** how many different devices sent it.
- **Severity:** the syslog severities seen, colored like OpenNMS colors them (Emergency/Critical red,
  Alert orange, Error amber, Warning yellow, Notice/Informational/Debug green).
- **Last seen** and **Trend:** when it last arrived, and a small line showing its volume across the time range.

Click a row to open its details. Everything you need to write a `syslogd-configuration` rule for that message
is there:

- **Example message:** one real message from the row, in full, with a **Copy** button. This is the message text
  after OpenNMS has parsed the syslog line (priority, timestamp, hostname and process name removed). It is the
  same text Syslogd matches `<match type="substr">` and `<match type="regex">` expressions against, so you can
  build the expression straight from it.
- **Syslog fields** of that example: the **process** name (for `<process-match>`; Cisco devices put the mnemonic
  here, e.g. `%LINK-3-UPDOWN`), the **facility** and the **severity**. Click a value to select it for copying.
- **Summary:** event count, distinct messages, first and last seen.
- **Top nodes:** the devices that sent it most (provisioned nodes link to their node page).
- **All facilities** and **All severities:** counts across every event in the row, in case they differ from the example.

![An expanded row: example message with copy button, syslog fields, top nodes](docs/images/row-details.png)

This example is the kind of message the plugin exists to surface: only 25 *Out of memory* events, at
*Emergency* severity, buried among thousands of interface flaps.

### Over time

A heatmap of the listed messages (rows) across the time range (columns). Darker blue means more events (in the light theme). The
color scale is logarithmic, so quieter messages stay visible next to very noisy ones. Hover over a cell for the
exact count and time slot. A dark vertical band, like the one around 4 AM here, is a burst where many messages
spiked together: often a single event (a reboot, a link failure, a config push) worth looking into.

![Over time heatmap with a tooltip](docs/images/over-time.png)

### By node

The same messages against the busiest sending nodes. Use it to tell a message that comes from one misbehaving
device apart from one every device sends (which usually means a configuration or logging-level issue).

![By node heatmap](docs/images/by-node.png)

### Devices behind a Minion

Syslog that devices send to a Minion shows up here like any other syslog, with nothing extra to set up in the
plugin: the Minion passes it to OpenNMS, which stores it in the same database the plugin reads. Syslogd must be
enabled on the OpenNMS server. Messages from all locations are counted together; look for the device's node label
under **By node** or in a row's **Top nodes**.

For Minion messages, OpenNMS finds the node by the **hostname in the syslog header** (or the sender's IP address if
the header has none). To see the node label, the node must be in the Minion's location, and that hostname must be the
node's IP address or a name the Minion can resolve to it. Otherwise the message is still counted, but listed under
the hostname or IP address.

### Grouping similar messages

With grouping **on** (the default), `Interface Gi1/0/1, changed state to down` and
`Interface Gi1/0/2, changed state to down` count as one pattern, `Interface <IF>, changed state to down`. This
is usually what you want: it shows the *kind* of message, which is what a `syslogd-configuration` rule matches.

Turn grouping **off** to count identical text only. That is useful to find the single exact message that
repeats most, e.g. one device's clock error or one interface's link messages:

![Exact-match mode: rows are identical message texts](docs/images/exact-mode.png)

Grouping recognizes IPv4/IPv6 addresses, MAC addresses, Cisco/Juniper/Linux interface names, timestamps, hex
values and standalone numbers. Numbers glued to a word are kept as they are (`fan3`, `core-sw-12`), so
`Faulty fan1 detected` and `Faulty fan2 detected` still show as separate rows.

### The "Everything" time range

**Everything** reads all syslog events stored in the database instead of a time range. On a large system that
can take minutes and load PostgreSQL, so the page asks first and shows how big the events table is and how old
its oldest event is. The query is stopped automatically after 180 seconds (configurable, see
[Settings](#settings)), and administrators can remove the option completely.

![Confirmation before reporting on every stored event](docs/images/everything-warning.png)

### Dark mode

The page follows the OpenNMS theme, including dark mode (the light/dark button in the header). In dark mode the heatmap colors are reversed, so
lighter means more events:

![Syslog Insights Ex in dark mode](docs/images/dark-mode.png)

### Creating a definition

Expand a row and click **Create definition**. The page that opens walks through five steps, either one at a
time, in order, with a progress bar (**Basic**, the default) or all on one page for experienced users
(**Advanced**). For a full,
step-by-step example (a firewall message with four parameters, ending with the triggered event and its alarm),
see the **[definition guide](docs/definition-guide.md)**.

![The definition builder](docs/images/builder.png)

1. **Pick the parts that change.** The message is shown part by part. Addresses, interfaces, numbers and the
   like are already recognized. Click any part and choose **Exact text** (must match as is), **Any value** (may
   differ, not stored) or **Parameter** (stored on the event under the name you give it, ready for the log
   message, alarm key or notifications). A part can also match **anything to the end** of the message. The
   regular expression at the bottom of the step updates as you click. The **×** next to a parameter
   turns it back into exact text, with a one-click choice to allow any value instead, or undo.
2. **Check the regular expression.** The expression is built to be cheap for Syslogd: anchored with `^` and `$`,
   literal text escaped, and each variable part limited to the characters it can contain (for example
   `\d{1,3}(?:\.\d{1,3}){3}` for an IPv4 address) rather than a lazy `.*?`. **Test against stored messages** runs
   it the way Syslogd does on the messages of the current report and shows how many in the row match, whether
   it also catches other messages, how long it takes per message, and the values each parameter would get. A
   runaway expression is stopped after 50 ms. You can also edit the expression by hand, and limit the rule to the
   message's process name (for Cisco devices, the `%FACILITY-SEVERITY-MNEMONIC`).
3. **Event definition.** UEI, label, severity, log message (with `%parm[name]%` for parameters) and description,
   all pre-filled. Switch on **Raise an alarm** to add alarm data: problem, resolution (with the clear key of the
   problem it clears) or problem without resolution, and a reduction key built from the parameters. For a
   resolution, type part of the problem's UEI to search the Event Configuration; picking it copies the problem's
   reduction key into the clear key (a **?** next to the clear key shows a worked example). **Add to Event
   Configuration** saves it in an event source picked from a list of the existing sources (or a new one you name)
   through OpenNMS' own Event Configuration API, so OpenNMS checks the user's permissions and uses the definition
   right away. It **only ever adds**: nothing already in the Event Configuration is changed or deleted. If the UEI
   is already defined, the builder lists the existing definitions first, because OpenNMS uses only the first enabled
   one and a new copy would have no effect. Review, edit or remove
   definitions on OpenNMS' **Event Configuration** page, which the builder opens in a new tab. In the Advanced
   layout the event XML is editable for anything the fields don't cover. Every definition is checked on the server
   first: against the event schema (`eventconf.xsd`) of the running OpenNMS, and for safety (no elements that run
   commands or forward events, such as `<autoaction>` or `<script>`, and no HTML that could run in a browser).
4. **Syslogd rule.** **Install on this server** (OpenNMS admins only) writes the `<ueiMatch>` into
   `etc/syslog/<file>.syslog.xml`, adds the `<import-file>` to `syslogd-configuration.xml` if needed, and reloads
   Syslogd, which confirms in about a second. The plugin only ever changes rule files it created itself (they
   carry a "Managed by Syslog Insights Ex" comment), and only ever adds a rule: existing rules are never changed
   or removed. If Syslogd already has a rule for the same UEI (in any rule file), the plugin lists it and asks
   before adding another; an identical rule is refused. Both files are copied to
   `etc/syslog-insights-ex-backups/<date-time>/` before any change.
5. **Test.** **Send test message** (OpenNMS admins only) proves that the rule and the event definition work: the
   plugin sends one copy of the row's example message to Syslogd on the OpenNMS server, waits for the event
   (usually about a second) and links to it and to its alarm. The message is never typed by the user: it is the
   stored example message, sent only if the installed rule matches it, only to this server's own Syslogd, and at
   most one test every 10 seconds. The test event comes from the OpenNMS server, not from the original device, so
   it has no node; if the definition raises an alarm, clear the test alarm afterwards. If OpenNMS used a
   different definition of the UEI than the one in step 3 (for example an older copy with another severity), the
   result says so and shows which one.

Leaving the builder with unsaved choices (Back to the report, the browser's Back button, another OpenNMS page,
closing or reloading the tab) asks for confirmation first.

Every step can also be copied or downloaded instead, for review or for a server where you don't want the plugin
to make changes. Add the event definition before the Syslogd rule, so new events have a label and severity from
the start. Syslogd uses the first rule that matches, so a rule in a file imported earlier wins.

## Permissions: who can change definitions

Looking is open to everyone; changing the server is for administrators only. Everyone who can see the report can
also open the definition builder, test expressions, and copy or download the results. Saving an event definition,
installing a Syslogd rule or sending a test message needs the OpenNMS **admin role (`ROLE_ADMIN`)**, the same role OpenNMS itself
requires for its configuration screens.

| In Syslog Insights Ex | Required role | Enforced by |
|---|---|---|
| View the report, export, open the builder, test, copy, download | `ROLE_USER` | OpenNMS |
| **Add to Event Configuration** | `ROLE_ADMIN` | OpenNMS (Event Configuration API) |
| **Install on this server** (Syslogd rule and reload) | `ROLE_ADMIN` | the plugin |
| **Send test message** | `ROLE_ADMIN` | the plugin |

How the plugin keeps all this safe (the checks on event definitions, Syslogd rules and test messages, database
access, exports and the audit trail) is described in [Security](docs/security.md).

Installing a rule and sending a test message are recorded in `karaf.log` (who, what, when), in lines marked
`audit` from the `syslog-insights-ex-plugin` bundle (logger name `syslog-insights-ex.audit`).

For reference, this is how OpenNMS itself protects configuration changes (from the web application's security
rules in Horizon 36 and Meridian 2026), and what we measured on a Horizon 36.0.6 server with test users holding
each role:

| OpenNMS role | What it may change |
|---|---|
| `ROLE_ADMIN` | Everything under **Admin** (`/admin/**`): poller, collection, provisioning, users and the other configuration pages. Writes to the Event Configuration (`/api/v2/eventconf`), data collection configuration, MIB compiler and `/rest/config` are **admin only**. A user with both `ROLE_ADMIN` and `ROLE_READONLY` is still treated as an admin. |
| `ROLE_PROVISION` | Requisitions, foreign sources, discovery, SNMP and trap (Trapd) configuration. **Not** event definitions or Syslogd. |
| `ROLE_FILESYSTEM_EDITOR` | The configuration file editor, which reads and writes files under `etc/` directly, including `syslogd-configuration.xml` and `etc/syslog/*.xml`. `ROLE_ADMIN` alone does *not* give this access. Grant it with care: it bypasses every check above. |
| `ROLE_REST` | Write access to the generic REST endpoints for integrations (for example sending events), but **not** event definitions or the configuration pages. |
| `ROLE_FLOW_MANAGER`, `ROLE_DEVICE_CONFIG_BACKUP`, `ROLE_REPORT_DESIGNER` | Only their own feature (flow classification, device config backup, reports). |
| `ROLE_USER`, `ROLE_READONLY`, `ROLE_DASHBOARD`, `ROLE_MOBILE`, `ROLE_DELEGATE` | No configuration changes. |

Measured on Horizon 36.0.6 with one test user per role combination:

| Test user's roles | Open report / test | Add event definition | Install Syslogd rule | Admin pages | File editor |
|---|---|---|---|---|---|
| `ROLE_USER` | yes | refused | refused | refused | refused |
| `ROLE_USER` + `ROLE_REST` | yes | refused | refused | refused | refused |
| `ROLE_USER` + `ROLE_PROVISION` + `ROLE_REST` | yes | refused | refused | refused | refused |
| `ROLE_USER` + `ROLE_FILESYSTEM_EDITOR` | yes | refused | refused | refused | **yes** |
| `ROLE_USER` + `ROLE_ADMIN` | yes | **yes** | **yes** | **yes** | refused |
| `ROLE_USER` + `ROLE_ADMIN` + `ROLE_READONLY` | yes | **yes** | **yes** | **yes** | refused |

Roles are assigned per user under **Admin → Users and Groups → Users**.

## Supported versions

| OpenNMS | Java | Status |
|---|---|---|
| Horizon 36 | 17, 21 | Tested on 36.0.6 with OpenJDK 21, PostgreSQL 16 |
| Horizon 37 | 17, 21 | Expected to work; not yet tested |
| Meridian 2026 | 17, 21 | Expected to work; not yet tested |
| Meridian 2025, Horizon 35 and older | | Not supported: no Event Configuration API (use the original Syslog Insights) |

## Download

The ready-made plugin file is on the repository's **Releases** page: open the latest release and download
`syslog-insights-ex.kar` (and, to check the download, `syslog-insights-ex.kar.sha256`). Each release says which
OpenNMS version it was built and tested on (0.2.3: Horizon 36.0.6); the same file is expected to work on the other
[supported versions](#supported-versions) above, and there is nothing to build. Then follow [Install and uninstall](#install-and-uninstall).

To check the download on the server:

```bash
sha256sum -c syslog-insights-ex.kar.sha256
```

If you'd rather build it yourself, from the source, read on.

## Build

Build on the OpenNMS server itself (or any Linux/macOS machine). You need:

- **A Java JDK, version 17 or newer.** OpenNMS only needs the Java *runtime*. Building also needs the
  compiler (`javac`). Install it with `sudo dnf install java-17-openjdk-devel` (RHEL/Rocky/Alma) or
  `sudo apt install openjdk-17-jdk-headless` (Debian/Ubuntu). `build.sh` tells you if it is missing.
- **Internet access** during the build.

```bash
git clone <this repository> syslog-insights-ex
cd syslog-insights-ex
./build.sh --install
```

Then open the OpenNMS web UI and choose **Plugins → Syslog Insights Ex**.

### What the build does

The plugin is Java code (it reads the database and serves the report) plus a web page (written with Vue, the
framework the OpenNMS UI uses). OpenNMS cannot load either directly: it loads one packaged file, a **`.kar`**.
**Maven** is the standard Java build tool that turns the source into that file. It follows the recipe in the
`pom.xml` files:

1. Downloads the libraries the code needs (into `~/.m2`).
2. Downloads Node.js into `plugin/ui/node` and builds the web page.
3. Compiles the Java code and runs the tests.
4. Packages everything into `assembly/target/syslog-insights-ex.kar`.

You don't install Maven: `./mvnw` (the *Maven Wrapper*) downloads the right version on first use. `build.sh`
just runs `./mvnw clean install` with sensible memory settings, and with `--install` copies the `.kar` into
`/opt/opennms/deploy`.

## Install and uninstall

Use the downloaded `syslog-insights-ex.kar`, or the one you built (`assembly/target/syslog-insights-ex.kar`):

```bash
sudo cp syslog-insights-ex.kar /opt/opennms/deploy/                     # install or upgrade; no restart
sudo rm /opt/opennms/deploy/syslog-insights-ex.kar                      # uninstall
```

OpenNMS watches the `deploy` folder and loads or unloads the plugin within seconds. To check its state, open
the Karaf shell (`ssh -p 8101 admin@localhost`) and run `feature:list | grep syslog-insights-ex`.

## Settings

The defaults suit most installations. To change them, create `/opt/opennms/etc/org.opennms.plugins.sysloginsightsex.cfg`;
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
- **Process names on demand.** The process, facility and severity shown in a row's details are fetched afterwards,
  only for the rows on screen (one key lookup each, at most 250), and cached with the result.
- **Caching.** Results are reused for 5 minutes, so refreshing, changing Top N, toggling grouping or exporting
  doesn't query again.
- **One at a time.** Only one report query runs at a time across all users.


## Performance: what to expect

We load-tested the plugin on a deliberately small server (2 CPUs, 3.4 GB RAM, OpenNMS and PostgreSQL on the
same machine) with syslog arriving at rates from 500 per minute up to 200 per second. The full results are in
**[docs/performance.md](docs/performance.md)**. In short:

- **The plugin is idle unless someone has its page open.** It is not involved in receiving or storing syslog,
  and it only ever reads the database.
- **Reports are quick.** A fresh report over 248,000 syslog events took 2.5 seconds; reopening it, changing
  the view or exporting within 5 minutes took 0.01–0.03 seconds. Over 1.13 million events, about 12 seconds.
- **The cost is small.** That 248,000-event report used about 1.5 CPU-seconds in PostgreSQL and 1.4 in OpenNMS,
  with no measurable extra memory.
- **OpenNMS kept up at every rate tested.** At 200 messages per second (17 million a day) the server was still
  more than 80% idle, and no messages were lost.

## Trying it on a test system

`tools/send-test-syslog.py` sends realistic Cisco/Linux-style syslog messages to OpenNMS, backdated over the
last 24 hours. Use it only on a test server, with Syslogd enabled (`CORE_SERVICE_SYSLOGD_ENABLED=true`, or
`service-configuration.xml`):

```bash
python3 tools/send-test-syslog.py --count 4000 --port 10514
```

`tools/take-screenshots.py` regenerates the images in `docs/images` with a headless browser (see the comments at
the top of the script).
