<script setup lang="ts">
/**
 * 模型档案（/models/:id）。数据源全部来自公开 API：
 * - GET /model-identities/{id}           身份详情（MERGED + canonicalId 时 replace 跳转并保留 query）
 * - GET /model-identities/{id}/profile   配置选项 + 选定配置的榜单子集 + 固定批次
 * - GET /model-identities/{id}/results   实时全结果（按版本分页，保留全榜名次）
 * - GET /model-identities/{id}/artifacts 产物清单（链接原作品页）
 *
 * 布局：左六轴雷达（原生 SVG，缺轴不取点不闭合填充）/ 右综合分·覆盖·样本面板，下面分项表。
 * 雷达刻度 0–100；GLOBAL 六维等权、SUITE 基准集分、VERSION 单题分均由服务端计算，页面不伪造成绩。
 */
import { computed, onUnmounted, ref, watch } from 'vue';
import { useRoute, useRouter } from 'vue-router';
import { ApiError } from '@/lib/client';
import { createRequestGate } from '@/lib/reqseq';
import { setDetailHead } from '@/lib/seo';
import {
  getModelIdentity,
  getModelProfile,
  listModelArtifacts,
  listModelResults,
  type ModelArtifactPage,
  type ModelIdentityView,
  type ModelProfile,
  type ModelVersionResultPage,
} from '@/lib/api/modelIdentities';
import type { RankingBoard, RankingSnapshot } from '@/lib/types';
import { DOMAIN_META, declared, type DomainKey } from '@/lib/labels';
import { formatDateTime, shortId } from '@/lib/format';
import { BOdometer, BEmptyPlate, BErrorPlate, BFacts, BLedgerTable, BLoadingPlate, BMeter, BPage, BPageHeader, BPager, BSegmented, BStamp, BTabs } from '@/components/bureau';
import DomainRadar from '@/components/DomainRadar.vue';
import ModelLiveStanding from '@/components/live/ModelLiveStanding.vue';
import type { LiveMetric, LiveSource } from '@/lib/api/liveRankings';
import { isMetric, isSource } from '@/lib/live-ranking';

type Track = 'COMMUNITY' | 'PLATFORM';
type Scope = 'GLOBAL' | 'SUITE' | 'VERSION';

const route = useRoute();
const router = useRouter();

const modelId = computed(() => String(route.params.id ?? ''));
const track = computed<Track>(() => (route.query.track === 'PLATFORM' ? 'PLATFORM' : 'COMMUNITY'));
const scope = computed<Scope>(() =>
  route.query.scope === 'SUITE' || route.query.scope === 'VERSION' ? route.query.scope : 'GLOBAL',
);
const contextId = computed(() => String(route.query.contextId ?? ''));
const configuration = computed(() => String(route.query.configuration ?? ''));
/* 实时总榜口径（仅实时面板使用，不触发历史面板重读） */
const liveMetric = computed<LiveMetric>(() => (isMetric(route.query.metric) ? route.query.metric : 'PREFERENCE'));
const liveSource = computed<LiveSource>(() => (isSource(route.query.source) ? route.query.source : 'ALL'));
/* 无榜单上下文的 GLOBAL 视图：历史批次面板默认折叠，实时总榜位置在前 */
const historyFolded = computed(() => scope.value === 'GLOBAL' && !contextId.value);
const historyOpen = ref(false);

/* ---- 身份详情（MERGED 跳转到正身，保留 query） ---- */
const model = ref<ModelIdentityView | null>(null);
const modelLoading = ref(true);
const modelError = ref<ApiError | null>(null);
const modelGate = createRequestGate();

/* ---- 档案（配置 + 榜单子集） ---- */
const profile = ref<ModelProfile | null>(null);
const profileLoading = ref(false);
const profileError = ref<ApiError | null>(null);
const profileGate = createRequestGate();

/* ---- 实时结果与产物 ---- */
const results = ref<ModelVersionResultPage | null>(null);
const resultsLoading = ref(false);
const resultsError = ref<ApiError | null>(null);
const resultsGate = createRequestGate();
const resultsPage = ref(0);
const resultsCategory = ref('');

const artifacts = ref<ModelArtifactPage | null>(null);
const artifactsLoading = ref(false);
const artifactsError = ref<ApiError | null>(null);
const artifactsGate = createRequestGate();
const artifactsPage = ref(0);
const artifactsCategory = ref('');
const artifactsVersion = computed(() => String(route.query.artifactVersion ?? '')); 

