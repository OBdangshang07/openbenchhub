<script setup lang="ts">
/**
 * 模型身份管理（/admin/model-identities）：统一档案的归名审核、别名、合并与回填。
 * - 所有写操作 note 必填，入审计日志；合并必须先预览再执行（revision 与预览一致才提交）。
 * - 回填只显示预览与手动执行按钮，绝不自动执行；每批 limit 1–100。
 * - 普通目录查询走匿名可读的 GET /model-identities，管理员可见全部状态。
 */
import { computed, nextTick, onMounted, onUnmounted, ref, watch } from 'vue';
import { onBeforeRouteLeave, useRoute, useRouter } from 'vue-router';
import { ApiError, type Page } from '@/lib/client';
import { createRequestGate, type RequestGate } from '@/lib/reqseq';
import { describeError } from '@/lib/errors';
import {
  adminAddModelAlias,
  adminCorrectSubmissionModel,
  adminCreateModelIdentity,
  adminLinkCatalogIdentity,
  adminMergeModelIdentity,
  adminModelAliases,
  adminModelBackfill,
  adminModelBackfillPreview,
  adminModelMergePreview,
  adminRevokeModelAlias,
  adminUndoMergeModelIdentity,
  adminUpdateModelIdentity,
  listModelIdentities,
  type ModelAlias,
  type ModelBackfillPreview,
  type ModelIdentityView,
  type ModelMergePreview,
} from '@/lib/api/adminModelIdentities';
import { shortId } from '@/lib/format';
import { useToastStore } from '@/stores/toast';
import { BDialog, BEmptyPlate, BErrorPlate, BIdCell, BLedgerTable, BLoadingPlate, BPage, BPageHeader, BPager, BStamp } from '@/components/bureau';
import AdminLayout from './AdminLayout.vue';

const toast = useToastStore();

/** 状态印章（模型身份归名审核状态）。 */
const STATUS_STAMP: Record<string, { variant: 'sealed' | 'pending' | 'draft' | 'ok'; text: string }> = {
  CONFIRMED: { variant: 'ok', text: '已确认' },
  PENDING: { variant: 'pending', text: '待确认' },
  MERGED: { variant: 'draft', text: '已合并' },
};
const stamp = (s?: string) => STATUS_STAMP[s ?? ''] ?? { variant: 'draft' as const, text: s ?? '未知' };

/** 名称解析状态中文（与服务端 Resolution.status 对应）。 */
const RESOLUTION_LABELS: Record<string, string> = {
  RESOLVED: '已匹配档案',
  UNKNOWN: '未收录',
  AMBIGUOUS: '多候选待确认',
  CONFLICT: '声明冲突',
};
const resolutionLabel = (s?: string) => RESOLUTION_LABELS[s ?? ''] ?? s ?? '—';

const gates: RequestGate[] = [];
function newGate(): RequestGate {
  const g = createRequestGate();
  gates.push(g);
  return g;
}
onUnmounted(() => gates.forEach((g) => g.invalidate()));

function requireNote(note: string): string | null {
  const value = note.trim();
  if (!value) {
    toast.error(new Error('备注必填，将入审计日志。'));
    return null;
  }
  return value;
}

/* ---- 身份列表 ---- */
const q = ref('');
const status = ref('');
const page = ref(0);
const data = ref<Page<ModelIdentityView> | null>(null);
const loading = ref(true);
const error = ref<ApiError | null>(null);
const listGate = newGate();

async function load(): Promise<void> {
  const seq = listGate.next();
  loading.value = true;
  error.value = null;
  try {
    const res = await listModelIdentities({
      q: q.value.trim() || undefined,
      status: (status.value || undefined) as 'PENDING' | 'CONFIRMED' | 'MERGED' | undefined,
      page: page.value,
      size: 20,
    });
    if (!listGate.isCurrent(seq)) return;
    data.value = {
      items: res?.items ?? [],
      page: res?.page ?? 0,
      size: res?.size ?? 20,
      totalElements: res?.totalElements ?? 0,
      totalPages: res?.totalPages ?? 0,
    };
  } catch (e) {
    if (!listGate.isCurrent(seq)) return;
    error.value = e instanceof ApiError ? e : new ApiError(0, 'NETWORK', '暂时无法连接服务，请稍后重试。');
    data.value = null;
  } finally {
    if (listGate.isCurrent(seq)) loading.value = false;
  }
}

function search(): void {
  page.value = 0;
  void load();
}
function goto(p: number): void {
  page.value = p;
  void load();
}

void load();

/* 工作台深链：?model=<id> 定位并高亮对应身份（不在本页时可翻页查找） */
const route = useRoute();
const router = useRouter();
const focusId = computed(() => (typeof route.query.model === 'string' ? route.query.model : ''));
function clearFocus(): void {
  void router.replace({ query: { ...route.query, model: undefined } });
}
watch([() => data.value?.items, focusId], async () => {
  if (!focusId.value) return;
  await nextTick();
  document.getElementById(`model-${focusId.value}`)?.scrollIntoView({ block: 'center' });
});

/* ---- 创建身份（管理员创建即 CONFIRMED） ---- */
const cDisplayName = ref('');
const cManufacturer = ref('');
const cRevision = ref('');
const cVariant = ref('');
const cDescription = ref('');
const cSourceUrl = ref('');
const cNote = ref('');
const cBusy = ref(false);
const cErr = ref('');

async function submitCreate(): Promise<void> {
  if (cBusy.value) return;
  cErr.value = '';
  if (!cDisplayName.value.trim()) { cErr.value = '标准显示名必填。'; return; }
  if (!cManufacturer.value.trim()) { cErr.value = '厂商必填。'; return; }
  const note = requireNote(cNote.value);
  if (!note) return;
  cBusy.value = true;
  try {
    const created = await adminCreateModelIdentity({
      displayName: cDisplayName.value.trim(),
      manufacturer: cManufacturer.value.trim(),
      revision: cRevision.value.trim(),
      variant: cVariant.value.trim(),
      description: cDescription.value,
      sourceUrl: cSourceUrl.value.trim() || undefined,
      note,
    });
    toast.ok(`模型「${created?.displayName ?? ''}」已创建并确认。`);
    cDisplayName.value = ''; cManufacturer.value = ''; cRevision.value = '';
    cVariant.value = ''; cDescription.value = ''; cSourceUrl.value = ''; cNote.value = '';
    await load();
  } catch (e) {
    toast.error(e, '创建失败');
  } finally {
    cBusy.value = false;
  }
}

