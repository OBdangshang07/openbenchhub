<script setup lang="ts">
/**
 * 我的作品（/me/submissions）。GET /me/submissions 返回分页对象。
 * DRAFT 可「发布」（幂等，确认后不可改）与「继续编辑」；SEALED 跳详情；HIDDEN 标注已下架。
 */
import { computed, onUnmounted, ref, watch } from 'vue';
import { useRoute, useRouter } from 'vue-router';
import { ApiError, type Page } from '@/lib/client';
import { createRequestGate } from '@/lib/reqseq';
import { mySubmissions } from '@/lib/api/me';
import { deleteSubmission, hideSubmission, restoreSubmission, sealSubmission } from '@/lib/api/submissions';
import type { SubmissionView } from '@/lib/types';
import { PROVENANCE_LABELS, statusStamp } from '@/lib/labels';
import { formatDateTime } from '@/lib/format';
import { useToastStore } from '@/stores/toast';
import { stampSeal } from '@/lib/seal';
import SubmissionMetadataEditor from '@/components/SubmissionMetadataEditor.vue';
import { reasoningLabel } from '@/lib/model-metadata';
import { BDialog, BEmptyPlate, BErrorPlate, BIdCell, BLoadingPlate, BPage, BPageHeader, BPager, BStamp } from '@/components/bureau';

const route = useRoute();
const router = useRouter();
const toast = useToastStore();

const PAGE_SIZE = 20;
const page = computed(() => Number(route.query.page ?? 0) || 0);
const pendingOnly = computed(() => route.query.metadata === 'pending');
const selected = ref(new Set<string>());
const metadataTargets = ref<SubmissionView[]>([]);
const metadataBusy = ref(false);
const selectedWorks = computed(() => (data.value?.items ?? []).filter(s => s.id && selected.value.has(s.id)));
function selectWork(id: string, checked: boolean): void { const next = new Set(selected.value); if (checked) next.add(id); else next.delete(id); selected.value = next; }
function selectPage(): void { selected.value = new Set((data.value?.items ?? []).filter(s => s.id && s.modelMetadata?.canEdit).map(s => s.id!)); }
function filterMetadata(event: Event): void { void router.push({ name: 'me-submissions', query: (event.target as HTMLSelectElement).value === 'pending' ? { metadata: 'pending' } : {} }); }
async function metadataSaved(): Promise<void> { metadataBusy.value = false; metadataTargets.value = []; await load(); }

function setPage(p: number): void {
  void router.push({ name: 'me-submissions', query: { ...(pendingOnly.value ? { metadata: 'pending' } : {}), ...(p > 0 ? { page: p } : {}) } });
}

const data = ref<Page<SubmissionView> | null>(null);
const loading = ref(true);
const error = ref<ApiError | null>(null);
const busyId = ref<string | null>(null);
const gate = createRequestGate();
onUnmounted(() => gate.invalidate());

async function load(): Promise<void> {
  const seq = gate.next();
  selected.value = new Set();
  loading.value = true;
  error.value = null;
  try {
    const res = await mySubmissions({ page: page.value, size: PAGE_SIZE, pendingMetadata: pendingOnly.value });
    if (!gate.isCurrent(seq)) return;
    data.value = {
      items: res?.items ?? [],
      page: res?.page ?? 0,
      size: res?.size ?? PAGE_SIZE,
      totalElements: res?.totalElements ?? 0,
      totalPages: res?.totalPages ?? 0,
    };
    if (!data.value.items.length && page.value > 0) setPage(page.value - 1);
  } catch (e) {
    if (!gate.isCurrent(seq)) return;
    error.value = e instanceof ApiError ? e : new ApiError(0, 'NETWORK', '暂时无法连接服务，请稍后重试。');
    data.value = null;
  } finally {
    if (gate.isCurrent(seq)) loading.value = false;
  }
}

watch(() => [route.query.page, route.query.metadata], () => void load(), { immediate: true });

function stamp(s: SubmissionView) {
  if (s.status === 'HIDDEN') return { variant: 'draft' as const, text: '已下架' };
  return statusStamp(s.status);
}

/** 发布幂等；发布后公开且不可再改。 */
const publishTarget = ref<SubmissionView | null>(null);

function askSeal(s: SubmissionView): void {
  if (!s.id || busyId.value) return;
  publishTarget.value = s;
}

async function seal(): Promise<void> {
  const s = publishTarget.value;
  if (!s?.id || busyId.value) return;
  busyId.value = s.id;
  try {
    await sealSubmission(s.id);
    toast.ok('作品已发布，所有人都可以查看。');
    publishTarget.value = null;
    stampSeal({ text: '已发布', sub: 'PUBLISHED', anchor: document.querySelector(`[data-submission="${s.id}"]`) });
    await load();
  } catch (e) {
    toast.error(e, '发布失败');
  } finally {
    busyId.value = null;
  }
}

