<script setup lang="ts">
/**
 * 系统页（403 / 404）：一方大印说明状况，下方给出可用的出口。
 * 印章落下动画只在进入时播放一次；印面使用落印层定义的粗糙边缘滤镜（#seal-rough）。
 */
import { Search } from 'lucide-vue-next';
import { openPalette } from '@/lib/palette';
import { BPage } from '@/components/bureau';

defineProps<{ seal: string; code: string; title: string; detail: string }>();
</script>

<template>
  <BPage class="system-page">
    <div class="sys-wrap">
      <svg class="sys-seal" viewBox="0 0 160 160" aria-hidden="true">
        <g filter="url(#seal-rough)">
          <rect x="8" y="8" width="144" height="144" rx="10" fill="none" stroke="currentColor" stroke-width="9" />
          <rect x="22" y="22" width="116" height="116" rx="4" fill="none" stroke="currentColor" stroke-width="2" />
          <text x="80" y="96" text-anchor="middle" class="sys-seal-text">{{ seal }}</text>
          <text x="80" y="124" text-anchor="middle" class="sys-seal-code">{{ code }}</text>
        </g>
      </svg>
      <div class="sys-text">
        <h1 class="b-page-title">{{ title }}</h1>
        <p class="sys-detail">{{ detail }}</p>
        <div class="sys-actions"><slot /></div>
        <button type="button" class="sys-search" @click="openPalette()"><Search :size="18" aria-hidden="true" /><span>搜索基准、模型或页面</span><kbd>Ctrl K</kbd></button>
      </div>
    </div>
  </BPage>
</template>

<style scoped>
.sys-wrap { display: grid; grid-template-columns: auto minmax(0, 560px); gap: clamp(24px, 5vw, 72px); align-items: center; justify-content: center; padding: clamp(24px, 6vh, 72px) 0; }
.sys-seal { width: clamp(140px, 18vw, 220px); height: auto; color: var(--seal); transform: rotate(-8deg); animation: sys-drop 900ms cubic-bezier(.3, 1.45, .5, 1) both; mix-blend-mode: multiply; }
.sys-seal-text { font-family: var(--serif); font-weight: 700; font-size: 58px; fill: currentColor; }
.sys-seal-code { font-family: var(--mono); font-size: 13px; letter-spacing: .3em; fill: currentColor; }
@keyframes sys-drop { 0% { transform: translateY(-30px) scale(1.5) rotate(-18deg); opacity: 0; } 60% { transform: scale(.96) rotate(-7deg); opacity: 1; } 100% { transform: rotate(-8deg); } }
.sys-detail { margin: 10px 0 18px; color: var(--ink-2); overflow-wrap: anywhere; }
.sys-actions { display: flex; flex-wrap: wrap; gap: 10px; margin-bottom: 18px; }
.sys-search { display: flex; align-items: center; gap: 10px; width: 100%; max-width: 420px; min-height: 44px; padding: 0 12px; border: 1px dashed var(--hairline-dark); background: transparent; color: var(--ink-3); cursor: pointer; font-family: var(--mono); font-size: var(--text-small); text-align: left; }
.sys-search span { flex: 1; }
.sys-search:hover { border-color: var(--seal); color: var(--ink-2); }
@media (max-width: 700px) { .sys-wrap { grid-template-columns: minmax(0, 1fr); justify-items: start; } }
</style>
