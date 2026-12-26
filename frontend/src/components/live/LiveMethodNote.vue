<script setup lang="ts">
/**
 * 计分说明与收录基准：折叠展示，避免压住榜单；文案只描述服务端口径，不自行推导公式。
 */
import { computed } from 'vue';
import type { LiveBoard } from '@/lib/api/liveRankings';
import { boardUnitSentence, groupMembersByDomain, memberLink, otherMembers } from '@/lib/live-ranking';

const props = defineProps<{ board: LiveBoard }>();
const suite = computed(() => props.board.scope === 'SUITE');
const groups = computed(() => groupMembersByDomain(props.board.members).filter((g) => g.members.length));
const rest = computed(() => otherMembers(props.board.members));
</script>

<template>
  <div class="method">
    <details class="m-fold">
      <summary>计分口径与样本线</summary>
      <div class="m-body">
        <p v-if="board.explanation">{{ board.explanation }}</p>
        <ul>
          <li>{{ boardUnitSentence(board) }}，该基准才计入这个模型的汇总；只要有一项基准达标，模型即可上榜。</li>
          <li>未测的基准与领域保持空缺，不记零分；覆盖条带显示每个模型的分数依据。</li>
          <li v-if="board.scope === 'GLOBAL'">总榜按证据调整后的分数排序：已测表现减去基准覆盖与独立参评证据的调整；仅测一项拿到第一，也不会直接获得总榜满分。核查面板展示具体调整。</li>
          <li v-if="board.metric === 'PREFERENCE'">作品偏好的位次指数描述在已计入基准中的相对位置；推理强度不拆分同一模型。对比图不连通时不给跨组位次。</li>
          <li v-else>规则计分按已发布基准的评分规则计算，保留运行条件；不同运行配置分别列出。</li>
          <li>符合条件的基准自动收录；管理员可排除某个基准（含其后续版本）并留存理由，排除记录可恢复。</li>
          <li>分数不是正确率，也不代表通用能力。</li>
        </ul>
        <p class="prov">规则版本 {{ board.policy ?? '—' }}</p>
      </div>
    </details>
    <details class="m-fold">
      <summary>{{ suite ? '基准集成员' : '自动收录的基准' }}（{{ board.members?.length ?? 0 }}）</summary>
      <div class="m-body">
        <p v-if="!board.members?.length" class="prov">目前没有基准达到收录条件。</p>
        <ul v-else-if="suite" class="m-list">
          <li v-for="(m, i) in board.members" :key="m.versionId || i">
            <RouterLink v-if="memberLink(m)" :to="memberLink(m)!">{{ m.title }} · v{{ m.number }}</RouterLink>
            <span v-else>{{ m.title || '不可用成员' }}</span>
            <span class="prov"> · 权重 {{ m.weight ?? '—' }}</span>
          </li>
        </ul>
        <template v-else>
          <div v-for="g in groups" :key="g.category" class="m-group">
            <p class="m-gname">{{ g.label }}（{{ g.members.length }}）</p>
            <ul class="m-list">
              <li v-for="(m, i) in g.members" :key="m.versionId || i">
                <RouterLink v-if="memberLink(m)" :to="memberLink(m)!">{{ m.title }} · v{{ m.number }}</RouterLink>
                <span v-else>{{ m.title || '不可用成员' }}</span>
              </li>
            </ul>
          </div>
          <div v-if="rest.length" class="m-group">
            <p class="m-gname">其他（{{ rest.length }}）</p>
            <ul class="m-list"><li v-for="(m, i) in rest" :key="m.versionId || i">{{ m.title || '不可用成员' }}</li></ul>
          </div>
        </template>
        <p v-if="board.excludedBenchmarks" class="prov">另有 {{ board.excludedBenchmarks }} 个基准已被管理员排除，不计入。</p>
      </div>
    </details>
  </div>
</template>

<style scoped>
.method { display: grid; gap: 0; margin-top: 24px; border-top: 1px solid var(--hairline-dark); }
.m-fold { border-bottom: 1px solid var(--hairline); }
.m-fold > summary { cursor: pointer; padding: 12px 0; font-family: var(--mono); font-size: var(--text-small); color: var(--ink-2); min-height: 44px; display: flex; align-items: center; }
.m-fold > summary:hover { color: var(--ink); }
.m-body { padding: 0 0 16px; color: var(--ink-2); }
.m-body ul { padding-left: 18px; margin: 6px 0; }
.m-body li { margin: 6px 0; }
.m-group { margin: 8px 0; }
.m-gname { margin: 0; font-family: var(--mono); font-size: var(--text-meta); color: var(--ink-3); }
.m-list { columns: 2 280px; column-gap: 32px; }
.m-list li { break-inside: avoid; overflow-wrap: anywhere; }
</style>
