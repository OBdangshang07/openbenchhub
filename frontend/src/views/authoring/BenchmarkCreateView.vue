<script setup lang="ts">
/**
 * 新建基准（/new/benchmark）；?derive={slug} 时转为创建新版本
 * （POST /benchmarks/{slug}/versions）。流程按交接手册 §5：
 * 资源先传 POST /assets 拿 assetId 填入 spec.resourceIds，再建卷。
 *
 * 简化创建：首屏只必填名称、领域、任务提示词；链接标识留空由后端自动生成，
 * 版本号留空默认 1.0.0（派生新版本仍必填）；其余分区折叠为选填/默认设置。
 */
import { computed, onMounted, ref, watch } from 'vue';
import { useRoute, useRouter } from 'vue-router';
import { ApiError, idempotencyKey, type BodyOf } from '@/lib/client';
import { useUnsavedGuard } from '@/lib/unsaved';
import { addVersion, createBenchmark, versionHistory } from '@/lib/api/benchmarks';
import { requestReview } from '@/lib/api/versions';
import { describeError } from '@/lib/errors';
import { listMyAssets } from '@/lib/api/assets';
import { isUploadCancelled, uploadWithProgress, type UploadStatus } from '@/lib/upload';
import { useFormDraft } from '@/lib/drafts';
import { formatDateTime } from '@/lib/format';
import type { AssetView } from '@/lib/types';
import { useToastStore } from '@/stores/toast';
import { stampSeal } from '@/lib/seal';
import { BActionBar, BDialog, BEmptyPlate, BFileDrop, BFormSection, BLoadingPlate, BPage, BPageHeader, BStepRail } from '@/components/bureau';
import SpecForm from './SpecForm.vue';
import { emptySpec, specErrors } from './spec-shared';
import type { BenchmarkSpec } from '@/lib/types';

const route = useRoute();
const router = useRouter();
const toast = useToastStore();

const deriveSlug = ref(typeof route.query.derive === 'string' ? route.query.derive : '');
const slug = ref(deriveSlug.value);
const number = ref('1.0.0');
const spec = ref<BenchmarkSpec>(emptySpec());
const fieldErrors = ref<Record<string, string>>({});
const busy = ref(false);
const canReviewDirectly = computed(() => spec.value.kind === 'EXTERNAL_INDEX' || ['HUMAN_RUBRIC', 'HUMAN_PAIRWISE'].includes(spec.value.evaluation.mode));
const loadingSource = ref(!!deriveSlug.value);
const sourceError = ref<unknown>(null);
let createReceipt = { signature: '', key: idempotencyKey() };

/* ---- 未保存离开提醒：表单内容被改动后离开需确认；保存成功后的跳转不拦截 ---- */
const dirty = ref(false);
watch([slug, number, spec], () => { dirty.value = true; }, { deep: true });
const { confirmOpen: leaveConfirmOpen, decide: decideLeave, markClean } = useUnsavedGuard(dirty, computed(() => busy.value || uploading.value));

/* ---- 本地暂存：仅保存在此设备，不自动恢复；创建成功后清除 ---- */
interface CreateDraftData { slug: string; number: string; spec: BenchmarkSpec }
const draftScope = computed(() => (deriveSlug.value ? `derive:${deriveSlug.value}` : 'new-benchmark'));
const { pending: draftPending, takePending: takeDraft, discardPending: discardDraft, clear: clearDraft } =
  useFormDraft<CreateDraftData>(
    draftScope,
    () => ({ slug: slug.value, number: number.value, spec: spec.value }),
    [slug, number, spec],
    { enabled: () => dirty.value },
  );
const draftSavedAt = computed(() => (draftPending.value ? formatDateTime(new Date(draftPending.value.savedAt).toISOString()) : ''));

function restoreDraft(): void {
  const d = takeDraft();
  if (!d) return;
  if (typeof d.slug === 'string') slug.value = d.slug;
  if (typeof d.number === 'string') number.value = d.number;
  if (d.spec && typeof d.spec === 'object') spec.value = d.spec;
  toast.push('info', '已恢复本地暂存的内容（尚未保存到服务器）。');
}

