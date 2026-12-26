<script setup lang="ts">
/**
 * 实时状态行：数据截至时间、上次读取、自动刷新开关与手动刷新。
 * - 有变化但用户正在核查/输入时，显示「有新数据」提示，由用户决定何时替换。
 * - 后台刷新失败只提示，不清空已显示的数据。
 * - 读屏只播报「有新数据 / 刷新失败」，不播报每 15 秒变化的相对时间。
 */
import { computed, onBeforeUnmount, onMounted, ref } from 'vue';
import { Pause, Play, RefreshCw } from 'lucide-vue-next';
import { describeError } from '@/lib/errors';

const props = defineProps<{
  asOf?: string | null;
  lastReadAt: number | null;
  refreshing: boolean;
  auto: boolean;
  hasPending: boolean;
  backgroundError?: unknown;
  /** 正在核查某行或在筛选框输入时为 true，用于解释为何暂缓替换 */
  holding?: boolean;
}>();
const emit = defineEmits<{ (e: 'refresh'): void; (e: 'update:auto', v: boolean): void; (e: 'apply'): void }>();

const now = ref(Date.now());
let ticker: ReturnType<typeof setInterval> | null = null;
onMounted(() => { ticker = setInterval(() => { now.value = Date.now(); }, 15_000); });
onBeforeUnmount(() => { if (ticker) clearInterval(ticker); });

function ago(ms: number): string {
  const s = Math.max(0, Math.round(ms / 1000));
  if (s < 20) return '刚刚';
  if (s < 60) return `${s} 秒前`;
  const m = Math.round(s / 60);
  if (m < 60) return `${m} 分钟前`;
  return `${Math.round(m / 60)} 小时前`;
}
const readText = computed(() => (props.lastReadAt == null ? '尚未读取' : `${ago(now.value - props.lastReadAt)}读取`));
const asOfText = computed(() => {
  if (!props.asOf) return '';
  const d = new Date(props.asOf);
  if (Number.isNaN(d.getTime())) return props.asOf;
  return d.toLocaleString('zh-CN', { hour12: false, month: '2-digit', day: '2-digit', hour: '2-digit', minute: '2-digit', second: '2-digit' });
});
</script>

<template>
  <div class="live-status" :class="{ paused: !auto }">
    <span class="ls-dot" :class="{ on: auto && !backgroundError, busy: refreshing }" aria-hidden="true"></span>
    <span class="ls-text">
      <b>{{ auto ? '实时' : '已暂停自动刷新' }}</b>
      <span v-if="asOfText"> · 数据截至 <time :datetime="asOf ?? undefined">{{ asOfText }}</time></span>
      <span> · {{ readText }}</span>
      <span v-if="refreshing" class="ls-busy"> · 正在更新</span>
    </span>
    <span class="ls-actions">
      <button type="button" class="btn sm ghost" :aria-pressed="!auto" @click="emit('update:auto', !auto)">
        <component :is="auto ? Pause : Play" :size="14" aria-hidden="true" />{{ auto ? '暂停自动刷新' : '恢复自动刷新' }}
      </button>
      <button type="button" class="btn sm" :class="{ busy: refreshing }" :disabled="refreshing" @click="emit('refresh')">
        <RefreshCw :size="14" aria-hidden="true" />立即刷新
      </button>
    </span>
    <div class="ls-live" aria-live="polite">
      <p v-if="hasPending" class="ls-notice">
        <span>有新数据{{ holding ? '，为不打断你的查看暂未替换' : '' }}。</span>
        <button type="button" class="btn sm seal" @click="emit('apply')">显示最新</button>
      </p>
      <p v-if="backgroundError" class="ls-notice warn">自动刷新失败（{{ describeError(backgroundError) }}），仍显示上次读取的数据，稍后自动重试。</p>
    </div>
  </div>
</template>

<style scoped>
.live-status { display: flex; flex-wrap: wrap; align-items: center; gap: 8px 12px; padding: 10px 0; border-top: 1px solid var(--ink); border-bottom: 1px solid var(--hairline); font-family: var(--mono); font-size: var(--text-meta); color: var(--ink-2); }
.ls-dot { width: 9px; height: 9px; border-radius: 50%; border: 1px solid var(--ink-3); flex: none; }
.ls-dot.on { background: var(--seal); border-color: var(--seal); }
.ls-dot.on.busy { animation: ls-pulse 1.2s var(--ease-out-emphasis) infinite; }
@keyframes ls-pulse { 50% { opacity: .35; } }
.ls-text { flex: 1 1 260px; min-width: 0; }
.ls-text b { color: var(--ink); font-weight: 600; }
.ls-actions { display: inline-flex; flex-wrap: wrap; gap: 8px; }
.ls-actions .btn { display: inline-flex; align-items: center; gap: 6px; }
.ls-live { flex-basis: 100%; }
.ls-live:empty { display: none; }
.ls-notice { display: flex; flex-wrap: wrap; align-items: center; gap: 8px 12px; margin: 4px 0 0; padding: 8px 10px; border-left: 3px solid var(--seal); background: var(--seal-soft); color: var(--ink); }
.ls-notice.warn { border-left-color: var(--amber); background: color-mix(in srgb, var(--amber) 12%, transparent); }
@media (prefers-reduced-motion: reduce) { .ls-dot.on.busy { animation: none; opacity: .6; } }
@media (max-width: 760px) {
  .ls-actions { width: 100%; }
  .ls-actions .btn { flex: 1 1 0; justify-content: center; min-height: 44px; }
}
</style>
