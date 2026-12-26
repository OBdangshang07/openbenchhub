<script setup lang="ts">
import { computed, onBeforeUnmount, ref, watch } from 'vue';
import type { AssetView, RunConfig, SubmissionView, VersionView } from '@/lib/types';
import { createDraftPreview, deleteSubmissionDraft, sealSubmission, updateSubmissionDraft } from '@/lib/api/submissions';
import { downloadAsset, uploadAsset } from '@/lib/api/assets';
import { useToastStore } from '@/stores/toast';
import { BDialog, BFacts, BSubmissionPane } from '@/components/bureau';
import { saveBlob } from './details';
import ImageSetUploader from '@/components/ImageSetUploader.vue';

const props = defineProps<{ submission: SubmissionView; version: VersionView | null }>();
const emit = defineEmits<{ updated: [SubmissionView]; deleted: [] }>();
const toast = useToastStore();
const run = ref<RunConfig>({ model: '' });
const modelIdentityId = ref<string | null>(null);
const text = ref('');
const asset = ref<AssetView | null>(null);
const entry = ref('');
const busy = ref(false);
const previewUrl = ref<string | null>(null);
const expiresAt = ref<string | null>(null);
const previewError = ref('');
const previewLoading = ref(false);
const previewExpired = ref(false);
const confirm = ref<'publish' | 'delete' | null>(null);
let generation = 0;
let expiryTimer: ReturnType<typeof setTimeout> | undefined;
function clearPreview(): void {
  generation++;
  clearTimeout(expiryTimer);
  previewLoading.value = false;
  previewUrl.value = null;
  expiresAt.value = null;
  previewExpired.value = false;
}
onBeforeUnmount(clearPreview);
const isText = computed(() => !props.submission.asset);
const attachmentChanged = computed(() => asset.value?.id !== props.submission.asset?.id);
const dirty = computed(() => JSON.stringify(run.value) !== JSON.stringify(props.submission.run)
  || text.value !== (props.submission.textContent ?? '') || attachmentChanged.value
  || entry.value !== (props.submission.previewEntrypoint || props.submission.asset?.preview?.entrypoint || '')
  || modelIdentityId.value !== (props.submission.modelIdentity?.id ?? null));
