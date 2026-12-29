const numberFmt = new Intl.NumberFormat()

export const fmtNumber = (n) => (n === null || n === undefined ? '–' : numberFmt.format(n))

export function fmtCompact(n) {
  if (n === null || n === undefined) return '–'
  if (n < 10000) return numberFmt.format(n)
  return new Intl.NumberFormat(undefined, { notation: 'compact', maximumFractionDigits: 1 }).format(n)
}

export function fmtPercent(p) {
  if (p === null || p === undefined) return '–'
  if (p > 0 && p < 0.1) return '<0.1%'
  // Never round 99.9 up to "100%": that would claim the rows shown are all there is.
  if (p > 99 && p < 100) return `${Math.min(99.9, Math.floor(p * 10) / 10).toFixed(1)}%`
  return `${p.toFixed(p >= 10 ? 0 : 1)}%`
}

const dateTimeFmt = new Intl.DateTimeFormat(undefined, {
  year: 'numeric', month: 'short', day: 'numeric', hour: '2-digit', minute: '2-digit'
})
const timeFmt = new Intl.DateTimeFormat(undefined, { hour: '2-digit', minute: '2-digit' })
const dayFmt = new Intl.DateTimeFormat(undefined, { month: 'short', day: 'numeric' })

export const fmtDateTime = (ms) => (ms ? dateTimeFmt.format(new Date(ms)) : '–')

/** Label for a heatmap column: time of day for short buckets, the date for day-or-longer buckets. */
export function fmtBucket(ms, bucketSeconds) {
  const d = new Date(ms)
  if (bucketSeconds >= 86400) return dayFmt.format(d)
  if (bucketSeconds >= 3 * 3600) return `${dayFmt.format(d)} ${timeFmt.format(d)}`
  return timeFmt.format(d)
}

export function fmtBucketRange(ms, bucketSeconds) {
  return `${fmtDateTime(ms)} – ${fmtDateTime(ms + bucketSeconds * 1000)}`
}

export function fmtAgo(ms, now = Date.now()) {
  if (!ms) return '–'
  const s = Math.max(0, Math.round((now - ms) / 1000))
  if (s < 60) return 'just now'
  const m = Math.round(s / 60)
  if (m < 60) return `${m} min ago`
  const h = Math.round(m / 60)
  if (h < 48) return `${h} h ago`
  return `${Math.round(h / 24)} days ago`
}

export function fmtDuration(ms) {
  if (ms < 1000) return `${ms} ms`
  return `${(ms / 1000).toFixed(ms < 10000 ? 1 : 0)} s`
}

/** Syslog severity → the OpenNMS severity Syslogd.events.xml assigns it (used for color). */
export const ONMS_SEVERITY = {
  Emergency: 'critical',
  Alert: 'major',
  Critical: 'critical',
  Error: 'minor',
  Warning: 'warning',
  Notice: 'normal',
  Informational: 'normal',
  Debug: 'normal'
}

/** Split a masked pattern into text and placeholder parts so placeholders can be styled. */
export function tokenize(text) {
  const parts = []
  const re = /<(IP|IF|MAC|NUM|TIME|HEX|UUID)>/g
  let last = 0
  let m
  while ((m = re.exec(text)) !== null) {
    if (m.index > last) parts.push({ text: text.slice(last, m.index) })
    parts.push({ token: m[1] })
    last = m.index + m[0].length
  }
  if (last < text.length) parts.push({ text: text.slice(last) })
  return parts
}

export const TOKEN_HELP = {
  IP: 'An IP address',
  IF: 'An interface name',
  MAC: 'A MAC address',
  NUM: 'A number',
  TIME: 'A date or time',
  HEX: 'A hexadecimal value or ID',
  UUID: 'A unique ID'
}
