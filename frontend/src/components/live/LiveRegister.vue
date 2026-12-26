<script setup lang="ts">
/**
 * 实时名录：已上榜的行在前，候选另列一节；每行 = 名次 · 模型 · 分数仪表 · 覆盖条带 · 核查。
 * - 名次、分数、状态全部来自服务端；领域筛选与文字筛选只隐藏行，名次不重新编号。
 * - 核查面板：宽屏（≥1180px）为右侧粘性侧栏，窄屏在行下原地展开；Esc 关闭并把焦点还给按钮。
 * - 正在核查或在筛选框输入时向父级报告 holding，后台刷新暂缓替换。
 * - 「较上次读取」名次移动只比较本页两次实时读取，不是历史趋势。
 */
import { computed, nextTick, onBeforeUnmount, onMounted, ref, watch } from 'vue';
import { ChevronRight, Search } from 'lucide-vue-next';
import type { LiveBoard, LiveRow } from '@/lib/api/liveRankings';
import type { DomainKey } from '@/lib/labels';
import { BEmptyPlate } from '@/components/bureau';
import CoverageStrip from './CoverageStrip.vue';
import DomainCoverageMap from './DomainCoverageMap.vue';
import LiveInspector from './LiveInspector.vue';
import ScoreInstrument from './ScoreInstrument.vue';
import { boardScoreLabel, evidenceSampleSummary, formatScore, isPendingIdentity, modelLink, rankMovement } from '@/lib/live-ranking';

const props = withDefaults(defineProps<{
  board: LiveBoard;
  previous?: LiveBoard;
  query: { track?: string; metric?: string; source?: string };
  /** 是否显示领域图（总榜） */
  domainMap?: boolean;
  /** 紧凑模式（嵌入基准集页）：不使用侧栏 */
  compact?: boolean;
}>(), { domainMap: true, compact: false });
const emit = defineEmits<{ (e: 'update:holding', v: boolean): void }>();

const uid = Math.random().toString(36).slice(2, 8);
const metric = computed(() => props.board.metric ?? props.query.metric);

/* ---- 宽屏侧栏 ---- */
const wide = ref(false);
let mq: MediaQueryList | null = null;
const onMq = () => { wide.value = !!mq?.matches; };
onMounted(() => {
  if (typeof window === 'undefined' || typeof window.matchMedia !== 'function') return;
  mq = window.matchMedia('(min-width: 1180px)');
  onMq();
  mq.addEventListener?.('change', onMq);
});
onBeforeUnmount(() => mq?.removeEventListener?.('change', onMq));
const sideMode = computed(() => wide.value && !props.compact);

/* ---- 行 / 筛选 ---- */
const keyOf = (row: LiveRow, i: number) => row.key || `row-${i}`;
const rows = computed(() => (props.board.entries ?? []).map((row, i) => ({ row, key: keyOf(row, i) })));
const domain = ref<DomainKey | null>(null);
const text = ref('');
const textFocused = ref(false);
const needle = computed(() => text.value.trim().toLocaleLowerCase('zh-CN'));
function visible(row: LiveRow): boolean {
  if (domain.value && !row.domains?.some((d) => d.category === domain.value && d.score != null)) return false;
  if (needle.value) {
    const hay = [row.model, row.configuration?.provider, row.configuration?.harness].filter(Boolean).join(' ').toLocaleLowerCase('zh-CN');
    if (!hay.includes(needle.value)) return false;
  }
  return true;
}
const ranked = computed(() => rows.value.filter((r) => r.row.status === 'RANKED' && r.row.rank != null));
const candidates = computed(() => rows.value.filter((r) => !(r.row.status === 'RANKED' && r.row.rank != null)));
const shownRanked = computed(() => ranked.value.filter((r) => visible(r.row)));
const shownCandidates = computed(() => candidates.value.filter((r) => visible(r.row)));
const filtering = computed(() => !!domain.value || !!needle.value);
const hiddenCount = computed(() => rows.value.length - shownRanked.value.length - shownCandidates.value.length);
function clearFilters() { domain.value = null; text.value = ''; }
watch(() => props.board.scope, () => { domain.value = null; });

