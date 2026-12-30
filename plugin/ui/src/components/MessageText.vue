<template>
  <span class="pattern">
    <template v-for="(part, i) in parts" :key="i">
      <span v-if="part.token" class="sx-token" :title="TOKEN_HELP[part.token]">{{ part.token }}</span>
      <template v-else>{{ part.text }}</template>
    </template>
  </span>
</template>

<script setup>
import { computed } from 'vue'
import { tokenize, TOKEN_HELP } from '../format'

const props = defineProps({
  text: { type: String, required: true },
  // Exact messages are shown verbatim: a literal "<IP>" in a device message is not a placeholder.
  masked: { type: Boolean, default: true }
})

const parts = computed(() => (props.masked ? tokenize(props.text) : [{ text: props.text }]))
</script>
