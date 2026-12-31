<template>
  <div class="sx">
    <SearchPage v-if="searchView" product-name="Syslog Insights Ex" :initial="searchInitial" @back="leaveSearch" />
    <DefinitionBuilder
      v-else-if="builder"
      :group="builder"
      :report-params="lastParams || buildParams()"
      :range-label="rangeText"
      @close="closeBuilder"
    />
    <template v-else>
    <header class="sx-header">
      <div>
        <h1>Syslog Insights Ex</h1>
        <p>Generic syslog events, grouped by message, noisiest first.</p>
      </div>
      <div class="sx-header-actions">
      <a
        class="sx-btn"
        :href="searchUrl"
        target="_blank"
        rel="noopener"
        title="Search stored syslog messages in a new window"
      >
        <svg viewBox="0 0 24 24" aria-hidden="true"><path fill="currentColor" d="M15.5 14h-.79l-.28-.27A6.47 6.47 0 0016 9.5 6.5 6.5 0 109.5 16c1.61 0 3.09-.59 4.23-1.57l.27.28v.79l5 4.99L20.49 19l-4.99-5zm-6 0C7.01 14 5 11.99 5 9.5S7.01 5 9.5 5 14 7.01 14 9.5 11.99 14 9.5 14z" /></svg>
        Search
      </a>
      <div ref="exportMenu" class="sx-menu">
        <button
          class="sx-btn icon"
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
        <div v-if="exportOpen" class="sx-menu-list" role="menu" @keydown.esc="exportOpen = false">
          <a role="menuitem" :href="exportUrl('xlsx', lastParams)" @click="exportOpen = false">
            Excel <span class="muted">.xlsx</span>
          </a>
          <a role="menuitem" :href="exportUrl('csv', lastParams)" @click="exportOpen = false">
            CSV <span class="muted">.csv</span>
          </a>
        </div>
      </div>
      </div>
    </header>

    <section v-if="report && report.totals.events > 0" class="sx-card sx-summary" aria-label="Totals">
      <div class="sx-stat" :title="rangeText">
        <span class="value">{{ fmtCompact(report.totals.events) }}</span><span class="label">syslog events</span>
      </div>
      <div class="sx-stat" title="Different message texts">
        <span class="value">{{ fmtCompact(report.totals.distinctMessages) }}</span><span class="label">distinct messages</span>
      </div>
      <div v-if="masked" class="sx-stat" title="After grouping similar messages">
        <span class="value">{{ fmtCompact(report.totals.groups) }}</span><span class="label">patterns</span>
      </div>
      <div class="sx-stat" title="Nodes, plus senders OpenNMS couldn't match to a node">
        <span class="value">{{ fmtCompact(report.totals.sources) }}</span><span class="label">sending nodes</span>
      </div>
      <div class="sx-stat" :title="`Share of all syslog events covered by the top ${report.groups.length} rows`">
        <span class="value">{{ fmtPercent(topShare) }}</span><span class="label">in top {{ report.groups.length }}</span>
      </div>
      <div class="meta" :title="report.totals.cached ? `Results are reused for up to ${Math.round((info?.cacheTtlSeconds ?? 300) / 60)} minutes to spare the database` : ''">
        {{ fmtDateTime(report.query.from) }} – {{ fmtDateTime(report.query.to) }}
        <br />
        {{ report.totals.cached ? `Cached, queried ${fmtAgo(report.query.to)}` : `Query took ${fmtDuration(report.totals.queryMs)}` }}
      </div>
    </section>

    <div v-if="error" class="sx-banner error" role="alert">
      <svg viewBox="0 0 24 24" aria-hidden="true"><path fill="var(--sx-sev-critical)" d="M12 2a10 10 0 100 20 10 10 0 000-20zm1 15h-2v-2h2v2zm0-4h-2V7h2v6z" /></svg>
      <div>
        <strong>{{ error.title }}</strong>
        {{ error.message }}
        <a v-if="error.retry" href="#" @click.prevent="run()"> Try again</a>
      </div>
    </div>

    <div v-if="report?.totals.truncated" class="sx-banner caution" role="status">
      <svg viewBox="0 0 24 24" aria-hidden="true"><path fill="currentColor" d="M1 21h22L12 2 1 21zm12-3h-2v-2h2v2zm0-4h-2v-4h2v4z" /></svg>
      <div>
        <strong>Partial result</strong>
        The query reached the limit of {{ fmtNumber(report.totals.maxRows) }} grouped rows. Counts are lower than the
        actual totals. Select a shorter time range for complete results.
      </div>
    </div>

    <section class="sx-card" aria-live="polite">
      <div class="sx-toolbar" aria-label="Report options">
        <div class="sx-segmented" role="tablist" aria-label="View">
          <button v-for="t in TABS" :key="t.key" type="button" role="tab" :aria-selected="tab === t.key" :aria-pressed="tab === t.key" @click="tab = t.key">
            {{ t.label }}
          </button>
        </div>

        <div class="sx-controls">
          <div class="sx-segmented" role="group" aria-label="Time range">
            <button v-for="r in RANGES" :key="r.key" type="button" :aria-pressed="range === r.key" :title="r.title" :aria-label="r.title" @click="pickRange(r.key)">
              {{ r.label }}
            </button>
            <button v-if="info?.allowEverything !== false" type="button" :aria-pressed="range === 'all'" title="Every stored event; can be slow" @click="pickRange('all')">
              <i class="warn-dot" aria-hidden="true"></i>Everything
            </button>
          </div>

          <span class="sx-inline" title="How many rows to show">
            <span id="sx-top-label">Top</span>
            <SelectMenu
              class="toolbar top"
              labelledby="sx-top-label"
              :model-value="limit"
              :groups="[{ options: LIMITS.map((n) => ({ value: n, label: String(n) })) }]"
              @update:model-value="(v) => { limit = v; run() }"
            />
          </span>

          <span id="sx-scope-label" class="visually-hidden">Events</span>
          <SelectMenu
            class="toolbar scope"
            title="Which events to count"
            labelledby="sx-scope-label"
            :model-value="scope"
            :groups="[{ options: [{ value: 'generic', label: 'Generic events' }, { value: 'all', label: 'All syslogd events' }] }]"
            @update:model-value="(v) => { scope = v; run() }"
          />

          <label class="sx-switch" title="Off: count only messages whose text is identical">
            <input v-model="similar" type="checkbox" @change="run()" />
            <span class="track" aria-hidden="true"></span>
            Group similar
          </label>

          <button class="sx-btn icon text" type="button" :disabled="loading" title="Query the database again instead of reusing the last result" aria-label="Refresh" @click="run({ refresh: true })">
            <svg viewBox="0 0 24 24" aria-hidden="true"><path fill="currentColor" d="M17.65 6.35A7.96 7.96 0 0012 4a8 8 0 108 8h-2a6 6 0 11-1.76-4.24L13 11h7V4l-2.35 2.35z" /></svg>
          </button>
        </div>
      </div>

      <div v-if="range === 'custom'" class="sx-custom-range">
        <label class="sx-inline">From <input v-model="customFrom" type="datetime-local" /></label>
        <label class="sx-inline">To <input v-model="customTo" type="datetime-local" /></label>
        <button class="sx-btn primary" type="button" :disabled="!customFrom" @click="run()">Apply</button>
      </div>

      <div v-if="loading" class="sx-loading">
        <div class="sx-spinner" aria-hidden="true"></div>
        <span>{{ range === 'all' ? 'Reading every stored syslog event. This can take a while…' : 'Counting syslog messages…' }}</span>
      </div>

      <template v-else-if="report && report.totals.events > 0">
        <MessageTable v-if="tab === 'table'" :groups="report.groups" :masked="masked" @define="openBuilder" />
        <Heatmap v-else-if="tab === 'time'" :rows="heatRows('series')" :columns="timeColumns" aria-label="Events per message over time" />
        <Heatmap v-else :rows="heatRows('sourceCounts')" :columns="nodeColumns" max-column="6rem" aria-label="Events per message by node" />
      </template>

      <div v-else-if="report" class="sx-empty">
        <h2>No {{ scope === 'generic' ? 'generic ' : '' }}syslog events in this time range</h2>
        <p v-if="scope === 'generic'">
          No syslog messages were received in this period, or all messages matched a Syslogd rule and were assigned
          their own events. Select a longer time range or set Events to “All syslogd events”.
        </p>
        <p v-else>Verify that Syslogd is enabled and that devices send syslog messages to OpenNMS.</p>
      </div>
    </section>

    <div v-if="confirmOpen" class="sx-overlay" @click.self="confirmOpen = false" @keydown.esc="confirmOpen = false">
      <div class="sx-dialog" role="alertdialog" aria-modal="true" aria-labelledby="sx-confirm-title" aria-describedby="sx-confirm-body">
        <header>
          <svg viewBox="0 0 24 24" aria-hidden="true"><path fill="currentColor" d="M1 21h22L12 2 1 21zm12-3h-2v-2h2v2zm0-4h-2v-4h2v4z" /></svg>
          <h2 id="sx-confirm-title">Report on All Stored Events</h2>
        </header>
        <div id="sx-confirm-body" class="body">
          <p>
            This will read all syslog events in the database instead of a single time range. On large installations
            this can take several minutes and place significant load on PostgreSQL, which can slow down OpenNMS if
            the database runs on the same server.
          </p>
          <ul>
            <li v-if="info?.approxEvents > 0">The events table holds about <strong>{{ fmtCompact(info.approxEvents) }}</strong> events (all types).</li>
            <li v-if="info?.oldestEvent">The oldest stored event is from <strong>{{ fmtDateTime(info.oldestEvent) }}</strong>.</li>
            <li>The query is stopped automatically after {{ info?.statementTimeoutSeconds ?? 180 }} seconds.</li>
          </ul>
          <p>Run this during a period of low activity. Are you sure you want to proceed?</p>
        </div>
        <footer>
          <button ref="cancelBtn" class="sx-btn" type="button" @click="confirmOpen = false">Cancel</button>
          <button class="sx-btn primary" type="button" @click="confirmEverything">Run report</button>
        </footer>
      </div>
    </div>
    </template>
  </div>
