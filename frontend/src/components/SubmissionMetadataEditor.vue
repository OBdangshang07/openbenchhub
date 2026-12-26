<script setup lang="ts">
import { computed, ref, useId, watch } from 'vue';
import type { SubmissionView } from '@/lib/types';
import { updateModelMetadata, batchModelMetadata, modelMetadataHistory } from '@/lib/api/submissions';
import type { BodyOf } from '@/lib/client';
import { metadataSourceLabel, reasoningLabel } from '@/lib/model-metadata';
import { formatDateTime, shortId } from '@/lib/format';
import { useToastStore } from '@/stores/toast';
import ModelPicker from './ModelPicker.vue';

const props = withDefaults(defineProps<{ submissions: SubmissionView[]; alwaysOpen?: boolean }>(), { alwaysOpen: false });
const emit = defineEmits<{ saved: []; refresh: []; busy: [boolean] }>();
const toast = useToastStore();
const inputId = `metadata-model-${useId()}`;
const editing = ref(false);
const busy = ref(false);
const editModel = ref(true);
const editReasoning = ref(true);
const model = ref('');
const modelId = ref<string | null>(null);
const modelStatus = ref<'CONFIRMED' | 'UNKNOWN'>('CONFIRMED');
const reasoningStatus = ref<'CONFIRMED' | 'UNKNOWN' | 'NOT_OFFERED'>('UNKNOWN');
const effort = ref('');
const note = ref('');
const history = ref<Awaited<ReturnType<typeof modelMetadataHistory>>>([]);
const historyBusy = ref(false);
const historyError = ref(false);
const batch = computed(() => props.submissions.length > 1);
const first = computed(() => props.submissions[0]);
const editable = computed(() => props.submissions.length > 0 && props.submissions.every(s => s.modelMetadata?.canEdit));
const open = computed(() => props.alwaysOpen || editing.value);

watch(() => props.submissions, () => {
  const metadata = first.value?.modelMetadata;
  editing.value = false;
  editModel.value = !batch.value;
  editReasoning.value = !batch.value;
  model.value = batch.value ? '' : metadata?.model || first.value?.run?.model || '';
  modelId.value = batch.value ? null : metadata?.modelIdentityId ?? null;
  modelStatus.value = model.value ? 'CONFIRMED' : 'UNKNOWN';
  effort.value = batch.value ? '' : metadata?.reasoningEffort || '';
  reasoningStatus.value = metadata?.reasoningStatus === 'NOT_OFFERED' ? 'NOT_OFFERED' : effort.value ? 'CONFIRMED' : 'UNKNOWN';
  note.value = '';
  history.value = [];
  historyError.value = false;
}, { immediate: true });
watch(busy, value => emit('busy', value));

async function save(): Promise<void> {
  if (busy.value || !editable.value) return;
  if (!editModel.value && !editReasoning.value) { toast.push('info', '请选择要修改的字段。'); return; }
  if (editModel.value && modelStatus.value === 'CONFIRMED' && !model.value.trim()) { toast.push('info', '请填写实际型号，或选择型号不清楚。'); return; }
  if (editReasoning.value && reasoningStatus.value === 'CONFIRMED' && !effort.value.trim()) { toast.push('info', '请填写实际推理档位。'); return; }
  const change: NonNullable<BodyOf<'/api/v1/submissions/{id}/model-metadata', 'put'>['change']> = { note: note.value.trim() || null };
  if (editModel.value) {
    change.modelStatus = modelStatus.value;
    change.model = modelStatus.value === 'CONFIRMED' ? model.value.trim() : null;
    change.modelIdentityId = modelStatus.value === 'CONFIRMED' ? modelId.value : null;
  }
  if (editReasoning.value) {
    change.reasoningStatus = reasoningStatus.value;
    change.reasoningEffort = reasoningStatus.value === 'CONFIRMED' ? effort.value.trim() : null;
  }
  busy.value = true;
  try {
    if (batch.value) {
      await batchModelMetadata({ targets: props.submissions.map(s => ({ id: s.id!, revision: s.modelMetadata?.revision ?? 0 })), change });
    } else {
      await updateModelMetadata(first.value!.id!, { revision: first.value!.modelMetadata?.revision ?? 0, change });
    }
    toast.ok(batch.value ? `已更新 ${props.submissions.length} 份作品的模型信息。` : '模型信息已保存。');
    editing.value = false;
    emit('saved');
  } catch (error) { toast.error(error, '保存失败，请刷新后核对最新信息'); }
  finally { busy.value = false; }
}

async function loadHistory(event: Event): Promise<void> {
  if (!(event.target as HTMLDetailsElement).open || !first.value?.id || historyBusy.value) return;
  const id = first.value.id;
  historyBusy.value = true;
  historyError.value = false;
  try {
    const rows = await modelMetadataHistory(id);
    if (first.value?.id === id) history.value = rows;
  } catch { if (first.value?.id === id) historyError.value = true; }
  finally { historyBusy.value = false; }
}
</script>

