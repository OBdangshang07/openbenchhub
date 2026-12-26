<script setup lang="ts">
/**
 * 基准 spec 核心表单：新建与编辑基准共用。
 * 直接改写父组件传入的 spec 对象；校验结果通过 errors prop 展示。
 *
 * compact（新建模式）：首屏只呈现名称、领域、任务提示词与提交格式；
 * 默认设置（收录方式 / 评测规则 / 工具与预算）给出简洁可见摘要，折叠后可展开修改；
 * 简介、标签、授权与来源折叠为选填。编辑模式（compact=false）所有分区默认展开，
 * 旧草稿的完整设置保持可见可改。
 */
import { computed, ref, watch } from 'vue';
import type { BenchmarkSpec } from '@/lib/types';
import { DOMAIN_META, EVALUATION_MODE_LABELS, KIND_LABELS, type DomainKey } from '@/lib/labels';
import { OUTPUT_KIND_LABELS, criteriaWeightSum, recommendedOutput, recommendedPermissions } from './spec-shared';
import ImageSetUploader from '@/components/ImageSetUploader.vue';
import { BFormSection, BSwitch, BWeightSplitter } from '@/components/bureau';
import type { AssetView } from '@/lib/types';

const props = withDefaults(defineProps<{
  spec: BenchmarkSpec;
  errors: Record<string, string>;
  /** 新建模式：折叠选填与默认设置分区；编辑模式全部展开。 */
  compact?: boolean;
  uploadContext?: string;
}>(), { compact: false });

const CATEGORIES = Object.keys(DOMAIN_META) as DomainKey[];
const emit = defineEmits<{ busy: [busy: boolean] }>();
function attachImages(asset:AssetView) { if(asset.id&&!props.spec.resourceIds.includes(asset.id))props.spec.resourceIds.push(asset.id); }
watch(() => props.spec.category, category => { if(category==='MULTIMODAL')props.spec.vision ??= { task:'IMAGE_UNDERSTANDING', datasetMode:'GROUP' };else delete props.spec.vision; },{immediate:true,flush:'sync'});
watch(() => props.spec.vision?.task, task => { if(!task)return;props.spec.output={kind:task==='IMAGE_UNDERSTANDING'?'TEXT':'IMAGE_SET',requiredFiles:[]};if(task==='IMAGE_EDIT'||task==='IMAGE_GENERATION')props.spec.vision!.datasetMode='GROUP'; },{flush:'sync'});
const KINDS = ['HOSTED', 'EXTERNAL_INDEX', 'ADAPTED'];
/** 领域卡片的一句话说明（界面用语，不进入数据）。 */
const DOMAIN_HINTS: Record<DomainKey, string> = {
  FRONTEND: '网页与交互，提交静态站点',
  BACKEND: '服务与接口，提交文件产物',
  ALGORITHM: '程序与解题，可隐藏测试',
  MATH: '计算与证明，可逐题判题',
  WRITING: '文本创作，人工评分或对比',
  RESEARCH: '资料分析与引用核查',
  MULTIMODAL: '图片理解、生成与编辑',
};
const OUTPUT_KINDS = computed(()=>props.spec.category==='MULTIMODAL' ? [props.spec.vision?.task==='IMAGE_UNDERSTANDING'?'TEXT':'IMAGE_SET'] : ['TEXT','STATIC_SITE','FILES']);
const MODES = computed(()=>Object.keys(EVALUATION_MODE_LABELS).filter(m=>props.spec.category==='MULTIMODAL' ? ['HUMAN_RUBRIC','HUMAN_PAIRWISE',...(props.spec.vision?.task==='IMAGE_UNDERSTANDING'?['IMAGE_ANSWERS']:[])].includes(m) : m!=='IMAGE_ANSWERS'));
watch(MODES, modes=>{if(!modes.includes(props.spec.evaluation.mode))props.spec.evaluation.mode='HUMAN_RUBRIC';});

/* 逗号/空格分隔数组字段的文本代理 */
function listProxy(get: () => string[], set: (v: string[]) => void) {
  return computed({
    get: () => get().join(', '),
    set: (v: string) => set(v.split(/[,，\s]+/).map((s) => s.trim()).filter(Boolean)),
  });
}

const tagsText = listProxy(() => props.spec.tags, (v) => { props.spec.tags = v; });
const requiredFilesText = listProxy(
  () => props.spec.output.requiredFiles,
  (v) => { props.spec.output.requiredFiles = v; },
);
const allowListText = listProxy(
  () => props.spec.permissions.networkAllowList,
  (v) => { props.spec.permissions.networkAllowList = v; },
);

