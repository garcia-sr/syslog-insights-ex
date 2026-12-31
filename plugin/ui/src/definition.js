/*
 * Pure helpers for the definition builder: turning the chosen message parts into a Syslogd regex, and
 * writing the Syslogd rule and the event definition as XML. The server checks the same rules again
 * before it installs anything (SyslogRuleInstaller), and its XML layout matches ueiMatchXml below.
 */

/** Parameters Syslogd sets on every event itself (keep in sync with MessageTokenizer.RESERVED). */
export const RESERVED = ['syslogmessage', 'severity', 'timestamp', 'process', 'processid', 'service', 'hostname',
  'messageid', 'rawsyslogmessage', 'all', 'names-all', 'values-all', 'day', 'month', 'year', 'hour', 'minute', 'second', 'millisecond', 'timezone']

/** Syslogd also adds group1, group2, … for every capture group, so those names are taken too. */
export const isReserved = (name) => RESERVED.includes(name.toLowerCase()) || /^group\d+$/i.test(name)

/**
 * Letters, digits, _ and -, starting with a letter, at most 64. No dots: the Elasticsearch event forwarder turns
 * dots into underscores, so source.ip and source_ip would become one field there.
 */
export const PARAM_NAME = /^[A-Za-z][A-Za-z0-9_-]{0,63}$/
export const FILE_NAME = /^[A-Za-z0-9][A-Za-z0-9_-]{0,63}$/
export const UEI = /^uei\.opennms\.org\/[A-Za-z0-9_./-]{1,200}$/

/** What a variable part may match, besides the suggestion made for its kind. */
export const VALUE_TYPES = [
  { key: 'suggested', label: 'Suggested' },
  { key: 'number', label: 'Number', regex: '\\d+' },
  { key: 'nospace', label: 'Text without spaces', regex: '\\S+' },
  { key: 'rest', label: 'Anything to the end', regex: '.*' },
  { key: 'custom', label: 'Custom regex' }
]

export const KIND_LABEL = {
  IP: 'IP address',
  IF: 'Interface',
  MAC: 'MAC address',
  NUM: 'Number',
  TIME: 'Date or time',
  HEX: 'Hex value',
  UUID: 'Unique ID',
  WORD: 'Word'
}

export const SEVERITIES = ['Indeterminate', 'Cleared', 'Normal', 'Warning', 'Minor', 'Major', 'Critical']

export const ALARM_TYPES = [
  { value: 1, label: 'Problem', help: 'Raises an alarm that a matching resolution event can clear.' },
  { value: 2, label: 'Resolution', help: 'Clears the problem alarm named in the clear key.' },
  { value: 3, label: 'Problem without resolution', help: 'Raises an alarm that nothing clears automatically (acknowledge or clear it by hand).' }
]

/** Escapes regex metacharacters; runs of spaces become " +" so extra padding in messages still matches. */
export function escapeLiteral(text) {
  return text
    .replace(/[\\^$.|?*+()[\]{}]/g, '\\$&')
    .replace(/\t/g, '\\t')
    .replace(/ {2,}/g, ' +')
}

/** The regex a part contributes when it is not literal. */
export function partRegex(part) {
  switch (part.valueType) {
    case 'number': return '\\d+'
    case 'nospace': return '\\S+'
    case 'rest': return '.*'
    case 'custom': return part.customRegex || part.regex
    default: return part.regex
  }
}

/** Index of the part from which "anything to the end" applies, or -1. */
export function restIndex(parts) {
  return parts.findIndex((p) => p.mode !== 'literal' && p.valueType === 'rest')
}

/** The parts that end up in the regex (everything after "anything to the end" is dropped). */
export function activeParts(parts) {
  const r = restIndex(parts)
  return r < 0 ? parts : parts.slice(0, r + 1)
}

/** Captured parts in group order: [{ part, index, name }] */
export function captures(parts) {
  return activeParts(parts).filter((p) => p.mode === 'capture')
}

/**
 * Anchored at both ends (Syslogd's own performance advice), literal text escaped, each variable part
 * matched by a specific character class.
 */
export function buildRegex(parts) {
  return regexPieces(parts).map((x) => x.text).join('')
}

/**
 * The regex in pieces, one per message part (plus the anchors), so the page can show which piece
 * belongs to which part: [{ text, part, mode }] where mode is anchor, literal, match or capture.
 */
export function regexPieces(parts) {
  const pieces = [{ text: '^', part: null, mode: 'anchor' }]
  for (const p of activeParts(parts)) {
    let text
    if (p.mode === 'literal') {
      text = escapeLiteral(p.text)
    } else {
      const r = partRegex(p)
      text = p.mode === 'capture' ? `(${r})` : /\|/.test(r) ? `(?:${r})` : r
    }
    pieces.push({ text, part: p, mode: p.mode })
  }
  pieces.push({ text: '$', part: null, mode: 'anchor' })
  return pieces
}