const manageTarget = ref<{ submission: SubmissionView; action: 'hide' | 'restore' | 'delete' } | null>(null);
const manageTitle = computed(() => manageTarget.value?.action === 'delete' ? '删除这份作品？' : manageTarget.value?.action === 'hide' ? '隐藏这份作品？' : '恢复作品展示？');
function askManage(submission: SubmissionView, action: 'hide' | 'restore' | 'delete'): void {
  if (!busyId.value) manageTarget.value = { submission, action };
}
async function manage(): Promise<void> {
  const target = manageTarget.value;
  if (!target?.submission.id || busyId.value) return;
  busyId.value = target.submission.id;
  try {
    if (target.action === 'delete') { await deleteSubmission(target.submission.id); toast.ok('作品已删除。'); }
    else if (target.action === 'hide') { await hideSubmission(target.submission.id); toast.ok('作品已隐藏，可在我的作品中恢复。'); }
    else { const result = await restoreSubmission(target.submission.id); toast.ok(result?.status === 'HIDDEN' ? '已取消自主隐藏；此作品仍由管理方下架。' : '作品已恢复公开展示。'); }
    manageTarget.value = null;
    await load();
  } catch (e) { toast.error(e, '作品管理失败'); }
  finally { busyId.value = null; }
}
</script>

