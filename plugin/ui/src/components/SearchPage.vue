<template>
  <div class="sx-search">
    <header class="sx-header">
      <div>
        <button class="sx-back" type="button" @click="emit('back', { range, scope })">
          <svg viewBox="0 0 24 24" aria-hidden="true"><path fill="currentColor" d="M20 11H7.83l5.59-5.59L12 4l-8 8 8 8 1.41-1.41L7.83 13H20v-2z" /></svg>
          Back to the report
        </button>
        <h1>Search Syslog Messages</h1>
        <p>{{ productName }}: find stored syslog messages by full text or by any part of a message.</p>
      </div>
    </header>

    <section class="sx-card sx-search-form">
      <p class="hint">
        Paste a complete syslog message or part of one, such as an interface name, IP address, host name or keyword.
        Exact matches are listed first, followed by messages that contain the text, messages with the same pattern but
        different values, and messages that contain all or some of the words. A node label also returns the messages
        from that node; for senders that are not nodes, use the IP address.
      </p>
      <div class="sx-examples">
        <span class="muted small">Examples:</span>
        <button v-for="ex in EXAMPLES" :key="ex" type="button" class="sx-example" title="Search for this example" @click="useExample(ex)">{{ ex }}</button>
      </div>
      <form class="sx-search-row" @submit.prevent="run()">
        <label for="sx-search-text" class="visually-hidden">Search text</label>
        <textarea
          id="sx-search-text"
          ref="input"
          v-model="text"
          class="mono"
          rows="2"
          spellcheck="false"
          placeholder="Paste a syslog message, or part of one"
          @keydown.enter.exact.prevent="run()"
        ></textarea>
        <button class="sx-btn primary" type="submit" :disabled="loading || !text.trim()">
          <svg viewBox="0 0 24 24" aria-hidden="true"><path fill="currentColor" d="M15.5 14h-.79l-.28-.27A6.47 6.47 0 0016 9.5 6.5 6.5 0 109.5 16c1.61 0 3.09-.59 4.23-1.57l.27.28v.79l5 4.99L20.49 19l-4.99-5zm-6 0C7.01 14 5 11.99 5 9.5S7.01 5 9.5 5 14 7.01 14 9.5 11.99 14 9.5 14z" /></svg>
          {{ loading ? 'Searching…' : 'Search' }}
        </button>
      </form>
      <div class="sx-search-options">
        <div class="sx-segmented" role="group" aria-label="Time range">
          <button v-for="r in RANGES" :key="r.key" type="button" :aria-pressed="range === r.key" :title="r.title" @click="setRange(r.key)">{{ r.label }}</button>
        </div>
        <span id="sx-search-scope-label" class="visually-hidden">Events</span>
        <SelectMenu
          class="toolbar scope"
          labelledby="sx-search-scope-label"
          :model-value="scope"
          :groups="[{ options: [{ value: 'all', label: 'All syslogd events' }, { value: 'generic', label: 'Generic events' }] }]"
          @update:model-value="(v) => { scope = v; rerun() }"
        />
      </div>
    </section>

    <div v-if="error" class="sx-banner error" role="alert">
      <div><strong>{{ error.title }}</strong> {{ error.message }}</div>
    </div>

    <section v-if="result" class="sx-card" aria-live="polite">
      <div class="sx-search-summary">
        <template v-if="result.matched">
          <b>{{ fmtNumber(result.matched) }}</b> matching message{{ result.matched === 1 ? '' : 's' }}
          <template v-if="result.hits.length < result.matched"> (first {{ fmtNumber(result.hits.length) }} shown)</template>
        </template>
        <template v-else>No matching messages</template>
        <span class="muted">
          · {{ fmtNumber(result.messagesSearched) }} distinct messages searched,
          {{ scope === 'all' ? 'all syslogd events' : 'generic events' }}, {{ fmtDateTime(result.query.from) }} – {{ fmtDateTime(result.query.to) }}
        </span>
      </div>
      <div v-if="result.truncated" class="sx-banner caution" role="status">
        <div><strong>Partial data</strong> The time range reached the row limit; older messages may be missing. Select a shorter time range.</div>
      </div>

      <div v-if="result.hits.length" class="sx-table-wrap">
        <table class="sx-table sx-search-results">
          <thead>
            <tr>
              <th>Match</th>
              <th>Message</th>
              <th class="num">Events</th>
              <th>Nodes</th>
              <th>Severity</th>
              <th>Last seen</th>
              <th><span class="visually-hidden">Copy</span></th>
            </tr>
          </thead>
          <tbody>
            <tr v-for="(h, i) in result.hits" :key="i">
              <td><span class="sx-match" :class="h.match" :title="MATCH[h.match]?.help">{{ MATCH[h.match]?.label || h.match }}</span></td>
              <td class="msg">
                <div class="mono line">
                  <template v-for="(seg, j) in highlight(h.message, h.match)" :key="j"><mark v-if="seg.hit">{{ seg.text }}</mark><template v-else>{{ seg.text }}</template></template>
                </div>
              </td>
              <td class="num">{{ fmtNumber(h.count) }}</td>
              <td class="nodes">
                <template v-for="(s, j) in h.topSources" :key="s.key">
                  <a v-if="s.nodeId" :href="nodeUrl(s.nodeId)" target="_blank" rel="noopener">{{ s.label }}</a><span v-else>{{ s.label }}</span>
                  <span class="muted"> ({{ fmtNumber(s.count) }})</span>{{ j < h.topSources.length - 1 ? ', ' : '' }}
                </template>
                <span v-if="h.sources > h.topSources.length" class="muted"> and {{ h.sources - h.topSources.length }} more</span>
              </td>
              <td>
                <div class="sx-sevs">
                  <span v-for="(n, sev) in h.severities" :key="sev" class="sx-sev" :class="ONMS_SEVERITY[sev] || 'other'" :title="`${fmtNumber(n)} ${sev}`"><i></i>{{ sev }}</span>
                  <span v-if="Object.keys(h.otherUeis).length" class="sx-sev other" :title="Object.keys(h.otherUeis).join('\n')">
                    <i></i>{{ Object.keys(h.otherUeis).length }} other UEI{{ Object.keys(h.otherUeis).length > 1 ? 's' : '' }}
                  </span>
                </div>
              </td>
              <td class="muted" :title="fmtDateTime(h.lastSeen)" style="white-space: nowrap">{{ fmtAgo(h.lastSeen) }}</td>
              <td class="copy"><CopyButton :text="h.message" what="message" /></td>
            </tr>
          </tbody>
        </table>
      </div>
      <div v-else class="sx-empty">
        <p>
          No stored message matches the search text in this time range. Select a longer time range, set Events to
          “All syslogd events”, or search for a shorter part of the message.
        </p>
      </div>
    </section>
  </div>
