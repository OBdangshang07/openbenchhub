<script setup lang="ts">
/**
 * 账户入口版式（登录 / 注册 / 找回密码 / 确认邮箱 / Agent 授权）：
 * 左侧品牌纸面说明登录后能做什么；右侧为表单纸卡。窄屏只保留一行品牌说明。
 */
import BrandMark from '@/components/BrandMark.vue';
import { BPage } from '@/components/bureau';

withDefaults(defineProps<{ title: string; kicker?: string; wide?: boolean }>(), { kicker: '账户', wide: false });
</script>

<template>
  <BPage class="auth-page">
    <div class="auth-wrap" :class="{ wide }">
      <aside class="auth-brand" aria-label="关于账户">
        <BrandMark class="auth-mark" />
        <p class="auth-brand-name serif">OpenBenchHub</p>
        <p class="auth-brand-sub">社区共建的 AI 评测平台</p>
        <ul class="auth-points">
          <li><b>收藏与提交</b><span>收藏基准，提交作品，草稿可稍后发布。</span></li>
          <li><b>参与匿名对比</b><span>逐组投票，结束本轮后才揭晓模型身份。</span></li>
          <li><b>交给 Agent</b><span>授权 Agent 下载题目、上传作品，可随时撤销。</span></li>
        </ul>
        <RouterLink class="auth-browse" to="/explore">无需登录，先浏览基准库 →</RouterLink>
      </aside>
      <section class="auth-card" :aria-labelledby="'auth-title'">
        <p class="auth-kicker">{{ kicker }}</p>
        <h1 id="auth-title" class="auth-title">{{ title }}</h1>
        <slot />
      </section>
    </div>
  </BPage>
</template>

<style scoped>
.auth-wrap { display: grid; grid-template-columns: minmax(0, 1fr) minmax(0, 520px); max-width: 1080px; margin: 12px auto 0; border: 1px solid var(--hairline-dark); background: var(--card); box-shadow: var(--shadow-stamp-lg); }
.auth-wrap.wide { grid-template-columns: minmax(0, .8fr) minmax(0, 1.2fr); max-width: 1200px; }
.auth-brand { position: relative; padding: 40px 36px; background: var(--paper-2); border-right: 3px double var(--ink); display: flex; flex-direction: column; gap: 10px; overflow: hidden; }
.auth-brand::after { content: ""; position: absolute; right: -60px; bottom: -60px; width: 220px; height: 220px; border: 2px solid var(--seal-tint); border-radius: 50%; }
.auth-mark { width: 64px; height: 64px; overflow: visible; }
/* 品牌标记组装：墨框自左下、朱砂框与方点自右上合拢成形 */
.auth-mark :deep(.frame) { animation: mark-frame 900ms cubic-bezier(.2,.9,.25,1) both; }
.auth-mark :deep(.accent) { animation: mark-accent 900ms 120ms cubic-bezier(.2,.9,.25,1) both; }
@keyframes mark-frame { from { transform: translate(-10px, 10px); opacity: 0; } to { transform: none; opacity: 1; } }
@keyframes mark-accent { from { transform: translate(10px, -10px) rotate(8deg); opacity: 0; transform-origin: 40px 24px; } to { transform: none; opacity: 1; } }
.auth-card :deep(.auth-note) { margin: -6px 0 18px; }
.auth-card :deep(.auth-form) > .notice { margin-bottom: 14px; }
.auth-brand-name { font-size: var(--text-section-title); font-weight: 700; margin-top: 8px; }
.auth-brand-sub { font-family: var(--mono); font-size: var(--text-meta); color: var(--ink-3); letter-spacing: .08em; }
.auth-points { list-style: none; padding: 0; margin: 18px 0; display: grid; gap: 14px; }
.auth-points li { display: grid; gap: 2px; padding-left: 16px; border-left: 2px solid var(--seal); }
.auth-points b { font-family: var(--serif); }
.auth-points span { font-size: var(--text-small); color: var(--ink-2); }
.auth-browse { margin-top: auto; font-family: var(--mono); font-size: var(--text-small); }
.auth-card { padding: 40px 40px 32px; min-width: 0; }
.auth-kicker { font-family: var(--mono); font-size: var(--text-meta); color: var(--seal); letter-spacing: .14em; }
.auth-title { font-family: var(--serif); font-size: var(--text-section-title); font-weight: 700; margin: 4px 0 18px; padding-bottom: 12px; border-bottom: 3px double var(--ink); }
.auth-card :deep(.btn.seal[type="submit"]) { width: 100%; min-height: 46px; }
.auth-card :deep(.auth-alt) { margin-top: 18px; font-size: var(--text-small); color: var(--ink-3); display: flex; flex-wrap: wrap; gap: 6px 14px; }
@media (max-width: 860px) {
  .auth-wrap, .auth-wrap.wide { grid-template-columns: minmax(0, 1fr); }
  .auth-brand { border-right: 0; border-bottom: 3px double var(--ink); padding: 16px 20px; flex-direction: row; align-items: center; flex-wrap: wrap; gap: 4px 12px; }
  .auth-mark { width: 36px; height: 36px; }
  .auth-brand-name { font-size: var(--text-emphasis); margin: 0; }
  .auth-points, .auth-brand::after { display: none; }
  .auth-browse { margin: 0 0 0 auto; font-size: var(--text-meta); }
  .auth-card { padding: 22px 20px; }
}
</style>
