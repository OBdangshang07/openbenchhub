<script setup lang="ts">
import { computed, onUnmounted, ref, watch } from 'vue';
import { onBeforeRouteLeave, useRoute, useRouter } from 'vue-router';
import { ApiError } from '@/lib/client';
import { createRequestGate } from '@/lib/reqseq';
import { describeError } from '@/lib/errors';
import { renderMarkdown } from '@/lib/markdown';
import { formatDateTime } from '@/lib/format';
import { EVALUATION_MODE_LABELS, statusStamp } from '@/lib/labels';
import { stampSeal } from '@/lib/seal';
import * as api from '@/lib/api/admin';
import { downloadAsset } from '@/lib/api/assets';
import type { AdminContentSummary, AdminVersionItem, AdminSubmissionItem, AdminVersionDetail, AdminSubmissionDetail } from '@/lib/types';
import { useToastStore } from '@/stores/toast';
import { BDialog, BEmptyPlate, BIdCell, BLedgerTable, BLoadingPlate, BPage, BPageHeader, BPager, BStamp, BSubmissionPane } from '@/components/bureau';
import AdminLayout from './AdminLayout.vue';
import { nextWorkbenchTodo, workbenchKindLabel } from './workbench-next';
import type { WorkbenchItem } from '@/lib/api/pending';

const props = defineProps<{ kind: 'versions' | 'submissions' }>();
const route = useRoute(); const router = useRouter(); const toast = useToastStore();
const versionsMode = computed(() => props.kind === 'versions');
const title = computed(() => versionsMode.value ? '基准审核与管理' : '作品管理');
const filter = computed(() => String(route.query.status ?? (versionsMode.value ? 'IN_REVIEW' : 'ALL')));
const q = ref(String(route.query.q ?? ''));
const page = computed(() => Math.max(0, Number(route.query.page) || 0));
/* 选中项：兼容工作台深链 query（version/submission）与既有 id。 */
const selectedId = computed(() => {
  if (typeof route.query.id === 'string' && route.query.id) return route.query.id;
  const alias = versionsMode.value ? route.query.version : route.query.submission;
  return typeof alias === 'string' && alias ? alias : '';
});
const total = ref(0); const pages = ref(0); const loading = ref(false); const error = ref<unknown>(null);
const summary = ref<AdminContentSummary | null>(null);
const versions = ref<AdminVersionItem[]>([]); const submissions = ref<AdminSubmissionItem[]>([]);
const versionDetail = ref<AdminVersionDetail | null>(null); const submissionDetail = ref<AdminSubmissionDetail | null>(null);
const detailLoading = ref(false); const detailError = ref<unknown>(null);
const listGate = createRequestGate(); const detailGate = createRequestGate();
onUnmounted(() => { listGate.invalidate(); detailGate.invalidate(); });
const statusOptions = computed(() => versionsMode.value
  ? [['ALL','全部状态'],['IN_REVIEW','待审核'],['PUBLISHED','已发布'],['DRAFT','草稿'],['REJECTED','已退回'],['WITHDRAWN','已下架']]
  : [['ALL','全部状态'],['SEALED','已发布'],['HIDDEN','管理方隐藏'],['OWNER_HIDDEN','自主隐藏'],['DRAFT','草稿']]);
