<script setup lang="ts">
/**
 * 创建 / 编辑基准集（/new/suite、/suites/:id/edit）。
 * - load 过序号闸：同组件路由切换（新建↔编辑、换 id）时旧响应不覆盖新表单；
 *   每次加载统一重置 slug/number/title/minimumRuns/revision/loading 等全部状态。
 * - save 函数级 busy 防重入；保存草稿同样执行基本字段校验。
 * - 创建使用稳定幂等键：同一份内容重试复用同一键，内容改变后生成新键，
 *   断网重试不会产生第二个基准集。
 * - 未保存离开经 useUnsavedGuard + BDialog 提醒；保存成功后的跳转不拦截。
 */
import { computed, onUnmounted, ref, watch } from 'vue';
import { useRoute, useRouter } from 'vue-router';
import { ApiError, idempotencyKey } from '@/lib/client';
import { describeError } from '@/lib/errors';
import { createRequestGate } from '@/lib/reqseq';
import { useUnsavedGuard } from '@/lib/unsaved';
import { createSuite, getSuite, requestSuiteReview, updateSuite } from '@/lib/api/suites';
import { getVersion } from '@/lib/api/versions';
import type { VersionView } from '@/lib/types';
import { useFormDraft } from '@/lib/drafts';
import { formatDateTime } from '@/lib/format';
import { useToastStore } from '@/stores/toast';
import BenchmarkPicker from '@/components/BenchmarkPicker.vue';
import { BActionBar, BDialog, BErrorPlate, BLoadingPlate, BPage, BPageHeader, BWeightSplitter } from '@/components/bureau';

const route = useRoute();
const router = useRouter();
const toast = useToastStore();
const editingId = computed(() => (typeof route.params.id === 'string' ? route.params.id : ''));

const slug = ref('');
const number = ref('1.0.0');
const title = ref('');
const description = ref('');
const rankingEnabled = ref(true);
const minimumRuns = ref(3);
const revision = ref(0);
type MemberVersion = Pick<VersionView, 'id' | 'benchmarkId' | 'slug' | 'number'> & { spec?: Pick<NonNullable<VersionView['spec']>, 'title' | 'kind'> };
const members = ref<{ version: MemberVersion; weight: number; available?: boolean }[]>([]);
const error = ref('');
const fieldErrors = ref<Record<string, string>>({});
const busy = ref(false);
const loading = ref(false);
const loadError = ref<unknown>(null);
const editable = ref(true);
const lockedSlug = ref(false);
/** 编辑模式下记录已加载内容是否被改动；新建模式下有任何输入即视为未保存。 */
const dirty = ref(false);

/* ---- 本地暂存：仅保存在此设备；成员只记 versionId + 权重，恢复时重新读取版本。 ----
   编辑模式快照带服务端修订号：暂存之后服务端有更新时在恢复提示中明示。 */
interface SuiteDraftData {
  revision: number;
  slug: string;
  number: string;
  title: string;
  description?: string;
  rankingEnabled?: boolean;
  minimumRuns: number;
  members: { versionId: string; weight: number }[];
}
const draftScope = computed(() => (editingId.value ? `suite-edit:${editingId.value}` : 'suite-new'));
const { pending: draftPending, takePending: takeDraft, discardPending: discardDraft, clear: clearDraft } =
  useFormDraft<SuiteDraftData>(
    draftScope,
    () => ({
      revision: revision.value,
      slug: slug.value,
      number: number.value,
      title: title.value,
      description: description.value,
      rankingEnabled: rankingEnabled.value,
      minimumRuns: minimumRuns.value,
      members: members.value
        .map((m) => ({ versionId: m.version.id ?? '', weight: m.weight }))
        .filter((m) => !!m.versionId),
    }),
    [slug, number, title, description, rankingEnabled, minimumRuns, members],
    { enabled: () => dirty.value },
  );
const draftSavedAt = computed(() => (draftPending.value ? formatDateTime(new Date(draftPending.value.savedAt).toISOString()) : ''));
const draftStale = computed(() => {
  const p = draftPending.value;
  return !!editingId.value && !!p && typeof p.data?.revision === 'number' && revision.value > p.data.revision;
});

