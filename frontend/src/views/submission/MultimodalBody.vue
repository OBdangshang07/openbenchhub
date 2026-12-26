<script setup lang="ts">
import type { SubmissionView,VersionView } from '@/lib/types';
import { BSubmissionPane } from '@/components/bureau';
import { computed } from 'vue';
const props=defineProps<{submission:SubmissionView;version:VersionView}>();
const labels:Record<string,string>={IMAGE_UNDERSTANDING:'图片理解',IMAGE_GENERATION:'图片生成',IMAGE_EDIT:'图片编辑'};
const task=computed(()=>props.version.spec?.vision?.task??'');
const answers=computed(()=>{if(props.version.spec?.evaluation.mode!=='IMAGE_ANSWERS')return null;try{return JSON.parse(props.submission.textContent??'{}') as Record<string,string>;}catch{return null;}});
</script>
<template><div><h3>{{labels[task]??'多模态'}}作品</h3><div class="vision-layout" :class="{'vision-edit':task==='IMAGE_EDIT'}">
 <section v-if="version.spec?.resourceIds?.length"><h4>题目图片{{task==='IMAGE_EDIT'?' / 原图':''}}</h4><BSubmissionPane v-for="id in version.spec.resourceIds" :key="id" :image-asset-id="id" image-originals fullscreen-enabled side-label="题目图片" /></section>
 <section v-if="submission.asset?.imageSet && submission.asset.id"><h4>{{task==='IMAGE_EDIT'?'编辑结果':'模型输出'}}</h4><BSubmissionPane :image-asset-id="submission.asset.id" image-originals fullscreen-enabled side-label="模型输出" /></section>
 <dl v-else-if="answers"><template v-for="(answer,id) in answers" :key="id"><dt>{{id}}</dt><dd>{{answer||'未作答'}}</dd></template></dl>
 <pre v-else class="vision-answer">{{submission.textContent}}</pre>
</div></div></template>
<style scoped>.vision-layout,.vision-layout section{min-width:0;}.vision-edit{display:grid;grid-template-columns:repeat(2,minmax(0,1fr));gap:24px;align-items:start;}.vision-answer { white-space:pre-wrap; overflow-wrap:anywhere; font:inherit; } dt {font-family:var(--mono);} dd{margin:8px 0 20px;} @media(max-width:760px){.vision-edit{grid-template-columns:minmax(0,1fr);}}</style>
