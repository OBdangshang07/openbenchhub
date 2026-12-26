/**
 * 评测 details 的按方法收窄：EvaluationView.details 在传输层是 JsonNode（unknown），
 * 这里按 contracts/evaluation-details.ts 的联合类型做运行期校验，形状不符一律返回 null，
 * 绝不对未知载荷做字段猜测。
 */
import type {
  ExecutionCaseStatus,
  ExecutionDetails,
  HumanRubricDetails,
  NumericScalarDetails,
  StructuredMathDetails,
} from '@/lib/types';
import type { AssetView } from '@/lib/types';
import type { ImageAnswerDetails } from '../../../../contracts/evaluation-details';

/** EvaluationView.method → 界面术语（*_V1 方法名，区别于版本 spec 的评测方式）。 */
export const METHOD_LABELS: Record<string, string> = {
  IMAGE_ANSWERS_V1: '图片标准答案',
  NUMERIC_SCALAR_V1: '数值判题',
  MATH_STRUCTURED_V1: '逐题判题',
  HUMAN_RUBRIC_V1: '人工评分',
  HIDDEN_TESTS_V1: '隐藏测试',
  HTTP_TESTS_V1: 'HTTP 用例',
  UNRANKED: '不计分',
};

export function methodLabel(method: string | null | undefined): string {
  return METHOD_LABELS[method ?? ''] ?? method ?? '—';
}

/** 执行用例状态 → 中文。 */
export const CASE_STATUS_LABELS: Record<ExecutionCaseStatus, string> = {
  PASSED: '通过',
  WRONG_ANSWER: '答案错误',
  TIME_LIMIT: '超时',
  MEMORY_LIMIT: '内存超限',
  RUNTIME_ERROR: '运行错误',
  OUTPUT_LIMIT: '输出超限',
  STARTUP_ERROR: '启动失败',
};

/** 固定执行档位 → 语言与入口说明。 */
export const RUNTIME_LABELS: Record<string, string> = {
  PYTHON_312_V1: 'Python 3.12 · 入口 main.py',
  NODE_22_V1: 'Node 22 · 入口 main.mjs',
};

const isObj = (v: unknown): v is Record<string, unknown> => typeof v === 'object' && v !== null;
export function asImageAnswerDetails(d:unknown):ImageAnswerDetails|null {
  if(!isObj(d)||!Number.isInteger(d.answered)||!Number.isInteger(d.total)||typeof d.coverage!=='number'||!Array.isArray(d.cases))return null;
  const ok=d.cases.every((c:unknown)=>isObj(c)&&typeof c.id==='string'&&['CORRECT','INCORRECT','MISSING'].includes(String(c.status))&&(c.score===undefined||typeof c.score==='number'));
  return ok?d as unknown as ImageAnswerDetails:null;
}

export function asNumericDetails(details: unknown): NumericScalarDetails | null {
  if (!isObj(details)) return null;
  if (typeof details['accepted'] !== 'boolean' || typeof details['reason'] !== 'string') return null;
  return details as unknown as NumericScalarDetails;
}

export function asStructuredMathDetails(details: unknown): StructuredMathDetails | null {
  if (!isObj(details) || !Array.isArray(details['questions'])) return null;
  const ok = (details['questions'] as unknown[]).every(
    (q) => isObj(q) && typeof q['id'] === 'string' && typeof q['accepted'] === 'boolean',
  );
  return ok ? (details as unknown as StructuredMathDetails) : null;
}

export function asExecutionDetails(details: unknown): ExecutionDetails | null {
  if (!isObj(details) || !Array.isArray(details['cases'])) return null;
  if (typeof details['passed'] !== 'number' || typeof details['total'] !== 'number') return null;
  const ok = (details['cases'] as unknown[]).every(
    (c) => isObj(c) && typeof c['status'] === 'string' && typeof c['wallMilliseconds'] === 'number',
  );
  return ok ? (details as unknown as ExecutionDetails) : null;
}

export function asRubricDetails(details: unknown): HumanRubricDetails | null {
  if (!isObj(details) || typeof details['status'] !== 'string') return null;
  if (!isObj(details['ratings']) || typeof details['note'] !== 'string') return null;
  const ok = Object.values(details['ratings']).every(
    (r) => isObj(r) && typeof r['score'] === 'number' && typeof r['evidence'] === 'string',
  );
  return ok ? (details as unknown as HumanRubricDetails) : null;
}

/** 触发浏览器下载（assets 下载 Blob → 本地保存）。 */
export function saveBlob(blob: Blob, filename: string): void {
  const url = URL.createObjectURL(blob);
  const a = document.createElement('a');
  a.href = url;
  a.download = filename || 'artifact';
  a.click();
  URL.revokeObjectURL(url);
}

/** 作品附件下载的统一入口（含错误 toast 由调用方处理）。 */
export function assetFilename(asset: AssetView | null | undefined, fallback: string): string {
  return asset?.filename ?? fallback;
}
