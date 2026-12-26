<script setup lang="ts">
/**
 * 研究证据区：GET /submissions/{id}/evidence 的展示 + 发布后一次性提交。
 * 规则（手册§5）：FIXED_MATERIAL 的 resourceId 只能选该基准固定资源；LIVE_WEB 需 URL+accessedAt+quotation；
 * claim.sourceIds 必须引用已声明来源；证据不可覆盖，已存在则只读。引用核查记录展示 current/supersedesId 继承。
 */
import { computed, reactive, ref, watch } from 'vue';
import { ApiError } from '@/lib/client';
import { submitEvidence } from '@/lib/api/evidence';
import { useAuthStore } from '@/stores/auth';
import { useToastStore } from '@/stores/toast';
import type { EvidenceInput, EvidenceView, SubmissionView, VersionView } from '@/lib/types';
import { formatDateTime, shortHash } from '@/lib/format';
import { BLedgerTable } from '@/components/bureau';

const props = defineProps<{
  submission: SubmissionView;
  version: VersionView;
  /** null = 已确认无证据；undefined = 未加载。 */
  evidence?: EvidenceView | null;
}>();

const emit = defineEmits<{ (e: 'sealed'): void }>();

const auth = useAuthStore();
const toast = useToastStore();

const TRACK_LABELS: Record<string, string> = {
  FIXED_MATERIAL: 'FIXED_MATERIAL · 固定材料',
  LIVE_WEB: 'LIVE_WEB · 联网分轨',
};
const VERDICT_LABELS: Record<string, string> = {
  SUPPORTED: '成立',
  CONTRADICTED: '相悖',
  UNVERIFIABLE: '无法核验',
  SOURCE_UNAVAILABLE: '来源不可得',
};

/** 发布后本人可提交一次；前端无法确知 owner，403 时给友好提示。 */
const canSubmit = computed(
  () =>
    auth.isAuthenticated &&
    props.submission.status === 'SEALED' &&
    props.version.spec?.category === 'RESEARCH' &&
    props.evidence === null,
);

/* ---- 提交表单 ---- */
interface SourceDraft {
  id: string;
  title: string;
  url: string;
  resourceId: string;
  accessedAt: string; // datetime-local
  quotation: string;
}
interface ClaimDraft {
  id: string;
  statement: string;
  sourceIds: string[];
  reasoning: string;
}

const formOpen = ref(false);
const submitting = ref(false);
const fixedResourceIds = computed(() => props.version.spec?.resourceIds ?? []);
const form = reactive({
  // 后端要求分轨与版本公开网络规则一致
  track: (props.version.spec?.permissions.network ? 'LIVE_WEB' : 'FIXED_MATERIAL') as EvidenceInput['track'],
  sources: [] as SourceDraft[],
  claims: [] as ClaimDraft[],
});

function addSource(): void {
  form.sources.push({ id: '', title: '', url: '', resourceId: '', accessedAt: '', quotation: '' });
}
function removeSource(i: number): void {
  form.sources.splice(i, 1);
}
function addClaim(): void {
  form.claims.push({ id: '', statement: '', sourceIds: [], reasoning: '' });
}
function removeClaim(i: number): void {
  form.claims.splice(i, 1);
}

const ID_RE = /^[a-z][a-z0-9_]{0,39}$/;

/** 校验错误汇总：一次列出全部问题，内联展示于提交按钮上方；编辑任一字段即清除。 */
const formErrors = ref<string[]>([]);

watch(form, () => { if (formErrors.value.length) formErrors.value = []; }, { deep: true });