/* ---- 编辑身份 ---- */
const editing = ref<ModelIdentityView | null>(null);const eDisplayName = ref('');
const eManufacturer = ref('');
const eRevision = ref('');
const eVariant = ref('');
const eDescription = ref('');
const eSourceUrl = ref('');
const eStatus = ref('');
const eNote = ref('');
const eBusy = ref(false);

function openEdit(m: ModelIdentityView): void {
  editing.value = m;
  eDisplayName.value = m.displayName ?? '';
  eManufacturer.value = m.manufacturer ?? '';
  eRevision.value = m.revision ?? '';
  eVariant.value = m.variant ?? '';
  eDescription.value = m.description ?? '';
  eSourceUrl.value = m.sourceUrl ?? '';
  eStatus.value = '';
  eNote.value = '';
}

function closeEdit(): void {
  if (eBusy.value) return;
  editing.value = null;
}

async function submitEdit(): Promise<void> {
  const m = editing.value;
  if (!m?.id || eBusy.value) return;
  const note = requireNote(eNote.value);
  if (!note) return;
  eBusy.value = true;
  try {
    await adminUpdateModelIdentity(m.id, {
      displayName: eDisplayName.value.trim(),
      manufacturer: eManufacturer.value.trim(),
      revision: eRevision.value.trim(),
      variant: eVariant.value.trim(),
      description: eDescription.value,
      sourceUrl: eSourceUrl.value.trim() || undefined,
      status: (eStatus.value || undefined) as 'PENDING' | 'CONFIRMED' | undefined,
      note,
    });
    toast.ok(`模型「${eDisplayName.value.trim()}」已更新。`);
    editing.value = null;
    await load();
  } catch (e) {
    toast.error(e, '更新失败');
  } finally {
    eBusy.value = false;
  }
}

/* ---- 别名 ---- */
const aliasTarget = ref<ModelIdentityView | null>(null);
const aliases = ref<ModelAlias[]>([]);
const aliasesLoading = ref(false);
const aliasesError = ref('');
const aliasGate = newGate();
const aAlias = ref('');
const aScope = ref('');
const aNote = ref('');
const aBusy = ref(false);
const revoking = ref<ModelAlias | null>(null);
const rNote = ref('');
const rBusy = ref(false);

function closeAliases(): void {
  if (aBusy.value || rBusy.value) return;
  aliasGate.invalidate();
  aliasTarget.value = null;
}

async function loadAliases(id: string): Promise<void> {
  const seq = aliasGate.next();
  aliasesLoading.value = true;
  aliasesError.value = '';
  try {
    const res = await adminModelAliases(id);
    if (!aliasGate.isCurrent(seq)) return;
    aliases.value = res ?? [];
  } catch (e) {
    if (!aliasGate.isCurrent(seq)) return;
    aliasesError.value = describeError(e, '别名读取失败');
  } finally {
    if (aliasGate.isCurrent(seq)) aliasesLoading.value = false;
  }
}

function openAliases(m: ModelIdentityView): void {
  aliasTarget.value = m;
  aliases.value = [];
  aAlias.value = ''; aScope.value = ''; aNote.value = '';
  revoking.value = null;
  if (m.id) void loadAliases(m.id);
}

async function submitAlias(): Promise<void> {
  const m = aliasTarget.value;
  if (!m?.id || aBusy.value || rBusy.value) return;
  if (!aAlias.value.trim()) { toast.error(new Error('请填写别名原文。')); return; }
  const note = requireNote(aNote.value);
  if (!note) return;
  aBusy.value = true;
  try {
    await adminAddModelAlias(m.id, { alias: aAlias.value.trim(), scope: aScope.value.trim(), note });
    toast.ok('别名已加入。规范化后与他人相同的别名允许并存，解析时会提示多候选。');
    aAlias.value = ''; aScope.value = ''; aNote.value = '';
    await loadAliases(m.id);
  } catch (e) {
    toast.error(e, '别名添加失败');
  } finally {
    aBusy.value = false;
  }
}

async function submitRevoke(): Promise<void> {
  const m = aliasTarget.value;
  const a = revoking.value;
  if (!m?.id || !a?.id || rBusy.value || aBusy.value) return;
  const note = requireNote(rNote.value);
  if (!note) return;
  rBusy.value = true;
  try {
    await adminRevokeModelAlias(m.id, a.id, note);
    toast.ok(`别名「${a.alias ?? ''}」已撤销。`);
    revoking.value = null;
    await loadAliases(m.id);
  } catch (e) {
    toast.error(e, '撤销失败');
  } finally {
    rBusy.value = false;
  }
}

/* ---- 合并：选目标 → 预览 → 确认（revision 与预览一致） ----
   竞态防护：预览有独立序号闸；源/目标变更或对话框关闭都会使在途预览失效；
   提交前再次核对预览的 sourceId/targetId 与当前选择一致。 */
const mergeSource = ref<ModelIdentityView | null>(null);
const mQ = ref('');
const mResults = ref<ModelIdentityView[]>([]);
const mSearching = ref(false);
const mSearchErr = ref('');
const mTarget = ref<ModelIdentityView | null>(null);
const mPreview = ref<ModelMergePreview | null>(null);
const mNote = ref('');
const mBusy = ref(false);
const mPreviewLoading = ref(false);
const mergeGate = newGate();
const mergePreviewGate = newGate();