const weightSum = computed(() => criteriaWeightSum(props.spec));

function addCriterion(): void {
  props.spec.evaluation.criteria.push({ id: '', label: '', description: '', weight: 0 });
}

function removeCriterion(i: number): void {
  props.spec.evaluation.criteria.splice(i, 1);
  criterionKeys.splice(i, 1);
}

/* 评分维度行的稳定 key（行可增删，维度标识可能为空或重复，不能直接作 key） */
let keySeq = 0;
const criterionKeys: number[] = [];
function criterionKey(i: number): number {
  while (criterionKeys.length <= i) criterionKeys.push(++keySeq);
  return criterionKeys[i]!;
}

const rubricMode = computed(() => props.spec.evaluation.mode === 'HUMAN_RUBRIC');

/* ---- 新建模式：提交格式与允许能力随领域推荐；用户手动改过后不再覆盖 ---- */
const outputTouched = ref(false);
const permsTouched = ref(false);
let applyingReco = false;

watch(() => props.spec.category, (cat) => {
  if (!props.compact) return;
  applyingReco = true;
  try {
    if (!outputTouched.value) {
      const reco = recommendedOutput(cat);
      props.spec.output.kind = reco.kind;
      props.spec.output.requiredFiles = [...reco.requiredFiles];
    }
    if (!permsTouched.value) {
      Object.assign(props.spec.permissions, recommendedPermissions(cat));
    }
  } finally {
    applyingReco = false;
  }
}, { flush: 'sync' });

watch(() => props.spec.output.kind, () => { if (!applyingReco) outputTouched.value = true; }, { flush: 'sync' });
watch(
  () => [props.spec.permissions.network, props.spec.permissions.browser, props.spec.permissions.shell],
  () => { if (!applyingReco) permsTouched.value = true; },
  { flush: 'sync' },
);

/* ---- 默认设置的简洁可见摘要（新建模式常显） ---- */
const defaultsSummary = computed(() => {
  const s = props.spec;
  const parts: string[] = [
    KIND_LABELS[s.kind] ?? s.kind,
    EVALUATION_MODE_LABELS[s.evaluation.mode] ?? s.evaluation.mode,
  ];
  if (s.evaluation.criteria.length > 0) {
    parts.push(`量表 ${s.evaluation.criteria.map((c) => c.label || '未命名').join(' + ')}（权重合计 ${weightSum.value}）`);
  }
  const l = s.limits;
  const num = (v: number | undefined) => (typeof v === 'number' && Number.isFinite(v) ? v : '不限');
  parts.push(`限时 ${num(l.maxSeconds)} 秒`, `尝试 ${num(l.maxAttempts)} 次`, `Token ${num(l.maxTokens)}`);
  const perms: string[] = [];
  if (s.permissions.network) perms.push('联网');
  if (s.permissions.browser) perms.push('浏览器');
  if (s.permissions.shell) perms.push('Shell');
  parts.push(perms.length > 0 ? `允许 ${perms.join(' / ')}` : '不联网');
  parts.push(s.license.trim() ? `授权 ${s.license.trim()}` : '未注明额外授权');
  return parts.join(' · ');
});

/* 折叠区分内有校验错误时自动展开，避免错误藏在折叠里 */
const foldOpen = computed(() => !props.compact);
const settingsOpen = computed(() => foldOpen.value || !!(props.errors.instructions || props.errors.criteria));
const optionalOpen = computed(() => foldOpen.value || !!(props.errors.sourceUrl || props.errors.sourceRevision));

/* ---- 分节状态：只反映当前填写情况，不替代提交时的校验 ---- */
const taskState = computed(() => (props.errors.title || props.errors.prompt || props.errors.images ? 'error' : props.spec.title.trim() && props.spec.prompt.trim() ? 'done' : 'todo'));
const rulesState = computed(() => (props.errors.instructions || props.errors.criteria ? 'error' : rubricMode.value && props.spec.evaluation.criteria.length > 0 && weightSum.value !== 100 ? 'todo' : 'done'));
const optionalState = computed(() => (props.errors.sourceUrl || props.errors.sourceRevision ? 'error' : 'optional'));
defineExpose({ taskState, rulesState });
</script>

