<script setup lang="ts">
import { onMounted, onBeforeUnmount, ref } from 'vue';
interface Turnstile { render: (target: HTMLElement, options: Record<string, unknown>) => string; remove: (id: string) => void; reset: (id: string) => void }
const props = defineProps<{ siteKey: string }>();
const emit = defineEmits<{ (e: 'token', value: string): void }>();
const element = ref<HTMLElement | null>(null);
const error = ref('');
let id: string | null = null;
let disposed = false;
const api = () => (window as Window & { turnstile?: Turnstile }).turnstile;
async function load(): Promise<void> {
  error.value = '';
  try {
    if (!api()) await new Promise<void>((resolve, reject) => {
      let script = document.querySelector<HTMLScriptElement>('script[data-obh-turnstile]');
      if (!script) { script = document.createElement('script'); script.src = 'https://challenges.cloudflare.com/turnstile/v0/api.js?render=explicit'; script.async = true; script.dataset.obhTurnstile = '1'; document.head.append(script); }
      const timer = window.setTimeout(() => { cleanup(); script?.remove(); reject(new Error('timeout')); }, 30000);
      const done = () => { cleanup(); resolve(); };
      const failed = () => { cleanup(); script?.remove(); reject(new Error('load')); };
      const cleanup = () => { clearTimeout(timer); script?.removeEventListener('load', done); script?.removeEventListener('error', failed); };
      script.addEventListener('load', done); script.addEventListener('error', failed);
      if (api()) done();
    });
    if (disposed || !element.value) return;
    const turnstile = api(); if (!turnstile) throw new Error('unavailable');
    if (id !== null) turnstile.remove(id);
    id = turnstile.render(element.value, { sitekey: props.siteKey, action: 'register', size: 'flexible', callback: (token: string) => emit('token', token), 'expired-callback': () => emit('token', ''), 'error-callback': () => { emit('token', ''); error.value = '人机验证暂时不可用，请重试。'; } });
  } catch { if (!disposed) error.value = '人机验证加载失败，请检查网络后重试。'; }
}
function reset(): void { emit('token', ''); if (id !== null) api()?.reset(id); }
defineExpose({ reset });
onMounted(() => { void load(); });
onBeforeUnmount(() => { disposed = true; if (id !== null) api()?.remove(id); emit('token', ''); });
</script>
<template><div><div ref="element"></div><p v-if="error" class="err" role="alert">{{ error }} <button type="button" class="btn sm" @click="load">重试验证</button></p></div></template>