/* ---- 核查 ---- */
const selected = ref<string | null>(null);
const selectedRow = computed(() => rows.value.find((r) => r.key === selected.value)?.row);
watch(selectedRow, (r) => { if (!r && selected.value) selected.value = null; });
const btnRefs = new Map<string, HTMLElement>();
function setBtn(key: string, el: unknown) { if (el instanceof HTMLElement) btnRefs.set(key, el); else btnRefs.delete(key); }
async function toggle(key: string) {
  selected.value = selected.value === key ? null : key;
  if (selected.value && sideMode.value) {
    await nextTick();
    document.getElementById(`live-ins-${uid}`)?.focus({ preventScroll: true });
  }
}
async function close() {
  const key = selected.value;
  selected.value = null;
  await nextTick();
  if (key) btnRefs.get(key)?.focus();
}
function onKey(e: KeyboardEvent) {
  if (e.key === 'Escape' && selected.value && !e.defaultPrevented) { e.stopPropagation(); void close(); }
}

watch(() => !!selected.value || textFocused.value, (v) => emit('update:holding', v), { immediate: true });

/* ---- 汇总 ---- */
const movement = (row: LiveRow) => rankMovement(props.previous, row);
const moveText = (row: LiveRow) => {
  const m = movement(row);
  if (!m) return '';
  return m.kind === 'new' ? '新上榜' : m.kind === 'up' ? `↑${m.by}` : `↓${m.by}`;
};
const moveLabel = (row: LiveRow) => {
  const m = movement(row);
  if (!m) return '';
  return m.kind === 'new' ? '较上次读取：新上榜' : `较上次读取：${m.kind === 'up' ? '上升' : '下降'} ${m.by} 名`;
};
const cfgLine = (row: LiveRow) => {
  const c = row.configuration;
  if (!c) return '';
  return [c.provider, c.harness && `${c.harness}${c.harnessVersion ? ` ${c.harnessVersion}` : ''}`, metric.value === 'RULE_SCORE' && c.reasoningEffort ? `推理强度 ${c.reasoningEffort}` : '']
    .filter(Boolean).join(' · ');
};
const covLine = (row: LiveRow) => {
  const b = `${row.coveredBenchmarks ?? 0} / ${row.totalBenchmarks ?? props.board.members?.length ?? 0} 项基准`;
  return props.board.scope === 'SUITE' ? b : `${b} · ${row.coveredDomains ?? 0} / ${row.totalDomains ?? 7} 个领域`;
};
</script>