const PAGE_SIZE = 20;

onUnmounted(() => {
  modelGate.invalidate();
  profileGate.invalidate();
  resultsGate.invalidate();
  artifactsGate.invalidate();
});

async function loadModel(): Promise<void> {
  const seq = modelGate.next();
  const id = modelId.value;
  modelLoading.value = true;
  modelError.value = null;
  model.value = null;
  try {
    const m = (await getModelIdentity(id)) ?? null;
    if (!modelGate.isCurrent(seq) || modelId.value !== id) return;
    if (m?.status === 'MERGED' && m.canonicalId) {
      /* 合并旧 id：replace 到正身并保留 track/scope 等 query */
      void router.replace({ name: 'model-detail', params: { id: m.canonicalId }, query: route.query });
      return;
    }
    model.value = m;
    /* 异步数据到达后用实际模型名更新文档头 */
    if (m?.displayName) setDetailHead(m.displayName, `模型档案 ${m.displayName}：公开成绩与评测足迹。`);
  } catch (e) {
    if (!modelGate.isCurrent(seq) || modelId.value !== id) return;
    modelError.value = e instanceof ApiError ? e : new ApiError(0, 'NETWORK', '暂时无法连接服务，请稍后重试。');
  } finally {
    if (modelGate.isCurrent(seq) && modelId.value === id) modelLoading.value = false;
  }
}

/** SUITE/VERSION 必须有 contextId（榜单行点击总会携带）；缺上下文时不打 400，展示提示。 */
const contextMissing = computed(() => scope.value !== 'GLOBAL' && !contextId.value);

async function loadProfile(): Promise<void> {
  const seq = profileGate.next();
  const id = modelId.value;
  profileLoading.value = true;
  profileError.value = null;
  profile.value = null;
  if (contextMissing.value) {
    profileLoading.value = false;
    return;
  }
  try {
    const p = await getModelProfile(id, {
      track: track.value,
      configuration: configuration.value || undefined,
      scope: scope.value,
      contextId: contextId.value || undefined,
    });
    if (!profileGate.isCurrent(seq) || modelId.value !== id) return;
    profile.value = p ?? null;
  } catch (e) {
    if (!profileGate.isCurrent(seq) || modelId.value !== id) return;
    profileError.value = e instanceof ApiError ? e : new ApiError(0, 'NETWORK', '暂时无法连接服务，请稍后重试。');
  } finally {
    if (profileGate.isCurrent(seq) && modelId.value === id) profileLoading.value = false;
  }
}

async function loadResults(): Promise<void> {
  const seq = resultsGate.next();
  const id = modelId.value;
  resultsLoading.value = true;
  resultsError.value = null;
  try {
    const r = await listModelResults(id, {
      track: track.value,
      configuration: configuration.value || undefined,
      category: resultsCategory.value || undefined,
      page: resultsPage.value,
      size: PAGE_SIZE,
    });
    if (!resultsGate.isCurrent(seq) || modelId.value !== id) return;
    results.value = r ?? null;
  } catch (e) {
    if (!resultsGate.isCurrent(seq) || modelId.value !== id) return;
    resultsError.value = e instanceof ApiError ? e : new ApiError(0, 'NETWORK', '暂时无法连接服务，请稍后重试。');
    results.value = null;
  } finally {
    if (resultsGate.isCurrent(seq) && modelId.value === id) resultsLoading.value = false;
  }
}

async function loadArtifacts(): Promise<void> {
  const seq = artifactsGate.next();
  const id = modelId.value;
  artifactsLoading.value = true;
  artifactsError.value = null;
  try {
    const a = await listModelArtifacts(id, {
      track: track.value,
      configuration: configuration.value || undefined,
      versionId: artifactsVersion.value || undefined,
      category: artifactsCategory.value || undefined,
      page: artifactsPage.value,
      size: PAGE_SIZE,
    });
    if (!artifactsGate.isCurrent(seq) || modelId.value !== id) return;
    artifacts.value = a ?? null;
  } catch (e) {
    if (!artifactsGate.isCurrent(seq) || modelId.value !== id) return;
    artifactsError.value = e instanceof ApiError ? e : new ApiError(0, 'NETWORK', '暂时无法连接服务，请稍后重试。');
    artifacts.value = null;
  } finally {
    if (artifactsGate.isCurrent(seq) && modelId.value === id) artifactsLoading.value = false;
  }
}