const gradeLabels: Record<string,string> = { NOT_REQUIRED:'无需配置',CONFIGURED:'已配置',MISSING:'尚未配置' };
const labels: Record<string,string> = { approve:'通过审核',reject:'退回修改',withdraw:'下架基准',hide:'隐藏作品',restore:'恢复作品' };
/** 审核决定落印用字（视觉；结果仍由提示与列表状态说明）。 */
const SEAL_TEXT: Record<string,string> = { approve:'核准', reject:'退回', withdraw:'下架', hide:'隐藏', restore:'恢复' };
const eventLabels: Record<string,string> = { VERSION_CREATED:'创建版本',VERSION_UPDATED:'修改草稿',REVIEW_REQUESTED:'提交审核',VERSION_PUBLISHED:'通过审核并发布',VERSION_REJECTED:'退回修改',VERSION_WITHDRAWN:'下架基准',SUBMISSION_CREATED:'创建作品',SUBMISSION_SEALED:'发布作品',SUBMISSION_HIDDEN:'隐藏作品',SUBMISSION_RESTORED:'恢复作品' };
const action = ref<string | null>(null); const note = ref(''); const saving = ref(false); const mutationError = ref<unknown>(null);
const downloading = ref('');
/* ---- 下一项待办：操作成功后重读工作台，用户点击才跳转 ---- */
const nextItem = ref<WorkbenchItem | null>(null);
const todoCleared = ref(false);
async function offerNextTodo(doneId: string): Promise<void> {
  nextItem.value = null; todoCleared.value = false;
  const next = await nextWorkbenchTodo(doneId);
  if (next === undefined) return; // 工作台接口不可用，静默降级
  if (next) nextItem.value = next;
  else todoCleared.value = true;
}
onBeforeRouteLeave(() => { if (saving.value) { toast.push('info','正在保存操作，请稍候。'); return false; } });

async function refresh(): Promise<void> {
  const seq=listGate.next(); loading.value=true; error.value=null;
  try {
    const query={q:String(route.query.q ?? ''),status:filter.value === 'ALL' ? '' : filter.value,page:page.value,size:20};
    if (versionsMode.value) { const r=await api.adminContentVersions(query); if (!listGate.isCurrent(seq)) return; versions.value=r?.items ?? [];total.value=r?.totalElements ?? 0;pages.value=r?.totalPages ?? 0; }
    else { const r=await api.adminContentSubmissions({...query,versionId:String(route.query.versionId ?? '')});if (!listGate.isCurrent(seq)) return;submissions.value=r?.items ?? [];total.value=r?.totalElements ?? 0;pages.value=r?.totalPages ?? 0; }
    if (page.value>0 && page.value>=pages.value) { await changeQuery({page:String(Math.max(0,pages.value-1))}); return; }
    const counts=await api.adminContentSummary();if (listGate.isCurrent(seq)) summary.value=counts ?? null;
  } catch (e) { if (listGate.isCurrent(seq)) error.value=e; }
  finally { if (listGate.isCurrent(seq)) loading.value=false; }
}
function changeQuery(next: Record<string,string|undefined>) { return router.replace({query:{...route.query,...next}}); }
async function search(): Promise<void> { await changeQuery({q:q.value.trim() || undefined,page:undefined}); }
function selectStatus(value:string): void { void changeQuery({status:value,page:undefined}); }
watch(() => [props.kind,route.query.q,route.query.status,route.query.page,route.query.versionId],()=>{q.value=String(route.query.q ?? '');void refresh();},{immediate:true});
async function inspect(): Promise<void> {
  const seq=detailGate.next();versionDetail.value=null;submissionDetail.value=null;detailError.value=null;
  if (!selectedId.value) { detailLoading.value=false;return; }
  detailLoading.value=true;
  try { if (versionsMode.value) {const r=await api.adminContentVersion(selectedId.value);if(detailGate.isCurrent(seq))versionDetail.value=r ?? null;}
    else {const r=await api.adminContentSubmission(selectedId.value);if(detailGate.isCurrent(seq))submissionDetail.value=r ?? null;} }
  catch(e){if(detailGate.isCurrent(seq))detailError.value=e;}
  finally {if(detailGate.isCurrent(seq))detailLoading.value=false;}
}
watch(selectedId,()=>{action.value=null;mutationError.value=null;note.value='';nextItem.value=null;todoCleared.value=false;void inspect();},{immediate:true});
function open(id?:string):void {if(id)void changeQuery({id,version:undefined,submission:undefined});}
function close():void {if(!saving.value)void changeQuery({id:undefined,version:undefined,submission:undefined});}
const version = computed(()=>versionDetail.value?.version ?? submissionDetail.value?.version);
const artifact = computed(()=>submissionDetail.value?.submission);
const owner = computed(()=>versionDetail.value?.owner ?? submissionDetail.value?.owner);
const history = computed(()=>versionDetail.value?.history ?? submissionDetail.value?.history ?? []);
const promptHtml = computed(()=>renderMarkdown(version.value?.spec?.prompt));
const instructionHtml = computed(()=>renderMarkdown(version.value?.spec?.evaluation?.instructions));
const preview = computed(()=>({textContent:artifact.value?.textContent,previewUrl:artifact.value?.status==='SEALED' && version.value?.status==='PUBLISHED' ? artifact.value?.previewUrl : null,downloadableFileOnly:false}));
function begin(value:string):void { action.value=value;note.value='';mutationError.value=null; }
async function save():Promise<void> {
  if(!action.value || saving.value || !selectedId.value)return;
  if(action.value!=='approve' && !note.value.trim()){mutationError.value=new Error('请填写操作原因。');return;}
  const operation=action.value, id=selectedId.value; saving.value=true;mutationError.value=null;
  try {
    const body={note:note.value.trim()};
    if(operation==='approve'||operation==='reject')await api.adminReviewVersion(id,{approve:operation==='approve',...body});
    else if(operation==='withdraw')await api.adminWithdrawVersion(id,body);
    else if(operation==='hide')await api.adminHideSubmission(id,body);
    else if(operation==='restore')await api.adminRestoreSubmission(id,body);
    toast.ok(`${labels[operation]}成功，操作已记录。`);action.value=null;note.value='';
    stampSeal({ text: SEAL_TEXT[operation] ?? '已记录', sub: 'RECORDED', tone: operation === 'approve' || operation === 'restore' ? 'seal' : 'ink' });
    await Promise.all([refresh(),inspect()]);
    await offerNextTodo(id);
  } catch(e){mutationError.value=e;if(e instanceof ApiError && e.isConflict)await inspect();}
  finally{saving.value=false;}
}
async function download(id:string,filename:string):Promise<void>{
  if(downloading.value)return;downloading.value=id;
  try {const blob=await downloadAsset(id);const url=URL.createObjectURL(blob);const a=document.createElement('a');a.href=url;a.download=filename;a.click();setTimeout(()=>URL.revokeObjectURL(url),1000);}
  catch(e){toast.error(e,'下载失败');}finally{downloading.value='';}
}
</script>