const summary = computed(() => [
  { k: '基准', v: props.version?.spec?.title || props.submission.versionId },
  { k: '版本', v: props.version?.number || '固定版本' },
  { k: '模型', v: props.submission.run?.model },
  { k: '推理强度', v: props.submission.run?.reasoningEffort || '未声明 / 不清楚' },
  { k: '网页入口', v: props.submission.previewEntrypoint || props.submission.asset?.preview?.entrypoint || '无' },
]);
watch(() => [props.submission.id, props.submission.revision], () => {
  clearPreview();
  run.value = { ...(props.submission.run ?? { model: '' }) };
  modelIdentityId.value = props.submission.modelIdentity?.id ?? null;
  text.value = props.submission.textContent ?? '';
  asset.value = props.submission.asset ?? null;
  entry.value = props.submission.previewEntrypoint || asset.value?.preview?.entrypoint || '';
  previewError.value = '';
  if (asset.value?.staticSite) void preview();
}, { immediate: true });
async function preview(): Promise<void> {
  if (!props.submission.id || attachmentChanged.value) return;
  const seq = ++generation;
  previewLoading.value = true;
  previewError.value = '';
  previewExpired.value = false;
  try {
    const p = await createDraftPreview(props.submission.id, entry.value || undefined);
    if (seq !== generation || !p) return;
    previewUrl.value = p.previewUrl ?? null;
    expiresAt.value = p.expiresAt ?? null;
    clearTimeout(expiryTimer);
    expiryTimer = setTimeout(() => { previewUrl.value = null; previewExpired.value = true; }, Math.max(0, Date.parse(p.expiresAt ?? '') - Date.now()));
  } catch (e) {
    if (seq === generation) previewError.value = e instanceof Error ? e.message : '预览暂不可用';
  } finally { if (seq === generation) previewLoading.value = false; }
}
async function replaceFile(event: Event): Promise<void> {
  const input = event.target as HTMLInputElement;
  const file = input.files?.[0];
  if (!file || busy.value) return;
  busy.value = true;
  try {
    const uploaded = await uploadAsset(file, 'SUBMISSION');
    if (!uploaded) return;
    asset.value = uploaded;
    entry.value = uploaded.preview?.entrypoint ?? '';
    clearPreview();
    toast.ok('新附件已上传，请保存草稿后检查实际预览。');
  } catch (e) { toast.error(e, '替换附件失败'); }
  finally { busy.value = false; input.value = ''; }
}
async function save(): Promise<void> {
  if (!props.submission.id || busy.value) return;
  busy.value = true;
  try {
    const metadata = { ...run.value };
    for (const key of ['attempts', 'durationSeconds', 'totalTokens'] as const) {
      if ((metadata[key] as unknown) === '') metadata[key] = null;
    }
    const updated = await updateSubmissionDraft(props.submission.id, {
      revision: props.submission.revision ?? 0, run: metadata,
      textContent: isText.value ? text.value : null,
      assetId: isText.value ? null : asset.value?.id,
      previewEntrypoint: asset.value?.staticSite ? entry.value || null : null,
      modelIdentityId: modelIdentityId.value,
      associateModel: props.submission.modelAssociationEnabled,
    });
    clearPreview();
    if (updated) emit('updated', updated);
    toast.ok('草稿已保存。');
  } catch (e) { toast.error(e, '保存失败，请重新读取草稿后重试'); }
  finally { busy.value = false; }
}
async function finish(): Promise<void> {
  if (!props.submission.id || busy.value) return;
  busy.value = true;
  try {
    if (confirm.value === 'delete') { await deleteSubmissionDraft(props.submission.id);clearPreview();emit('deleted');toast.ok('草稿已删除。'); }
    else { const published = await sealSubmission(props.submission.id);clearPreview();if (published) emit('updated', published);toast.ok('作品已发布。'); }
    confirm.value = null;
  } catch (e) { toast.error(e, '操作失败'); }
  finally { busy.value = false; }
}
async function download(): Promise<void> {
  if (!asset.value?.id || busy.value) return;
  busy.value = true;
  try { saveBlob(await downloadAsset(asset.value.id), asset.value.filename ?? 'artifact.zip'); }
  catch (e) { toast.error(e, '下载失败'); }
  finally { busy.value = false; }
}
</script>

