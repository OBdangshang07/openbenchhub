<script setup lang="ts">
/**
 * 卷三 · 衡 —— 核心体验装置「双器对检」。
 * 数据为真实总榜（globalRanking），不做任何虚构分数。
 * 当前为完整功能静态版：选两个在榜模型 → 称量 → 读数与胜负；
 * 杆秤物理动画与落印由 Phase E 在同一组件内叠加（[data-scale-stage] / [data-verdict]）。
 * 分享链接：/?duel=<keyA>:<keyB>#scale —— 打开即重演同一场称量。
 */
import { computed, onUnmounted, ref, watch } from 'vue';
import { useRoute, useRouter } from 'vue-router';
import { globalRanking, type Track } from '@/lib/api/rankings';
import { createRequestGate } from '@/lib/reqseq';
import type { RankingBoard } from '@/lib/types';
import { BLoadingPlate, BSegmented } from '@/components/bureau';
import SteelyardScale from './scale/SteelyardScale.vue';

type Entry = RankingBoard['entries'] extends Array<infer E> | undefined ? E : never;

const route = useRoute();
const router = useRouter();

const track = ref<Track>('COMMUNITY');
const TRACKS = [{ value: 'COMMUNITY' as Track, label: '社区提交' }, { value: 'PLATFORM' as Track, label: '平台受控运行' }];
const board = ref<RankingBoard | null>(null);
const loading = ref(true);
const failed = ref(false);

const leftKey = ref('');
const rightKey = ref('');
const verdict = ref<{ winner: 'left' | 'right' | 'tie'; diff: number } | null>(null);
const round = ref(0);
const gate = createRequestGate();
onUnmounted(() => gate.invalidate());

async function load(): Promise<void> {
  const seq = gate.next();
  loading.value = true;
  failed.value = false;
  verdict.value = null;
  try {
    /* 开发验证用合成样例：仅 dev 构建且 URL 带 ?fixture=duel 时生效。
       明确标注合成、与真实榜单隔离，生产构建中该分支被完全摇除。 */
    if (import.meta.env.DEV && route.query.fixture === 'duel') {
      const mk = (key: string, model: string, score: number, rank: number) => ({
        rank, score, coverage: 1,
        identity: { key, model, provider: '合成样例', harness: 'fixture', harnessVersion: '0', attempts: 0, networkUsed: false },
        domains: [], parts: [],
      });
      board.value = {
        scope: 'GLOBAL', id: 'fixture', track: track.value, policy: 'FIXTURE', minimumSamples: 3,
        members: [], valid: true, explanation: '合成样例（仅开发验证），不是真实评测结果。',
        entries: [
          mk('fx-alpha', '合成模型·甲（样例）', 86.42, 1),
          mk('fx-beta', '合成模型·乙（样例）', 79.15, 2),
          mk('fx-gamma', '合成模型·丙（样例）', 81.07, 3),
          mk('fx-delta', '合成模型·丁（样例）', 77.88, 4),
        ],
      } as unknown as RankingBoard;
      return;
    }
    const res = await globalRanking(track.value);
    if (!gate.isCurrent(seq)) return;
    board.value = res?.board ?? null;
  } catch {
    if (!gate.isCurrent(seq)) return;
    failed.value = true;
    board.value = null;
  } finally {
    if (gate.isCurrent(seq)) loading.value = false;
  }
}
watch(track, load, { immediate: true });

/* 只取有正式综合分的在榜模型，按分数从高到低 */
const entries = computed(() =>
  (board.value?.entries ?? [])
    .filter((e) => e.score != null && e.identity?.key)
    .slice()
    .sort((a, b) => (b.score ?? 0) - (a.score ?? 0)),
);
const byKey = computed(() => new Map(entries.value.map((e) => [e.identity!.key!, e])));

const left = computed(() => byKey.value.get(leftKey.value));
const right = computed(() => byKey.value.get(rightKey.value));

const label = (e: Entry) =>
  `${e.identity?.model ?? '?'} · ${e.identity?.harness ?? ''}（${(e.score ?? 0).toFixed(2)}）`;