/* ---- query 同步：切换来源/配置写回地址栏，便于分享 ---- */
function replaceQuery(patch: Record<string, string | undefined>): void {
  void router.replace({
    name: 'model-detail',
    params: { id: modelId.value },
    query: {
      track: track.value,
      scope: scope.value,
      ...(contextId.value ? { contextId: contextId.value } : {}),
      ...(configuration.value ? { configuration: configuration.value } : {}),
      ...(liveMetric.value !== 'PREFERENCE' ? { metric: liveMetric.value } : {}),
      ...(liveSource.value !== 'ALL' ? { source: liveSource.value } : {}),
      ...patch,
    },
  });
}

function setTrack(t: string): void {
  if (t === track.value) return;
  /* 配置键按来源计算，切换来源时清除旧选择 */
  replaceQuery({ track: t, configuration: undefined });
}
function setConfiguration(key: string): void {
  replaceQuery({ configuration: key || undefined });
}

/* 主数据：路由参数与 query 变化即重载（过期响应由请求闸丢弃） */
watch(
  () => [modelId.value, track.value, scope.value, contextId.value, configuration.value] as const,
  () => {
    void loadModel();
    void loadProfile();
    resultsPage.value = 0;
    artifactsPage.value = 0;
    void loadResults();
    void loadArtifacts();
  },
  { immediate: true },
);
watch(resultsPage, () => void loadResults());
watch(resultsCategory, () => {
  resultsPage.value = 0;
  void loadResults();
});
watch(artifactsPage, () => void loadArtifacts());
watch([artifactsCategory, artifactsVersion], () => { artifactsPage.value = 0; void loadArtifacts(); });
function viewWorks(versionId: string): void {
  void router.push({ name: 'model-detail', params: { id: modelId.value }, query: { ...route.query, artifactVersion: versionId }, hash: '#model-works' });
}
function allWorks(): void {
  artifactsCategory.value = '';
  void router.replace({ name: 'model-detail', params: { id: modelId.value }, query: { ...route.query, artifactVersion: undefined }, hash: '#model-works' });
}

/* ---- 派生展示 ---- */
const board = computed<RankingBoard | null>(() => profile.value?.board ?? null);
const snapshot = computed<RankingSnapshot | null>(() => profile.value?.snapshot ?? null);
const configurations = computed(() => profile.value?.configurations ?? []);
const selectedConfiguration = computed(() => profile.value?.selectedConfiguration ?? null);
/** 多配置未选时不默选：entries 为空，由用户显式选择。 */
const needsConfigurationChoice = computed(
  () => configurations.value.length > 1 && !selectedConfiguration.value,
);
const entry = computed(() => board.value?.entries?.[0] ?? null);

const configLabel = (c: NonNullable<ModelProfile['configurations']>[number]) =>
  `${c.provider ?? '—'} · ${c.harness ?? '—'} ${c.harnessVersion ?? ''} · 尝试 ${c.attempts ?? '—'} 次 · ${declared(c.networkUsed, '联网', '未联网')}${c.reasoningEffort ? ` · 推理强度 ${c.reasoningEffort}` : ''}`;

const MODEL_STAMPS: Record<string, { variant: 'ok' | 'pending' | 'draft'; text: string }> = {
  CONFIRMED: { variant: 'ok', text: '已归名确认' },
  PENDING: { variant: 'pending', text: '待归名确认' },
};
const modelStamp = computed(() => MODEL_STAMPS[model.value?.status ?? ''] ?? { variant: 'draft' as const, text: model.value?.status ?? '未知' });

const PART_STATUS: Record<string, string> = {
  RANKED: '已达标',
  CANDIDATE: '候选 · 样本或领域未达标',
  MISSING: '未测',
  AWAITING_SCORE: '待评分',
  INSUFFICIENT_SAMPLES: '样本不足',
  DISCONNECTED: '缺少跨组对比',
  UNCONFIRMED_MODEL: '模型身份未确认',
};
const partStatus = (s?: string) => PART_STATUS[s ?? ''] ?? s ?? '—';

const TRACK_OPTIONS = [{ value: 'COMMUNITY', label: '社区提交' }, { value: 'PLATFORM', label: '平台受控运行' }];

const SCOPE_LABELS: Record<Scope, string> = {
  GLOBAL: '全站总榜 · 历史固定批次',
  SUITE: '基准集榜 · 基准集分',
  VERSION: '单题榜 · 单题分',
};