</template>

<script setup>
import { computed, nextTick, onBeforeUnmount, onMounted, ref } from 'vue'
import MessageTable from './components/MessageTable.vue'
import Heatmap from './components/Heatmap.vue'
import DefinitionBuilder from './components/DefinitionBuilder.vue'
import SearchPage from './components/SearchPage.vue'
import SelectMenu from './components/SelectMenu.vue'
import { ApiError, exportUrl, getInfo, getReport, hashQuery, searchPageUrl } from './api'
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
// ?view=search in the hash query shows the search page (opened in its own window from the report).
const searchInitial = hashQuery()
const searchView = ref(searchInitial.view === 'search')
const searchUrl = computed(() => searchPageUrl({ range: ['1h', '24h', '7d', '30d'].includes(range.value) ? range.value : '24h', scope: scope.value }))

// The row the definition builder is open for; null shows the report.
const builder = ref(null)
let reportScroll = 0

function openBuilder(group) {
  reportScroll = window.scrollY || 0
  builder.value = group
}

function closeBuilder() {
  builder.value = null
  nextTick(() => window.scrollTo?.(0, reportScroll))
}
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
    return { title: 'Failed to connect to OpenNMS', message: String(e.message || e), retry: true }
  }
  switch (e.code) {
    case 'busy':
      return { title: 'A report is already running', message: 'Only one report can run at a time.', retry: true }
    case 'timeout':
      return { title: 'Query timed out', message: e.message, retry: false }
    case 'bad-request':
      return { title: 'Invalid report options', message: e.message, retry: false }
    case 'confirm-required':
      return { title: 'Confirmation required', message: e.message, retry: false }
    default:
      if (e.status === 401 || e.status === 403) {
        return { title: 'Access denied', message: 'The session may have expired, or the user does not have REST access. Reload the page and log in again.', retry: false }
      }
      if (e.status === 404) {
        return { title: 'Plugin service not found', message: 'The Syslog Insights Ex REST service is not running. Check the feature state in the Karaf shell (feature:list | grep syslog).', retry: true }
      }
      return { title: 'Failed to generate the report', message: e.message, retry: true }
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

/** Back to the report from the search page: same window, the search page's range and scope, no ?view=search. */
function leaveSearch({ range: r, scope: s } = {}) {
  if (r) range.value = r
  if (s) scope.value = s
  const [path] = window.location.hash.split('?')
  try {
    window.history.replaceState(window.history.state, '', `${window.location.pathname}${window.location.search}${path}`)
  } catch (e) { /* the address bar keeps ?view=search; the page still shows the report */ }
  searchView.value = false
  window.scrollTo?.(0, 0)
  startReport()
}

function startReport() {
  document.addEventListener('click', closeExportMenu)
  document.addEventListener('keydown', closeExportMenu)
  initCustomRange()
  getInfo().then((i) => { info.value = i }).catch(() => {})
  run()
}

onMounted(() => {
  if (searchView.value) return // the search page runs its own queries
  startReport()
})

onBeforeUnmount(() => {
  document.removeEventListener('click', closeExportMenu)
  document.removeEventListener('keydown', closeExportMenu)
})
</script>
