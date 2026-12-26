<script setup lang="ts">
/**
 * 匿名/社区对比轮次（docs/ANONYMOUS_ROUNDS.md）：
 * - POST /versions/{id}/comparison-rounds 开始或恢复一轮（至多五组，刷新续投当前组）；
 *   无可投候选时后端返回 ACTIVE 空轮次（pair=null、issuedPairs=0），不抛错。
 * - 揭晓前只展示 A/B 匿名预览，绝不加载作品详情或模型身份；
 *   「结束本轮并查看模型」在任何时候（含第一组未投票）都可显式发起，两步确认防误触。
 * - 410 PAIR_EXPIRED / 404 作品下架：经 next 恢复（可能续发同一组，不保证换新）；
 *   409 PAIR_SOURCE_KNOWN：拒票并给出换组/结束选择；409 其他冲突 / ROUND_CLOSED：
 *   用只读 getRound 同步服务端真值，不丢旧组、不误报投票失败。
 * - 所有异步写入（含 finally 复位）检查存活与路由上下文；切路由/卸载后旧响应一律丢弃。
 */
import { computed, nextTick, onUnmounted, ref, watch } from 'vue';
import { useRoute, useRouter } from 'vue-router';
import { useEventListener } from '@vueuse/core';
import { ApiError } from '@/lib/client';
import { describeError } from '@/lib/errors';
import { createRequestGate } from '@/lib/reqseq';
import {
  getRound,
  nextRound,
  revealRound,
  startRound,
  votePair,
} from '@/lib/api/pairs';
import { getVersion } from '@/lib/api/versions';
import { useToastStore } from '@/stores/toast';
import type {
  BlindArtifact,
  ComparisonMode,
  PairView,
  RevealedArtifact,
  RoundView,
  VersionView,
  VoteInput,
  VoteView,
} from '@/lib/types';
import { callno, formatDateTime } from '@/lib/format';
import { paneFullscreenActive } from '@/lib/pane-fullscreen';
import { BEmptyPlate, BLoadingPlate, BPage, BPageHeader, BSegmented, BSubmissionPane, BSwitch } from '@/components/bureau';
import VoteBalance from '@/components/motion/VoteBalance.vue';
import { stampSeal } from '@/lib/seal';
import { useAuthStore } from '@/stores/auth';
import { takeQuickRound } from '@/lib/quick-comparison';

const route = useRoute();
const router = useRouter();
const auth = useAuthStore();
const toast = useToastStore();

const version = ref<VersionView | null>(null);
const round = ref<RoundView | null>(null);
const pair = ref<PairView | null>(null);
const vote = ref<VoteView | null>(null);
/** 显式模式：匿名（默认）/ 社区。无静默回退，社区模式仅由用户显式选择进入。 */
const mode = ref<ComparisonMode>('ANONYMOUS');
const loading = ref(true);
/** 抛错型空状态码：INSUFFICIENT_COMPARABLE_SUBMISSIONS / UNSUPPORTED_COMPARISON 等 */
const emptyCode = ref<string | null>(null);
const emptyMessage = ref('');
const loadError = ref<unknown>(null);
const loadErrorMessage = ref('');
const voting = ref<VoteInput['choice'] | null>(null);
const advancing = ref(false);
const revealing = ref(false);
/** 409 PAIR_SOURCE_KNOWN：当前组作品已在别处揭晓，投票被拒。 */
const sourceKnown = ref(false);
/** 「结束本轮并查看模型」两步确认（含第一组未投票的提前结束），防误触。 */
const confirmingFinish = ref(false);
const keyboardVoting = ref(false);
/** 悬停/聚焦投票按钮时天平的预览方向。 */
const preview = ref<VoteInput['choice'] | null>(null);

const versionId = computed(() => String(route.params.id ?? ''));

const gate = createRequestGate();
/** 卸载后所有在途操作（投票/推进/揭晓/同步）一律失效。 */
const alive = ref(true);
onUnmounted(() => {
  alive.value = false;
  gate.invalidate();
});

const busy = computed(() => !!voting.value || advancing.value || revealing.value);
const revealed = computed(() => round.value?.status === 'REVEALED');
const results = computed(() => round.value?.results ?? []);
/** 空轮次：后端以 ACTIVE + pair=null + issuedPairs=0 表达「无可投候选」（不抛错）。 */
const noCandidates = computed(
  () =>
    !!round.value &&
    !revealed.value &&
    !pair.value &&
    (round.value.issuedPairs ?? 0) === 0 &&
    !round.value.canContinue,
);
/** 本轮已结束发题（未揭晓）：已投满或池子抽空，等待用户显式揭晓。 */
const roundComplete = computed(
  () =>
    !!round.value &&
    !revealed.value &&
    !pair.value &&
    (round.value.issuedPairs ?? 0) > 0 &&
    !round.value.canContinue,
);
/** 可恢复空档：pair=null 但 canContinue=true（已知来源/下架/过期组被收回后）。 */
const recovering = computed(
  () => !!round.value && !revealed.value && !pair.value && !!round.value.canContinue,
);

