<script setup lang="ts">
/**
 * 按规则计分的榜单（单题 / 基准集 / 全站总榜）。
 * 每个模型一行：名次、模型与运行配置、综合分（刻度条）、覆盖率；「分项」展开领域分与各基准分项。
 * 同一结构适配桌面与手机（不再维护两套表格/卡片）。分数缺失记「—」，不以零充数。
 */
import { computed, ref } from 'vue';
import type { RankingBoard } from '@/lib/types';
import type { RouteLocationRaw } from 'vue-router';
import { ChevronDown } from 'lucide-vue-next';
import { DOMAIN_META, declared, type DomainKey } from '@/lib/labels';
import { BEmptyPlate, BMeter, BOdometer } from '@/components/bureau';

type RankingRow = NonNullable<RankingBoard['entries']>[number];

const props = defineProps<{ board: RankingBoard }>();
/* 移动端：计分说明默认折叠（桌面默认展开）。 */
const isMobile = typeof window !== 'undefined' && typeof window.matchMedia === 'function' && window.matchMedia('(max-width: 760px)').matches;
const labels: Record<string, string> = { RANKED: '已达标', CANDIDATE: '候选', MISSING: '未测', AWAITING_SCORE: '待评分', INSUFFICIENT_SAMPLES: '样本不足', DISCONNECTED: '缺少跨组对比', UNCONFIRMED_MODEL: '模型身份未确认' };
const domain = (value?: string) => DOMAIN_META[value as DomainKey]?.bureau ?? value;
const fmt = (value?: number | null) => (value == null ? '—' : value.toFixed(2));
const samplesOf = (row: RankingRow) => row.parts?.reduce((sum, p) => sum + (p.samples ?? 0), 0) ?? 0;
const rankedCount = (row: RankingRow) => row.parts?.filter((p) => p.status === 'RANKED').length ?? 0;
const member = (id?: string) => props.board.members?.find((m) => m.versionId === id);
const memberLink = (id?: string) => {
  const m = member(id);
  return m?.slug && m.number ? `/b/${m.slug}/v/${m.number}` : null;
};

/**
 * 模型档案链接：保留来源 track / 运行配置 key / 榜单范围 scope / 上下文 contextId
 * （GLOBAL 的 contextId 即固定批次 snapshot ID；SUITE/VERSION 为对应榜单 ID）。
 * 未发布的总榜占位（id="unpublished"）或未归名身份不生成链接。
 */
function profileLink(row: RankingRow): RouteLocationRaw | null {
  const identity = row.identity;
  if (!identity?.modelIdentityId || !props.board.id || props.board.id === 'unpublished') return null;
  return {
    name: 'model-detail',
    params: { id: identity.modelIdentityId },
    query: {
      track: props.board.track ?? 'COMMUNITY',
      configuration: identity.key ?? '',
      scope: props.board.scope ?? 'GLOBAL',
      contextId: props.board.id,
    },
  };
}

const open = ref<Set<string>>(new Set());
function toggle(key: string): void {
  const next = new Set(open.value);
  if (next.has(key)) next.delete(key); else next.add(key);
  open.value = next;
}
const rows = computed(() => (props.board.valid ? props.board.entries ?? [] : []));
const keyOf = (row: RankingRow, i: number) => row.identity?.key ?? `row-${i}`;
</script>