<template>
  <div class="register" :class="{ 'has-side': sideMode && selectedRow }" @keydown="onKey">
    <DomainCoverageMap v-if="domainMap && board.scope !== 'SUITE' && board.members?.length" v-model="domain" :board="board" class="reg-map" />

    <div v-if="rows.length" class="reg-tools">
      <label class="reg-search">
        <span class="sr-only">筛选模型</span>
        <Search :size="16" aria-hidden="true" />
        <input v-model="text" type="search" placeholder="筛选模型或提供方" autocomplete="off" @focus="textFocused = true" @blur="textFocused = false" />
      </label>
      <p class="prov reg-count" aria-live="polite">
        <template v-if="filtering">显示 {{ shownRanked.length + shownCandidates.length }} / {{ rows.length }} · 名次保持总榜名次 <button type="button" class="linkish" @click="clearFilters">清除筛选</button></template>
        <template v-else>{{ ranked.length }} 个已上榜 · {{ candidates.length }} 个候选</template>
      </p>
    </div>

    <div class="reg-body">
      <div class="reg-main">
        <BEmptyPlate v-if="!board.members?.length" title="还没有基准达到样本线" :detail="board.scope === 'SUITE' ? '这个基准集的成员都还没有模型达到样本线；结果会在达标后自动出现。' : '任何一项基准中，某个模型的独立样本达到门槛后，该基准自动收录，模型随即上榜。'" />
        <BEmptyPlate v-else-if="!rows.length" title="当前口径下暂无模型" detail="换一个计分口径或成绩出处看看；已有作品与投票保留在各基准页面。" />
        <BEmptyPlate v-else-if="filtering && hiddenCount === rows.length" title="没有符合筛选的模型" detail="清除筛选即可看到全部模型。" />

        <template v-if="shownRanked.length">
          <div class="reg-head" aria-hidden="true"><span>名次</span><span>模型</span><span>{{ boardScoreLabel(board) }}</span><span>覆盖与参评</span><span></span></div>
          <ol class="reg-list" aria-label="已上榜模型">
            <li v-for="{ row, key } in shownRanked" :key="key" class="reg-row" :class="{ open: selected === key, top: row.rank === 1 }">
              <div class="rw-main">
                <span class="rw-rank"><b>{{ row.rank }}</b><small v-if="moveText(row)" class="rw-move" :class="movement(row)?.kind" :title="moveLabel(row)" :aria-label="moveLabel(row)">{{ moveText(row) }}</small></span>
                <div class="rw-id">
                  <RouterLink v-if="modelLink(row, query)" :to="modelLink(row, query)!" class="rw-name">{{ row.model }}</RouterLink>
                  <b v-else class="rw-name">{{ row.model }}</b>
                  <span v-if="isPendingIdentity(row)" class="rw-decl" title="模型名称来自上传者声明，尚未归名确认">声明</span>
                  <div v-if="cfgLine(row)" class="prov">{{ cfgLine(row) }}</div>
                </div>
                <div class="rw-score">
                  <b class="rw-num" :aria-label="`${boardScoreLabel(board)} ${formatScore(metric, row.score)}`">{{ formatScore(metric, row.score) }}</b>
                  <ScoreInstrument :value="row.score" :metric="metric" :label="row.model ?? ''" :score-name="boardScoreLabel(board)" />
                  <span v-if="row.scoreAdjustment?.applied && row.observedScore != null" class="prov rw-observed">已测表现 {{ formatScore(metric, row.observedScore) }}</span>
                </div>
                <div class="rw-cov">
                  <CoverageStrip :board="board" :row="row" :label="row.model" />
                  <span class="prov">{{ covLine(row) }}</span>
                  <span v-if="row.scoreAdjustment?.applied" class="prov rw-evidence">{{ evidenceSampleSummary(row.scoreAdjustment) }}<template v-if="row.scoreAdjustment.benchmarkFamilies === 1"> · 仅测 1 项</template><template v-if="(row.scoreAdjustment.independentSamples ?? 0) < 10"> · 样本较少</template></span>
                </div>
                <button :ref="(el) => setBtn(key, el)" type="button" class="rw-toggle" :aria-expanded="selected === key" :aria-controls="sideMode ? `live-ins-${uid}` : `live-ins-${uid}-${key}`" @click="toggle(key)">
                  <span>核查</span><ChevronRight :size="16" aria-hidden="true" />
                </button>
              </div>
              <div v-if="!sideMode && selected === key" :id="`live-ins-${uid}-${key}`" class="rw-inline">
                <LiveInspector :board="board" :row="row" :query="query" @close="close" />
              </div>
            </li>
          </ol>
        </template>

        <section v-if="shownCandidates.length" class="reg-cands" :aria-labelledby="`cand-h-${uid}`">
          <h3 :id="`cand-h-${uid}`" class="cand-title">候选 <small>{{ shownCandidates.length }}</small></h3>
          <p class="prov cand-note">已有结果，但还没有任何一项基准达到样本线，或缺少可比较的对比链接。候选不排名次。</p>
          <ul class="reg-list" aria-label="候选模型">
            <li v-for="{ row, key } in shownCandidates" :key="key" class="reg-row cand" :class="{ open: selected === key }">
              <div class="rw-main">
                <span class="rw-rank cand-mark">候选</span>
                <div class="rw-id">
                  <RouterLink v-if="modelLink(row, query)" :to="modelLink(row, query)!" class="rw-name">{{ row.model }}</RouterLink>
                  <b v-else class="rw-name">{{ row.model }}</b>
                  <span v-if="isPendingIdentity(row)" class="rw-decl" title="模型名称来自上传者声明，尚未归名确认">声明</span>
                  <div v-if="cfgLine(row)" class="prov">{{ cfgLine(row) }}</div>
                </div>
                <div class="rw-score">
                  <b class="rw-num">{{ formatScore(metric, row.score) }}</b>
                  <ScoreInstrument :value="row.score" :metric="metric" :label="row.model ?? ''" />
                </div>
                <div class="rw-cov">
                  <CoverageStrip :board="board" :row="row" :label="row.model" />
                  <span class="prov">{{ covLine(row) }}</span>
                </div>
                <button :ref="(el) => setBtn(key, el)" type="button" class="rw-toggle" :aria-expanded="selected === key" :aria-controls="sideMode ? `live-ins-${uid}` : `live-ins-${uid}-${key}`" @click="toggle(key)">
                  <span>核查</span><ChevronRight :size="16" aria-hidden="true" />
                </button>
              </div>
              <div v-if="!sideMode && selected === key" :id="`live-ins-${uid}-${key}`" class="rw-inline">
                <LiveInspector :board="board" :row="row" :query="query" @close="close" />
              </div>
            </li>
          </ul>
        </section>

        <div class="reg-legend" aria-label="条带图例">
          <span><i class="lg g-ranked"></i>已计入</span>
          <span><i class="lg g-short"></i>样本不足</span>
          <span><i class="lg g-awaiting"></i>待评分</span>
          <span><i class="lg g-missing"></i>未测（不记零分）</span>
          <span><i class="lg g-disconnected"></i>缺少对比链接</span>
          <span><i class="lg g-unconfirmed"></i>模型待归名</span>
          <span><i class="lg g-excluded"></i>已排除 / 不可用</span>
        </div>
      </div>

      <aside v-if="sideMode && selectedRow" :id="`live-ins-${uid}`" class="reg-side" tabindex="-1" aria-label="核查面板">
        <LiveInspector :board="board" :row="selectedRow" :query="query" @close="close" />
      </aside>
    </div>
  </div>