<template>
  <BFormSection id="spec-task" no="一" title="任务内容" description="名称、领域与交给作答者的完整题目。" :state="taskState">
    <div class="form-field">
      <label for="spec-title">名称</label>
      <input id="spec-title" v-model="spec.title" placeholder="基准名称">
      <div v-if="errors.title" class="err">{{ errors.title }}</div>
    </div>
    <fieldset class="domain-picker">
      <legend>领域</legend>
      <div class="dp-grid" role="radiogroup" aria-label="领域">
        <label v-for="c in CATEGORIES" :key="c" class="dp-card" :class="{ on: spec.category === c }">
          <input v-model="spec.category" type="radio" name="spec-category" :value="c" :id="c === spec.category ? 'spec-category' : undefined">
          <span class="dp-name serif">{{ DOMAIN_META[c].bureau }}</span>
          <span class="dp-desc">{{ DOMAIN_HINTS[c] }}</span>
        </label>
      </div>
      <div v-if="compact" class="hint">提交格式与允许能力会随领域给出推荐，可在下方修改。</div>
    </fieldset>
    <div v-if="!compact" class="form-field">
      <label for="spec-summary">简介（选填）</label>
      <input id="spec-summary" v-model="spec.summary" placeholder="一句话说明此基准测试什么能力">
    </div>
    <div class="form-field">
      <label for="spec-prompt">任务提示词</label>
      <textarea id="spec-prompt" v-model="spec.prompt" rows="7" placeholder="交给作答者的完整题目文本"></textarea>
      <div class="hint prompt-count">{{ spec.prompt.length }} 字符</div>
      <div v-if="errors.prompt" class="err">{{ errors.prompt }}</div>
    </div>

    <div v-if="spec.category === 'MULTIMODAL' && spec.vision" class="panel quiet vision-panel">
      <div class="form-grid">
        <div class="form-field"><label for="vision-task">多模态任务</label><select id="vision-task" v-model="spec.vision.task"><option value="IMAGE_UNDERSTANDING">图片理解</option><option value="IMAGE_GENERATION">图片生成</option><option value="IMAGE_EDIT">图片编辑</option></select></div>
        <div class="form-field"><label for="vision-group">题目分组</label><select id="vision-group" v-model="spec.vision.datasetMode"><option value="GROUP">整组图片是一道题</option><option v-if="spec.vision.task === 'IMAGE_UNDERSTANDING'" value="PER_IMAGE">每张图分别回答同一问题</option></select></div>
      </div>
      <p class="hint">图片理解、编辑需要题图；纯生图可只填提示词。多道不同任务可以组合为基准集。</p>
      <ImageSetUploader purpose="RESOURCE" :context-key="uploadContext ?? 'benchmark-new'" @complete="attachImages" @busy="emit('busy',$event)" />
      <p v-if="errors.images" class="err">{{errors.images}}</p>
      <div v-for="id in spec.resourceIds" :key="id" class="kv"><span>图片集 {{ id.slice(0,8) }}</span><button type="button" class="btn sm" @click="spec.resourceIds = spec.resourceIds.filter(r=>r!==id)">移出</button></div>
    </div>
  </BFormSection>

  <BFormSection id="spec-output" no="二" title="提交格式" description="作答者提交什么。已随领域推荐，可修改。" :state="'done'">
    <fieldset class="chip-field">
      <legend>提交格式</legend>
      <div class="kind-chips">
        <label v-for="k in OUTPUT_KINDS" :key="k" class="kind-chip" :class="{ on: spec.output.kind === k }">
          <input v-model="spec.output.kind" type="radio" name="spec-output-kind" :value="k" :id="k === spec.output.kind ? 'spec-output-kind' : undefined">{{ OUTPUT_KIND_LABELS[k] ?? k }}
        </label>
      </div>
    </fieldset>
    <div v-if="spec.output.kind !== 'TEXT' && spec.output.kind !== 'IMAGE_SET'" class="form-field">
      <label for="spec-required-files">必交文件（选填；网页入口自动识别）</label>
      <input id="spec-required-files" v-model="requiredFilesText" placeholder="逗号分隔，如 main.py, index.html">
      <div v-if="spec.output.kind === 'STATIC_SITE'" class="hint">保留默认的 index.html 即可，系统会将它对应到自动识别的网页入口；其他文件按入口所在目录填写。</div>
    </div>
  </BFormSection>

  <BFormSection id="spec-rules" no="三" title="评测规则与工具预算" :description="compact ? defaultsSummary : '收录方式、评测方式、评分维度与允许能力。'" :state="rulesState">
    <details class="fold" :open="settingsOpen">
      <summary>{{ compact ? '修改默认设置（收录方式 / 评测规则 / 工具与预算）' : '收录方式、评测规则与工具预算' }}</summary>
      <div class="fold-body">
        <div class="form-grid">
          <div class="form-field">
            <label for="spec-kind">收录方式</label>
            <select id="spec-kind" v-model="spec.kind">
              <option v-for="k in KINDS" :key="k" :value="k">{{ KIND_LABELS[k] ?? k }}</option>
            </select>
            <div class="hint">默认站内托管。外部索引不开放本地成果提交；适配收录须注明来源版本。</div>
          </div>
          <div class="form-field">
            <label for="spec-eval-mode">评测方式</label>
            <select id="spec-eval-mode" v-model="spec.evaluation.mode">
              <option v-for="m in MODES" :key="m" :value="m">{{ EVALUATION_MODE_LABELS[m] }}</option>
            </select>
            <div class="hint">默认人工评分，可直接送审。文本和网页作品同时开放社区匿名对比；自动判题需在编辑页配置私有判题内容。</div>
          </div>
        </div>
        <div class="form-field">
          <label for="spec-instructions">评测说明（公开）</label>
          <textarea id="spec-instructions" v-model="spec.evaluation.instructions" rows="3" placeholder="公开给评审与作答者的规则说明"></textarea>
          <div v-if="errors.instructions" class="err">{{ errors.instructions }}</div>
        </div>

        <!-- 评分维度：人工评分必填且权重和为 100；其余方式可选 -->
        <div class="form-field">
          <label>评分维度<template v-if="rubricMode"> · 权重总和必须为 100</template></label>
          <BWeightSplitter
            v-if="spec.evaluation.criteria.length > 1"
            :model-value="spec.evaluation.criteria.map((c) => Number(c.weight) || 0)"
            :labels="spec.evaluation.criteria.map((c) => c.label || c.id)"
            @update:model-value="(w: number[]) => w.forEach((v, i) => { spec.evaluation.criteria[i]!.weight = v; })"
          />
          <TransitionGroup v-if="spec.evaluation.criteria.length > 0" tag="div" name="shelf" class="criteria-box">
            <div v-for="(c, i) in spec.evaluation.criteria" :key="criterionKey(i)" class="criteria-row">
              <input v-model.trim="c.id" class="field-input" placeholder="维度标识" :aria-label="`维度 ${i + 1} 标识`">
              <input v-model="c.label" class="field-input" placeholder="名称" :aria-label="`维度 ${i + 1} 名称`">
              <input v-model="c.description" class="field-input" placeholder="评分要点" :aria-label="`维度 ${i + 1} 评分要点`">
              <input v-model.number="c.weight" class="field-input" type="number" min="0" max="100" placeholder="权重" :aria-label="`维度 ${i + 1} 权重`">
              <button type="button" class="btn sm" @click="removeCriterion(i)">删除</button>
            </div>
          </TransitionGroup>
          <div v-if="spec.evaluation.criteria.length === 1" class="hint">权重合计：<b :style="{ color: weightSum === 100 ? 'var(--olive)' : 'var(--seal)' }">{{ weightSum }}</b> / 100</div>
          <button type="button" class="btn sm" style="margin-top:8px" @click="addCriterion">+ 添加维度</button>
          <div v-if="errors.criteria" class="err">{{ errors.criteria }}</div>
        </div>

        <h3 class="sub-title">允许工具与预算</h3>
        <div class="switch-row">
          <BSwitch v-model="spec.permissions.network" label="联网" hint="允许访问外部网络" />
          <BSwitch v-model="spec.permissions.browser" label="浏览器" hint="允许使用浏览器" />
          <BSwitch v-model="spec.permissions.shell" label="Shell" hint="允许执行命令" />
        </div>
        <div v-if="compact" class="hint" style="margin-bottom:12px">默认不联网；前端领域允许浏览器，后端/算法领域允许 Shell。</div>
        <div class="form-grid">
          <div class="form-field">
            <label for="spec-allow-list">联网白名单（选填）</label>
            <input id="spec-allow-list" v-model="allowListText" placeholder="逗号分隔域名；未允许联网时留空">
          </div>
          <div class="form-field">
            <label for="spec-max-seconds">限时（秒）</label>
            <input id="spec-max-seconds" v-model.number="spec.limits.maxSeconds" type="number" min="1" placeholder="3600">
          </div>
          <div class="form-field">
            <label for="spec-max-attempts">最大尝试次数</label>
            <input id="spec-max-attempts" v-model.number="spec.limits.maxAttempts" type="number" min="1" placeholder="1">
          </div>
          <div class="form-field">
            <label for="spec-max-tokens">Token 预算</label>
            <input id="spec-max-tokens" v-model.number="spec.limits.maxTokens" type="number" min="1" placeholder="100000">
          </div>
        </div>
      </div>
    </details>
  </BFormSection>

  <BFormSection id="spec-optional" no="四" title="选填信息" description="简介、标签、授权与来源。" :state="optionalState">
    <details class="fold" :open="optionalOpen">
      <summary>选填信息（简介 / 标签 / 授权与来源）</summary>
      <div class="fold-body">
        <div class="form-grid">
          <div v-if="compact" class="form-field">
            <label for="spec-summary-fold">简介</label>
            <input id="spec-summary-fold" v-model="spec.summary" placeholder="一句话说明此基准测试什么能力">
          </div>
          <div class="form-field">
            <label for="spec-tags">标签</label>
            <input id="spec-tags" v-model="tagsText" placeholder="逗号分隔，如 math, starter">
          </div>
        </div>
        <div class="form-grid">
          <div class="form-field">
            <label for="spec-license">授权条款</label>
            <input id="spec-license" v-model="spec.license" placeholder="如 CC0-1.0">
            <div class="hint">留空表示未注明额外授权（不默认 CC0）。</div>
          </div>
          <div class="form-field">
            <label for="spec-attribution">来源署名</label>
            <input id="spec-attribution" v-model="spec.attribution" placeholder="原作者 / 机构">
          </div>
          <div class="form-field">
            <label for="spec-source-url">来源 URL</label>
            <input id="spec-source-url" v-model="spec.sourceUrl" placeholder="https://…">
            <div v-if="spec.kind === 'EXTERNAL_INDEX'" class="hint">外部索引必须填写来源 URL。</div>
            <div v-if="errors.sourceUrl" class="err">{{ errors.sourceUrl }}</div>
          </div>
          <div class="form-field">
            <label for="spec-source-revision">来源版本</label>
            <input id="spec-source-revision" v-model="spec.sourceRevision" placeholder="如 commit hash / 版本号">
            <div v-if="spec.kind === 'ADAPTED'" class="hint">适配收录必须填写来源版本。</div>
            <div v-if="errors.sourceRevision" class="err">{{ errors.sourceRevision }}</div>
          </div>
        </div>
      </div>
    </details>
  </BFormSection>