<template>
  <section class="ranking-board">
    <details class="gauge-fold" :open="!isMobile">
      <summary>计分口径与样本单位</summary>
      <p class="gauge-note">{{ board.explanation }}</p>
      <p class="prov">每项最低样本：{{ board.minimumSamples }} · 数值样本单位：{{ board.track === 'COMMUNITY' ? '贡献者' : '已开始的尝试' }}；盲评样本单位：独立投票者。</p>
    </details>
    <BEmptyPlate v-if="!board.valid" title="本批次成绩已停止展示" tone="locked">请查阅更新的总榜批次。</BEmptyPlate>
    <BEmptyPlate v-else-if="!board.entries?.length" :title="board.scope === 'GLOBAL' ? '本批次尚无可收录成绩' : '暂无可统计的成绩'">{{ board.scope === 'GLOBAL' ? '该历史批次发布时没有可收录的成绩；已有作品偏好票保留在单基准榜。最新结果请查看「实时总榜」。' : '提交作品并完成评测后，会显示模型候选；达到每项最低样本要求后才显示正式名次。' }}</BEmptyPlate>

    <template v-else>
      <div class="rank-head" aria-hidden="true">
        <span>名次</span><span>模型与运行配置</span><span>综合分</span><span>覆盖率</span><span></span>
      </div>
      <ol class="rank-list">
        <li
          v-for="(row, i) in rows"
          :key="keyOf(row, i)"
          class="rank-row enter-item"
          :class="{ open: open.has(keyOf(row, i)), candidate: row.rank == null }"
          :style="{ '--i': i }"
        >
          <div class="rr-main">
            <span class="rr-rank" :class="{ top: row.rank === 1 }">{{ row.rank ?? '候选' }}</span>
            <div class="rr-id">
              <RouterLink v-if="profileLink(row)" :to="profileLink(row)!" class="model-link"><b>{{ row.identity?.model }}</b></RouterLink>
              <b v-else>{{ row.identity?.model }}</b>
              <div class="prov">{{ row.identity?.provider }} · {{ row.identity?.harness }} {{ row.identity?.harnessVersion }}</div>
              <div v-if="row.identity?.reasoningEffort" class="prov">声明推理强度 {{ row.identity.reasoningEffort }}</div>
              <div v-if="board.track === 'COMMUNITY'" class="prov">声明尝试 {{ row.identity?.attempts ?? '—' }} 次 · {{ declared(row.identity?.networkUsed, '使用了网络', '未使用网络') }} · {{ row.identity?.modelStatus === 'CONFIRMED' ? '身份已归名确认' : '身份未核验' }}</div>
            </div>
            <div class="rr-score">
              <b class="score"><BOdometer :value="row.score ?? null" :decimals="2" /></b>
              <BMeter :value="row.score ?? null" :show-value="false" size="sm" :label="`${row.identity?.model} 综合分`" />
            </div>
            <div class="rr-cov">
              <BMeter :value="row.coverage ?? 0" :max="1" percent tone="ink" size="sm" :label="`${row.identity?.model} 覆盖率`" />
              <span class="prov">{{ rankedCount(row) }} / {{ row.parts?.length ?? 0 }} 项达标 · 样本 {{ samplesOf(row) }}</span>
            </div>
            <button
              type="button"
              class="rr-toggle"
              :aria-expanded="open.has(keyOf(row, i))"
              :aria-controls="`rr-detail-${i}`"
              @click="toggle(keyOf(row, i))"
            ><span>分项</span><ChevronDown :size="16" aria-hidden="true" /></button>
          </div>
          <div :id="`rr-detail-${i}`" class="rr-detail-wrap" :inert="!open.has(keyOf(row, i))" :aria-hidden="!open.has(keyOf(row, i))">
            <div class="rr-detail">
              <p class="prov rr-state">{{ row.rank == null ? '待补足样本或领域，暂列候选' : '全部达标，计入正式名次' }}</p>
              <div v-if="board.scope === 'GLOBAL' && row.domains?.length" class="rr-domains">
                <div v-for="d in row.domains" :key="d.category" class="rr-domain">
                  <span class="rd-name">{{ domain(d.category) }} <small>({{ d.covered }}/{{ d.total }})</small></span>
                  <BMeter :value="d.score ?? null" size="sm" :label="`${domain(d.category)} 领域分`" />
                </div>
              </div>
              <ul class="parts">
                <li v-for="p in row.parts" :key="p.versionId">
                  <RouterLink v-if="memberLink(p.versionId)" :to="memberLink(p.versionId)!">{{ member(p.versionId)?.title }} · v{{ member(p.versionId)?.number }}</RouterLink>
                  <span v-else>{{ member(p.versionId)?.title ?? p.versionId }}</span>
                  <span class="part-meta">{{ labels[p.status ?? ''] ?? p.status }} · 分项 {{ fmt(p.score) }} · 样本 {{ p.samples }}/{{ board.minimumSamples }} · 作品 {{ p.artifacts }}<template v-if="p.pending"> · 待评分 {{ p.pending }}</template></span>
                </li>
              </ul>
            </div>
          </div>
        </li>
      </ol>
    </template>

    <details class="rules">
      <summary>查看本榜采用的固定基准与规则</summary>
      <p>规则版本 {{ board.policy }}。基准集按成员权重汇总；总榜先在每个领域内等权，基础六领域等权，纳入多模态后七领域等权。未测项目不记零分，也不通过只测擅长项目获得综合名次。盲评相对分不能单独跨题比较。</p>
      <ul><li v-for="m in board.members" :key="m.versionId"><RouterLink :to="`/b/${m.slug}/v/${m.number}`">{{ m.title }} · v{{ m.number }}</RouterLink> · {{ domain(m.category) }} · 权重 {{ m.weight }}<span v-if="m.method === 'BRADLEY_TERRY_V1'"> · 盲评相对分</span></li></ul>
    </details>
  </section>
</template>

<style scoped>
.ranking-board { min-width: 0; }
.gauge-fold { margin-bottom: 16px; }
.gauge-fold > summary { cursor: pointer; font-family: var(--mono); font-size: var(--text-meta); color: var(--ink-2); padding: 6px 0; }
.gauge-fold .gauge-note { margin: 8px 0; }
@media (min-width: 761px) { .gauge-fold > summary { display: none; } }

