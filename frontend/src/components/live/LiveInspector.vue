<script setup lang="ts">
/**
 * 行核查：说明某个模型的名次从何而来。
 * 身份声明 → 汇总分与状态 → 领域分（总榜）→ 每项基准的状态、分项分与样本 → 档案链接。
 * 只展示服务端给出的数字；缺失写「—」与原因，不补零、不推算。
 */
import { computed } from 'vue';
import { ExternalLink, X } from 'lucide-vue-next';
import type { LiveBoard, LiveMember, LiveRow } from '@/lib/api/liveRankings';
import { declared } from '@/lib/labels';
import CoverageStrip from './CoverageStrip.vue';
import ScoreInstrument from './ScoreInstrument.vue';
import SampleTally from './SampleTally.vue';
import {
  ROW_STATUS, formatRaw, formatScore, groupMembersByDomain, isPendingIdentity, memberLink, modelLink,
  otherMembers, partMap, partStatus, rowDomains, boardScoreLabel, evidenceSampleSummary,
} from '@/lib/live-ranking';

const props = withDefaults(defineProps<{
  board: LiveBoard;
  row: LiveRow;
  query: { track?: string; metric?: string; source?: string };
  /** 作为弹出/侧栏时显示关闭按钮 */
  closable?: boolean;
  headingLevel?: 2 | 3;
  /** 已在模型档案页时不再链接自身 */
  profileLink?: boolean;
}>(), { closable: true, headingLevel: 3, profileLink: true });
const emit = defineEmits<{ (e: 'close'): void }>();

const metric = computed(() => props.board.metric ?? props.query.metric);
const parts = computed(() => partMap(props.row));
const groups = computed(() => {
  if (props.board.scope === 'SUITE') return [{ category: 'SUITE', label: '基准集成员', members: props.board.members ?? [] }];
  const g: { category: string; label: string; members: LiveMember[] }[] = groupMembersByDomain(props.board.members).filter((x) => x.members.length);
  const rest = otherMembers(props.board.members);
  if (rest.length) g.push({ category: 'OTHER', label: '其他', members: rest });
  return g;
});
const partOf = (m: LiveMember) => (m.versionId ? parts.value.get(m.versionId) : undefined);
const statusOf = (m: LiveMember) => partOf(m)?.status ?? (m.category === 'UNAVAILABLE' ? 'UNAVAILABLE' : 'MISSING');
const domains = computed(() => rowDomains(props.row));
const link = computed(() => (props.profileLink ? modelLink(props.row, props.query) : null));
const cfg = computed(() => props.row.configuration);
const pending = computed(() => isPendingIdentity(props.row));
const ranked = computed(() => props.row.status === 'RANKED' && props.row.rank != null);
const statusText = computed(() => {
  if (ranked.value) return `第 ${props.row.rank} 名 · 至少一项基准达到样本线`;
  return '候选：已有结果，但尚无基准达到样本线或缺少可比较的对比链接';
});
const H = computed(() => `h${props.headingLevel}` as 'h2' | 'h3');
</script>