function validate(): string[] {
  const errs: string[] = [];
  if (!form.sources.length) errs.push('至少声明一条来源');
  if (!form.claims.length) errs.push('至少声明一条结论');
  const ids = new Set<string>();
  for (const s of form.sources) {
    if (!ID_RE.test(s.id)) errs.push(`来源编号「${s.id}」须为 1–40 位小写字母/数字/下划线，字母开头`);
    else if (ids.has(s.id)) errs.push(`来源编号重复：${s.id}`);
    ids.add(s.id);
    if (!s.title.trim()) errs.push(`来源 ${s.id} 缺标题`);
    if (!s.quotation.trim()) errs.push(`来源 ${s.id} 缺原文摘录`);
    if (form.track === 'FIXED_MATERIAL') {
      if (!fixedResourceIds.value.includes(s.resourceId)) errs.push(`来源 ${s.id} 的固定材料须选自本基准固定资源`);
      if (s.url.trim()) errs.push(`固定材料来源 ${s.id} 不得填写外部 URL`);
    } else {
      if (!/^https?:\/\//i.test(s.url.trim())) errs.push(`联网来源 ${s.id} 需要 HTTP(S) URL`);
      if (!s.accessedAt) errs.push(`联网来源 ${s.id} 需要访问时间`);
      if (s.resourceId) errs.push(`联网来源 ${s.id} 不得引用固定材料`);
    }
  }
  const cids = new Set<string>();
  for (const c of form.claims) {
    if (!ID_RE.test(c.id)) errs.push(`结论编号「${c.id}」格式不合`);
    else if (cids.has(c.id)) errs.push(`结论编号重复：${c.id}`);
    cids.add(c.id);
    if (!c.statement.trim() || !c.reasoning.trim()) errs.push(`结论 ${c.id} 缺陈述或推理`);
    if (!c.sourceIds.length) errs.push(`结论 ${c.id} 须至少引用一条已声明来源`);
    for (const sid of c.sourceIds) if (!ids.has(sid)) errs.push(`结论 ${c.id} 引用了未声明的来源 ${sid}`);
  }
  return errs;
}

async function submit(): Promise<void> {
  formErrors.value = validate();
  if (formErrors.value.length) return;
  submitting.value = true;
  try {
    const body: EvidenceInput = {
      track: form.track,
      sources: form.sources.map((s) =>
        form.track === 'FIXED_MATERIAL'
          ? { id: s.id, title: s.title.trim(), resourceId: s.resourceId, quotation: s.quotation }
          : {
              id: s.id,
              title: s.title.trim(),
              url: s.url.trim(),
              accessedAt: new Date(s.accessedAt).toISOString(),
              quotation: s.quotation,
            },
      ),
      claims: form.claims.map((c) => ({
        id: c.id,
        statement: c.statement,
        sourceIds: [...c.sourceIds],
        reasoning: c.reasoning,
      })),
    };
    await submitEvidence(props.submission.id ?? '', body);
    toast.ok('证据已提交，不可覆盖');
    formOpen.value = false;
    emit('sealed');
  } catch (e) {
    if (e instanceof ApiError && e.isForbidden) {
      toast.push('error', '仅作品作者可提交证据（服务器已拒绝本次提交）', e.requestId);
    } else {
      toast.error(e, '证据提交失败');
    }
  } finally {
    submitting.value = false;
  }
}

/* ---- 核查记录：current 在前，历史记录保留 ---- */
const checksBySource = computed(() => {
  const checks = props.evidence?.checks ?? [];
  const map = new Map<string, typeof checks>();
  for (const c of checks) {
    const key = c.sourceId ?? '';
    map.set(key, [...(map.get(key) ?? []), c]);
  }
  return map;
});
</script>

<template>
  <div>
    <!-- 已有证据：只读展示 -->
    <template v-if="evidence">
      <div class="aside-block" style="background:var(--card)">
        <h4>证据提交</h4>
        <div class="kv"><span class="k">分轨</span><span class="v">{{ TRACK_LABELS[evidence.track ?? ''] ?? evidence.track }}</span></div>
        <div class="kv"><span class="k">绑定内容哈希</span><span class="v">{{ shortHash(evidence.contentHash) }}</span></div>
        <div class="kv"><span class="k">提交时间</span><span class="v">{{ formatDateTime(evidence.createdAt) }}</span></div>
      </div>

      <div class="catalogue-rule"><span class="label">引用来源</span><div class="line"></div></div>
      <BLedgerTable>
        <template #head>
          <tr><th>编号</th><th>标题</th><th>出处</th><th>摘录</th></tr>
        </template>
        <tr v-for="s in evidence.sources ?? []" :key="s.id">
          <td><code>{{ s.id }}</code></td>
          <td>{{ s.title }}</td>
          <td>
            <a v-if="s.url" :href="s.url" target="_blank" rel="noreferrer noopener" class="mono" style="font-size:var(--text-meta)">{{ s.url }}</a>
            <span v-else-if="s.resourceId" class="prov">固定材料 · {{ s.resourceId }}</span>
            <div v-if="s.accessedAt" class="prov">访问于 {{ formatDateTime(s.accessedAt) }}</div>
          </td>
          <td style="max-width:320px"><span style="white-space:pre-wrap">{{ s.quotation }}</span></td>
        </tr>
      </BLedgerTable>

      <!-- 引用核查记录 -->
      <div class="catalogue-rule"><span class="label">引用核查</span><div class="line"></div></div>
      <div v-if="!(evidence.checks ?? []).length" class="empty-plate"><div class="t">暂无数据</div>尚无引用核查记录；核查由获授权的评审人提交。</div>
      <template v-for="[sid, list] in checksBySource" :key="sid">
        <div class="aside-block" style="background:var(--card)">
          <h4>来源 {{ sid }}</h4>
          <div v-for="c in list" :key="c.id" class="kv" :style="c.current ? '' : 'opacity:.6'">
            <span class="k">
              {{ VERDICT_LABELS[c.verdict ?? ''] ?? c.verdict }}
              <span v-if="c.current" class="stamp ok" style="margin-left:6px">当前有效</span>
              <span v-else class="stamp draft" style="margin-left:6px">历史记录</span>
            </span>
            <span class="v" style="text-align:left;max-width:60%;white-space:pre-wrap">{{ c.evidence }}</span>
          </div>
        </div>
      </template>
      <p class="prov">核查记录以 current 为最新意见；旧记录经 supersedesId 继承保留，不作删除。</p>
    </template>

    <!-- 无证据 -->
    <div v-else-if="evidence === null" class="empty-plate">
      <div class="t">暂无数据</div>
      此作品尚未提交研究证据。证据提交后不可覆盖，修订报告须新建作品。
    </div>

    <!-- 提交入口 -->
    <div v-if="canSubmit" style="margin-top:14px">
      <button v-if="!formOpen" class="btn seal" @click="((formOpen = true), form.sources.length || addSource(), form.claims.length || addClaim())">
        提交研究证据（仅一次）
      </button>

      <div v-else class="form-block" style="max-width:720px">
        <h2>提交证据</h2>
        <div class="notice">提交后绑定本作品 contentHash，<b>不可覆盖</b>；仅作品作者可提交一次。</div>

        <div class="form-field">
          <label>分轨（须与基准公开网络规则一致）</label>
          <select v-model="form.track" disabled>
            <option value="FIXED_MATERIAL">FIXED_MATERIAL · 固定材料</option>
            <option value="LIVE_WEB">LIVE_WEB · 联网分轨</option>
          </select>
          <p class="hint">本基准{{ version.spec?.permissions.network ? '允许联网，证据须走联网分轨' : '不允许联网，证据只能引用固定材料' }}。</p>
        </div>

        <div class="catalogue-rule"><span class="label">来源</span><div class="line"></div></div>
        <div v-for="(s, i) in form.sources" :key="i" class="aside-block" style="background:var(--card)">
          <h4>来源 {{ i + 1 }} <button type="button" class="linklike" style="float:right" @click="removeSource(i)">移除</button></h4>
          <div class="form-field"><label>编号（小写字母开头，如 paper_a）</label><input v-model="s.id" placeholder="paper_a"></div>
          <div class="form-field"><label>标题</label><input v-model="s.title"></div>
          <template v-if="form.track === 'FIXED_MATERIAL'">
            <div class="form-field">
              <label>固定材料（选自本基准资源）</label>
              <select v-model="s.resourceId">
                <option value="" disabled>选择资源</option>
                <option v-for="rid in fixedResourceIds" :key="rid" :value="rid">{{ rid }}</option>
              </select>
            </div>
          </template>
          <template v-else>
            <div class="form-field"><label>URL（HTTP/S）</label><input v-model="s.url" placeholder="https://…"></div>
            <div class="form-field"><label>访问时间</label><input v-model="s.accessedAt" type="datetime-local"></div>
          </template>
          <div class="form-field"><label>原文摘录</label><textarea v-model="s.quotation" rows="3"></textarea></div>
        </div>
        <button class="btn" @click="addSource">+ 增列来源</button>

        <div class="catalogue-rule"><span class="label">结论</span><div class="line"></div></div>
        <div v-for="(c, i) in form.claims" :key="i" class="aside-block" style="background:var(--card)">
          <h4>结论 {{ i + 1 }} <button type="button" class="linklike" style="float:right" @click="removeClaim(i)">移除</button></h4>
          <div class="form-field"><label>编号</label><input v-model="c.id" placeholder="claim_1"></div>
          <div class="form-field"><label>陈述</label><textarea v-model="c.statement" rows="2"></textarea></div>
          <div class="form-field">
            <label>引用来源（须为已声明编号）</label>
            <div class="drawer-filters" style="margin-bottom:0">
              <label v-for="s in form.sources" :key="s.id" class="tab-chip" style="cursor:pointer">
                <input type="checkbox" :value="s.id" v-model="c.sourceIds" :disabled="!s.id"> {{ s.id || '（未命名）' }}
              </label>
            </div>
          </div>
          <div class="form-field"><label>推理</label><textarea v-model="c.reasoning" rows="2"></textarea></div>
        </div>
        <button class="btn" @click="addClaim">+ 增列结论</button>

        <div v-if="formErrors.length" class="notice seal" style="margin-top:18px">
          证据表单未通过校验：
          <ul style="margin:6px 0 0;padding-left:20px">
            <li v-for="(e, i) in formErrors" :key="i">{{ e }}</li>
          </ul>
        </div>
        <div style="margin-top:18px;display:flex;gap:10px">
          <button class="btn seal" :disabled="submitting" @click="submit">{{ submitting ? '提交中…' : '提交（不可撤销）' }}</button>
          <button class="btn" :disabled="submitting" @click="formOpen = false">取消</button>
        </div>
      </div>
    </div>
  </div>
</template>
