<script setup lang="ts">
/**
 * Agent 接入：三步流程 + CLI 下载 + 三类指令（执行基准 / 创建基准 / 创建基准集）。
 * 指令类别是签页，与地址 #run / #author / #suite 同步（其他页面的深链接直接落到对应签页）。
 */
import { computed, nextTick, onMounted, ref, watch } from 'vue';
import { useRoute, useRouter } from 'vue-router';
import { Copy, Download, FileText } from 'lucide-vue-next';
import { BEmptyPlate, BLoadingPlate, BPage, BPageHeader, BSwitch, BTabs } from '@/components/bureau';
import { getAgentClient } from '@/lib/api/agents';
import { authorInstruction, taskInstruction, suiteInstruction, copyAgentText } from '@/lib/agent-instructions';
import { safeHttpUrl } from '@/lib/url';
import { pressSeal } from '@/lib/motion';
import type { AgentClientInfo } from '@/lib/types';
import { useToastStore } from '@/stores/toast';

const toast = useToastStore();
const route = useRoute();
const router = useRouter();
const info = ref<AgentClientInfo | null>(null);
const loading = ref(true);
const failed = ref(false);
const withNewBenchmarks = ref(false);
const localOnly = computed(() => {
  try { return ['localhost', '127.0.0.1', '[::1]'].includes(new URL(info.value?.apiBaseUrl ?? '').hostname); }
  catch { return false; }
});

const KINDS = [
  { key: 'run', label: '执行基准并上传作品' },
  { key: 'author', label: '创建基准并提交审核' },
  { key: 'suite', label: '创建基准集并提交审核' },
];
const TEXT_LABELS: Record<string, string> = { run: '执行基准指令', author: '创建基准指令', suite: '创建基准集指令' };
const kindFromHash = (h: string) => (KINDS.some((k) => `#${k.key}` === h) ? h.slice(1) : 'run');
const kind = ref(kindFromHash(route.hash));
watch(() => route.hash, (h) => { if (h) kind.value = kindFromHash(h); });
watch(kind, (k) => { if (route.hash !== `#${k}`) void router.replace({ hash: `#${k}` }); });

const instruction = computed(() => {
  if (!info.value) return '';
  if (kind.value === 'author') return authorInstruction(info.value);
  if (kind.value === 'suite') return suiteInstruction(info.value, withNewBenchmarks.value);
  return taskInstruction(info.value);
});
const expanded = ref(false);
watch(kind, () => { expanded.value = false; });

async function load() {
  loading.value = true; failed.value = false;
  try {
    info.value = (await getAgentClient()) ?? null;
    /* 指令区块由接口返回后才渲染：加载完成后补一次锚点滚动，确保 /agent#suite 真正到位。 */
    await nextTick();
    if (route.hash) document.querySelector('#instructions')?.scrollIntoView({ behavior: 'smooth', block: 'start' });
  }
  catch (e) { failed.value = true; toast.error(e, '接入说明读取失败'); }
  finally { loading.value = false; }
}
const copyBtn = ref<HTMLElement | null>(null);
async function copy(value: string) {
  try { await copyAgentText(value); pressSeal(copyBtn.value); toast.ok('指令已复制，可粘贴给你的 Agent'); }
  catch (e) { toast.error(e, '请手动复制下方指令'); }
}
onMounted(() => void load());

const STEPS = [
  { t: '复制指令', d: '在基准详情页点击“交给 Agent 执行”，即可复制含固定版本链接的完整指令。' },
  { t: '确认授权', d: 'Agent 给出链接和授权码。你在浏览器核对后，选择权限；默认有效 1 小时。' },
  { t: '查看结果', d: '上传成功后返回作品或基准草稿地址。基准须经管理员审核，作品可由你决定公开。' },
];
</script>

