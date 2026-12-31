<template>
  <div ref="root" class="sx-builder" :class="guided ? 'guided' : 'all'">
    <header class="sx-header">
      <div>
        <button class="sx-back" type="button" @click="requestClose">
          <svg viewBox="0 0 24 24" aria-hidden="true"><path fill="currentColor" d="M20 11H7.83l5.59-5.59L12 4l-8 8 8 8 1.41-1.41L7.83 13H20v-2z" /></svg>
          Back to the report
        </button>
        <h1>Create a definition</h1>
        <p>Give this message its own event: a Syslogd rule that recognizes it, and an event definition with an optional alarm.</p>
      </div>
      <div class="sx-segmented sx-view" role="group" aria-label="Layout">
        <button type="button" :aria-pressed="guided" title="One step at a time, in order" @click="setView('basic')">Basic</button>
        <button type="button" :aria-pressed="!guided" title="All four steps on one page, in any order" @click="setView('advanced')">Advanced</button>
      </div>
    </header>

    <div v-if="loadError" class="sx-banner error" role="alert">
      <div><strong>Failed to load the definition builder</strong>{{ loadError }}</div>
    </div>
    <div v-if="loading" class="sx-loading"><div class="sx-spinner" aria-hidden="true"></div><span>Reading the message…</span></div>

    <template v-else-if="parts.length">
      <nav v-if="guided" class="sx-stepper" aria-label="Steps" :style="{ '--steps': STEPS.length }">
        <div class="steps">
        <div class="track" aria-hidden="true"><div class="fill" :style="{ width: `${((step - 1) / (STEPS.length - 1)) * 100}%` }"></div></div>
        <ol>
          <li
            v-for="(t, i) in STEPS"
            :key="t"
            :class="{ current: step === i + 1, done: stepDone(i + 1), skipped: stepSkipped(i + 1), locked: i + 1 > reached }"
          >
            <button
              type="button"
              :aria-current="step === i + 1 ? 'step' : null"
              :disabled="i + 1 > reached"
              :title="i + 1 > reached ? 'Complete the previous steps first' : ''"
              :aria-label="stepSkipped(i + 1) ? `${t} (skipped: event definition not added)` : null"
              @click="goTo(i + 1)"
            >
              <span class="dot" aria-hidden="true">
                <svg v-if="stepDone(i + 1) && step !== i + 1" viewBox="0 0 24 24"><path fill="currentColor" d="M9 16.17 4.83 12l-1.42 1.41L9 19 21 7l-1.41-1.41z" /></svg>
                <template v-else-if="stepSkipped(i + 1)">!</template>
                <template v-else>{{ i + 1 }}</template>
              </span>
              <span class="label">{{ t }}</span>
            </button>
          </li>
        </ol>
        </div>
      </nav>

      <!-- 1. parts -->
      <section v-show="!guided || step === 1" class="sx-card sx-step">
        <h2><span class="n">1</span>Pick the parts that change</h2>
        <p class="hint">
          Click a part of the message to choose how it is matched. <b>Parameters</b> are stored on the event, so the log
          message, alarm and notifications can use them. <b>Any value</b> parts may differ but are not stored. Everything
          else must match exactly.
        </p>
        <div class="sx-msg">
          <template v-for="(p, i) in parts" :key="i">
            <span v-if="p.type === 'text'" :class="{ faded: rest >= 0 && i > rest }">{{ p.text }}</span>
            <button
              v-else
              type="button"
              class="part"
              :class="[p.mode, { selected: i === selected, faded: rest >= 0 && i > rest }]"
              :title="partTitle(p)"
              :aria-pressed="i === selected"
              @click="selected = i"
            >{{ p.text }}<sup v-if="p.mode === 'capture'">{{ groupNo(p) }}</sup></button>
          </template>
        </div>
        <div class="sx-key" aria-hidden="true">
          <span><i class="part literal">abc</i> exact text</span>
          <span><i class="part match">abc</i> any value</span>
          <span><i class="part capture">abc<sup>1</sup></i> parameter</span>
        </div>

        <div class="sx-workbench">
          <div v-if="sel" class="sx-part-editor">
            <div class="what">
              <code>{{ sel.text }}</code>
              <span class="muted">{{ KIND_LABEL[sel.kind] || 'Text' }}</span>
            </div>
            <div class="sx-segmented" role="group" aria-label="How this part is matched">
              <button type="button" :aria-pressed="sel.mode === 'literal'" @click="setMode('literal')">Exact text</button>
              <button type="button" :aria-pressed="sel.mode === 'match'" @click="setMode('match')">Any value</button>
              <button type="button" :aria-pressed="sel.mode === 'capture'" @click="setMode('capture')">Parameter</button>
            </div>
            <label v-if="sel.mode === 'capture'" class="sx-field">
              <span>Parameter name</span>
              <input v-model.trim="sel.name" type="text" spellcheck="false" />
            </label>
            <div v-if="sel.mode !== 'literal'" class="sx-field">
              <span id="sx-matches-label">Matches</span>
              <SelectMenu
                v-model="sel.valueType"
                class="matches"
                labelledby="sx-matches-label"
                :groups="[{ options: VALUE_TYPES.map((t) => ({ value: t.key, label: t.key === 'suggested' ? `${KIND_LABEL[sel.kind] || 'Suggested'} (suggested)` : t.label })) }]"
              />
            </div>
            <label v-if="sel.mode !== 'literal' && sel.valueType === 'custom'" class="sx-field grow">
              <span>Regex for this part</span>
              <input v-model="sel.customRegex" type="text" spellcheck="false" class="mono" />
            </label>
            <div v-if="sel.mode !== 'literal'" class="sx-field">
              <span>Regex</span>
              <code class="rx">{{ partRegex(sel) }}</code>
            </div>
          </div>
          <p v-else class="sx-part-editor empty">Click a part of the message above to choose how it is matched.</p>
          <p v-if="sel && sel.valueType === 'rest' && sel.mode !== 'literal'" class="hint small pad">
            Everything from this part to the end of the message is matched as one value; the greyed-out text is ignored.
          </p>
          <div v-if="removed" class="sx-removed" role="status">
            <span>
              Parameter <b>{{ removed.name }}</b> removed. <code>{{ removed.part.text }}</code> is now matched as exact text;
              the rule matches only messages that contain this value.
            </span>
            <button class="sx-btn small" type="button" @click="allowAny">Allow any value</button>
            <button class="sx-btn small" type="button" @click="undoRemove">Undo</button>
          </div>
        </div>

        <table v-if="captureList.length" class="sx-params">
          <thead><tr><th>#</th><th>Parameter</th><th>In this message</th><th>Matches</th><th><span class="visually-hidden">Remove</span></th></tr></thead>
          <tbody>
            <tr v-for="(p, i) in captureList" :key="i" :class="{ bad: nameProblem(p) }">
              <td class="muted">{{ i + 1 }}</td>
              <td><input v-model.trim="p.name" type="text" spellcheck="false" :aria-label="`Name of parameter ${i + 1}`" /></td>
              <td><code>{{ exampleValue(p) }}</code></td>
              <td><code class="rx">{{ partRegex(p) }}</code></td>
              <td class="remove">
                <button
                  type="button"
                  class="sx-x"
                  :title="`Remove parameter ${p.name}: it goes back to exact text`"
                  :aria-label="`Remove parameter ${p.name}`"
                  @click="removeParam(p)"
                >
                  <svg viewBox="0 0 24 24" aria-hidden="true"><path fill="currentColor" d="M19 6.41L17.59 5 12 10.59 6.41 5 5 6.41 10.59 12 5 17.59 6.41 19 12 13.41 17.59 19 19 17.59 13.41 12z" /></svg>
                </button>
              </td>
            </tr>
          </tbody>
        </table>
        <p v-else class="hint small">No parameters defined. The event includes only the parameters set by Syslogd (message text, process, severity and others).</p>
        <ul v-if="nameProblems.length" class="sx-problems"><li v-for="n in nameProblems" :key="n">{{ n }}</li></ul>
        <p v-if="captureList.length" class="sx-name-note">
          <strong>Parameter names:</strong> use names that describe the value, as they appear in log messages, alarms
          and notifications (for example <code>destinationPort</code> rather than <code>value2</code>). Names must be
          unique within this definition only. Each event carries the parameters of the single rule that matched it, so
          a name such as <code>sourceIp</code> can be reused in other definitions. Names set by Syslogd
          (<code>hostname</code>, <code>process</code>, <code>group1</code>, …) are reserved.
        </p>

        <div class="sx-live" aria-live="polite">
          <div class="sx-live-head">
            <span>Regular expression{{ manual ? ' (edited by hand in step 2)' : '' }}</span>
            <CopyButton :text="regex" what="regular expression" />
          </div>
          <code class="mono">
            <template v-if="manual">{{ regex }}</template>
            <template v-else>
              <span
                v-for="(x, i) in pieces"
                :key="i"
                :class="['rp', x.mode, { selected: x.part && x.part === sel }]"
                :title="x.part ? partTitle(x.part) : (x.text === '^' ? 'Start of the message' : 'End of the message')"
                @click="x.part && x.part.type !== 'text' && (selected = parts.indexOf(x.part))"
              >{{ x.text }}<sup v-if="x.mode === 'capture'">{{ groupNo(x.part) }}</sup></span>
            </template>
          </code>
        </div>
      </section>

      <!-- 2. regex -->
      <section v-show="!guided || step === 2" class="sx-card sx-step">
        <h2><span class="n">2</span>Check the regular expression</h2>
        <div class="sx-code">
          <code class="mono">{{ regex }}</code>
          <CopyButton :text="regex" what="regular expression" />
        </div>
        <div class="row">
          <label class="sx-check"><input v-model="manual" type="checkbox" @change="startManual" /> Edit by hand</label>
          <label v-if="process" class="sx-check">
            <input v-model="useProcess" type="checkbox" /> Only messages from process <code>{{ process }}</code>
          </label>
        </div>
        <template v-if="manual">
          <textarea v-model="manualRegex" class="mono" rows="2" spellcheck="false" aria-label="Regular expression"></textarea>
          <p class="hint small">
            Parameter names for capture groups 1, 2, … in order, separated by commas:
            <input v-model="manualNamesText" type="text" class="mono names" spellcheck="false" aria-label="Parameter names" />
          </p>
        </template>
        <p class="hint small">
          Built to stay cheap for Syslogd: anchored with <code>^</code> and <code>$</code>, literal text escaped, and each
          variable part limited to the characters it can contain (no <code>.*?</code> in the middle).
        </p>
        <div class="row">
          <button class="sx-btn primary" type="button" :disabled="testing || !regex" @click="runTest">
            {{ testing ? 'Testing…' : 'Test against stored messages' }}
          </button>
          <span class="muted small">Uses the same events as the report ({{ rangeLabel }}).</span>
        </div>

        <div v-if="testError" class="sx-banner error" role="alert"><div><strong>Failed to run the test</strong>{{ testError }}</div></div>
        <div v-if="test" class="sx-test">
          <div v-if="testStale" class="sx-removed stale" role="status">
            <span>The expression has changed since the last test. These results are out of date.</span>
            <button class="sx-btn small" type="button" :disabled="testing" @click="runTest">Test again</button>
          </div>
          <ul class="sx-checks" :class="{ stale: testStale }">
            <li v-if="test.patternMessages" :class="test.patternMatchedMessages === test.patternMessages ? 'ok' : 'warn'">
              <b>This row:</b>{{ " " }}{{ fmtNumber(test.patternMatchedMessages) }} of {{ fmtNumber(test.patternMessages) }} distinct
              messages match ({{ fmtNumber(test.patternMatchedEvents) }} of {{ fmtNumber(test.patternEvents) }} events).
            </li>
            <li :class="test.outsideMatchedMessages ? 'info' : 'ok'">
              <b>Other messages:</b>{{ " " }}
              <template v-if="test.outsideMatchedMessages">
                also matches {{ fmtNumber(test.outsideMatchedMessages) }} other distinct messages
                ({{ fmtNumber(test.outsideMatchedEvents) }} events). These messages would also be assigned this event.
              </template>
              <template v-else>no matches outside this row.</template>
            </li>
            <li :class="speedClass">
              <b>Speed:</b> {{ fmtMicros(test.avgMicros) }} per message on average, slowest {{ fmtMicros(test.maxMicros) }}
              ({{ fmtNumber(test.messagesChecked) }} distinct messages checked).
            </li>
            <li v-if="test.stopped" class="bad"><b>Stopped:</b> {{ test.stopReason }}</li>
            <li v-if="!testStale && test.groupCount !== paramNames.length" class="bad">
              <b>Parameters:</b> the expression has {{ test.groupCount }} capture group(s), but {{ paramNames.length }} parameter name(s) are defined.
            </li>
          </ul>

          <template v-if="test.matches.length">
            <h3>Matching messages</h3>
            <table class="sx-samples">
              <thead><tr><th>Message</th><th v-for="n in paramNames" :key="n">{{ n }}</th></tr></thead>
              <tbody>
                <tr v-for="(m, i) in test.matches" :key="i">
                  <td class="mono">{{ m.message }}</td>
                  <td v-for="(g, j) in m.groups" :key="j"><code>{{ g }}</code></td>
                </tr>
              </tbody>
            </table>
          </template>
          <template v-if="test.patternMisses.length">
            <h3>Messages in this row that do not match</h3>
            <ul class="sx-list mono"><li v-for="(m, i) in test.patternMisses" :key="i">{{ m.message }}</li></ul>
          </template>
          <template v-if="test.outsideMatches.length">
            <h3>Other messages it matches</h3>
            <ul class="sx-list mono"><li v-for="(m, i) in test.outsideMatches" :key="i">{{ m.message }}</li></ul>
          </template>
        </div>
      </section>

      <!-- 3. event -->
      <section v-show="!guided || step === 3" class="sx-card sx-step">
        <h2><span class="n">3</span>Event definition</h2>
        <div v-if="xmlDraft !== null" class="sx-banner info sx-xml-banner" role="status">
          <div>
            <strong>Editing the event XML directly.</strong>
            The other fields are hidden while the XML is edited. The UEI field remains because the Syslogd rule in
            step 4 uses it; the UEI in the XML must match.
          </div>
          <button class="sx-btn" type="button" @click="discardXml">Discard XML changes</button>
        </div>
        <div class="sx-form">
          <label class="sx-field wide">
            <span>UEI</span>
            <input v-model.trim="uei" type="text" spellcheck="false" class="mono" />
          </label>
          <template v-if="xmlDraft === null">
          <label class="sx-field wide" :class="{ incomplete: labelPlaceholders.length }">
            <span>Event label <em class="muted">(a short title, the same for every event of this kind)</em></span>
            <input
              v-model="label"
              type="text"
              :aria-invalid="labelPlaceholders.length > 0"
              aria-describedby="sx-label-todo"
              @input="labelTouched = true"
            />
          </label>
          <div v-if="labelPlaceholders.length" id="sx-label-todo" class="sx-todo wide" role="status">
            <strong>Event label incomplete:</strong> replace
            <code v-for="t in labelPlaceholders" :key="t" class="ph">{{ t }}</code>
            with descriptive text. Placeholders mark values that change between messages. The label is the same for
            every event of this type and cannot contain values; describe the event instead (for example
            <i>Access list denied a connection</i>) and include the values in the log message.
          </div>
          <div class="sx-field">
            <span id="sx-severity-label">Severity</span>
            <SelectMenu
              v-model="severity"
              class="severity"
              labelledby="sx-severity-label"
              :groups="[{ options: SEVERITIES.map((x) => ({ value: x, label: x })) }]"
            />
          </div>
          <label class="sx-field wide">
            <span>Log message <em class="muted">(shown in event lists; %parm[name]% inserts a parameter)</em></span>
            <input v-model="logmsg" type="text" spellcheck="false" @input="logmsgTouched = true" />
          </label>
          <label class="sx-field wide">
            <span>Description</span>
            <textarea v-model="descr" rows="2"></textarea>
          </label>
          </template>
        </div>

        <template v-if="xmlDraft === null">
        <label class="sx-switch">
          <input v-model="alarm" type="checkbox" />
          <span class="track" aria-hidden="true"></span>
          Raise an alarm
        </label>
        <div v-if="alarm" class="sx-form alarm">
          <div class="sx-field">
            <span id="sx-alarm-type-label">Alarm type</span>
            <SelectMenu
              v-model="alarmType"
              class="alarm-type"
              labelledby="sx-alarm-type-label"
              :groups="[{ options: ALARM_TYPES.map((t) => ({ value: t.value, label: t.label })) }]"
            />
          </div>
          <p class="hint small wide">{{ ALARM_TYPES.find((t) => t.value === alarmType).help }}</p>
          <label class="sx-field wide">
            <span>Reduction key <em class="muted">(events with the same key update one alarm)</em></span>
            <input v-model="reductionKey" type="text" spellcheck="false" class="mono" @input="reductionTouched = true" />
          </label>
          <template v-if="alarmType === 2">
            <label class="sx-field wide">
              <span>UEI of the problem event this clears <em class="muted">(type part of it to search the Event Configuration)</em></span>
              <SuggestInput
                v-model.trim="problemUei"
                :suggestions="problemChoices.map((e) => ({ value: e.uei, detail: `${e.eventLabel} · ${e.sourceName}` }))"
                placeholder="uei.opennms.org/syslog/custom/…"
              />
            </label>
            <p v-if="problemNote" class="hint small wide" :class="problemNote.kind">{{ problemNote.text }}</p>
            <div class="sx-field wide">
              <span class="with-help">
                <label for="sx-clear-key">Clear key <em class="muted">(must equal the problem alarm's reduction key)</em></label>
                <button
                  type="button"
                  class="sx-help-btn"
                  :aria-expanded="showClearHelp"
                  aria-controls="sx-clear-help"
                  title="What goes here? Show an example"
                  @click="showClearHelp = !showClearHelp"
                >?</button>
              </span>
              <div class="sx-input-row">
                <input id="sx-clear-key" v-model="clearKey" type="text" spellcheck="false" class="mono" @input="clearTouched = true" />
                <button v-if="problemDef && clearTouched" class="sx-btn small" type="button" @click="fillClearKey">Fill in from the problem event</button>
              </div>
            </div>
            <div v-if="showClearHelp" id="sx-clear-help" class="sx-help wide">
              <p>
                A resolution clears the problem alarm whose <b>reduction key</b> equals this event's <b>clear key</b>.
                Both are filled in with the values of each event, so they must name the same things.
                Selecting the problem UEI above copies its reduction key into this field.
              </p>
              <p><b>Example:</b> an interface goes down, then comes back up.</p>
              <table>
                <tbody>
                  <tr><th>Problem event</th><td><code>uei.opennms.org/syslog/custom/link/DOWN</code></td></tr>
                  <tr><th>its reduction key</th><td><code>%uei%:%dpname%:%nodeid%:%parm[ifName]%</code></td></tr>
                  <tr><th>Resolution (this) event</th><td><code>uei.opennms.org/syslog/custom/link/UP</code></td></tr>
                  <tr><th>its clear key</th><td><code>uei.opennms.org/syslog/custom/link/DOWN:%dpname%:%nodeid%:%parm[ifName]%</code></td></tr>
                </tbody>
              </table>
              <p>
                <code>%uei%</code> is written out as the problem's UEI, because in the resolution <code>%uei%</code> would
                be the resolution's own UEI. Everything else stays the same: when <i>Gi1/0/1</i> comes back up on node 42,
                both keys become <code>uei.opennms.org/syslog/custom/link/DOWN::42:Gi1/0/1</code>, so the matching alarm
                is cleared. That is also why a parameter in the key (here <code>ifName</code>) needs the same name in
                both definitions.
              </p>
            </div>
            <p v-if="clearKeyParamProblem" class="hint small wide warn">{{ clearKeyParamProblem }}</p>
          </template>
          <label class="sx-check wide"><input v-model="autoClean" type="checkbox" /> Auto-clean (keep only the latest event on the alarm)</label>
        </div>

        </template>

        <details class="sx-xml" :open="!guided || xmlDraft !== null">
          <summary>Event XML<span v-if="!guided" class="muted"> (editable)</span></summary>
          <template v-if="!guided">
            <textarea
              class="mono sx-xml-edit"
              :value="effectiveXml"
              :rows="Math.min(24, Math.max(8, effectiveXml.split('\n').length + 1))"
              spellcheck="false"
              aria-label="Event XML"
              aria-describedby="sx-xml-help"
              @input="xmlDraft = $event.target.value"
            ></textarea>
            <p id="sx-xml-help" class="sx-note small">
              Use this to set options that are not available in the fields. Once edited, the XML replaces the fields.
              Before it is added, the XML is validated against the event schema of this OpenNMS instance
              (<code>eventconf.xsd</code>). Elements that run commands or forward events (<code>autoaction</code>,
              <code>operaction</code>, <code>script</code>, <code>tticket</code>, <code>forward</code>) and HTML that
              can run in a browser (scripts, event handlers, <code>javascript:</code> links) are not allowed.
            </p>
          </template>
          <pre v-else class="mono">{{ effectiveXml }}</pre>
        </details>
        <div v-if="xmlCheckState === 'checking'" class="hint small">Validating the event XML…</div>
        <div v-else-if="xmlCheckState === 'failed'" class="sx-banner error" role="alert">
          Failed to validate the event XML ({{ xmlCheck.error }}). The definition cannot be added until validation succeeds.
        </div>
        <div v-else-if="xmlCheckState === 'problems'" class="sx-banner error" role="alert">
          <strong>Event XML validation failed</strong>
          <ul class="sx-problems"><li v-for="p in xmlCheck.problems" :key="p">{{ p }}</li></ul>
        </div>

        <div class="row actions">
          <div class="sx-field">
            <span id="sx-source-label">Event source</span>
            <SelectMenu
              v-model="sourceChoice"
              class="source"
              :groups="sourceGroups"
              :pinned="[NEW_SOURCE]"
              :disabled="sourcesLoading"
              :placeholder="sourcesLoading ? 'Loading…' : 'Choose a source…'"
              labelledby="sx-source-label"
            />
          </div>
          <label v-if="sourceChoice === NEW_SOURCE" class="sx-field">
            <span>New source name</span>
            <input v-model.trim="newSourceName" type="text" spellcheck="false" />
          </label>
          <button
            class="sx-btn primary"
            type="button"
            :disabled="!!eventProblems.length || xmlCheckState !== 'ok' || eventSaving || !info?.admin"
            :title="info?.admin ? '' : 'Requires the ROLE_ADMIN role'"
            @click="guided ? (confirmAdd = true) : saveEvent()"
          >
            {{ eventSaving ? 'Saving…' : 'Add to Event Configuration' }}
          </button>
          <CopyButton v-if="!guided" :text="effectiveXml" what="event XML" />
          <button class="sx-btn" type="button" :disabled="!!eventProblems.length || xmlCheckState !== 'ok'" @click="download(`${sourceName || 'events'}.events.xml`, eventFileText)">Download</button>
        </div>
        <p v-if="sourcesError" class="hint small warn">Failed to load the event sources ({{ sourcesError }}). Select “New source…” and enter the name of an existing source.</p>
        <p v-if="builtInChosenWarning" class="hint small warn">{{ builtInChosenWarning }}</p>
        <p v-if="!guided" class="sx-note small">
          The definition is appended to the selected source; existing definitions are
          never modified or deleted. If the UEI is already defined in this or another source, OpenNMS uses the first
          definition in source order. Edit or remove definitions in the Event Configuration.
          <a :href="eventConfigUrl(selectedSource?.id)" target="_blank" rel="noopener">Check in Event Configuration ↗</a>
        </p>
        <div v-if="existingDefs.length && !eventResult" class="sx-banner caution sx-existing-defs" role="status">
          <div>
            <strong>This UEI is already defined</strong>
            <code>{{ uei }}</code> is already in the Event Configuration{{ existingDefs.length > 1 ? ` ${existingDefs.length} times` : '' }}.
            <template v-if="existingEnabled.length">
              OpenNMS uses only the first enabled definition (within one event source, the oldest), so a definition added
              here would not be used. To change the label, severity or alarm settings, edit the existing definition
              instead, or disable it first.
            </template>
            <template v-else>All of them are disabled, so a definition added here will be used.</template>
            <ul>
              <li v-for="d in existingDefs" :key="d.id">
                <b>{{ d.sourceName }}</b>: “{{ d.eventLabel }}”, severity {{ d.severity }}<template v-if="d.enabled === false"> (disabled)</template>
                <span v-if="d.used" class="sx-tag">used by OpenNMS</span>
                <a :href="eventConfigUrl(sourceIdOf(d))" target="_blank" rel="noopener">Open ↗</a>
              </li>
            </ul>
          </div>
        </div>
        <ul v-if="eventProblems.length" class="sx-problems"><li v-for="p in eventProblems" :key="p">{{ p }}</li></ul>
        <p v-if="info && !info.admin" class="hint small">
          Adding event definitions requires the ROLE_ADMIN role. The XML can be {{ guided ? 'downloaded' : 'copied or downloaded' }} and sent to an administrator.
        </p>
        <div v-if="eventError" class="sx-banner error" role="alert"><div><strong>Failed to add the event definition</strong>{{ eventError }}</div></div>
        <div v-if="eventResult" class="sx-banner ok" role="status">
          <div>
            <strong>Event definition added</strong>
            Added to the event source “{{ eventResult.sourceName }}”{{ eventResult.sourceCreated ? ' (new source)' : '' }}. The definition is active immediately.
            <a :href="eventConfigUrl(eventResult.sourceId)" target="_blank" rel="noopener">Open Event Configuration in a new tab ↗</a>
            <template v-if="eventResult.copies > 1">
              <br />This UEI is now defined {{ eventResult.copies }} times ({{ eventResult.where }}). OpenNMS uses the first
              definition in source order. Review the definitions in the Event Configuration.
            </template>
          </div>
        </div>

        <ConfirmDialog
          :open="confirmAdd"
          title="Add Event Definition"
          confirm-label="Add to Event Configuration"
          @confirm="confirmAdd = false; saveEvent()"
          @cancel="confirmAdd = false"
        >
          <p>
            This will add <code>{{ uei }}</code> to the event source <b>{{ sourceName }}</b>{{ sourceChoice === NEW_SOURCE ? ' (new source)' : '' }}.
          </p>
          <div v-if="existingEnabled.length" class="sx-banner caution">
            <div>
              <strong>This UEI is already defined</strong>
              {{ existingDefs.map((d) => `${d.sourceName}: severity ${d.severity}${d.enabled === false ? ' (disabled)' : ''}`).join('; ') }}.
              OpenNMS uses only the first enabled definition, so the new one will not be used. Edit the existing
              definition in the Event Configuration instead, or disable it first.
            </div>
          </div>
          <p v-if="existingEnabled.length">An additional copy is created; existing definitions are never modified or deleted.</p>
          <p v-else>
            Existing definitions are never modified or deleted. If this UEI is already
            defined in {{ sourceName }} or another source, an additional copy is created and OpenNMS uses the first
            definition in source order. Definitions can be edited or removed in the Event Configuration.
          </p>
          <p>Are you sure you want to proceed?</p>
          <template #extra>
            <a class="sx-btn" :href="eventConfigUrl(selectedSource?.id)" target="_blank" rel="noopener">Check in Event Configuration ↗</a>
          </template>
        </ConfirmDialog>
      </section>

      <!-- 4. syslogd rule -->
      <section v-show="!guided || step === 4" class="sx-card sx-step">
        <h2><span class="n">4</span>Syslogd rule</h2>
        <p class="hint">
          Syslogd matches each incoming message against its rules and assigns the UEI of the first matching rule
          instead of a generic one. Add the event definition first so that new events have the correct label and severity.
          Rules are only added; existing rules are not modified.
        </p>
        <pre class="mono sx-pre">{{ ruleXmlText }}</pre>
        <div class="row actions">
          <label class="sx-field">
            <span>Rule file <em class="muted">etc/syslog/…syslog.xml</em></span>
            <input v-model.trim="fileName" type="text" spellcheck="false" list="sx-rule-files" />
            <datalist id="sx-rule-files"><option v-for="f in managedFiles" :key="f" :value="f" /></datalist>
          </label>
          <button
            class="sx-btn primary"
            type="button"
            :disabled="!!ruleProblems.length || ruleSaving || !info?.admin"
            :title="info?.admin ? '' : 'Requires the ROLE_ADMIN role'"
            @click="saveRule()"
          >
            {{ ruleSaving ? 'Installing and reloading…' : 'Install on this server' }}
          </button>
          <CopyButton v-if="!guided" :text="ruleXmlText" what="Syslogd rule" />
          <button class="sx-btn" type="button" :disabled="!!ruleProblems.length" @click="download(`${fileName || 'custom'}.syslog.xml`, ruleFileText)">Download</button>
        </div>
        <ul v-if="ruleProblems.length" class="sx-problems"><li v-for="p in ruleProblems" :key="p">{{ p }}</li></ul>
        <p v-if="info && !info.admin" class="hint small">
          Installing rules requires the ROLE_ADMIN role. The rule can be {{ guided ? 'downloaded' : 'copied or downloaded' }} and sent to an administrator.
        </p>
        <p class="hint small">
          To install manually, save the file as <code>etc/syslog/{{ fileName || 'custom' }}.syslog.xml</code>, add
          <code>&lt;import-file&gt;syslog/{{ fileName || 'custom' }}.syslog.xml&lt;/import-file&gt;</code> to
          <code>syslogd-configuration.xml</code>, then reload Syslogd:
          <code>send-event.pl -p 'daemonName Syslogd' uei.opennms.org/internal/reloadDaemonConfig</code>
        </p>
        <div v-if="ruleError" class="sx-banner error" role="alert">
          <div>
            <strong>Failed to install the rule</strong>{{ ruleError }}
            <ul v-if="identicalRules.length" class="sx-existing-rules">
              <li v-for="r in identicalRules" :key="r.file + r.order"><code>etc/{{ r.file }}</code>, position {{ r.order }} in Syslogd's rule order</li>
            </ul>
          </div>
        </div>
        <div v-if="ruleResult" class="sx-banner" :class="ruleResult.reload === 'ok' ? 'ok' : 'caution'" role="status">
          <div>
            <strong>Rule installed</strong>
            {{ ruleResult.fileCreated ? 'Created' : 'Updated' }} <code>etc/{{ ruleResult.file }}</code>{{ ruleResult.importAdded ? ' and imported it from syslogd-configuration.xml' : '' }}.
            {{ ruleResult.reloadMessage }}
            <br /><span class="muted small">Existing rules were not modified. Previous file versions saved to <code>etc/{{ ruleResult.backupDir }}</code>.</span>
          </div>
        </div>
        <ConfirmDialog
          :open="!!existingRules.length"
          title="Syslogd Rule Already Exists"
          confirm-label="Add rule"
          focus-cancel
          @confirm="confirmExistingRules"
          @cancel="existingRules = []"
        >
          <p>
            Syslogd already has {{ existingRules.length === 1 ? 'a rule' : `${existingRules.length} rules` }} for
            <code>{{ uei }}</code>:
          </p>
          <ul class="sx-existing-rules">
            <li v-for="r in existingRules" :key="r.file + r.order">
              <code>etc/{{ r.file }}</code>, position {{ r.order }} in Syslogd's rule order{{ r.managed ? '' : ' (not managed by Syslog Insights Ex)' }}
              <div class="mono small">{{ r.matchType }}: {{ r.expression }}</div>
              <div v-if="r.process" class="mono small">process: {{ r.process }}</div>
              <div v-if="r.params.length" class="mono small">parameters: {{ r.params.join(', ') }}</div>
            </li>
          </ul>
          <p>
            The new rule is appended to <code>etc/syslog/{{ fileName }}.syslog.xml</code>. Existing rules are not
            modified. Syslogd uses the first rule that matches a message<template v-if="existingRules.some((r) => r.before)">,
            so messages that also match an existing rule listed above continue to use that rule</template>.
          </p>
          <p>Are you sure you want to proceed?</p>
        </ConfirmDialog>
      </section>

      <!-- 5. test -->
      <section v-show="!guided || step === 5" class="sx-card sx-step sx-test-send">
        <h2><span class="n">5</span>Test</h2>
        <p class="hint">
          Sends one copy of the example message to Syslogd on this server. It goes through the same steps as a message
          from the device: the Syslogd rule assigns the UEI, the event definition sets the label and severity, and an
          alarm is raised if the definition has one. The message is sent from the OpenNMS server itself, not from the
          original device, with the host name tag shown below.
        </p>
        <div v-if="sendPreviewLoading" class="sx-loading small"><div class="sx-spinner" aria-hidden="true"></div><span>Checking the installed rule…</span></div>
        <p v-else-if="sendPreviewError" class="hint small warn">{{ sendPreviewError }}</p>
        <template v-else-if="sendPreview">
          <p class="small muted">
            Message to send. It matches the rule in <code>etc/{{ sendPreview.rule.file }}</code> (position
            {{ sendPreview.rule.order }} in Syslogd's rule order). A new tag is generated for each test.
          </p>
          <pre class="mono sx-pre">{{ sendPreview.line }}</pre>
        </template>
        <div class="row actions">
          <button
            class="sx-btn primary"
            type="button"
            :disabled="!sendPreview || sendBusy || sendCooldown > 0 || !info?.admin"
            :title="info?.admin ? '' : 'Requires the ROLE_ADMIN role'"
            @click="sendTest"
          >
            {{ sendBusy ? 'Sending and waiting for the event…' : sendCooldown > 0 ? `Send test message (${sendCooldown} s)` : 'Send test message' }}
          </button>
          <button class="sx-btn" type="button" :disabled="sendPreviewLoading || sendBusy" @click="loadSendPreview">Check again</button>
        </div>
        <p v-if="info && !info.admin" class="hint small">Sending a test message requires the ROLE_ADMIN role.</p>
        <div v-if="sendError" class="sx-banner error" role="alert"><div><strong>Failed to send the test message</strong>{{ sendError }}</div></div>
        <div v-if="sendResult?.status === 'received'" class="sx-banner ok" role="status">
          <div>
            <strong>Test event received</strong>
            Event <a :href="eventUrl(sendResult.event.id)" target="_blank" rel="noopener">{{ sendResult.event.id }}</a>
            with UEI <code>{{ sendResult.event.uei }}</code>, severity {{ ONMS_SEVERITY_NAMES[sendResult.event.severity] || sendResult.event.severity }},
            <template v-if="sendResult.event.nodeId">node <a :href="nodeUrl(sendResult.event.nodeId)" target="_blank" rel="noopener">{{ sendResult.event.nodeLabel }}</a>.</template>
            <template v-else>no node (sent from the OpenNMS server).</template>
            <br />Log message: {{ sendResult.event.logMessage }}
            <br />
            <template v-if="sendResult.event.alarmId">
              Alarm <a :href="alarmUrl(sendResult.event.alarmId)" target="_blank" rel="noopener">{{ sendResult.event.alarmId }}</a> raised or updated.
              Clear it in the alarm list when it is no longer needed.
            </template>
            <template v-else>No alarm was raised (the event definition has no alarm data).</template>
            <br /><span v-if="!sendResult.exact" class="warn">Syslogd read the process or message text differently from the original message.</span>
          </div>
        </div>
        <div v-if="sendResult?.status === 'received' && sendCheck" class="sx-banner caution sx-existing-defs" role="status">
          <div>
            <template v-if="sendCheck.mismatch">
              <strong>OpenNMS used a different event definition</strong>
              The test event has severity <b>{{ sendCheck.got }}</b>, but the definition added in step 3 has severity
              <b>{{ sendCheck.expected }}</b>.
              <template v-if="sendCheck.defs.length > 1">
                This UEI is defined {{ sendCheck.defs.length }} times, and OpenNMS uses only the first enabled definition
                (within one event source, the oldest). Disable or delete the definitions you don't want in the Event Configuration, then send another test.
              </template>
              <template v-else>
                The definition may have been changed in the Event Configuration after it was added. Compare it with the
                definition in the Event Configuration.
              </template>
            </template>
            <template v-else>
              <strong>This UEI is defined {{ sendCheck.defs.filter((d) => d.enabled !== false).length }} times</strong>
              OpenNMS uses only the first enabled definition (within one event source, the oldest), so the others have no
              effect. Check that the test event shows what you expect, and disable or delete the definitions you don't want
              in the Event Configuration.
            </template>
            <ul v-if="sendCheck.defs.length">
              <li v-for="d in sendCheck.defs" :key="d.id">
                <b>{{ d.sourceName }}</b>: “{{ d.eventLabel }}”, severity {{ d.severity }}<template v-if="d.enabled === false"> (disabled)</template>
                <span v-if="d.used" class="sx-tag">used by OpenNMS</span>
                <span v-if="d.enabled !== false && d.severity === sendCheck.got" class="sx-tag">same severity as the test event</span>
                <a :href="eventConfigUrl(sourceIdOf(d))" target="_blank" rel="noopener">Open ↗</a>
              </li>
            </ul>
          </div>
        </div>
        <div v-else-if="sendResult?.status === 'other-uei'" class="sx-banner caution" role="status">
          <div>
            <strong>Test event received with a different UEI</strong>
            Event <a :href="eventUrl(sendResult.event.id)" target="_blank" rel="noopener">{{ sendResult.event.id }}</a> has the UEI
            <code>{{ sendResult.event.uei }}</code> instead of <code>{{ uei }}</code>. Another Syslogd rule that is checked
            first also matches this message, or Syslogd has not loaded the rule yet (install it again to reload Syslogd).
          </div>
        </div>
        <div v-else-if="sendResult?.status === 'not-received'" class="sx-banner caution" role="status">
          <div>
            <strong>No test event received within 10 seconds</strong>
            The message was sent to Syslogd on this server, but no event with the tag <code>{{ sendResult.preview.tag }}</code>
            was stored. Syslogd may not be running on this server (it can be disabled, or syslog may be received by Minions
            only), the message may be discarded by a rule, or event processing may be delayed: check the event list later.
          </div>
        </div>
      </section>

      <ConfirmDialog
        :open="!!leaving"
        title="Leave Definition Builder"
        confirm-label="Discard changes and leave"
        cancel-label="Stay on page"
        focus-cancel
        danger
        @confirm="confirmLeave"
        @cancel="leaving = null"
      >
        <p>Changes on this page have not been saved{{ eventResult && !ruleResult ? ' (the event definition was added, but the Syslogd rule is not installed)' : '' }}. Leaving this page discards them.</p>
        <p>Are you sure you want to leave?</p>
      </ConfirmDialog>

      <ConfirmDialog
        :open="confirmSkipEvent"
        :title="eventResult ? 'Event Definition Changes Not Added' : 'Event Definition Not Added'"
        confirm-label="Continue to Syslogd rule"
        cancel-label="Back to event definition"
        focus-cancel
        @confirm="confirmSkipEvent = false; goTo(4, { acknowledged: true })"
        @cancel="confirmSkipEvent = false"
      >
        <p v-if="eventResult">
          The event definition was modified after it was added. The Event Configuration still contains the previous
          version.
        </p>
        <p v-else>
          The event definition for <code>{{ uei }}</code> has not been added to the Event Configuration.
        </p>
        <p>
          If the Syslogd rule is installed without a matching event definition, matching messages create events
          without the label, severity and alarm settings defined here.
        </p>
        <p v-if="info && !info.admin">
          Adding event definitions requires the ROLE_ADMIN role. The event XML can be downloaded in step 3 and sent
          to an administrator.
        </p>
      </ConfirmDialog>

      <div v-if="guided" class="sx-step-nav">
        <button v-if="step > 1" class="sx-btn" type="button" @click="goTo(step - 1)">← Back: {{ STEPS[step - 2] }}</button>
        <span class="spacer"></span>
        <button v-if="step < STEPS.length" class="sx-btn primary" type="button" @click="goTo(step + 1)">Next: {{ STEPS[step] }} →</button>
        <button v-else class="sx-btn" type="button" @click="requestClose">Finish and go back to the report</button>
      </div>
    </template>
  </div>
</template>

<script setup>
import { computed, nextTick, onMounted, onUnmounted, ref, watch } from 'vue'
import ConfirmDialog from './ConfirmDialog.vue'
import CopyButton from './CopyButton.vue'
import SelectMenu from './SelectMenu.vue'
import SuggestInput from './SuggestInput.vue'
import {
  alarmDataOf, alarmUrl, eventConfigUrl, eventUrl, nodeUrl, testSyslogRule, findEventDefinitions, getDefinitionInfo, getTokens, installSyslogRule, listEventSources,
  checkEventXml, saveEventDefinition, searchEventDefinitions, testRegex
} from '../api'
import { fmtNumber, ONMS_SEVERITY } from '../format'
import {
  ALARM_TYPES, FILE_NAME, KIND_LABEL, RESERVED, SEVERITIES, UEI, VALUE_TYPES,
  activeParts, buildRegex, regexPieces, captures, checkNames, download, escapeLiteral, eventFileFromXml, eventXml, partRegex, restIndex,
  suggestLogmsg, suggestReductionKey, suggestUei, syslogFileXml, ueiMatchXml
} from '../definition'

const props = defineProps({
  group: { type: Object, required: true },
  reportParams: { type: Object, required: true },
  rangeLabel: { type: String, default: '' }
})
const emit = defineEmits(['close'])

const loading = ref(true)
const loadError = ref(null)
const info = ref(null)
const parts = ref([])
const selected = ref(-1)

const message = computed(() => props.group.sample)
const process = computed(() => props.group.example?.process || null)

// ---- parts
const sel = computed(() => (selected.value >= 0 ? parts.value[selected.value] : null))
const rest = computed(() => restIndex(parts.value))
const captureList = computed(() => captures(parts.value))
const groupNo = (p) => captureList.value.indexOf(p) + 1
const nameProblems = computed(() => (manual.value ? [] : checkNames(parts.value)))
const nameProblem = (p) => nameProblems.value.some((n) => n.includes(`“${p.name || '(empty)'}”`))

const pieces = computed(() => regexPieces(parts.value))

/**
 * The x in the parameters table: the part goes back to exact text, like the rest of the message. A notice
 * offers "any value" instead (the usual choice for values that change) or undo.
 */
const removed = ref(null)
function removeParam(p) {
  removed.value = { part: p, name: p.name }
  p.mode = 'literal'
  selected.value = parts.value.indexOf(p)
}
function allowAny() {
  removed.value.part.mode = 'match'
  removed.value = null
}
function undoRemove() {
  const { part, name } = removed.value
  part.mode = 'capture'
  part.name = name
  removed.value = null
}
// Any other change to that part, or working on another part, makes the notice stale.
watch(() => removed.value && removed.value.part.mode, (m) => { if (m && m !== 'literal') removed.value = null })
watch(selected, (i) => { if (removed.value && parts.value[i] !== removed.value.part) removed.value = null })

// ---- layout: Basic (one step at a time, in order) or Advanced (all steps on one page); remembered per browser
const STEPS = ['Pick the parts', 'Check and test', 'Event definition', 'Syslogd rule', 'Test']
const VIEW_KEY = 'syslogInsightsEx.builderView'
const readView = () => { try { return localStorage.getItem(VIEW_KEY) } catch (e) { return null } }
const guided = ref(!['advanced', 'all'].includes(readView()))
const step = ref(1)
const reached = ref(1) // the furthest step reached with Next; later steps cannot be opened yet
function setView(v) {
  guided.value = v === 'basic'
  try { localStorage.setItem(VIEW_KEY, v) } catch (e) { /* private mode */ }
}
const confirmSkipEvent = ref(false)
function goTo(n, { acknowledged = false } = {}) {
  if (n > reached.value + 1) return
  // Basic: leaving step 3 for the Syslogd rule without having added the event definition needs a confirmation.
  if (guided.value && n === 4 && step.value !== 4 && !eventAddedCurrent.value && !acknowledged) {
    confirmSkipEvent.value = true
    return
  }
  step.value = n
  reached.value = Math.max(reached.value, n)
  if (n === 2 && regex.value && !testing.value && testedRegex.value !== regex.value) runTest()
  window.scrollTo?.(0, 0)
}
/** The event definition as it is now was added (not changed since). */
const eventAddedCurrent = computed(() => !!eventResult.value && lastSaved.value === effectiveXml.value + sourceName.value)
/** A check mark only for steps the user has worked through and moved on from with Next (step 3: and added). */
const stepDone = (n) => n < reached.value && n !== step.value && (n !== 3 || eventAddedCurrent.value)
/** Step 3 passed without adding the event definition (or changed after adding): shown with "!" instead of a check. */
const stepSkipped = (n) => n === 3 && n < reached.value && n !== step.value && !eventAddedCurrent.value

function setMode(mode) {
  const p = sel.value
  if (!p) return
  p.mode = mode
  if (mode === 'capture' && p.type === 'word' && (!p.name || p.name === 'value')) p.name = uniqueName(p.name || 'value', p)
}

function uniqueName(base, self) {
  const taken = new Set(captureList.value.filter((p) => p !== self).map((p) => (p.name || '').toLowerCase()))
  let name = base
  for (let i = 2; taken.has(name.toLowerCase()); i++) name = base + i
  return name
}

function partTitle(p) {
  const how = p.mode === 'capture' ? `parameter ${p.name}` : p.mode === 'match' ? 'any value' : 'exact text'
  return `${KIND_LABEL[p.kind] || 'Text'}: ${how}. Click to change.`
}

function exampleValue(p) {
  if (p.valueType !== 'rest') return p.text
  const i = parts.value.indexOf(p)
  return parts.value.slice(i).map((x) => x.text).join('')
}

// ---- regex
const manual = ref(false)
const manualRegex = ref('')
const manualNamesText = ref('')
const useProcess = ref(true)
const generated = computed(() => buildRegex(parts.value))
const regex = computed(() => (manual.value ? manualRegex.value.trim() : generated.value))
const processExpr = computed(() => (useProcess.value && process.value ? `^${escapeLiteral(process.value)}$` : null))
const paramNames = computed(() => (manual.value
  ? manualNamesText.value.split(',').map((s) => s.trim()).filter(Boolean)
  : captureList.value.map((p) => (p.name || '').trim())))

function startManual() {
  if (manual.value) {
    manualRegex.value = generated.value
    manualNamesText.value = captureList.value.map((p) => p.name).join(', ')
  }
}

// ---- test
const test = ref(null)
const testing = ref(false)
const testError = ref(null)

async function runTest() {
  testing.value = true
  testError.value = null
  try {
    const { range, from, to, scope, confirm } = props.reportParams
    const tried = regex.value
    test.value = await testRegex({ regex: tried, sample: message.value, range, from, to, scope, confirm })
    testedRegex.value = tried
  } catch (e) {
    test.value = null
    testError.value = e.message
  } finally {
    testing.value = false
  }
}

const speedClass = computed(() => {
  const max = test.value?.maxMicros ?? 0
  return max < 1000 ? 'ok' : max < 10000 ? 'warn' : 'bad'
})
const fmtMicros = (us) => (us < 1000 ? `${us < 10 ? us.toFixed(1) : Math.round(us)} µs` : `${(us / 1000).toFixed(1)} ms`)

// ---- event definition
const uei = ref('')
const label = ref('')
const severity = ref('Warning')
const logmsg = ref('')
const logmsgTouched = ref(false)
const descr = ref('<p>Syslog message from %nodelabel% (%interface%):</p><p>%parm[syslogmessage]%</p>')
const alarm = ref(false)
const alarmType = ref(1)
const reductionKey = ref('')
const reductionTouched = ref(false)
const problemUei = ref('')
const clearKey = ref('')
const clearTouched = ref(false)
const autoClean = ref(false)

// ---- event source: pick an existing one (one small query when the builder opens) or name a new one
const NEW_SOURCE = '__new__'
const DEFAULT_SOURCE = 'SyslogInsightsEx'
const sources = ref([])
const sourcesLoading = ref(true)
const sourcesError = ref(null)
const sourceChoice = ref('')
const newSourceName = ref(DEFAULT_SOURCE)
const isBuiltIn = (name) => /^opennms\./i.test(name)
const byName = (a, b) => a.name.localeCompare(b.name)
const customSources = computed(() => sources.value.filter((x) => !isBuiltIn(x.name)).sort(byName))
const builtInSources = computed(() => sources.value.filter((x) => isBuiltIn(x.name)).sort(byName))
const sourceGroups = computed(() => [
  { label: 'Your sources', options: customSources.value.map((x) => ({ value: x.name, label: x.name })) },
  { label: 'Built into OpenNMS', options: builtInSources.value.map((x) => ({ value: x.name, label: x.name })) },
  { label: null, options: [{ value: NEW_SOURCE, label: 'New source…' }] }
].filter((g) => g.options.length))
const sourceName = computed(() => (sourceChoice.value === NEW_SOURCE ? newSourceName.value : sourceChoice.value))
const selectedSource = computed(() => sources.value.find((x) => x.name === sourceName.value) || null)
const builtInChosenWarning = computed(() => (sourceChoice.value !== NEW_SOURCE && isBuiltIn(sourceName.value)
  ? `“${sourceName.value}” is a built-in OpenNMS event source. Custom definitions are easier to manage in a separate source.`
  : null))

async function loadSources(select) {
  sourcesLoading.value = true
  sourcesError.value = null
  try {
    sources.value = await listEventSources()
  } catch (e) {
    sources.value = []
    sourcesError.value = e.message
  } finally {
    sourcesLoading.value = false
  }
  const want = select || (sourceChoice.value && sourceChoice.value !== NEW_SOURCE ? sourceChoice.value : DEFAULT_SOURCE)
  sourceChoice.value = sources.value.some((x) => x.name === want) ? want : NEW_SOURCE
}

// ---- resolution: find the problem event and copy its reduction key into the clear key
const problemChoices = ref([])
const problemDef = ref(null) // { uei, sourceName, reductionKey } of the problem event, when found
const problemNote = ref(null)
const showClearHelp = ref(false)
let problemTimer = null

// Only from a complete UEI, so a half-typed search text never ends up in the clear key.
const derivedClearKey = () => (UEI.test(problemUei.value) ? reductionKey.value.replace('%uei%', problemUei.value) : '')
const clearKeyFromProblem = (d) => d.reductionKey.split('%uei%').join(d.uei)

function fillClearKey() {
  if (problemDef.value) clearKey.value = clearKeyFromProblem(problemDef.value)
  clearTouched.value = false
}

async function lookUpProblem(text) {
  problemDef.value = null
  problemNote.value = null
  if (text.length < 4) {
    problemChoices.value = []
    if (!clearTouched.value) clearKey.value = derivedClearKey()
    return
  }
  let found = []
  try {
    found = await searchEventDefinitions(text)
  } catch (e) {
    problemChoices.value = []
    problemNote.value = { kind: 'warn', text: `Failed to search the Event Configuration (${e.message}). Enter the full problem UEI.` }
    if (!clearTouched.value) clearKey.value = derivedClearKey()
    return
  }
  if (text !== problemUei.value) return // the user kept typing
  const withAlarm = found.map((e) => ({ ...e, alarm: alarmDataOf(e.xmlContent) }))
  problemChoices.value = withAlarm.filter((e) => e.alarm?.alarmType === 1 && e.uei !== uei.value)
  const exact = withAlarm.filter((e) => e.uei === text).sort((a, b) => (a.fileOrder ?? 0) - (b.fileOrder ?? 0))
  const def = exact.find((e) => e.alarm?.reductionKey)
  if (def) {
    problemDef.value = { uei: def.uei, sourceName: def.sourceName, reductionKey: def.alarm.reductionKey }
    if (!clearTouched.value) clearKey.value = clearKeyFromProblem(problemDef.value)
    const kind = def.alarm.alarmType === 1 ? 'ok' : 'warn'
    problemNote.value = {
      kind,
      text: `Found in the event source “${def.sourceName}”. Clear key set from its reduction key (${def.alarm.reductionKey}), with %uei% replaced by the problem UEI.`
        + (kind === 'warn' ? ' Note: that event is not marked as a problem alarm (type 1).' : '')
        + (exact.length > 1 ? ` This UEI is defined ${exact.length} times; OpenNMS uses the first, which is the one used here.` : '')
    }
  } else if (exact.length) {
    problemNote.value = { kind: 'warn', text: `This event (in “${exact[0].sourceName}”) does not raise an alarm and cannot be cleared.` }
    if (!clearTouched.value) clearKey.value = derivedClearKey()
  } else {
    if (!clearTouched.value) clearKey.value = derivedClearKey()
    if (UEI.test(text) && !problemChoices.value.some((e) => e.uei.startsWith(text))) {
      problemNote.value = { kind: 'info', text: 'UEI not found in the Event Configuration. The clear key is derived from this event\'s reduction key; verify that it matches the problem\'s reduction key.' }
    }
  }
}

watch(problemUei, (text) => {
  clearTimeout(problemTimer)
  problemTimer = setTimeout(() => lookUpProblem(text), 300)
})
watch(reductionKey, () => {
  if (!problemDef.value && !clearTouched.value) clearKey.value = derivedClearKey()
})

/** Parameters the clear key needs that this event will not have (their %parm[...]% would stay empty). */
const clearKeyParamProblem = computed(() => {
  if (!alarm.value || alarmType.value !== 2) return null
  const have = new Set([...paramNames.value, ...RESERVED].map((n) => n.toLowerCase()))
  const missing = [...clearKey.value.matchAll(/%parm\[([^\]#]+)\]%/g)].map((m) => m[1]).filter((n) => !have.has(n.toLowerCase()))
  if (!missing.length) return null
  return `Clear key references ${missing.map((n) => `%parm[${n}]%`).join(', ')}, which is not a parameter of this definition. `
    + 'The clear key cannot match the problem\'s reduction key. In step 1, define a parameter with the same name.'
})

const labelTouched = ref(false)
/** {placeholders} still in the label: the label is not finished until they are replaced with words. */
const labelPlaceholders = computed(() => [...new Set(label.value.match(/\{[A-Za-z][\w-]*\}/g) || [])])

watch([parts, manual], () => {
  if (!labelTouched.value) label.value = suggestLabel()
  if (!logmsgTouched.value) logmsg.value = suggestLogmsg(parts.value)
  if (!reductionTouched.value) reductionKey.value = suggestReductionKey(parts.value)
}, { deep: true })
watch(alarmType, (t) => {
  if (t === 2 && ['Warning', 'Minor', 'Major', 'Critical'].includes(severity.value)) severity.value = 'Normal'
})

const eventDef = computed(() => ({
  uei: uei.value, label: label.value, descr: descr.value, logmsg: logmsg.value, severity: severity.value,
  alarm: alarm.value, alarmType: alarmType.value, reductionKey: reductionKey.value, clearKey: clearKey.value, autoClean: autoClean.value
}))
const eventXmlText = computed(() => eventXml(eventDef.value))
/** Advanced: the user's own edit of the XML; null while the fields decide it. */
const xmlDraft = ref(null)
/** The XML that is shown, checked, downloaded and added. */
const effectiveXml = computed(() => xmlDraft.value ?? eventXmlText.value)
const eventFileText = computed(() => eventFileFromXml(effectiveXml.value))
function discardXml() {
  xmlDraft.value = null
}
/** The event label in the edited XML, for the {placeholder} check. */
const xmlLabel = computed(() => {
  if (xmlDraft.value === null) return label.value
  try {
    const doc = new DOMParser().parseFromString(xmlDraft.value, 'application/xml')
    return doc.getElementsByTagNameNS('http://xmlns.opennms.org/xsd/eventconf', 'event-label')[0]?.textContent ?? ''
  } catch (e) {
    return ''
  }
})

// Server-side check of the XML (eventconf.xsd + safety rules), debounced; adding needs a passing check of this exact text.
const xmlCheck = ref(null) // { key, ok, problems, error }
const xmlCheckKey = computed(() => `${uei.value}\n${effectiveXml.value}`)
let xmlCheckTimer = null
watch(xmlCheckKey, (key) => {
  clearTimeout(xmlCheckTimer)
  xmlCheckTimer = setTimeout(async () => {
    try {
      const r = await checkEventXml(effectiveXml.value, uei.value)
      if (key === xmlCheckKey.value) xmlCheck.value = { key, ok: r.ok, problems: r.problems || [] }
    } catch (e) {
      if (key === xmlCheckKey.value) xmlCheck.value = { key, ok: false, problems: [], error: e.message }
    }
  }, 400)
}, { immediate: true })
const xmlCheckState = computed(() => {
  const c = xmlCheck.value
  if (!c || c.key !== xmlCheckKey.value) return 'checking'
  if (c.error) return 'failed'
  return c.ok ? 'ok' : 'problems'
})

const eventProblems = computed(() => {
  const p = []
  if (!UEI.test(uei.value)) p.push('UEI must start with uei.opennms.org/ and contain only letters, digits and . _ / -.')
  if (xmlDraft.value === null) {
    if (!label.value.trim()) p.push('Event label is required.')
    else if (labelPlaceholders.value.length) p.push(`Event label contains placeholders: ${labelPlaceholders.value.join(', ')}.`)
    if (!logmsg.value.trim()) p.push('Log message is required.')
  } else {
    const ph = [...new Set(xmlLabel.value.match(/\{[A-Za-z][\w-]*\}/g) || [])]
    if (ph.length) p.push(`Event label in the XML contains placeholders: ${ph.join(', ')}.`)
  }
  if (!sourceName.value) p.push('Event source is required.')
  else if (sourceChoice.value === NEW_SOURCE && !/^[A-Za-z0-9][A-Za-z0-9 ._-]{0,127}$/.test(sourceName.value)) {
    p.push('Source name must start with a letter or digit and contain only letters, digits, spaces and . _ -.')
  } else if (sourceChoice.value === NEW_SOURCE && sources.value.some((x) => x.name.toLowerCase() === sourceName.value.toLowerCase())) {
    p.push(`An event source named “${sourceName.value}” already exists. Select it from the list.`)
  }
  if (lastSaved.value && lastSaved.value === effectiveXml.value + sourceName.value) {
    p.push('This definition has already been added. Modify it to add another definition.')
  }
  if (xmlDraft.value === null && alarm.value && !reductionKey.value.trim()) p.push('Reduction key is required when an alarm is raised.')
  if (xmlDraft.value === null && alarm.value && alarmType.value === 2 && !clearKey.value.trim()) p.push('Clear key is required for a resolution.')
  return p
})

const eventSaving = ref(false)
const eventError = ref(null)
const eventResult = ref(null)
const confirmAdd = ref(false)
const savedSeverity = ref(null) // severity of the definition added in this session, for the check in step 5
const lastSaved = ref('') // XML + source of the last successful add, so a second click cannot add a copy by accident

async function saveEvent() {
  eventSaving.value = true
  eventError.value = null
  eventResult.value = null
  try {
    // Append-only: never updates or deletes anything already in the Event Configuration.
    const xml = effectiveXml.value
    const r = await saveEventDefinition(sourceName.value, xml, uei.value)
    lastSaved.value = xml + sourceName.value
    savedSeverity.value = (xml.match(/<severity>\s*([A-Za-z]+)\s*<\/severity>/) || [])[1] || null
    let copies = 1
    let where = ''
    try {
      const all = await findEventDefinitions(uei.value)
      copies = all.length || 1
      const count = {}
      for (const e of all) count[e.sourceName] = (count[e.sourceName] || 0) + 1
      where = Object.entries(count).map(([n, c]) => (c > 1 ? `${n}: ${c}` : n)).join(', ')
    } catch (e) {
      // Only a hint; the definition itself was added.
    }
    eventResult.value = { ...r, copies, where }
    if (r.sourceCreated) loadSources(r.sourceName)
    loadExistingDefs()
  } catch (e) {
    eventError.value = e.status === 403 || e.status === 401
      ? 'Your user may not change the event configuration. Ask an OpenNMS administrator, or download the XML and send it to them.'
      : e.status === 404
        ? 'This OpenNMS has no Event Configuration API. Syslog Insights Ex needs Horizon 36 or Meridian 2026 or later.'
        : e.message
  } finally {
    eventSaving.value = false
  }
}

// Existing definitions of the UEI, shown before adding another (nothing is changed or deleted).
const existingDefs = ref([])
let existingTimer = null
let existingSeq = 0
async function loadExistingDefs() {
  const u = uei.value
  const seq = ++existingSeq
  if (!UEI.test(u)) {
    existingDefs.value = []
    return
  }
  try {
    const all = await findEventDefinitions(u)
    if (seq === existingSeq) existingDefs.value = orderDefs(all)
  } catch (e) {
    if (seq === existingSeq) existingDefs.value = [] // only a hint
  }
}
watch(uei, () => {
  clearTimeout(existingTimer)
  existingTimer = setTimeout(loadExistingDefs, 400)
}, { immediate: true })
/**
 * Definitions grouped by source, oldest first within a source (OpenNMS loads a source's definitions in that order
 * and uses the first enabled match). When all enabled ones are in one source, the first is marked as the one used.
 */
function orderDefs(list) {
  const bySource = new Map()
  for (const d of list) {
    if (!bySource.has(d.sourceName)) bySource.set(d.sourceName, [])
    bySource.get(d.sourceName).push(d)
  }
  const ordered = [...bySource.values()].flatMap((g) => [...g].sort((a, b) => (a.id ?? 0) - (b.id ?? 0)))
  const enabled = ordered.filter((d) => d.enabled !== false)
  const oneSource = new Set(enabled.map((d) => d.sourceName)).size === 1
  return ordered.map((d) => ({ ...d, used: oneSource && enabled.length > 1 && d === enabled[0] }))
}
const existingEnabled = computed(() => existingDefs.value.filter((d) => d.enabled !== false))
const sourceIdOf = (d) => d.sourceId ?? sources.value.find((x) => x.name === d.sourceName)?.id

// ---- syslogd rule
const fileName = ref('SyslogInsightsEx')
const managedFiles = computed(() => (info.value?.syslogFiles || []).filter((f) => f.managed).map((f) => f.name))
const rule = computed(() => ({ uei: uei.value, regex: regex.value, process: processExpr.value, params: paramNames.value }))
const ruleXmlText = computed(() => ueiMatchXml(rule.value))
const ruleFileText = computed(() => syslogFileXml(rule.value))

const ruleProblems = computed(() => {
  const p = []
  if (!regex.value) p.push('Regular expression is required.')
  if (!UEI.test(uei.value)) p.push('A valid UEI is required (step 3).')
  if (!FILE_NAME.test(fileName.value)) p.push('Rule file name must contain only letters, digits, - and _ (without .syslog.xml).')
  const existing = (info.value?.syslogFiles || []).find((f) => f.name.toLowerCase() === fileName.value.toLowerCase())
  if (existing && !existing.managed) p.push(`syslog/${existing.name}.syslog.xml is not managed by Syslog Insights Ex and cannot be modified. Choose a different file name.`)
  if (test.value && test.value.groupCount !== paramNames.value.length && regex.value === lastTestedRegex.value) {
    p.push('The number of parameter names does not match the number of capture groups.')
  }
  return p.concat(nameProblems.value)
})
const lastTestedRegex = computed(() => (test.value ? testedRegex.value : null))
const testStale = computed(() => !!test.value && testedRegex.value !== regex.value)
const testedRegex = ref('')

const ruleSaving = ref(false)
const ruleError = ref(null)
const ruleResult = ref(null)
/** Rules Syslogd already has for this UEI, shown for confirmation before another one is added. */
const existingRules = ref([])
const identicalRules = ref([])

async function saveRule(confirm = false) {
  ruleSaving.value = true
  ruleError.value = null
  ruleResult.value = null
  identicalRules.value = []
  try {
    ruleResult.value = await installSyslogRule({
      file: fileName.value, uei: uei.value, regex: regex.value, process: processExpr.value || '', param: paramNames.value,
      confirm: confirm ? 'true' : ''
    })
    getDefinitionInfo().then((i) => { info.value = i }).catch(() => {})
  } catch (e) {
    if (e.code === 'existing-rules' && !confirm) {
      existingRules.value = e.body?.rules || []
    } else {
      if (e.code === 'identical-rule') identicalRules.value = (e.body?.rules || []).filter((r) => r.identical)
      ruleError.value = e.message
    }
  } finally {
    ruleSaving.value = false
  }
}

// ---- step 5: test message
const ONMS_SEVERITY_NAMES = { 1: 'Indeterminate', 2: 'Cleared', 3: 'Normal', 4: 'Warning', 5: 'Minor', 6: 'Major', 7: 'Critical' }
const sendPreview = ref(null)
const sendPreviewError = ref(null)
const sendPreviewLoading = ref(false)
const sendBusy = ref(false)
const sendError = ref(null)
const sendResult = ref(null)
const sendCheck = ref(null)
const sendCooldown = ref(0)
let cooldownTimer = null

let sendPreviewSeq = 0
async function loadSendPreview() {
  const eventId = props.group.example?.eventId
  const seq = ++sendPreviewSeq
  sendPreviewError.value = null
  if (!eventId) {
    sendPreview.value = null
    sendPreviewError.value = 'This message has no stored example event, so a test message cannot be built.'
    return
  }
  sendPreviewLoading.value = true
  try {
    const preview = (await testSyslogRule(uei.value, eventId, false)).preview
    if (seq === sendPreviewSeq) sendPreview.value = preview
  } catch (e) {
    if (seq !== sendPreviewSeq) return
    sendPreview.value = null
    sendPreviewError.value = e.message
  } finally {
    if (seq === sendPreviewSeq) sendPreviewLoading.value = false
  }
}

/**
 * Compares the test event with the definition added in step 3 (only if one was added on this page, since the fields
 * otherwise hold suggestions): a different severity, or more than one enabled definition of the UEI, means OpenNMS may
 * have used another definition (it uses the first enabled one).
 */
async function checkDefinitionUsed(event) {
  const expected = event.uei === uei.value ? savedSeverity.value : null
  const got = ONMS_SEVERITY_NAMES[event.severity] || String(event.severity)
  let defs = []
  try {
    defs = orderDefs(await findEventDefinitions(event.uei))
    existingDefs.value = defs
  } catch (e) {
    // only a hint
  }
  const enabled = defs.filter((d) => d.enabled !== false)
  const mismatch = !!expected && got !== expected
  return mismatch || enabled.length > 1 ? { mismatch, expected, got, defs } : null
}

async function sendTest() {
  sendBusy.value = true
  sendError.value = null
  sendResult.value = null
  sendCheck.value = null
  try {
    const r = await testSyslogRule(uei.value, props.group.example?.eventId, true)
    sendCheck.value = r.status === 'received' ? await checkDefinitionUsed(r.event) : null
    sendResult.value = r
    sendPreview.value = r.preview
    startCooldown(10)
  } catch (e) {
    sendError.value = e.message
    if (e.status === 429) startCooldown(Number((e.message.match(/in (\d+) seconds/) || [])[1]) || 10)
  } finally {
    sendBusy.value = false
  }
}

function startCooldown(seconds) {
  clearInterval(cooldownTimer)
  sendCooldown.value = seconds
  cooldownTimer = setInterval(() => {
    sendCooldown.value -= 1
    if (sendCooldown.value <= 0) clearInterval(cooldownTimer)
  }, 1000)
}

// Check the installed rule when step 5 opens (Basic), when the page opens in Advanced, and after installing a rule.
watch(() => [guided.value, step.value], ([g, s]) => { if ((g && s === 5) || (!g && loaded.value && !sendPreview.value)) loadSendPreview() })
watch(ruleResult, (r) => { if (r) loadSendPreview() })
// A different UEI is a different rule: check again once typing stops, and drop the old result.
let sendUeiTimer = null
watch(uei, () => {
  sendResult.value = null
  sendCheck.value = null
  clearTimeout(sendUeiTimer)
  if (loaded.value && (!guided.value || step.value === 5)) sendUeiTimer = setTimeout(loadSendPreview, 600)
})

function confirmExistingRules() {
  existingRules.value = []
  saveRule(true)
}

// ---- start
/**
 * A draft label: the fixed words of the message, with each changing part as a {placeholder} (its parameter name,
 * or {any} for "any value"). The placeholders are flagged in red until the user replaces them with words.
 */
function suggestLabel() {
  let s = ''
  for (const p of activeParts(parts.value)) {
    if (p.mode === 'literal') s += p.text
    else s += p.mode === 'capture' && p.name ? `{${p.name}}` : '{any}'
  }
  s = s.replace(/\s+/g, ' ').trim()
  if (s.length > 100) s = s.slice(0, 100).replace(/\s+\S*$/, '')
  return (process.value ? `${process.value}: ` : '') + s
}

function defaultSeverity() {
  const syslog = props.group.example?.severity || Object.keys(props.group.severities || {})[0]
  const onms = ONMS_SEVERITY[syslog]
  return onms ? onms[0].toUpperCase() + onms.slice(1) : 'Warning'
}

onMounted(async () => {
  window.scrollTo?.(0, 0)
  getDefinitionInfo().then((i) => { info.value = i }).catch(() => {})
  const sourcesReady = loadSources()
  try {
    const t = await getTokens(message.value)
    parts.value = t.segments.map((s) => ({
      ...s,
      mode: s.type === 'var' ? (s.capture ? 'capture' : 'match') : 'literal',
      valueType: 'suggested',
      customRegex: s.regex || ''
    }))
    uei.value = suggestUei(message.value, process.value)
    label.value = suggestLabel()
    severity.value = defaultSeverity()
    logmsg.value = suggestLogmsg(parts.value)
    reductionKey.value = suggestReductionKey(parts.value)
    selected.value = parts.value.findIndex((p) => p.type === 'var')
    loading.value = false
    runTest()
    // The suggestions above settle over a tick or two (watchers); "unchanged" means unchanged from then.
    await sourcesReady
    await nextTick()
    await nextTick()
    baseline.value = snapshot.value
    loaded.value = true
    attach()
    if (!guided.value) loadSendPreview()
  } catch (e) {
    loadError.value = e.message
    loading.value = false
  }
})

// ---- leaving with unsaved work: warn first (tab close/reload, browser Back, Back to the report, other links)
const root = ref(null)
const loaded = ref(false)
const baseline = ref('')
const leaving = ref(null) // { kind: 'close' | 'back' | 'link', link }
const snapshot = computed(() => JSON.stringify([
  parts.value.map((p) => [p.mode, p.name, p.valueType, p.customRegex]), manual.value, manualRegex.value, manualNamesText.value,
  useProcess.value, uei.value, label.value, severity.value, logmsg.value, descr.value, alarm.value, alarmType.value,
  reductionKey.value, problemUei.value, clearKey.value, autoClean.value, sourceChoice.value, newSourceName.value, fileName.value,
  xmlDraft.value
]))
/** Changed since the builder opened, and not yet both added and installed. */
const dirty = computed(() => loaded.value && snapshot.value !== baseline.value)
watch(() => !!(eventResult.value && ruleResult.value), (done) => { if (done) baseline.value = snapshot.value })

function onBeforeUnload(e) {
  if (!dirty.value) return
  e.preventDefault()
  e.returnValue = '' // browsers show their own "Leave site?" text
}

// Browser Back: an extra history entry (same address) makes Back land here first instead of leaving the page.
const SENTINEL = 'syslogInsightsExBuilder'
function pushSentinel() {
  history.pushState({ ...(history.state || {}), [SENTINEL]: true }, '')
}
function onPopState() {
  if (dirty.value) {
    pushSentinel() // stay; ask first
    leaving.value = { kind: 'back' }
  } else {
    detach()
    emit('close')
  }
}

// Links elsewhere in OpenNMS (menu, header): ask before following them.
function onDocumentClick(e) {
  if (!dirty.value || e.defaultPrevented || e.button !== 0 || e.metaKey || e.ctrlKey || e.shiftKey || e.altKey) return
  const a = e.target.closest?.('a[href]')
  if (!a || a.target === '_blank' || a.hasAttribute('download') || root.value?.contains(a)) return
  e.preventDefault()
  e.stopImmediatePropagation()
  leaving.value = { kind: 'link', link: a }
}

let attached = false
function attach() {
  if (attached) return
  attached = true
  window.addEventListener('beforeunload', onBeforeUnload)
  window.addEventListener('popstate', onPopState)
  document.addEventListener('click', onDocumentClick, true)
  pushSentinel()
}
function detach() {
  if (!attached) return
  attached = false
  window.removeEventListener('beforeunload', onBeforeUnload)
  window.removeEventListener('popstate', onPopState)
  document.removeEventListener('click', onDocumentClick, true)
}
function doClose() {
  const ours = history.state?.[SENTINEL]
  detach()
  if (ours) history.back() // take our extra history entry away again
  emit('close')
}
function requestClose() {
  if (dirty.value) leaving.value = { kind: 'close' }
  else doClose()
}
function confirmLeave() {
  const l = leaving.value
  leaving.value = null
  if (l?.kind === 'link') {
    detach()
    l.link.click()
  } else {
    doClose()
  }
}
onUnmounted(() => {
  detach()
  clearTimeout(problemTimer)
  clearTimeout(xmlCheckTimer)
  clearInterval(cooldownTimer)
})

defineExpose({ download })
</script>