/* 过期暂存（服务端已有更新）禁止直接恢复，只读展示供人工迁移。 */
const staleViewOpen = ref(false);
const staleJson = computed(() => (draftPending.value ? JSON.stringify(draftPending.value.data, null, 2) : ''));

async function restoreDraft(): Promise<void> {
  if (draftStale.value) return; // 过期暂存不得直接恢复，防止覆盖较新服务端内容
  const d = takeDraft();
  if (!d) return;
  if (typeof d.slug === 'string') slug.value = d.slug;
  if (!editingId.value && typeof d.number === 'string') number.value = d.number;
  if (typeof d.title === 'string') title.value = d.title;
  description.value = d.description ?? '';
  rankingEnabled.value = d.rankingEnabled ?? true;
  if (typeof d.minimumRuns === 'number') minimumRuns.value = d.minimumRuns;
  members.value = [];
  let missed = 0;
  for (const m of d.members ?? []) {
    try {
      const version = await getVersion(m.versionId);
      if (version?.id) members.value.push({ version, weight: m.weight ?? 1 });
      else missed++;
    } catch {
      missed++;
    }
  }
  markDirty();
  toast.push('info', missed > 0
    ? `已恢复本地暂存；其中 ${missed} 项测试的版本当前无法读取，未恢复。`
    : '已恢复本地暂存的内容（尚未保存到服务器）。');
}

const SLUG_RE = /^[a-z0-9]+(?:-[a-z0-9]+)*$/;
const NUMBER_RE = /^[0-9]+\.[0-9]+\.[0-9]+$/;

const loadGate = createRequestGate();
onUnmounted(() => loadGate.invalidate());

function resetForm(): void {
  members.value = [];
  error.value = '';
  fieldErrors.value = {};
  slug.value = '';
  title.value = '';
  description.value = '';
  rankingEnabled.value = true;
  number.value = '1.0.0';
  minimumRuns.value = 3;
  revision.value = 0;
  loading.value = false;
  loadError.value = null;
  lockedSlug.value = false;
  editable.value = true;
  dirty.value = false;
}

async function load(): Promise<void> {
  const seq = loadGate.next();
  resetForm();
  const id = editingId.value || (typeof route.query.from === 'string' ? route.query.from : '');
  if (!id) return;
  loading.value = true;
  try {
    const s = await getSuite(id);
    if (!loadGate.isCurrent(seq)) return;
    if (!s?.definition) throw new Error('未找到基准集定义');
    slug.value = s.slug ?? '';
    lockedSlug.value = true;
    title.value = s.title ?? '';
    description.value = s.definition.description ?? '';
    rankingEnabled.value = s.definition.rankingEnabled ?? true;
    const parts = (s.number ?? '1.0.0').split('.');
    number.value = editingId.value ? s.number ?? '' : `${parts[0]}.${parts[1]}.${BigInt(parts[2] ?? '0') + 1n}`;
    minimumRuns.value = s.definition.minimumRuns ?? 3;
    revision.value = s.revision ?? 0;
    editable.value = !editingId.value || ['DRAFT', 'REJECTED'].includes(s.status ?? '');
    const resolved = await Promise.all(
      s.definition.members.map(async (m) => {
        const member = s.members?.find((item) => item.versionId === m.versionId);
        if (member && (member.benchmarkId || member.available === false)) {
          const version: MemberVersion = { id: member.versionId, benchmarkId: member.benchmarkId, slug: member.slug,
            number: member.number, spec: { title: member.title ?? '测试已下架或不可访问', kind: member.kind as NonNullable<VersionView['spec']>['kind'] } };
          return { version, weight: m.weight ?? 1, available: member.available };
        }
        const version = await getVersion(m.versionId);
        if (!version) throw new Error('成员基准不可用');
        return { version, weight: m.weight ?? 1, available: true };
      }),
    );
    if (!loadGate.isCurrent(seq)) return;
    members.value = resolved;
    dirty.value = false;
  } catch (e) {
    if (!loadGate.isCurrent(seq)) return;
    loadError.value = e;
  } finally {
    if (loadGate.isCurrent(seq)) loading.value = false;
  }
}
watch(() => route.fullPath, () => void load(), { immediate: true });

/* ---- 未保存离开提醒：保存成功后 markClean，正常跳转不拦截 ---- */
const { confirmOpen: leaveConfirmOpen, decide: decideLeave, markClean } = useUnsavedGuard(dirty, busy);
function markDirty(): void {
  dirty.value = true;
}

