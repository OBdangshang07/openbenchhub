<script setup lang="ts">
import { onUnmounted, ref, useId, watch } from 'vue';
import { createRequestGate } from '@/lib/reqseq';
import { listModelIdentities, type ModelIdentityView } from '@/lib/api/modelIdentities';

const props = withDefaults(defineProps<{
  name: string;
  modelId: string | null;
  inputId?: string;
  disabled?: boolean;
  allowUnlinked?: boolean;
}>(), { inputId: 'sub-run-model', allowUnlinked: true });
const emit = defineEmits<{
  'update:name': [string];
  'update:modelId': [string | null];
  selected: [ModelIdentityView];
}>();
const listId = `model-suggestions-${useId()}`;
const root = ref<HTMLElement | null>(null);
const options = ref<ModelIdentityView[]>([]);
const loading = ref(false);
const failed = ref(false);
const open = ref(false);
const focused = ref(false);
const activeIndex = ref(-1);
const gate = createRequestGate();
let debounce: ReturnType<typeof setTimeout> | undefined;

function discard(): void {
  gate.next(); clearTimeout(debounce);
  options.value = []; loading.value = false; failed.value = false; activeIndex.value = -1;
}
function schedule(): void {
  discard();
  if (!focused.value || props.disabled || props.modelId || !props.name.trim()) { open.value = false; return; }
  open.value = true; loading.value = true;
  debounce = setTimeout(() => void search(), 300);
}
async function search(): Promise<void> {
  const seq = gate.next(); const keyword = props.name.trim();
  try {
    const res = await listModelIdentities({ q: keyword, page: 0, size: 8 });
    if (!gate.isCurrent(seq) || props.name.trim() !== keyword || props.disabled) return;
    options.value = res?.items ?? [];
  } catch {
    if (gate.isCurrent(seq)) { failed.value = true; options.value = []; }
  } finally { if (gate.isCurrent(seq)) loading.value = false; }
}
watch(() => [props.name, props.modelId, props.disabled], schedule, { flush: 'sync' });
onUnmounted(() => { discard(); gate.invalidate(); });

function input(event: Event): void {
  if (props.disabled) return;
  focused.value = true;
  emit('update:modelId', null);
  emit('update:name', (event.target as HTMLInputElement).value);
}
function choose(model: ModelIdentityView): void {
  if (props.disabled || !model.id) return;
  discard(); open.value = false; focused.value = false;
  emit('selected', model);
  emit('update:name', model.displayName ?? props.name);
  emit('update:modelId', model.id);
}
function unlinked(): void {
  if (props.disabled) return;
  discard(); open.value = false; focused.value = false;
  emit('update:modelId', null);
}
function leave(event: FocusEvent): void {
  if (event.relatedTarget instanceof Node && root.value?.contains(event.relatedTarget)) return;
  focused.value = false; open.value = false; discard();
}
function keydown(event: KeyboardEvent): void {
  if (props.disabled) return;
  if (event.key === 'Escape') { open.value = false; discard(); return; }
  if (!open.value || !options.value.length) return;
  if (event.key === 'ArrowDown') { event.preventDefault(); activeIndex.value = (activeIndex.value + 1) % options.value.length; }
  else if (event.key === 'ArrowUp') { event.preventDefault(); activeIndex.value = activeIndex.value <= 0 ? options.value.length - 1 : activeIndex.value - 1; }
  else if (event.key === 'Enter' && activeIndex.value >= 0) {
    event.preventDefault(); const model = options.value[activeIndex.value]; if (model) choose(model);
  }
}
</script>

<template>
  <div ref="root" class="model-picker" @focusout="leave">
    <input :id="inputId" :value="name" maxlength="160" autocomplete="off" placeholder="输入模型名，如 GPT-6.1 Sol" role="combobox"
      :disabled="disabled" :aria-expanded="open" :aria-controls="listId" aria-autocomplete="list"
      :aria-activedescendant="open && activeIndex >= 0 ? `${listId}-${activeIndex}` : undefined"
      @input="input" @focus="focused = true; schedule()" @keydown="keydown">
    <div class="association" role="status">
      <template v-if="modelId"><span>已关联模型档案</span><button type="button" class="linklike" :disabled="disabled" @click="unlinked">{{ allowUnlinked ? '取消关联' : '重新选择' }}</button></template>
      <span v-else>{{ allowUnlinked ? '未关联档案，可直接按填写的模型名提交。' : '将按填写的名称匹配模型档案，新型号可直接填写。' }}</span>
    </div>
    <div v-if="open" class="dropdown">
      <p v-if="loading" class="state">正在查找相关模型…</p>
      <p v-else-if="failed" class="state">目录暂时不可用，可直接按填写的名称提交。</p>
      <p v-else-if="!options.length" class="state">未找到相关模型，可直接按填写的名称提交。</p>
      <ul :id="listId" role="listbox" aria-label="相关模型">
        <li v-for="(m, i) in options" :key="m.id">
          <button :id="`${listId}-${i}`" type="button" role="option" :aria-selected="modelId === m.id" :class="{ active: activeIndex === i }"
            @mousedown.prevent @mouseenter="activeIndex = i" @click="choose(m)">
            <b>{{ m.displayName }}</b><span>{{ m.manufacturer || '未注明供应商' }} · {{ m.status === 'CONFIRMED' ? '已确认档案' : '待确认档案' }}</span>
          </button>
        </li>
      </ul>
      <button v-if="allowUnlinked" type="button" class="unlinked" @mousedown.prevent @click="unlinked">使用「{{ name }}」，不关联档案</button>
    </div>
  </div>
</template>

<style scoped>
.model-picker { position: relative; min-width: 0; }
input { width: 100%; }
.association { display: flex; flex-wrap: wrap; gap: 12px; margin-top: 8px; color: var(--ink-3); font-size: var(--text-small); }
.dropdown { position: absolute; z-index: 30; top: 100%; left: 0; right: 0; background: var(--card); border: 1px solid var(--hairline-dark); box-shadow: 0 6px 18px rgba(34, 29, 19, .12); max-height: 320px; overflow: auto; }
.state { padding: 10px 14px; font-size: var(--text-small); color: var(--ink-2); margin: 0; }
ul { list-style: none; margin: 0; padding: 0; }
li button, .unlinked { display: flex; flex-direction: column; gap: 3px; width: 100%; padding: 10px 14px; border: 0; background: transparent; color: var(--ink); text-align: left; cursor: pointer; overflow-wrap: anywhere; }
li button.active, li button:hover { background: var(--seal-soft); }
li span { font-size: var(--text-small); color: var(--ink-3); }
.unlinked { border-top: 1px dashed var(--hairline); font-size: var(--text-small); }
</style>