</template>

<style scoped>
.domain-picker, .chip-field { border: 0; padding: 0; margin: 0 0 18px; min-width: 0; }
.domain-picker legend, .chip-field legend { font-size: var(--text-small); color: var(--ink-2); font-weight: 600; margin-bottom: 8px; }
.dp-grid { display: grid; grid-template-columns: repeat(auto-fill, minmax(min(100%, 150px), 1fr)); gap: 8px; margin-bottom: 6px; }
.dp-card { position: relative; display: grid; gap: 2px; padding: 10px 12px; border: 1px solid var(--hairline-dark); background: var(--paper); cursor: pointer; transition: border-color var(--dur-fast), background var(--dur-fast), transform var(--dur-base) var(--ease-press); }
.dp-card input { position: absolute; opacity: 0; pointer-events: none; }
.dp-card:hover { border-color: var(--ink-3); }
.dp-card.on { border-color: var(--seal); background: var(--seal-soft); transform: translateY(-2px); box-shadow: var(--shadow-stamp-sm); }
.dp-card.on::after { content: "✓"; position: absolute; right: 8px; top: 6px; color: var(--seal); font-weight: 700; }
.dp-card:focus-within { outline: 2px solid var(--seal); outline-offset: 2px; }
.dp-name { font-weight: 700; font-size: var(--text-body); }
.dp-desc { font-size: 12px; color: var(--ink-3); line-height: 1.4; }
.prompt-count { text-align: right; }
.kind-chips { display: flex; flex-wrap: wrap; gap: 8px; }
.kind-chip { display: inline-flex; align-items: center; padding: 6px 14px; border: 1px solid var(--hairline-dark); background: var(--paper); cursor: pointer; font-family: var(--mono); font-size: var(--text-small); transition: background var(--dur-fast), color var(--dur-fast); }
.kind-chip input { position: absolute; opacity: 0; pointer-events: none; }
.kind-chip.on { background: var(--ink); color: var(--paper); border-color: var(--ink); }
.kind-chip:focus-within { outline: 2px solid var(--seal); outline-offset: 2px; }
.criteria-box { border: 1px solid var(--hairline-dark); padding: 4px 12px; background: var(--paper); }
.sub-title { font-family: var(--serif); font-size: var(--text-body); margin: 18px 0 8px; }
.switch-row { display: flex; flex-wrap: wrap; gap: 8px 32px; margin-bottom: 6px; }
.vision-panel { margin-bottom: 16px; }
</style>
