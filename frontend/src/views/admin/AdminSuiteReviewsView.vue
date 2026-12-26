<script setup lang="ts">
import { describeError } from '@/lib/errors';
import { stampSeal } from '@/lib/seal';
import { onUnmounted, ref, watch, computed, nextTick } from 'vue';
import { useRoute, useRouter } from 'vue-router';
import { suiteReviewQueue, reviewSuite, withdrawSuite } from '@/lib/api/suites';
import { createRequestGate } from '@/lib/reqseq';
import type { SuiteView } from '@/lib/types';
import { statusStamp } from '@/lib/labels';
import { BDialog, BEmptyPlate, BLoadingPlate, BPage, BPageHeader, BPager } from '@/components/bureau';
import AdminLayout from './AdminLayout.vue';
import { nextWorkbenchTodo, workbenchKindLabel } from './workbench-next';
import type { WorkbenchItem } from '@/lib/api/pending';
const entries = ref<SuiteView[]>([]); const notes = ref<Record<string,string>>({}); const status = ref('IN_REVIEW'); const page = ref(0); const more = ref(false); const busy = ref(false); const error = ref(''); const gate = createRequestGate(); onUnmounted(() => gate.invalidate());
/* 工作台深链：?suite=<id> 定位并高亮对应项 */
const route = useRoute(); const router = useRouter();
const statuses = ['IN_REVIEW','DRAFT','REJECTED','PUBLISHED','WITHDRAWN','ALL'];
watch(() => route.query.status, value => { status.value = statuses.includes(String(value)) ? String(value) : 'IN_REVIEW'; }, { immediate:true });
const focusId = computed(() => typeof route.query.suite === 'string' ? route.query.suite : '');
function clearFocus() { void router.replace({ query: { ...route.query, suite: undefined } }); }
async function scrollToFocus() { if (!focusId.value) return; await nextTick(); document.getElementById(`suite-${focusId.value}`)?.scrollIntoView({ block: 'center' }); }
/* 下一项待办：审核成功后重读工作台，用户点击才跳转 */
const nextItem = ref<WorkbenchItem | null>(null); const todoCleared = ref(false);
async function offerNext(doneId: string) { nextItem.value = null; todoCleared.value = false; const next = await nextWorkbenchTodo(doneId); if (next === undefined) return; if (next) nextItem.value = next; else todoCleared.value = true; }
async function load() { const seq = gate.next(); busy.value = true; error.value = ''; try { const res = await suiteReviewQueue(status.value,page.value); if (!gate.isCurrent(seq)) return; entries.value = res?.items ?? []; more.value = page.value + 1 < (res?.totalPages ?? 0); } catch(e) { if (!gate.isCurrent(seq)) return; error.value = describeError(e, '审核队列加载失败'); } finally { if (gate.isCurrent(seq)) busy.value = false; } }
watch(page,load); watch(status,() => { void router.replace({ query:{ ...route.query, status:status.value } }); if(page.value) page.value = 0; else void load(); }, { immediate: true });
watch([entries, focusId], () => void scrollToFocus());
async function review(id: string, approve: boolean) { const note = notes.value[id]?.trim(); if(!approve && !note) { error.value = '退回修改时请填写原因。'; return; } busy.value = true; error.value = ''; try { await reviewSuite(id,{ approve,note: note ?? '' }); stampSeal({ text: approve ? '核准' : '退回', sub: 'RECORDED', tone: approve ? 'seal' : 'ink' }); await load(); await offerNext(id); } catch(e) { error.value = describeError(e, '审核失败'); } finally { busy.value = false; } }
const withdrawing = ref<SuiteView | null>(null);
const withdrawalNote = ref('');
async function withdraw() {
  if (!withdrawing.value?.id || busy.value) return;
  busy.value = true;
  error.value = '';
  try {
    await withdrawSuite(withdrawing.value.id, withdrawalNote.value.trim());
    withdrawing.value = null;
    await load();
  } catch (failure) {
    error.value = describeError(failure, '下架失败');
  } finally {
    busy.value = false;
  }
}
</script>
<template><BPage><AdminLayout><BPageHeader compact eyebrow="管理后台 · 内容管理" title="基准集管理" lede="审核基准集、查看成员测试，并管理发布状态。" /><div class="toolbar"><label>状态 <select v-model="status"><option value="IN_REVIEW">待审核</option><option value="REJECTED">已驳回</option><option value="DRAFT">草稿</option><option value="PUBLISHED">已发布</option><option value="WITHDRAWN">已下架</option><option value="ALL">全部</option></select></label><RouterLink class="btn" to="/new/suite">创建基准集</RouterLink></div><p v-if="error" role="alert">{{ error }}</p><div v-if="nextItem" class="notice next-todo"><span>已完成一项，下一项待办：【{{ workbenchKindLabel(nextItem.kind) }}】</span><RouterLink v-if="nextItem.href" class="btn" :to="nextItem.href">处理下一项：{{ nextItem.title }}</RouterLink><button class="btn" @click="nextItem=null">稍后</button></div><p v-else-if="todoCleared" class="notice">待办已清空，没有更多待处理事项。</p><p v-if="focusId" class="notice">正在定位工作台指定项。<button class="btn" @click="clearFocus">清除定位</button></p><BLoadingPlate v-if="busy" shape="rows" :count="3" label="正在读取基准集"/><BEmptyPlate v-else-if="!entries.length" title="暂无基准集"/><article v-for="s in entries" v-show="!busy" :key="s.id" :id="`suite-${s.id}`" class="review" :class="{ 'focus-entry': s.id === focusId }"><h3><RouterLink :to="`/suites/${s.id}`">{{ s.title }}</RouterLink> · v{{ s.number }}</h3><p>{{ statusStamp(s.status).text }} · {{ s.definition?.rankingEnabled === false ? '整理测试' : '综合排行榜' }}</p><p v-if="s.definition?.description">{{ s.definition.description }}</p><ul><li v-for="m in s.members" :key="m.versionId"><RouterLink v-if="m.available" :to="`/b/${m.slug}/v/${m.number}`">{{ m.title }} · v{{ m.number }}</RouterLink><span v-else>{{ m.title }}</span><span v-if="s.definition?.rankingEnabled !== false"> · 权重 {{ m.weight }}</span></li></ul><p v-if="s.reviewNote">上次意见：{{ s.reviewNote }}</p><template v-if="s.status === 'IN_REVIEW' && s.id"><label>审核意见（批准时选填，退回时必填）<textarea v-model="notes[s.id]" maxlength="2000" rows="3"/></label><div class="toolbar"><button class="btn seal" :disabled="busy" @click="review(s.id,true)">批准发布</button><button class="btn" :disabled="busy" @click="review(s.id,false)">驳回修改</button></div></template><button v-else-if="s.status === 'PUBLISHED'" class="btn" :disabled="busy" @click="withdrawing = s; withdrawalNote = ''; error = ''">下架</button></article><BPager v-if="page || more" v-model:page="page" :has-more="more" :loading="busy"/><BDialog v-if="withdrawing" danger title="下架基准集" @close="!busy && (withdrawing = null)"><p>{{ withdrawing.title }}</p><label>下架原因<textarea v-model="withdrawalNote" maxlength="2000" rows="3" /></label><p v-if="error" role="alert">{{ error }}</p><template #foot><button class="btn" :disabled="busy" @click="withdrawing = null">取消</button><button class="btn seal" :disabled="busy || !withdrawalNote.trim()" @click="withdraw">确认下架</button></template></BDialog></AdminLayout></BPage></template>
<style scoped>.toolbar { display:flex; flex-wrap:wrap; gap:16px; margin:20px 0; } .next-todo { display:flex; flex-wrap:wrap; gap:8px 12px; align-items:center; } .focus-entry { outline:2px solid var(--seal); outline-offset:4px; } .review { padding:20px 0; border-top:3px double var(--hairline-dark); } h3 { overflow-wrap:anywhere; } li { margin:10px 0; } textarea { width:100%; display:block; margin-top:8px; } select,textarea { font:inherit; font-size:var(--text-small); color:var(--ink); background:var(--paper); border:1px solid var(--hairline-dark); padding:10px; }</style>