</template>

<style scoped>
.register { min-width: 0; }
.reg-map { margin-bottom: 16px; }
.reg-tools { display: flex; flex-wrap: wrap; align-items: center; gap: 8px 16px; margin: 0 0 8px; }
.reg-search { display: inline-flex; align-items: center; gap: 8px; border: 1px solid var(--hairline-dark); background: var(--card); padding: 0 10px; min-height: 40px; flex: 0 1 320px; min-width: 0; color: var(--ink-3); border-radius: var(--radius-xs); }
.reg-search:focus-within { border-color: var(--ink); }
.reg-search input { border: 0; outline: 0; background: transparent; font: inherit; font-size: var(--text-small); color: var(--ink); width: 100%; min-width: 0; }
.reg-count { margin: 0; flex: 1 1 auto; }
.linkish { border: 0; background: none; padding: 0 0 0 6px; color: var(--seal); text-decoration: underline; cursor: pointer; font: inherit; }

.reg-body { display: grid; grid-template-columns: minmax(0, 1fr); gap: 24px; align-items: start; }
.has-side .reg-body { grid-template-columns: minmax(0, 1fr) minmax(360px, 420px); }
.reg-side { position: sticky; top: 84px; max-height: calc(100vh - 100px); overflow: auto; outline: none; }
.reg-side:focus-visible { outline: 2px solid var(--seal); outline-offset: 2px; }

.reg-head, .rw-main { display: grid; grid-template-columns: 64px minmax(0, 1.3fr) minmax(130px, .8fr) minmax(180px, 1.2fr) 84px; gap: 16px; align-items: center; }
.has-side .reg-head, .has-side .rw-main { grid-template-columns: 56px minmax(0, 1fr) minmax(110px, .7fr) minmax(150px, 1fr) 76px; gap: 12px; }
.reg-head { padding: 0 12px 8px; border-bottom: 1px solid var(--ink); font-family: var(--mono); font-size: var(--text-meta); color: var(--ink-3); }
.reg-list { list-style: none; padding: 0; margin: 0; }
.reg-row { border-bottom: 1px solid var(--hairline); transition: background var(--dur-fast); }
.reg-row:hover, .reg-row.open { background: var(--hover-wash); }
.reg-row.open { box-shadow: inset 3px 0 0 var(--seal); }
.rw-main { padding: 12px; }
.rw-rank { display: grid; justify-items: center; gap: 2px; }
.rw-rank b { font-family: var(--serif); font-size: var(--text-section-title); font-weight: 700; color: var(--ink-2); line-height: 1; }
.reg-row.top .rw-rank b { color: var(--seal); }
.rw-move { font-family: var(--mono); font-size: 12px; color: var(--ink-3); }
.rw-move.up { color: var(--olive); }
.rw-move.down { color: var(--amber); }
.rw-move.new { color: var(--seal); }
.cand-mark { font-family: var(--mono); font-size: var(--text-meta); font-weight: 600; color: var(--amber); border: 1px dashed currentColor; padding: 4px 2px; text-align: center; border-radius: var(--radius-xs); }
.rw-id { min-width: 0; overflow-wrap: anywhere; }
.rw-name { font-weight: 700; font-size: var(--text-body); color: var(--ink); }
a.rw-name { text-decoration: none; border-bottom: 1px solid var(--hairline-dark); }
a.rw-name:hover { border-bottom-color: var(--seal); color: var(--seal); }
.rw-decl { display: inline-block; margin-left: 8px; padding: 0 6px; font-family: var(--mono); font-size: 12px; color: var(--amber); border: 1px dotted var(--amber); vertical-align: 2px; }
.rw-id .prov { margin-top: 2px; }
.rw-score { display: grid; gap: 4px; min-width: 0; }
.rw-observed { grid-column: 1 / -1; }
.rw-evidence { overflow-wrap: anywhere; }
.rw-num { font-family: var(--mono); font-size: 22px; font-variant-numeric: tabular-nums; color: var(--ink); line-height: 1.1; }
.reg-row:not(.cand) .rw-num { color: var(--seal); }
.reg-row.cand .rw-num { color: var(--ink-3); }
.rw-cov { display: grid; gap: 4px; min-width: 0; }
.rw-toggle {
  display: inline-flex; align-items: center; justify-content: center; gap: 4px; min-height: 36px; padding: 0 10px;
  border: 1px solid var(--hairline-dark); background: var(--card); cursor: pointer; border-radius: var(--radius-xs);
  font-family: var(--mono); font-size: var(--text-meta); color: var(--ink-2);
}
.rw-toggle svg { transition: transform var(--dur-base) var(--ease-out-emphasis); }
.rw-toggle:hover { border-color: var(--ink); color: var(--ink); }
.rw-toggle[aria-expanded="true"] { border-color: var(--seal); color: var(--seal); }
.rw-toggle[aria-expanded="true"] svg { transform: rotate(90deg); }
.rw-inline { padding: 0 12px 16px 92px; }

