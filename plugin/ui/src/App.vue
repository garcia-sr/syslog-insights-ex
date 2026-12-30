<template>
  <div class="si">
    <header class="si-header">
      <div>
        <h1>Syslog Insights</h1>
        <p>Generic syslog events, grouped by message, noisiest first.</p>
      </div>
      <div ref="exportMenu" class="si-menu">
        <button
          class="si-btn icon"
          type="button"
          :disabled="!canExport"
          aria-haspopup="menu"
          :aria-expanded="exportOpen"
          title="Export this report"
          aria-label="Export this report"
          @click="exportOpen = !exportOpen"
        >
          <svg viewBox="0 0 24 24" aria-hidden="true"><path fill="currentColor" d="M5 20h14v-2H5v2zM19 9h-4V3H9v6H5l7 7 7-7z" /></svg>
          <svg class="caret" viewBox="0 0 24 24" aria-hidden="true"><path fill="currentColor" d="M7 10l5 5 5-5z" /></svg>
        </button>
        <div v-if="exportOpen" class="si-menu-list" role="menu" @keydown.esc="exportOpen = false">
          <a role="menuitem" :href="exportUrl('xlsx', lastParams)" @click="exportOpen = false">
            Excel <span class="muted">.xlsx</span>
          </a>
          <a role="menuitem" :href="exportUrl('csv', lastParams)" @click="exportOpen = false">
            CSV <span class="muted">.csv</span>
          </a>
        </div>
      </div>
    </header>

    <section v-if="report && report.totals.events > 0" class="si-card si-summary" aria-label="Totals">
      <div class="si-stat" :title="rangeText">
        <span class="value">{{ fmtCompact(report.totals.events) }}</span><span class="label">syslog events</span>
      </div>
      <div class="si-stat" title="Different message texts">
        <span class="value">{{ fmtCompact(report.totals.distinctMessages) }}</span><span class="label">distinct messages</span>
      </div>
      <div v-if="masked" class="si-stat" title="After grouping similar messages">
        <span class="value">{{ fmtCompact(report.totals.groups) }}</span><span class="label">patterns</span>
      </div>
      <div class="si-stat" title="Nodes, plus senders OpenNMS couldn't match to a node">
        <span class="value">{{ fmtCompact(report.totals.sources) }}</span><span class="label">sending nodes</span>
      </div>
      <div class="si-stat" :title="`Share of all syslog events covered by the top ${report.groups.length} rows`">
        <span class="value">{{ fmtPercent(topShare) }}</span><span class="label">in top {{ report.groups.length }}</span>
      </div>
      <div class="meta" :title="report.totals.cached ? `Results are reused for up to ${Math.round((info?.cacheTtlSeconds ?? 300) / 60)} minutes to spare the database` : ''">
        {{ fmtDateTime(report.query.from) }} – {{ fmtDateTime(report.query.to) }}
        <br />
        {{ report.totals.cached ? `Cached, queried ${fmtAgo(report.query.to)}` : `Query took ${fmtDuration(report.totals.queryMs)}` }}
      </div>
    </section>

    <div v-if="error" class="si-banner error" role="alert">
      <svg viewBox="0 0 24 24" aria-hidden="true"><path fill="var(--si-sev-critical)" d="M12 2a10 10 0 100 20 10 10 0 000-20zm1 15h-2v-2h2v2zm0-4h-2V7h2v6z" /></svg>
      <div>
        <strong>{{ error.title }}</strong>
        {{ error.message }}
        <a v-if="error.retry" href="#" @click.prevent="run()"> Try again</a>
      </div>
    </div>

    <div v-if="report?.totals.truncated" class="si-banner caution" role="status">
      <svg viewBox="0 0 24 24" aria-hidden="true"><path fill="currentColor" d="M1 21h22L12 2 1 21zm12-3h-2v-2h2v2zm0-4h-2v-4h2v4z" /></svg>
      <div>
        <strong>Partial result</strong>
        The query stopped at the safety limit of {{ fmtNumber(report.totals.maxRows) }} grouped rows, so counts below
        are lower than the real totals. Choose a shorter time range for complete numbers.
      </div>
    </div>

    <section class="si-card" aria-live="polite">
      <div class="si-toolbar" aria-label="Report options">
        <div class="si-segmented" role="tablist" aria-label="View">
          <button v-for="t in TABS" :key="t.key" type="button" role="tab" :aria-selected="tab === t.key" :aria-pressed="tab === t.key" @click="tab = t.key">
            {{ t.label }}
          </button>
        </div>

        <div class="si-controls">
          <div class="si-segmented" role="group" aria-label="Time range">
            <button v-for="r in RANGES" :key="r.key" type="button" :aria-pressed="range === r.key" :title="r.title" :aria-label="r.title" @click="pickRange(r.key)">
              {{ r.label }}
            </button>
            <button v-if="info?.allowEverything !== false" type="button" :aria-pressed="range === 'all'" title="Every stored event; can be slow" @click="pickRange('all')">
              <i class="warn-dot" aria-hidden="true"></i>Everything
            </button>
          </div>

          <label class="si-inline" title="How many rows to show">
            Top
            <select v-model.number="limit" @change="run()">
              <option v-for="n in LIMITS" :key="n" :value="n">{{ n }}</option>
            </select>
          </label>

          <select v-model="scope" aria-label="Events" title="Which events to count" @change="run()">
            <option value="generic">Generic events</option>
            <option value="all">All syslogd events</option>
          </select>

          <label class="si-switch" title="Off: count only messages whose text is identical">
            <input v-model="similar" type="checkbox" @change="run()" />
            <span class="track" aria-hidden="true"></span>
            Group similar
          </label>

          <button class="si-btn icon text" type="button" :disabled="loading" title="Query the database again instead of reusing the last result" aria-label="Refresh" @click="run({ refresh: true })">
            <svg viewBox="0 0 24 24" aria-hidden="true"><path fill="currentColor" d="M17.65 6.35A7.96 7.96 0 0012 4a8 8 0 108 8h-2a6 6 0 11-1.76-4.24L13 11h7V4l-2.35 2.35z" /></svg>
          </button>
        </div>
      </div>

      <div v-if="range === 'custom'" class="si-custom-range">
        <label class="si-inline">From <input v-model="customFrom" type="datetime-local" /></label>
        <label class="si-inline">To <input v-model="customTo" type="datetime-local" /></label>
        <button class="si-btn primary" type="button" :disabled="!customFrom" @click="run()">Apply</button>
      </div>

      <div v-if="loading" class="si-loading">
        <div class="si-spinner" aria-hidden="true"></div>
        <span>{{ range === 'all' ? 'Reading every stored syslog event. This can take a while…' : 'Counting syslog messages…' }}</span>
      </div>

      <template v-else-if="report && report.totals.events > 0">
        <MessageTable v-if="tab === 'table'" :groups="report.groups" :masked="masked" />
        <Heatmap v-else-if="tab === 'time'" :rows="heatRows('series')" :columns="timeColumns" aria-label="Events per message over time" />
        <Heatmap v-else :rows="heatRows('sourceCounts')" :columns="nodeColumns" max-column="6rem" aria-label="Events per message by node" />
      </template>

      <div v-else-if="report" class="si-empty">
        <h2>No {{ scope === 'generic' ? 'generic ' : '' }}syslog events in this time range</h2>
        <p v-if="scope === 'generic'">
          Either OpenNMS received no syslog messages in this period, or every message matched a rule in
          syslogd-configuration and got its own event. Try a longer time range, or switch Events to
          “All syslogd events”.
        </p>
        <p v-else>Check that the Syslogd daemon is enabled and that devices send syslog to OpenNMS.</p>
      </div>
    </section>

    <div v-if="confirmOpen" class="si-overlay" @click.self="confirmOpen = false" @keydown.esc="confirmOpen = false">
      <div class="si-dialog" role="alertdialog" aria-modal="true" aria-labelledby="si-confirm-title" aria-describedby="si-confirm-body">
        <header>
          <svg viewBox="0 0 24 24" aria-hidden="true"><path fill="currentColor" d="M1 21h22L12 2 1 21zm12-3h-2v-2h2v2zm0-4h-2v-4h2v4z" /></svg>
          <h2 id="si-confirm-title">Report on every stored event?</h2>
        </header>
        <div id="si-confirm-body" class="body">
          <p>
            This reads all syslog events in the database instead of one time range. On a large installation it can
            take minutes and put noticeable load on PostgreSQL, which slows OpenNMS down while it runs if the
            database is on the same server.
          </p>
          <ul>
            <li v-if="info?.approxEvents > 0">The events table holds about <strong>{{ fmtCompact(info.approxEvents) }}</strong> events (all types).</li>
            <li v-if="info?.oldestEvent">The oldest stored event is from <strong>{{ fmtDateTime(info.oldestEvent) }}</strong>.</li>
            <li>The query is stopped automatically after {{ info?.statementTimeoutSeconds ?? 180 }} seconds.</li>
          </ul>
          <p>Proceed at your own risk; a quiet period is the best time to run it.</p>
        </div>
        <footer>
          <button ref="cancelBtn" class="si-btn" type="button" @click="confirmOpen = false">Cancel</button>
          <button class="si-btn primary" type="button" @click="confirmEverything">Run anyway</button>
        </footer>
      </div>
    </div>
  </div>