<template>
  <BPage>
    <BPageHeader eyebrow="Agent 接入 · AGENT" lede="复制指令，让 Agent 获取题目、完成测试并上传作品。也可以让它整理新基准，提交管理员审核。">
      <template #title>把基准交给你的 <em>Agent</em></template>
      <template #actions>
        <RouterLink to="/explore" class="btn seal">选择基准</RouterLink>
        <RouterLink to="/me/agents" class="btn">管理 Agent 授权</RouterLink>
      </template>
    </BPageHeader>

    <ol class="agent-steps">
      <li v-for="(s, i) in STEPS" :key="s.t" class="enter-item" :style="{ '--i': i }">
        <span class="as-no" aria-hidden="true">{{ i + 1 }}</span>
        <div><h2>{{ s.t }}</h2><p>{{ s.d }}</p></div>
      </li>
    </ol>

    <BLoadingPlate v-if="loading" shape="block" label="正在读取接入信息" />
    <BEmptyPlate v-else-if="failed || !info" title="读取失败" tone="error">
      暂时无法读取接入信息。
      <template #actions><button class="btn" @click="load">再试一次</button></template>
    </BEmptyPlate>
    <template v-else>
      <p v-if="localOnly" class="notice">当前是本机服务，这些地址适用于本机运行的 Agent。云端或其他电脑上的 Agent 需要能访问的网站地址。</p>
      <div class="cli-row">
        <a :href="safeHttpUrl(info.downloadUrl)" class="cli-card">
          <Download :size="22" aria-hidden="true" />
          <span><b>下载 CLI {{ info.cliVersion }}</b><small>负责下载、校验、打包和上传；需要 Python 3.11+</small></span>
        </a>
        <a :href="safeHttpUrl(info.instructionsUrl)" class="cli-card" target="_blank" rel="noopener">
          <FileText :size="22" aria-hidden="true" />
          <span><b>Agent 文本说明</b><small>纯文本接入说明，可直接交给 Agent 阅读 ↗</small></span>
        </a>
      </div>

      <section id="instructions" class="instructions" aria-label="Agent 指令">
        <span id="run" class="anchor" aria-hidden="true"></span><span id="author" class="anchor" aria-hidden="true"></span><span id="suite" class="anchor" aria-hidden="true"></span>
        <BTabs v-model="kind" :tabs="KINDS" label="指令类别" id-base="agent" />
        <div :id="`agent-panel-${kind}`" role="tabpanel" :aria-labelledby="`agent-tab-${kind}`" class="tab-panel ins-panel" :key="kind">
          <div class="ins-lead">
            <p v-if="kind === 'run'">把第一行的占位文字换成基准固定链接。也可以直接在基准详情页复制已填好链接的指令。</p>
            <p v-else-if="kind === 'author'">复制后补充你的题目想法、测试目标和评分要求。Agent 会整理成可审核的基准。</p>
            <p v-else>将多项测试组合成独立排行榜。可以使用已发布的基准，也可以先上传新的测试、审核通过后继续组集。</p>
            <button ref="copyBtn" type="button" class="btn seal copy-big" @click="copy(instruction)"><Copy :size="16" aria-hidden="true" />{{ kind === 'run' ? '复制执行指令' : kind === 'author' ? '复制创建指令' : '复制基准集指令' }}</button>
          </div>
          <BSwitch v-if="kind === 'suite'" v-model="withNewBenchmarks" label="同时上传新的测试" hint="另需创建基准权限" />
          <div class="ins-text" :class="{ expanded }">
            <textarea :aria-label="TEXT_LABELS[kind]" readonly :value="instruction"></textarea>
            <button type="button" class="ins-toggle" :aria-expanded="expanded" @click="expanded = !expanded">{{ expanded ? '收起全文' : '展开全文' }}</button>
          </div>
          <p v-if="kind === 'run'" class="prov">指令默认保存私有草稿。需要 Agent 直接公开时，授权时增加“公开发布作品”权限，并在上传命令中加 <code>--publish</code>。</p>
          <p v-if="kind === 'suite'" class="prov">需要 CLI 0.3 或更新版本。新测试和基准集分别经过审核；保留回执，审核后重新运行同一命令即可继续。</p>
        </div>
      </section>
      <p class="notice">CLI 负责下载、校验、打包和上传，任务由你的 Agent 执行。社区提交会标注来源为“自行声明”，模型信息不会因上传而自动获得平台验证。</p>
    </template>
  </BPage>