.rank-head, .rr-main { display: grid; grid-template-columns: 64px minmax(0, 1.6fr) minmax(140px, .9fr) minmax(160px, 1fr) 84px; gap: 16px; align-items: center; }
.rank-head { padding: 0 12px 8px; border-bottom: 1px solid var(--ink); font-family: var(--mono); font-size: var(--text-meta); color: var(--ink-3); }
.rank-list { list-style: none; padding: 0; }
.rank-row { border-bottom: 1px solid var(--hairline); transition: background var(--dur-fast); }
.rank-row:hover, .rank-row.open { background: var(--hover-wash); }
.rr-main { padding: 14px 12px; }
.rr-rank { font-family: var(--serif); font-size: var(--text-section-title); font-weight: 700; color: var(--ink-2); line-height: 1; text-align: center; }
.rr-rank.top { color: var(--seal); }
.rank-row.candidate .rr-rank { font-size: var(--text-meta); font-family: var(--mono); font-weight: 600; color: var(--amber); border: 1px dashed currentColor; padding: 4px 2px; border-radius: var(--radius-xs); }
.rr-id { min-width: 0; overflow-wrap: anywhere; }
.rr-id .prov { margin-top: 2px; }
.rr-score { display: grid; gap: 6px; }
.score { font-family: var(--mono); font-size: 24px; color: var(--ink); font-variant-numeric: tabular-nums; }
.rank-row:not(.candidate) .score { color: var(--seal); }
.rr-cov { display: grid; gap: 4px; min-width: 0; }
.rr-toggle {
  display: inline-flex; align-items: center; justify-content: center; gap: 4px; min-height: 36px; padding: 0 10px;
  border: 1px solid var(--hairline-dark); background: var(--card); cursor: pointer; border-radius: var(--radius-xs);
  font-family: var(--mono); font-size: var(--text-meta); color: var(--ink-2);
}
.rr-toggle svg { transition: transform var(--dur-base) var(--ease-out-emphasis); }
.rr-toggle[aria-expanded="true"] { border-color: var(--ink); color: var(--ink); }
.rr-toggle[aria-expanded="true"] svg { transform: rotate(180deg); }
.rr-detail-wrap { display: grid; grid-template-rows: 0fr; transition: grid-template-rows var(--dur-slow) var(--ease-out-emphasis); }
.rank-row.open .rr-detail-wrap { grid-template-rows: 1fr; }
.rr-detail { overflow: hidden; min-height: 0; padding: 0 12px 0 92px; }
.rank-row.open .rr-detail { padding-bottom: 16px; }
.rr-state { margin-bottom: 8px; }
.rr-domains { display: grid; grid-template-columns: repeat(auto-fill, minmax(min(100%, 220px), 1fr)); gap: 8px 24px; margin-bottom: 12px; }
.rr-domain { display: grid; gap: 2px; }
.rd-name { font-size: var(--text-small); }
.rd-name small { color: var(--ink-3); font-family: var(--mono); }
.parts { padding-left: 18px; }
.parts li { margin: 8px 0; overflow-wrap: anywhere; }
.part-meta { display: block; font-size: var(--text-meta); color: var(--ink-2); font-family: var(--mono); }
.rules { margin-top: 24px; border-top: 1px solid var(--hairline-dark); padding-top: 4px; }
.rules > summary { cursor: pointer; padding: 10px 0; font-family: var(--mono); font-size: var(--text-small); color: var(--ink-2); }
.rules li { margin: 8px 0; }
.rules p { margin: 6px 0 12px; color: var(--ink-2); }

@media (max-width: 1100px) {
  .rank-head { display: none; }
  .rr-main { grid-template-columns: 52px minmax(0, 1fr) auto; grid-template-areas: "rank id toggle" "rank score score" "rank cov cov"; row-gap: 10px; }
  .rr-rank { grid-area: rank; align-self: start; }
  .rr-id { grid-area: id; }
  .rr-score { grid-area: score; grid-template-columns: auto minmax(0, 1fr); align-items: center; gap: 12px; }
  .rr-cov { grid-area: cov; }
  .rr-toggle { grid-area: toggle; align-self: start; }
  .rr-detail { padding-left: 12px; }
}
@media (max-width: 760px) {
  .gauge-fold > summary { min-height: 44px; display: flex; align-items: center; }
  .rr-main { padding: 12px 6px; column-gap: 10px; }
  .rr-rank { font-size: var(--text-emphasis); }
  .score { font-size: var(--text-emphasis); }
  .rr-detail { padding: 0 6px; }
}
</style>