</template>

<script setup>
import { computed, nextTick, onBeforeUnmount, onMounted, ref } from 'vue'
import MessageTable from './components/MessageTable.vue'
import Heatmap from './components/Heatmap.vue'
import { ApiError, exportUrl, getInfo, getReport } from './api'
import { fmtAgo, fmtBucket, fmtBucketRange, fmtCompact, fmtDateTime, fmtDuration, fmtNumber, fmtPercent } from './format'

const RANGES = [
  { key: '1h', label: '1h', title: 'Last hour' },
  { key: '24h', label: '24h', title: 'Last 24 hours' },
  { key: '7d', label: '7d', title: 'Last 7 days' },
  { key: '30d', label: '30d', title: 'Last 30 days' },
  { key: 'custom', label: 'Custom', title: 'Choose dates' }
]
const LIMITS = [5, 10, 25, 100, 250]
const TABS = [
  { key: 'table', label: 'Top messages' },
  { key: 'time', label: 'Over time' },
  { key: 'node', label: 'By node' }
]

const range = ref('24h')
const limit = ref(25)
const scope = ref('generic')
const similar = ref(true)
const tab = ref('table')
const customFrom = ref('')
const customTo = ref('')

const info = ref(null)
const report = ref(null)
const lastParams = ref(null)
const loading = ref(false)
const error = ref(null)
const confirmOpen = ref(false)
const cancelBtn = ref(null)
const exportOpen = ref(false)
const exportMenu = ref(null)
let previousRange = '24h'
let requestSeq = 0