const SLUG_RE = /^[a-z0-9]+(?:-[a-z0-9]+)*$/;
const NUMBER_RE = /^[0-9]+\.[0-9]+\.[0-9]+$/;

/* ---- 任务资源：先传资源，把 assetId 填进 spec.resourceIds ---- */
const myResources = ref<AssetView[]>([]);
const uploading = ref(false);

async function loadResources(): Promise<void> {
  try {
    const res = await listMyAssets({ page: 0, size: 100 });
    myResources.value = (res?.items ?? []).filter((a) => a.purpose === 'RESOURCE');
  } catch {
    /* 资源列表读取失败不阻塞新建基准 */
  }
}

onMounted(() => void loadResources());
onMounted(() => { if (deriveSlug.value) void loadSource(); });

async function loadSource(): Promise<void> {
  loadingSource.value = true; sourceError.value = null;
  try {
    const history = (await versionHistory(deriveSlug.value)) ?? [];
    const selected = typeof route.query.from === 'string' ? history.find(v => v.id === route.query.from) : [...history].filter(v => v.status === 'PUBLISHED').sort((a,b) => (b.publishedAt ?? '').localeCompare(a.publishedAt ?? '') || (b.id ?? '').localeCompare(a.id ?? ''))[0];
    if (!selected?.spec || !selected.number) throw new Error('找不到原版本，请从“我的基准”重新选择。');
    spec.value = JSON.parse(JSON.stringify(selected.spec)) as BenchmarkSpec;
    const parts = selected.number.split('.');
    let patch = BigInt(parts[2] ?? '0') + 1n;
    const used = new Set(history.map(v => v.number));
    while (used.has(`${parts[0]}.${parts[1]}.${patch}`)) patch++;
    number.value = `${parts[0]}.${parts[1]}.${patch}`;
    // 等待表单监听记录程序性赋值后，再将初始复制视为未编辑。
    await Promise.resolve(); markClean();
  } catch (e) { sourceError.value = e; }
  finally { loadingSource.value = false; }
}

function attach(id: string | undefined): void {
  if (!id || spec.value.resourceIds.includes(id)) return;
  spec.value.resourceIds.push(id);
}

function detach(id: string): void {
  spec.value.resourceIds = spec.value.resourceIds.filter((r) => r !== id);
}

/* ---- 任务资源：XHR 真实进度上传，可取消；文件名以后端返回为准 ---- */
const uploadPercent = ref(0);
const uploadStage = ref<UploadStatus>('uploading');
const uploadCancel = ref<(() => void) | null>(null);

async function upload(ev: Event): Promise<void> {
  const file = (ev.target as HTMLInputElement).files?.[0];
  (ev.target as HTMLInputElement).value = '';
  if (!file) return;
  if (file.size > 50 * 1024 * 1024) {
    toast.push('error', '文件超过 50 MiB 上限，请压缩后再传。');
    return;
  }
  uploading.value = true;
  uploadPercent.value = 0;
  uploadStage.value = 'uploading';
  const handle = uploadWithProgress(file, 'RESOURCE', {
    onProgress: (percent, status) => { uploadPercent.value = percent; uploadStage.value = status; },
  });
  uploadCancel.value = handle.cancel;
  try {
    const asset = await handle.promise;
    if (asset?.id) attach(asset.id);
    toast.ok(`资源已入库：${asset?.filename ?? file.name}`);
    await loadResources();
  } catch (e) {
    if (isUploadCancelled(e)) {
      toast.push('info', '已取消上传。注意：取消前服务器可能已收到部分或全部内容。');
    } else {
      toast.error(e, '资源上传失败');
    }
  } finally {
    uploading.value = false;
    uploadCancel.value = null;
  }
}

/* ---- 建卷：spec 序列化为 DraftInput（空来源字段省略，空预算省略） ---- */
type DraftInput = BodyOf<'/api/v1/benchmarks', 'post'>['spec'];