function applyRound(r: RoundView | null | undefined): void {
  if (!r) return;
  round.value = r;
  pair.value = r.pair ?? null;
  vote.value = r.vote ?? null;
  sourceKnown.value = false;
  confirmingFinish.value = false;
}

/** 复位进行中的操作态（路由切换/重载时调用，防止旧上下文遗留的忙碌标记）。 */
function resetPending(): void {
  voting.value = null;
  advancing.value = false;
  revealing.value = false;
  sourceKnown.value = false;
  confirmingFinish.value = false;
}

async function load(targetMode?: ComparisonMode): Promise<void> {
  if (targetMode) mode.value = targetMode;
  const seq = gate.next();
  loading.value = true;
  loadError.value = null;
  loadErrorMessage.value = '';
  emptyCode.value = null;
  emptyMessage.value = '';
  round.value = null;
  pair.value = null;
  vote.value = null;
  resetPending();
  try {
    const v = await getVersion(versionId.value);
    if (!gate.isCurrent(seq)) return;
    version.value = v ?? null;
    const handed = mode.value === 'ANONYMOUS' ? takeQuickRound(versionId.value, auth.user?.id, auth.sessionEpoch) : null;
    const r = handed ?? await startRound(versionId.value, mode.value);
    if (!gate.isCurrent(seq)) return;
    applyRound(r);
  } catch (e) {
    if (!gate.isCurrent(seq)) return;
    if (e instanceof ApiError) {
      if (['INSUFFICIENT_COMPARABLE_SUBMISSIONS', 'OWN_SUBMISSIONS_EXCLUDED', 'NO_COMPATIBLE_PAIRS', 'NO_NEW_PAIRS', 'NO_UNSEEN_PAIRS', 'UNSUPPORTED_COMPARISON'].includes(e.code)) {
        emptyCode.value = e.code;
        emptyMessage.value = e.message;
      } else if (e.isUnauthorized) {
        loadError.value = e;
        loadErrorMessage.value = '登录状态已失效，请重新登录后参与。';
        toast.push('error', '对比投票需登录后参与');
      } else {
        loadError.value = e;
        loadErrorMessage.value = describeError(e);
        toast.error(e, '加载作品失败');
      }
    } else {
      loadError.value = e;
      loadErrorMessage.value = '暂时无法连接服务，请稍后重试。';
      toast.error(new ApiError(0, 'NETWORK', '暂时无法连接服务，请稍后重试。'));
    }
  } finally {
    if (gate.isCurrent(seq)) loading.value = false;
  }
}

watch([versionId, () => route.query.mode], () => void load(route.query.mode === 'COMMUNITY' ? 'COMMUNITY' : 'ANONYMOUS'), { immediate: true });

/** 显式模式切换：两种模式各自的进行中轮次均可恢复（startRound 幂等续接）。 */
function switchMode(target: ComparisonMode): void {
  if (target === mode.value || busy.value || loading.value) return;
  void router.replace({ query: { ...route.query, mode: target } });
}

/** 只读同步服务端真值（跨标签页冲突/状态不明时使用）；路由或轮次已变则丢弃。 */
async function resyncRound(): Promise<void> {
  const id = round.value?.id;
  const vid = versionId.value;
  if (!id) return;
  try {
    const r = await getRound(id);
    if (!alive.value || versionId.value !== vid || round.value?.id !== id) return;
    applyRound(r);
  } catch (e) {
    if (!alive.value || versionId.value !== vid) return;
    toast.error(e, '同步轮次状态失败');
  }
}

async function cast(choice: VoteInput['choice']): Promise<void> {
  const pairId = pair.value?.id;
  const roundId = round.value?.id;
  const vid = versionId.value;
  if (!pairId || !roundId || busy.value || vote.value || revealed.value) return;
  voting.value = choice;
  try {
    const result = (await votePair(pairId, { choice })) ?? null;
    // 迟到响应不得写回已切换的组/路由
    if (!alive.value || versionId.value !== vid || pair.value?.id !== pairId || round.value?.id !== roundId) return;
    vote.value = result;
    if (round.value) round.value = { ...round.value, completedPairs: (round.value.completedPairs ?? 0) + 1 };
    sourceKnown.value = false;
    preview.value = null;
    toast.ok('投票已保存，可随时离开');
    void nextTick(() => {
      const anchor = document.querySelector('.pair-pane.chosen') ?? document.querySelector('.vote-balance');
      stampSeal({ text: '已记录', sub: choiceLabel(choice), anchor, tone: choice === 'ABSTAIN' ? 'ink' : 'seal' });
    });
  } catch (e) {
    if (!alive.value || versionId.value !== vid || pair.value?.id !== pairId || round.value?.id !== roundId) return;
    if (e instanceof ApiError && e.isGone) {
      // PAIR_EXPIRED：经 next 恢复（可能续发同一组，不保证换新作品），不丢已投票数
      toast.push('info', '这组配对已过期，正在恢复');
      await advance();
    } else if (e instanceof ApiError && e.isNotFound) {
      // 当前组作品已下架/隐藏：换一组恢复，不丢已投票数
      toast.push('info', '当前组作品已不可用，正在为你换一组');
      await advance();
    } else if (e instanceof ApiError && e.code === 'PAIR_SOURCE_KNOWN') {
      sourceKnown.value = true;
    } else if (e instanceof ApiError && e.code === 'ROUND_CLOSED') {
      await resyncRound();
    } else if (e instanceof ApiError && e.isConflict) {
      // 其他 409（如另一标签页已投票）：以服务端真值为准同步，不误报失败、不丢旧组
      toast.push('info', '该组投票状态以服务端为准，已为你刷新');
      await resyncRound();
    } else {
      toast.error(e, '投票失败');
    }
  } finally {
    if (alive.value && versionId.value === vid) voting.value = null;
  }
}

