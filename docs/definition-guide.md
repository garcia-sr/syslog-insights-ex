# Creating syslog definitions with Syslog Insights Ex

This guide shows how to turn a noisy, generic syslog message into a proper OpenNMS event, with its own name,
severity, useful details pulled out of the text and, if you want, an alarm. Everything happens on one page; you
don't have to write XML or regular expressions yourself.

- [The idea in one minute](#the-idea-in-one-minute)
- [Who can do what](#who-can-do-what)
- [Walkthrough: a firewall "access list denied" message](#walkthrough-a-firewall-access-list-denied-message)
- [Every control on the page](#every-control-on-the-page)
- [How the regular expression is built](#how-the-regular-expression-is-built)
- [What changes on the server, and how to undo it](#what-changes-on-the-server-and-how-to-undo-it)
- [Questions and problems](#questions-and-problems)

## The idea in one minute

When OpenNMS receives a syslog message, **Syslogd** looks through its list of rules. If no rule matches, the
message becomes a *generic* event such as `uei.opennms.org/syslogd/local0/Notice`, with the text tucked inside.
You can't easily alarm on it, filter it or tell one kind of message from another.

To fix that you need two things, and the builder makes both:

| Piece | What it is | What it does |
|---|---|---|
| **Syslogd rule** | A `<ueiMatch>` in a file under `etc/syslog/` | Recognizes the message with a *regular expression* (a text pattern), gives it its own event name (the **UEI**), and copies the interesting values (IP addresses, port numbers…) out of the text into named **parameters**. |
| **Event definition** | An entry in OpenNMS' Event Configuration | Tells OpenNMS how to show that event: label, severity, log message, description, and optional **alarm data** that turns it into an alarm. |

Think of it as a form letter: the rule says "letters that look like *this* are invoices, and the amount is in
*this* spot"; the event definition says "show invoices in red with the amount in the subject line".

## Who can do what

Everyone who can open the report can use the builder to look, try and test. Changing the server needs the
OpenNMS administrator role, exactly like every other configuration screen in OpenNMS:

| Action in the builder | Needs |
|---|---|
| Open the builder, pick parts, see the regex and XML, **Test against stored messages**, **Copy**, **Download** | Any user who can see the report (`ROLE_USER`) |
| **Add to Event Configuration** | `ROLE_ADMIN` (enforced by OpenNMS itself) |
| **Install on this server** (Syslogd rule) | `ROLE_ADMIN` (enforced by the plugin) |
| **Send test message** (step 5) | `ROLE_ADMIN` (enforced by the plugin) |

Users without the admin role see those buttons greyed out, and can download the files and hand them to an
administrator instead. The [README](../README.md#permissions-who-can-change-definitions) has the full list of
OpenNMS roles and what each one may change.

## Walkthrough: a firewall "access list denied" message

This example uses a Cisco access-list (ACL) log message, because it has a bit of everything: values worth keeping,
values that change but don't matter, and fixed words.

### Step 0: find the message and open the builder

In the report, a row shows thousands of messages like this, from three firewalls:

```
list 101 denied tcp 10.102.30.147(9337) -> 172.130.99.69(3389), 1 packet
```

Read it as: *access list **101** **denied** a **tcp** connection from **10.102.30.147** port **9337** to
**172.130.99.69** port **3389**; **1 packet** was dropped.*

Expand the row and click **Create definition**.

![The row expanded, with the Create definition button](images/guide/0-row.png)

The builder opens in the **Basic** layout: one step at a time, in order, with a progress bar at the top that
highlights the step you are on. **Next** at the bottom moves on; **Back**, or clicking an earlier step in the bar,
goes back without losing anything you entered. Steps you haven't reached yet can't be opened, so no step is
skipped by accident. A step gets a check mark once you have worked through it and moved on with **Next**.
Step 3 is the exception: it gets a check mark only if you actually added the event definition. Moving on to
step 4 without adding it (or after changing it since you added it) asks first, because you may just be looking
around, and then shows step 3 with an orange **!** instead of a check mark.

![The progress bar of the Basic layout](images/guide/stepper.png)

For experienced users, **Advanced** (top right) shows all four steps on one page as separate cards, to fill in in
any order. The page remembers your choice in this browser. The screenshots below show single steps, so they
look the same in both layouts.

Note the **Process** field: `%SEC-6-IPACCESSLOGP`. Cisco puts its message type there (facility SEC, severity 6,
mnemonic IPACCESSLOGP), and the builder uses it twice: to suggest the event name and to make the rule look only
at this type of message.

### Step 1: decide which parts change and which you want to keep

The builder shows the message piece by piece and has already guessed which parts are variable (the boxes):

![The builder's first guess: six numbers and addresses captured](images/guide/1-suggested.png)

Its guess captures all six numbers and addresses. That works, but we can do better by asking for each part:
*will this be different next time, and do I want it on the event?*

| Part | Changes? | Want it on the event? | Choose | Why |
|---|---|---|---|---|
| `list` | no | – | **Exact text** | Always the same word. |
| `101` | yes (other ACLs: 110, 120…) | yes, to know which rule fired | **Parameter** `aclNumber` | Useful in the log message and to group alarms per ACL. |
| `denied` | no | – | **Exact text** | This is the whole point: we want *denied*, not *permitted*. Keeping it exact means "permitted" messages will **not** get this event. |
| `tcp` | yes (udp, icmp…) | not really | **Any value** | We want to catch every protocol, but don't need it as a parameter. |
| `10.102.30.147` | yes | yes | **Parameter** `sourceIp` | Who tried to connect. |
| `9337` | yes, random every time | no | **Any value** | The source port is picked at random by the sender; storing it adds nothing and would make every alarm unique. |
| `172.130.99.69` | yes | yes | **Parameter** `destinationIp` | What they tried to reach. |
| `3389` | yes | yes | **Parameter** `destinationPort` | Which service (3389 is Remote Desktop, 22 is SSH…). |
| `1 packet` | yes: also "14 packets" | no | **Any value**, matches **Anything to the end** | Cisco writes "1 packet" but "14 packets" (plural). Matching *anything to the end* handles both and anything Cisco adds later. |

To make a change, click the part, then pick **Exact text**, **Any value** or **Parameter** under the message.
For a parameter, type its name. After the changes it looks like this:

![After the changes: four parameters, two "any value" parts, the end matched as one piece](images/guide/2-parts.png)

The small numbers 1 to 4 on the boxes are the parameter numbers. Under the message is a panel with the choices
for the selected part, and below it the table of parameters with the value each one has in this example
message. At the bottom of the step, the **Regular expression** box shows the pattern built so far, with each
piece shaded like the part it comes from and the selected part outlined in both places, so every click shows its
effect (more about reading it in step 2).

To remove a parameter, click the **×** at the end of its row. The part goes back to **exact text**, so it looks
like the rest of the message again in both the message and the regular expression. A yellow notice explains
what that means: the rule now only matches messages with exactly that value. Choose **Allow any value** if the
value changes from message to message (usually the right choice for numbers and addresses), or **Undo** to keep
the parameter after all.

![A parameter removed with the ×: the part is plain text again, with the notice and its two buttons](images/guide/2b-removed.png)

The greyed-out "packet" is covered by *anything to the end*.

#### Choosing parameter names

Parameter names are for people: they show up when you write the log message (`%parm[destinationPort]%`), the
alarm's reduction key, notification text and the event details. Pick names that say what the value is and that
you and your team will recognize months from now: `destinationPort` rather than `value2`, `f5PoolName` rather
than `name`.

- **Rules:** start with a letter, then only letters, digits, `_` or `-`, at most 64 characters
  (`destinationPort`, not `destination port` or `destination.port`). Each name may appear only once in a
  definition. Upper and lower case count as different letters in OpenNMS (`%parm[sourceIp]%` does not find
  `SourceIP`), so copy names exactly when you use them in log messages and notifications.
- **Why no dots:** if events are forwarded to Elasticsearch, OpenNMS turns each parameter into a field named
  `p_` plus the name, with dots changed to underscores, so `source.ip` and `source_ip` would end up as the same
  field. Spaces, `%`, `[` and `]` would break the `%parm[name]%` placeholders.
- **Names that are taken:**
  - Names Syslogd puts on every event itself: `process`, `severity`, `hostname`, `timestamp`, `syslogmessage`,
    `service`, `messageid`, `group1`, `group2` (and every other `group` + number) and a few more. A parameter
    with one of these names would appear twice on the event.
  - `all`, `names-all` and `values-all`: OpenNMS reads `%parm[all]%` and the other two as "list every
    parameter", so a parameter with one of these names could never be inserted on its own.

  The builder warns you about all of these, and the server refuses the rule.
- **How long?** 64 characters is the builder's own limit; nothing in OpenNMS needs it shorter. The
  19-character limit you may know from performance graphs (RRD data source names) does not apply: event
  parameters are never stored in graph files. Shorter names are simply easier to read in log messages.
- **Reusing a name in a different definition is safe.** Parameters are stored with each single event, not in a
  shared table. Syslogd tries its rules in order and stops at the first one that matches, so an event only ever
  carries the parameters of that one rule. If two definitions both have a parameter called `f5Tunable`, each
  event gets the value from its own message, and each event definition only reads its own events. The
  reduction keys the builder suggests start with `%uei%`, so alarms from different definitions never merge
  either.
- **Reuse a name only when it means the same thing.** Using `sourceIp` for the source address in every
  firewall definition makes them easier to read side by side. Using one name for different things in different
  definitions (say `value` for a port in one and a user name in another) causes no error, but it confuses the
  people reading alarms and writing notifications.

### Step 2: check the regular expression and test it

The builder writes the regular expression for you:

```
^list (\d+) denied [A-Za-z]+ (\d{1,3}(?:\.\d{1,3}){3})\(\d+\) -> (\d{1,3}(?:\.\d{1,3}){3})\((\d+)\), .*$
```

It looks scary, but it is just the message with each box replaced by a small pattern. Read it left to right:

| Piece of the regex | Means | From |
|---|---|---|
| `^` | the message starts here | (always added) |
| `list ` | the exact word "list" and a space | Exact text |
| `(\d+)` | one or more digits, **kept as parameter 1** | `101` → `aclNumber` |
| ` denied ` | the exact word "denied" | Exact text |
| `[A-Za-z]+` | one or more letters, not kept | `tcp` → Any value |
| `(\d{1,3}(?:\.\d{1,3}){3})` | an IPv4 address (four groups of 1–3 digits with dots), **kept as parameter 2** | `sourceIp` |
| `\(\d+\)` | digits in brackets, not kept (the `\(` means a real bracket) | `(9337)` → Any value |
| ` -> ` | the exact arrow | Exact text |
| `(\d{1,3}(?:\.\d{1,3}){3})` | an IPv4 address, **parameter 3** | `destinationIp` |
| `\((\d+)\)` | digits in brackets, **parameter 4** | `destinationPort` |
| `, .*` | a comma, a space, then anything | Anything to the end |
| `$` | the message ends here | (always added) |

Round brackets `( … )` are what make a parameter: the first pair is parameter 1, the second is parameter 2, and
so on. `(?: … )` is a bracket that groups without keeping anything.

**Only messages from process `%SEC-6-IPACCESSLOGP`** is ticked, so the rule is skipped for every other kind of
message (it adds a `process-match`). That keeps Syslogd fast and avoids surprises.

Now click **Test against stored messages**:

![Test results: every message in the row matches, plus the plural "packets" variants; fast](images/guide/3-regex.png)

How to read the results:

- **This row: 425 of 425 match.** Every message the row stands for is recognized. If some didn't match, they'd be
  listed under *Messages in this row that do not match*, so you can see what's different and loosen that part.
- **Other messages: also matches 12 others.** These are `list 110 denied udp … 14 packets`: different ACL,
  protocol and packet count, which is exactly what we wanted to catch. Always read this list: if something you
  *don't* want shows up, make a part stricter (for example switch it back to Exact text). The `permitted`
  messages are not in the list, because `denied` is exact text.
- **Speed: 0.9 µs per message.** Syslogd has to check every incoming message against every rule, so this
  matters on a busy system. Anything under 1 ms is fine; this is a thousand times faster than that.
- **Matching messages** shows what each parameter would contain. A quick way to spot a wrong boundary (for
  example a parameter that swallowed a comma).

### Step 3: the event definition

The builder fills in a draft of everything. The **event label** draft is the fixed words of the message with
each changing part shown as a `{placeholder}` (the parameter's name, or `{any}`). Until you replace them, the
label field is red, a red note lists what is left, and **Add to Event Configuration** stays disabled:

![The event label still has placeholders: red field and a note listing them](images/guide/4a-label-todo.png)

Why: a label is a fixed title, the same for every event of this kind, so it can't show values such as an IP
address. Describe what happened instead (*Access list denied a connection*) and keep the values for the log
message, where `%parm[name]%` fills them in. When no placeholders are left, the red goes away:

![Event definition with an alarm](images/guide/4-event.png)

| Field | Value used | Why |
|---|---|---|
| **UEI** | `uei.opennms.org/syslog/custom/sec/IPACCESSLOGP` | The unique name of the event. Suggested from the Cisco mnemonic; any name under `uei.opennms.org/` works, as long as it's unique. |
| **Event label** | `Access list denied a connection` | The short title in event lists and on the Event Configuration page. |
| **Severity** | `Warning` | Suggested from the syslog severity (Notice → Normal), raised because a denied connection deserves attention. |
| **Log message** | `ACL %parm[aclNumber]% denied %parm[sourceIp]% to %parm[destinationIp]% port %parm[destinationPort]%` | The one-line text people read. `%parm[name]%` is replaced by the parameter, so an event reads *ACL 110 denied 10.104.7.21 to 172.16.3.9 port 161*. |
| **Description** | the default | Longer text on the event details page; the default shows the device and the full original message. |
| **Raise an alarm** | on, **Problem** | Creates an alarm others can see, acknowledge and get notified about. |
| **Reduction key** | `%uei%:%dpname%:%nodeid%:%parm[aclNumber]%:%parm[destinationIp]%:%parm[destinationPort]%` | Decides which events share one alarm. With this key, repeated attacks on the *same* firewall, ACL, target and port all count up on one alarm, while a different target or port gets its own alarm. The source IP is left out on purpose: an attacker who changes source address would otherwise create a flood of alarms. |
| **Auto-clean** | off | When on, the alarm keeps only its most recent event. |

**If your event is a resolution** (say, an "interface up" message that should clear an "interface down"
alarm), choose **Resolution** as the alarm type and start typing the problem's UEI. The builder searches the
Event Configuration as you type and suggests definitions that raise a problem alarm. Pick one and its reduction
key is copied into the **Clear key**, with `%uei%` written out as the problem's UEI, which is exactly what a
clear key needs. The **?** next to the clear key shows a worked example. The builder also checks the
parameters: in the screenshot below, the problem's key uses `%parm[ifName]%`, but this firewall message has no
parameter called `ifName`, so the orange note warns that this resolution could never clear that alarm.

![A resolution: the problem UEI found in the Event Configuration, its reduction key copied into the clear key, the example opened with the ?, and a warning about a missing parameter](images/guide/5b-resolution.png)

Pick the **Event source**: the list shows the sources already in OpenNMS, your own first, then the ones that ship
with OpenNMS. **SyslogInsightsEx** is chosen if it exists; choose **New source…** and type a name to start a new
one. Keeping your definitions in a source of your own makes them easy to find and keeps them apart from OpenNMS'
own events. (The list is one small query when the builder opens.)

Click **Add to Event Configuration**. In the Basic layout a short confirmation appears first:

![Add Event Definition: the confirmation, with a link to check the Event Configuration first](images/guide/5a-add-dialog.png)

It says plainly what will happen. **The builder only ever adds.** It never changes or deletes anything already in
the Event Configuration: if the UEI is already defined, in this source or another, you get one more copy. OpenNMS
allows that, but it uses only the first enabled copy (within one event source, the oldest), so the new copy has no
effect while the old one is there. The builder therefore looks the UEI up as soon as you enter it, and lists any
existing definitions above the button:

![This UEI is already defined: the existing definitions, and which one OpenNMS uses](images/guide/5e-existing-definition.png)

To change the label, severity or alarm settings of a UEI that is already defined, edit the existing definition in
the Event Configuration (each **Open ↗** link opens its source), or disable it first and then add yours. **Check in Event Configuration** opens that source in a new tab so you can look first; the builder
stays as it is. In the Advanced layout the same information is a small note under the button instead.

After the add, OpenNMS uses the definition immediately. The **Open Event Configuration in a new tab** link shows
it in its source. If the UEI now exists more than once, the message says how many copies there are and where.
Right after an add, the button stays disabled until you change something, so a second click can't add a copy by
accident. Editing or deleting definitions is always done on the Event Configuration page.

![Saved](images/guide/5-event-saved.png)

#### Editing the event XML (Advanced)

In the Advanced layout, **Event XML** is an editable box, for anything the fields don't offer (for example an
`<operinstruct>` with instructions for the operator). As soon as you type in it, the XML decides: the other fields
are hidden, and a note at the top of the step offers **Discard XML changes** to go back. The UEI
field stays, because the Syslogd rule in step 4 uses it, and the `<uei>` in the XML must match it. The Basic layout
shows the XML read-only and has no **Copy** button (**Download** is still there).

Every definition is checked on the server before it can be added, whether it came from the fields or from your
own edits; **Add to Event Configuration** and **Download** stay disabled until the check passes, and the problems
are listed in red under the XML:

![Edited XML refused: autoaction is not allowed](images/guide/5d-xml-refused.png)

The check:

- validates the XML against the event schema of the OpenNMS it runs on (`share/xsds/eventconf.xsd`), so unknown
  elements, misspelled attributes and broken XML are caught before OpenNMS sees them;
- requires exactly one `<uei>`, `<event-label>`, `<descr>`, `<logmsg>` and `<severity>`, a real severity name, and
  alarm types 1 to 3 (the schema alone allows more);
- refuses `<autoaction>`, `<operaction>`, `<script>`, `<tticket>` and `<forward>`, because they make OpenNMS run a
  command or script or send the event elsewhere. If you really need one, add it on the Event Configuration page,
  where it is a deliberate admin change;
- refuses HTML that could run in a browser anywhere in the definition (`<script>`, `<iframe>`, `onerror=` and
  other event handlers, `javascript:` links, also when hidden behind character codes), because descriptions are
  shown as HTML in the web UI. Ordinary formatting such as `<p>`, `<b>` and links to web pages is fine;
- refuses DOCTYPE declarations and entities (no reading files from the server through the XML), and anything over
  64 KB.

The check changes nothing; it only answers yes or no with the reasons. It is a safety net for this page, not a
lock: admins can still change anything on OpenNMS' own Event Configuration page, as before.

In the Basic layout, clicking **Next** without having added the event definition shows a question first:

![Event Definition Not Added](images/guide/5c-skip-event.png)

**Back to event definition** (the default) keeps you on step 3. **Continue to Syslogd rule** goes on to step 4, for example
when you only want to look at the rule, or install it later. If the rule is installed without its event
definition, matching messages arrive as events OpenNMS doesn't know (no label, no severity of your choice, no
alarm). If you added the definition and then changed it, the question says that the changes aren't saved.
The Advanced layout shows all steps at once and doesn't ask.

### Step 4: install the Syslogd rule

![The Syslogd rule, installed](images/guide/6-rule.png)

The box shows the rule exactly as it will be written. Each `<parameter-assignment>` connects a bracket number in
the regex to a parameter name: group 1 → `aclNumber`, group 2 → `sourceIp`, and so on.

Leave **Rule file** as `SyslogInsightsEx` (or choose a name per vendor, such as `CiscoFirewall`) and click
**Install on this server**. The plugin writes the rule, adds the file to Syslogd's configuration if it isn't
there yet, keeps a backup of what it changed, and reloads Syslogd. *Syslogd reloaded its configuration* means
it's live, usually within a second.

The plugin only ever **adds** a rule; it never changes or removes one that is already there. If Syslogd already
has a rule for the same UEI, in this file or any other, it stops and shows that rule first:

![Syslogd already has a rule for this UEI](images/guide/6a-existing-rule.png)

The list shows where each rule is (file and position), its expression, process and parameters. **Cancel** (the
default) changes nothing. **Add rule** adds yours as well, after the existing ones in the same file. Two rules for
one UEI is unusual but allowed, for example to recognize two formats of the same message. Remember that Syslogd
uses the first rule that matches: if a message matches both, the rule listed first keeps winning. A rule that is
exactly the same as one already installed (same expression, process and parameters) is refused, since it would
change nothing.

### Step 5: send a test message

![A test message sent and its event received](images/guide/7a-test.png)

Step 5 shows the message the test will send: the row's example message, with its original facility, severity
(the `<133>` at the start) and process, and a host name tag such as `sx-test-29975179` instead of the device name.
The line under the heading confirms which installed rule it matches. Click **Send test message**. The plugin
sends that one message to Syslogd on the OpenNMS server and watches for the event, usually for about a second:

- **Test event received**: the event, with the new UEI, the severity and the log message from your definition, and
  the alarm it raised or updated, each linked. This is exactly what a real message from the device will do.
- **OpenNMS used a different event definition**: shown under the result when the test event's severity differs
  from the definition you added in step 3, or when the UEI is defined more than once. It lists the definitions and marks the one OpenNMS used.
  Disable or delete the ones you don't want in the Event Configuration, then send another test:

  ![OpenNMS used a different event definition: the older definition with severity Normal was used](images/guide/7b-test-other-definition.png)
- **Test event received with a different UEI**: another rule that Syslogd checks first also matches the message, or
  Syslogd has not loaded the rule yet.
- **No test event received within 10 seconds**: Syslogd may not be running on the OpenNMS server itself (it can be
  disabled, or syslog may only be received by Minions), or event processing is delayed.

A few things to know:

- The test event comes from the OpenNMS server, not from the firewall, so it is not attached to a node. Everything
  else (UEI, parameters, log message, severity, alarm) is the same as for a real message.
- If the definition raises an alarm, the test raises (or adds to) a real alarm. Clear it in the alarm list when you
  are done.
- For safety, the message cannot be edited: it is always the stored example, it is only sent if the installed rule
  matches it, it never leaves the OpenNMS server, and only one test can be sent every 10 seconds. All the checks are
  listed in [Security](security.md#test-messages-step-5).

### The result

The next matching message arrives as its own event:

| | Before | After |
|---|---|---|
| UEI | `uei.opennms.org/syslogd/local0/Notice` | `uei.opennms.org/syslog/custom/sec/IPACCESSLOGP` |
| Log message | *(generic text)* | ACL 110 denied 10.104.7.21 to 172.16.3.9 port 161 |
| Severity | Normal | Warning |
| Parameters | only the raw message | `aclNumber`=110, `sourceIp`=10.104.7.21, `destinationIp`=172.16.3.9, `destinationPort`=161 (plus what Syslogd always adds) |
| Alarm | – | one alarm per firewall + ACL + target + port, counting repeats |

A `permitted` message still arrives as a generic event, because the rule requires the word `denied`.

Here is what that looks like in OpenNMS after the firewall **edge-fw1** (a node in OpenNMS with the address
10.250.0.1) logged four "denied" messages from different attackers, all aimed at 172.16.3.9 port 161. Because
the sender is a known node, OpenNMS ties every event and the alarm to it: the node name, interface and location
fill in, and `%nodelabel%` and `%interface%` in the description are replaced with real values.

**The events** (*Events* page, filtered on the new UEI). Each message is now a Warning event with its own UEI and
a readable log message built from the four parameters. Every row points to the same **Alarm ID**:

![Four triggered events in the event list](images/guide/7-event-list.png)

**One event in detail.** The **Log Message** reads like a sentence; the **Description** names the firewall and
keeps the original syslog text for reference:

![Event details](images/guide/8-event-detail.png)

**The alarm** (*Alarms* page). Four events, but only **one** alarm with **Count 4**, because they share the
reduction key (same UEI, same node edge-fw1, ACL 110, target 172.16.3.9, port 161). The log message shows the latest
attacker:

![One alarm with count 4](images/guide/9-alarm-list.png)

**The alarm in detail.** The **Reduction Key**
(`uei.opennms.org/syslog/custom/sec/IPACCESSLOGP::4:110:172.16.3.9:161`) shows the values that made these events
one alarm: the UEI, the node's ID (4), the ACL, the target and the port. `%dpname%` is empty for the Default
location, which is why there are two colons in a row, and **Related
Events** lists all four. From here the alarm can be acknowledged, escalated or cleared, and it can drive
notifications like any other OpenNMS alarm. An attack on a different target or port would open a second alarm;
another attacker hitting the same target only raises the count:

![Alarm details with the four related events](images/guide/10-alarm-detail.png)

## Every control on the page

### Top

| Control | What it does |
|---|---|
| **Back to the report** | Returns to the report, where you left it. Nothing is saved by leaving. |
| **Basic / Advanced** | Basic goes through the steps one at a time, in order, with a progress bar; Advanced shows the four steps on one page, for experienced users. Remembered in this browser. |
| **Progress bar** (Basic) | The four steps. The current one is filled; steps you worked through and left with **Next** have a check mark. Click a step you have already reached to go back to it; later steps open only with **Next**. |
| **Back / Next** (Basic, bottom of the page) | Move one step. Going to step 2 re-runs the test if the expression changed. Going from step 3 to step 4 without having added the event definition (or with changes made after adding it) asks for confirmation first. The last step offers to go back to the report. |

### 1. Pick the parts that change

| Control | What it does |
|---|---|
| **The message** | The row's example message, split into parts. Plain text (spaces, brackets, commas) is always matched exactly. Words and recognized values are clickable. |
| **Part styles** | Underlined: exact text. Dashed box: any value. Blue box with a number: parameter. |
| **Exact text** | The part must appear exactly like this. |
| **Any value** | The part may differ from message to message; it is matched but not stored. |
| **Parameter** | The part may differ and is stored on the event under a name. |
| **Parameter name** | The name for the stored value. Letters, digits, `_` and `-`, starting with a letter, at most 64 characters; unique within this definition, and not a reserved name. Reusing it in another definition is fine (see [Choosing parameter names](#choosing-parameter-names)). |
| **Matches** | What the part may look like. **Suggested** uses the narrowest pattern for what was recognized (IP address, interface, MAC address, number, date/time, hex value, unique ID, word). **Number**: digits only. **Text without spaces**: any run of characters up to the next space. **Anything to the end**: this part and everything after it, as one value. **Custom regex**: your own pattern for just this part. |
| **Regex** | The pattern this part contributes. |
| **Regular expression** (bottom of step 1) | The whole expression, updated with every change. Pieces are shaded like their parts (blue with a number: parameter; dashed: any value; grey: exact text) and the selected part is outlined. Click a shaded piece to select its part. **Copy** copies the expression. |
| **Parameters table** | Every parameter in order (1, 2, …) with its name (editable here too), its value in the example, and its pattern. |
| **Parameter names** (note under the table) | A reminder of the naming advice above. |
| **×** (end of a parameter row) | Removes the parameter: the part goes back to *Exact text*. A notice offers **Allow any value** (keep matching any value, just don't store it) or **Undo**. |

What the builder recognizes on its own: IPv4 and IPv6 addresses (a port or prefix after the address becomes a
separate number), interface names (Cisco `GigabitEthernet1/0/1`, `Gi1/0/1`, Juniper `ge-0/0/0.0`, Linux `eth0`
and more), MAC addresses in all three common formats, numbers, dates and times in syslog and ISO formats, hex
values and unique IDs. Timestamps start as *Any value*, everything else as a parameter; names are guessed from
the word before the value (`port 22` → `port`).

### 2. Check the regular expression

| Control | What it does |
|---|---|
| **The expression** + **Copy** | The full regular expression, as Syslogd will use it. |
| **Edit by hand** | Lets you type the expression yourself, plus the parameter names for groups 1, 2, … separated by commas. Part choices above no longer apply while this is ticked. |
| **Only messages from process …** | Adds a `process-match` so the rule only applies to messages with this process name. Recommended; shown only when the message has one. |
| **Test against stored messages** | Runs the expression against the messages of the current report (same time range and event type) the way Syslogd does, and shows: how many in this row match; what else it matches; average and slowest time per message; sample matches with each parameter's value; messages in the row that don't match. An expression that takes over 50 ms on one message is stopped and reported as too slow. |
| **Test again** (when results are out of date) | Shown when the expression changed after the last test; the old results are dimmed until you run it again. |

### 3. Event definition

| Control | What it does |
|---|---|
| **UEI** | The event's unique name. Must start with `uei.opennms.org/`. |
| **Event label** | Short title, the same for every event of this kind. The draft marks the changing parts as red `{placeholders}`; replace them with words before adding (the button stays disabled until then). |
| **Severity** | Indeterminate, Cleared, Normal, Warning, Minor, Major or Critical. Suggested from the syslog severity the same way OpenNMS' own syslog events do. |
| **Log message** | One-line text; `%parm[name]%` inserts a parameter. Filled in from your choices until you edit it. |
| **Description** | Longer text for the event details page. OpenNMS placeholders such as `%nodelabel%` and `%interface%` work here. |
| **Raise an alarm** | Adds alarm data to the event. |
| **Alarm type** | **Problem**: raises an alarm that a resolution event can clear. **Resolution**: clears a problem alarm. **Problem without resolution**: an alarm only a person clears. |
| **UEI of the problem event this clears** (resolution only) | Type part of the problem's UEI: matching definitions that raise a problem alarm are suggested from the Event Configuration in a list under the box (pick one with the mouse, or the arrow keys and Enter). When the UEI is found, its reduction key is copied into the clear key (a green note says from which source). If it isn't found, the clear key is built from this event's own reduction key. |
| **Reduction key** | Events with the same key update one alarm instead of creating new ones. Suggested from the UEI, device, node, interface and your parameters; remove parts to group more, add parts to separate more. |
| **Clear key** (resolution only) | Must equal the reduction key of the problem alarm it clears. Filled in from the problem event; **Fill in from the problem event** restores it after you edited it. If the key uses a `%parm[name]%` that this definition doesn't capture, an orange warning says so: the keys could never be equal. |
| **?** (next to the clear key) | Shows a worked example: an interface-down problem and its interface-up resolution, and why the parameter names must match in both. |
| **Auto-clean** | Keeps only the latest event on the alarm. |
| **Event XML** | The definition as XML. Read-only in Basic. In Advanced it is editable; once you type in it, the other fields are hidden and **Discard XML changes** goes back. Checked on the server (schema and safety rules) before it can be added or downloaded; problems are listed in red. |
| **Event source** | The source (group of definitions) to add it to: a list of the existing sources (yours first, then OpenNMS' own) and **New source…**, which shows a box for the new name. The list shows about eight entries and scrolls; type in its filter box to narrow it down. Adding to a source that ships with OpenNMS works, with a reminder that your own source is tidier. |
| **Add to Event Configuration** | Adds the definition through OpenNMS' Event Configuration API. Admins only. Only ever adds: nothing existing is changed or deleted. If the UEI is already defined, the definitions are listed above the button first. Basic asks for confirmation first; Advanced shows a note under the button. |
| **Open / Check in Event Configuration ↗** | Opens the source's page in OpenNMS' Event Configuration in a new tab, so the builder keeps your work. |
| **Copy** (Advanced only) / **Download** | The XML, to review or to upload elsewhere (the download is a complete events file that the Event Configuration page can upload). |

### 4. Syslogd rule

| Control | What it does |
|---|---|
| **Rule preview** | The `<ueiMatch>` exactly as it will be saved. |
| **Rule file** | The file under `etc/syslog/` (without `.syslog.xml`). Suggestions list the files Syslog Insights Ex manages. Files that ship with OpenNMS or were written by hand can't be chosen. |
| **Install on this server** | Adds the rule, makes Syslogd load the file, backs up what changed and reloads Syslogd. Asks first if Syslogd already has a rule for the UEI. Admins only. |
| **Copy** (Advanced) / **Download** | The rule, or a complete rule file, for review or to install by hand (the steps are shown under the buttons). |

### 5. Test

| Control | What it does |
|---|---|
| **Message to send** | The exact syslog line the test sends, and the installed rule it matches. |
| **Send test message** | Sends that line once to Syslogd on the OpenNMS server and shows the event and alarm it created. Admins only; at most one test every 10 seconds. |
| **Check again** | Reads the installed rule again, for example after installing or changing it. |

## How the regular expression is built

Syslogd checks every incoming message against every rule, so a careless pattern can slow the whole system. The
builder follows Syslogd's own advice and a few more rules:

1. **Anchored at both ends** with `^` and `$`, so a message that doesn't start right is rejected at once.
2. **Fixed text is copied exactly**, with characters that have a special meaning in patterns escaped (`(` becomes
   `\(`, `.` becomes `\.`). Several spaces in a row become ` +` (one or more spaces).
3. **Each variable part only allows the characters it can contain**: `\d+` for a number, an exact IP-address
   shape, a MAC-address shape, `[A-Za-z]+` for a word of letters. A narrow pattern stops at the right place by
   itself, so the computer never has to go back and try again.
4. **No lazy wildcards in the middle.** Hand-written rules often use `(.*?)`, which forces Syslogd to try every
   possible length. The only wildcard the builder uses is *anything to the end*, right before `$`, where there is
   nothing left to try.
5. **Optional process match**, so the pattern isn't even tried on unrelated messages.

The test measures the result on your own data, so you don't have to take this on trust.

## Leaving the page

Your choices live only in this page until you add the event and install the rule. If you try to leave with
unsaved changes (**Back to the report**, the browser's **Back** button, a link elsewhere in OpenNMS) the builder
asks first, with **Stay on page** as the default. Closing or reloading the tab shows the browser's own
"Leave site?" question. Links the builder offers to the Event Configuration open in a new tab, so they never
take you away. Once both the event is added and the rule installed, you can leave without a question.

![Leave Definition Builder](images/guide/leave.png)

## What changes on the server, and how to undo it

| Button | Changes |
|---|---|
| **Add to Event Configuration** | One more event definition in the chosen event source (and the source itself, if you chose a new one), stored in the OpenNMS database, after it passed the XML check. Nothing existing is changed or deleted. |
| **Send test message** | No configuration changes. One event (and, if the definition has alarm data, a new or updated alarm), exactly like one real message would. |
| **Install on this server** | One more rule at the end of `etc/syslog/<file>.syslog.xml` (the file is created the first time; existing rules are not changed), one `<import-file>` line in `etc/syslogd-configuration.xml` (only the first time), and a Syslogd reload. Before each change, the old files are copied to `etc/syslog-insights-ex-backups/<date-time>/`. |

To undo:

- **Event definition:** on the **Event Configuration** page, disable or delete the definition (or the whole
  `SyslogInsightsEx` source).
- **Syslogd rule:** remove the `<ueiMatch>` from `etc/syslog/<file>.syslog.xml` (or copy a backup back), or remove
  the `<import-file>` line to drop the whole file, then reload Syslogd:
  `/opt/opennms/bin/send-event.pl -p 'daemonName Syslogd' uei.opennms.org/internal/reloadDaemonConfig`
- **Test message:** clear the test alarm in the alarm list. The test event ages out like any other event.

The plugin only ever edits rule files it created (they start with a "Managed by Syslog Insights Ex" comment).
Keep that comment if you edit such a file by hand.

## Questions and problems

**The test says some messages in the row don't match.** Look at the listed messages and compare them with the
example: usually a part you set to *Exact text* differs (another word, an extra space), or a value has another
shape (a hostname where you expected an IP address). Set that part to *Any value* or *Parameter*, or choose
*Text without spaces* under **Matches**.

**It matches messages I don't want.** Make a part stricter: set a word back to *Exact text*, or tick *Only
messages from process*.

**The buttons to add or install are grey.** Your user doesn't have `ROLE_ADMIN`. Use **Download** and send the
files to an administrator.

**The events have no node.** OpenNMS links a syslog message to a node by the sender's address. If the device
puts a host name in its messages, that name must resolve (DNS or `/etc/hosts` on the OpenNMS server) to an
address of a node in OpenNMS; otherwise the events still work but show no node, and `%nodeid%` in the
reduction key is 0.

**I installed the rule, but messages still arrive as generic events.** Check that the success message said
*Syslogd reloaded its configuration*. Syslogd uses the **first** rule that matches, and rule files are read in
the order they're listed in `syslogd-configuration.xml`; a broader rule in an earlier file can win. Also check
that newly arriving messages look like the ones you tested.

**The new events show "no matching configuration" text.** The event definition is missing: add it in step 3.
Add the definition before the rule so new events look right from the start.

**What are the `group1`, `group2` … parameters on the new events?** Syslogd stores every captured value under
its number as well as under your name. You can ignore them.

**Can I use this on Meridian 2025 or Horizon 35?** No. Those versions keep event definitions in files and have no
Event Configuration API. Use the original Syslog Insights there and copy the generated XML by hand.
