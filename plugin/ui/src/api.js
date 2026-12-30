// OpenNMS normally runs under /opennms, but the context path is configurable; derive it from the page URL
// (the UI lives at <context>/ui/).
export const contextPath = (() => {
  const idx = window.location.pathname.indexOf('/ui')
  return idx > 0 ? window.location.pathname.substring(0, idx) : '/opennms'
})()

const base = `${contextPath}/rest/syslog-insights-ex`

export class ApiError extends Error {
  constructor(status, code, message) {
    super(message)
    this.status = status
    this.code = code
  }
}

function query(params) {
  const q = new URLSearchParams()
  Object.entries(params).forEach(([k, v]) => {
    if (v !== undefined && v !== null && v !== '') q.set(k, String(v))
  })
  return q.toString()
}

async function getJson(path, params = {}) {
  const resp = await fetch(`${base}${path}?${query(params)}`, {
    credentials: 'same-origin',
    headers: { Accept: 'application/json' }
  })
  let body = null
  try {
    body = await resp.json()
  } catch (e) {
    // The login page or a proxy error is HTML, not JSON.
  }
  if (!resp.ok) {
    throw new ApiError(resp.status, body?.error || 'http', body?.message || `Request failed (HTTP ${resp.status}).`)
  }
  return body
}

export const getInfo = () => getJson('/info')

export const getReport = (params) => getJson('/report', params)

export function exportUrl(format, params) {
  const tz = Intl.DateTimeFormat().resolvedOptions().timeZone
  return `${base}/export?${query({ ...params, format, tz })}`
}

export const nodeUrl = (nodeId) => `${contextPath}/element/node.jsp?node=${encodeURIComponent(nodeId)}`

// --- definition builder ---------------------------------------------------------------------

async function send(url, { method = 'GET', body, type } = {}) {
  const headers = { Accept: 'application/json' }
  if (type) headers['Content-Type'] = type
  const resp = await fetch(url, { method, body, headers, credentials: 'same-origin' })
  const text = await resp.text()
  let parsed = null
  try {
    parsed = text ? JSON.parse(text) : null
  } catch (e) {
    parsed = null
  }
  if (!resp.ok) {
    const message = parsed?.message || parsed?.error || (text && text.length < 300 && !text.startsWith('<') ? text : null)
    throw new ApiError(resp.status, parsed?.error || 'http', message || `Request failed (HTTP ${resp.status}).`)
  }
  return parsed ?? text
}

function form(fields) {
  const f = new URLSearchParams()
  Object.entries(fields).forEach(([k, v]) => {
    if (Array.isArray(v)) v.forEach((x) => f.append(k, x))
    else if (v !== undefined && v !== null && v !== '') f.set(k, String(v))
  })
  return f
}

const FORM = 'application/x-www-form-urlencoded'

export const getDefinitionInfo = () => getJson('/definition/info')
export const getTokens = (message) => getJson('/definition/tokens', { message })
export const testRegex = (fields) => send(`${base}/definition/test`, { method: 'POST', body: form(fields), type: FORM })
export const installSyslogRule = (fields) => send(`${base}/definition/syslog`, { method: 'POST', body: form(fields), type: FORM })

// OpenNMS' own Event Configuration API (Horizon 36+, Meridian 2026+). It checks the user's permissions itself.
const eventconf = `${contextPath}/api/v2/eventconf`

/** Where a UEI is already defined, across all event sources: [{ sourceName, id, ... }]. */
export async function findEventDefinitions(uei) {
  const r = await send(`${eventconf}/filter?${query({ uei, offset: 0, limit: 50 })}`)
  const list = Array.isArray(r) ? r : (r?.eventConfSourceList || r?.events || [])
  return list.filter((e) => e.uei === uei)
}

/**
 * Adds the event definition to the named source, creating the source if needed; a definition with the
 * same UEI in that source is replaced instead of duplicated.
 * @returns {{ sourceId: number, sourceCreated: boolean, replaced: boolean }}
 */
export async function saveEventDefinition(sourceName, uei, eventXml) {
  const sources = await send(`${eventconf}/sources/names-and-ids`)
  let source = (sources || []).find((s) => s.name === sourceName)
  let sourceCreated = false
  if (!source) {
    source = await send(`${eventconf}/sources/eventConfSource`, {
      method: 'POST',
      type: 'application/json',
      body: JSON.stringify({ name: sourceName, vendor: 'Syslog Insights Ex', description: 'Syslog events defined with Syslog Insights Ex' })
    })
    sourceCreated = true
  }
  const page = await send(`${eventconf}/filter/${source.id}/events?${query({ offset: 0, limit: 1000, totalRecords: 0 })}`)
  const existing = (page?.eventConfSourceList || []).find((e) => e.uei === uei)
  if (existing) {
    await send(`${eventconf}/sources/${source.id}/events/${existing.id}`, {
      method: 'PUT',
      type: 'application/xml',
      body: `<eventEdit><enabled>true</enabled>${eventXml}</eventEdit>`
    })
  } else {
    await send(`${eventconf}/sources/${source.id}/events`, { method: 'POST', type: 'application/xml', body: eventXml })
  }
  return { sourceId: source.id, sourceCreated, replaced: !!existing }
}

export const eventConfigUrl = () => `${contextPath}/ui/#/event-config`