function resetMergePreview(): void {
  mergePreviewGate.invalidate();
  mPreview.value = null;
  mPreviewLoading.value = false;
}

function openMerge(m: ModelIdentityView): void {
  mergeSource.value = m;
  mQ.value = ''; mResults.value = []; mSearchErr.value = '';
  mTarget.value = null; mPreview.value = null; mNote.value = '';
  resetMergePreview();
  mergeGate.invalidate();
  mSearching.value = false;
}

function closeMerge(): void {
  if (mBusy.value) return;
  resetMergePreview();
  mergeGate.invalidate();
  mergeSource.value = null;
}

async function searchMergeTarget(): Promise<void> {
  if (mBusy.value) return;
  const seq = mergeGate.next();
  mSearching.value = true;
  mSearchErr.value = '';
  try {
    const res = await listModelIdentities({ q: mQ.value.trim() || undefined, status: 'CONFIRMED', page: 0, size: 10 });
    if (!mergeGate.isCurrent(seq)) return;
    mResults.value = (res?.items ?? []).filter((m) => m.id && m.id !== mergeSource.value?.id);
  } catch (e) {
    if (!mergeGate.isCurrent(seq)) return;
    mSearchErr.value = describeError(e, '搜索失败');
  } finally {
    if (mergeGate.isCurrent(seq)) mSearching.value = false;
  }
}

function pickMergeTarget(m: ModelIdentityView): void {
  if (mBusy.value) return;
  resetMergePreview();
  mTarget.value = m;
}

async function previewMerge(): Promise<void> {
  const source = mergeSource.value;
  const target = mTarget.value;
  if (!source?.id || !target?.id || mBusy.value || mPreviewLoading.value) return;
  const seq = mergePreviewGate.next();
  mPreviewLoading.value = true;
  mPreview.value = null;
  try {
    const res = await adminModelMergePreview(source.id, target.id);
    // 在途期间源/目标被更换或对话框已关闭：响应一律丢弃
    if (!mergePreviewGate.isCurrent(seq)) return;
    if (mergeSource.value?.id !== source.id || mTarget.value?.id !== target.id) return;
    mPreview.value = res ?? null;
  } catch (e) {
    if (!mergePreviewGate.isCurrent(seq)) return;
    mPreview.value = null;
    toast.error(e, '预览失败');
  } finally {
    if (mergePreviewGate.isCurrent(seq)) mPreviewLoading.value = false;
  }
}

async function submitMerge(): Promise<void> {
  const source = mergeSource.value;
  const target = mTarget.value;
  const preview = mPreview.value;
  if (!source?.id || !target?.id || !preview || mBusy.value) return;
  if (preview.sourceId !== source.id || preview.targetId !== target.id) {
    mPreview.value = null;
    toast.error(new Error('预览与当前选择不一致，请重新预览后再合并。'));
    return;
  }
  const note = requireNote(mNote.value);
  if (!note) return;
  mBusy.value = true;
  try {
    await adminMergeModelIdentity(source.id, {
      targetId: target.id,
      revision: preview.revision ?? 0,
      note,
    });
    toast.ok(`「${source.displayName ?? ''}」已合并入「${target.displayName ?? ''}」；历史批次保留原口径。`);
    mergePreviewGate.invalidate();
    mergeSource.value = null;
    await load();
  } catch (e) {
    if (e instanceof ApiError && e.isConflict) {
      mPreview.value = null;
      toast.error(new ApiError(e.status, e.code, '映射关系已变化，请重新预览后再合并。', e.requestId));
    } else {
      toast.error(e, '合并失败');
    }
  } finally {
    mBusy.value = false;
  }
}

/* ---- 撤销合并 ---- */
const undoTarget = ref<ModelIdentityView | null>(null);
const uNote = ref('');
const uBusy = ref(false);

function openUndo(m: ModelIdentityView): void {
  undoTarget.value = m;
  uNote.value = '';
}

function closeUndo(): void {
  if (uBusy.value) return;
  undoTarget.value = null;
}

async function submitUndo(): Promise<void> {
  const m = undoTarget.value;
  if (!m?.id || uBusy.value) return;
  const note = requireNote(uNote.value);
  if (!note) return;
  uBusy.value = true;
  try {
    await adminUndoMergeModelIdentity(m.id, { note });
    toast.ok(`「${m.displayName ?? ''}」的合并已撤销。`);
    undoTarget.value = null;
    await load();
  } catch (e) {
    toast.error(e, '撤销失败——若目标模型又被合并，需先撤销后续的合并');
  } finally {
    uBusy.value = false;
  }
}

/* ---- 回填：预览 → 手动分批执行 ---- */
const bfPreview = ref<ModelBackfillPreview | null>(null);
const bfBusy = ref(false);
const bfLoading = ref(false);
const bfReadGate = newGate();
const bfErr = ref('');
const bfLimit = ref(20);
const bfNote = ref('');
const bfConfirmOpen = ref(false);

async function loadBackfill(): Promise<void> {
  if (bfBusy.value || bfLoading.value) return;
  const seq = bfReadGate.next();
  bfLoading.value = true;
  bfErr.value = '';
  try {
    const preview = await adminModelBackfillPreview();
    if (bfReadGate.isCurrent(seq)) bfPreview.value = preview ?? null;
  } catch (e) {
    if (bfReadGate.isCurrent(seq)) bfErr.value = describeError(e, '回填预览失败');
  } finally {
    if (bfReadGate.isCurrent(seq)) bfLoading.value = false;
  }
}

function openBackfillConfirm(): void {
  if (!Number.isInteger(bfLimit.value) || bfLimit.value < 1 || bfLimit.value > 100) {
    toast.error(new Error('每批数量须为 1–100 的整数。'));
    return;
  }
  if (!requireNote(bfNote.value)) return;
  bfConfirmOpen.value = true;
}

function closeBackfillConfirm(): void {
  if (bfBusy.value) return;
  bfConfirmOpen.value = false;
}