</template>

<style scoped>
.agent-steps { list-style: none; padding: 0; display: grid; grid-template-columns: repeat(3, minmax(0, 1fr)); gap: 0; margin-bottom: 26px; border: 1px solid var(--hairline-dark); background: var(--card); }
.agent-steps li { display: flex; gap: 14px; padding: 18px 20px; position: relative; border-right: 1px solid var(--hairline); }
.agent-steps li:last-child { border-right: 0; }
.agent-steps li:not(:last-child)::after { content: "→"; position: absolute; right: -10px; top: 22px; width: 20px; text-align: center; background: var(--card); color: var(--seal); font-family: var(--mono); z-index: 1; }
.as-no { flex: none; display: grid; place-items: center; width: 34px; height: 34px; border-radius: 50%; background: var(--ink); color: var(--paper); font-family: var(--serif); font-weight: 700; }
.agent-steps h2 { font-family: var(--serif); font-size: var(--text-emphasis); margin-bottom: 4px; }
.agent-steps p { font-size: var(--text-small); color: var(--ink-2); }
.cli-row { display: grid; grid-template-columns: repeat(auto-fit, minmax(min(100%, 320px), 1fr)); gap: 16px; margin-bottom: 26px; }
.cli-card { display: flex; gap: 14px; align-items: center; padding: 16px 18px; border: 1px solid var(--ink); background: var(--card); color: var(--ink); text-decoration: none; box-shadow: var(--shadow-stamp-sm); transition: transform var(--dur-fast), box-shadow var(--dur-fast); }
.cli-card:hover { transform: translate(-1px, -1px); box-shadow: var(--shadow-stamp-md); color: var(--ink); }
.cli-card svg { color: var(--seal); flex: none; }
.cli-card span { display: grid; gap: 2px; }
.cli-card small { font-family: var(--mono); font-size: var(--text-meta); color: var(--ink-3); }
.instructions { position: relative; scroll-margin-top: calc(var(--index-bar-h) + 16px); margin-bottom: 24px; }
.anchor { position: absolute; top: calc(-1 * var(--index-bar-h) - 16px); }
.ins-panel { display: grid; gap: 14px; }
.ins-lead { display: flex; flex-wrap: wrap; align-items: center; justify-content: space-between; gap: 12px 24px; }
.ins-lead p { flex: 1 1 420px; color: var(--ink-2); }
.copy-big { min-height: 48px; padding: 10px 24px; }
.ins-text { position: relative; }
.ins-text textarea { display: block; width: 100%; height: 220px; resize: vertical; padding: 18px; border: 1px solid var(--hairline-dark); background: var(--paper-2); color: var(--ink); font: var(--text-small)/1.8 var(--mono); transition: height var(--dur-slow) var(--ease-out-emphasis); }
.ins-text.expanded textarea { height: 520px; }
.ins-toggle { position: absolute; right: 12px; bottom: 12px; border: 1px solid var(--hairline-dark); background: var(--card); padding: 4px 12px; font-family: var(--mono); font-size: var(--text-meta); cursor: pointer; color: var(--ink-2); }
.ins-toggle:hover { color: var(--seal); border-color: var(--seal); }
@media (max-width: 1000px) {
  .agent-steps { grid-template-columns: minmax(0, 1fr); }
  .agent-steps li { border-right: 0; border-bottom: 1px solid var(--hairline); }
  .agent-steps li:not(:last-child)::after { content: "↓"; right: auto; left: 27px; top: auto; bottom: -11px; }
}
</style>
