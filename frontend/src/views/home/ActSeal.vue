<script setup lang="ts">
/**
 * 首屏文案与 AI 图标墨场；纸纹沿用全站背景，图标动效不阻塞业务入口。
 */
import { Search } from 'lucide-vue-next';
import AIInkMorph from './AIInkMorph.vue';
import { openPalette } from '@/lib/palette';
</script>

<template>
  <section class="act act-seal" id="seal">
    <div class="act-inner seal-layout">
    <div class="seal-inner">
      <p class="seal-eyebrow mono" data-seal-item>社区共建的 AI 评测平台 · THE BUREAU OF MEASURES</p>
      <h1 class="seal-title serif" data-seal-title>发布即归档，<br>评分即<em>计量。</em></h1>
      <p class="seal-lede" data-seal-item>发现和分享 AI 测试基准，把固定版本交给 Agent 执行，提交作品并查看公开排行榜。</p>
      <div class="seal-actions" data-seal-item>
        <RouterLink class="btn seal" to="/compare/quick">参加匿名对比</RouterLink>
        <RouterLink class="btn" to="/explore">进入基准库</RouterLink>
        <RouterLink class="btn" to="/rankings">查看排行榜</RouterLink>
      </div>
      <button type="button" class="seal-search" data-seal-item @click="openPalette()">
        <Search :size="18" aria-hidden="true" /><span>搜索基准、模型或页面</span><kbd>Ctrl K</kbd>
      </button>
    </div>
    <AIInkMorph />
    </div>
  </section>
</template>
