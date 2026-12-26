<script setup lang="ts">
import { describeError } from '@/lib/errors';
import { onUnmounted, ref, watch } from 'vue';
import { listBenchmarks, versionHistory } from '@/lib/api/benchmarks';
import type { BenchmarkCard, VersionView } from '@/lib/types';
import { createRequestGate } from '@/lib/reqseq';
import { BPager } from '@/components/bureau';
const emit = defineEmits<{ choose: [version: VersionView] }>();
const props = withDefaults(defineProps<{ includeExternal?: boolean }>(), { includeExternal:false });
const q = ref(''); const results = ref<BenchmarkCard[]>([]); const versions = ref<VersionView[]>([]); const selected = ref(''); const page = ref(0); const more = ref(false); const busy = ref(false); const error = ref(''); const searched = ref(false);
const searchGate = createRequestGate();
const pickGate = createRequestGate();
onUnmounted(() => { searchGate.invalidate(); pickGate.invalidate(); });
watch(() => props.includeExternal, () => { searchGate.invalidate(); pickGate.invalidate(); results.value=[]; versions.value=[]; selected.value=''; searched.value=false; busy.value=false; });
async function search(reset = true) { if(reset) page.value = 0; const current = searchGate.next(); pickGate.next(); busy.value = true; error.value = ''; versions.value = []; try { const res = await listBenchmarks({ q: q.value, page: page.value, size: 10 }); if(!searchGate.isCurrent(current)) return; results.value = (res?.items ?? []).filter(x => props.includeExternal || x.kind !== 'EXTERNAL_INDEX'); more.value = page.value + 1 < (res?.totalPages ?? 0); searched.value = true; } catch(e) { if(!searchGate.isCurrent(current)) return; error.value = describeError(e, '搜索失败'); } finally { if(searchGate.isCurrent(current)) busy.value = false; } }
async function pick(card: BenchmarkCard) { if(!card.slug) return; const current = pickGate.next(); error.value = ''; try { const hist = ((await versionHistory(card.slug)) ?? []).filter(v => v.status === 'PUBLISHED' && (props.includeExternal || v.spec?.kind !== 'EXTERNAL_INDEX')); if(!pickGate.isCurrent(current)) return; versions.value = hist; selected.value = card.versionId ?? ''; } catch(e) { if(!pickGate.isCurrent(current)) return; error.value = describeError(e, '版本加载失败'); } }
function choose() { const v = versions.value.find(v => v.id === selected.value); if(v) emit('choose', v); }
async function setPage(value: number) { page.value = value; await search(false); }
</script>
<template><div class="picker"><div class="search"><label>搜索已发布基准 <input v-model="q" placeholder="输入名称、关键词；留空浏览全部" @keydown.enter.prevent="search()"></label><button class="btn" type="button" :disabled="busy" @click="search()">{{ busy ? '搜索中…' : '搜索' }}</button></div><p v-if="error" role="alert">{{ error }}</p><p v-if="searched && !results.length">没有找到可选的已发布基准。</p><ul class="results"><li v-for="card in results" :key="card.versionId"><button type="button" class="linklike" @click="pick(card)">{{ card.title }} · v{{ card.number }}</button><span class="prov">{{ card.summary }}</span></li></ul><BPager v-if="page || more" :page="page" :has-more="more" :loading="busy" @update:page="setPage"/><div v-if="versions.length" class="search"><label>固定版本 <select v-model="selected"><option v-for="v in versions" :key="v.id" :value="v.id">{{ v.spec?.title }} · v{{ v.number }}</option></select></label><button type="button" class="btn" @click="choose">选择此版本</button></div></div></template>
<style scoped>input, select, textarea { font: inherit; font-size: var(--text-small); color: var(--ink); background: var(--paper); border: 1px solid var(--hairline-dark); } .picker { padding: 16px; border: 1px solid var(--hairline-dark); margin: 16px 0; } .search { display: flex; align-items: end; flex-wrap: wrap; gap: 12px; } label { display: grid; gap: 8px; flex: 1; min-width: min(100%, 220px); } input,select { padding: 10px; width: 100%; min-width: 0; } .results { padding: 0; list-style: none; } li { display: grid; gap: 4px; padding: 10px 0; border-bottom: 1px solid var(--hairline); } .linklike { text-align: left; overflow-wrap: anywhere; } .prov { display: block; }</style>
