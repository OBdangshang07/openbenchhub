<script setup lang="ts">
import { computed,onBeforeUnmount,ref,watch } from 'vue';
import { ApiError } from '@/lib/client';
import { imageDefinition,getImageKey,putImageKey } from '@/lib/api/images';
const props=defineProps<{versionId:string;disabled?:boolean}>();
const emit=defineEmits<{saved:[];busy:[value:boolean];dirty:[value:boolean]}>();
const answers=ref<Record<string,string>>({});const ids=ref<string[]>([]);const page=ref(0);const sensitive=ref(false);const busy=ref(false);const loading=ref(true);const failed=ref(false);const message=ref('');let sequence=0;
function pending(value:boolean){busy.value=value;emit('busy',value);}
watch([answers,sensitive],()=>{if(!loading.value)emit('dirty',true);},{deep:true,flush:'sync'});
watch(()=>props.versionId,async id=>{
  const seq=++sequence;loading.value=true;failed.value=false;answers.value={};ids.value=[];page.value=0;sensitive.value=false;message.value='';
  try{const d=await imageDefinition(id);if(seq!==sequence)return;ids.value=(d?.cases??[]).map(c=>c.id!);
    try{const k=await getImageKey(id);if(seq!==sequence)return;answers.value=Object.fromEntries(Object.entries(k?.answers??{}).map(([key,list])=>[key,list.join('\n')]));sensitive.value=k?.caseSensitive??false;}
    catch(ex){if(!(ex instanceof ApiError&&ex.isNotFound))throw ex;}
  }catch(ex){if(seq===sequence){failed.value=true;message.value=(ex as Error).message;}}
  finally{if(seq===sequence){loading.value=false;emit('dirty',false);}}
},{immediate:true});
onBeforeUnmount(()=>{sequence++;emit('busy',false);});const visible=computed(()=>ids.value.slice(page.value*20,(page.value+1)*20));
async function save(){if(props.disabled||busy.value||loading.value||failed.value)return;const seq=sequence;pending(true);
  try{await putImageKey(props.versionId,{answers:Object.fromEntries(ids.value.map(id=>[id,(answers.value[id]??'').split('\n').map(s=>s.trim()).filter(Boolean)])),caseSensitive:sensitive.value});if(seq!==sequence)return;message.value='标准答案已保存，仅作者和管理员可见，可以提交审核。';emit('dirty',false);emit('saved');}
  catch(ex){if(seq===sequence)message.value=(ex as Error).message;}finally{if(seq===sequence)pending(false);}}
async function importFile(event:Event){const file=(event.target as HTMLInputElement).files?.[0];if(!file)return;if(file.size>1048576){message.value='答案文件最多1 MiB';return;}try{const data=JSON.parse(await file.text());const map=data.answers??data;if(!map||typeof map!=='object'||Array.isArray(map))throw new Error('需要题号到答案的 JSON 对象');const next:Record<string,string>={};for(const id of ids.value){const value=map[id];if(typeof value==='string')next[id]=value;else if(Array.isArray(value)&&value.every(v=>typeof v==='string'))next[id]=value.join('\n');else throw new Error('每道题需要字符串答案或字符串数组：'+id);}answers.value=next;message.value='已导入，请核对后保存。';}catch(ex){message.value=(ex as Error).message;}}
</script>
<template><fieldset :disabled="disabled || busy || loading || failed" class="vision-key"><p>先保存题目与图片集，再配置每道题的标准答案。每行一个可接受答案；首版按标准化文本精确匹配，不适用于开放问答。</p><label>导入答案 JSON（选填）<input type="file" accept=".json" @change="importFile"></label>
 <div v-for="id in visible" :key="id" class="form-field"><label :for="`key-${id}`">{{ id }} 的可接受答案</label><textarea :id="`key-${id}`" v-model="answers[id]" rows="2"></textarea></div>
 <label><input v-model="sensitive" type="checkbox"> 区分大小写</label>
 <div class="action-row"><button type="button" class="btn sm" :disabled="page===0" @click="page--">上一页</button><span>{{page+1}} / {{Math.max(1,Math.ceil(ids.length/20))}}</span><button type="button" class="btn sm" :disabled="(page+1)*20>=ids.length" @click="page++">下一页</button><button type="button" class="btn seal" :disabled="busy" @click="save">保存私有标准答案</button></div><p v-if="message" role="status">{{message}}</p></fieldset></template>
<style scoped>.vision-key{border:0;padding:0;margin:0;min-width:0;}</style>
