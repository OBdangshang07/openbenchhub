<script setup lang="ts">
/**
 * WRITING · 写作：阅读视图（统一任务与字数要求）、每 criterion 评分与证据、复评历史入口。
 * 模型评语只出现在下方「辅助意见」区块，不冒充专家审核。
 */
import { computed } from 'vue';
import type { EvaluationView, SubmissionView, VersionView } from '@/lib/types';
import { renderMarkdown } from '@/lib/markdown';
import { asRubricDetails } from './details';
import EvalDetails from './EvalDetails.vue';

const props = defineProps<{
  submission: SubmissionView;
  version: VersionView;
  /** current=true 的 HUMAN_RUBRIC_V1 评测，可无。 */
  current?: EvaluationView | null;
}>();

const prompt = computed(() => props.version.spec?.prompt ?? '');
const instructions = computed(() => props.version.spec?.evaluation.instructions ?? '');
const wordNote = computed(() => {
  const limits = props.version.spec?.limits;
  const parts: string[] = [];
  if (limits?.maxSeconds != null) parts.push(`时限 ${limits.maxSeconds} s`);
  if (limits?.maxAttempts != null) parts.push(`至多 ${limits.maxAttempts} 次尝试`);
  if (limits?.maxTokens != null) parts.push(`token 上限 ${limits.maxTokens}`);
  return parts.join(' · ');
});

const body = computed(() => renderMarkdown(props.submission.textContent ?? ''));
const rubricCurrent = computed(() => (props.current ? asRubricDetails(props.current.details) : null));
</script>

<template>
  <div>
    <div class="aside-block" style="background:var(--card)">
      <h4>统一任务</h4>
      <div class="markdown" v-html="renderMarkdown(prompt)"></div>
      <p v-if="instructions" class="prov" style="margin-top:8px">评审须知：{{ instructions }}</p>
      <p v-if="wordNote" class="prov">统一约束：{{ wordNote }}</p>
    </div>

    <div class="catalogue-rule"><span class="label">正文 · 阅读视图</span><div class="line"></div></div>
    <div v-if="body" class="markdown reading-view" v-html="body"></div>
    <div v-else class="empty-plate"><div class="t">暂无数据</div>此作品无文本正文。</div>

    <template v-if="current && rubricCurrent">
      <div class="catalogue-rule"><span class="label">当前有效人工评分</span><div class="line"></div></div>
      <EvalDetails :evaluation="current" :criteria="version.spec?.evaluation.criteria ?? []" />
    </template>
    <p class="prov" style="margin-top:10px">复评历史见下方「评分与历史」面板；历史记录保留，不重复计入。</p>
  </div>
</template>

<style scoped>
.reading-view {
  border: 1px solid var(--hairline-dark);
  background: var(--card);
  padding: 22px 28px;
  font-family: var(--serif);
  font-size:var(--text-body);
  line-height: 1.9;
}
</style>
