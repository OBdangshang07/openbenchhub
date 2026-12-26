<script setup lang="ts">
/**
 * MATH · 数学：原始作答 + 逐题卡片（question/answer/unit）+ 公式渲染。
 * 公式经 katex 渲染，失败一律回退原文；不做任意代数式执行。
 */
import { computed } from 'vue';
import katex from 'katex';
import 'katex/dist/katex.min.css';
import type { EvaluationView, PublicGraderConfig, SubmissionView, VersionView } from '@/lib/types';
import EvalDetails from './EvalDetails.vue';
import { renderMathMarkdown } from '@/lib/math-markdown';

const props = defineProps<{
  submission: SubmissionView;
  version: VersionView;
  grader?: PublicGraderConfig | null;
  current?: EvaluationView | null;
}>();

interface MathAnswer {
  answer: string;
  unit: string;
}
const mode = computed(() => props.version.spec?.evaluation.mode);
const proofHtml = computed(() => ['HUMAN_RUBRIC', 'HUMAN_PAIRWISE'].includes(mode.value ?? '') ? renderMathMarkdown(props.submission.textContent ?? '') : '');

/** MATH_STRUCTURED 的 textContent 是 JSON 字符串：{questionId: {answer, unit}}。解析失败则视为标量作答。 */
const parsed = computed<Record<string, MathAnswer> | null>(() => {
  if (mode.value !== 'MATH_STRUCTURED') return null;
  const text = props.submission.textContent;
  if (!text) return null;
  try {
    const v = JSON.parse(text) as unknown;
    if (typeof v !== 'object' || v === null || Array.isArray(v)) return null;
    const out: Record<string, MathAnswer> = {};
    for (const [k, entry] of Object.entries(v as Record<string, unknown>)) {
      if (typeof entry === 'object' && entry !== null && typeof (entry as Record<string, unknown>)['answer'] === 'string') {
        out[k] = entry as MathAnswer;
      }
    }
    return Object.keys(out).length ? out : null;
  } catch {
    return null;
  }
});

const questionMeta = computed(() => new Map((props.grader?.questions ?? []).map((q) => [q.id ?? '', q])));

const cards = computed(() => {
  const answers = parsed.value;
  if (!answers) return [];
  // 以公开题目顺序为准；作答中多出的键附后
  const ids = [
    ...(props.grader?.questions ?? []).map((q) => q.id ?? ''),
    ...Object.keys(answers).filter((id) => !questionMeta.value.has(id)),
  ];
  return ids.map((id) => ({
    id,
    answer: answers[id] ?? { answer: '', unit: '' },
    meta: questionMeta.value.get(id) ?? null,
  }));
});

/** katex 渲染；失败回退 null（模板回退为纯文本原文）。 */
function tex(source: string): string | null {
  if (!source || source.length > 12000) return null;
  try {
    return katex.renderToString(source, { throwOnError: true, strict: 'ignore', trust: false, maxSize: 10, maxExpand: 300 });
  } catch {
    return null;
  }
}
</script>

<template>
  <div>
    <div v-if="proofHtml" class="markdown" v-html="proofHtml"></div>
    <template v-else-if="cards.length">
      <div v-for="c in cards" :key="c.id" class="aside-block" style="background:var(--card)">
        <h4>题 {{ c.id }}<template v-if="c.meta"> · {{ c.meta.type }}<template v-if="c.meta.weight != null"> · 权重 {{ c.meta.weight }}</template></template></h4>
        <div class="math-answer">
          <span v-if="tex(c.answer.answer)" class="math-tex" v-html="tex(c.answer.answer)"></span>
          <code v-else>{{ c.answer.answer || '未作答或格式不符' }}</code>
          <span v-if="c.answer.unit" class="prov" style="margin-left:8px">单位 {{ c.answer.unit }}</span>
          <span v-else-if="c.meta?.unit" class="prov" style="margin-left:8px">要求单位 {{ c.meta.unit }}</span>
        </div>
      </div>
    </template>

    <template v-else-if="submission.textContent">
      <p class="prov">{{ mode === 'NUMERIC_EXACT' ? '标量作答（NUMERIC_EXACT）' : '原始作答（结构化格式未能解析）' }}：</p>
      <div class="math-answer">
        <span v-if="tex(submission.textContent.trim())" class="math-tex" v-html="tex(submission.textContent.trim())"></span>
        <code v-else>{{ submission.textContent }}</code>
      </div>
    </template>

    <div v-else class="empty-plate"><div class="t">暂无数据</div>此作品无文本作答。</div>

    <details style="margin-top:14px">
      <summary class="prov" style="cursor:pointer">原始作答原文</summary>
      <pre class="raw-block">{{ submission.textContent }}</pre>
    </details>

    <p v-if="!proofHtml" class="prov" style="margin-top:10px">
      支持小数、精确有理数、精确文本与显式单位；单位须精确匹配，不做暗含换算；不支持任意代数式执行。
    </p>
    <p v-else class="prov" style="margin-top:10px">证明与推导按公开量表或匿名对比评审；公式渲染不代表证明已获验证。</p>

    <template v-if="current">
      <div class="catalogue-rule"><span class="label">核验结果</span><div class="line"></div></div>
      <EvalDetails :evaluation="current" />
    </template>
  </div>
</template>

<style scoped>
.math-answer { padding: 10px 0 4px; font-size:var(--text-body); overflow-x: auto; }
.raw-block {
  background: var(--paper-2); border: 1px solid var(--hairline);
  padding: 12px 16px; overflow-x: auto; font-family: var(--mono); font-size:var(--text-small);
  white-space: pre-wrap; word-break: break-all; margin-top: 8px;
}
</style>
