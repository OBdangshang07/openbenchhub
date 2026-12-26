<script setup lang="ts">
import { computed, onBeforeUnmount, ref, watch } from 'vue';
import { imageDefinition, type ImageDefinition } from '@/lib/api/images';
import ImageGallery from './ImageGallery.vue';
import BMeter from './bureau/BMeter.vue';
const props=defineProps<{versionId:string; modelValue:string}>();const emit=defineEmits<{ 'update:modelValue':[value:string] }>();
const definition=ref<ImageDefinition>();const error=ref('');const page=ref(0);let sequence=0;
watch(()=>props.versionId,async id=>{const seq=++sequence;definition.value=undefined;page.value=0;try{const d=await imageDefinition(id);if(seq===sequence)definition.value=d;}catch(ex){if(seq===sequence)error.value=(ex as Error).message;}},{immediate:true});
onBeforeUnmount(()=>{sequence++;});
const answers=computed<Record<string,string>>(()=>{try{const data=JSON.parse(props.modelValue||'{}');return data&&typeof data==='object'&&!Array.isArray(data)?data:{};}catch{return {};}});
const cases=computed(()=>definition.value?.cases??[]);const shown=computed(()=>cases.value.slice(page.value*10,(page.value+1)*10));
const done=computed(()=>cases.value.filter(c=>answers.value[c.id!]?.trim()).length);
function set(id:string,event:Event){emit('update:modelValue',JSON.stringify({...answers.value,[id]:(event.target as HTMLTextAreaElement).value}));}
</script>
<template>
 <div><div class="va-progress"><BMeter :value="done" :max="Math.max(1, cases.length)" :decimals="0" tone="olive" label="已填写题数" /><span class="hint">已填写 {{ done }} / {{ cases.length }} 题。可以提交部分答案，漏答不记零分；完整题目成绩才进入正式统计。</span></div><p v-if="error" class="err">{{ error }}</p>
  <div v-for="c in shown" :key="c.id" class="aside-block va-case" :class="{ answered: !!(answers[c.id!] ?? '').trim() }"><h4>{{ c.id }}<span v-if="(answers[c.id!] ?? '').trim()" class="va-done">已作答</span></h4><p>{{ c.prompt }}</p>
   <ImageGallery :images="c.images?.map(i=>({id:i.imageId,displayUrl:`/api/v1/assets/${i.assetId}/images/${i.imageId}/display`,thumbUrl:`/api/v1/assets/${i.assetId}/images/${i.imageId}/thumb`}))" />
   <label :for="c.id">你的答案</label><textarea :id="c.id" :value="answers[c.id!]??''" rows="2" @input="set(c.id!,$event)"></textarea>
  </div>
  <div class="action-row"><button type="button" class="btn sm" :disabled="page===0" @click="page--">上一页</button><span>{{ page+1 }} / {{ Math.max(1,Math.ceil(cases.length/10)) }}</span><button type="button" class="btn sm" :disabled="(page+1)*10>=cases.length" @click="page++">下一页</button></div>
 </div>
</template>
<style scoped>
.va-progress { display: grid; gap: 4px; margin-bottom: 12px; }
.va-case { background: var(--card); border-left: 3px solid var(--hairline-dark); transition: border-color var(--dur-base); }
.va-case.answered { border-left-color: var(--olive); }
.va-case h4 { display: flex; justify-content: space-between; align-items: baseline; }
.va-done { font-size: 12px; color: var(--olive); letter-spacing: .04em; }
.va-case label { display: block; margin: 10px 0 6px; font-weight: 600; font-size: var(--text-small); }
.va-case textarea { width: 100%; border: 1px solid var(--hairline-dark); background: var(--paper); padding: 8px 10px; font-family: var(--mono); font-size: var(--text-small); }
.va-case textarea:focus { outline: none; border-color: var(--seal); box-shadow: 0 0 0 3px var(--seal-soft); }
</style>
