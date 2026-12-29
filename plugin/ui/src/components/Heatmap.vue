<template>
  <div class="si-heatmap">
    <div class="hm" :style="{ gridTemplateColumns: `minmax(12rem, 26rem) repeat(${columns.length}, minmax(1.25rem, ${maxColumn}))` }" role="grid" :aria-label="ariaLabel">
      <template v-for="(row, r) in rows" :key="r">
        <div class="hm-label" role="rowheader" :title="row.title">
          <span class="r">{{ row.rank }}</span><span class="t">{{ row.label }}</span>
        </div>
        <div
          v-for="(v, c) in row.values"
          :key="c"
          class="hm-cell"
          role="gridcell"
          tabindex="-1"
          :aria-label="`${fmtNumber(v)} events, ${columns[c].title}`"
          :style="{ background: color(v) }"
          @mouseenter="show($event, row, c, v)"
          @mousemove="move($event)"
          @mouseleave="hide"
        ></div>
      </template>
      <div></div>
      <div v-for="(col, c) in columns" :key="'c' + c" class="hm-col" :class="{ blank: !col.showLabel }" :title="col.title">{{ col.label }}</div>
    </div>

    <div class="si-legend" aria-hidden="true">
      <span>Fewer</span>
      <div class="ramp"><span v-for="i in 7" :key="i" :style="{ background: `var(--si-seq-${i})` }"></span></div>
      <span>More events (log scale, max {{ fmtNumber(max) }})</span>
      <span style="margin-left: 1rem; display: inline-flex; align-items: center; gap: 0.375rem">
        <span class="ramp"><span style="background: var(--si-seq-0)"></span></span> None
      </span>
    </div>

    <div v-if="tip" ref="tipEl" class="si-tooltip" :style="{ left: tip.x + 'px', top: tip.y + 'px' }">
      <strong>{{ fmtNumber(tip.value) }}</strong> events<br />
      <span>{{ tip.column }}</span>
      <div class="t-msg">#{{ tip.rank }} {{ tip.message }}</div>
    </div>
  </div>
</template>

<script setup>
import { computed, ref } from 'vue'
import { fmtNumber } from '../format'

const props = defineProps({
  // [{ rank, label, title, values: number[] }]
  rows: { type: Array, required: true },
  // [{ label, title, showLabel }]
  columns: { type: Array, required: true },
  ariaLabel: { type: String, default: 'Heatmap' },
  // Widest a column may grow; keeps a 3-node heatmap from turning into wide bars.
  maxColumn: { type: String, default: '1fr' }
})

const max = computed(() => Math.max(1, ...props.rows.flatMap((r) => r.values)))

// Log scale: syslog volumes are heavy-tailed, and on a linear scale one noisy message turns every
// other cell pale. Seven steps of a single blue ramp; zero is its own neutral cell.
function color(v) {
  if (!v) return 'var(--si-seq-0)'
  const step = 1 + Math.min(6, Math.floor((7 * Math.log1p(v)) / Math.log1p(max.value)))
  return `var(--si-seq-${step})`
}

const tip = ref(null)
function show(e, row, c, value) {
  tip.value = { value, column: props.columns[c].title, rank: row.rank, message: row.title, x: 0, y: 0 }
  move(e)
}
const tipEl = ref(null)
function move(e) {
  if (!tip.value) return
  const pad = 14
  // Use the tooltip's real size (max 28rem) so it flips left/up before it leaves the window.
  const w = tipEl.value?.offsetWidth || 448
  const h = tipEl.value?.offsetHeight || 80
  const x = e.clientX + pad + w > window.innerWidth ? e.clientX - pad - w : e.clientX + pad
  const y = e.clientY + pad + h > window.innerHeight ? e.clientY - pad - h : e.clientY + pad
  tip.value.x = Math.max(4, x)
  tip.value.y = Math.max(4, y)
}
const hide = () => { tip.value = null }
</script>
