<script setup lang="ts">
/**
 * 实时作品偏好榜 V2（docs/PREFERENCE_RANKING_V2.md，policy=LIVE_ARTIFACT_PREFERENCE_V2）：
 * - 每票即时统计的暂定偏好，不是按基准规则的成绩；估计分仅组内可比，非正确率也非原始胜率。
 * - 多个互不连通的对比组只给组内暂定名次（group/groupRank），不跨组混排成全榜 1/2/3；
 *   单一连通组时才展示全榜 rank。未评价模型不记零分，分数与名次一律用破折号。
 * - 行内展示原始战绩（胜/平/负，含对比场数）、不同对手模型数（X / 模型总数-1）与去重参评人数；
 *   计分权重（effectiveComparisons）与原始胜率（winRate）收在行内「统计详情」折叠里，
 *   原始胜率是场次口径，不能当作估计分或排序依据。
 * - 参评人数为去重账户数（顶部数字为权威总数）；ALL 来源展示匿名/社区分项并提示不能相加；
 *   1–2 人参与时在榜首附近直接提示排名易变，不只放在折叠区。
 * - 计分细节默认折叠（桌面与移动端一致），行数据之前不放长段说明；
 *   不展示任何对手身份/配对/用户 ID，不揭晓匿名轮次。
 */
import { computed } from 'vue';
import type { PreferenceBoard, PreferenceRow } from '@/lib/types';
import { BEmptyPlate, BLedgerTable, BMeter, BOdometer } from '@/components/bureau';

const props = defineProps<{ board: PreferenceBoard }>();

const STATUS_LABELS: Record<string, string> = {
  AWAITING_VOTES: '待评价',
  SMALL_SAMPLE: '样本不足',
  PROVISIONAL: '暂定偏好',
};
const statusLabel = (row: PreferenceRow) => STATUS_LABELS[row.status ?? ''] ?? row.status ?? '待评价';
/** 估计分：未评价为 null（不记零分），一律破折号；2 位小数，不混入原始胜率。 */
const fmt = (value?: number | null) => (value == null ? '—' : value.toFixed(2));
/** 原始胜率（0–100 场次口径）：仅统计详情展示，无票破折号。 */
const fmtRate = (value?: number | null) => (value == null ? '—' : `${value.toFixed(1)}%`);

/** 是否有有效对比记录；全零无票的行战绩/对手一律破折号并标待评价。 */
const hasRecord = (row: PreferenceRow) => (row.comparisons ?? 0) > 0;
/** 原始战绩：胜/平/负（对比场数并入副行，避免横向挤压）。 */
const record = (row: PreferenceRow) =>
  hasRecord(row) ? `${row.wins ?? 0} 胜 ${row.ties ?? 0} 平 ${row.losses ?? 0} 负` : '—';
/** 对手覆盖分母：模型总数减一（对手是模型，未知模型按服务端合并结果计数）。 */
const opponentTotal = computed(() => Math.max((props.board.totalModels ?? 0) - 1, 0));
const opponentText = (row: PreferenceRow) => (hasRecord(row) ? `${row.opponents ?? 0} / ${opponentTotal.value}` : '—');
/** 已评价但交手过的不同模型少于 3 个：标注「对手较少」，不宣称统计置信度。 */
const fewOpponents = (row: PreferenceRow) => row.group != null && (row.opponents ?? 0) < 3;

/** 1–2 位参评者：榜首附近直接提示（不放折叠区）。 */
const lowParticipants = computed(() => {
  const n = props.board.participants ?? 0;
  return n >= 1 && n <= 2;
});

/** 多组时无全榜名次；组号仅用于区分，不代表组间强弱。 */
const multiGroup = computed(() => (props.board.groups ?? 0) > 1);
const groupIds = computed(() => {
  const ids = new Set<number>();
  for (const row of props.board.entries ?? []) {
    if (row.group != null) ids.add(row.group);
  }
  return [...ids].sort((a, b) => a - b);
});

interface Section {
  key: string;
  /** 组标题；单一连通组或无票时不显示。 */
  title: string | null;
  rows: PreferenceRow[];
}
const sections = computed<Section[]>(() => {
  const entries = props.board.entries ?? [];
  const out: Section[] = [];
  for (const g of groupIds.value) {
    const rows = entries
      .filter((r) => r.group === g)
      .slice()
      .sort((a, b) => (a.groupRank ?? a.rank ?? 1e9) - (b.groupRank ?? b.rank ?? 1e9));
    out.push({
      key: `group-${g}`,
      title: multiGroup.value ? `第 ${g} 组 · 组内暂定名次（组间不可比）` : null,
      rows,
    });
  }
  const pending = entries.filter((r) => r.group == null);
  if (pending.length) {
    out.push({ key: 'pending', title: groupIds.value.length ? '尚未评价' : null, rows: pending });
  }
  return out;
});