<template>
  <section class="metadata-editor panel" aria-label="模型信息">
    <div class="metadata-heading">
      <h2 class="section-title">{{ batch ? '批量填写模型信息' : '模型信息' }}</h2>
      <button v-if="editable && !alwaysOpen" class="btn sm" :disabled="busy" @click="editing = !editing">{{ editing ? '收起' : first?.modelMetadata?.pending ? '填写模型信息' : '修改模型信息' }}</button>
    </div>
    <template v-if="!batch">
      <dl class="metadata-summary">
        <div><dt>模型</dt><dd>{{ first?.modelMetadata?.model || first?.run?.model || '型号不清楚' }}<span class="prov">{{ metadataSourceLabel(first?.modelMetadata?.modelSource) }}{{ first?.modelMetadata?.modelStatus === 'PENDING' ? ' · 待确认' : '' }}</span></dd></div>
        <div><dt>推理强度</dt><dd>{{ reasoningLabel(first?.modelMetadata) }}<span class="prov">{{ metadataSourceLabel(first?.modelMetadata?.reasoningSource) }}</span></dd></div>
      </dl>
      <p v-if="first?.modelMetadata?.modelStatus === 'PENDING'" class="notice">请上传者核对实际使用的型号。确认归属后，这份作品的结果会汇总到相应模型。</p>
    </template>
    <form v-if="open && editable" class="metadata-form" @submit.prevent="save">
      <p class="prov">请根据实际使用的客户端核对型号与档位，未知设置可以明确选择不清楚。</p>
      <ul v-if="batch" class="metadata-targets" aria-label="本次修改的作品">
        <li v-for="s in submissions" :key="s.id"><b>{{ s.benchmarkTitle || '固定基准' }}<span v-if="s.benchmarkVersion"> · v{{ s.benchmarkVersion }}</span></b><br>{{ s.run?.model || '未填写型号' }} · {{ shortId(s.id) }} · {{ reasoningLabel(s.modelMetadata) }}</li>
      </ul>
      <label v-if="batch" class="metadata-check"><input v-model="editModel" type="checkbox" :disabled="busy">修改模型</label>
      <div v-if="editModel" class="metadata-fields">
        <label>型号状态<select v-model="modelStatus" :disabled="busy" aria-label="型号状态"><option value="CONFIRMED">填写实际型号</option><option value="UNKNOWN">型号不清楚</option></select></label>
        <div v-if="modelStatus === 'CONFIRMED'"><label :for="inputId">实际模型名称</label><ModelPicker :input-id="inputId" v-model:name="model" v-model:model-id="modelId" :allow-unlinked="false" :disabled="busy" /></div>
      </div>
      <label v-if="batch" class="metadata-check"><input v-model="editReasoning" type="checkbox" :disabled="busy">修改推理强度</label>
      <div v-if="editReasoning" class="metadata-fields">
        <label>推理强度<select v-model="reasoningStatus" :disabled="busy" aria-label="推理强度状态"><option value="CONFIRMED">填写实际档位</option><option value="UNKNOWN">不清楚</option><option value="NOT_OFFERED">工具未提供设置</option></select></label>
        <label v-if="reasoningStatus === 'CONFIRMED'">实际档位<input v-model="effort" maxlength="80" list="metadata-efforts" :disabled="busy" placeholder="如 high、xhigh 或自定义档位" aria-label="实际档位"></label>
        <datalist id="metadata-efforts"><option value="low" /><option value="medium" /><option value="high" /><option value="xhigh" /><option value="max" /><option value="ultra" /></datalist>
      </div>
      <label>更正备注（选填）<textarea v-model="note" rows="2" maxlength="1000" :disabled="busy" /></label>
      <p class="prov">保存后更新当前作品信息和模型统计，更正记录可追溯。</p>
      <div class="metadata-actions"><button class="btn seal" type="submit" :disabled="busy || (!editModel && !editReasoning)">{{ busy ? '保存中…' : batch ? `确认更新 ${submissions.length} 份作品` : '确认并保存' }}</button><button class="btn" type="button" :disabled="busy" @click="emit('refresh')">刷新信息</button></div>
    </form>
    <details v-if="!batch && first?.id && !alwaysOpen" class="metadata-history" @toggle="loadHistory">
      <summary>查看更正记录</summary>
      <p v-if="historyBusy" role="status">正在读取记录…</p>
      <p v-else-if="historyError" role="alert">读取失败，请重新展开以重试。</p>
      <p v-else-if="!history?.length" class="prov">暂无更正记录。</p>
      <ol v-else><li v-for="item in history" :key="item.revision"><p>{{ item.actorDisplayName }} · {{ formatDateTime(item.createdAt) }}</p><p>模型 {{ item.before?.model || '未知' }} → {{ item.after?.model || '未知' }}</p><p>推理强度 {{ reasoningLabel(item.before) }} → {{ reasoningLabel(item.after) }}</p><p v-if="item.note" class="prov">{{ item.note }}</p></li></ol>
    </details>
  </section>
</template>

<style scoped>
.metadata-editor, .metadata-form { display:grid; gap:16px; min-width:0; }
.metadata-heading, .metadata-actions { display:flex; align-items:center; justify-content:space-between; flex-wrap:wrap; gap:12px; }
.metadata-heading .section-title { margin:0; }
.metadata-summary { display:grid; grid-template-columns:repeat(2,minmax(0,1fr)); gap:16px; margin:0; }
.metadata-summary dt { color:var(--ink-3); font-size:var(--text-small); }
.metadata-summary dd { margin:6px 0 0; overflow-wrap:anywhere; }
.metadata-summary .prov { display:block; margin-top:4px; }
.metadata-fields { display:grid; grid-template-columns:repeat(2,minmax(0,1fr)); gap:14px; }
.metadata-form label { display:grid; gap:6px; font-size:var(--text-small); }
.metadata-form input, .metadata-form select, .metadata-form textarea { width:100%; min-width:0; }
.metadata-form .metadata-check { display:flex; align-items:center; gap:10px; }
.metadata-check input { width:auto; }
.metadata-targets { max-height:220px; overflow:auto; padding-left:24px; overflow-wrap:anywhere; }
.metadata-history summary { cursor:pointer; }
.metadata-history li { border-bottom:1px solid var(--hairline); padding:12px 0; overflow-wrap:anywhere; }
@media(max-width:640px) { .metadata-summary, .metadata-fields { grid-template-columns:minmax(0,1fr); } .metadata-actions .btn { flex:1 1 150px; } }
</style>
