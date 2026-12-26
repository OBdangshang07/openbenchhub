/**
 * 新建基准/编辑基准共用的 spec 构造与前端校验。
 * 字段与 contracts 的 BenchmarkSpec 一一对应；量表权重总和必须为 100。
 *
 * 简化创建：新建只必填名称、领域、任务提示词，其余字段带默认值或留空选填；
 * 服务端接受省略非核心项（slug/number 可空），此处默认值与后端默认保持一致。
 */
import type { BenchmarkSpec } from '@/lib/types';

/** 默认评测：人工量表，单一「质量」维度权重 100。 */
export const DEFAULT_CRITERION = {
  id: 'quality',
  label: '整体质量',
  description: '根据任务要求，综合评价完成度、正确性与表达质量。',
  weight: 100,
};

export const DEFAULT_INSTRUCTIONS = '按任务要求与评分标准评价作品。';

export function emptySpec(): BenchmarkSpec {
  return {
    title: '',
    summary: '',
    category: 'MATH',
    kind: 'HOSTED',
    prompt: '',
    license: '',
    attribution: '',
    sourceUrl: null,
    sourceRevision: null,
    tags: [],
    resourceIds: [],
    output: { kind: 'TEXT', requiredFiles: [] },
    permissions: { network: false, browser: false, shell: false, networkAllowList: [] },
    limits: { maxSeconds: 3600, maxAttempts: 1, maxTokens: 100000 },
    evaluation: { mode: 'HUMAN_RUBRIC', criteria: [{ ...DEFAULT_CRITERION }], instructions: DEFAULT_INSTRUCTIONS },
  };
}

/** 按领域推荐提交格式：前端静态站点（含 index.html），后端/算法文件产物，其余文本。 */
export function recommendedOutput(category: string): BenchmarkSpec['output'] {
  if (category === 'FRONTEND') return { kind: 'STATIC_SITE', requiredFiles: ['index.html'] };
  if (category === 'BACKEND' || category === 'ALGORITHM') return { kind: 'FILES', requiredFiles: [] };
  return { kind: 'TEXT', requiredFiles: [] };
}

/** 按领域推荐默认能力：不联网；前端允许浏览器；代码领域（后端/算法）允许 shell。 */
export function recommendedPermissions(category: string): Pick<BenchmarkSpec['permissions'], 'network' | 'browser' | 'shell'> {
  return {
    network: false,
    browser: category === 'FRONTEND',
    shell: category === 'FRONTEND' || category === 'BACKEND' || category === 'ALGORITHM',
  };
}

export const OUTPUT_KIND_LABELS: Record<string, string> = {
  TEXT: '文本作答',
  STATIC_SITE: '静态网页（HTML / ZIP）',
  FILES: '文件产物',
  IMAGE_SET: '图片集（图片 / 文件夹 / ZIP）',
};

export function criteriaWeightSum(spec: BenchmarkSpec): number {
  return (spec.evaluation.criteria ?? []).reduce((s, c) => s + (Number(c.weight) || 0), 0);
}

/**
 * 前端校验：仅名称、领域（必有值）、任务提示词必填；其余选填。
 * 条件校验保留：外部索引必须来源 URL、适配必须来源版本、来源 URL 仅 http(s)。
 * 自动判题需私有答案由后端在送审时校验（编辑页按模式配置）。
 */
export function specErrors(spec: BenchmarkSpec): Record<string, string> {
  const errs: Record<string, string> = {};
  if (!spec.title.trim()) errs.title = '请填写名称。';
  if (!spec.prompt.trim()) errs.prompt = '请填写任务提示词。';
  if(spec.category==='MULTIMODAL'&&spec.kind!=='EXTERNAL_INDEX'&&spec.vision?.task!=='IMAGE_GENERATION'&&!spec.resourceIds.length)errs.images='请先上传题目图片集。';
  if (spec.sourceUrl && !/^https?:\/\//.test(spec.sourceUrl)) errs.sourceUrl = '来源 URL 仅允许 http(s)。';
  if (spec.kind === 'EXTERNAL_INDEX' && !spec.sourceUrl?.trim()) errs.sourceUrl = '外部索引必须填写来源 URL。';
  if (spec.kind === 'ADAPTED' && !spec.sourceRevision?.trim()) errs.sourceRevision = '适配收录必须填写来源版本。';
  if (!spec.evaluation.instructions.trim()) errs.instructions = '请填写评测说明（公开给评审与作答者）。';
  if (spec.evaluation.criteria.length > 0) {
    for (const c of spec.evaluation.criteria) {
      if (!c.id.trim() || !c.label.trim()) {
        errs.criteria = '每个评分维度须填写标识与名称。';
        break;
      }
    }
    if (!errs.criteria && criteriaWeightSum(spec) !== 100) {
      errs.criteria = `量表权重总和必须为 100（当前 ${criteriaWeightSum(spec)}）。`;
    }
  }
  return errs;
}
