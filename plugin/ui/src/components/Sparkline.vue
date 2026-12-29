<template>
  <svg class="si-spark" :width="width" :height="height" :viewBox="`0 0 ${width} ${height}`" role="img" :aria-label="label">
    <path class="area" :d="area" />
    <path class="line" :d="line" />
  </svg>
</template>

<script setup>
import { computed } from 'vue'

const props = defineProps({
  values: { type: Array, required: true },
  width: { type: Number, default: 96 },
  height: { type: Number, default: 24 }
})

const points = computed(() => {
  const v = props.values
  const max = Math.max(1, ...v)
  const pad = 2
  const step = v.length > 1 ? (props.width - pad * 2) / (v.length - 1) : 0
  return v.map((n, i) => [pad + i * step, props.height - pad - (n / max) * (props.height - pad * 2)])
})

const line = computed(() => points.value.map(([x, y], i) => `${i ? 'L' : 'M'}${x.toFixed(1)},${y.toFixed(1)}`).join(''))
const area = computed(() => {
  const p = points.value
  if (!p.length) return ''
  const base = props.height - 2
  return `${line.value}L${p[p.length - 1][0].toFixed(1)},${base}L${p[0][0].toFixed(1)},${base}Z`
})
const label = computed(() => {
  const v = props.values
  const peak = Math.max(0, ...v)
  return `Trend over the time range; peak ${peak} events in one interval`
})
</script>