function normalize(specIn: BenchmarkSpec): DraftInput {
  const s = JSON.parse(JSON.stringify(specIn)) as BenchmarkSpec;
  const limits = s.limits;
  return {
    ...s,
    sourceUrl: s.sourceUrl || undefined,
    sourceRevision: s.sourceRevision || undefined,
    limits: {
      ...(typeof limits.maxSeconds === 'number' && Number.isFinite(limits.maxSeconds) ? { maxSeconds: limits.maxSeconds } : {}),
      ...(typeof limits.maxAttempts === 'number' && Number.isFinite(limits.maxAttempts) ? { maxAttempts: limits.maxAttempts } : {}),
      ...(typeof limits.maxTokens === 'number' && Number.isFinite(limits.maxTokens) ? { maxTokens: limits.maxTokens } : {}),
    },
  };
}

async function submit(sendForReview = false): Promise<void> {
  if (busy.value || uploading.value || loadingSource.value || sourceError.value) return;
  fieldErrors.value = specErrors(spec.value);
  if (!deriveSlug.value && slug.value && (!SLUG_RE.test(slug.value) || slug.value.length > 80)) {
    fieldErrors.value.slug = '链接标识须为小写字母数字连字符（如 math-scalar-demo），不超过 80 字符；也可留空自动生成。';
  }
  const numberValue = number.value || '1.0.0';
  if ((deriveSlug.value && !number.value) || !NUMBER_RE.test(numberValue)) {
    fieldErrors.value.number = deriveSlug.value
      ? '派生新版本须填写版本号，形如 1.0.0（数字.数字.数字）。'
      : '版本号形如 1.0.0（数字.数字.数字），留空默认 1.0.0。';
  }
  if (Object.keys(fieldErrors.value).length > 0) {
    toast.push('error', '请检查并修正表单中标出的错误。');
    return;
  }
  busy.value = true;
  try {
    const body = normalize(spec.value);
    const input = { slug: slug.value || null, number: numberValue, spec: body };
    const signature = JSON.stringify(input);
    if (createReceipt.signature !== signature) createReceipt = { signature, key: idempotencyKey() };
    const created = deriveSlug.value
      ? await addVersion(deriveSlug.value, { number: numberValue, spec: body })
      : await createBenchmark(input, createReceipt.key);
    markClean();
    clearDraft();
    if (sendForReview && canReviewDirectly.value && created?.id) {
      try {
        await requestReview(created.id);
        toast.ok('已提交审核。审核通过后，其他用户就能找到并使用这个基准。');
        stampSeal({ text: '送审', sub: 'IN REVIEW', tone: 'ink' });
        void router.push({ name: 'me-versions' });
      } catch (e) {
        toast.error(e, '草稿已保存，但送审结果未确认；请在编辑页查看状态并继续，无需重新创建');
        void router.push({ name: 'version-edit', params: { id: created.id } });
      }
    } else {
      toast.ok(canReviewDirectly.value ? '草稿已保存，仅你和管理员可见；准备好后可提交审核。' : '草稿已保存，接下来配置判题内容，再提交审核。');
      if (created?.id) void router.push({ name: 'version-edit', params: { id: created.id } });
      else void router.push({ name: 'me-versions' });
    }
  } catch (e) {
    if (e instanceof ApiError && e.isFieldError && e.fields) {
      fieldErrors.value = { ...fieldErrors.value, ...e.fields };
    } else if (e instanceof ApiError && e.isConflict) {
      fieldErrors.value = { ...fieldErrors.value, ...(deriveSlug.value ? { number: '此版本号已存在，请递增。' } : { slug: '此链接标识已被占用，请更换或留空自动生成。' }) };
    } else if (e instanceof ApiError && e.isRateLimited) {
      toast.error(e, '操作过频，请稍候再试');
    } else {
      toast.error(e, '新建基准失败');
    }
  } finally {
    busy.value = false;
  }
}