/** 显式推进到下一组；也用于替换过期/不可用配对。 */
async function advance(): Promise<void> {
  const roundId = round.value?.id;
  const vid = versionId.value;
  if (!roundId || advancing.value || revealing.value || revealed.value) return;
  advancing.value = true;
  try {
    const r = await nextRound(roundId);
    if (!alive.value || versionId.value !== vid || round.value?.id !== roundId) return;
    applyRound(r);
  } catch (e) {
    if (!alive.value || versionId.value !== vid || round.value?.id !== roundId) return;
    if (e instanceof ApiError && e.code === 'ROUND_CLOSED') {
      await resyncRound();
    } else {
      toast.error(e, '获取下一组失败');
    }
  } finally {
    if (alive.value && versionId.value === vid) advancing.value = false;
  }
}

/** 结束本轮并查看模型（显式动作；允许当前组未投票，记为「未投票」）。 */
async function reveal(): Promise<void> {
  const roundId = round.value?.id;
  const vid = versionId.value;
  if (!roundId || revealing.value || advancing.value || revealed.value) return;
  revealing.value = true;
  confirmingFinish.value = false;
  try {
    const r = await revealRound(roundId);
    if (!alive.value || versionId.value !== vid || round.value?.id !== roundId) return;
    applyRound(r);
    toast.ok('本轮已结束，作品身份已揭晓');
  } catch (e) {
    if (!alive.value || versionId.value !== vid || round.value?.id !== roundId) return;
    if (e instanceof ApiError && e.code === 'ROUND_CLOSED') {
      await resyncRound();
    } else {
      toast.error(e, '揭晓失败');
    }
  } finally {
    if (alive.value && versionId.value === vid) revealing.value = false;
  }
}

/** 再开一轮：同模式重新开始（服务端可能恢复进行中的轮次）。 */
function startAnother(): void {
  void load();
}

const CHOICES: { key: VoteInput['choice']; label: string; hint: string }[] = [
  { key: 'LEFT', label: '左侧更好', hint: '←' },
  { key: 'RIGHT', label: '右侧更好', hint: '→' },
  { key: 'TIE', label: '不相上下', hint: '↓' },
  { key: 'ABSTAIN', label: '弃权', hint: 'S' },
];

const choiceLabel = (c: VoteInput['choice'] | null | undefined) =>
  CHOICES.find((x) => x.key === c)?.label ?? '未投票';

/** 揭晓后的公开预览：仅使用响应自带的 previewUrl/textContent，不预取作品详情。 */
function previewOf(a: RevealedArtifact | undefined): BlindArtifact | null {
  if (!a?.available) return null;
  if (!a.previewUrl && !a.textContent && !a.images?.length) return null;
  return { previewUrl: a.previewUrl ?? undefined, textContent: a.textContent ?? undefined, images:a.images };
}

/** 用户主动开启后才允许快捷键；默认方向键用于浏览作品，Escape 不提交选票。
 *  单侧全屏预览期间一律暂停快捷投票（即使用户已勾选），退出后恢复原设置。 */
useEventListener(window, 'keydown', (e: KeyboardEvent) => {
  if (paneFullscreenActive.value) return;
  if (!keyboardVoting.value || e.repeat || e.ctrlKey || e.metaKey || e.altKey) return;
  const t = e.target as HTMLElement | null;
  if (t && (t.tagName === 'INPUT' || t.tagName === 'TEXTAREA' || t.tagName === 'SELECT' || t.isContentEditable)) return;
  if (!pair.value || vote.value || busy.value || loading.value || revealed.value) return;
  const choice =
    e.key === 'ArrowLeft' ? 'LEFT'
    : e.key === 'ArrowRight' ? 'RIGHT'
    : e.key === 'ArrowDown' ? 'TIE'
    : e.key === 's' || e.key === 'S' ? 'ABSTAIN'
    : null;
  if (!choice) return;
  e.preventDefault();
  void cast(choice);
});

const instructions = computed(() => version.value?.spec?.evaluation.instructions ?? '');

