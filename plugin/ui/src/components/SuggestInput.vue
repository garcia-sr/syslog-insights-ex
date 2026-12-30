<template>
  <!-- A text box with a suggestion list drawn by the page (instead of a browser <datalist>): at most about eight
       suggestions are visible and the list scrolls. Arrows move, Enter picks, Esc closes. -->
  <div ref="root" class="sx-select sx-suggest" :class="{ open: showList, up }" @focusout="onFocusOut">
    <input
      :id="inputId"
      ref="input"
      :value="modelValue"
      type="text"
      class="mono"
      spellcheck="false"
      autocomplete="off"
      role="combobox"
      aria-autocomplete="list"
      :aria-expanded="showList"
      :aria-controls="listId"
      :aria-activedescendant="active >= 0 ? `${listId}-${active}` : null"
      :placeholder="placeholder"
      @input="onInput"
      @focus="onFocus"
      @keydown="onKeydown"
    />
    <div v-if="showList" class="popup">
      <ul :id="listId" ref="list" role="listbox">
        <li
          v-for="(s, i) in suggestions"
          :id="`${listId}-${i}`"
          :key="s.value + i"
          role="option"
          :aria-selected="i === active"
          :class="{ active: i === active }"
          @mousemove="active = i"
          @mousedown.prevent
          @click="pick(s.value)"
        >
          <span class="mono">{{ s.value }}</span>
          <span v-if="s.detail" class="detail">{{ s.detail }}</span>
        </li>
      </ul>
    </div>
  </div>
</template>

<script setup>
import { computed, nextTick, ref, watch } from 'vue'

const props = defineProps({
  modelValue: { type: String, default: '' },
  /** [{ value, detail? }] */
  suggestions: { type: Array, default: () => [] },
  placeholder: { type: String, default: '' },
  inputId: { type: String, default: null }
})
const emit = defineEmits(['update:modelValue'])

const root = ref(null)
const input = ref(null)
const list = ref(null)
const open = ref(false)
const up = ref(false)
const active = ref(-1)
const listId = `sx-suggest-${Math.random().toString(36).slice(2, 8)}`

// Hide the list when the only suggestion is exactly what is typed already.
const showList = computed(() => open.value && props.suggestions.length > 0
  && !(props.suggestions.length === 1 && props.suggestions[0].value === props.modelValue))

function place() {
  const r = input.value.getBoundingClientRect()
  up.value = window.innerHeight - r.bottom < 300 && r.top > window.innerHeight - r.bottom
}
function onFocus() { place(); open.value = true }
function onInput(e) {
  emit('update:modelValue', e.target.value)
  place()
  open.value = true
  active.value = -1
}
function pick(value) {
  emit('update:modelValue', value)
  open.value = false
  active.value = -1
}
watch(() => props.suggestions, () => { if (active.value >= props.suggestions.length) active.value = -1 })

function scrollActive() {
  nextTick(() => list.value?.querySelector('[role="option"].active')?.scrollIntoView({ block: 'nearest' }))
}
function onKeydown(e) {
  const n = props.suggestions.length
  if (e.key === 'ArrowDown' && n) {
    e.preventDefault()
    open.value = true
    active.value = Math.min(n - 1, active.value + 1)
    scrollActive()
  } else if (e.key === 'ArrowUp' && n) {
    e.preventDefault()
    active.value = Math.max(0, active.value - 1)
    scrollActive()
  } else if (e.key === 'Enter' && showList.value && active.value >= 0) {
    e.preventDefault()
    pick(props.suggestions[active.value].value)
  } else if (e.key === 'Escape' && showList.value) {
    e.preventDefault()
    e.stopPropagation()
    open.value = false
  }
}
function onFocusOut(e) {
  if (!root.value.contains(e.relatedTarget)) open.value = false
}
</script>