<template>
  <article class="inspector" :aria-label="`${row.model ?? '模型'} 核查`">
    <header class="ins-head">
      <component :is="H" class="ins-title">{{ row.model ?? '未命名模型' }}</component>
      <span class="stamp" :class="ranked ? 'sealed' : 'pending'">{{ ROW_STATUS[row.status ?? ''] ?? row.status }}</span>
      <button v-if="closable" type="button" class="ins-close" aria-label="关闭核查" @click="emit('close')"><X :size="18" aria-hidden="true" /></button>
    </header>

    <p v-if="pending" class="notice ins-decl">模型名称来自上传者声明，尚未归名确认；平台未核验其真实身份。</p>
    <dl class="ins-id">
      <template v-if="cfg?.provider"><dt>提供方</dt><dd>{{ cfg.provider }}</dd></template>
      <template v-if="cfg?.harness"><dt>运行框架</dt><dd>{{ cfg.harness }} {{ cfg.harnessVersion }}</dd></template>
      <template v-if="cfg?.reasoningEffort"><dt>声明推理强度</dt><dd>{{ cfg.reasoningEffort }}<small v-if="metric === 'PREFERENCE'">（偏好口径下不拆分模型）</small></dd></template>
      <template v-if="board.track === 'COMMUNITY' && cfg && metric === 'RULE_SCORE'">
        <dt>声明运行</dt><dd>尝试 {{ cfg.attempts ?? '—' }} 次 · {{ declared(cfg.networkUsed, '使用了网络', '未使用网络') }}</dd>
      </template>
    </dl>

    <section class="ins-score" aria-label="汇总">
      <div class="ins-num"><span class="prov">{{ boardScoreLabel(board) }}</span><b :class="{ ranked }">{{ formatScore(metric, row.score) }}</b></div>
      <ScoreInstrument :value="row.score" :metric="metric" :label="row.model ?? ''" :score-name="boardScoreLabel(board)" size="md" />
      <p class="prov">{{ statusText }}</p>
      <div v-if="row.scoreAdjustment?.applied" class="ins-adjustment" aria-label="总榜分计算依据">
        <dl class="ins-id">
          <dt>已测表现</dt><dd>{{ formatScore(metric, row.observedScore) }}</dd>
          <dt>基准覆盖调整</dt><dd>−{{ formatRaw(row.scoreAdjustment.benchmarkDeduction) }}</dd>
          <dt>参评证据调整</dt><dd>−{{ formatRaw(row.scoreAdjustment.sampleDeduction) }}</dd>
          <dt>计分证据</dt><dd>{{ row.scoreAdjustment.benchmarkFamilies }} 项达标基准 · {{ evidenceSampleSummary(row.scoreAdjustment) }}</dd>
        </dl>
        <p class="prov">总榜分为已测表现减去两项调整，最低为 0；只统计达标项目的独立证据。这是保守排序规则，不是统计置信区间。单基准与下方领域成绩保留原分。</p>
      </div>
      <p v-if="metric === 'PREFERENCE'" class="prov ins-explain">位次指数是相对位置：在已计入的基准中，胜过的模型越多越高；它不是正确率，也不代表通用能力。</p>
      <p v-else class="prov ins-explain">规则得分按已发布基准的评分规则汇总；它不是正确率，也不代表通用能力。</p>
    </section>

    <section class="ins-sec" aria-label="覆盖与样本">
      <CoverageStrip :board="board" :row="row" :label="row.model" size="md" />
      <ul class="ins-facts">
        <li><span>计入基准</span><b>{{ row.coveredBenchmarks ?? 0 }} / {{ row.totalBenchmarks ?? board.members?.length ?? 0 }}</b></li>
        <li v-if="board.scope !== 'SUITE'"><span>覆盖领域</span><b>{{ row.coveredDomains ?? 0 }} / {{ row.totalDomains ?? 7 }}</b></li>
        <li v-if="row.participants != null"><span>独立{{ metric === 'PREFERENCE' ? '投票者' : '贡献者' }}</span><b>{{ row.participants }}</b></li>
        <li v-if="row.startedAttempts"><span>已开始的尝试</span><b>{{ row.startedAttempts }}</b></li>
        <li v-if="row.comparisons != null"><span>对比次数</span><b>{{ row.comparisons }}</b></li>
      </ul>
    </section>

    <section v-if="board.scope !== 'SUITE'" class="ins-sec">
      <component :is="headingLevel === 2 ? 'h3' : 'h4'" class="ins-sub">领域分</component>
      <ul class="ins-domains">
        <li v-for="d in domains" :key="d.category" :class="{ none: d.score == null }">
          <span class="dn">{{ d.label }}<small v-if="d.total"> {{ d.covered }}/{{ d.total }}</small></span>
          <ScoreInstrument :value="d.score" :metric="metric" :label="`${row.model ?? ''} ${d.label}`" />
          <span class="dv">{{ d.score == null ? (d.total ? '未计入' : '未收录') : formatScore(metric, d.score) }}</span>
        </li>
      </ul>
    </section>

    <section class="ins-sec">
      <component :is="headingLevel === 2 ? 'h3' : 'h4'" class="ins-sub">各基准依据</component>
      <div v-for="g in groups" :key="g.category" class="ins-group">
        <p v-if="board.scope !== 'SUITE'" class="ins-gname">{{ g.label }}</p>
        <ul class="ins-parts">
          <li v-for="(m, i) in g.members" :key="m.versionId || `${g.category}-${i}`" :class="`st-${statusOf(m)}`">
            <div class="ip-title">
              <RouterLink v-if="memberLink(m)" :to="memberLink(m)!">{{ m.title }} <small>v{{ m.number }}</small></RouterLink>
              <span v-else>{{ m.title || '不可用成员' }}</span>
              <span v-if="board.scope === 'SUITE' && m.weight != null" class="prov">权重 {{ m.weight }}</span>
            </div>
            <span class="stamp" :class="partStatus(statusOf(m)).stamp">{{ partStatus(statusOf(m)).label }}</span>
            <div v-if="partOf(m)" class="ip-meta">
              <span>分项 {{ formatScore(metric, partOf(m)!.score) }}<template v-if="partOf(m)!.rawScore != null && metric === 'RULE_SCORE'"> · 原始 {{ formatRaw(partOf(m)!.rawScore) }}</template></span>
              <SampleTally :samples="partOf(m)!.samples" :minimum="board.minimumSamples" :unit="partOf(m)!.sampleUnit" />
              <span v-if="partOf(m)!.comparisons != null">对比 {{ partOf(m)!.comparisons }} 次</span>
              <span v-if="partOf(m)!.artifacts != null">作品 {{ partOf(m)!.artifacts }}</span>
            </div>
            <p class="ip-note">{{ partStatus(statusOf(m)).note }}</p>
          </li>
        </ul>
      </div>
    </section>

    <footer v-if="profileLink" class="ins-foot">
      <RouterLink v-if="link" :to="link" class="btn sm"><ExternalLink :size="14" aria-hidden="true" />查看模型档案</RouterLink>
      <span v-else class="prov">该模型尚无公开档案。</span>
    </footer>
  </article>