const progressText = computed(() => {
  const r = round.value;
  if (!r) return '—';
  const max = r.maxPairs ?? 5;
  return `第 ${Math.min(r.issuedPairs ?? 0, max)} / ${max} 组 · 已投 ${r.completedPairs ?? 0} 组`;
});

const MODE_OPTIONS: { value: ComparisonMode; label: string }[] = [
  { value: 'ANONYMOUS', label: '匿名对比' },
  { value: 'COMMUNITY', label: '社区对比' },
];

const crumbs = computed(() => [
  { label: '基准库', to: { name: 'explore' } },
  ...(version.value?.slug ? [{ label: callno(version.value.slug), to: { name: 'benchmark-version', params: { slug: version.value.slug, number: version.value.number } } }] : []),
  { label: mode.value === 'COMMUNITY' ? '社区对比' : '匿名对比' },
]);

/** 状态文字（与轮次真值一一对应）。 */
const statusKey = computed(() => (loading.value ? 'loading' : revealed.value ? 'revealed' : vote.value ? 'voted' : pair.value ? 'pending' : roundComplete.value ? 'complete' : noCandidates.value ? 'empty' : 'blocked'));
const STATUS_TEXT: Record<string, string> = {
  loading: '加载中', revealed: '已揭晓', voted: '已投票', pending: '待投票', complete: '本轮已发完', empty: '暂无可投候选', blocked: '暂不可参与',
};
const statusText = computed(() => STATUS_TEXT[statusKey.value] ?? '—');

/** 五组刻度：已投为实心，当前组描边放大。 */
const steps = computed(() => {
  const r = round.value;
  const max = r?.maxPairs ?? 5;
  const issued = Math.min(r?.issuedPairs ?? 0, max);
  const done = r?.completedPairs ?? 0;
  return Array.from({ length: max }, (_, i) => ({
    i,
    state: i < done ? 'done' : i === issued - 1 && !revealed.value ? 'current' : i < issued ? 'issued' : 'todo',
  }));
});
</script>

