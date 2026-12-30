<template>
  <!-- A native modal <dialog>: focus is kept inside, Esc cancels. It stays in the builder's DOM, so the
       theme variables (light and dark) apply to it too. -->
  <dialog ref="dialog" class="sx-dialog" :aria-labelledby="titleId" @cancel.prevent="emit('cancel')">
    <h2 :id="titleId">{{ title }}</h2>
    <div class="body"><slot /></div>
    <div class="buttons">
      <slot name="extra" />
      <span class="spacer"></span>
      <button ref="cancelButton" class="sx-btn" type="button" @click="emit('cancel')">{{ cancelLabel }}</button>
      <button ref="confirmButton" class="sx-btn primary" :class="{ danger }" type="button" @click="emit('confirm')">{{ confirmLabel }}</button>
    </div>
  </dialog>
</template>

<script setup>
import { nextTick, onMounted, ref, watch } from 'vue'

const props = defineProps({
  open: { type: Boolean, default: false },
  title: { type: String, required: true },
  confirmLabel: { type: String, default: 'OK' },
  cancelLabel: { type: String, default: 'Cancel' },
  danger: { type: Boolean, default: false },
  /** Put the focus on Cancel (the safe choice), e.g. when the confirm button discards work. */
  focusCancel: { type: Boolean, default: false }
})
const emit = defineEmits(['confirm', 'cancel'])

const dialog = ref(null)
const confirmButton = ref(null)
const cancelButton = ref(null)
const titleId = `sx-dialog-${Math.random().toString(36).slice(2, 8)}`

function sync(open) {
  const d = dialog.value
  if (!d) return
  if (open && !d.open) {
    d.showModal()
    nextTick(() => (props.focusCancel ? cancelButton : confirmButton).value?.focus())
  } else if (!open && d.open) {
    d.close()
  }
}
watch(() => props.open, sync)
onMounted(() => sync(props.open))
</script>
