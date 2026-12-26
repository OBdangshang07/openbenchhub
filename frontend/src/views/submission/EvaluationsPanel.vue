<script setup lang="ts">
/**
 * 评分 / 历史面板（纯呈现）：数据由 SubmissionDetailView 统一加载后经 props 传入。
 * 只把 current=true 当最新意见；历史记录折叠保留，不重复平均；score 为 null 记「—」。
 * 辅助评语单独区块，明显标注「辅助意见 · 不作为正式分数」。
 */
import type { AuxiliaryJudgementView, Criterion, EvaluationView } from '@/lib/types';
import { reading, statusStamp } from '@/lib/labels';
import { formatDateTime, shortId } from '@/lib/format';
import { BEmptyPlate, BLedgerTable, BStamp } from '@/components/bureau';
import { methodLabel } from './details';
import EvalDetails from './EvalDetails.vue';

const props = defineProps<{
  evaluations: EvaluationView[];
  auxiliaries: AuxiliaryJudgementView[];
  criteria?: Criterion[];
}>();

const currentOf = () => props.evaluations.filter((e) => e.current);
const historyOf = () => props.evaluations.filter((e) => !e.current);
const supersededBy = (id: string | undefined) =>
  props.evaluations.find((n) => n.supersedesId === id)?.id;
</script>

<template>
  <BEmptyPlate v-if="evaluations.length === 0" title="暂无数据" detail="尚无评测记录。需要 A/B 投票的作品请前往匿名对比；人工评分由获分配的评审人提交。" />

  <template v-else>
    <BLedgerTable>
      <template #head>
        <tr><th>评测方法</th><th>状态</th><th>分数</th><th>时点</th><th>效力</th></tr>
      </template>
      <tr v-for="e in currentOf()" :key="e.id">
        <td>{{ methodLabel(e.method) }}</td>
        <td><BStamp :variant="statusStamp(e.status).variant" :text="statusStamp(e.status).text" /></td>
        <td><span class="reading" :class="{ none: e.score === null || e.score === undefined }">{{ reading(e.score) }}</span></td>
        <td class="prov">{{ formatDateTime(e.createdAt) }}</td>
        <td><span class="stamp ok">当前有效</span></td>
      </tr>
      <tr v-for="e in historyOf()" :key="e.id">
        <td>{{ methodLabel(e.method) }}</td>
        <td><BStamp :variant="statusStamp(e.status).variant" :text="statusStamp(e.status).text" /></td>
        <td><span class="reading" :class="{ none: e.score === null || e.score === undefined }">{{ reading(e.score) }}</span></td>
        <td class="prov">{{ formatDateTime(e.createdAt) }}</td>
        <td class="prov">历史记录 · 已被 {{ shortId(supersededBy(e.id)) }} 修正取代</td>
      </tr>
    </BLedgerTable>

    <!-- 当前有效意见明细 -->
    <div v-for="e in currentOf()" :key="`cur-${e.id}`" class="aside-block" style="background:var(--card)">
      <h4>当前有效评测 · {{ methodLabel(e.method) }} · {{ shortId(e.id) }}</h4>
      <EvalDetails :evaluation="e" :criteria="criteria" />
    </div>

    <!-- 历史折叠保留 -->
    <details v-if="historyOf().length" class="history-fold">
      <summary class="prov" style="cursor:pointer">复评历史记录 {{ historyOf().length }} 条（保留存查，不重复计入）</summary>
      <div v-for="e in historyOf()" :key="`his-${e.id}`" class="aside-block" style="background:var(--card)">
        <h4>历史记录 · {{ methodLabel(e.method) }} · {{ shortId(e.id) }} · {{ formatDateTime(e.createdAt) }}</h4>
        <EvalDetails :evaluation="e" :criteria="criteria" />
      </div>
    </details>
  </template>

  <!-- 辅助模型评语：独立区块 -->
  <template v-if="auxiliaries.length">
    <div class="notice seal" style="margin-top:20px">
      以下为<b>辅助意见 · 不作为正式分数</b>，亦不构成已核实的引用；仅供参考。
    </div>
    <div v-for="a in auxiliaries" :key="a.id" class="aside-block" style="background:var(--card)">
      <h4>辅助意见 · {{ a.modelId ?? '—' }} · {{ formatDateTime(a.createdAt) }}</h4>
      <p v-if="a.status !== 'COMPLETED'" class="prov" style="color:var(--amber)">生成失败：{{ a.errorCode ?? a.status }}</p>
      <p v-if="a.content" style="white-space:pre-wrap;font-size:var(--text-small)">{{ a.content }}</p>
      <p v-if="a.interpretation" class="prov">{{ a.interpretation }}</p>
    </div>
  </template>
</template>

<style scoped>
.history-fold { margin-top: 14px; }
.history-fold > summary { padding: 6px 0; }
</style>
