<template>
  <button
    type="button"
    class="sx-copy"
    :class="state"
    :title="state === 'failed' ? 'Copy failed: select the text and press Ctrl+C / ⌘C' : `Copy ${what}`"
    :aria-label="`Copy ${what}`"
    @click.stop="copy"
  >
    <svg v-if="state === 'copied'" viewBox="0 0 24 24" aria-hidden="true"><path fill="currentColor" d="M9 16.2 4.8 12l-1.4 1.4L9 19 21 7l-1.4-1.4z" /></svg>
    <svg v-else viewBox="0 0 24 24" aria-hidden="true"><path fill="currentColor" d="M16 1H4a2 2 0 0 0-2 2v14h2V3h12V1zm3 4H8a2 2 0 0 0-2 2v14a2 2 0 0 0 2 2h11a2 2 0 0 0 2-2V7a2 2 0 0 0-2-2zm0 16H8V7h11v14z" /></svg>
    <span>{{ state === 'copied' ? 'Copied' : state === 'failed' ? 'Copy failed' : label }}</span>
    <span class="visually-hidden" role="status">{{ state === 'copied' ? `${what} copied to the clipboard` : '' }}</span>
  </button>
</template>

<script setup>
import { onBeforeUnmount, ref } from 'vue'

const props = defineProps({
  text: { type: String, required: true },
  // What is being copied, for the tooltip and screen readers ("message", "process name").
  what: { type: String, default: 'text' },
  label: { type: String, default: 'Copy' }
})

const state = ref('idle')
let timer = null

async function copy() {
  let ok = false
  // The Clipboard API only exists on HTTPS (and localhost). OpenNMS is often opened over plain
  // http://<server>:8980, so fall back to the older select-and-copy method there.
  if (navigator.clipboard && window.isSecureContext) {
    try {
      await navigator.clipboard.writeText(props.text)
      ok = true
    } catch (e) {
      ok = false
    }
  }
  if (!ok) {
    const ta = document.createElement('textarea')
    ta.value = props.text
    ta.setAttribute('readonly', '')
    ta.style.position = 'fixed'
    ta.style.top = '0'
    ta.style.opacity = '0'
    document.body.appendChild(ta)
    ta.select()
    try {
      ok = document.execCommand('copy')
    } catch (e) {
      ok = false
    }
    ta.remove()
  }
  state.value = ok ? 'copied' : 'failed'
  clearTimeout(timer)
  timer = setTimeout(() => { state.value = 'idle' }, ok ? 2000 : 4000)
}

onBeforeUnmount(() => clearTimeout(timer))
</script>