<template>
  <BPage class="pair-page">
    <BPageHeader :crumbs="crumbs" :lede="mode === 'COMMUNITY'
      ? '社区模式可对照已见过或本人上传的作品；投票同样先匿名、由你结束本轮后才揭晓。社区投票计入作品偏好榜，不计入按基准规则的成绩；不构成独立的匿名评审证据。'
      : '每轮至多五组。投票只记录偏好；作品身份保持匿名，直到你主动结束本轮。'">
      <template #eyebrow><span>{{ version?.spec?.title ?? '基准' }}<template v-if="version"> · v{{ version.number }}</template></span></template>
      <template #title>{{ mode === 'COMMUNITY' ? '社区' : '匿名' }}<em>对比</em></template>
      <template #actions>
        <!-- 显式模式切换：无静默回退；各模式的进行中轮次均可恢复 -->
        <BSegmented :model-value="mode" :options="MODE_OPTIONS" label="对比模式" :disabled="busy || loading" @update:model-value="switchMode($event)" />
      </template>
      <template #meta>
        <span class="identity-warn">注意：作品内容本身可能暴露身份，无法保证完全匿名。</span>
        <span v-if="instructions">评审须知：{{ instructions }}</span>
      </template>
    </BPageHeader>

    <section v-if="version?.spec?.prompt" class="pair-task" aria-label="题目与评价要求">
      <p>{{ version.spec.summary || version.spec.prompt.slice(0, 180) }}</p>
      <details>
        <summary>展开提示词与评分标准</summary>
        <p class="task-prompt">{{ version.spec.prompt }}</p>
        <ul v-if="version.spec.evaluation?.criteria?.length">
          <li v-for="criterion in version.spec.evaluation.criteria" :key="criterion.id"><strong>{{ criterion.label }}</strong>：{{ criterion.description }}</li>
        </ul>
      </details>
    </section>

    <!-- 轮次刻度：五组进度、状态与有效期 -->
    <section class="round-meter" aria-label="本轮进度">
      <ol class="rm-steps" aria-hidden="true">
        <li v-for="s in steps" :key="s.i" :class="s.state"><span>{{ s.i + 1 }}</span></li>
      </ol>
      <dl class="rm-facts">
        <div><dt>模式</dt><dd>{{ mode === 'COMMUNITY' ? '社区对比 · 计入作品偏好榜' : '匿名对比' }}</dd></div>
        <div><dt>进度</dt><dd class="mono">{{ progressText }}</dd></div>
        <div><dt>状态</dt><dd :class="`st-${statusKey}`">{{ statusText }}</dd></div>
        <div><dt>有效至</dt><dd class="mono">{{ formatDateTime(pair?.expiresAt) }}</dd></div>
      </dl>
    </section>

    <BLoadingPlate v-if="loading" shape="cards" :count="2" label="准备本轮配对中" />

    <!-- 抛错型空状态（不支持/候选不足等），错误信息以服务端为准 -->
    <BEmptyPlate v-else-if="emptyCode" title="暂时无法参与" tone="locked">
      {{ emptyMessage }}
      <template #actions>
        <button v-if="mode === 'ANONYMOUS' && emptyCode !== 'UNSUPPORTED_COMPARISON'" class="btn seal" @click="switchMode('COMMUNITY')">改用社区对比模式 →</button>
        <RouterLink class="btn" :to="{ path: '/compare/quick', query: { afterVersion: versionId } }">寻找其他匿名对比</RouterLink>
        <RouterLink v-if="version?.slug" class="btn" :to="{ name: 'benchmark-version', params: { slug: version.slug, number: version.number } }">回到基准</RouterLink>
        <button class="btn" @click="load()">重新检查</button>
      </template>
    </BEmptyPlate>

    <!-- 空轮次：无可投候选（ACTIVE + pair=null + issuedPairs=0），如实展示服务端原因 -->
    <BEmptyPlate v-else-if="noCandidates" :title="mode === 'COMMUNITY' ? '暂无可投的社区候选' : '暂无可投的匿名候选'">
      {{ round?.message || '当前没有可参与对比的作品组合。' }}
      <template v-if="mode === 'ANONYMOUS'">
        <br><br>已投过、本人上传或在别处看过的作品不会进入匿名候选。可显式切换到社区模式，对照包含已知作品在内的组合（计入作品偏好榜，不计入按基准规则的成绩）。
      </template>
      <template #actions>
        <button v-if="mode === 'ANONYMOUS'" class="btn seal" @click="switchMode('COMMUNITY')">改用社区对比模式 →</button>
        <RouterLink class="btn" :to="{ path: '/compare/quick', query: { afterVersion: versionId } }">寻找其他匿名对比</RouterLink>
        <button class="btn" @click="load()">重新检查</button>
        <RouterLink v-if="version?.slug" class="btn" :to="{ name: 'benchmark-version', params: { slug: version.slug, number: version.number } }">回到基准</RouterLink>
      </template>
    </BEmptyPlate>

    <BEmptyPlate v-else-if="loadError" title="加载作品失败" tone="error">
      {{ loadErrorMessage }}
      <template #actions>
        <RouterLink v-if="loadError instanceof ApiError && loadError.isUnauthorized" class="btn seal" :to="{ name: 'login', query: { redirect: route.fullPath } }">重新登录并返回</RouterLink>
        <button v-else class="btn" @click="load()">重新加载作品</button>
      </template>
    </BEmptyPlate>

    <!-- 揭晓结果：仅此状态展示模型/作品来源与公开预览 -->
    <template v-else-if="revealed">
      <p class="notice olive">本轮已结束，作品身份由你显式揭晓；未投票的组记为「未投票」。已揭晓的作品此后不再进入你的匿名候选。</p>
      <BEmptyPlate v-if="results.length === 0" title="本轮无配对记录">开始即结束，未产生任何配对。</BEmptyPlate>
      <article v-for="(rp, i) in results" :key="rp.pairId ?? i" class="result-card" :style="{ '--i': i }">
        <header class="result-head">
          <span class="result-no">第 {{ i + 1 }} 组</span>
          <span class="stamp is-pressed" :class="rp.choice ? 'sealed' : 'pending'">{{ choiceLabel(rp.choice) }}</span>
          <span class="prov">{{ rp.votedAt ? formatDateTime(rp.votedAt) : '未投票' }}</span>
        </header>
        <div class="pair-grid">
          <div v-for="side in (['left', 'right'] as const)" :key="side" class="pair-pane" :class="{ chosen: (rp.choice === 'LEFT' && side === 'left') || (rp.choice === 'RIGHT' && side === 'right') }">
            <div class="pane-head">
              <span class="side-badge" aria-hidden="true">{{ side === 'left' ? 'A' : 'B' }}</span>
              <span class="pane-side">{{ side === 'left' ? '左侧' : '右侧' }}作品</span>
              <span v-if="rp[side]?.available && rp[side]?.model" class="result-model sealed-name" :style="{ '--d': `${300 + i * 260 + (side === 'right' ? 110 : 0)}ms` }">
                <span class="reveal-name">
                  <RouterLink v-if="rp[side]?.modelIdentityId" :to="{ name: 'model-detail', params: { id: rp[side]!.modelIdentityId! } }">{{ rp[side]!.model }}</RouterLink>
                  <template v-else>{{ rp[side]!.model }}</template>
                </span>
                <span class="seal-strip" aria-hidden="true"><span class="half l">封</span><span class="half r">缄</span></span>
              </span>
            </div>
            <template v-if="rp[side]?.available">
              <BSubmissionPane v-if="previewOf(rp[side])" :artifact="previewOf(rp[side])" :height="260" fullscreen-enabled :side-label="side === 'left' ? '左侧作品' : '右侧作品'" />
              <p v-if="rp[side]?.submissionId" class="reveal-line">
                <RouterLink :to="{ name: 'submission-detail', params: { id: rp[side]!.submissionId! } }">作品详情 →</RouterLink>
              </p>
            </template>
            <p v-else class="prov">作品不可用或已隐藏，身份信息不展示。</p>
          </div>
        </div>
      </article>
      <div class="vote-dock done-dock">
        <RouterLink class="btn seal" :to="{ path: '/compare/quick', query: { afterVersion: versionId } }">继续参加匿名对比</RouterLink>
        <button class="btn" @click="startAnother">再来一轮</button>
        <RouterLink v-if="version?.slug" class="btn" :to="{ name: 'benchmark-version', params: { slug: version.slug, number: version.number }, query: { tab: 'ranking' } }">查看作品偏好榜</RouterLink>
      </div>
    </template>

    <!-- 本轮发题完毕（未揭晓） -->
    <BEmptyPlate v-else-if="roundComplete" title="本轮配对已完成">
      {{ round?.message || `已完成本轮 ${round?.completedPairs ?? 0} 组投票。` }}结束本轮后才显示作品来源。
      <template #actions><button class="btn seal" :disabled="busy" @click="reveal">{{ revealing ? '揭晓中…' : '结束本轮并查看模型' }}</button></template>
    </BEmptyPlate>

    <!-- 可恢复空档：当前组被收回（已知来源/下架/过期），可换组或结束；已投票数保留 -->
    <BEmptyPlate v-else-if="recovering" title="当前组不可用" tone="locked">
      {{ round?.message || '当前配对已被收回（作品下架、过期或身份已在别处揭晓）。' }}本轮已投 {{ round?.completedPairs ?? 0 }} 组，可继续换一组，或结束本轮查看已投组的身份。
      <template #actions>
        <button class="btn seal" :disabled="busy" @click="advance">{{ advancing ? '换组中…' : '换一组 →' }}</button>
        <button class="btn" :disabled="busy" @click="load()">刷新状态</button>
        <button class="btn" :disabled="busy" @click="reveal">{{ revealing ? '揭晓中…' : '结束本轮并查看模型' }}</button>
      </template>
    </BEmptyPlate>

    <!-- 当前组投票 -->
    <template v-else-if="pair">
      <p v-if="pair.provenanceNotice" class="notice">{{ pair.provenanceNotice }}</p>
      <div v-if="sourceKnown" class="notice seal source-known">
        <span>当前组作品已在别处（其他设备或作品页）揭晓身份，本票未被记录。你可以换一组继续，或结束本轮查看模型。</span>
        <button class="btn sm" :disabled="busy" @click="advance">{{ advancing ? '换组中…' : '换一组' }}</button>
        <button class="btn sm" :disabled="busy" @click="confirmingFinish = true">结束本轮并查看模型</button>
      </div>

      <VoteBalance :choice="vote?.choice ?? null" :preview="vote ? null : preview" :pending="voting" />

      <div class="pair-grid" :class="{ voted: !!vote }">
        <div class="pair-pane" :class="{ chosen: vote?.choice === 'LEFT', pending: voting === 'LEFT' }">
          <div class="pane-head"><span class="side-badge" aria-hidden="true">A</span><span class="pane-side">左侧作品</span><span class="prov">匿名 · 身份揭晓后可见</span></div>
          <BSubmissionPane :artifact="pair.left ?? null" fullscreen-enabled side-label="左侧作品" />
        </div>
        <div class="pair-pane" :class="{ chosen: vote?.choice === 'RIGHT', pending: voting === 'RIGHT' }">
          <div class="pane-head"><span class="side-badge" aria-hidden="true">B</span><span class="pane-side">右侧作品</span><span class="prov">匿名 · 身份揭晓后可见</span></div>
          <BSubmissionPane :artifact="pair.right ?? null" fullscreen-enabled side-label="右侧作品" />
        </div>
      </div>

      <div class="vote-dock" :class="{ voted: !!vote }" role="group" aria-label="投票">
        <template v-if="!vote">
          <p class="hint dock-hint">先体验两份作品，再选择你更认可的一份。每组只能投一次，提交后不能改票。</p>
          <div class="dock-buttons">
            <button
              v-for="c in CHOICES"
              :key="c.key"
              class="btn vote-btn"
              :class="[`v-${c.key.toLowerCase()}`, { seal: c.key === 'LEFT' || c.key === 'RIGHT', busy: voting === c.key }]"
              :disabled="busy"
              @click="cast(c.key)"
              @mouseenter="preview = c.key"
              @mouseleave="preview = null"
              @focus="preview = c.key"
              @blur="preview = null"
            ><span v-if="c.key === 'LEFT'" class="vb-arrow" aria-hidden="true">←</span>{{ voting === c.key ? '投票中…' : c.label }}<span v-if="c.key === 'RIGHT'" class="vb-arrow" aria-hidden="true">→</span><span v-if="keyboardVoting" class="kbd" aria-hidden="true">{{ c.hint }}</span></button>
          </div>
          <BSwitch v-model="keyboardVoting" class="keyboard-option" label="启用键盘投票" hint="← 左 / → 右 / ↓ 平局 / S 弃权" />
        </template>
        <template v-else>
          <span class="stamp sealed is-pressed vote-stamp">投票已记录 · {{ choiceLabel(vote?.choice) }}</span>
          <button v-if="round?.canContinue" class="btn seal" :disabled="busy" @click="advance">{{ advancing ? '抽取中…' : '下一组 →' }}</button>
        </template>
      </div>

      <!-- 提前结束（含第一组未投票）：两步确认，与投票按钮视觉隔离，防误触 -->
      <div class="finish-row" :class="{ confirming: confirmingFinish }">
        <template v-if="!confirmingFinish">
          <button class="linklike" :disabled="busy" @click="confirmingFinish = true">结束本轮并查看模型</button>
          <span v-if="vote" class="hint">投票已保存，可随时离开；作品身份保持匿名，直到你主动结束本轮。</span>
        </template>
        <template v-else>
          <span class="hint">结束本轮并揭晓作品身份？{{ vote ? '' : '当前组尚未投票，将记为「未投票」。' }}此操作不可撤销。</span>
          <button class="btn seal" :disabled="busy" @click="reveal">{{ revealing ? '揭晓中…' : '确认结束并查看模型' }}</button>
          <button class="btn" :disabled="busy" @click="confirmingFinish = false">继续本轮</button>
        </template>
      </div>
    </template>
  </BPage>
