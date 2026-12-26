<script setup lang="ts">
/**
 * 档案局对话框：纸面卡片覆层。父组件用 v-if 控制显隐。
 * 用法：
 * <BDialog v-if="show" title="提示" @close="show = false">
 *   内容
 *   <template #foot><button class="btn seal">确认</button></template>
 * </BDialog>
 */
import { nextTick, onMounted, onBeforeUnmount, ref, useId } from 'vue';
import { X } from 'lucide-vue-next';

const props = defineProps<{
  title: string;
  /** 危险操作（下架/撤销等）时置 true，标题旁盖朱记 */
  danger?: boolean;
  wide?: boolean;
  busy?: boolean;
}>();

const emit = defineEmits<{ (e: 'close'): void }>();
const titleId = `dlg-${useId()}`;
const dialog = ref<HTMLElement | null>(null);
const previousFocus = document.activeElement instanceof HTMLElement ? document.activeElement : null;
const previousOverflow = document.body.style.overflow;
const focusable = () => [...(dialog.value?.querySelectorAll<HTMLElement>('button:not(:disabled),input:not(:disabled),textarea:not(:disabled),select:not(:disabled),a[href],[tabindex="0"]') ?? [])].filter((el) => el.getClientRects().length > 0);
onMounted(async () => {
  document.body.style.overflow = 'hidden';
  await nextTick();
  (focusable()[0] ?? dialog.value)?.focus();
});
onBeforeUnmount(() => {
  document.body.style.overflow = previousOverflow;
  if (previousFocus?.isConnected) previousFocus.focus();
});
function trapTab(event: KeyboardEvent): void {
  const list = focusable();
  if (!list.length) { event.preventDefault(); dialog.value?.focus(); return; }
  if (event.shiftKey && document.activeElement === list[0]) { event.preventDefault(); list.at(-1)?.focus(); }
  else if (!event.shiftKey && document.activeElement === list.at(-1)) { event.preventDefault(); list[0]?.focus(); }
}

function onOverlay(e: MouseEvent): void {
  if (e.target === e.currentTarget) close();
}
function close(): void { if (!props.busy) emit('close'); }
</script>

<template>
  <Teleport to="body">
    <Transition name="b-dialog" appear>
      <div class="admin-dialog-overlay" @mousedown="onOverlay">
        <div ref="dialog" class="admin-dialog" :class="{ wide, danger }" role="dialog" aria-modal="true" tabindex="-1" :aria-labelledby="titleId" :aria-busy="busy" @keydown.esc.stop.prevent="close" @keydown.tab="trapTab">
          <div class="admin-dialog-head" :class="{ danger }">
            <span v-if="danger" class="dlg-seal" aria-hidden="true">慎</span>
            <h3 :id="titleId">{{ title }}</h3>
            <button type="button" class="admin-dialog-x" aria-label="关闭" :disabled="busy" @click="close"><X :size="20" aria-hidden="true" /></button>
          </div>
          <div class="admin-dialog-body">
            <slot />
          </div>
          <div v-if="$slots.foot" class="admin-dialog-foot">
            <slot name="foot" />
          </div>
        </div>
      </div>
    </Transition>
  </Teleport>
</template>

<style scoped>
.admin-dialog-overlay {
  position: fixed; inset: 0; z-index: var(--z-dialog);
  background: rgba(34, 29, 19, .42);
  display: grid; place-items: center; padding: 24px;
}
.admin-dialog {
  width: min(560px, 100%); max-height: 86vh; max-height: 86dvh;
  min-height: 0;
  display: flex; flex-direction: column;
  background: var(--card);
  border: 1px solid var(--hairline-dark);
  box-shadow: var(--shadow-stamp-lg), var(--shadow-3);
  padding: 22px 26px 20px;
  position: relative;
}
.admin-dialog::before {
  content: ""; position: absolute; inset: 5px; border: 1px solid var(--hairline); pointer-events: none;
}
.admin-dialog.danger { border-top: 3px solid var(--seal); }
.admin-dialog-head {
  flex: none; position: relative;
  display: flex; align-items: center; gap: 12px;
  border-bottom: 3px double var(--ink); padding-bottom: 12px; margin-bottom: 16px;
}
.admin-dialog.wide { width: min(960px, 100%); }
.admin-dialog-head h3 { font-family: var(--serif); font-size: var(--text-card-title); font-weight: 700; flex: 1; min-width: 0; overflow-wrap: anywhere; }
.admin-dialog-head.danger h3 { color: var(--seal); }
.dlg-seal {
  flex: none; width: 32px; height: 32px; display: grid; place-items: center;
  border: 2px solid var(--seal); color: var(--seal); border-radius: var(--radius-xs);
  font-family: var(--serif); font-weight: 700; font-size: var(--text-small); transform: rotate(-6deg);
}
.admin-dialog-x {
  flex: none; display: grid; place-items: center; width: 36px; height: 36px;
  border: 1px solid transparent; background: none; cursor: pointer; color: var(--ink-3); border-radius: var(--radius-xs);
  transition: color var(--dur-fast), border-color var(--dur-fast), transform var(--dur-base) var(--ease-out-emphasis);
}
.admin-dialog-x:hover { color: var(--seal); border-color: var(--hairline-dark); transform: rotate(90deg); }
.admin-dialog-x:focus-visible { outline: 2px solid var(--seal); outline-offset: 2px; }
.admin-dialog-body { position: relative; font-size: var(--text-small); color: var(--ink-2); flex: 1 1 auto; min-height: 0; overflow-y: auto; overscroll-behavior: contain; }
.admin-dialog-foot {
  flex: none; position: relative;
  display: flex; flex-wrap: wrap; gap: 10px; justify-content: flex-end;
  border-top: 1px solid var(--hairline); padding-top: 14px; margin-top: 16px;
}

/* 进入：遮罩淡入，纸面自下方 12px 升起并略微放大落定 */
.b-dialog-enter-active { transition: opacity var(--dur-base) ease; }
.b-dialog-enter-active .admin-dialog { transition: transform var(--dur-slow) var(--ease-out-emphasis), opacity var(--dur-base) ease; }
.b-dialog-enter-from { opacity: 0; }
.b-dialog-enter-from .admin-dialog { transform: translateY(12px) scale(.98); opacity: 0; }

/* 小屏：弹窗贴近屏边、底部操作不被键盘/home 条遮挡。
   overlay 是 grid 且行轨为 auto，百分比 max-height 会被忽略，必须用视口单位明确上限。 */
@media (max-width: 640px) {
  .admin-dialog-overlay {
    place-items: end stretch;
    padding: max(12px, env(safe-area-inset-top, 0px)) 0 0;
  }
  .admin-dialog {
    width: 100%;
    max-height: calc(100vh - 24px - env(safe-area-inset-top, 0px));
    max-height: calc(100dvh - 24px - env(safe-area-inset-top, 0px));
    padding: 16px 18px calc(16px + env(safe-area-inset-bottom, 0px));
  }
  .admin-dialog::before { display: none; }
  .admin-dialog-head h3 { font-size: var(--text-emphasis); }
  .admin-dialog-x { width: 44px; height: 44px; }
  .admin-dialog-foot .btn { flex: 1 1 auto; text-align: center; min-height: 44px; }
  .b-dialog-enter-from .admin-dialog { transform: translateY(40px); }
}
</style>
