<script setup lang="ts">
/** 排行榜类型切换：全站总榜 / 基准集榜 / 我的基准集。当前项下方朱砂线。 */
defineProps<{ active: 'global' | 'suites' | 'mine' }>();
const LINKS = [
  { key: 'global', to: '/rankings', title: '全站总榜', sub: '实时汇总 · 部分覆盖可上榜' },
  { key: 'suites', to: '/suites', title: '基准集', sub: '用户组合 · 独立计分' },
  { key: 'mine', to: '/me/suites', title: '我的基准集', sub: '草稿 · 审核 · 新版本' },
] as const;
</script>

<template>
  <nav class="board-switch" aria-label="排行榜类型">
    <RouterLink
      v-for="l in LINKS"
      :key="l.key"
      :to="l.to"
      class="bs-link"
      :class="{ active: active === l.key }"
      :aria-current="active === l.key ? 'page' : undefined"
    ><b>{{ l.title }}</b><span>{{ l.sub }}</span></RouterLink>
  </nav>
</template>

<style scoped>
.board-switch { display: grid; grid-template-columns: repeat(3, minmax(0, 1fr)); border: 1px solid var(--hairline-dark); background: var(--card); margin-bottom: 22px; }
.bs-link { display: grid; gap: 2px; padding: 12px 18px; text-decoration: none; color: var(--ink-2); border-right: 1px solid var(--hairline); position: relative; transition: background var(--dur-fast); }
.bs-link:last-child { border-right: 0; }
.bs-link b { font-family: var(--serif); font-size: var(--text-body); color: var(--ink); }
.bs-link span { font-family: var(--mono); font-size: var(--text-meta); color: var(--ink-3); }
.bs-link:hover { background: var(--hover-wash); }
.bs-link.active { background: var(--paper); }
.bs-link.active::after { content: ""; position: absolute; left: 0; right: 0; bottom: -1px; height: 3px; background: var(--seal); }
.bs-link.active b { color: var(--seal); }
.bs-link:focus-visible { outline-offset: -3px; }
@media (max-width: 760px) {
  .board-switch { grid-template-columns: repeat(3, minmax(0, 1fr)); }
  .bs-link { padding: 8px 10px; }
  .bs-link span { display: none; }
  .bs-link b { font-size: var(--text-small); }
}
</style>