/** 名次：多组用组内名次，单组用全榜名次，未评价破折号。 */
const rankOf = (row: PreferenceRow) =>
  row.group == null ? '—' : (multiGroup.value ? row.groupRank : row.rank) ?? '—';
</script>

<template>
  <section class="preference-board">
    <header class="pref-head">
      <h3>作品偏好榜 <span class="stamp pending">暂定</span></h3>
      <div class="pref-stats stat-row">
        <div class="pref-stat stat-tile"><span class="ps-k st-k">参评人数</span><b class="ps-v st-v mono"><BOdometer :value="board.participants ?? 0" /></b></div>
        <div class="pref-stat stat-tile"><span class="ps-k st-k">有效对比</span><b class="ps-v st-v mono"><BOdometer :value="board.comparisons ?? 0" /></b></div>
        <div class="pref-stat stat-tile"><span class="ps-k st-k">已评价模型</span><b class="ps-v st-v mono">{{ board.evaluatedModels ?? 0 }} / {{ board.totalModels ?? 0 }}</b></div>
      </div>
      <p class="prov pref-oneliner">每票即时保存，中途退出仍有效；未评价不记零分，人数按账号去重。</p>
      <p class="prov score-note">估计分综合胜负与对手表现估计，不按胜场或胜率排序；分数仅在同一连通组、同一来源筛选下可比。</p>
      <p v-if="board.source === 'ANONYMOUS'" class="prov">当前筛选：匿名对比</p>
      <p v-else-if="board.source === 'COMMUNITY'" class="prov">当前筛选：社区对比</p>
      <p v-else class="prov">
        匿名 {{ board.anonymousParticipants ?? 0 }} 人 / 社区 {{ board.communityParticipants ?? 0 }} 人参与；两种模式人数有交集，不能相加。
      </p>
      <p v-if="lowParticipants" class="notice">
        目前仅 {{ board.participants }} 位参评者，排名容易随新投票变化；所有名次都是暂定估计，达到 3 人也不代表已具统计显著性。
      </p>
    </header>

    <!-- 计分细节默认折叠（桌面与移动端一致），summary 始终可见 -->
    <details class="gauge-fold">
      <summary>计分方式与注意事项</summary>
      <p v-if="board.explanation" class="gauge-note">{{ board.explanation }}</p>
      <ul class="pref-notes">
        <li>同一参评者重复投票不增加参评人数；同一模型组合的多份作品先取平均，再等权计入；弃权不计入得分。</li>
        <li>估计分（0–100）只比较当前组内已上传的作品，是暂定偏好而非正确率或原始胜率；组间分数不可比较。</li>
        <li>对手数为当前来源筛选下交手过的不同模型数（未知模型按服务端合并结果计数），分母为模型总数减一。</li>
        <li>偏好榜评价的是已上传作品，可能包含未知运行条件或人工修改的作品，作者本人参评也可能计入；不代表受控模型能力。</li>
        <li>作品被隐藏后，涉及它的对比从统计中排除；历史无轮次记录的投票保守归入社区对比。</li>
      </ul>
      <details class="why-fold">
        <summary>为什么胜得多不一定排第一？</summary>
        <p>
          估计分把「赢了多少」和「赢了谁」一起估计：战胜更强的对手、在更多参评者面前获胜，分量更重；
          只赢过少数较弱对手的高胜场，未必排在胜场更少但对手更强的模型前面。
        </p>
        <p>
          每个模型使用固定的保守约束：证据越少，估计分越靠近 50 的中间位置。
          因此 6 胜未必始终高于 2 胜，所有名次仍需结合对手数量与参评人数理解，都是暂定估计。
        </p>
        <p class="prov">
          算法口径：每个连通组内独立求解带对手调整的 Bradley–Terry 模型；同一账户对同一模型组合的多票先平均；
          固定每模型 L2 约束（精度 1，相当于标准正态先验），无逐对手虚拟票；展示分为 100·sigmoid(θ)。
        </p>
      </details>
    </details>

    <p v-if="multiGroup" class="notice">
      当前有 {{ board.groups }} 个互不连通的对比组：只展示各组内部名次，组间不可比较，不生成全榜总名次。
    </p>

    <BEmptyPlate v-if="!board.entries?.length" title="尚无公开作品">发布作品并获得投票后，这里会显示暂定偏好。</BEmptyPlate>

    <section v-for="sec in sections" :key="sec.key" class="pref-group">
      <h4 v-if="sec.title" class="pref-group-title">{{ sec.title }}</h4>

      <!-- 桌面台账矩阵；≤900px（含平板竖屏）由卡片列表接管 -->
      <BLedgerTable class="matrix">
        <template #head>
          <tr><th>名次</th><th>模型</th><th>估计分</th><th>战绩（胜/平/负）</th><th>对手（模型）</th><th>参评人数</th><th>状态</th></tr>
        </template>
        <template v-for="row in sec.rows" :key="row.key ?? row.model">
          <tr>
            <td class="mono">{{ rankOf(row) }}</td>
            <td class="identity">
              <RouterLink v-if="row.profileUrl" :to="row.profileUrl" class="model-link"><b>{{ row.model }}</b></RouterLink>
              <b v-else>{{ row.model }}</b>
              <div class="prov">作品 {{ row.artifacts ?? 0 }} 份 · {{ row.modelStatus === 'CONFIRMED' ? '身份已归名确认' : '身份未核验' }}</div>
            </td>
            <td class="score-cell"><b class="score">{{ fmt(row.score) }}</b><BMeter :value="row.score ?? null" :show-value="false" size="sm" :label="`${row.model} 估计分`" /></td>
            <td>
              <span class="mono">{{ record(row) }}</span>
              <div v-if="hasRecord(row)" class="prov">共 {{ row.comparisons ?? 0 }} 场</div>
            </td>
            <td class="mono">{{ opponentText(row) }}</td>
            <td class="mono">{{ row.participants ?? 0 }}</td>
            <td>
              <span class="stamp" :class="row.status === 'PROVISIONAL' ? 'sealed' : 'pending'">{{ statusLabel(row) }}</span>
              <span v-if="fewOpponents(row)" class="stamp pending">对手较少</span>
            </td>
          </tr>
          <tr class="detail-row">
            <td colspan="7">
              <details class="row-detail">
                <summary :aria-label="`统计详情：${row.model}`">统计详情</summary>
                <p class="mono rd-vals">
                  计分权重 {{ row.effectiveComparisons ?? '—' }} · 原始胜率 {{ fmtRate(row.winRate) }} · 战绩 {{ record(row) }}<template v-if="hasRecord(row)">（共 {{ row.comparisons ?? 0 }} 场）</template>
                </p>
                <p class="rd-note">
                  原始胜率是原始场次口径（平局按半胜计算），不作排序依据；计分权重按「账户 × 模型组合」先平均，不等同于参评人数或置信区间样本量。
                </p>
              </details>
            </td>
          </tr>
        </template>
      </BLedgerTable>

      <!-- 移动端卡片列表：与上表同源同行数据，≤900px 取代矩阵；桌面保持隐藏 -->
      <div class="ranking-cards">
        <article v-for="row in sec.rows" :key="row.key ?? row.model" class="rank-card">
          <header class="rank-card-top">
            <span class="rank-no mono">{{ rankOf(row) }}</span>
            <RouterLink v-if="row.profileUrl" :to="row.profileUrl" class="model-link"><b>{{ row.model }}</b></RouterLink>
            <b v-else>{{ row.model }}</b>
          </header>
          <div class="rank-stats">
            <div class="rank-stat"><span class="rs-k">估计分</span><b class="rs-v rs-score">{{ fmt(row.score) }}</b><BMeter :value="row.score ?? null" :show-value="false" size="sm" :label="`${row.model} 估计分`" /></div>
            <div class="rank-stat"><span class="rs-k">胜/平/负</span><b class="rs-v mono">{{ hasRecord(row) ? `${row.wins ?? 0}/${row.ties ?? 0}/${row.losses ?? 0}` : '—' }}</b></div>
            <div class="rank-stat"><span class="rs-k">对手（模型）</span><b class="rs-v mono">{{ opponentText(row) }}</b></div>
            <div class="rank-stat"><span class="rs-k">参评人数</span><b class="rs-v mono">{{ row.participants ?? 0 }}</b></div>
          </div>
          <p class="prov rank-card-sub">
            {{ statusLabel(row) }}<template v-if="fewOpponents(row)"> · 对手较少</template><template v-if="hasRecord(row)"> · 共 {{ row.comparisons ?? 0 }} 场</template> · 作品 {{ row.artifacts ?? 0 }} 份 · {{ row.modelStatus === 'CONFIRMED' ? '身份已归名确认' : '身份未核验' }}
          </p>
          <details class="row-detail">
            <summary :aria-label="`统计详情：${row.model}`">统计详情</summary>
            <p class="mono rd-vals">
              计分权重 {{ row.effectiveComparisons ?? '—' }} · 原始胜率 {{ fmtRate(row.winRate) }} · 战绩 {{ record(row) }}<template v-if="hasRecord(row)">（共 {{ row.comparisons ?? 0 }} 场）</template>
            </p>
            <p class="rd-note">
              原始胜率是原始场次口径（平局按半胜计算），不作排序依据；计分权重按「账户 × 模型组合」先平均，不等同于参评人数或置信区间样本量。
            </p>
          </details>
        </article>
      </div>
    </section>
  </section>