</template>

<style scoped>
.pair-task { padding: 16px 18px; margin-bottom: 20px; border: 1px solid var(--hairline-dark); background: var(--card); }
.pair-task > p { margin: 0 0 8px; }
.pair-task summary { cursor: pointer; color: var(--seal); }
.task-prompt { white-space: pre-wrap; overflow-wrap: anywhere; margin-top: 16px; }
.pair-task ul { padding-left: 20px; }
.identity-warn { color: var(--seal); }
.round-meter { display: flex; flex-wrap: wrap; align-items: center; gap: 14px 32px; padding: 14px 18px; margin-bottom: 22px; border: 1px solid var(--hairline-dark); background: var(--card); }
.rm-steps { list-style: none; padding: 0; display: flex; align-items: center; gap: 0; }
.rm-steps li { display: flex; align-items: center; }
.rm-steps li + li::before { content: ""; width: 22px; height: 2px; background: var(--hairline-dark); transition: background var(--dur-slow); }
.rm-steps li.done + li::before, .rm-steps li.done::before { background: var(--seal); }
.rm-steps span {
  display: grid; place-items: center; width: 30px; height: 30px; border-radius: 50%;
  border: 1.5px solid var(--hairline-dark); font-family: var(--mono); font-size: 13px; color: var(--ink-3); background: var(--paper);
  transition: background var(--dur-slow), border-color var(--dur-slow), color var(--dur-slow), transform var(--dur-slow) var(--ease-press);
}
.rm-steps li.done span { background: var(--seal); border-color: var(--seal); color: var(--seal-on); }
.rm-steps li.current span { border-color: var(--ink); color: var(--ink); transform: scale(1.12); box-shadow: 0 0 0 4px var(--seal-soft); }
.rm-facts { display: flex; flex-wrap: wrap; gap: 6px 26px; margin: 0; }
.rm-facts div { display: grid; gap: 0; }
.rm-facts dt { font-family: var(--mono); font-size: 12px; color: var(--ink-3); }
.rm-facts dd { margin: 0; font-size: var(--text-small); font-weight: 600; }
.rm-facts dd.st-voted, .rm-facts dd.st-revealed { color: var(--olive); }
.rm-facts dd.st-pending { color: var(--seal); }

