<script setup lang="ts">
/**
 * 菜单按钮：button[aria-haspopup=menu] + role=menu 浮层。
 * 打开后聚焦首项；↑/↓/Home/End 移动，Escape 关闭并回到按钮，Tab 关闭；
 * 点击外部关闭；选择项后自动关闭（BMenuItem 通过 inject 取得 close）。
 * 菜单项可以是链接（保留原生新标签打开等行为）或按钮。
 */
import { nextTick, onBeforeUnmount, provide, ref, useId, watch } from 'vue';
import { useRoute } from 'vue-router';
import { MENU_CLOSE } from './menu-context';

const props = withDefaults(defineProps<{
  /** 按钮可访问名称（按钮内只有图标时必填） */
  label?: string;
  align?: 'start' | 'end';
  buttonClass?: string | string[] | Record<string, boolean>;
  /** 菜单宽度（CSS 值） */
  width?: string;
  disabled?: boolean;
}>(), { label: undefined, align: 'start', buttonClass: 'btn', width: undefined, disabled: false });

const emit = defineEmits<{ (e: 'open'): void; (e: 'close'): void }>();

const id = useId();
const open = ref(false);
const root = ref<HTMLElement | null>(null);
const trigger = ref<HTMLButtonElement | null>(null);
const panel = ref<HTMLElement | null>(null);

function items(): HTMLElement[] {
  return [...(panel.value?.querySelectorAll<HTMLElement>('[role="menuitem"],[role="menuitemradio"],[role="menuitemcheckbox"]') ?? [])]
    .filter((el) => el.getAttribute('aria-disabled') !== 'true');
}

async function show(focus: 'first' | 'last' = 'first'): Promise<void> {
  if (props.disabled) return;
  open.value = true;
  emit('open');
  await nextTick();
  const list = items();
  const current = list.find((el) => el.getAttribute('aria-checked') === 'true');
  (current ?? (focus === 'last' ? list.at(-1) : list[0]))?.focus();
}

function close(restore = false): void {
  if (!open.value) return;
  open.value = false;
  emit('close');
  if (restore) trigger.value?.focus();
}

provide(MENU_CLOSE, () => close(true));

function toggle(): void {
  if (open.value) close(true);
  else void show();
}

function onTriggerKey(e: KeyboardEvent): void {
  if (e.key === 'ArrowDown' || e.key === 'ArrowUp') {
    e.preventDefault();
    void show(e.key === 'ArrowUp' ? 'last' : 'first');
  }
}

function onPanelKey(e: KeyboardEvent): void {
  const list = items();
  const i = list.indexOf(document.activeElement as HTMLElement);
  if (e.key === 'Escape') { e.preventDefault(); e.stopPropagation(); close(true); return; }
  if (e.key === 'Tab') { close(false); return; }
  let next: HTMLElement | undefined;
  if (e.key === 'ArrowDown') next = list[(i + 1) % list.length];
  else if (e.key === 'ArrowUp') next = list[(i - 1 + list.length) % list.length];
  else if (e.key === 'Home') next = list[0];
  else if (e.key === 'End') next = list.at(-1);
  if (next) { e.preventDefault(); next.focus(); }
}

function onDocPointer(e: Event): void {
  if (open.value && root.value && !root.value.contains(e.target as Node)) close(false);
}
watch(open, (v) => {
  if (v) document.addEventListener('pointerdown', onDocPointer, true);
  else document.removeEventListener('pointerdown', onDocPointer, true);
});
onBeforeUnmount(() => document.removeEventListener('pointerdown', onDocPointer, true));

/* 路由变化（含菜单内链接跳转）后收起 */
const route = useRoute();
watch(() => route?.fullPath, () => close(false));

defineExpose({ close, show });
</script>

<template>
  <div ref="root" class="b-menu" :class="{ open }">
    <button
      :id="`${id}-btn`"
      ref="trigger"
      type="button"
      :class="buttonClass"
      aria-haspopup="menu"
      :aria-expanded="open"
      :aria-controls="`${id}-menu`"
      :aria-label="label"
      :disabled="disabled"
      @click="toggle"
      @keydown="onTriggerKey"
    ><slot name="button" :open="open" /></button>
    <Transition name="b-pop">
      <div
        v-show="open"
        :id="`${id}-menu`"
        ref="panel"
        class="b-menu-panel"
        :class="`a-${align}`"
        role="menu"
        :aria-labelledby="`${id}-btn`"
        :style="width ? { width } : undefined"
        @keydown="onPanelKey"
      >
        <slot :close="() => close(true)" />
      </div>
    </Transition>
  </div>
</template>