async function submitBackfill(): Promise<void> {
  if (bfBusy.value) return;
  bfReadGate.invalidate();
  bfLoading.value = false;
  bfConfirmOpen.value = false;
  bfBusy.value = true;
  try {
    bfPreview.value = (await adminModelBackfill({ limit: bfLimit.value, note: bfNote.value.trim() })) ?? null;
    toast.ok(`已执行一批回填（上限 ${bfLimit.value} 条）；剩余量见最新预览。`);
    await load();
  } catch (e) {
    toast.error(e, '回填执行失败');
  } finally {
    bfBusy.value = false;
  }
}

/* ---- 归属更正 / 受控目录关联（共用检索选择） ---- */
function createPick() {
  const pq = ref('');
  const pResults = ref<ModelIdentityView[]>([]);
  const pSelected = ref<ModelIdentityView | null>(null);
  const pBusy = ref(false);
  const pErr = ref('');
  const pGate = newGate();
  async function search(): Promise<void> {
    const seq = pGate.next();
    pBusy.value = true;
    pErr.value = '';
    try {
      const res = await listModelIdentities({ q: pq.value.trim() || undefined, page: 0, size: 10 });
      if (!pGate.isCurrent(seq)) return;
      pResults.value = (res?.items ?? []).filter((m) => !!m.id);
    } catch (e) {
      if (!pGate.isCurrent(seq)) return;
      pErr.value = describeError(e, '搜索失败');
    } finally {
      if (pGate.isCurrent(seq)) pBusy.value = false;
    }
  }
  function pick(m: ModelIdentityView): void {
    pSelected.value = m;
  }
  return { pq, pResults, pSelected, pBusy, pErr, search, pick };
}

const correct = createPick();
const correctSubmissionId = ref('');
const correctNote = ref('');
const correctBusy = ref(false);

async function submitCorrect(): Promise<void> {
  if (correctBusy.value) return;
  if (!correctSubmissionId.value.trim()) { toast.error(new Error('请填写作品 ID。')); return; }
  if (!correct.pSelected.value?.id) { toast.error(new Error('请检索并选择目标模型身份。')); return; }
  const note = requireNote(correctNote.value);
  if (!note) return;
  correctBusy.value = true;
  try {
    const res = await adminCorrectSubmissionModel(correctSubmissionId.value.trim(), {
      modelIdentityId: correct.pSelected.value.id,
      note,
    });
    toast.ok(`作品归属已更正为「${res?.displayName ?? ''}」，相关批次将按更正口径重新发布。`);
    correctSubmissionId.value = '';
    correctNote.value = '';
    correct.pSelected.value = null;
  } catch (e) {
    toast.error(e, '归属更正失败');
  } finally {
    correctBusy.value = false;
  }
}

const link = createPick();
const linkCatalogId = ref('');
const linkNote = ref('');
const linkBusy = ref(false);

async function submitLink(): Promise<void> {
  if (linkBusy.value) return;
  if (!linkCatalogId.value.trim()) { toast.error(new Error('请填写受控目录条目 ID。')); return; }
  if (!link.pSelected.value?.id) { toast.error(new Error('请检索并选择目标模型身份。')); return; }
  const note = requireNote(linkNote.value);
  if (!note) return;
  linkBusy.value = true;
  try {
    const res = await adminLinkCatalogIdentity(linkCatalogId.value.trim(), {
      modelIdentityId: link.pSelected.value.id,
      note,
    });
    toast.ok(`受控条目已关联到「${res?.displayName ?? ''}」。`);
    linkCatalogId.value = '';
    linkNote.value = '';
    link.pSelected.value = null;
  } catch (e) {
    toast.error(e, '关联失败——受控目录要求已确认（CONFIRMED）的身份');
  } finally {
    linkBusy.value = false;
  }
}
/* ---- 写操作进行中禁止离开页面（读取不加锁） ---- */
const anyWriteBusy = computed(
  () => cBusy.value || eBusy.value || aBusy.value || rBusy.value || mBusy.value
    || uBusy.value || bfBusy.value || correctBusy.value || linkBusy.value,
);
onBeforeRouteLeave(() => {
  if (!anyWriteBusy.value) return true;
  toast.push('error', '有写操作正在提交，请等待完成后再离开。');
  return false;
});

/** 浏览器关闭/刷新硬离开：写操作在途时触发原生离开确认。 */
function guardUnload(e: BeforeUnloadEvent): void {
  if (anyWriteBusy.value) e.preventDefault();
}
onMounted(() => window.addEventListener('beforeunload', guardUnload));
onUnmounted(() => window.removeEventListener('beforeunload', guardUnload));
</script>