.pair-grid { display: grid; grid-template-columns: repeat(2, minmax(0, 1fr)); gap: 18px; }
.pair-grid > * { min-width: 0; }
.pair-pane { position: relative; border: 1px solid var(--hairline-dark); background: var(--card); padding: 14px 16px; transition: border-color var(--dur-base), box-shadow var(--dur-base), opacity var(--dur-base); }
.pair-pane.pending { border-color: var(--ink-3); }
.pair-pane.chosen { border-color: var(--seal); box-shadow: 0 0 0 1px var(--seal), var(--shadow-stamp-md); }
.pair-grid.voted .pair-pane:not(.chosen) { opacity: .82; }
.pane-head { display: flex; flex-wrap: wrap; gap: 8px 10px; align-items: center; margin-bottom: 12px; }
.side-badge { display: grid; place-items: center; width: 30px; height: 30px; border: 1.5px solid var(--ink); font-family: var(--serif); font-weight: 700; border-radius: var(--radius-xs); transform: rotate(-3deg); }
.pair-pane.chosen .side-badge { background: var(--seal); border-color: var(--seal); color: var(--seal-on); }
.pane-side { font-family: var(--serif); font-weight: 700; }
.pane-head .prov { margin-left: auto; }

.vote-dock {
  display: flex; flex-wrap: wrap; gap: 10px 18px; justify-content: center; align-items: center;
  margin-top: 18px; padding: 14px 16px; border: 1px solid var(--ink); background: var(--card); box-shadow: var(--shadow-stamp-md);
  position: sticky; bottom: calc(12px + var(--bottom-bar-h, 0px)); z-index: 12;
}
.vote-dock.voted { border-color: var(--seal); }
.dock-hint { flex-basis: 100%; text-align: center; }
.dock-buttons { display: grid; grid-template-columns: 1.4fr 1fr 1fr 1.4fr; gap: 10px; flex: 1 1 560px; max-width: 760px; }
.vote-btn { min-height: 48px; }
.vote-btn.v-left { order: 1; }
.vote-btn.v-tie { order: 2; }
.vote-btn.v-abstain { order: 3; }
.vote-btn.v-right { order: 4; }
.vb-arrow { font-family: var(--mono); font-size: var(--text-emphasis); line-height: 1; }
.kbd { font-family: var(--mono); font-size: var(--text-meta); opacity: .6; margin-left: 4px; border: 1px solid currentColor; padding: 0 4px; border-radius: 2px; }
.vote-stamp { font-size: var(--text-small); padding: 4px 12px; }
.done-dock { position: static; box-shadow: none; }
.finish-row { display: flex; flex-wrap: wrap; gap: 12px; justify-content: center; align-items: center; margin-top: 14px; padding: 10px; }
.finish-row.confirming { border: 1px dashed var(--seal); background: var(--seal-soft); }
.source-known { display: flex; flex-wrap: wrap; gap: 8px 12px; align-items: center; }
.reveal-line { margin-top: 6px; font-size: var(--text-small); color: var(--ink-2); word-break: break-all; }
.result-card { border: 1px solid var(--hairline-dark); background: var(--paper-2); padding: 14px 16px; margin-bottom: 16px; animation: ink-rise var(--dur-slow) var(--ease-out-emphasis) both; animation-delay: calc(var(--i, 0) * 120ms); }
.result-head { display: flex; flex-wrap: wrap; gap: 10px 14px; align-items: center; margin-bottom: 12px; }
.result-no { font-family: var(--serif); font-weight: 700; }
.result-model { word-break: break-all; min-width: 0; font-weight: 600; }
/* 揭晓：每个模型名先被「封缄」封条盖住，封条依组次撕开，名字以墨晕显影 */
.sealed-name { position: relative; display: inline-block; padding: 2px 6px; }
.reveal-name { display: inline-block; animation: reveal-ink 700ms var(--ease-out-emphasis) both; animation-delay: calc(var(--d, 300ms) + 180ms); }
.seal-strip { position: absolute; inset: -3px -6px; display: flex; pointer-events: none; }
.seal-strip .half {
  flex: 1; display: grid; place-items: center; background: var(--seal); color: var(--seal-on);
  font-family: var(--serif); font-weight: 700; font-size: var(--text-small); letter-spacing: .2em;
  box-shadow: inset 0 0 0 2px rgba(246,241,228,.35);
}
.seal-strip .half.l { clip-path: polygon(0 0, 100% 0, 92% 22%, 100% 46%, 90% 70%, 100% 100%, 0 100%); animation: strip-tear-l 700ms cubic-bezier(.5,0,.3,1) both; animation-delay: var(--d, 300ms); }
.seal-strip .half.r { clip-path: polygon(8% 0, 100% 0, 100% 100%, 0 100%, 10% 70%, 0 46%, 10% 22%); animation: strip-tear-r 700ms cubic-bezier(.5,0,.3,1) both; animation-delay: var(--d, 300ms); }
@keyframes strip-tear-l { 0% { transform: none; opacity: 1; } 30% { transform: translateX(-2px) rotate(-1deg); } 100% { transform: translate(-60%, 10px) rotate(-14deg); opacity: 0; } }
@keyframes strip-tear-r { 0% { transform: none; opacity: 1; } 30% { transform: translateX(2px) rotate(1deg); } 100% { transform: translate(60%, -6px) rotate(12deg); opacity: 0; } }
@media (prefers-reduced-motion: reduce) { .seal-strip { display: none; } }
@keyframes reveal-ink { from { opacity: 0; filter: blur(4px); letter-spacing: .2em; } to { opacity: 1; filter: none; } }
@media (max-width: 900px) { .pair-grid { grid-template-columns: minmax(0, 1fr); } }
@media (max-width: 760px) {
  .round-meter { padding: 12px; }
  .rm-steps li + li::before { width: 12px; }
  .vote-dock { padding: 10px; margin-left: calc(-1 * var(--page-gutter) + 4px); margin-right: calc(-1 * var(--page-gutter) + 4px); }
  .dock-buttons { grid-template-columns: 1fr 1fr; flex-basis: 100%; }
  .vote-btn.v-left { order: 1; } .vote-btn.v-right { order: 2; } .vote-btn.v-tie { order: 3; } .vote-btn.v-abstain { order: 4; }
  .dock-hint { display: none; }
}
</style>