.reg-cands { margin-top: 28px; }
.cand-title { margin: 0; font-size: var(--text-emphasis); font-family: var(--serif); }
.cand-title small { font-family: var(--mono); font-size: var(--text-meta); color: var(--ink-3); margin-left: 6px; }
.cand-note { margin: 4px 0 8px; }

.reg-legend { display: flex; flex-wrap: wrap; gap: 6px 16px; margin-top: 16px; font-family: var(--mono); font-size: 12px; color: var(--ink-3); }
.reg-legend span { display: inline-flex; align-items: center; gap: 6px; }
.lg { display: inline-block; width: 10px; height: 12px; border: 1px solid var(--ink-2); box-sizing: border-box; position: relative; }
.lg.g-ranked { background: var(--ink); border-color: var(--ink); }
.lg.g-short { border-color: var(--amber); background: linear-gradient(to top, var(--amber) 50%, transparent 50%); }
.lg.g-awaiting { border-color: var(--ink-3); }
.lg.g-missing { border: 1px dashed var(--hairline-dark); }
.lg.g-disconnected { border-color: var(--amber); }
.lg.g-disconnected::after { content: ""; position: absolute; left: 50%; top: 15%; bottom: 15%; width: 1px; background: var(--amber); transform: rotate(25deg); }
.lg.g-unconfirmed { border-color: var(--amber); border-style: dotted; background: color-mix(in srgb, var(--amber) 22%, transparent); }
.lg.g-excluded { border-color: var(--hairline-dark); background: repeating-linear-gradient(135deg, transparent 0 2px, var(--hairline-dark) 2px 3px); }

@media (max-width: 1100px) {
  .reg-head { display: none; }
  .rw-main, .has-side .rw-main { grid-template-columns: 52px minmax(0, 1fr) auto; grid-template-areas: "rank id toggle" "rank score score" "rank cov cov"; row-gap: 10px; }
  .rw-rank { grid-area: rank; align-self: start; }
  .rw-id { grid-area: id; }
  .rw-score { grid-area: score; grid-template-columns: 72px minmax(0, 1fr); align-items: center; gap: 12px; }
  .rw-cov { grid-area: cov; }
  .rw-toggle { grid-area: toggle; align-self: start; }
  .rw-inline { padding-left: 12px; }
}
@media (max-width: 760px) {
  .reg-search { flex: 1 1 100%; min-height: 44px; }
  .rw-main, .has-side .rw-main { padding: 12px 6px; column-gap: 10px; }
  .rw-rank b { font-size: var(--text-emphasis); }
  .rw-num { font-size: var(--text-emphasis); }
  .rw-toggle { min-height: 44px; }
  .rw-inline { padding: 0 0 12px; }
}
@media (prefers-reduced-motion: reduce) {
  .reg-row, .rw-toggle svg { transition: none; }
}
</style>