const coverageText = computed(() => `${Math.round((entry.value?.coverage ?? 0) * 100)}%`);
const rankedParts = computed(() => entry.value?.parts?.filter((p) => p.status === 'RANKED') ?? []);
const samplesTotal = computed(() => rankedParts.value.reduce((sum, p) => sum + (p.samples ?? 0), 0));

const domains = computed(() => entry.value?.domains ?? []);
const domainMeta = (c?: string) => DOMAIN_META[(c ?? '') as DomainKey]?.bureau ?? c ?? '—';

const CATEGORY_TABS = [{ key: '', label: '全部领域' }, ...Object.values(DOMAIN_META).map((d) => ({ key: d.code, label: d.bureau }))];

const resultsItems = computed(() => results.value?.items ?? []);
const resultsHasMore = computed(() => resultsPage.value + 1 < (results.value?.totalPages ?? 0));
const artifactsItems = computed(() => artifacts.value?.items ?? []);
const artifactsHasMore = computed(() => artifactsPage.value + 1 < (artifacts.value?.totalPages ?? 0));
</script>

<template>
  <BPage>
    <BLoadingPlate v-if="modelLoading" shape="lines" :count="5" label="正在读取模型档案" />

    <BErrorPlate v-else-if="modelError" :error="modelError" not-found-text="模型身份不存在或不可公开访问。" @retry="loadModel">
      <template #actions><RouterLink class="btn" :to="{ name: 'models' }">返回模型目录</RouterLink></template>
    </BErrorPlate>

    <template v-else-if="model">
      <!-- 分区容器：≤760px 纵向重排（成绩在前、技术注记殿后） -->
      <div class="mflow">
        <div class="msec msec-head">
          <BPageHeader :crumbs="[{ label: '模型目录', to: { name: 'models' } }, { label: model.displayName ?? '模型档案' }]" :title="model.displayName ?? ''">
            <template #actions><a class="btn seal" href="#model-works">查看作品（{{ artifacts?.totalElements ?? '…' }} 份）</a></template>
            <template #eyebrow><span>模型档案 · {{ shortId(model.id) }}</span><BStamp :variant="modelStamp.variant" :text="modelStamp.text" /></template>
            <template #meta>
              <BFacts layout="inline" :items="[
                { k: '厂商', v: model.manufacturer || null },
                { k: '修订', v: model.revision || null, mono: true },
                { k: '变体', v: model.variant || null },
              ]" />
              <a v-if="model.sourceUrl" class="src-link" :href="model.sourceUrl" target="_blank" rel="noopener noreferrer">来源 ↗</a>
            </template>
          </BPageHeader>
          <div v-if="model.status === 'PENDING'" class="notice">
            此身份来自社区声明，待管理员归名确认；社区身份未核验，分数不证明模型来源。
          </div>
        </div>

        <div class="msec msec-meta">
          <p v-if="model.description" class="desc">{{ model.description }}</p>
          <p class="prov" style="max-width:720px">
            归名确认仅把社区声明的模型名称归并为同一身份，不代表平台核验了社区作品是否真的调用了该模型；已确认模型同样如此。
          </p>
        </div>

        <!-- 实时总榜位置（无特定榜单上下文时） -->
        <div v-if="scope === 'GLOBAL'" class="msec msec-live">
          <ModelLiveStanding
            :model-id="model.id ?? modelId"
            :track="track"
            :metric="liveMetric"
            :source="liveSource"
            @update:metric="replaceQuery({ metric: $event === 'PREFERENCE' ? undefined : $event })"
            @update:source="replaceQuery({ source: $event === 'ALL' ? undefined : $event })"
            @update:track="setTrack($event)"
          />
        </div>

        <!-- 成绩面板（单题 / 基准集上下文，或历史固定批次） -->
        <section class="msec msec-panel" aria-labelledby="panel-title">
          <div class="panel-bar">
            <h2 id="panel-title" class="section-title">{{ scope === 'GLOBAL' ? '历史批次成绩' : '成绩面板' }}</h2>
            <BSegmented :model-value="track" :options="TRACK_OPTIONS" label="成绩来源" size="sm" @update:model-value="setTrack" />
            <span class="prov">{{ SCOPE_LABELS[scope] }}<template v-if="snapshot"> · {{ snapshot.title }} · {{ formatDateTime(snapshot.createdAt) }}</template></span>
            <button v-if="historyFolded" type="button" class="btn sm ghost" :aria-expanded="historyOpen" aria-controls="history-panel-body" @click="historyOpen = !historyOpen">{{ historyOpen ? '收起' : '展开历史批次成绩' }}</button>
          </div>
          <p v-if="historyFolded && !historyOpen" class="prov">管理员此前手动发布的固定批次快照；不随新投票变化，也不是实时名次。</p>

          <div id="history-panel-body" class="history-body" :hidden="historyFolded && !historyOpen">
          <div v-if="contextMissing" class="notice">
            此视图需要榜单上下文（由排行榜的模型链接进入）。请从排行榜或基准集页打开模型档案。
          </div>

          <BLoadingPlate v-else-if="profileLoading" shape="block" label="正在读取成绩面板" />
          <BErrorPlate v-else-if="profileError" :error="profileError" title="成绩面板加载失败" @retry="loadProfile" />

          <template v-else-if="profile">
            <div v-if="configurations.length > 0" class="form-field config-field">
              <label for="profile-config">运行配置（来源 / Agent / 版本 / 次数 / 联网）</label>
              <select id="profile-config" :value="selectedConfiguration ?? ''" @change="setConfiguration(($event.target as HTMLSelectElement).value)">
                <option v-if="needsConfigurationChoice" value="" disabled>请选择要查看的运行配置</option>
                <option v-for="c in configurations" :key="c.key" :value="c.key">{{ configLabel(c) }}</option>
              </select>
            </div>
            <div v-if="needsConfigurationChoice" class="notice">
              此模型在此来源下有 {{ configurations.length }} 种运行配置；请选择一项查看对应成绩，不默认拼合各配置的最佳结果。
            </div>
            <div v-else-if="board && !board.valid" class="notice seal">
              本批次成绩已停止展示：{{ board.explanation || '请查阅更新的榜单批次。' }}
            </div>

            <template v-else-if="board">
              <BEmptyPlate v-if="!entry" title="尚无公开成绩">
                该模型在当前榜单范围与配置下尚无公开成绩；完成评测并达到样本要求后显示。
              </BEmptyPlate>

              <template v-else>
                <div class="profile-grid">
                  <div class="panel score-panel">
                    <h3 class="panel-title">综合</h3>
                    <div class="score-line">
                      <span class="score-big serif"><BOdometer :value="entry.score ?? null" :decimals="2" /></span>
                      <span class="prov">/ 100</span>
                    </div>
                    <BMeter :value="entry.score ?? null" :show-value="false" label="综合分" />
                    <div class="score-facts">
                      <BFacts :items="[
                        { k: '名次', v: entry.rank ?? '候选（未达标）', mono: true },
                        { k: '覆盖率', v: coverageText, mono: true },
                        { k: '达标测试', v: `${rankedParts.length} / ${entry.parts?.length ?? 0}`, mono: true },
                        { k: '有效样本', v: samplesTotal, mono: true },
                        { k: '状态', v: partStatus(entry.status) },
                      ]" />
                    </div>
                    <p class="prov" style="margin-top:10px">每项最低样本：{{ board.minimumSamples }}；成绩来自{{ track === 'COMMUNITY' ? '社区提交（上传者声明，未核验）' : '平台受控运行' }}。</p>
                  </div>
                  <div class="panel radar-block">
                    <h3 class="panel-title">各领域能力</h3>
                    <DomainRadar :domains="domains" />
                    <p class="prov" style="margin-top:8px">
                      刻度 0–100；未测领域不取点、不计零分。
                      {{ scope === 'GLOBAL' ? '总榜按已纳入的领域等权。' : scope === 'SUITE' ? '基准集按成员权重汇总。' : '单题分。' }}
                    </p>
                  </div>
                </div>

                <ul v-if="domains.length" class="domain-bars">
                  <li v-for="d in domains" :key="d.category">
                    <span class="db-name">{{ domainMeta(d.category) }}</span>
                    <BMeter :value="d.score ?? null" size="sm" :label="`${domainMeta(d.category)} 得分`" />
                    <span class="prov">{{ d.covered ?? 0 }} / {{ d.total ?? 0 }}<template v-if="d.score == null && (d.total ?? 0) > 0"> · 未达标</template></span>
                  </li>
                </ul>
              </template>
            </template>
          </template>
          </div>
        </section>

        <!-- 常用名称（别名） -->
        <section v-if="profile?.aliases?.length" class="msec msec-alias">
          <h2 class="section-title">常用名称</h2>
          <p class="alias-row">
            <span v-for="a in profile.aliases" :key="a.id" class="alias-chip">{{ a.alias }}<small v-if="a.scope"> · {{ a.scope }}</small></span>
          </p>
        </section>

        <!-- 各基准成绩（实时，与固定批次的成绩面板分开展示） -->
        <section class="msec msec-runs">
          <h2 class="section-title">各基准成绩 <span class="prov">实时 · 原榜名次</span></h2>
          <p class="prov" style="margin-bottom:12px">按版本列出该模型的全部公开结果，名次为原榜名次（不重新排列）；与上方实时总榜位置、历史批次成绩分区展示。</p>
          <BTabs :tabs="CATEGORY_TABS" :model-value="resultsCategory" label="按领域筛选成绩" @update:model-value="resultsCategory = $event" />
          <BLoadingPlate v-if="resultsLoading" shape="rows" :count="3" label="正在读取结果" />
          <BErrorPlate v-else-if="resultsError" :error="resultsError" title="结果加载失败" @retry="loadResults" />
          <BEmptyPlate v-else-if="resultsItems.length === 0" title="尚无公开结果">
            该模型在当前来源与筛选条件下没有公开结果。
          </BEmptyPlate>
          <template v-else>
            <article v-for="r in resultsItems" :key="r.member?.versionId" class="panel result-block">
              <h3 class="panel-title">
                <RouterLink v-if="r.member?.slug" :to="`/b/${r.member.slug}/v/${r.member.number}`">{{ r.member.title }} · v{{ r.member.number }}</RouterLink>
                <template v-else>{{ r.member?.title ?? '—' }}</template>
                <span class="prov">{{ domainMeta(r.member?.category) }} · 权重 {{ r.member?.weight ?? '—' }}</span>
              </h3>
              <div v-if="r.artifactCount" class="result-work-link">
                <RouterLink v-if="r.artifactCount === 1 && r.firstArtifactId" class="btn sm" :to="{ name: 'submission-detail', params: { id: r.firstArtifactId } }">查看作品</RouterLink>
                <button v-else class="btn sm" @click="viewWorks(r.member?.versionId ?? '')">查看 {{ r.artifactCount }} 份作品</button>
              </div>
              <p v-if="!r.entries?.length" class="prov">此运行配置在该基准下尚无条目。</p>
              <BLedgerTable v-else>
                <template #head>
                  <tr><th>原榜名次</th><th>得分</th><th>状态</th><th>样本</th><th>作品数</th><th>运行配置</th></tr>
                </template>
                <tr v-for="e in r.entries" :key="e.identity?.key">
                  <td class="mono">{{ e.rank ?? '候选' }}</td>
                  <td class="mono"><b>{{ e.score == null ? '—' : e.score.toFixed(2) }}</b></td>
                  <td>{{ partStatus(e.parts?.[0]?.status ?? e.status) }}</td>
                  <td class="mono">{{ e.parts?.[0]?.samples ?? 0 }}</td>
                  <td class="mono">{{ e.parts?.[0]?.artifacts ?? 0 }}</td>
                  <td class="prov config-cell">
                    {{ e.identity?.provider ?? '—' }} · {{ e.identity?.harness ?? '—' }} {{ e.identity?.harnessVersion ?? '' }}
                    · 尝试 {{ e.identity?.attempts ?? '—' }} 次 · {{ declared(e.identity?.networkUsed, '联网', '未联网') }}
                  </td>
                </tr>
              </BLedgerTable>
            </article>
            <BPager :page="resultsPage" :has-more="resultsHasMore" :total="results?.totalPages ?? 0" :loading="resultsLoading" @update:page="resultsPage = $event" />
          </template>
        </section>

        <!-- 作品列表 -->
        <section id="model-works" class="msec msec-artifacts" style="scroll-margin-top:120px">
          <h2 class="section-title">作品列表 <span class="prov">{{ artifacts?.totalElements ?? '—' }} 份</span></h2>
          <p class="prov">公开作品均可查看，无需达到评分样本门槛。</p>
          <BTabs :tabs="CATEGORY_TABS" :model-value="artifactsCategory" label="按领域筛选作品" @update:model-value="artifactsCategory = $event" />
          <div v-if="artifactsVersion" class="notice">已筛选指定基准的作品 <button class="btn sm" @click="allWorks">查看全部基准</button></div>
          <BLoadingPlate v-if="artifactsLoading" shape="rows" :count="3" label="正在读取作品" />
          <BErrorPlate v-else-if="artifactsError" :error="artifactsError" title="产物加载失败" @retry="loadArtifacts" />
          <BEmptyPlate v-else-if="artifactsItems.length === 0" title="尚无公开作品">
            该模型在当前来源下没有公开作品。
          </BEmptyPlate>
          <template v-else>
            <ul class="record-list">
              <li v-for="a in artifactsItems" :key="a.id" class="record">
                <div class="rec-main">
                  <h3 class="rec-title"><RouterLink class="stretch" :to="{ name: 'submission-detail', params: { id: a.id } }">{{ a.benchmarkTitle }} · v{{ a.benchmarkVersion }}</RouterLink></h3>
                  <div class="rec-meta"><span>{{ domainMeta(a.category) }}</span><span>{{ a.declaredModel }}</span><span>推理强度 {{ a.reasoningEffort || '未声明' }}</span><span>上传者 {{ a.uploaderDisplayName }}</span><span class="mono">{{ a.harness }} {{ a.harnessVersion }}</span></div>
                </div>
                <div class="rec-side"><span class="prov">{{ formatDateTime(a.sealedAt) }}</span><span class="prov">查看作品 →</span></div>
              </li>
            </ul>
            <BPager :page="artifactsPage" :has-more="artifactsHasMore" :total="artifacts?.totalPages ?? 0" :loading="artifactsLoading" @update:page="artifactsPage = $event" />
          </template>
        </section>
      </div>
    </template>
  </BPage>