<template>
  <BPage>
    <AdminLayout>
      <BPageHeader compact eyebrow="管理后台 · 模型身份" title="模型身份 · 归名与合并" />

      <div class="notice">
        统一模型档案只做编目，不构成对上传者声明的核验。待确认条目由管理员审核为「已确认」后参与正式归名；
        合并前必须先预览影响范围，历史榜单批次保留原口径。所有操作与备注写入审计日志。
      </div>

      <!-- 创建身份（默认收起，身份目录与待确认审核优先展示） -->
      <details class="fold">
        <summary>登记新模型身份</summary>
        <div class="fold-body">
      <div class="form-block" style="max-width:520px">
        <fieldset :disabled="cBusy" class="plain-fields">
        <h2>登记模型身份</h2>
        <div class="form-field">
          <label for="mi-c-name">标准显示名</label>
          <input id="mi-c-name" v-model="cDisplayName" placeholder="如 DeepSeek V4.1 Flash" style="width:100%">
        </div>
        <div class="form-field">
          <label for="mi-c-mfr">厂商</label>
          <input id="mi-c-mfr" v-model="cManufacturer" placeholder="如 DeepSeek" style="width:100%">
        </div>
        <div class="form-field">
          <label for="mi-c-rev">型号 / 固定版本</label>
          <input id="mi-c-rev" v-model="cRevision" placeholder="如 V4.1（可空）" style="width:100%">
        </div>
        <div class="form-field">
          <label for="mi-c-var">变体</label>
          <input id="mi-c-var" v-model="cVariant" placeholder="如 Flash / Pro（可空）" style="width:100%">
        </div>
        <div class="form-field">
          <label for="mi-c-desc">介绍（可选）</label>
          <textarea id="mi-c-desc" v-model="cDescription" rows="2" placeholder="公开介绍，可留空" style="width:100%"></textarea>
        </div>
        <div class="form-field">
          <label for="mi-c-url">来源链接（可选，http/https）</label>
          <input id="mi-c-url" v-model="cSourceUrl" placeholder="https://…" style="width:100%">
        </div>
        <div class="form-field">
          <label for="mi-c-note">备注（必填）</label>
          <textarea id="mi-c-note" v-model="cNote" rows="2" placeholder="登记依据，入审计日志" style="width:100%"></textarea>
        </div>
        <div v-if="cErr" class="form-field"><span class="err">{{ cErr }}</span></div>
        <button class="btn seal" :disabled="cBusy" @click="submitCreate">{{ cBusy ? '提交中…' : '登记（直接确认）' }}</button>
        </fieldset>
      </div>
        </div>
      </details>

      <!-- 身份列表 -->
      <div class="catalogue-rule"><span class="label">Registry · 身份目录</span><div class="line"></div></div>

      <div class="filters">
        <label for="mi-q">检索
          <input id="mi-q" v-model="q" type="search" placeholder="名称 / 厂商 / 别名" @keydown.enter.prevent="search">
        </label>
        <label for="mi-status">状态
          <select id="mi-status" v-model="status" @change="search">
            <option value="">全部（不含已合并）</option>
            <option value="PENDING">待确认</option>
            <option value="CONFIRMED">已确认</option>
            <option value="MERGED">已合并</option>
          </select>
        </label>
        <button class="btn" :disabled="loading" @click="search">查询</button>
      </div>

      <BLoadingPlate v-if="loading" />

      <p v-if="focusId" class="notice">正在定位工作台指定身份；不在本页时可翻页或检索查找。<button class="linklike" @click="clearFocus">清除定位</button></p>

      <BErrorPlate v-else-if="error" :error="error" @retry="load" />

      <BEmptyPlate v-else-if="!data || data.items.length === 0" title="暂无匹配的身份记录">
        社区提交未收录的模型时会自动生成待确认条目，也可在上方直接登记。
      </BEmptyPlate>

      <template v-else>
        <BLedgerTable>
          <template #head>
            <tr><th>模型身份</th><th>厂商 / 版本</th><th>状态</th><th>操作</th></tr>
          </template>
          <tr v-for="m in data.items" :key="m.id" :id="`model-${m.id}`" :class="{ 'focus-row': m.id === focusId }">
            <td>
              <b style="overflow-wrap:anywhere">{{ m.displayName }}</b><br>
              <BIdCell v-if="m.id" :id="m.id" />
              <div v-if="m.status === 'MERGED' && m.canonicalId" class="prov">已并入 <span class="mono">{{ shortId(m.canonicalId) }}</span></div>
            </td>
            <td class="mono" style="font-size:var(--text-meta)">
              {{ m.manufacturer || '—' }}<br>
              <span style="color:var(--ink-3)">{{ [m.revision, m.variant].filter(Boolean).join(' · ') || '—' }}</span>
            </td>
            <td><BStamp :variant="stamp(m.status).variant">{{ stamp(m.status).text }}</BStamp></td>
            <td style="white-space:nowrap">
              <template v-if="m.status !== 'MERGED'">
                <button class="btn sm" @click="openEdit(m)">编辑</button>
                <button v-if="m.status === 'CONFIRMED'" class="btn sm" @click="openAliases(m)">别名</button>
                <button class="btn sm seal" @click="openMerge(m)">合并…</button>
              </template>
              <button v-else class="btn sm" @click="openUndo(m)">撤销合并…</button>
            </td>
          </tr>
        </BLedgerTable>

        <template v-if="data.totalPages > 1">
          <BPager :page="data.page" :has-more="data.page + 1 < data.totalPages" :loading="loading" @update:page="goto" />
          <p class="prov" style="text-align:center;margin-top:6px">共 {{ data.totalElements }} 条身份</p>
        </template>
      </template>

      <!-- 回填（默认收起；预览 → 逐批手动执行） -->
      <details class="fold">
        <summary>历史作品回填 · Backfill</summary>
        <div class="fold-body">
      <p class="prov" style="margin-bottom:12px">
        为历史作品与受控目录补建身份映射。先预览再逐批手动执行；不改动作品原文与封存内容。
      </p>
      <button class="btn" :disabled="bfBusy || bfLoading" @click="loadBackfill">{{ bfPreview ? '刷新预览' : '预览待回填' }}</button>
      <p v-if="bfErr" class="err" role="alert">{{ bfErr }}</p>
      <template v-if="bfPreview">
        <div class="aside-block" style="margin-top:14px">
          <div class="kv"><span class="k">待回填作品</span><span class="v">{{ bfPreview.remainingSubmissions ?? 0 }}</span></div>
          <div class="kv"><span class="k">待关联受控条目</span><span class="v">{{ bfPreview.remainingCatalog ?? 0 }}</span></div>
        </div>
        <BLedgerTable v-if="bfPreview.items?.length" style="margin-top:14px">
          <template #head>
            <tr><th>作品</th><th>声明模型</th><th>供应商</th><th>解析预览</th></tr>
          </template>
          <tr v-for="item in bfPreview.items" :key="item.submissionId">
            <td><BIdCell v-if="item.submissionId" :id="item.submissionId" /></td>
            <td style="overflow-wrap:anywhere">{{ item.declaredModel }}</td>
            <td class="mono" style="font-size:var(--text-meta)">{{ item.provider }}</td>
            <td>
              {{ resolutionLabel(item.resolution?.status) }}
              <div v-if="item.resolution?.model" class="prov">→ {{ item.resolution.model.displayName }}</div>
              <div v-else-if="(item.resolution?.candidates?.length ?? 0) > 0" class="prov">
                候选：{{ item.resolution?.candidates?.map((c) => c.displayName).join(' / ') }}
              </div>
            </td>
          </tr>
        </BLedgerTable>
        <div v-if="(bfPreview.remainingSubmissions ?? 0) + (bfPreview.remainingCatalog ?? 0) > 0" class="form-block" style="max-width:520px;margin-top:16px">
          <div class="form-field">
            <label for="mi-bf-limit">本批数量（1–100）</label>
            <input id="mi-bf-limit" v-model.number="bfLimit" type="number" min="1" max="100" style="width:100%">
          </div>
          <div class="form-field">
            <label for="mi-bf-note">备注（必填）</label>
            <textarea id="mi-bf-note" v-model="bfNote" rows="2" placeholder="本批回填的范围与依据" style="width:100%"></textarea>
          </div>
          <button class="btn seal" :disabled="bfBusy" @click="openBackfillConfirm">执行一批回填</button>
        </div>
        <p v-else class="notice olive" style="margin-top:14px">没有待回填的记录。</p>
      </template>
        </div>
      </details>

      <!-- 作品归属更正（默认收起） -->
      <details class="fold">
        <summary>作品归属更正 · Correction</summary>
        <div class="fold-body">
      <div class="form-block" style="max-width:520px">
        <fieldset :disabled="correctBusy" class="plain-fields">
        <div class="form-field">
          <label for="mi-cr-sub">作品 ID</label>
          <input id="mi-cr-sub" v-model.trim="correctSubmissionId" placeholder="submission UUID" style="width:100%">
        </div>
        <div class="form-field">
          <label for="mi-cr-q">目标模型身份</label>
          <div style="display:flex;gap:10px;align-items:center;flex-wrap:wrap">
            <input id="mi-cr-q" v-model="correct.pq.value" type="search" placeholder="检索身份目录" style="flex:1;min-width:180px" @keydown.enter.prevent="correct.search">
            <button class="btn" :disabled="correct.pBusy.value" @click="correct.search">{{ correct.pBusy.value ? '检索中…' : '检索' }}</button>
          </div>
          <p v-if="correct.pErr.value" class="err" role="alert">{{ correct.pErr.value }}</p>
          <ul v-if="correct.pResults.value.length" class="pick-list">
            <li v-for="m in correct.pResults.value" :key="m.id">
              <button type="button" class="linklike" @click="correct.pick(m)">
                {{ m.displayName }} <span class="prov">{{ m.manufacturer }} · {{ stamp(m.status).text }}</span>
              </button>
            </li>
          </ul>
          <div v-if="correct.pSelected.value" class="notice olive" style="margin-top:8px">
            已选：{{ correct.pSelected.value.displayName }}（{{ shortId(correct.pSelected.value.id) }}）
            <button class="btn sm" @click="correct.pSelected.value = null">重选</button>
          </div>
        </div>
        <div class="form-field">
          <label for="mi-cr-note">备注（必填）</label>
          <textarea id="mi-cr-note" v-model="correctNote" rows="2" placeholder="更正依据，入审计日志" style="width:100%"></textarea>
        </div>
        <button class="btn seal" :disabled="correctBusy" @click="submitCorrect">{{ correctBusy ? '提交中…' : '更正归属' }}</button>
        </fieldset>
      </div>
        </div>
      </details>

      <!-- 受控目录关联（默认收起） -->
      <details class="fold">
        <summary>受控目录关联 · Catalog Link</summary>
        <div class="fold-body">
      <div class="form-block" style="max-width:520px">
        <fieldset :disabled="linkBusy" class="plain-fields">
        <div class="form-field">
          <label for="mi-lk-cat">受控目录条目 ID</label>
          <input id="mi-lk-cat" v-model.trim="linkCatalogId" placeholder="model_catalog UUID（见「模型管理」）" style="width:100%">
          <div class="hint">受控条目要求关联已确认（CONFIRMED）的身份。</div>
        </div>
        <div class="form-field">
          <label for="mi-lk-q">目标模型身份</label>
          <div style="display:flex;gap:10px;align-items:center;flex-wrap:wrap">
            <input id="mi-lk-q" v-model="link.pq.value" type="search" placeholder="检索身份目录" style="flex:1;min-width:180px" @keydown.enter.prevent="link.search">
            <button class="btn" :disabled="link.pBusy.value" @click="link.search">{{ link.pBusy.value ? '检索中…' : '检索' }}</button>
          </div>
          <p v-if="link.pErr.value" class="err" role="alert">{{ link.pErr.value }}</p>
          <ul v-if="link.pResults.value.length" class="pick-list">
            <li v-for="m in link.pResults.value" :key="m.id">
              <button type="button" class="linklike" @click="link.pick(m)">
                {{ m.displayName }} <span class="prov">{{ m.manufacturer }} · {{ stamp(m.status).text }}</span>
              </button>
            </li>
          </ul>
          <div v-if="link.pSelected.value" class="notice olive" style="margin-top:8px">
            已选：{{ link.pSelected.value.displayName }}（{{ shortId(link.pSelected.value.id) }}）
            <button class="btn sm" @click="link.pSelected.value = null">重选</button>
          </div>
        </div>
        <div class="form-field">
          <label for="mi-lk-note">备注（必填）</label>
          <textarea id="mi-lk-note" v-model="linkNote" rows="2" placeholder="关联依据，入审计日志" style="width:100%"></textarea>
        </div>
        <button class="btn seal" :disabled="linkBusy" @click="submitLink">{{ linkBusy ? '提交中…' : '关联身份' }}</button>
        </fieldset>
      </div>
        </div>
      </details>

      <!-- 编辑对话框 -->
      <BDialog v-if="editing" :title="`编辑身份 · ${editing.displayName ?? ''}`" @close="closeEdit">
        <fieldset :disabled="eBusy" class="plain-fields">
        <div class="form-field">
          <label for="mi-e-name">标准显示名</label>
          <input id="mi-e-name" v-model="eDisplayName" style="width:100%">
        </div>
        <div class="form-field">
          <label for="mi-e-mfr">厂商</label>
          <input id="mi-e-mfr" v-model="eManufacturer" style="width:100%">
        </div>
        <div class="form-field">
          <label for="mi-e-rev">型号 / 固定版本</label>
          <input id="mi-e-rev" v-model="eRevision" style="width:100%">
        </div>
        <div class="form-field">
          <label for="mi-e-var">变体</label>
          <input id="mi-e-var" v-model="eVariant" style="width:100%">
        </div>
        <div class="form-field">
          <label for="mi-e-desc">介绍</label>
          <textarea id="mi-e-desc" v-model="eDescription" rows="3" style="width:100%"></textarea>
        </div>
        <div class="form-field">
          <label for="mi-e-url">来源链接（可选）</label>
          <input id="mi-e-url" v-model="eSourceUrl" style="width:100%">
        </div>
        <div class="form-field">
          <label for="mi-e-status">归名状态</label>
          <select id="mi-e-status" v-model="eStatus" style="width:100%">
            <option value="">保持不变（{{ stamp(editing.status).text }}）</option>
            <option value="PENDING">待确认</option>
            <option value="CONFIRMED">已确认</option>
          </select>
        </div>
        <div class="form-field">
          <label for="mi-e-note">备注（必填）</label>
          <textarea id="mi-e-note" v-model="eNote" rows="2" placeholder="修改缘由，入审计日志" style="width:100%"></textarea>
        </div>
        </fieldset>
        <template #foot>
          <button class="btn" :disabled="eBusy" @click="closeEdit">取消</button>
          <button class="btn seal" :disabled="eBusy" @click="submitEdit">{{ eBusy ? '提交中…' : '保存' }}</button>
        </template>
      </BDialog>

      <!-- 别名对话框 -->
      <BDialog v-if="aliasTarget" :title="`别名管理 · ${aliasTarget.displayName ?? ''}`" @close="closeAliases">
        <p class="prov">scope 为可选的供应商命名空间，留空代表全球；允许别名歧义，解析时会提示多候选而不擅自决定。</p>
        <BLoadingPlate v-if="aliasesLoading" />
        <p v-else-if="aliasesError" class="err" role="alert">{{ aliasesError }}</p>
        <BEmptyPlate v-else-if="aliases.length === 0" title="暂无别名" />
        <BLedgerTable v-else>
          <template #head>
            <tr><th>别名</th><th>命名空间</th><th>状态</th><th></th></tr>
          </template>
          <tr v-for="a in aliases" :key="a.id">
            <td style="overflow-wrap:anywhere">{{ a.alias }}</td>
            <td class="mono" style="font-size:var(--text-meta)">{{ a.scope || '全球' }}</td>
            <td><BStamp :variant="a.status === 'APPROVED' ? 'ok' : 'draft'">{{ a.status === 'APPROVED' ? '生效' : (a.status ?? '—') }}</BStamp></td>
            <td><button class="btn sm" :disabled="aBusy || rBusy" @click="revoking = a; rNote = ''">撤销…</button></td>
          </tr>
        </BLedgerTable>

        <div v-if="revoking" class="notice seal" style="margin-top:14px">
          撤销别名「{{ revoking.alias }}」：
          <fieldset :disabled="aBusy || rBusy" class="plain-fields">
          <div class="form-field" style="margin-top:8px">
            <label for="mi-r-note">备注（必填）</label>
            <textarea id="mi-r-note" v-model="rNote" rows="2" style="width:100%"></textarea>
          </div>
          <div style="display:flex;gap:10px">
            <button class="btn" :disabled="rBusy" @click="revoking = null">取消</button>
            <button class="btn seal" :disabled="aBusy || rBusy" @click="submitRevoke">{{ rBusy ? '提交中…' : '确认撤销' }}</button>
          </div>
          </fieldset>
        </div>

        <div class="catalogue-rule" style="margin-top:18px"><span class="label">新增别名</span><div class="line"></div></div>
        <fieldset :disabled="aBusy || rBusy" class="plain-fields">
        <div class="form-field">
          <label for="mi-a-alias">别名原文</label>
          <input id="mi-a-alias" v-model="aAlias" placeholder="如 Deepseek-V4.1-Flash" style="width:100%">
        </div>
        <div class="form-field">
          <label for="mi-a-scope">命名空间（可选）</label>
          <input id="mi-a-scope" v-model="aScope" placeholder="供应商命名空间；留空为全球" style="width:100%">
        </div>
        <div class="form-field">
          <label for="mi-a-note">备注（必填）</label>
          <textarea id="mi-a-note" v-model="aNote" rows="2" placeholder="别名来源依据，入审计日志" style="width:100%"></textarea>
        </div>
        </fieldset>
        <template #foot>
          <button class="btn" :disabled="aBusy || rBusy" @click="closeAliases">关闭</button>
          <button class="btn seal" :disabled="aBusy || rBusy" @click="submitAlias">{{ aBusy ? '提交中…' : '添加别名' }}</button>
        </template>
      </BDialog>

      <!-- 合并对话框 -->
      <BDialog v-if="mergeSource" danger :title="`合并身份 · ${mergeSource.displayName ?? ''}`" @close="closeMerge">
        <div class="notice seal">
          合并后此身份标记为「已合并」，旧详情链接自动跳转到保留身份；相关榜单历史批次保留原口径，更正随新批次生效。
        </div>
        <div class="form-field">
          <label for="mi-m-q">保留目标（仅已确认身份）</label>
          <div style="display:flex;gap:10px;align-items:center;flex-wrap:wrap">
            <input id="mi-m-q" v-model="mQ" type="search" placeholder="检索目标身份" style="flex:1;min-width:180px" :disabled="mBusy" @keydown.enter.prevent="searchMergeTarget">
            <button class="btn" :disabled="mSearching || mBusy" @click="searchMergeTarget">{{ mSearching ? '检索中…' : '检索' }}</button>
          </div>
          <p v-if="mSearchErr" class="err" role="alert">{{ mSearchErr }}</p>
          <ul v-if="mResults.length" class="pick-list">
            <li v-for="m in mResults" :key="m.id">
              <button type="button" class="linklike" :disabled="mBusy" @click="pickMergeTarget(m)">
                {{ m.displayName }} <span class="prov">{{ m.manufacturer }} · {{ shortId(m.id) }}</span>
              </button>
            </li>
          </ul>
          <div v-if="mTarget" class="notice olive" style="margin-top:8px">
            保留目标：{{ mTarget.displayName }}（{{ shortId(mTarget.id) }}）
            <button class="btn sm" :disabled="mBusy" @click="mTarget = null; resetMergePreview()">重选</button>
          </div>
        </div>

        <div v-if="mTarget" style="margin-top:8px">
          <button class="btn" :disabled="mBusy || mPreviewLoading" @click="previewMerge">{{ mPreviewLoading ? '预览中…' : '预览影响' }}</button>
          <div v-if="mPreview" class="aside-block" style="margin-top:12px">
            <div class="kv"><span class="k">受影响作品</span><span class="v">{{ mPreview.submissions ?? 0 }}</span></div>
            <div class="kv"><span class="k">受影响受控条目</span><span class="v">{{ mPreview.catalogEntries ?? 0 }}</span></div>
            <div class="kv"><span class="k">受影响榜单批次</span><span class="v">{{ mPreview.snapshots ?? 0 }}</span></div>
            <div class="kv"><span class="k">注册表修订</span><span class="v mono">{{ mPreview.revision ?? '—' }}</span></div>
          </div>
        </div>

        <div v-if="mPreview" class="form-field" style="margin-top:12px">
          <label for="mi-m-note">备注（必填）</label>
          <fieldset :disabled="mBusy" class="plain-fields">
            <textarea id="mi-m-note" v-model="mNote" rows="2" placeholder="合并依据，入审计日志" style="width:100%"></textarea>
          </fieldset>
        </div>
        <template #foot>
          <button class="btn" :disabled="mBusy" @click="closeMerge">取消</button>
          <button class="btn seal" :disabled="mBusy || !mPreview" @click="submitMerge">{{ mBusy ? '提交中…' : '确认合并' }}</button>
        </template>
      </BDialog>

      <!-- 撤销合并对话框 -->
      <BDialog v-if="undoTarget" danger :title="`撤销合并 · ${undoTarget.displayName ?? ''}`" @close="closeUndo">
        <div class="notice seal">
          撤销后此身份恢复合并前状态；若保留目标之后又被合并到其他身份，服务端会拒绝此操作，需先撤销后续的合并。
        </div>
        <fieldset :disabled="uBusy" class="plain-fields">
        <div class="form-field">
          <label for="mi-u-note">备注（必填）</label>
          <textarea id="mi-u-note" v-model="uNote" rows="2" placeholder="撤销缘由，入审计日志" style="width:100%"></textarea>
        </div>
        </fieldset>
        <template #foot>
          <button class="btn" :disabled="uBusy" @click="closeUndo">取消</button>
          <button class="btn seal" :disabled="uBusy" @click="submitUndo">{{ uBusy ? '提交中…' : '确认撤销' }}</button>
        </template>
      </BDialog>

      <!-- 回填确认对话框 -->
      <BDialog v-if="bfConfirmOpen" danger title="执行一批回填" @close="closeBackfillConfirm">
        <div class="notice">
          本批最多处理 {{ bfLimit }} 条记录：为历史作品建立身份映射（未收录名称生成待确认条目），
          并为未关联的受控条目登记身份。不改动作品原文与封存内容。备注：{{ bfNote.trim() }}
        </div>
        <template #foot>
          <button class="btn" :disabled="bfBusy" @click="closeBackfillConfirm">取消</button>
          <button class="btn seal" :disabled="bfBusy" @click="submitBackfill">{{ bfBusy ? '执行中…' : '确认执行' }}</button>
        </template>
      </BDialog>
    </AdminLayout>
  </BPage>
