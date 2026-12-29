// OpenNMS normally runs under /opennms, but the context path is configurable; derive it from the page URL
// (the UI lives at <context>/ui/).
export const contextPath = (() => {
  const idx = window.location.pathname.indexOf('/ui')
  return idx > 0 ? window.location.pathname.substring(0, idx) : '/opennms'
})()

const base = `${contextPath}/rest/syslog-insights`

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