<template>
  <section class="draft-workspace panel" aria-label="草稿工作台">
    <h2 class="section-title">草稿工作台</h2>
    <p class="prov">检查服务器上的实际作品，保存修改后再发布。草稿与预览链接不公开展示；短时预览链接请勿分享。</p>
    <form class="draft-form" @submit.prevent="save">
      <div class="draft-fields">
        <label v-if="asset?.staticSite">展示网页入口<select class="field-input" v-model="entry" :disabled="busy"><option v-for="path in asset.preview?.candidates ?? []" :key="path" :value="path">{{ path }}</option></select></label>
      </div>
      <p v-if="asset?.staticSite" class="prov">可先试览不同入口，确认后保存为发布入口。入口修改仅影响这份作品。</p>
      <label v-if="isText">作品正文<textarea class="field-input" v-model="text" rows="10" maxlength="200000" required :disabled="busy" /></label>
      <label>运行备注（选填）<textarea class="field-input" v-model="run.notes" rows="2" maxlength="4000" :disabled="busy" /></label>
      <details>
        <summary>编辑其他运行信息（选填）</summary>
        <div class="draft-fields">
          <label>调用来源<input class="field-input" v-model="run.provider" maxlength="100" :disabled="busy" /></label>
          <label>Agent / 工具<input class="field-input" v-model="run.harness" maxlength="100" :disabled="busy" /></label>
          <label>工具版本<input class="field-input" v-model="run.harnessVersion" maxlength="100" :disabled="busy" /></label>
          <label>尝试次数<input class="field-input" v-model.number="run.attempts" type="number" min="1" max="10000" :disabled="busy" /></label>
          <label>耗时（秒）<input class="field-input" v-model.number="run.durationSeconds" type="number" min="0" max="604800" :disabled="busy" /></label>
          <label>Token 数<input class="field-input" v-model.number="run.totalTokens" type="number" min="0" max="100000000" :disabled="busy" /></label>
          <label>人工修改<select class="field-input" v-model="run.humanEdited" :disabled="busy"><option :value="null">不清楚</option><option :value="true">是</option><option :value="false">否</option></select></label>
          <label>是否联网<select class="field-input" v-model="run.networkUsed" :disabled="busy"><option :value="null">不清楚</option><option :value="true">是</option><option :value="false">否</option></select></label>
        </div>
      </details>
      <div v-if="!isText" class="draft-attachment">
        <span>{{ asset?.filename }}</span>
        <button type="button" class="btn sm" :disabled="busy" @click="download">下载原文件</button>
        <label v-if="!asset?.imageSet">替换附件<input type="file" :disabled="busy" @change="replaceFile" /></label>
        <details v-else><summary>替换图片集</summary><ImageSetUploader purpose="SUBMISSION" :context-key="`draft-${submission.id}`" :disabled="busy" @busy="busy = $event" @complete="asset = $event; clearPreview()" /></details>
      </div>
      <div class="draft-actions">
        <button type="submit" class="btn" :disabled="busy || !dirty">{{ busy ? '处理中…' : '保存修改' }}</button>
        <button v-if="asset?.staticSite" type="button" class="btn" :disabled="busy || previewLoading || attachmentChanged" @click="preview">{{ previewLoading ? '加载预览…' : '预览所选入口' }}</button>
        <button type="button" class="btn seal" :disabled="busy || dirty" @click="confirm = 'publish'">发布作品</button>
        <button type="button" class="btn" :disabled="busy" @click="confirm = 'delete'">删除草稿</button>
      </div>
      <p v-if="dirty" class="prov" role="status">有未保存的修改，请先保存再发布。</p>
    </form>
    <p v-if="previewError" class="notice" role="alert">{{ previewError }} <button class="btn sm" :disabled="busy" @click="preview">重试预览</button></p>
    <p v-if="previewExpired" class="notice" role="status">预览链接已过期，请重新预览。</p>
    <p v-if="previewUrl && expiresAt" class="prov">预览有效至 {{ new Date(expiresAt).toLocaleTimeString() }}；保存、发布或删除后失效。</p>
    <BSubmissionPane v-if="previewUrl || isText || asset?.imageSet" :artifact="{ previewUrl, textContent: isText ? text : null }" :image-asset-id="asset?.imageSet ? asset.id : undefined" :height="600" fullscreen-enabled side-label="草稿作品" />
    <BDialog v-if="confirm" :busy="busy" :danger="confirm === 'delete'" :title="confirm === 'delete' ? '删除这份草稿？' : '确认发布作品'" @close="confirm = null">
      <template v-if="confirm === 'publish'"><BFacts :items="summary" /><p>发布后立即公开，可在模型信息区域更正型号和推理档位。</p></template>
      <p v-else>删除后无法恢复。已发布作品和其他作品引用的文件会保留。</p>
      <template #foot><button class="btn" :disabled="busy" @click="confirm = null">取消</button><button class="btn seal" :disabled="busy" @click="finish">{{ confirm === 'delete' ? '确认删除' : '确认发布' }}</button></template>
    </BDialog>
  </section>
</template>

<style scoped>
.draft-workspace { display: grid; gap: 16px; }
.draft-form { display: grid; gap: 16px; }
.draft-form label { display: grid; gap: 6px; min-width: 0; font-size: var(--text-small); }
.draft-form input, .draft-form select, .draft-form textarea { width: 100%; min-width: 0; }
.draft-fields { display: grid; grid-template-columns: repeat(2, minmax(0, 1fr)); gap: 14px; }
.draft-actions, .draft-attachment { display: flex; flex-wrap: wrap; gap: 10px; align-items: center; }
.draft-form textarea { resize: vertical; line-height: 1.6; }
.draft-form details > summary { cursor: pointer; padding: 8px 0; }
.draft-form details[open] .draft-fields { margin-top: 12px; }
@media (max-width: 640px) { .draft-fields { grid-template-columns: minmax(0, 1fr); } .draft-actions .btn { flex: 1 1 140px; } }
</style>
