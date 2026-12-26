<script setup lang="ts">
/**
 * 单条评测记录的 details 渲染：按 method 分派到 contracts/evaluation-details.ts 的联合类型。
 * details 形状不符（未知/旧版载荷）时只显示原始状态，不猜字段。
 */
import { computed } from 'vue';
import type { Criterion, EvaluationView } from '@/lib/types';
import {
  CASE_STATUS_LABELS,
  RUNTIME_LABELS,
  asExecutionDetails,
  asNumericDetails,
  asImageAnswerDetails,
  asRubricDetails,
  asStructuredMathDetails,
} from './details';
import { BLedgerTable } from '@/components/bureau';

const props = defineProps<{
  evaluation: EvaluationView;
  /** HUMAN_RUBRIC 的 criterion 元数据（label/weight），可无。 */
  criteria?: Criterion[];
}>();

const numeric = computed(() => (props.evaluation.method === 'NUMERIC_SCALAR_V1' ? asNumericDetails(props.evaluation.details) : null));
const imageAnswers = computed(() => props.evaluation.method==='IMAGE_ANSWERS_V1'?asImageAnswerDetails(props.evaluation.details):null);
const structured = computed(() => (props.evaluation.method === 'MATH_STRUCTURED_V1' ? asStructuredMathDetails(props.evaluation.details) : null));
const execution = computed(() =>
  props.evaluation.method === 'HIDDEN_TESTS_V1' || props.evaluation.method === 'HTTP_TESTS_V1'
    ? asExecutionDetails(props.evaluation.details)
    : null,
);
const rubric = computed(() => (props.evaluation.method === 'HUMAN_RUBRIC_V1' ? asRubricDetails(props.evaluation.details) : null));

const known = computed(() => !!(imageAnswers.value ?? numeric.value ?? structured.value ?? execution.value ?? rubric.value));

const execSummary = computed(() => {
  const d = execution.value;
  if (!d) return [];
  const counts = new Map<string, number>();
  for (const c of d.cases) counts.set(c.status, (counts.get(c.status) ?? 0) + 1);
  return [...counts.entries()].map(([status, n]) => ({
    status,
    label: CASE_STATUS_LABELS[status as keyof typeof CASE_STATUS_LABELS] ?? status,
    count: n,
  }));
});

const criterionMeta = computed(() => new Map((props.criteria ?? []).map((c) => [c.id, c])));

const rubricRows = computed(() => {
  const d = rubric.value;
  if (!d) return [];
  return Object.entries(d.ratings).map(([id, r]) => ({
    id,
    label: criterionMeta.value.get(id)?.label ?? id,
    weight: criterionMeta.value.get(id)?.weight,
    score: r.score,
    evidence: r.evidence,
  }));
});
</script>

<template>
  <!-- 数值判题 -->
  <div v-if="numeric" class="eval-details">
    <p class="kv-line">
      判定：<b :style="{ color: numeric.accepted ? 'var(--olive)' : 'var(--seal)' }">{{ numeric.accepted ? '相符' : '不符' }}</b>
      <span class="prov" style="margin-left:10px">{{ numeric.reason }}</span>
    </p>
    <p class="prov">适用范围：{{ numeric.scope }}</p>
  </div>

  <div v-else-if="imageAnswers" class="eval-details"><p>已作答 {{imageAnswers.answered}} / {{imageAnswers.total}} 题 · 覆盖率 {{(100*imageAnswers.answered/Math.max(1,imageAnswers.total)).toFixed(1)}}%</p><p class="hint">漏答不记零分；部分完成的得分不进入完整基准成绩。</p><ul class="detail-list"><li v-for="c in imageAnswers.cases" :key="c.id"><code>{{c.id}}</code> {{({CORRECT:'正确',INCORRECT:'错误',MISSING:'未作答'} as Record<string,string>)[c.status]??c.status}}</li></ul></div>
  <!-- 逐题判题 -->
  <div v-else-if="structured" class="eval-details">
    <p class="kv-line">
      逐题判定：{{ structured.questions.filter((q) => q.accepted).length }} / {{ structured.questions.length }} 题相符
    </p>
    <ul class="detail-list">
      <li v-for="q in structured.questions" :key="q.id">
        <code>{{ q.id }}</code>
        <span :style="{ color: q.accepted ? 'var(--olive)' : 'var(--seal)' }">{{ q.accepted ? '相符' : '不符' }}</span>
        <span class="prov">权重 {{ q.weight }}</span>
        <span v-if="q.status === 'INVALID_OUTPUT'" class="prov" style="color:var(--amber)">作答无法解析（INVALID_OUTPUT）</span>
      </li>
    </ul>
    <p class="prov">适用范围：{{ structured.scope }}</p>
  </div>

  <!-- 执行类（隐藏测试 / HTTP 用例） -->
  <div v-else-if="execution" class="eval-details">
    <p class="kv-line">
      用例通过 <b class="reading">{{ execution.passed }}</b> / {{ execution.total }}
      <span v-for="s in execSummary" :key="s.status" class="prov" style="margin-left:10px">{{ s.label }} ×{{ s.count }}</span>
    </p>
    <BLedgerTable>
      <template #head>
        <tr><th>#</th><th>状态</th><th>耗时</th></tr>
      </template>
      <tr v-for="(c, i) in execution.cases" :key="i">
        <td class="prov">用例 {{ i + 1 }}</td>
        <td>
          <span :style="{ color: c.status === 'PASSED' ? 'var(--olive)' : 'var(--seal)' }">
            {{ CASE_STATUS_LABELS[c.status] ?? c.status }}
          </span>
        </td>
        <td class="mono">{{ c.wallMilliseconds }} ms</td>
      </tr>
    </BLedgerTable>
    <p class="prov">
      执行环境：{{ execution.environment.image }} · 隔离 {{ execution.environment.isolation }} ·
      {{ RUNTIME_LABELS[execution.environment.profile] ?? execution.environment.profile }}
    </p>
    <p class="prov">用例的请求与期望内容属隐藏题库，公开结果不含其内容；无 QPS / 内存峰值认证数据。适用范围：{{ execution.scope }}</p>
  </div>

  <!-- 人工量表 -->
  <div v-else-if="rubric" class="eval-details">
    <p v-if="rubric.status === 'UNVERIFIABLE'" class="notice">评审人认定本作品无法核验（UNVERIFIABLE），不给出分数。</p>
    <BLedgerTable v-if="rubricRows.length">
      <template #head>
        <tr><th>评分项</th><th>权重</th><th>评分</th><th>证据</th></tr>
      </template>
      <tr v-for="r in rubricRows" :key="r.id">
        <td>{{ r.label }}</td>
        <td class="mono">{{ r.weight ?? '—' }}</td>
        <td class="reading">{{ r.score }}</td>
        <td style="white-space:pre-wrap">{{ r.evidence }}</td>
      </tr>
    </BLedgerTable>
    <p v-if="rubric.note" class="kv-line" style="white-space:pre-wrap">评审说明：{{ rubric.note }}</p>
  </div>

  <!-- 未知/旧版载荷：不猜字段 -->
  <p v-else-if="!known" class="prov">此评测记录的明细格式未被本页识别，仅以状态与分数为准。</p>
</template>

<style scoped>
.eval-details { font-size:var(--text-small); }
.kv-line { margin: 6px 0; }
.detail-list { list-style: none; padding: 0; margin: 8px 0; }
.detail-list li { display: flex; gap: 12px; padding: 5px 0; border-bottom: 1px dashed var(--hairline); align-items: baseline; }
</style>
