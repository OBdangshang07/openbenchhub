<script setup lang="ts">
import { computed, ref, watch } from 'vue';
import type { CitationInput, EvidenceView } from '@/lib/types';
import { submitCitationCheck } from '@/lib/api/evidence';
import { safeHttpUrl } from '@/lib/url';
import { useAuthStore } from '@/stores/auth';
import { useToastStore } from '@/stores/toast';

const props = defineProps<{ submissionId: string; evidence: EvidenceView }>();
const emit = defineEmits<{ changed: [] }>();
const auth = useAuthStore();
const toast = useToastStore();
const sourceId = ref('');
const verdict = ref<CitationInput['verdict']>('UNVERIFIABLE');
const note = ref('');
const busy = ref(false);
const verdicts = { SUPPORTED: '成立', CONTRADICTED: '相悖', UNVERIFIABLE: '无法核验', SOURCE_UNAVAILABLE: '来源不可得' } as const;
const source = computed(() => props.evidence.sources?.find((s) => s.id === sourceId.value));
const previous = computed(() => props.evidence.checks?.find((c) => c.sourceId === sourceId.value && c.current && c.reviewerId === auth.user?.id));
watch(() => props.evidence, () => {
  if (!props.evidence.sources?.some((s) => s.id === sourceId.value)) sourceId.value = props.evidence.sources?.[0]?.id ?? '';
}, { immediate: true });
watch([sourceId, previous], () => {
  verdict.value = (previous.value?.verdict as CitationInput['verdict']) ?? 'UNVERIFIABLE';
  note.value = previous.value?.evidence ?? '';
}, { immediate: true });
async function submit(): Promise<void> {
  if (busy.value || !source.value || !note.value.trim()) return;
  busy.value = true;
  try {
    await submitCitationCheck(props.submissionId, {
      sourceId: sourceId.value, verdict: verdict.value, evidence: note.value,
      ...(previous.value?.id ? { supersedesId: previous.value.id } : {}),
    });
    toast.ok(previous.value ? '引用核查修正已提交，旧记录保留' : '引用核查已提交');
    emit('changed');
  } catch (e) { toast.error(e, '引用核查提交失败'); }
  finally { busy.value = false; }
}
</script>

<template>
  <div class="form-block" style="max-width:760px">
    <h2>引用核查</h2>
    <p class="hint">核查引用内容是否支持结论；链接可访问本身不代表结论成立。</p>
    <div class="form-field">
      <label for="citation-source">来源</label>
      <select id="citation-source" v-model="sourceId" :disabled="busy">
        <option v-for="s in evidence.sources" :key="s.id" :value="s.id">{{ s.id }} · {{ s.title }}</option>
      </select>
    </div>
    <div v-if="source" class="aside-block" style="background:var(--card)">
      <h4>{{ source.title }}</h4>
      <a v-if="safeHttpUrl(source.url)" :href="safeHttpUrl(source.url)" target="_blank" rel="noopener noreferrer">查看来源 ↗</a>
      <a v-else-if="source.resourceId" :href="`/api/v1/assets/${source.resourceId}/download`">下载固定材料</a>
      <p style="white-space:pre-wrap">{{ source.quotation }}</p>
      <p v-for="claim in evidence.claims?.filter((c) => c.sourceIds.includes(sourceId))" :key="claim.id" class="prov">结论 {{ claim.id }}：{{ claim.statement }} · 推理：{{ claim.reasoning }}</p>
    </div>
    <p v-if="previous" class="notice">你已有此来源的当前有效核查。本次将修正评分，保留旧记录。</p>
    <div class="form-field">
      <label for="citation-verdict">核查结论</label>
      <select id="citation-verdict" v-model="verdict" :disabled="busy"><option v-for="(label, key) in verdicts" :key="key" :value="key">{{ label }}</option></select>
    </div>
    <div class="form-field">
      <label for="citation-evidence">核查依据（必填）</label>
      <textarea id="citation-evidence" v-model="note" rows="3" maxlength="4000" :disabled="busy"></textarea>
    </div>
    <button class="btn seal" :disabled="busy || !source || !note.trim()" @click="submit">{{ busy ? '提交中…' : previous ? '提交核查修正' : '提交引用核查' }}</button>
  </div>
</template>