<template>
  <BPage>
    <BPageHeader compact eyebrow="个人中心 · 我的内容" title="我的作品" lede="管理答案与作品，填写或更正模型信息，检查草稿并发布。">
      <template #actions><RouterLink to="/explore" class="btn">选择基准提交</RouterLink></template>
    </BPageHeader>

    <div class="metadata-list-tools">
      <label>信息状态<select :value="pendingOnly ? 'pending' : 'all'" aria-label="信息状态" @change="filterMetadata"><option value="all">全部作品</option><option value="pending">待确认模型信息</option></select></label>
      <button class="btn sm" :disabled="loading || !data?.items.length" @click="selectPage">选择当前页</button>
      <button v-if="selected.size" class="btn sm" @click="selected = new Set()">取消选择</button>
      <button class="btn seal sm" :disabled="!selected.size || loading" @click="metadataTargets = selectedWorks">批量填写（{{ selected.size }}）</button>
    </div>
    <BDialog v-if="metadataTargets.length" :busy="metadataBusy" title="核对模型信息" @close="metadataTargets = []">
      <SubmissionMetadataEditor :submissions="metadataTargets" always-open @busy="metadataBusy = $event" @saved="metadataSaved" @refresh="metadataSaved" />
    </BDialog>

    <BLoadingPlate v-if="loading" shape="rows" :count="4" label="正在读取我的作品" />

    <BErrorPlate v-else-if="error" :error="error" @retry="load" />

    <BEmptyPlate v-else-if="!data || data.items.length === 0" :title="pendingOnly ? '没有待确认的作品' : '还没有作品'">
      {{ pendingOnly ? '当前没有待确认信息，可切换到全部作品继续管理。' : '前往基准库选择基准，交给 Agent 执行或手动提交作品。' }}
      <template #actions><RouterLink to="/explore" class="btn seal">前往基准库</RouterLink><RouterLink to="/agent" class="btn">Agent 接入</RouterLink></template>
    </BEmptyPlate>

    <template v-else>
      <TransitionGroup tag="ul" name="list" class="record-list" appear>
        <li v-for="(s, i) in data.items" :key="s.id" class="record ws-record" :data-submission="s.id" :style="{ '--i': i }">
          <label v-if="s.modelMetadata?.canEdit && s.id" class="metadata-row-check"><input type="checkbox" :checked="selected.has(s.id)" :aria-label="`选择作品 ${s.run?.model || '未填写型号'} ${s.id}`" @change="selectWork(s.id!, ($event.target as HTMLInputElement).checked)"></label>
          <div class="rec-main">
            <div class="rec-meta"><span>{{ PROVENANCE_LABELS[s.provenance ?? ''] ?? s.provenance ?? '—' }}</span><span>{{ formatDateTime(s.createdAt) }}</span><span>评测：{{ statusStamp(s.evaluationStatus).text }}</span></div>
            <h3 class="rec-title"><RouterLink :to="{ name: 'submission-detail', params: { id: s.id } }">{{ s.run?.model ?? '未声明模型' }}</RouterLink></h3>
            <p class="prov">{{ s.benchmarkTitle || '固定基准' }}<span v-if="s.benchmarkVersion"> · v{{ s.benchmarkVersion }}</span></p>
            <p class="prov">{{ reasoningLabel(s.modelMetadata) }}<span v-if="s.modelMetadata?.pending"> · 待确认模型信息</span></p>
            <div class="rec-id"><BIdCell v-if="s.id" :id="s.id" /></div>
            <p v-if="s.status === 'HIDDEN'" class="next-step"><span class="ns-dot hidden" aria-hidden="true"></span>已由管理方下架，不对公众展示</p>
            <p v-else-if="s.status === 'OWNER_HIDDEN'" class="next-step"><span class="ns-dot hidden" aria-hidden="true"></span>已自主隐藏，可恢复公开展示</p>
            <p v-else-if="s.status === 'DRAFT'" class="next-step"><span class="ns-dot draft" aria-hidden="true"></span>尚未公开，发布后才会出现在作品列表</p>
          </div>
          <div class="rec-side">
            <button v-if="s.modelMetadata?.canEdit" class="btn sm" :disabled="!!busyId" @click="metadataTargets = [s]">{{ s.modelMetadata?.pending ? '填写模型信息' : '修改模型信息' }}</button>
            <BStamp :variant="stamp(s).variant">{{ stamp(s).text }}</BStamp>
            <template v-if="s.status === 'DRAFT'">
              <button class="btn seal sm" :disabled="busyId === s.id" @click="askSeal(s)">发布</button>
              <RouterLink class="btn sm" :to="{ name: 'submission-detail', params: { id: s.id } }">预览 / 编辑草稿</RouterLink>
            </template>
            <RouterLink v-else class="btn sm" :to="{ name: 'submission-detail', params: { id: s.id } }">{{ s.status === 'HIDDEN' ? '查看作品' : '详情' }}</RouterLink>
            <button v-if="s.status === 'SEALED'" class="btn sm" :disabled="!!busyId" @click="askManage(s, 'hide')">隐藏作品</button>
            <button v-if="s.ownerHidden" class="btn sm" :disabled="!!busyId" @click="askManage(s, 'restore')">{{ s.status === 'HIDDEN' ? '取消自主隐藏' : '恢复公开' }}</button>
            <button class="btn sm" :disabled="!!busyId" @click="askManage(s, 'delete')">{{ s.status === 'DRAFT' ? '删除草稿' : '删除作品' }}</button>
          </div>
        </li>
      </TransitionGroup>

      <BPager v-if="data.totalPages > 1" :page="page" :total="data.totalPages" :count="data.totalElements" :has-more="page + 1 < data.totalPages" :loading="loading" @update:page="setPage" />

      <BDialog v-if="publishTarget" :busy="!!busyId" danger title="确认发布" @close="publishTarget = null">
        <p>模型：{{ publishTarget.run?.model }} · 推理强度：{{ publishTarget.run?.reasoningEffort || '未声明 / 不清楚' }}</p>
        <p>基准版本 ID：{{ publishTarget.versionId }}</p>
        <p>网页入口：{{ publishTarget.previewEntrypoint || publishTarget.asset?.preview?.entrypoint || '无' }}</p>
        <p>发布后立即公开。可先进入草稿工作台检查预览，型号和推理档位可在网站更正。</p>
        <template #foot>
          <button class="btn" :disabled="!!busyId" @click="publishTarget = null">取消</button>
          <button class="btn seal" :disabled="busyId === publishTarget.id" @click="seal">确认发布</button>
        </template>
      </BDialog>
      <BDialog v-if="manageTarget" :busy="!!busyId" :danger="manageTarget.action === 'delete'" :title="manageTitle" @close="manageTarget = null">
        <p>模型：{{ manageTarget.submission.run?.model }}</p>
        <p v-if="manageTarget.action === 'delete'">删除后无法恢复，作品将从我的作品、公开列表和当前参评中移除。</p>
        <p v-else-if="manageTarget.action === 'hide'">隐藏后不再公开展示和参与当前评比。作品仍在我的作品中，可随时恢复。</p>
        <p v-else>恢复后重新公开展示。管理方下架的作品仍需管理方恢复。</p>
        <template #foot><button class="btn" :disabled="!!busyId" @click="manageTarget = null">取消</button><button class="btn seal" :disabled="!!busyId" @click="manage">{{ manageTarget.action === 'delete' ? '确认删除' : manageTarget.action === 'hide' ? '确认隐藏' : '确认恢复' }}</button></template>
      </BDialog>
    </template>
  </BPage>
</template>

<style scoped>
.metadata-list-tools { display:flex; align-items:center; flex-wrap:wrap; gap:12px; margin:20px 0; }
.metadata-list-tools label { display:flex; align-items:center; flex-wrap:wrap; gap:8px; }
.metadata-row-check { align-self:flex-start; padding:6px; }
.metadata-row-check input { width:18px; height:18px; }
@media(max-width:640px) { .metadata-list-tools .btn { flex:1 1 140px; } .metadata-row-check { width:100%; } }
</style>