const masked = computed(() => report.value?.query.grouping === 'pattern')
const canExport = computed(() => !!report.value && !loading.value && report.value.totals.events > 0)
const topShare = computed(() => {
  const t = report.value?.totals
  return t && t.events ? (100 * t.eventsInTopGroups) / t.events : 0
})
const rangeText = computed(() => {
  const r = RANGES.find((x) => x.key === report.value?.query.range)
  if (report.value?.query.range === 'all') return 'everything stored'
  if (!r || r.key === 'custom') return 'custom range'
  return `in the ${r.title.toLowerCase()}`
})

const timeColumns = computed(() => {
  const r = report.value
  if (!r) return []
  const every = Math.max(1, Math.ceil(r.bucketStarts.length / 12))
  return r.bucketStarts.map((ms, i) => ({
    label: fmtBucket(ms, r.query.bucketSeconds),
    title: fmtBucketRange(ms, r.query.bucketSeconds),
    showLabel: i % every === 0
  }))
})
const nodeColumns = computed(() => (report.value?.sourceColumns || []).map((s) => ({
  label: s.label,
  title: s.nodeId ? `${s.label} (node ${s.nodeId})` : s.label,
  showLabel: true
})))
const heatRows = (field) => report.value.groups.map((g) => ({
  rank: g.rank,
  label: g.key,
  title: g.key,
  values: g[field]
}))

