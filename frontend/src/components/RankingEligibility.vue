<script setup lang="ts">
import type { RankingDiagnostics } from '@/lib/types';
import { DOMAIN_META, type DomainKey } from '@/lib/labels';
import { formatDateTime } from '@/lib/format';
defineProps<{ data: RankingDiagnostics }>();
const labels: Record<string,string> = {
  NO_ARTIFACTS: '尚无已发布作品', INCOMPLETE_DECLARATIONS: '运行信息未填全', OUTSIDE_RULES: '部分运行超出题目规则',
  UNCONFIRMED_MODELS: '模型归名待确认', MISSING_RULE_SCORES: '缺少按题目规则完成的评分',
  NO_ELIGIBLE_PAIRWISE_VOTES: '尚无满足严格榜条件的独立投票',
  PLATFORM_ATTEMPTS_REQUIRE_BATCH_ACCOUNTING: '失败与未完成尝试另见固定批次',
};
const domain = (key: string) => DOMAIN_META[key as DomainKey]?.bureau ?? key;
</script>

<template>
  <section class="eligibility notice" aria-labelledby="eligibility-title">
    <h2 id="eligibility-title">总榜收录进度</h2>
    <p class="summary">当前公开作品 <b>{{ data.artifacts }}</b> 份 · 有效偏好票 <b>{{ data.preferenceVotes }}</b> 次 · 参评 <b>{{ data.preferenceParticipants }}</b> 人（按账户去重）</p>
    <p v-if="data.missingDomains?.length">严格总榜还缺少领域：<b>{{ data.missingDomains.map(domain).join('、') }}</b>。作品与投票数量不会直接变成综合分。</p>
    <p>{{ data.explanation }}</p>
    <p v-if="data.asOf" class="prov">当前数据更新于 {{ formatDateTime(data.asOf) }}；固定批次的成绩以发布时间为准。</p>
    <details class="eligibility-details">
      <summary>查看各基准的收录条件与实时作品偏好榜</summary>
      <ul>
        <li v-for="item in data.members" :key="item.member?.versionId">
          <RouterLink :to="`/b/${item.member?.slug}/v/${item.member?.number}?tab=ranking`">{{ item.member?.title }} · v{{ item.member?.number }}</RouterLink>
          <p class="prov">作品 {{ item.artifacts }} · 运行信息完整 {{ item.completeDeclarations }} · 模型待归名作品 {{ item.unconfirmedArtifacts }} · 合规且已归名 {{ item.comparableArtifacts }} · 偏好票 {{ item.preferenceVotes }} / {{ item.preferenceParticipants }} 人</p>
          <p class="prov">{{ item.member?.method === 'BRADLEY_TERRY_V1' ? `严格榜可计票 ${item.eligibleVotes} / ${item.eligibleParticipants} 位独立投票者` : `已按题目规则评分的合规作品 ${item.scoredArtifacts}` }}<span v-if="item.issues?.length"> · {{ item.issues.map(code => labels[code] ?? code).join('；') }}</span></p>
        </li>
      </ul>
    </details>
  </section>
</template>

<style scoped>
.eligibility { margin: 0 0 22px; overflow-wrap: anywhere; }
.eligibility h2 { font-size: var(--text-card-title); margin: 0 0 10px; }
.eligibility p { margin: 8px 0; }
.summary { font-family: var(--mono); }
.eligibility-details { margin-top: 12px; }
.eligibility-details summary { cursor: pointer; }
.eligibility-details ul { list-style: none; margin: 12px 0 0; padding: 0; }
.eligibility-details li { border-top: 1px solid var(--rule); padding: 12px 0; }
</style>