function add(version: VersionView): void {
  if (members.value.length >= 100) { error.value = '一个基准集最多包含 100 项测试。'; return; }
  if (members.value.some((m) => m.version.id === version.id || (rankingEnabled.value && m.version.benchmarkId === version.benchmarkId))) { error.value = '同一个基准只能选择一个固定版本。'; return; }
  members.value.push({ version, weight: 1 });
  error.value = '';
  markDirty();
}

function removeAt(i: number): void {
  members.value.splice(i, 1);
  markDirty();
}

/** 基本字段校验：保存草稿与送审共用。 */
function validate(): boolean {
  const fe: Record<string, string> = {};
  if (!title.value.trim()) fe.title = '请填写基准集名称。';
  if (slug.value.trim() && (!SLUG_RE.test(slug.value.trim()) || slug.value.trim().length > 80)) fe.slug = '地址标识须为小写字母、数字与单个连字符（如 web-reasoning），不超过 80 字符。';
  if (!NUMBER_RE.test(number.value.trim())) fe.number = '版本号形如 1.0.0（三段非负整数）。';
  if (!Number.isInteger(minimumRuns.value) || minimumRuns.value < 3 || minimumRuns.value > 100) fe.minimumRuns = '每项最低样本须为 3–100 的整数。';
  if (members.value.length === 0) fe.members = '请至少选择一项测试。';
  if (members.value.length > 100) fe.members = '一个基准集最多包含 100 项测试。';
  if (rankingEnabled.value && members.value.some((m) => m.version.spec?.kind === 'EXTERNAL_INDEX')) fe.members = '外部索引适合整理收录，请关闭综合排行榜或选择已适配的测试。';
  if (rankingEnabled.value && new Set(members.value.map((m) => m.version.benchmarkId)).size !== members.value.length) fe.members = '启用综合排行榜时，同一基准只能选择一个版本。';
  for (const m of members.value) {
    if (!Number.isInteger(m.weight) || m.weight < 1 || m.weight > 100) { fe.members = '每项权重须为 1–100 的整数。'; break; }
  }
  if (members.value.some((member) => member.available === false)) fe.members = '请移除已下架或不可访问的测试后再保存。';
  fieldErrors.value = fe;
  error.value = Object.values(fe)[0] ?? '';
  return Object.keys(fe).length === 0;
}

/* ---- 稳定幂等键：内容不变复用同一键，内容一旦改变即换新键 ---- */
let suiteKey = idempotencyKey();
let suiteKeyContent = '';
function keyFor(definition: unknown): string {
  const json = JSON.stringify(definition);
  if (json !== suiteKeyContent) {
    suiteKey = idempotencyKey();
    suiteKeyContent = json;
  }
  return suiteKey;
}

async function save(review: boolean): Promise<void> {
  if (busy.value) return;
  if (!validate()) return;
  busy.value = true;
  error.value = '';
  try {
    const definition = {
      slug: slug.value.trim() || undefined,
      number: number.value.trim(),
      title: title.value.trim(),
      description: description.value.trim(),
      rankingEnabled: rankingEnabled.value,
      minimumRuns: minimumRuns.value,
      members: members.value.map((m) => ({ versionId: m.version.id!, weight: m.weight })),
    };
    const s = editingId.value
      ? await updateSuite(editingId.value, { definition, revision: revision.value })
      : await createSuite(definition, keyFor(definition));
    if (!s?.id) throw new Error('保存未返回基准集');
    revision.value = s.revision ?? 0;
    markClean();
    clearDraft();
    if (!editingId.value) await router.replace(`/suites/${s.id}/edit`);
    if (review) await requestSuiteReview(s.id);
    markClean();
    await router.push(`/suites/${s.id}`);
  } catch (e) {
    if (e instanceof ApiError && e.isConflict) {
      error.value = '内容冲突：版本号已存在、他人已修改或同一内容已创建过基准集。请刷新后核对。';
    } else {
      error.value = describeError(e, '保存失败');
    }
  } finally {
    busy.value = false;
  }
}