</template>

<style scoped>
.inspector { background: var(--card); border: 1px solid var(--ink); padding: 18px 20px; display: grid; gap: 16px; min-width: 0; }
.ins-head { display: flex; align-items: flex-start; gap: 10px; }
.ins-head > :not(.ins-title) { flex: none; }
.ins-title { margin: 0; font-family: var(--serif); font-size: var(--text-card-title); line-height: 1.25; overflow-wrap: anywhere; flex: 1 1 0; min-width: 0; }
.ins-close { margin-left: auto; display: inline-grid; place-items: center; width: 36px; height: 36px; border: 1px solid var(--hairline-dark); background: transparent; cursor: pointer; border-radius: var(--radius-xs); color: var(--ink-2); }
.ins-close:hover { border-color: var(--ink); color: var(--ink); }
@media (max-width: 760px) { .ins-close { width: 44px; height: 44px; } }
.ins-decl { margin: 0; }
.ins-id { display: grid; grid-template-columns: auto minmax(0, 1fr); gap: 4px 14px; margin: 0; font-size: var(--text-small); }
.ins-id dt { color: var(--ink-3); font-family: var(--mono); font-size: var(--text-meta); }
.ins-id dd { margin: 0; overflow-wrap: anywhere; }
.ins-id small { color: var(--ink-3); margin-left: 4px; }
.ins-score { display: grid; gap: 6px; }
.ins-num { display: flex; align-items: baseline; gap: 10px; }
.ins-num b { font-family: var(--mono); font-size: 32px; font-variant-numeric: tabular-nums; color: var(--ink-2); }
.ins-num b.ranked { color: var(--seal); }
.ins-explain { color: var(--ink-3); }
.ins-adjustment { display: grid; gap: 8px; border-left: 2px solid var(--hairline-dark); padding-left: 12px; margin: 6px 0; }
.ins-adjustment p { margin: 0; }
.ins-sec { display: grid; gap: 10px; border-top: 1px solid var(--hairline); padding-top: 14px; }
.ins-sub { margin: 0; font-size: var(--text-small); font-weight: 700; }
.ins-facts { list-style: none; padding: 0; margin: 0; display: grid; grid-template-columns: repeat(auto-fill, minmax(130px, 1fr)); gap: 8px; }
.ins-facts li { display: grid; gap: 2px; }
.ins-facts span { font-family: var(--mono); font-size: 12px; color: var(--ink-3); }
.ins-facts b { font-family: var(--mono); font-size: var(--text-emphasis); font-variant-numeric: tabular-nums; }
.ins-domains { list-style: none; padding: 0; margin: 0; display: grid; gap: 6px; }
.ins-domains li { display: grid; grid-template-columns: 92px minmax(0, 1fr) 64px; gap: 10px; align-items: center; }
.ins-domains .dn { font-size: var(--text-meta); }
.ins-domains .dn small { font-family: var(--mono); color: var(--ink-3); margin-left: 4px; white-space: nowrap; }
.ins-domains .dv { font-family: var(--mono); font-size: var(--text-meta); text-align: right; font-variant-numeric: tabular-nums; }
.ins-domains li.none .dv, .ins-domains li.none .dn { color: var(--ink-3); }
.ins-gname { margin: 6px 0 2px; font-family: var(--mono); font-size: var(--text-meta); color: var(--ink-3); letter-spacing: .04em; }
.ins-parts { list-style: none; padding: 0; margin: 0; }
.ins-parts > li { display: grid; grid-template-columns: minmax(0, 1fr) auto; gap: 4px 10px; padding: 10px 0; border-bottom: 1px dashed var(--hairline); }
.ins-parts > li:last-child { border-bottom: 0; }
.ip-title { min-width: 0; overflow-wrap: anywhere; display: flex; flex-wrap: wrap; gap: 4px 10px; align-items: baseline; }
.ip-title small { font-family: var(--mono); color: var(--ink-3); }
.ip-meta { grid-column: 1 / -1; display: flex; flex-wrap: wrap; gap: 4px 14px; font-family: var(--mono); font-size: var(--text-meta); color: var(--ink-2); align-items: center; }
.ip-note { grid-column: 1 / -1; margin: 0; font-size: var(--text-meta); color: var(--ink-3); }
.st-MISSING .ip-meta, .st-EXCLUDED .ip-meta, .st-UNAVAILABLE .ip-meta { color: var(--ink-3); }
.ins-foot { display: flex; align-items: center; gap: 12px; flex-wrap: wrap; border-top: 1px solid var(--hairline); padding-top: 12px; }
.ins-foot .btn { display: inline-flex; align-items: center; gap: 6px; }
@media (max-width: 760px) {
  .inspector { padding: 14px 12px; }
  .ins-domains li { grid-template-columns: 76px minmax(0, 1fr) 56px; }
}
</style>
