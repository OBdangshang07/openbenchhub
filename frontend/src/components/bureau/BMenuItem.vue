<script setup lang="ts">
/**
 * 菜单项：有 to 时渲染为站内链接（保留中键/新标签打开），有 href 时为外部链接，否则为按钮。
 * checked 不为 undefined 时作为单选项（menuitemradio）。
 */
import { inject } from 'vue';
import type { RouteLocationRaw } from 'vue-router';
import { MENU_CLOSE } from './menu-context';

const props = withDefaults(defineProps<{
  to?: RouteLocationRaw;
  href?: string;
  danger?: boolean;
  disabled?: boolean;
  checked?: boolean;
  hint?: string;
}>(), { to: undefined, href: undefined, danger: false, disabled: false, checked: undefined, hint: '' });

const emit = defineEmits<{ (e: 'select', ev: Event): void }>();
const close = inject(MENU_CLOSE, () => {});

function activate(ev: Event): void {
  if (props.disabled) { ev.preventDefault(); return; }
  emit('select', ev);
  close();
}
</script>

<template>
  <RouterLink
    v-if="to"
    :to="to"
    class="b-menu-item"
    :class="{ danger }"
    role="menuitem"
    tabindex="-1"
    :aria-disabled="disabled || undefined"
    @click="activate"
  ><span class="b-mi-label"><slot /></span><span v-if="hint" class="b-mi-hint">{{ hint }}</span></RouterLink>
  <a
    v-else-if="href"
    :href="href"
    class="b-menu-item"
    :class="{ danger }"
    role="menuitem"
    tabindex="-1"
    target="_blank"
    rel="noopener noreferrer"
    :aria-disabled="disabled || undefined"
    @click="activate"
  ><span class="b-mi-label"><slot /></span><span v-if="hint" class="b-mi-hint">{{ hint }}</span></a>
  <button
    v-else
    type="button"
    class="b-menu-item"
    :class="{ danger, checked }"
    :role="checked === undefined ? 'menuitem' : 'menuitemradio'"
    :aria-checked="checked === undefined ? undefined : checked"
    tabindex="-1"
    :aria-disabled="disabled || undefined"
    @click="activate"
  ><span class="b-mi-check" v-if="checked !== undefined" aria-hidden="true">{{ checked ? '●' : '' }}</span><span class="b-mi-label"><slot /></span><span v-if="hint" class="b-mi-hint">{{ hint }}</span></button>
</template>