/* ---- 步骤导轨：SpecForm 四节 + 链接与版本 + 任务资源 ---- */
const railSteps = computed(() => {
  const e = fieldErrors.value;
  const taskDone = !!spec.value.title.trim() && !!spec.value.prompt.trim();
  return [
    { id: 'spec-task', label: '任务内容', state: (e.title || e.prompt || e.images ? 'error' : taskDone ? 'done' : 'todo') as 'todo' | 'done' | 'error' },
    { id: 'spec-output', label: '提交格式', state: 'done' as const },
    { id: 'spec-rules', label: '评测规则', state: (e.instructions || e.criteria ? 'error' : 'done') as 'done' | 'error' },
    { id: 'spec-optional', label: '选填信息', state: (e.sourceUrl || e.sourceRevision ? 'error' : 'optional') as 'optional' | 'error' },
    { id: 'spec-link', label: '链接与版本', state: (e.slug || e.number ? 'error' : 'optional') as 'optional' | 'error' },
    ...(spec.value.category !== 'MULTIMODAL' ? [{ id: 'spec-resources', label: '任务资源', state: 'optional' as const }] : []),
  ];
});
</script>

<template>
  <BPage class="editor-page">
    <BPageHeader
      :crumbs="[{ label: '我的基准', to: '/me/versions' }, { label: deriveSlug ? '创建新版本' : '新建基准' }]"
      :eyebrow="deriveSlug ? `派生自 ${deriveSlug}` : '创作 · 新建基准'"
      :title="deriveSlug ? '创建新版本' : '新建基准'"
      lede="填写名称、领域和提示词即可。提交审核后由管理员上架；还没准备好也可以只保存草稿。"
    >
      <template #actions><RouterLink to="/agent#author" class="btn">让 Agent 创建并上传</RouterLink></template>
    </BPageHeader>

    <div v-if="deriveSlug" class="notice">
      已为新版本带入原来的题目和公开设置，并推荐未使用的版本号；可以在此基础上修改。
    </div>
    <div v-if="deriveSlug" class="notice seal">
      原有版本保持不变。新版本不复制私有标准答案与判题内容，自动判题需保存后重新配置。
    </div>

    <div v-if="draftPending && !loadingSource && !sourceError" class="notice">
      发现 {{ draftSavedAt }} 的本地暂存（仅保存在此设备，未上传服务器）。
      <button type="button" class="btn sm" @click="restoreDraft">恢复草稿</button>
      <button type="button" class="btn sm" @click="discardDraft">丢弃</button>
    </div>

    <BLoadingPlate v-if="loadingSource" shape="lines" :count="5" label="正在读取原版本" />
    <BEmptyPlate v-else-if="sourceError" title="无法读取原版本">{{ describeError(sourceError) }}<br><button class="btn" @click="loadSource">重新读取</button></BEmptyPlate>
    <form v-else class="form-layout" novalidate @submit.prevent="submit(canReviewDirectly)">
      <BStepRail :steps="railSteps" title="填写进度" />
      <div class="form-main">
      <fieldset :disabled="busy" class="plain-fieldset">
      <SpecForm :spec="spec" :errors="fieldErrors" compact @busy="uploading = $event" />

      <BFormSection id="spec-link" no="五" title="链接与版本" description="留空自动生成链接标识；版本号默认 1.0.0。" :state="fieldErrors.slug || fieldErrors.number ? 'error' : 'optional'">
      <details class="fold" :open="!!deriveSlug || !!fieldErrors.slug || !!fieldErrors.number">
        <summary>链接与版本（选填）</summary>
        <div class="fold-body">
      <div class="form-grid" style="margin-bottom:0">
        <div class="form-field">
          <label for="create-slug">链接标识（选填）</label>
          <input id="create-slug" v-model.trim="slug" :disabled="!!deriveSlug" placeholder="留空自动生成，如 math-scalar-demo">
          <div class="hint">小写字母数字连字符；留空由系统自动生成，创建后不可改</div>
          <div v-if="fieldErrors.slug" class="err">{{ fieldErrors.slug }}</div>
        </div>
        <div class="form-field">
          <label for="create-number">版本号{{ deriveSlug ? '' : '（选填）' }}</label>
          <input id="create-number" v-model.trim="number" placeholder="1.0.0">
          <div class="hint">{{ deriveSlug ? '派生新版本须填写新版本号，不会沿用或覆写旧版本' : '留空默认 1.0.0' }}</div>
          <div v-if="fieldErrors.number" class="err">{{ fieldErrors.number }}</div>
        </div>
      </div>
        </div>
      </details>
      </BFormSection>

      <BFormSection v-if="spec.category !== 'MULTIMODAL'" id="spec-resources" no="六" title="任务资源" description="题目附带的文件，公开给作答者下载。" :state="spec.resourceIds.length ? 'done' : 'optional'">
      <div class="form-field">
        <label for="create-resource-file">题目资源</label>
        <BFileDrop id="create-resource-file" :disabled="uploading" label="拖入资源文件，或选择文件" hint="≤50 MiB；ZIP ≤256 项、展开 ≤50 MiB" @change="upload" />
        <div v-if="uploading" class="up-progress">
          <div class="up-bar"><div class="up-fill" :style="{ width: uploadPercent + '%' }"></div></div>
          <span class="hint">{{ uploadStage === 'processing' ? '服务器处理中…' : `已上传 ${uploadPercent}%` }}</span>
          <button type="button" class="btn sm" @click="uploadCancel?.()">取消</button>
        </div>
        <div v-if="spec.resourceIds.length > 0" style="border:1px solid var(--hairline-dark);padding:8px 12px;margin-top:8px">
          <div v-for="rid in spec.resourceIds" :key="rid" style="display:flex;gap:10px;align-items:center;padding:3px 0">
            <span class="prov" style="flex:1">{{ rid }}</span>
            <button type="button" class="btn" style="padding:2px 8px;font-size:var(--text-meta)" @click="detach(rid)">移出</button>
          </div>
        </div>
        <div v-if="myResources.length > 0" style="margin-top:8px">
          <div class="hint" style="margin-bottom:4px">已上传的资源（点击选用）：</div>
          <div style="border:1px dashed var(--hairline-dark);padding:8px 12px;max-height:180px;overflow:auto">
            <div v-for="a in myResources" :key="a.id" style="display:flex;gap:10px;align-items:center;padding:3px 0;font-size:var(--text-small)">
              <span style="flex:1">{{ a.filename }}</span>
              <span class="prov">{{ (a.sizeBytes ?? 0) }} B</span>
              <button type="button" class="btn" style="padding:2px 8px;font-size:var(--text-meta)" @click="attach(a.id)">选用</button>
            </div>
          </div>
        </div>
      </div>
      </BFormSection>

      <BActionBar label="保存与提交">
        <button class="btn seal" :class="{ busy }" type="submit" :disabled="busy || uploading">{{ busy ? '处理中…' : canReviewDirectly ? '创建并提交审核' : '保存并配置判题' }}</button>
        <button class="btn" type="button" :disabled="busy || uploading" @click="submit(false)">只保存草稿</button>
        <span class="hint">{{ canReviewDirectly ? '提交审核不会立即公开；审核进度可在“我的基准”查看。' : '自动判题需要先配置答案或测试用例。' }}</span>
      </BActionBar>
      </fieldset>
      </div>
    </form>

    <BDialog v-if="leaveConfirmOpen" danger title="离开未保存的编辑" @close="decideLeave(false)">
      当前基准内容尚未保存，离开将丢失这些修改。
      <template #foot>
        <button class="btn" @click="decideLeave(false)">继续编辑</button>
        <button class="btn seal" @click="decideLeave(true)">放弃并离开</button>
      </template>
    </BDialog>
  </BPage>
</template>

<style scoped>
.plain-fieldset { border: 0; padding: 0; margin: 0; min-width: 0; }
</style>
