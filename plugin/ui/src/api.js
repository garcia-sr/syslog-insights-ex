// OpenNMS normally runs under /opennms, but the context path is configurable; derive it from the page URL
// (the UI lives at <context>/ui/).
export const contextPath = (() => {
  const idx = window.location.pathname.indexOf('/ui')
  return idx > 0 ? window.location.pathname.substring(0, idx) : '/opennms'
})()

const base = `${contextPath}/rest/syslog-insights-ex`

export class ApiError extends Error {
  constructor(status, code, message, body = null) {
    super(message)
    this.status = status
    this.code = code
    this.body = body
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

/** Searches stored messages for pasted text. @returns the matches, best first */
export const searchMessages = (params) => getJson('/search', params)

/** The URL of the search page: this page with view=search in its hash query, so it opens in a new window. */
export function searchPageUrl(params = {}) {
  const [path] = window.location.hash.split('?')
  return `${window.location.pathname}${window.location.search}${path}?${query({ view: 'search', ...params })}`
}

/** The hash query of this page (the host routes on the hash, so plugin options live there). */
export function hashQuery() {
  const i = window.location.hash.indexOf('?')
  return i < 0 ? {} : Object.fromEntries(new URLSearchParams(window.location.hash.slice(i + 1)))
}

export function exportUrl(format, params) {
  const tz = Intl.DateTimeFormat().resolvedOptions().timeZone
  return `${base}/export?${query({ ...params, format, tz })}`
}

export const nodeUrl = (nodeId) => `${contextPath}/element/node.jsp?node=${encodeURIComponent(nodeId)}`
export const eventUrl = (eventId) => `${contextPath}/event/detail.jsp?id=${encodeURIComponent(eventId)}`
export const alarmUrl = (alarmId) => `${contextPath}/alarm/detail.htm?id=${encodeURIComponent(alarmId)}`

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
    throw new ApiError(resp.status, parsed?.error || 'http', message || `Request failed (HTTP ${resp.status}).`, parsed)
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
export const testRegex = (fields) => getJson('/definition/test', fields)
/** Checks an <event> definition on the server (eventconf.xsd and safety rules). @returns {{ ok: boolean, problems: string[] }} */
export const checkEventXml = (xml, uei) => send(`${base}/definition/event/check`, { method: 'POST', body: form({ xml, uei }), type: FORM })
/**
 * Step 5. send=false: what a test would send (any user). send=true (admins): sends it to this server's Syslogd and
 * waits for the event. The server builds the message from the stored example event; no message text is sent from here.
 */
export const testSyslogRule = (uei, eventId, sendIt) => (sendIt
  ? send(`${base}/definition/syslog/test`, { method: 'POST', body: form({ uei, eventId }), type: FORM })
  : getJson('/definition/syslog/test', { uei, eventId }))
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
 * Appends the event definition to the named source, creating the source if it does not exist yet.
 *
 * Append-only on purpose: this never updates, replaces or deletes an existing definition or source (no PUT,
 * no DELETE, no whole-source upload). If the source already has the same UEI, a second copy is added; editing
 * and deleting are left to the user, in OpenNMS' own Event Configuration page.
 * The XML is checked on the server first (eventconf.xsd, no command-running elements, no active HTML); nothing is
 * created or added when the check finds a problem.
 * @returns {{ sourceId: number, sourceName: string, sourceCreated: boolean }}
 */
export async function saveEventDefinition(sourceName, eventXml, uei) {
  const check = await checkEventXml(eventXml, uei)
  if (!check.ok) throw new Error(`The event XML did not pass the check: ${check.problems.join(' ')}`)
  const sources = await listEventSources()
  let source = sources.find((s) => s.name === sourceName)
  let sourceCreated = false
  if (!source) {
    source = await send(`${eventconf}/sources/eventConfSource`, {
      method: 'POST',
      type: 'application/json',
      body: JSON.stringify({ name: sourceName, vendor: 'Syslog Insights Ex', description: 'Syslog events defined with Syslog Insights Ex' })
    })
    sourceCreated = true
  }
  await send(`${eventconf}/sources/${source.id}/events`, { method: 'POST', type: 'application/xml', body: eventXml })
  return { sourceId: source.id, sourceName, sourceCreated }
}

export const eventConfigUrl = (sourceId) => `${contextPath}/ui/#/event-config${sourceId ? `/${encodeURIComponent(sourceId)}` : ''}`

/** All event sources, [{ id, name }]: one small query (names and ids only). */
export async function listEventSources() {
  const r = await send(`${eventconf}/sources/names-and-ids`)
  return Array.isArray(r) ? r : []
}

/** Event definitions whose UEI contains the text (the API matches part of the UEI), at most `limit`. */
export async function searchEventDefinitions(text, limit = 25) {
  const r = await send(`${eventconf}/filter?${query({ uei: text, offset: 0, limit })}`)
  return Array.isArray(r) ? r : (r?.eventConfSourceList || [])
}

/** The alarm data of a stored definition's XML: { reductionKey, alarmType } or null. */
export function alarmDataOf(xmlContent) {
  try {
    const doc = new DOMParser().parseFromString(xmlContent || '', 'application/xml')
    const a = doc.getElementsByTagNameNS('*', 'alarm-data')[0]
    if (!a) return null
    return { reductionKey: a.getAttribute('reduction-key') || '', alarmType: Number(a.getAttribute('alarm-type')) || null }
  } catch (e) {
    return null
  }
}
