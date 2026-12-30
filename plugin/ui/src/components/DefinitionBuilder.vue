<template>
  <div class="sx-builder" :class="guided ? 'guided' : 'all'">
    <header class="sx-header">
      <div>
        <button class="sx-back" type="button" @click="emit('close')">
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
      <div><strong>Could not prepare the builder</strong>{{ loadError }}</div>
    </div>
    <div v-if="loading" class="sx-loading"><div class="sx-spinner" aria-hidden="true"></div><span>Reading the message…</span></div>

    <template v-else-if="parts.length">
      <nav v-if="guided" class="sx-stepper" aria-label="Steps">
        <div class="steps">
        <div class="track" aria-hidden="true"><div class="fill" :style="{ width: `${((step - 1) / (STEPS.length - 1)) * 100}%` }"></div></div>
        <ol>
          <li
            v-for="(t, i) in STEPS"
            :key="t"
            :class="{ current: step === i + 1, done: stepDone(i + 1), locked: i + 1 > reached }"
          >
            <button
              type="button"
              :aria-current="step === i + 1 ? 'step' : null"
              :disabled="i + 1 > reached"
              :title="i + 1 > reached ? 'Finish the steps before this one first' : ''"
              @click="goTo(i + 1)"
            >
              <span class="dot" aria-hidden="true">
                <svg v-if="stepDone(i + 1) && step !== i + 1" viewBox="0 0 24 24"><path fill="currentColor" d="M9 16.17 4.83 12l-1.42 1.41L9 19 21 7l-1.41-1.41z" /></svg>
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
            <label v-if="sel.mode !== 'literal'" class="sx-field">
              <span>Matches</span>
              <select v-model="sel.valueType">
                <option v-for="t in VALUE_TYPES" :key="t.key" :value="t.key">
                  {{ t.key === 'suggested' ? `${KIND_LABEL[sel.kind] || 'Suggested'} (suggested)` : t.label }}
                </option>
              </select>
            </label>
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
              Parameter <b>{{ removed.name }}</b> removed. <code>{{ removed.part.text }}</code> is now exact text, so the rule
              only matches messages with exactly this value.
            </span>
            <button class="sx-btn small" type="button" @click="allowAny">Allow any value</button>
            <button class="sx-btn small" type="button" @click="undoRemove">Undo</button>
          </div>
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
        <p v-else class="hint small">No parameters yet: the event will carry only what Syslogd adds itself (the message text, process, severity and so on).</p>
        <ul v-if="nameProblems.length" class="sx-problems"><li v-for="n in nameProblems" :key="n">{{ n }}</li></ul>
        <p v-if="captureList.length" class="sx-name-note">
          <strong>About names:</strong> pick names that say what the value is, so you and your team recognize them
          later in log messages, alarms and notifications (<code>destinationPort</code>, not <code>value2</code>).
          A name only has to be unique within this definition: each event carries the parameters of the one rule
          that matched it, so reusing a name such as <code>sourceIp</code> in another definition is safe.
          Syslogd's own names (<code>hostname</code>, <code>process</code>, <code>group1</code>, …) are taken.
        </p>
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

        <div v-if="testError" class="sx-banner error" role="alert"><div><strong>Test failed</strong>{{ testError }}</div></div>
        <div v-if="test" class="sx-test">
          <div v-if="testStale" class="sx-removed stale" role="status">
            <span>The expression changed since this test, so these results are out of date.</span>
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
                ({{ fmtNumber(test.outsideMatchedEvents) }} events). Those would get this event too.
              </template>
              <template v-else>matches nothing outside this row.</template>
            </li>
            <li :class="speedClass">
              <b>Speed:</b> {{ fmtMicros(test.avgMicros) }} per message on average, slowest {{ fmtMicros(test.maxMicros) }}
              ({{ fmtNumber(test.messagesChecked) }} distinct messages checked).
            </li>
            <li v-if="test.stopped" class="bad"><b>Stopped:</b> {{ test.stopReason }}</li>
            <li v-if="!testStale && test.groupCount !== paramNames.length" class="bad">
              <b>Parameters:</b> the expression has {{ test.groupCount }} capture group(s) but {{ paramNames.length }} parameter name(s).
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
        <div class="sx-form">
          <label class="sx-field wide">
            <span>UEI</span>
            <input v-model.trim="uei" type="text" spellcheck="false" class="mono" />
          </label>
          <label class="sx-field wide">
            <span>Event label</span>
            <input v-model="label" type="text" />
          </label>
          <label class="sx-field">
            <span>Severity</span>
            <select v-model="severity"><option v-for="s in SEVERITIES" :key="s">{{ s }}</option></select>
          </label>
          <label class="sx-field wide">
            <span>Log message <em class="muted">(shown in event lists; %parm[name]% inserts a parameter)</em></span>
            <input v-model="logmsg" type="text" spellcheck="false" @input="logmsgTouched = true" />
          </label>
          <label class="sx-field wide">
            <span>Description</span>
            <textarea v-model="descr" rows="2"></textarea>
          </label>
        </div>

        <label class="sx-switch">
          <input v-model="alarm" type="checkbox" />
          <span class="track" aria-hidden="true"></span>
          Raise an alarm
        </label>
        <div v-if="alarm" class="sx-form alarm">
          <label class="sx-field">
            <span>Alarm type</span>
            <select v-model.number="alarmType"><option v-for="t in ALARM_TYPES" :key="t.value" :value="t.value">{{ t.label }}</option></select>
          </label>
          <p class="hint small wide">{{ ALARM_TYPES.find((t) => t.value === alarmType).help }}</p>
          <label class="sx-field wide">
            <span>Reduction key <em class="muted">(events with the same key update one alarm)</em></span>
            <input v-model="reductionKey" type="text" spellcheck="false" class="mono" @input="reductionTouched = true" />
          </label>
          <template v-if="alarmType === 2">
            <label class="sx-field wide">
              <span>UEI of the problem event this clears</span>
              <input v-model.trim="problemUei" type="text" spellcheck="false" class="mono" placeholder="uei.opennms.org/syslog/custom/…" />
            </label>
            <label class="sx-field wide">
              <span>Clear key <em class="muted">(must equal the problem alarm's reduction key)</em></span>
              <input v-model="clearKey" type="text" spellcheck="false" class="mono" @input="clearTouched = true" />
            </label>
          </template>
          <label class="sx-check wide"><input v-model="autoClean" type="checkbox" /> Auto-clean (keep only the latest event on the alarm)</label>
        </div>

        <details class="sx-xml">
          <summary>Event XML</summary>
          <pre class="mono">{{ eventXmlText }}</pre>
        </details>

        <div class="row actions">
          <label class="sx-field">
            <span>Event source</span>
            <input v-model.trim="sourceName" type="text" spellcheck="false" />
          </label>
          <button
            class="sx-btn primary"
            type="button"
            :disabled="!!eventProblems.length || eventSaving || !info?.admin"
            :title="info?.admin ? '' : 'Only OpenNMS administrators (ROLE_ADMIN) can change the event configuration'"
            @click="saveEvent"
          >
            {{ eventSaving ? 'Saving…' : 'Add to Event Configuration' }}
          </button>
          <CopyButton :text="eventXmlText" what="event XML" />
          <button class="sx-btn" type="button" :disabled="!!eventProblems.length" @click="download(`${sourceName || 'events'}.events.xml`, eventFileText)">Download</button>
        </div>
        <ul v-if="eventProblems.length" class="sx-problems"><li v-for="p in eventProblems" :key="p">{{ p }}</li></ul>
        <p v-if="info && !info.admin" class="hint small">
          Adding event definitions needs the OpenNMS admin role (ROLE_ADMIN). You can still copy or download the XML and send it to an administrator.
        </p>
        <div v-if="eventError" class="sx-banner error" role="alert"><div><strong>Not saved</strong>{{ eventError }}</div></div>
        <div v-if="eventResult" class="sx-banner ok" role="status">
          <div>
            <strong>{{ eventResult.replaced ? 'Event definition updated' : 'Event definition added' }}</strong>
            Saved in the event source “{{ sourceName }}”{{ eventResult.sourceCreated ? ', which was created for it' : '' }}. OpenNMS uses it right away.
            <a :href="eventConfigUrl()" target="_top">Open Event Configuration</a>
            <template v-if="eventResult.elsewhere.length">
              <br />Note: this UEI is also defined in {{ eventResult.elsewhere.join(', ') }}; OpenNMS uses the first definition in source order.
            </template>
          </div>
        </div>
      </section>

      <!-- 4. syslogd rule -->
      <section v-show="!guided || step === 4" class="sx-card sx-step">
        <h2><span class="n">4</span>Syslogd rule</h2>
        <p class="hint">
          Syslogd checks each incoming message against its rules and gives the first match this UEI instead of a generic
          one. Add the event definition first, so the new events have a label and severity from the start.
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
            :title="info?.admin ? '' : 'Only OpenNMS administrators can change the Syslogd configuration'"
            @click="saveRule"
          >
            {{ ruleSaving ? 'Installing and reloading…' : 'Install on this server' }}
          </button>
          <CopyButton :text="ruleXmlText" what="Syslogd rule" />
          <button class="sx-btn" type="button" :disabled="!!ruleProblems.length" @click="download(`${fileName || 'custom'}.syslog.xml`, ruleFileText)">Download</button>
        </div>
        <ul v-if="ruleProblems.length" class="sx-problems"><li v-for="p in ruleProblems" :key="p">{{ p }}</li></ul>
        <p v-if="info && !info.admin" class="hint small">
          Installing needs the OpenNMS admin role (ROLE_ADMIN). You can still copy or download the rule and send it to an administrator.
        </p>
        <p class="hint small">
          By hand: save the file as <code>etc/syslog/{{ fileName || 'custom' }}.syslog.xml</code>, add
          <code>&lt;import-file&gt;syslog/{{ fileName || 'custom' }}.syslog.xml&lt;/import-file&gt;</code> to
          <code>syslogd-configuration.xml</code>, then reload Syslogd:
          <code>send-event.pl -p 'daemonName Syslogd' uei.opennms.org/internal/reloadDaemonConfig</code>
        </p>
        <div v-if="ruleError" class="sx-banner error" role="alert"><div><strong>Not installed</strong>{{ ruleError }}</div></div>
        <div v-if="ruleResult" class="sx-banner" :class="ruleResult.reload === 'ok' ? 'ok' : 'caution'" role="status">
          <div>
            <strong>{{ ruleResult.ruleReplaced ? 'Rule updated' : 'Rule installed' }}</strong>
            {{ ruleResult.fileCreated ? 'Created' : 'Updated' }} <code>etc/{{ ruleResult.file }}</code>{{ ruleResult.importAdded ? ' and imported it from syslogd-configuration.xml' : '' }}.
            {{ ruleResult.reloadMessage }}
            <br /><span class="muted small">Previous versions were saved in <code>etc/{{ ruleResult.backupDir }}</code>.</span>
          </div>
        </div>
      </section>

      <div v-if="guided" class="sx-step-nav">
        <button v-if="step > 1" class="sx-btn" type="button" @click="goTo(step - 1)">← Back: {{ STEPS[step - 2] }}</button>
        <span class="spacer"></span>
        <button v-if="step < STEPS.length" class="sx-btn primary" type="button" @click="goTo(step + 1)">Next: {{ STEPS[step] }} →</button>
        <button v-else class="sx-btn" type="button" @click="emit('close')">Finish and go back to the report</button>
      </div>
    </template>
  </div>
</template>

<script setup>
import { computed, onMounted, ref, watch } from 'vue'
import CopyButton from './CopyButton.vue'
import { eventConfigUrl, findEventDefinitions, getDefinitionInfo, getTokens, installSyslogRule, saveEventDefinition, testRegex } from '../api'
import { fmtNumber, ONMS_SEVERITY } from '../format'
import {
  ALARM_TYPES, FILE_NAME, KIND_LABEL, SEVERITIES, UEI, VALUE_TYPES,
  buildRegex, regexPieces, captures, checkNames, download, escapeLiteral, eventFileXml, eventXml, partRegex, restIndex,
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
const STEPS = ['Pick the parts', 'Check and test', 'Event definition', 'Syslogd rule']
const VIEW_KEY = 'syslogInsightsEx.builderView'
const readView = () => { try { return localStorage.getItem(VIEW_KEY) } catch (e) { return null } }
const guided = ref(!['advanced', 'all'].includes(readView()))
const step = ref(1)
const reached = ref(1) // the furthest step reached with Next; later steps cannot be opened yet
function setView(v) {
  guided.value = v === 'basic'
  try { localStorage.setItem(VIEW_KEY, v) } catch (e) { /* private mode */ }
}
function goTo(n) {
  if (n > reached.value + 1) return
  step.value = n
  reached.value = Math.max(reached.value, n)
  if (n === 2 && regex.value && !testing.value && testedRegex.value !== regex.value) runTest()
  window.scrollTo?.(0, 0)
}
/** A check mark only for steps the user has worked through and moved on from with Next. */
const stepDone = (n) => n < reached.value && n !== step.value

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
const sourceName = ref('SyslogInsightsEx')

watch([parts, manual], () => {
  if (!logmsgTouched.value) logmsg.value = suggestLogmsg(parts.value)
  if (!reductionTouched.value) reductionKey.value = suggestReductionKey(parts.value)
}, { deep: true })
watch([problemUei, reductionKey], () => {
  if (!clearTouched.value) clearKey.value = problemUei.value ? reductionKey.value.replace('%uei%', problemUei.value) : ''
})
watch(alarmType, (t) => {
  if (t === 2 && ['Warning', 'Minor', 'Major', 'Critical'].includes(severity.value)) severity.value = 'Normal'
})

const eventDef = computed(() => ({
  uei: uei.value, label: label.value, descr: descr.value, logmsg: logmsg.value, severity: severity.value,
  alarm: alarm.value, alarmType: alarmType.value, reductionKey: reductionKey.value, clearKey: clearKey.value, autoClean: autoClean.value
}))
const eventXmlText = computed(() => eventXml(eventDef.value))
const eventFileText = computed(() => eventFileXml(eventDef.value))

const eventProblems = computed(() => {
  const p = []
  if (!UEI.test(uei.value)) p.push('The UEI must start with uei.opennms.org/ and use only letters, digits and . _ / -')
  if (!label.value.trim()) p.push('Give the event a label.')
  if (!logmsg.value.trim()) p.push('Give the event a log message.')
  if (!sourceName.value) p.push('Name the event source.')
  if (alarm.value && !reductionKey.value.trim()) p.push('An alarm needs a reduction key.')
  if (alarm.value && alarmType.value === 2 && !clearKey.value.trim()) p.push('A resolution needs the clear key of the problem it clears.')
  return p
})

const eventSaving = ref(false)
const eventError = ref(null)
const eventResult = ref(null)

async function saveEvent() {
  eventSaving.value = true
  eventError.value = null
  eventResult.value = null
  try {
    const r = await saveEventDefinition(sourceName.value, uei.value, eventXmlText.value)
    let elsewhere = []
    try {
      elsewhere = [...new Set((await findEventDefinitions(uei.value)).map((e) => e.sourceName).filter((n) => n && n !== sourceName.value))]
    } catch (e) {
      // Only a hint; the definition itself was saved.
    }
    eventResult.value = { ...r, elsewhere }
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

// ---- syslogd rule
const fileName = ref('SyslogInsightsEx')
const managedFiles = computed(() => (info.value?.syslogFiles || []).filter((f) => f.managed).map((f) => f.name))
const rule = computed(() => ({ uei: uei.value, regex: regex.value, process: processExpr.value, params: paramNames.value }))
const ruleXmlText = computed(() => ueiMatchXml(rule.value))
const ruleFileText = computed(() => syslogFileXml(rule.value))

const ruleProblems = computed(() => {
  const p = []
  if (!regex.value) p.push('The regular expression is empty.')
  if (!UEI.test(uei.value)) p.push('Set a valid UEI in the event definition (step 3).')
  if (!FILE_NAME.test(fileName.value)) p.push('Use a rule file name of letters, digits, - and _ (without .syslog.xml).')
  const existing = (info.value?.syslogFiles || []).find((f) => f.name.toLowerCase() === fileName.value.toLowerCase())
  if (existing && !existing.managed) p.push(`syslog/${existing.name}.syslog.xml was not created by Syslog Insights Ex and will not be changed; choose another name.`)
  if (test.value && test.value.groupCount !== paramNames.value.length && regex.value === lastTestedRegex.value) {
    p.push('The number of parameter names does not match the capture groups.')
  }
  return p.concat(nameProblems.value)
})
const lastTestedRegex = computed(() => (test.value ? testedRegex.value : null))
const testStale = computed(() => !!test.value && testedRegex.value !== regex.value)
const testedRegex = ref('')

const ruleSaving = ref(false)
const ruleError = ref(null)
const ruleResult = ref(null)

async function saveRule() {
  ruleSaving.value = true
  ruleError.value = null
  ruleResult.value = null
  try {
    ruleResult.value = await installSyslogRule({
      file: fileName.value, uei: uei.value, regex: regex.value, process: processExpr.value || '', param: paramNames.value
    })
    getDefinitionInfo().then((i) => { info.value = i }).catch(() => {})
  } catch (e) {
    ruleError.value = e.message
  } finally {
    ruleSaving.value = false
  }
}

// ---- start
function suggestLabel() {
  let s = ''
  for (const p of parts.value) s += p.mode === 'literal' ? p.text : '…'
  s = s.replace(/\s+/g, ' ').trim()
  if (s.length > 80) s = s.slice(0, 79) + '…'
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
  } catch (e) {
    loadError.value = e.message
    loading.value = false
  }
})

defineExpose({ download })
</script>