function pickRange(key) {
  if (key === 'all') {
    previousRange = range.value === 'all' ? previousRange : range.value
    confirmOpen.value = true
    nextTick(() => cancelBtn.value?.focus())
    return
  }
  range.value = key
  if (key !== 'custom') run()
}

function confirmEverything() {
  confirmOpen.value = false
  range.value = 'all'
  run({ confirm: true })
}

function toMs(local) {
  return local ? new Date(local).getTime() : undefined
}

function buildParams(extra = {}) {
  const p = {
    range: range.value,
    grouping: similar.value ? 'pattern' : 'exact',
    scope: scope.value,
    limit: limit.value
  }
  if (range.value === 'custom') {
    p.from = toMs(customFrom.value)
    p.to = toMs(customTo.value)
  }
  if (range.value === 'all') p.confirm = true
  return { ...p, ...extra }
}

async function run(extra = {}) {
  if (range.value === 'custom' && !customFrom.value) return
  const seq = ++requestSeq
  const params = buildParams(extra)
  loading.value = true
  error.value = null
  try {
    const result = await getReport(params)
    if (seq !== requestSeq) return
    report.value = result
    // Exports reuse the server's cached result for these exact parameters.
    const { refresh, ...exportParams } = params
    lastParams.value = exportParams
  } catch (e) {
    if (seq !== requestSeq) return
    error.value = describeError(e)
    if (range.value === 'all') range.value = previousRange
  } finally {
    if (seq === requestSeq) loading.value = false
  }
}

function describeError(e) {
  if (!(e instanceof ApiError)) {
    return { title: 'Could not reach OpenNMS', message: String(e.message || e), retry: true }
  }
  switch (e.code) {
    case 'busy':
      return { title: 'A report is already running', message: 'To protect the database only one report runs at a time.', retry: true }
    case 'timeout':
      return { title: 'The query took too long', message: e.message, retry: false }
    case 'bad-request':
      return { title: 'Check the report options', message: e.message, retry: false }
    case 'confirm-required':
      return { title: 'Confirmation needed', message: e.message, retry: false }
    default:
      if (e.status === 401 || e.status === 403) {
        return { title: 'Not allowed', message: 'Your OpenNMS session may have expired, or your user lacks REST access. Reload the page and log in again.', retry: false }
      }
      if (e.status === 404) {
        return { title: 'Plugin service not found', message: 'The Syslog Insights REST service is not running. Check the bundle state in the Karaf shell (feature:list | grep syslog).', retry: true }
      }
      return { title: 'The report failed', message: e.message, retry: true }
  }
}

// Close the export menu on a click outside it or on Escape.
function closeExportMenu(e) {
  if (!exportOpen.value) return
  if (e.type === 'keydown' ? e.key === 'Escape' : !exportMenu.value?.contains(e.target)) exportOpen.value = false
}

function initCustomRange() {
  const pad = (n) => String(n).padStart(2, '0')
  const local = (d) => `${d.getFullYear()}-${pad(d.getMonth() + 1)}-${pad(d.getDate())}T${pad(d.getHours())}:${pad(d.getMinutes())}`
  const now = new Date()
  customTo.value = local(now)
  customFrom.value = local(new Date(now.getTime() - 3 * 86400000))
}

onMounted(async () => {
  document.addEventListener('click', closeExportMenu)
  document.addEventListener('keydown', closeExportMenu)
  initCustomRange()
  getInfo().then((i) => { info.value = i }).catch(() => {})
  run()
})

onBeforeUnmount(() => {
  document.removeEventListener('click', closeExportMenu)
  document.removeEventListener('keydown', closeExportMenu)
})
</script>
