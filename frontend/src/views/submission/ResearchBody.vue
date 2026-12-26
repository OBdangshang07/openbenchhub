<script setup lang="ts">
/**
 * RESEARCH · 研究：报告正文（renderMarkdown，禁原始 HTML）+ 结论—来源列表。
 * 证据提交/引用核查区由 EvidenceSection 承担；此处仅呈现结论与来源的关联。
 */
import { computed } from 'vue';
import type { EvidenceView, SubmissionView, VersionView } from '@/lib/types';
import { renderMarkdown } from '@/lib/markdown';

const props = defineProps<{
  submission: SubmissionView;
  version: VersionView;
  evidence?: EvidenceView | null;
}>();

const report = computed(() => renderMarkdown(props.submission.textContent ?? ''));

const sourceMap = computed(() => new Map((props.evidence?.sources ?? []).map((s) => [s.id, s])));
</script>

<template>
  <div>
    <div class="catalogue-rule"><span class="label">报告正文</span><div class="line"></div></div>
    <div v-if="report" class="markdown" v-html="report"></div>
    <div v-else class="empty-plate"><div class="t">暂无数据</div>此作品无报告正文（或正文在附件中）。</div>

    <template v-if="evidence && (evidence.claims ?? []).length">
      <div class="catalogue-rule"><span class="label">结论 — 来源</span><div class="line"></div></div>
      <div v-for="c in evidence.claims ?? []" :key="c.id" class="aside-block" style="background:var(--card)">
        <h4>结论 {{ c.id }}</h4>
        <p style="font-size:var(--text-small)">{{ c.statement }}</p>
        <p class="prov" style="margin-top:6px">推理：{{ c.reasoning }}</p>
        <ul class="src-list">
          <li v-for="sid in c.sourceIds" :key="sid">
            <code>{{ sid }}</code>
            <template v-if="sourceMap.get(sid)">
              — {{ sourceMap.get(sid)!.title }}
              <a v-if="sourceMap.get(sid)!.url" :href="sourceMap.get(sid)!.url" target="_blank" rel="noreferrer noopener">↗</a>
              <span v-else-if="sourceMap.get(sid)!.resourceId" class="prov">固定材料 {{ sourceMap.get(sid)!.resourceId }}</span>
            </template>
            <span v-else class="prov">（未声明的来源引用）</span>
          </li>
        </ul>
      </div>
      <p class="prov">链接存在不等于事实正确；平台不自动抓取任意 URL，核查由获授权的评审人提交（见下方证据与核查区）。</p>
    </template>
    <p v-else-if="evidence === null" class="prov" style="margin-top:12px">此作品尚未提交研究证据；发布后由本人在下方证据区提交一次，不可覆盖。</p>
  </div>
</template>

<style scoped>
.src-list { list-style: none; padding: 0; margin: 8px 0 0; }
.src-list li { padding: 4px 0; border-top: 1px dashed var(--hairline); font-size:var(--text-small); }
</style>
