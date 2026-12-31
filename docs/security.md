# Security in Syslog Insights Ex

This page explains what Syslog Insights Ex can and cannot do on an OpenNMS server, who may do it, and the checks
that keep it safe. It is written for OpenNMS administrators and for anyone reviewing the plugin before it is
installed.

## In short

- **Looking is open, changing is for administrators.** Everyone who can see the report can use the definition
  builder to try and test things. Adding an event definition, installing a Syslogd rule and sending a test message
  need the OpenNMS administrator role (`ROLE_ADMIN`).
- **It only ever adds.** Nothing already in the Event Configuration or in the Syslogd rules is changed or deleted.
  Changed files are backed up first.
- **Everything that reaches the server is checked on the server.** The checks in the web page are for convenience;
  the server repeats them and decides.
- **Device text is never trusted.** Syslog messages come from devices and may contain anything. They are always
  shown as plain text, escaped in exports, and never run.
- **Reading is read-only and limited.** Database queries run in read-only transactions with a time limit, one at a
  time.
- **Admin actions are recorded** in `karaf.log`.

## Who can do what

| Action | Required role | Enforced by |
|---|---|---|
| View the report, search, export, open the builder, test a regular expression, preview a test message, copy, download | `ROLE_USER` | OpenNMS |
| **Add to Event Configuration** (step 3) | `ROLE_ADMIN` | OpenNMS (its Event Configuration API) |
| **Install on this server** (step 4, Syslogd rule and reload) | `ROLE_ADMIN` | the plugin, on the server |
| **Send test message** (step 5) | `ROLE_ADMIN` | the plugin, on the server |

Buttons a user may not use are greyed out in the page, but that is only a courtesy: the role is checked again on
the server for every request. In addition, OpenNMS itself refuses REST requests that change something (`POST`)
from users without the administrator role before they reach the plugin. Event definitions are added by the browser
directly through OpenNMS' own Event Configuration API, so OpenNMS applies its own permission rules to them.

## What the plugin can change on the server

| Action | What changes | What never changes |
|---|---|---|
| **Add to Event Configuration** | One more event definition in the chosen event source (and that source, if it is new), in the OpenNMS database. | Existing definitions and sources: the plugin uses no update or delete calls. |
| **Install on this server** | One more rule at the end of `etc/syslog/<file>.syslog.xml` (the file is created the first time), one `<import-file>` line in `etc/syslogd-configuration.xml` (only the first time), and a Syslogd reload. | Existing rules, and any rule file the plugin did not create. |
| **Send test message** | One event, and a new or updated alarm if the definition has alarm data, exactly as one real message would cause. | No configuration at all. |

Viewing the report, searching, exporting and testing expressions change nothing.

## Reading the database

- The report and search read OpenNMS' `events` and `event_parameters` tables through the database connection that
  OpenNMS itself provides to plugins. There is no separate database account or password.
- Every query runs in a **read-only transaction** with a **statement time limit** (`statementTimeoutSeconds`,
  default 180 seconds), uses prepared statements (no user text is ever pasted into SQL), and streams its rows.
- **Only one report query runs at a time** on the whole server; a second request is answered "busy, try again" instead
  of starting another query. Results are cached (`cacheTtlSeconds`, default 5 minutes), and the number of rows read is capped
  (`maxRows`, default 500,000). Search and the regular expression test work on the cached result and do not query
  the database again.
- Reading every stored event (the **Everything** time range) asks for confirmation first and can be switched off
  completely (`allowEverything = false`).