/* ---- 权重账条：拖动/方向键在相邻成员间转移相对权重（每项不低于 1） ---- */
const memberWeights = computed(() => members.value.map((m) => Number(m.weight) || 0));
function setMemberWeights(next: number[]): void {
  next.forEach((w, i) => { const m = members.value[i]; if (m) m.weight = w; });
  markDirty();
}
</script>

<template>
  <BPage>
    <BPageHeader
      :crumbs="[{ label: '我的基准集', to: '/me/suites' }, { label: editingId ? '编辑草稿' : '创建基准集' }]"
      eyebrow="创作 · 基准集"
      :title="editingId ? '编辑基准集' : '创建基准集'"
      lede="整理多项测试，可开启独立的综合排行榜。填写名称并选择测试即可提交审核。"
    >
      <template #actions><RouterLink to="/agent#suite" class="btn">让 Agent 创建</RouterLink></template>
    </BPageHeader>
    <BLoadingPlate v-if="loading" shape="lines" :count="5" label="正在读取基准集" />
    <BErrorPlate v-else-if="loadError" :error="loadError" title="基准集读取失败" not-found-text="基准集或其成员测试不存在，或你没有编辑权限。" @retry="load">
      <template #actions><RouterLink class="btn" to="/me/suites">返回我的基准集</RouterLink></template>
    </BErrorPlate>
    <form v-else @submit.prevent="save(true)">
      <div v-if="draftPending" class="notice">
        发现 {{ draftSavedAt }} 的本地暂存（仅保存在此设备，未上传服务器）。
        <template v-if="draftStale">注意：暂存之后服务端已有更新（当前 rev {{ revision }}）。为避免覆盖，此暂存不能直接恢复，可查看旧内容人工迁移，或丢弃。</template>
        <button v-if="!draftStale" type="button" class="btn sm" @click="restoreDraft">恢复草稿</button>
        <button v-else type="button" class="btn sm" @click="staleViewOpen = true">查看旧内容</button>
        <button type="button" class="btn sm" @click="discardDraft">丢弃</button>
      </div>
      <fieldset :disabled="busy || !editable">
        <div class="fields">
          <div class="field">
            <label for="suite-title">名称</label>
            <input id="suite-title" v-model="title" required maxlength="160" :aria-invalid="!!fieldErrors.title" @input="markDirty">
            <span v-if="fieldErrors.title" class="err">{{ fieldErrors.title }}</span>
          </div>
          <div class="field">
            <label for="suite-description">简介（选填）</label>
            <textarea id="suite-description" v-model="description" maxlength="4000" rows="3" @input="markDirty"></textarea>
          </div>
        </div>
        <label class="ranking-toggle"><input v-model="rankingEnabled" type="checkbox" @change="markDirty">启用综合排行榜</label>
        <details class="advanced">
          <summary>高级设置</summary>
          <div class="fields">
            <div class="field">
              <label for="suite-slug">地址标识（自动生成）</label>
              <input id="suite-slug" v-model="slug" :disabled="lockedSlug" maxlength="80" placeholder="可自定义，例如 frontend-basics" @input="markDirty">
              <span v-if="fieldErrors.slug" class="err">{{ fieldErrors.slug }}</span>
            </div>
            <div class="field">
              <label for="suite-number">版本号</label>
              <input id="suite-number" v-model="number" :disabled="!!editingId" placeholder="1.0.0" @input="markDirty">
              <span v-if="fieldErrors.number" class="err">{{ fieldErrors.number }}</span>
            </div>
            <div v-if="rankingEnabled" class="field">
              <label for="suite-minimum">每项最低样本</label>
              <input id="suite-minimum" v-model.number="minimumRuns" type="number" min="3" max="100" @input="markDirty">
              <span v-if="fieldErrors.minimumRuns" class="err">{{ fieldErrors.minimumRuns }}</span>
            </div>
          </div>
        </details>
        <h3 class="section-title">选择测试 <span class="prov">{{ members.length }} / 100</span></h3>
        <BenchmarkPicker :include-external="!rankingEnabled" @choose="add" />
        <p v-if="fieldErrors.members" class="err">{{ fieldErrors.members }}</p>
        <BWeightSplitter
          v-if="rankingEnabled && members.length > 1"
          :model-value="memberWeights"
          :labels="members.map((m) => m.version.spec?.title ?? m.version.slug ?? '')"
          relative
          :min="1"
          :disabled="!editable || busy"
          @update:model-value="setMemberWeights"
        />
        <p v-if="rankingEnabled && members.length" class="hint">权重为相对值（1–100）：账条显示每项在综合分中的占比；拖动分界线或在下方直接输入。</p>
        <TransitionGroup tag="ol" name="shelf" class="members">
          <li v-for="(m, i) in members" :key="m.version.id">
            <div><span v-if="m.available === false">{{ m.version.spec?.title }}</span><RouterLink v-else :to="`/b/${m.version.slug}/v/${m.version.number}`">{{ m.version.spec?.title }}</RouterLink><span v-if="m.available !== false"> · v{{ m.version.number }}</span></div>
            <label v-if="rankingEnabled">权重 <input v-model.number="m.weight" type="number" min="1" max="100" required @input="markDirty"></label>
            <button type="button" class="btn sm" @click="removeAt(i)">移除</button>
          </li>
        </TransitionGroup>
        <BActionBar label="保存与送审">
          <button class="btn seal" :class="{ busy }" type="submit" :disabled="busy">{{ busy ? '保存中…' : '保存并提交审核' }}</button>
          <button class="btn" type="button" :disabled="busy" @click="save(false)">{{ busy ? '保存中…' : '保存草稿' }}</button>
        </BActionBar>
      </fieldset>
      <p v-if="!editable">当前基准集不可编辑。请从已发布版本创建新版本。</p>
      <p v-if="error && !Object.keys(fieldErrors).length" role="alert">{{ error }}</p>
    </form>

    <BDialog v-if="staleViewOpen && draftPending" title="过期暂存内容（只读）" @close="staleViewOpen = false">
      <p class="hint" style="margin-bottom:10px">暂存于 {{ draftSavedAt }}，此后服务端已有更新。请人工核对并摘取需要的内容，不能直接恢复。</p>
      <pre style="max-height:320px;overflow:auto;border:1px solid var(--hairline-dark);background:var(--paper-2);padding:10px 14px;font-family:var(--mono);font-size:var(--text-meta);white-space:pre-wrap;overflow-wrap:anywhere">{{ staleJson }}</pre>
      <template #foot>
        <button class="btn" @click="staleViewOpen = false">关闭</button>
        <button class="btn seal" @click="staleViewOpen = false; discardDraft()">丢弃此暂存</button>
      </template>
    </BDialog>

    <BDialog v-if="leaveConfirmOpen" danger title="离开未保存的编辑" @close="decideLeave(false)">
      当前基准集内容尚未保存，离开将丢失这些修改。
      <template #foot>
        <button class="btn" @click="decideLeave(false)">继续编辑</button>
        <button class="btn seal" @click="decideLeave(true)">放弃并离开</button>
      </template>
    </BDialog>
  </BPage>
