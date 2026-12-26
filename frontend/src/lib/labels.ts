/**
 * 界面术语：状态、领域、收录方式、评测方法的统一中文映射。
 * 所有页面共用，禁止各页面自行翻译。分数为 null 时一律记「—」，未评分时显示“—”。
 */

export const DOMAIN_META = {
  FRONTEND: { code: 'FRONTEND', bureau: '前端' },
  BACKEND: { code: 'BACKEND', bureau: '后端' },
  ALGORITHM: { code: 'ALGORITHM', bureau: '算法' },
  MATH: { code: 'MATH', bureau: '数学' },
  WRITING: { code: 'WRITING', bureau: '写作' },
  RESEARCH: { code: 'RESEARCH', bureau: '研究' },
  MULTIMODAL: { code: 'MULTIMODAL', bureau: '多模态' },
} as const;
export type DomainKey = keyof typeof DOMAIN_META;

export const KIND_LABELS: Record<string, string> = {
  HOSTED: '站内托管',
  EXTERNAL_INDEX: '外部索引',
  ADAPTED: '已适配收录',
};

export const EVALUATION_MODE_LABELS: Record<string, string> = {
  HUMAN_PAIRWISE: '匿名对比',
  HUMAN_RUBRIC: '人工评分',
  NUMERIC_EXACT: '数值判题',
  MATH_STRUCTURED: '逐题判题',
  HIDDEN_TESTS: '隐藏测试',
  HTTP_TESTS: 'HTTP 用例',
  IMAGE_ANSWERS: '图片标准答案判分',
};

/** 版本/作品/合集等状态 → 印章（variant, 文案） */
export const STATUS_STAMPS: Record<string, { variant: 'sealed' | 'pending' | 'draft' | 'ok'; text: string }> = {
  PUBLISHED: { variant: 'sealed', text: '已发布' },
  SEALED: { variant: 'sealed', text: '已发布' },
  IN_REVIEW: { variant: 'pending', text: '审核中' },
  QUEUED: { variant: 'pending', text: '等待执行' },
  RUNNING: { variant: 'pending', text: '执行中' },
  PENDING: { variant: 'pending', text: '待评审' },
  OPEN: { variant: 'pending', text: '待处理' },
  DRAFT: { variant: 'draft', text: '草稿' },
  REJECTED: { variant: 'draft', text: '已驳回' },
  WITHDRAWN: { variant: 'draft', text: '已下架' },
  HIDDEN: { variant: 'draft', text: '已隐藏' },
  OWNER_HIDDEN: { variant: 'draft', text: '自主隐藏' },
  DELETED: { variant: 'draft', text: '已删除' },
  SUCCEEDED: { variant: 'ok', text: '已完成' },
  EVALUATED: { variant: 'ok', text: '已评测' },
  NOT_RUN: { variant: 'draft', text: '尚未评测' },
  GRADER_NOT_CONFIGURED: { variant: 'draft', text: '等待配置判题' },
  HUMAN_EVALUATION_AVAILABLE: { variant: 'pending', text: '可参与人工评价' },
  COMPLETED: { variant: 'ok', text: '已完成' },
  PARTIAL: { variant: 'pending', text: '部分完成' },
  RESOLVED: { variant: 'ok', text: '已处理' },
  FAILED: { variant: 'draft', text: '失败' },
  CANCELLED: { variant: 'draft', text: '已取消' },
  DISMISSED: { variant: 'draft', text: '已驳回' },
};

export function statusStamp(status: string | null | undefined) {
  return STATUS_STAMPS[status ?? ''] ?? { variant: 'draft' as const, text: status ?? '未知' };
}

/** 来源分级（provenance），不可译作「已验证」。 */
export const PROVENANCE_LABELS: Record<string, string> = {
  SELF_REPORTED: '上传者声明',
  PLATFORM_CONTROLLED: '平台运行',
  COMMUNITY_ONLY: '社区作品',
};

/** leaderboardEligibility / conditionStatus 共用文案映射。 */
export const ELIGIBILITY_LABELS: Record<string, string> = {
  COMMUNITY_ONLY: '社区作品',
  UNVERIFIED: '未独立核实',
  SUITE_CANDIDATE: '候选 · 非正式名次',
  DECLARED_OUT_OF_RULES: '声明已超出公开规则',
  /* 运行信息未补全：可展示、评分和社区匿名对比，暂不纳入条件可比的模型榜。 */
  INCOMPLETE_DECLARATION: '运行信息未补全',
};

/** 三态布尔声明的展示：未提供 / 是 / 否——不得把缺失写成「无」。 */
export function declared(v: boolean | null | undefined, yes = '有', no = '无'): string {
  return v === null || v === undefined ? '未提供' : v ? yes : no;
}

/** null 分数的展示：分数缺失，未评分时显示“—”。 */
export function reading(score: number | null | undefined): string {
  return score === null || score === undefined ? '—' : String(score);
}