See [Impact on the database](../README.md#impact-on-the-database) for measurements.

## Event definitions (step 3)

Before an event definition is added, the server checks it (`EventXmlChecker`). Nothing is added if any check fails.

1. **Safe parsing.** DOCTYPE declarations are refused, external entities are never loaded, and the XML is limited to
   64 KB. This blocks XML attacks such as reading server files through entities or "billion laughs" expansion.
2. **The OpenNMS schema.** The definition is validated against the `eventconf.xsd` of the running OpenNMS, so it is
   something OpenNMS itself accepts.
3. **Required content.** Exactly one UEI, event label, description, log message and severity; a known severity;
   alarm types 1 to 3 only; and the UEI must be the one the Syslogd rule in step 4 uses.
4. **No elements that make OpenNMS act.** `<autoaction>`, `<operaction>`, `<script>`, `<tticket>` and `<forward>`
   run commands, open trouble tickets or send the event elsewhere. They are refused; an administrator who needs them
   can add them in OpenNMS' own Event Configuration page.
5. **No active HTML.** Event descriptions are shown as HTML in the OpenNMS web UI, so text that could run in a
   browser is refused anywhere in the definition: `<script>`, `<iframe>`, `<object>`, `<embed>`, `<svg>`, `<form>`,
   `<style>`, `<meta>` and similar elements, event handlers such as `onclick=`, and `javascript:`, `vbscript:` and
   `data:text/html` links, also when hidden behind character references or control characters.

This applies to the XML that users can edit in the Advanced layout as well. The editable XML replaces the fields,
but it goes through exactly the same checks.

## Syslogd rules (step 4)

The rule installer (`SyslogRuleInstaller`) works only with files on the OpenNMS server and follows these rules:

- **Only its own files.** It only writes rule files it created; they carry a "Managed by Syslog Insights Ex"
  comment. Rule files that ship with OpenNMS or were written by hand are never touched.
- **Strict names and values.** File names may only contain letters, digits, `-` and `_` (so no paths such as
  `../`), UEIs must start with `uei.opennms.org/`, parameter names must be simple names that are not reserved by
  Syslogd or OpenNMS, and the number of parameter names must equal the number of groups in the regular expression.
  Everything written into the XML is escaped.
- **Append only, with consent.** Before writing, it reads every rule Syslogd loads, in the order Syslogd checks them.
  If a rule for the same UEI already exists anywhere, nothing is written until the user has seen that rule and
  confirmed; an identical rule is refused.
- **Safe writes.** Both files are copied to `etc/syslog-insights-ex-backups/<date-time>/` first. The result must be
  well-formed XML, and each file is replaced in one step (written to a temporary file, then moved into place), so
  Syslogd never reads a half-written file.

## Test messages (step 5)

**Send test message** sends one syslog message to the OpenNMS server's own Syslogd (`SyslogTestSender`), so users
can see their rule and event definition work. Because this sends data into OpenNMS, it is the most restricted
feature of the plugin:

| Check | Why |
|---|---|
| **Administrators only**, checked on the server. | It creates a real event, and possibly an alarm. |
| **The message cannot be chosen.** The server rebuilds it from a message OpenNMS already received and stored (the report row's example event), with its original facility, severity and process. The request only says which UEI and which stored event; it contains no message text. | Nobody can use it to inject arbitrary text or forged events. |
| **Only if the installed rule matches.** A rule for the UEI must be installed, and it must match the message, checked the same way Syslogd checks (the expression and the process are searched in the message, with a time limit). Rules that only apply to certain senders are refused, because a test from the server cannot match them. | Only the rule the user just built can be exercised. |
| **Printable plain text only**, at most 1,500 characters; the process name is limited to simple characters. | A message cannot carry line breaks or control characters that would smuggle in a second message. |
| **It never leaves the server.** It is sent to the loopback address, or to the address Syslogd is configured to listen on if, and only if, that is one of the server's own addresses, on Syslogd's configured port. Only IP addresses are used, never host names. | It cannot be used to send traffic to other machines, and it causes no DNS lookups. |
| **One test at a time, at most one every 10 seconds**, on the whole server. | It cannot be used to flood Syslogd or the event system. |
| **A random tag** (`sx-test-` and 8 hexadecimal characters) replaces the device name in the message header. | The result is found by that tag, and test events are easy to recognize. |
| **Logged** with the user name, UEI, stored event and tag. | Every test can be traced. |

Cost: one UDP datagram, then at most about 26 small database lookups over 10 seconds. The lookups only look at
events newer than the newest one before the test (a primary-key range), so they stay cheap however large the events
table is.

What a test does not do: it does not change any configuration, it does not come from the original device (the test
event has no node), and it is not hidden. If the definition raises an alarm, the test raises or updates a real alarm,
which should be cleared afterwards.

Anyone who can see the report may **preview** the test message (a read-only request); this shows a message they could
already see in the report.

## What the browser shows

- **Messages are always plain text.** The web page never inserts message text as HTML (no `v-html` or `innerHTML`),
  so a syslog message containing HTML or script is displayed, not run.
- **Exports are safe to open.** In CSV files, text that starts with `=`, `+`, `-`, `@`, a tab or a carriage return is
  prefixed with a quote mark, so a message such as `=HYPERLINK(...)` does not become a live formula in a spreadsheet.
  In Excel files all text is stored as text cells, never as formulas.
- **JSON responses escape `<`**, so message text can never close a `<script>` element.
- **Duplicates are pointed out, not fixed.** If a UEI is already defined, step 3 lists the existing definitions before
  adding, and step 5 says when OpenNMS used a different one. The plugin never edits or removes them itself.
- **Leaving with unsaved changes asks first**, so a stray click does not lose work. (This is a usability feature,
  listed here because nothing is ever saved without a deliberate click.)

## Audit trail

Installing a Syslogd rule and sending a test message are written to `karaf.log` in lines marked `audit` from the
`syslog-insights-ex-plugin` bundle (logger name `syslog-insights-ex.audit`), with the user name and what was done.
The logger name is deliberately outside `org.opennms`, which OpenNMS' default logging configuration only records at
warning level. Additions to the Event Configuration are recorded by OpenNMS itself.

## Packaging

- The plugin is one self-contained file (`.kar`) and runs inside OpenNMS' own Karaf container. It listens on no
  network ports and adds no services outside OpenNMS (a test message uses a short-lived outgoing socket on the server
  itself); its REST endpoints live under `/opennms/rest/syslog-insights-ex` and are
  protected by OpenNMS' login like every other REST endpoint.
- It bundles **no third-party libraries**: JSON, CSV and Excel files are written by the plugin's own small code, so
  there are no library vulnerabilities to track and nothing that conflicts with OpenNMS' own libraries.
- Each release lists the SHA-256 checksum of the `.kar` file, so the download can be checked before installing.

## What is out of scope

- **Administrators are trusted.** The checks protect against mistakes and against users without the administrator
  role. An OpenNMS administrator can already change any configuration through OpenNMS itself; the plugin does not try
  to restrict them further than OpenNMS does. For example, an administrator can install a regular expression that is
  slow for Syslogd; the builder warns about slow expressions in step 2, but does not forbid them.
- **Network security of OpenNMS itself** (HTTPS, firewalls, Syslogd exposure, user management) is configured in
  OpenNMS and the operating system, not in this plugin.

## Reporting a security problem

If you find a security problem, please report it privately to the repository owner rather than in a public issue.