/** Problems that would make the rule unusable, in plain words. */
export function checkNames(parts) {
  const problems = []
  const seen = new Set()
  for (const p of captures(parts)) {
    const name = (p.name || '').trim()
    if (!PARAM_NAME.test(name)) {
      problems.push(`Invalid parameter name “${name || '(empty)'}”: must start with a letter and contain only letters, digits, _ and - (no dots or spaces, maximum 64 characters).`)
    } else if (isReserved(name)) {
      problems.push(['all', 'names-all', 'values-all'].includes(name.toLowerCase())
        ? `“${name}” is reserved by OpenNMS (%parm[${name}]% lists all parameters). Choose a different name.`
        : `“${name}” is reserved by Syslogd. Choose a different name.`)
    } else if (seen.has(name.toLowerCase())) {
      problems.push(`Parameter name “${name}” is used more than once.`)
    }
    seen.add(name.toLowerCase())
  }
  return problems
}

export function xmlEscape(s) {
  return String(s ?? '').replace(/&/g, '&amp;').replace(/</g, '&lt;').replace(/>/g, '&gt;').replace(/"/g, '&quot;')
}

/** Same layout as SyslogRuleInstaller.ueiMatch on the server. */
export function ueiMatchXml({ uei, regex, process, params }) {
  let s = '        <ueiMatch>\n'
  if (process) s += `            <process-match expression="${xmlEscape(process)}"/>\n`
  s += `            <match type="regex" expression="${xmlEscape(regex)}"/>\n`
  s += `            <uei>${xmlEscape(uei)}</uei>\n`
  params.forEach((name, i) => {
    s += `            <parameter-assignment matching-group="${i + 1}" parameter-name="${xmlEscape(name)}"/>\n`
  })
  return s + '        </ueiMatch>\n'
}

export function syslogFileXml(rule) {
  return '<?xml version="1.0" encoding="UTF-8"?>\n<syslogd-configuration-group>\n    <ueiList>\n' +
    ueiMatchXml(rule) + '    </ueiList>\n</syslogd-configuration-group>\n'
}

export function eventXml(ev) {
  const lines = [
    '<event xmlns="http://xmlns.opennms.org/xsd/eventconf">',
    `   <uei>${xmlEscape(ev.uei)}</uei>`,
    `   <event-label>${xmlEscape(ev.label)}</event-label>`,
    `   <descr>${xmlEscape(ev.descr)}</descr>`,
    `   <logmsg dest="logndisplay">${xmlEscape(ev.logmsg)}</logmsg>`,
    `   <severity>${xmlEscape(ev.severity)}</severity>`
  ]
  if (ev.alarm) {
    let a = `   <alarm-data reduction-key="${xmlEscape(ev.reductionKey)}" alarm-type="${ev.alarmType}"`
    if (ev.alarmType === 2 && ev.clearKey) a += ` clear-key="${xmlEscape(ev.clearKey)}"`
    a += ` auto-clean="${ev.autoClean ? 'true' : 'false'}"/>`
    lines.push(a)
  }
  lines.push('</event>')
  return lines.join('\n')
}

export function eventFileXml(ev) {
  return eventFileFromXml(eventXml(ev))
}

/** Wraps one <event xmlns="…eventconf"> definition into a complete events file. */
export function eventFileFromXml(xml) {
  const body = xml.trim().replace(/^<event\s+xmlns="http:\/\/xmlns\.opennms\.org\/xsd\/eventconf"/, '<event').split('\n').map((l) => '   ' + l).join('\n')
  return `<?xml version="1.0" encoding="UTF-8"?>\n<events xmlns="http://xmlns.opennms.org/xsd/eventconf">\n${body}\n</events>\n`
}

/** A readable UEI suggestion: Cisco-style mnemonics first, otherwise the process and the first words. */
export function suggestUei(message, process) {
  // Cisco-style %FACILITY-SEVERITY-MNEMONIC, which Syslogd usually takes as the process name
  const mnemonic = /%([A-Z0-9_]+)-\d-([A-Z0-9_]+)/.exec(process || '') || /%([A-Z0-9_]+)-\d-([A-Z0-9_]+)/.exec(message)
  if (mnemonic) return `uei.opennms.org/syslog/custom/${mnemonic[1].toLowerCase()}/${mnemonic[2]}`
  const words = (message.match(/[A-Za-z]{2,}/g) || []).slice(0, 4)
  const slug = words.map((w, i) => (i === 0 ? w.toLowerCase() : w[0].toUpperCase() + w.slice(1).toLowerCase())).join('') || 'message'
  const proc = (process || '').replace(/[^A-Za-z0-9_-]/g, '')
  return `uei.opennms.org/syslog/custom/${proc ? proc + '/' : ''}${slug}`
}

/** Log message: the message text with captured values as %parm[name]% and other variable parts as "…". */
export function suggestLogmsg(parts) {
  let s = ''
  for (const p of activeParts(parts)) {
    if (p.mode === 'capture') s += `%parm[${p.name}]%`
    else if (p.mode === 'match') s += '…'
    else s += p.text
  }
  return s.replace(/\s+/g, ' ').trim()
}

export function suggestReductionKey(parts) {
  const keyParts = captures(parts).filter((p) => p.kind !== 'TIME' && p.valueType !== 'rest').map((p) => `%parm[${p.name}]%`)
  return ['%uei%', '%dpname%', '%nodeid%', '%interface%', ...keyParts].join(':')
}

export function download(filename, text, type = 'application/xml') {
  const url = URL.createObjectURL(new Blob([text], { type }))
  const a = document.createElement('a')
  a.href = url
  a.download = filename
  document.body.appendChild(a)
  a.click()
  a.remove()
  setTimeout(() => URL.revokeObjectURL(url), 1000)
}
