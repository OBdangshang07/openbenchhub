<script setup lang="ts">
/**
 * 密码字段：显示/隐藏切换（按钮带状态）、大写锁定提示；保留原生 input 的 id 与 autocomplete。
 */
import { ref } from 'vue';
import { Eye, EyeOff } from 'lucide-vue-next';

const model = defineModel<string>({ default: '' });
withDefaults(defineProps<{
  id: string;
  label: string;
  autocomplete?: string;
  placeholder?: string;
  hint?: string;
  error?: string;
  disabled?: boolean;
}>(), { autocomplete: 'current-password', placeholder: '', hint: '', error: '', disabled: false });

const visible = ref(false);
const capsLock = ref(false);
function onKey(e: KeyboardEvent): void {
  capsLock.value = typeof e.getModifierState === 'function' && e.getModifierState('CapsLock');
}
</script>

<template>
  <div class="form-field pw-field">
    <label :for="id">{{ label }}</label>
    <div class="pw-wrap">
      <input
        :id="id"
        v-model="model"
        :type="visible ? 'text' : 'password'"
        :autocomplete="autocomplete"
        :placeholder="placeholder"
        :disabled="disabled"
        :aria-invalid="!!error || undefined"
        :aria-describedby="error || hint || capsLock ? `${id}-desc` : undefined"
        @keydown="onKey"
        @keyup="onKey"
        @blur="capsLock = false"
      >
      <button type="button" class="pw-toggle" :aria-pressed="visible" :aria-label="visible ? '隐藏密码' : '显示密码'" :disabled="disabled" @click="visible = !visible">
        <EyeOff v-if="visible" :size="18" aria-hidden="true" /><Eye v-else :size="18" aria-hidden="true" />
      </button>
    </div>
    <div :id="`${id}-desc`">
      <div v-if="capsLock" class="hint caps">大写锁定已开启</div>
      <div v-if="hint" class="hint"><slot name="hint">{{ hint }}</slot></div>
      <div v-if="error" class="err">{{ error }}</div>
    </div>
  </div>
</template>

<style scoped>
.pw-wrap { position: relative; }
.pw-wrap input { padding-right: 46px !important; }
.pw-toggle { position: absolute; right: 4px; top: 50%; transform: translateY(-50%); width: 38px; height: 38px; display: grid; place-items: center; border: 0; background: none; color: var(--ink-3); cursor: pointer; border-radius: var(--radius-xs); }
.pw-toggle:hover, .pw-toggle[aria-pressed="true"] { color: var(--seal); }
.caps { color: var(--amber); }
.err { display: flex; gap: 6px; }
</style>
