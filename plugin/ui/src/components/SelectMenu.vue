<template>
  <!-- A dropdown drawn by the page instead of the browser: the list shows about eight options and scrolls,
       closes on choice, Esc or a click elsewhere, and offers a filter box when there are many options.
       Keyboard: arrows, Home/End, Enter to choose, Esc to close; typing in the filter narrows the list. -->
  <div ref="root" class="sx-select" :class="{ open, up }" @keydown="onKeydown" @focusout="onFocusOut">
    <button
      ref="trigger"
      type="button"
      class="trigger"
      :disabled="disabled"
      aria-haspopup="listbox"
      :aria-expanded="open"
      :aria-labelledby="labelledby"
      :aria-controls="listId"
      @click="toggle"
    >
      <span class="value">{{ currentLabel || placeholder }}</span>
      <svg viewBox="0 0 24 24" aria-hidden="true"><path fill="currentColor" d="M7 10l5 5 5-5z" /></svg>
    </button>
    <div v-if="open" class="popup">
      <input
        v-if="filterable"
        ref="filterInput"
        v-model="filter"
        type="text"
        class="filter"
        spellcheck="false"
        autocomplete="off"
        placeholder="Type to filter…"
        aria-label="Filter the list"
        :aria-controls="listId"
        :aria-activedescendant="activeId"
      />
      <ul :id="listId" ref="list" role="listbox" :aria-labelledby="labelledby" tabindex="-1" :aria-activedescendant="activeId">
        <template v-for="(g, gi) in shownGroups" :key="gi">
          <li v-if="g.label" class="group" role="presentation">{{ g.label }}</li>
          <li
            v-for="o in g.options"
            :id="optionId(o)"
            :key="o.value"
            role="option"
            :aria-selected="o.value === modelValue"
            :class="{ active: o.value === activeValue, selected: o.value === modelValue }"
            @mousemove="activeValue = o.value"
            @mousedown.prevent
            @click="choose(o.value)"
          >{{ o.label }}</li>
        </template>
        <li v-if="!flat.length" class="empty" role="presentation">Nothing matches “{{ filter }}”.</li>
      </ul>
    </div>
  </div>
</template>

<script setup>
import { computed, nextTick, ref } from 'vue'

const props = defineProps({
  modelValue: { type: [String, Number], default: '' },
  /** [{ label?: string, options: [{ value, label }] }] — a group without a label shows its options without a heading */
  groups: { type: Array, required: true },
  placeholder: { type: String, default: 'Choose…' },
  disabled: { type: Boolean, default: false },
  labelledby: { type: String, default: null },
  /** Show the filter box from this many options on */
  filterFrom: { type: Number, default: 9 },
  /** Options always listed, whatever the filter (e.g. "New source…") */
  pinned: { type: Array, default: () => [] }
})
const emit = defineEmits(['update:modelValue'])

const root = ref(null)
const trigger = ref(null)
const list = ref(null)
const filterInput = ref(null)
const open = ref(false)
const up = ref(false)
const filter = ref('')
const activeValue = ref(null)
const listId = `sx-select-${Math.random().toString(36).slice(2, 8)}`

const all = computed(() => props.groups.flatMap((g) => g.options))
const currentLabel = computed(() => all.value.find((o) => o.value === props.modelValue)?.label)
const filterable = computed(() => all.value.length >= props.filterFrom)
const shownGroups = computed(() => {
  const f = filter.value.trim().toLowerCase()
  if (!f) return props.groups
  return props.groups
    .map((g) => ({ ...g, options: g.options.filter((o) => props.pinned.includes(o.value) || o.label.toLowerCase().includes(f)) }))
    .filter((g) => g.options.length)
})
const flat = computed(() => shownGroups.value.flatMap((g) => g.options))
const optionId = (o) => `${listId}-${String(o.value).replace(/[^A-Za-z0-9_-]/g, '_')}`
const activeId = computed(() => {
  const o = flat.value.find((x) => x.value === activeValue.value)
  return o ? optionId(o) : null
})

function scrollActive() {
  nextTick(() => list.value?.querySelector('[role="option"].active')?.scrollIntoView({ block: 'nearest' }))
}

function show() {
  if (props.disabled) return
  // Open upwards when there is not enough room below (the list is up to ~18rem tall).
  const r = trigger.value.getBoundingClientRect()
  up.value = window.innerHeight - r.bottom < 300 && r.top > window.innerHeight - r.bottom
  filter.value = ''
  activeValue.value = props.modelValue || all.value[0]?.value
  open.value = true
  nextTick(() => {
    ;(filterInput.value || list.value)?.focus()
    scrollActive()
  })
}
function hide(focusTrigger = true) {
  open.value = false
  if (focusTrigger) nextTick(() => trigger.value?.focus())
}
const toggle = () => (open.value ? hide() : show())

function choose(value) {
  emit('update:modelValue', value)
  hide()
}

function move(delta) {
  const items = flat.value
  if (!items.length) return
  let i = items.findIndex((o) => o.value === activeValue.value)
  i = i < 0 ? 0 : Math.min(items.length - 1, Math.max(0, i + delta))
  activeValue.value = items[i].value
  scrollActive()
}

function onKeydown(e) {
  if (!open.value) {
    if (['ArrowDown', 'ArrowUp'].includes(e.key) && e.target === trigger.value) {
      e.preventDefault()
      show()
    }
    return
  }
  const items = flat.value
  switch (e.key) {
    case 'ArrowDown': e.preventDefault(); move(1); break
    case 'ArrowUp': e.preventDefault(); move(-1); break
    case 'PageDown': e.preventDefault(); move(8); break
    case 'PageUp': e.preventDefault(); move(-8); break
    case 'Home': if (e.target !== filterInput.value) { e.preventDefault(); activeValue.value = items[0]?.value; scrollActive() } break
    case 'End': if (e.target !== filterInput.value) { e.preventDefault(); activeValue.value = items[items.length - 1]?.value; scrollActive() } break
    case 'Enter':
      e.preventDefault()
      if (items.some((o) => o.value === activeValue.value)) choose(activeValue.value)
      break
    case 'Escape': e.preventDefault(); e.stopPropagation(); hide(); break
    case 'Tab': hide(false); break
    default:
      // Keep the highlighted option visible while filtering.
      nextTick(() => {
        if (!flat.value.some((o) => o.value === activeValue.value)) activeValue.value = flat.value[0]?.value
        scrollActive()
      })
  }
}

function onFocusOut(e) {
  if (open.value && !root.value.contains(e.relatedTarget)) hide(false)
}
</script>
