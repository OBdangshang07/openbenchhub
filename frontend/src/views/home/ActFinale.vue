<script setup lang="ts">
/**
 * 终卷 · 入卷 —— 业务入口索引。名称保持平实，与全站导航一致；登录后补充个人入口。
 */
import { computed } from 'vue';
import { Archive, BarChart3, Bot, FilePlus2, FolderOpen, Search } from 'lucide-vue-next';
import { useAuthStore } from '@/stores/auth';
import { openPalette } from '@/lib/palette';

const auth = useAuthStore();

const entries = computed(() => [
  { to: '/explore', no: '01', t: '基准库', d: '浏览全部已发布基准，按领域、收录方式与关键词筛选。', icon: Archive },
  { to: '/rankings', no: '02', t: '排行榜', d: '实时总榜与历史批次：自动收录、公开汇总规则、样本达标线。', icon: BarChart3 },
  { to: '/new/benchmark', no: '03', t: '新建基准', d: '把你的测试集立卷归档，发布后版本封存、可被 Agent 执行。', icon: FilePlus2 },
  auth.isAuthenticated
    ? { to: '/me', no: '04', t: '我的工作台', d: '我的基准、作品、通知与 Agent 授权，在同一处继续工作。', icon: FolderOpen }
    : { to: '/agent', no: '04', t: 'Agent 接入', d: '把固定版本链接交给 Agent 运行，提交作品并查看评测结果。', icon: Bot },
]);
</script>

<template>
  <section class="act act-finale" id="finale" aria-labelledby="finale-title">
    <div class="act-inner">
      <header class="act-head">
        <span class="act-no mono">终卷 · ENTRY</span>
        <h2 id="finale-title" class="act-title serif">入卷</h2>
        <p class="act-sub">{{ auth.isAuthenticated ? '从这里继续你的工作。' : '无需登录即可浏览；提交作品与投票时才需要账户。' }}</p>
      </header>
      <div class="finale-grid">
        <RouterLink v-for="e in entries" :key="e.to" :to="e.to" class="finale-card" data-finale-card>
          <span class="finale-top"><component :is="e.icon" class="finale-icon" :size="22" aria-hidden="true" /><span class="finale-no mono">{{ e.no }}</span></span>
          <b class="serif">{{ e.t }}</b>
          <p>{{ e.d }}</p>
          <span class="finale-go">前往 <span aria-hidden="true">→</span></span>
        </RouterLink>
      </div>
      <button type="button" class="finale-search" @click="openPalette()">
        <Search :size="18" aria-hidden="true" /><span>已知道要找什么？直接搜索基准、模型或页面</span><kbd>Ctrl K</kbd>
      </button>
    </div>
  </section>
</template>