</template>

<style scoped>
.pref-head h3 { margin: 0 0 10px; }
.pref-head .stamp { font-size: var(--text-meta); vertical-align: middle; }
.pref-head h3 { font-family: var(--serif); font-size: var(--text-card-title); }
.pref-stats { margin: 0 0 12px; max-width: 720px; }
.pref-stat { min-width: 0; }
.score-cell { min-width: 120px; }
.score-cell .b-meter { margin-top: 6px; max-width: 140px; }
.pref-oneliner { color: var(--ink-2); }
.score-note { color: var(--ink-2); }
.pref-notes { margin: 6px 0 4px; padding-left: 18px; }
.pref-notes li { margin: 4px 0; font-size: var(--text-meta); color: var(--ink-2); }
.why-fold { margin: 8px 0 4px; }
.why-fold > summary { padding: 4px 0; }
.why-fold p { margin: 6px 0; font-size: var(--text-meta); color: var(--ink-2); }
.pref-group { margin-top: 18px; }
.pref-group-title { margin: 0 0 8px; font-size: var(--text-small); color: var(--ink-2); }
.preference-board :deep(td) { vertical-align: top; }
.preference-board { min-width: 0; }
.identity { min-width: 180px; max-width: 300px; overflow-wrap: anywhere; }
.model-link { color: var(--ink); text-decoration: none; border-bottom: 1px dotted var(--seal); }
.model-link:hover { color: var(--seal); }
.score { font-family: var(--mono); font-size: 24px; color: var(--seal); }
summary { cursor: pointer; white-space: nowrap; padding: 8px 0; }
/* display:flex 会隐藏原生折叠箭头；统一隐藏 marker，用 ::before 提供始终可见的展开指示 */
summary { list-style: none; }
summary::-webkit-details-marker { display: none; }
summary::before { content: '▸'; display: inline-block; margin-right: 6px; color: var(--ink-3); transition: transform .15s ease; }
details[open] > summary::before { transform: rotate(90deg); }
.prov { margin: 6px 0 10px; }
td .prov { margin: 4px 0 0; }
/* ---- 行内统计详情（桌面跨列行 + 移动卡片内，共用样式） ---- */
.detail-row > td { padding-top: 0; border-top: none; }
.row-detail summary { font-family: var(--mono); font-size: var(--text-meta); letter-spacing: .12em; color: var(--ink-2); padding: 4px 0; }
.rd-vals { margin: 4px 0 2px; font-size: var(--text-meta); }
.rd-note { margin: 2px 0 6px; font-size: var(--text-meta); color: var(--ink-2); }
/* ---- 移动端卡片视觉（桌面因 .ranking-cards 隐藏而不产生任何影响） ---- */
.ranking-cards { display: none; }
.rank-card { border: 1px solid var(--hairline-dark); background: var(--card); padding: 12px 14px; box-shadow: 0 1px 0 var(--hairline), 3px 4px 0 rgba(34,29,19,.06); }
.rank-stat .b-meter { margin-top: 4px; }
.rank-card-top { display: flex; align-items: baseline; gap: 10px; min-width: 0; }
.rank-card-top b { overflow-wrap: anywhere; min-width: 0; }
.rank-no { flex: none; min-width: 2ch; text-align: right; color: var(--ink-3); font-size: var(--text-meta); }
.rank-stats { display: grid; grid-template-columns: repeat(2, minmax(0, 1fr)); gap: 8px; margin: 10px 0 2px; }
.rank-stat { border-top: 1px dashed var(--hairline); padding-top: 6px; min-width: 0; }
.rs-k { display: block; font-family: var(--mono); font-size: var(--text-meta); letter-spacing: .04em; color: var(--ink-3); margin-bottom: 2px; }
.rs-v { font-size: var(--text-emphasis); }
.rs-score { font-family: var(--mono); color: var(--seal); }
.rank-card-sub { margin: 4px 0 0; }
/* ≤900px（含平板竖屏）由卡片接管：7 列矩阵在该宽度已出现横向溢出 */
@media (max-width: 900px) {
  .gauge-fold > summary { min-height: 44px; display: flex; align-items: center; font-family: var(--mono); font-size: var(--text-meta); letter-spacing: .12em; color: var(--ink-2); }
  .preference-board .matrix { display: none; }
  .ranking-cards { display: grid; gap: 14px; }
  .identity { min-width: 150px; max-width: 240px; }
  .score { font-size: var(--text-emphasis); }
  summary { min-height: 44px; display: flex; align-items: center; }
  .pref-stats { gap: 10px 18px; }
}
</style>
