<template>
  <div class="si-table-wrap">
    <table class="si-table">
      <thead>
        <tr>
          <th class="chev"><span class="visually-hidden">Expand</span></th>
          <th class="rank">#</th>
          <th>{{ masked ? 'Message pattern' : 'Message' }}</th>
          <th class="num">Events</th>
          <th class="num">Share</th>
          <th class="num">Nodes</th>
          <th>Severity</th>
          <th>Last seen</th>
          <th>Trend</th>
        </tr>
      </thead>
      <tbody>
        <template v-for="g in groups" :key="g.rank + g.key">
          <tr
            class="row"
            :class="{ expanded: open.has(g.rank) }"
            tabindex="0"
            :aria-expanded="open.has(g.rank)"
            @click="toggle(g.rank)"
            @keydown.enter.prevent="toggle(g.rank)"
            @keydown.space.prevent="toggle(g.rank)"
          >
            <td class="chev">
              <svg viewBox="0 0 24 24" aria-hidden="true"><path fill="none" d="M9 6l6 6-6 6" stroke="currentColor" stroke-width="2" stroke-linecap="round" stroke-linejoin="round" /></svg>
            </td>
            <td class="rank num">{{ g.rank }}</td>
            <td class="msg">
              <MessageText :text="g.key" :masked="masked" />
              <div v-if="masked && g.variants > 1" class="example" :title="g.sample">e.g. {{ g.sample }}</div>
            </td>
            <td class="si-count num">
              <div class="n">{{ fmtNumber(g.count) }}</div>
              <div class="si-bar" aria-hidden="true"><div :style="{ width: barWidth(g.count) }"></div></div>
            </td>
            <td class="num">{{ fmtPercent(g.percent) }}</td>
            <td class="num">{{ fmtNumber(g.sources) }}</td>
            <td>
              <div class="si-sevs">
                <span v-for="(n, sev) in g.severities" :key="sev" class="si-sev" :class="ONMS_SEVERITY[sev] || 'other'" :title="`${fmtNumber(n)} ${sev}`">
                  <i></i>{{ sev }}
                </span>
                <span v-if="Object.keys(g.otherUeis).length" class="si-sev other" :title="Object.keys(g.otherUeis).join('\n')">
                  <i></i>{{ Object.keys(g.otherUeis).length }} other UEI{{ Object.keys(g.otherUeis).length > 1 ? 's' : '' }}
                </span>
              </div>
            </td>
            <td class="muted" :title="fmtDateTime(g.lastSeen)" style="white-space: nowrap">{{ fmtAgo(g.lastSeen) }}</td>
            <td><Sparkline :values="g.series" /></td>
          </tr>
          <tr v-if="open.has(g.rank)" class="si-details">
            <td colspan="9">
              <div class="grid">
                <div class="raw" v-if="masked">{{ g.sample }}</div>
                <div>
                  <h3>Summary</h3>
                  <ul>
                    <li><span>Events</span><span class="num">{{ fmtNumber(g.count) }}</span></li>
                    <li v-if="masked"><span>Distinct messages</span><span class="num">{{ fmtNumber(g.variants) }}</span></li>
                    <li><span>First seen</span><span>{{ fmtDateTime(g.firstSeen) }}</span></li>
                    <li><span>Last seen</span><span>{{ fmtDateTime(g.lastSeen) }}</span></li>
                  </ul>
                </div>
                <div>
                  <h3>Top nodes</h3>
                  <ul>
                    <li v-for="s in g.topSources" :key="s.key">
                      <a v-if="s.nodeId" :href="nodeUrl(s.nodeId)" @click.stop>{{ s.label }}</a>
                      <span v-else title="Not a provisioned node: IP address or syslog hostname of the sender">{{ s.label }}</span>
                      <span class="num">{{ fmtNumber(s.count) }}</span>
                    </li>
                  </ul>
                </div>
                <div v-if="Object.keys(g.facilities).length">
                  <h3>Facilities</h3>
                  <ul>
                    <li v-for="(n, f) in g.facilities" :key="f"><span>{{ f }}</span><span class="num">{{ fmtNumber(n) }}</span></li>
                  </ul>
                </div>
                <div v-if="Object.keys(g.severities).length">
                  <h3>Severities</h3>
                  <ul>
                    <li v-for="(n, s) in g.severities" :key="s"><span>{{ s }}</span><span class="num">{{ fmtNumber(n) }}</span></li>
                  </ul>
                </div>
                <div v-if="Object.keys(g.otherUeis).length">
                  <h3>Other UEIs</h3>
                  <ul>
                    <li v-for="(n, u) in g.otherUeis" :key="u"><span style="word-break: break-all">{{ u }}</span><span class="num">{{ fmtNumber(n) }}</span></li>
                  </ul>
                </div>
              </div>
            </td>
          </tr>
        </template>
      </tbody>
    </table>
  </div>
</template>

<script setup>
import { computed, reactive, watch } from 'vue'
import MessageText from './MessageText.vue'
import Sparkline from './Sparkline.vue'
import { fmtAgo, fmtDateTime, fmtNumber, fmtPercent, ONMS_SEVERITY } from '../format'
import { nodeUrl } from '../api'

const props = defineProps({
  groups: { type: Array, required: true },
  masked: { type: Boolean, default: true }
})

const open = reactive(new Set())
watch(() => props.groups, () => open.clear())

const max = computed(() => Math.max(1, ...props.groups.map((g) => g.count)))
const barWidth = (n) => `${Math.max(1, (100 * n) / max.value).toFixed(1)}%`

function toggle(rank) {
  if (open.has(rank)) open.delete(rank)
  else open.add(rank)
}
</script>

<style>
.si .visually-hidden { position: absolute; width: 1px; height: 1px; overflow: hidden; clip: rect(0 0 0 0); white-space: nowrap; }
</style>