<template>
  <BPage><AdminLayout>
    <BPageHeader compact :eyebrow="`管理后台 · ${title}`" :title="title" />
    <p class="prov">{{ versionsMode ? '查看提交内容后审核，也可以检索已发布、退回和下架版本。' : '按基准、模型、上传者或作品 ID 检索。隐藏与恢复会保留原内容和操作记录。' }}</p>
    <div v-if="nextItem" class="notice next-todo">
      <span>已完成一项，下一项待办：【{{ workbenchKindLabel(nextItem.kind) }}】</span>
      <RouterLink v-if="nextItem.href" class="btn seal sm" :to="nextItem.href">处理下一项：{{ nextItem.title }}</RouterLink>
      <button class="linklike" type="button" @click="nextItem=null">稍后</button>
    </div>
    <p v-else-if="todoCleared" class="notice">待办已清空，没有更多待处理事项。</p>
    <div v-if="summary" class="content-counts">
      <template v-if="versionsMode"><button class="btn" @click="selectStatus('IN_REVIEW')">待审核 {{ summary.pendingVersions }}</button><button class="btn" @click="selectStatus('PUBLISHED')">已发布 {{ summary.publishedVersions }}</button></template>
      <template v-else><button class="btn" @click="selectStatus('SEALED')">已发布 {{ summary.publishedSubmissions }}</button><button class="btn" @click="selectStatus('HIDDEN')">已隐藏 {{ summary.hiddenSubmissions }}</button><button class="btn" @click="selectStatus('DRAFT')">草稿 {{ summary.draftSubmissions }}</button></template>
    </div>
    <form class="content-filters" @submit.prevent="search">
      <div class="form-field"><label for="content-q">搜索</label><input id="content-q" v-model="q" maxlength="100" :placeholder="versionsMode ? '名称、作者、链接标识或版本 ID' : '模型、基准名称、上传者或作品 ID'"></div>
      <div class="form-field"><label for="content-status">状态</label><select id="content-status" :value="filter" @change="selectStatus(($event.target as HTMLSelectElement).value)"><option v-for="s in statusOptions" :key="s[0]" :value="s[0]">{{ s[1] }}</option></select></div>
      <button class="btn seal" type="submit" :disabled="loading">搜索</button><button class="btn" type="button" :disabled="loading" @click="refresh">刷新</button>
    </form>
    <p v-if="route.query.versionId" class="notice">正在查看指定基准版本的作品。<button class="linklike" @click="changeQuery({versionId:undefined,page:undefined})">查看全部作品</button></p>
    <BLoadingPlate v-if="loading" />
    <BEmptyPlate v-else-if="error" title="加载失败">{{ describeError(error) }}<br><button class="btn" @click="refresh">重新加载</button></BEmptyPlate>
    <template v-else>
      <p class="prov">共 {{ total }} 条记录</p>
      <BEmptyPlate v-if="total===0" title="没有符合条件的内容">可切换状态或清空搜索条件。<br><button class="btn" @click="q='';changeQuery({q:undefined,status:'ALL',page:undefined,versionId:undefined})">查看全部</button></BEmptyPlate>
      <BLedgerTable v-else>
        <template #head><tr><th>{{ versionsMode ? '基准与版本' : '模型与基准' }}</th><th>上传者</th><th>状态</th><th v-if="versionsMode">判题配置</th><th>创建时间</th><th>操作</th></tr></template>
        <template v-if="versionsMode"><tr v-for="v in versions" :key="v.id"><td><b>{{ v.title }}</b><div class="prov">v{{ v.number }} · {{ v.submissions }} 份作品</div><BIdCell v-if="v.id" :id="v.id" /></td><td>{{ v.owner?.displayName }}<div class="prov">{{ v.owner?.login }}</div></td><td><BStamp v-bind="statusStamp(v.status)" /></td><td>{{ gradeLabels[v.graderStatus ?? ''] }}</td><td>{{ formatDateTime(v.createdAt) }}</td><td><button class="btn sm" @click="open(v.id)">{{ v.status==='IN_REVIEW' ? '查看并审核' : '查看详情' }}</button></td></tr></template>
        <template v-else><tr v-for="s in submissions" :key="s.id"><td><b>{{ s.model }}</b><div class="prov">{{ s.versionTitle }} · v{{ s.versionNumber }}</div><BIdCell v-if="s.id" :id="s.id" /></td><td>{{ s.owner?.displayName }}<div class="prov">{{ s.owner?.login }}</div></td><td><BStamp v-bind="statusStamp(s.status)" /></td><td>{{ formatDateTime(s.createdAt) }}</td><td><button class="btn sm" @click="open(s.id)">查看与管理</button></td></tr></template>
      </BLedgerTable>
      <BPager :page="page" :has-more="page+1<pages" :loading="loading" @update:page="p=>changeQuery({page:String(p)})" />
    </template>

    <BDialog v-if="selectedId" wide :busy="saving" :title="versionsMode ? '基准详情与审核' : '作品详情与管理'" @close="close">
      <BLoadingPlate v-if="detailLoading" />
      <BEmptyPlate v-else-if="detailError" title="详情加载失败">{{ describeError(detailError) }}<br><button class="btn" @click="inspect">重新加载</button></BEmptyPlate>
      <template v-else-if="version">
        <h2>{{ versionsMode ? version.spec?.title : artifact?.run?.model }}</h2>
        <p class="prov">{{ version.spec?.title }} · v{{ version.number }} · {{ owner?.displayName }}（{{ owner?.login }}）</p>
        <div class="content-meta"><BStamp v-bind="statusStamp(versionsMode ? version.status : artifact?.status)" /><BIdCell :id="selectedId" /><span>{{ EVALUATION_MODE_LABELS[version.spec?.evaluation?.mode ?? ''] }}</span><span v-if="versionDetail">判题配置：{{ gradeLabels[versionDetail.graderStatus ?? ''] }}</span></div>
        <template v-if="versionsMode">
          <h3>提示词</h3><div class="markdown content-prompt" v-html="promptHtml"></div>
          <div class="content-rule"><span>输出要求：</span><span>{{ version.spec?.output?.kind }} · {{ version.spec?.output?.requiredFiles?.join('、') || '无额外必交文件' }}</span></div>
          <div class="content-rule"><span>工具与预算：</span><span>联网 {{ version.spec?.permissions?.network ? '允许' : '禁止' }} · {{ version.spec?.limits?.maxAttempts }} 次 · {{ version.spec?.limits?.maxSeconds }} 秒 · {{ version.spec?.limits?.maxTokens }} Token</span></div>
          <h3>评分标准与说明</h3><div class="markdown" v-html="instructionHtml"></div>
          <ul v-if="version.spec?.evaluation?.criteria?.length"><li v-for="c in version.spec.evaluation.criteria" :key="c.id">{{ c.label }}（{{ c.weight }}%）：{{ c.description }}</li></ul>
          <div v-if="version.spec?.resourceIds?.length" class="content-buttons"><button v-for="(id,i) in version.spec.resourceIds" :key="id" class="btn sm" :disabled="!!downloading" @click="download(id,`resource-${id}.bin`)">下载资源 {{ i+1 }}</button></div>
          <p v-if="version.reviewNote" class="notice">最近审核/下架说明：{{ version.reviewNote }}</p>
          <RouterLink class="btn sm" :to="{path:'/admin/submissions',query:{versionId:version.id}}">查看此版本作品</RouterLink>
        </template>
        <template v-else-if="artifact">
          <BSubmissionPane v-if="preview.previewUrl || preview.textContent || artifact.asset?.imageSet" :artifact="preview" :image-asset-id="artifact.asset?.imageSet ? artifact.asset.id : undefined" image-originals fullscreen-enabled :height="420" />
          <p v-if="artifact.asset && !preview.previewUrl" class="notice">当前文件不提供公开预览，可下载源文件检查；隐藏或草稿状态不会因此被公开。</p>
          <button v-if="artifact.asset?.id" class="btn" :disabled="!!downloading" @click="download(artifact.asset.id,artifact.asset.filename ?? 'artifact')">{{ downloading ? '下载中…' : '下载原文件' }}</button>
          <p v-if="submissionDetail?.moderationNote" class="notice">最近处理原因：{{ submissionDetail.moderationNote }}</p>
          <p v-if="artifact.status==='HIDDEN' && version.status!=='PUBLISHED'" class="notice">所属基准已下架，当前不能恢复公开。</p>
        </template>
        <div v-if="!action" class="content-buttons">
          <template v-if="versionsMode && version.status==='IN_REVIEW'"><button class="btn seal" @click="begin('approve')">通过审核</button><button class="btn" @click="begin('reject')">退回修改</button></template>
          <button v-if="versionsMode && version.status==='PUBLISHED'" class="btn" @click="begin('withdraw')">下架此版本</button>
          <button v-if="!versionsMode && artifact?.status==='SEALED'" class="btn" @click="begin('hide')">隐藏此作品</button>
          <button v-if="!versionsMode && artifact?.status==='HIDDEN'" class="btn seal" :disabled="version.status!=='PUBLISHED'" @click="begin('restore')">恢复此作品</button>
        </div>
        <form v-if="action" class="content-action" @submit.prevent="save">
          <h3>{{ labels[action] }}</h3><p>{{ action==='withdraw' ? '下架后该版本和关联作品不再公开展示；原内容和操作记录保留。此处不提供版本恢复。' : action==='hide' ? '隐藏后公开详情、预览和新的投票将不可用；原内容与历史记录保留，可复核后恢复。' : action==='restore' ? '恢复原有作品的公开展示，不改写内容或补造评分。' : action==='approve' ? '通过后发布并冻结版本定义，后续修改需创建新版本。' : '说明需要修改的地方，作者可修改后重新送审。' }}</p>
          <div class="form-field"><label for="content-note">操作原因{{ action==='approve' ? '（选填）' : '（必填）' }}</label><textarea id="content-note" v-model="note" rows="3" maxlength="2000" :disabled="saving" :required="action!=='approve'"></textarea></div>
          <p v-if="mutationError" class="notice seal">{{ describeError(mutationError) }}</p>
          <div class="content-buttons"><button class="btn" type="button" :disabled="saving" @click="action=null">取消操作</button><button class="btn seal" type="submit" :disabled="saving">{{ saving ? '保存中…' : `确认${labels[action]}` }}</button></div>
        </form>
        <div v-if="nextItem" class="notice next-todo">
          <span>已完成一项，下一项待办：【{{ workbenchKindLabel(nextItem.kind) }}】</span>
          <RouterLink v-if="nextItem.href" class="btn seal sm" :to="nextItem.href">处理下一项：{{ nextItem.title }}</RouterLink>
          <button class="linklike" type="button" @click="nextItem=null">稍后</button>
        </div>
        <p v-else-if="todoCleared" class="notice">待办已清空，没有更多待处理事项。</p>
        <details v-if="history.length" class="fold"><summary>最近操作记录（{{ history.length }} 条）</summary><div class="fold-body"><div v-for="(h,i) in history" :key="i" class="content-event"><b>{{ eventLabels[h.action ?? ''] ?? h.action }}</b> · {{ h.actorName }} · {{ formatDateTime(h.createdAt) }}<p>{{ h.note || '未填写备注' }}</p></div></div></details>
      </template>
      <template #foot><button class="btn" :disabled="saving" @click="close">关闭详情</button></template>
    </BDialog>
  </AdminLayout></BPage>