</template>

<style scoped>
.filters { display: flex; gap: 12px 20px; flex-wrap: wrap; margin-bottom: 20px; align-items: end; }
.filters label { display: grid; gap: 6px; font-family: var(--mono); font-size: var(--text-meta); letter-spacing: .08em; color: var(--ink-3); text-transform: uppercase; }
.filters input, .filters select { font: inherit; font-size: var(--text-small); color: var(--ink); background: var(--paper); border: 1px solid var(--hairline-dark); padding: 8px 10px; min-width: 180px; }
.pick-list { list-style: none; padding: 0; margin: 10px 0 0; border-top: 1px solid var(--hairline); }
.pick-list li { padding: 8px 0; border-bottom: 1px solid var(--hairline); }
.pick-list .linklike { text-align: left; overflow-wrap: anywhere; }
.plain-fields { border: none; padding: 0; margin: 0; min-width: 0; }
.fold { border: 1px solid var(--hairline-dark); background: var(--card); margin: 0 0 24px; box-shadow: 3px 3px 0 rgba(34,29,19,.08); }
.fold > summary {
  cursor: pointer; padding: 12px 16px; user-select: none;
  font-family: var(--mono); font-size: var(--text-meta); letter-spacing: .12em; text-transform: uppercase; color: var(--ink-2);
}
.fold > summary:hover { color: var(--seal); }
.fold[open] > summary { border-bottom: 1px solid var(--hairline); }
.fold-body { padding: 16px 16px 18px; }
.fold-body .form-block { border: none; padding: 0; box-shadow: none; background: transparent; }
td .btn.sm + .btn.sm { margin-left: 6px; }
.focus-row { outline: 2px solid var(--seal); outline-offset: -2px; }
</style>
