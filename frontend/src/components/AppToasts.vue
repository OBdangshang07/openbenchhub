<script setup lang="ts">
/**
 * 提示栈：自右下滑入，自动消失的提示带计时细线；悬停或聚焦时暂停计时。
 * 错误提示须手动关闭（role=alert）。
 */
import { AlertTriangle, Check, Info, X } from 'lucide-vue-next';
import { useToastStore } from '@/stores/toast';

const toast = useToastStore();

const TITLES = { error: '未完成', ok: '已完成', info: '提示' } as const;
</script>

<template>
  <div class="toasts" aria-live="polite">
    <TransitionGroup name="toast">
      <div
        v-for="t in toast.toasts"
        :key="t.id"
        class="toast"
        :class="[t.kind, { paused: t.paused }]"
        :role="t.kind === 'error' ? 'alert' : 'status'"
        @mouseenter="toast.pause(t.id)"
        @mouseleave="toast.resume(t.id)"
        @focusin="toast.pause(t.id)"
        @focusout="toast.resume(t.id)"
      >
        <span class="t-icon" aria-hidden="true">
          <AlertTriangle v-if="t.kind === 'error'" :size="18" />
          <Check v-else-if="t.kind === 'ok'" :size="18" />
          <Info v-else :size="18" />
        </span>
        <div class="t-main">
          <div class="t-head">
            <div class="t-title">{{ TITLES[t.kind] }}</div>
            <button type="button" class="icon-btn" aria-label="关闭提示" @click="toast.dismiss(t.id)"><X aria-hidden="true" /></button>
          </div>
          <div class="t-msg">{{ t.message }}</div>
          <div v-if="t.requestId" class="t-req">requestId: {{ t.requestId }}</div>
        </div>
        <span v-if="t.ttl > 0" class="t-timer" :style="{ animationDuration: `${t.ttl}ms` }" aria-hidden="true"></span>
      </div>
    </TransitionGroup>
  </div>
</template>