</template>

<style scoped>
h1 { font-family:var(--serif);font-size:var(--text-section-title);margin-bottom:10px; }
h2 { font-family:var(--serif);font-size:var(--text-card-title);margin-bottom:8px;overflow-wrap:anywhere; }
h3 { font-family:var(--serif);margin:16px 0 8px; }
.content-counts,.content-buttons,.content-meta { display:flex;flex-wrap:wrap;gap:10px;align-items:center;margin:16px 0; }
.content-filters { display:flex;flex-wrap:wrap;gap:12px;align-items:end;margin:18px 0; }
.content-filters .form-field { flex:1 1 180px;margin:0;min-width:0; }
.content-filters .form-field:first-child { flex:3 1 250px; }
.content-filters input,.content-filters select,textarea { width:100%;min-width:0; }
.content-prompt { max-height:360px;overflow:auto;padding:14px;border:1px solid var(--hairline); }
.content-rule { display:flex;flex-wrap:wrap;gap:4px 8px;margin:6px 0;overflow-wrap:anywhere; }
.content-action { margin:18px 0;padding:16px;border:1px solid var(--hairline-dark);background:var(--paper); }
.content-event { padding:10px 0;border-bottom:1px solid var(--hairline);overflow-wrap:anywhere; }
.content-meta,.content-event { font-size:var(--text-small); }
.next-todo { display:flex;flex-wrap:wrap;gap:8px 12px;align-items:center; }
</style>