/* 榜单就绪后：优先解析分享链接，否则默认榜首对榜眼 */
watch(entries, (list) => {
  if (!list.length) return;
  const duel = typeof route.query.duel === 'string' ? route.query.duel : '';
  const [a, b] = duel.split(':').map(decodeURIComponent);
  if (a && b && byKey.value.has(a) && byKey.value.has(b)) {
    leftKey.value = a;
    rightKey.value = b;
    weigh();
    return;
  }
  leftKey.value = list[0]!.identity!.key!;
  rightKey.value = (list[1] ?? list[0])!.identity!.key!;
}, { immediate: true });

function weigh(): void {
  const l = left.value;
  const r = right.value;
  if (!l || !r) return;
  const ls = l.score ?? 0;
  const rs = r.score ?? 0;
  verdict.value = {
    winner: Math.abs(ls - rs) < 1e-9 ? 'tie' : ls > rs ? 'left' : 'right',
    diff: Math.abs(ls - rs),
  };
  round.value += 1;
  void router.replace({ query: { ...route.query, duel: `${encodeURIComponent(l.identity!.key!)}:${encodeURIComponent(r.identity!.key!)}` }, hash: '#scale' });
}
</script>

<template>
  <section class="act act-scale" id="scale">
    <div class="act-inner">
      <header class="act-head">
        <span class="act-no mono">卷三 · BALANCE</span>
        <h2 class="act-title serif">衡 · 双器对检</h2>
        <p class="act-sub">从历史总榜取两个模型，放上同一杆秤。分数来自已发布批次，最新成绩请查看实时总榜。</p>
      </header>

      <div class="scale-filters">
        <span class="filter-label">成绩来源</span>
        <BSegmented v-model="track" :options="TRACKS" label="成绩来源" size="sm" />
      </div>

      <BLoadingPlate v-if="loading" />
      <p v-else-if="failed" class="prov">历史总榜暂时无法读取。<button class="btn" @click="load">重试</button></p>
      <div v-else-if="!entries.length" class="scale-empty">
        <p class="serif">历史批次暂无成绩</p>
        <p class="prov">当前历史批次暂无带综合分的模型。达到样本门槛的最新成绩会自动展示在实时总榜。</p>
        <RouterLink class="btn" to="/rankings">查看实时总榜</RouterLink>
      </div>

      <div v-else class="scale-rig" data-scale-stage>
        <div class="scale-pickers">
          <label>左器
            <select v-model="leftKey" @change="verdict = null">
              <option v-for="e in entries" :key="e.identity!.key!" :value="e.identity!.key!">{{ label(e) }}</option>
            </select>
          </label>
          <span class="scale-vs serif">对</span>
          <label>右器
            <select v-model="rightKey" @change="verdict = null">
              <option v-for="e in entries" :key="e.identity!.key!" :value="e.identity!.key!">{{ label(e) }}</option>
            </select>
          </label>
          <button class="btn seal" :disabled="!left || !right" @click="weigh">称量</button>
        </div>

        <template v-if="verdict && left && right">
          <SteelyardScale
            :key="round"
            :left-name="left.identity?.model ?? '左器'"
            :right-name="right.identity?.model ?? '右器'"
            :left-score="left.score ?? 0"
            :right-score="right.score ?? 0"
          />
        </template>

        <div v-if="verdict && left && right" class="scale-verdict" data-verdict role="status">
          <div class="verdict-side" :class="{ win: verdict.winner === 'left' }">
            <b>{{ left.identity?.model }}</b>
            <span class="mono verdict-score">{{ (left.score ?? 0).toFixed(2) }}</span>
          </div>
          <div class="verdict-mid">
            <span v-if="verdict.winner === 'tie'" class="serif">平手</span>
            <template v-else>
              <span class="serif">差 {{ verdict.diff.toFixed(2) }} 分</span>
              <span class="verdict-stamp serif" data-verdict-stamp>检定讫</span>
            </template>
          </div>
          <div class="verdict-side right" :class="{ win: verdict.winner === 'right' }">
            <b>{{ right.identity?.model }}</b>
            <span class="mono verdict-score">{{ (right.score ?? 0).toFixed(2) }}</span>
          </div>
        </div>

        <p class="scale-links">
          <RouterLink to="/rankings">查看完整榜单 →</RouterLink>
          <span class="prov">本装置读取已发布的历史批次，不随新投票更新；最新成绩见实时总榜。</span>
        </p>
      </div>
    </div>
  </section>
</template>