</template>

<script setup>
import { nextTick, onMounted, ref } from 'vue'
import CopyButton from './CopyButton.vue'
import SelectMenu from './SelectMenu.vue'
import { ApiError, nodeUrl, searchMessages } from '../api'
import { fmtAgo, fmtDateTime, fmtNumber, ONMS_SEVERITY } from '../format'

/** back: open the report in this window, with the search page's time range and scope. */
const emit = defineEmits(['back'])
const props = defineProps({
  productName: { type: String, required: true },
  initial: { type: Object, default: () => ({}) }
})

const RANGES = [
  { key: '1h', label: '1h', title: 'Last hour' },
  { key: '24h', label: '24h', title: 'Last 24 hours' },
  { key: '7d', label: '7d', title: 'Last 7 days' },
  { key: '30d', label: '30d', title: 'Last 30 days' }
]
const EXAMPLES = [
  '%LINK-3-UPDOWN: Interface GigabitEthernet1/0/21, changed state to up',
  'GigabitEthernet1/0/21',
  '10.102.30.147',
  'denied tcp'
]
const MATCH = {
  exact: { label: 'Exact', help: 'The message is identical to the search text (case and repeated spaces are ignored).' },
  contains: { label: 'Contains', help: 'The message contains the search text.' },
  within: { label: 'In text', help: 'The whole message appears in the search text, for example a message pasted with its syslog header.' },
  pattern: { label: 'Same pattern', help: 'The same message with different values (IP addresses, interfaces, numbers).' },
  'all-words': { label: 'All words', help: 'The message contains every word of the search text, in any order.' },
  'some-words': { label: 'Some words', help: 'The message contains at least half of the words of the search text.' },
  sender: { label: 'Sender', help: 'The message was sent by the node with this label, or by a sender (not a node) with this IP address.' }
}

const text = ref(props.initial.q || '')
const range = ref(RANGES.some((r) => r.key === props.initial.range) ? props.initial.range : '24h')
const scope = ref(props.initial.scope === 'generic' ? 'generic' : 'all')
const result = ref(null)
const loading = ref(false)
const error = ref(null)
const input = ref(null)

async function run() {
  const q = text.value.trim()
  if (!q || loading.value) return
  loading.value = true
  error.value = null
  try {
    result.value = await searchMessages({ q, range: range.value, scope: scope.value, limit: 100 })
  } catch (e) {
    result.value = null
    error.value = describe(e)
  } finally {
    loading.value = false
  }
}

function rerun() {
  if (result.value) run()
}

function setRange(key) {
  range.value = key
  rerun()
}

function useExample(ex) {
  text.value = ex
  run()
}

function describe(e) {
  if (!(e instanceof ApiError)) return { title: 'Failed to connect to OpenNMS', message: String(e.message || e) }
  if (e.code === 'busy') return { title: 'A report is already running', message: 'Only one database query can run at a time. Try again shortly.' }
  if (e.code === 'timeout') return { title: 'Query timed out', message: e.message }
  if (e.status === 401 || e.status === 403) return { title: 'Access denied', message: 'The session may have expired. Reload the page and log in again.' }
  return { title: 'Search failed', message: e.message }
}

/** Splits a message into plain and highlighted segments: the whole search text, or else each of its words. */
function highlight(message, match) {
  const words = match === 'exact' || match === 'contains' ? [result.value.query.text] : (result.value.words || [])
  const terms = words.map((w) => w.replace(/\s+/g, ' ').trim()).filter((w) => w.length >= 2)
  if (!terms.length || match === 'sender' || match === 'pattern' || match === 'within') return [{ text: message, hit: false }]
  const esc = terms.sort((a, b) => b.length - a.length).map((t) => t.replace(/[.*+?^${}()|[\]\\]/g, '\\$&').replace(/ /g, '\\s+'))
  const re = new RegExp(`(${esc.join('|')})`, 'gi')
  // split() with one capturing group alternates: text, match, text, match, …
  return message.split(re).map((s, i) => ({ text: s, hit: i % 2 === 1 })).filter((x) => x.text !== '')
}

onMounted(async () => {
  await nextTick()
  input.value?.focus()
  if (text.value.trim()) run()
})
</script>