</template>

<style scoped>
input, select, textarea { font: inherit; font-size: var(--text-small); color: var(--ink); background: var(--paper); border: 1px solid var(--hairline-dark); }
h2 { font-size: 30px; margin-bottom: 12px; }
h3 { margin-top: 24px; }
fieldset { border: 0; padding: 0; margin-top: 24px; min-width: 0; }
.fields { display: grid; grid-template-columns: repeat(2, minmax(0, 1fr)); gap: 18px; }
.fields .field { display: grid; gap: 8px; align-content: start; }
textarea { padding:10px; width:100%; resize:vertical; }
.ranking-toggle { display:flex; align-items:center; gap:10px; margin:18px 0; }
.ranking-toggle input { width:auto; }
.advanced { margin:18px 0; border:1px solid var(--hairline); padding:14px; }
.advanced summary { cursor:pointer; }
.advanced .fields { margin-top:14px; }
input { padding: 10px; min-width: 0; width: 100%; }
.err { color: var(--seal); font-size: var(--text-meta); }
.members { padding-left: 22px; }
li { padding: 14px 0; border-bottom: 1px solid var(--hairline); display: flex; gap: 16px; align-items: center; flex-wrap: wrap; }
li > div { flex: 1; min-width: min(100%, 240px); }
li label { display: flex; gap: 8px; align-items: center; }
li input { width: 90px; }
.actions { display: flex; gap: 12px; margin: 24px 0; }
@media (max-width: 640px) { .fields { grid-template-columns: 1fr; } }
</style>