</template>

<style scoped>
.result-work-link { margin: 8px 0 12px; }
.src-link { font-family: var(--mono); font-size: var(--text-meta); }
.desc { color: var(--ink-2); max-width: 720px; overflow-wrap: anywhere; white-space: pre-wrap; margin-bottom: 8px; }
.panel-bar { display: flex; flex-wrap: wrap; align-items: center; gap: 10px 20px; margin: 28px 0 16px; }
.panel-bar .section-title { margin: 0; }
.config-field { max-width: 640px; }
.profile-grid { display: grid; grid-template-columns: minmax(0, .9fr) minmax(0, 1.1fr); gap: 20px; align-items: stretch; margin-bottom: 20px; }
.profile-grid .panel + .panel { margin-top: 0; }
.score-panel { border-top: 3px solid var(--seal); }
.score-line { display: flex; align-items: baseline; gap: 10px; padding: 0 0 10px; }
.score-big { font-size: 56px; color: var(--seal); line-height: 1; font-weight: 700; }
.score-facts { margin-top: 14px; }
.radar-block { text-align: center; }
.domain-bars { list-style: none; padding: 0; display: grid; grid-template-columns: repeat(auto-fill, minmax(min(100%, 300px), 1fr)); gap: 10px 28px; margin-bottom: 8px; }
.domain-bars li { display: grid; grid-template-columns: 4em minmax(0, 1fr) auto; gap: 10px; align-items: center; }
.db-name { font-size: var(--text-small); }
.alias-row { display: flex; flex-wrap: wrap; gap: 8px; }
.alias-chip { font-family: var(--mono); font-size: var(--text-meta); padding: 3px 10px; border: 1px solid var(--hairline-dark); background: var(--card); border-radius: var(--radius-xs); overflow-wrap: anywhere; }
.result-block .panel-title a { color: var(--ink); }
.msec > .section-title:first-child { margin-top: 36px; }
.config-cell { min-width: 220px; max-width: 340px; overflow-wrap: anywhere; }
/* 分区容器：桌面不生成盒子 */
.mflow, .msec { display: contents; }
@media (max-width: 860px) { .profile-grid { grid-template-columns: minmax(0, 1fr); } }
@media (max-width: 760px) {
  .mflow { display: flex; flex-direction: column; }
  .msec { display: block; }
  .msec-head { order: 1; }
  .msec-live { order: 2; }
  .msec-panel { order: 3; }
  .msec-runs { order: 4; }
  .msec-artifacts { order: 5; }
  .msec-meta { order: 6; margin-top: 20px; }
  .msec-alias { order: 7; }
  .score-big { font-size: 44px; }
}
</style>
