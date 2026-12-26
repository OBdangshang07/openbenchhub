/**
 * 实时总榜的展示规则（纯函数，便于测试）。
 * 只做分组、文案与链接，不计算任何分数、名次或收录资格——这些全部以服务端为准。
 * null 一律表示「没有可用分数」，绝不当作 0。
 */
import type { RouteLocationRaw } from 'vue-router';
import { DOMAIN_META, type DomainKey } from './labels';
import type { LiveBoard, LiveMember, LiveMetric, LivePart, LiveRow, LiveSource, LiveTrack } from './api/liveRankings';

/** 七个领域的固定顺序：条带、领域图与核查面板一致。 */
export const DOMAIN_ORDER: DomainKey[] = ['FRONTEND', 'BACKEND', 'ALGORITHM', 'MATH', 'WRITING', 'RESEARCH', 'MULTIMODAL'];
export const domainLabel = (key?: string | null) => DOMAIN_META[(key ?? '') as DomainKey]?.bureau ?? (key === 'UNAVAILABLE' ? '不可用' : key ?? '—');

export const METRIC_OPTIONS: { value: LiveMetric; label: string; hint: string }[] = [
  { value: 'PREFERENCE', label: '作品偏好', hint: '社区对已上传作品的评判；运行信息不全与待归名模型也计入，属上传者声明' },
  { value: 'RULE_SCORE', label: '规则计分', hint: '按已发布基准的评分规则计分，保留更严格的运行条件' },
];
export const TRACK_OPTIONS: { value: LiveTrack; label: string; hint: string }[] = [
  { value: 'COMMUNITY', label: '社区提交', hint: '成绩出处：社区上传的作品' },
  { value: 'PLATFORM', label: '平台受控运行', hint: '成绩出处：平台受控运行的尝试' },
];
export const SOURCE_OPTIONS: { value: LiveSource; label: string; hint: string }[] = [
  { value: 'ALL', label: '全部对比', hint: '匿名对比与社区对比都计入' },
  { value: 'ANONYMOUS', label: '匿名对比', hint: '只计匿名轮次中的评判' },
  { value: 'COMMUNITY', label: '社区对比', hint: '只计社区（非匿名）对比中的评判' },
];

export const isMetric = (v: unknown): v is LiveMetric => v === 'PREFERENCE' || v === 'RULE_SCORE';
export const isTrack = (v: unknown): v is LiveTrack => v === 'COMMUNITY' || v === 'PLATFORM';
export const isSource = (v: unknown): v is LiveSource => v === 'ALL' || v === 'ANONYMOUS' || v === 'COMMUNITY';

/** 分项状态：文案、条带字形与解释。 */
export interface PartStatusMeta {
  label: string;
  glyph: 'ranked' | 'short' | 'awaiting' | 'missing' | 'disconnected' | 'unconfirmed' | 'excluded';
  stamp: 'sealed' | 'pending' | 'draft' | 'ok';
  note: string;
}
export const PART_STATUS: Record<string, PartStatusMeta> = {
  RANKED: { label: '已计入', glyph: 'ranked', stamp: 'ok', note: '达到样本线，分数计入汇总。' },
  INSUFFICIENT_SAMPLES: { label: '样本不足', glyph: 'short', stamp: 'pending', note: '已有结果，但独立样本未达门槛，不计入汇总。' },
  AWAITING_SCORE: { label: '待评分', glyph: 'awaiting', stamp: 'pending', note: '已有作品或运行，尚未产生可用分数。' },
  MISSING: { label: '未测', glyph: 'missing', stamp: 'draft', note: '该模型在此基准没有结果；不记零分。' },
  DISCONNECTED: { label: '缺少对比链接', glyph: 'disconnected', stamp: 'pending', note: '对比图未连通，无法给出跨组位次；组内结果见单基准榜。' },
  UNCONFIRMED_MODEL: { label: '模型待归名', glyph: 'unconfirmed', stamp: 'pending', note: '模型名称来自上传者声明，尚未归名确认。' },
  EXCLUDED: { label: '已排除', glyph: 'excluded', stamp: 'draft', note: '管理员已将该基准排除出自动汇总（含其后续版本）。' },
  UNAVAILABLE: { label: '不可用', glyph: 'excluded', stamp: 'draft', note: '该成员已撤回或不可公开访问。' },
};
export const partStatus = (s?: string | null): PartStatusMeta =>
  PART_STATUS[s ?? ''] ?? { label: s ?? '—', glyph: 'missing', stamp: 'draft', note: '' };

export const ROW_STATUS: Record<string, string> = { RANKED: '已上榜', CANDIDATE: '候选' };

/** 样本单位：投票者与贡献者是人，受控尝试不是人。 */
export function sampleUnitLabel(unit?: string | null): string {
  if (unit === 'VOTER_ACCOUNTS') return '位独立投票者';
  if (unit === 'CONTRIBUTOR_ACCOUNTS') return '位独立贡献者';
  if (unit === 'STARTED_ATTEMPTS') return '次已开始的尝试';
  return '个样本';
}
const UNIT_NOUN: Record<string, string> = { VOTER_ACCOUNTS: '投票者账户', CONTRIBUTOR_ACCOUNTS: '贡献者账户', STARTED_ATTEMPTS: '已开始的尝试' };
/** 看板样本单位可能是单一单位，也可能是多单位汇总（如 "VOTER_ACCOUNTS,STARTED_ATTEMPTS"）。 */
export function boardUnitSentence(board: LiveBoard): string {
  const n = board.minimumSamples ?? 3;
  const raw = board.sampleUnit ?? '';
  const units = raw === 'CONTRIBUTOR_OR_VOTER_ACCOUNTS' ? ['CONTRIBUTOR_ACCOUNTS', 'VOTER_ACCOUNTS']
    : raw === 'STARTED_ATTEMPTS_OR_VOTER_ACCOUNTS' ? ['STARTED_ATTEMPTS', 'VOTER_ACCOUNTS']
    : raw.split(/[^A-Z_]+/).filter((u) => u in UNIT_NOUN);
  if (units.length === 1) return `每个模型在每项基准至少 ${n} ${sampleUnitLabel(units[0])}`;
  const nouns = units.length ? units.map((u) => UNIT_NOUN[u]).join(' / ') : '按基准类型计';
  return `每个模型在每项基准至少 ${n} 份独立样本（${nouns}）`;
}

export function scoreLabel(metric?: string | null): string {
  return metric === 'PREFERENCE' ? '位次指数' : '规则得分';
}
export function boardScoreLabel(board: LiveBoard): string {
  return board.scope === 'GLOBAL' ? '总榜分' : scoreLabel(board.metric);
}
export function evidenceSampleLabel(unit?: string | null): string {
  if (unit === 'STARTED_ATTEMPTS') return '次已开始的尝试';
  if (unit === 'ACCOUNTS_AND_STARTED_ATTEMPTS') return '份独立证据（账户与尝试）';
  return '位独立参评者';
}
export function evidenceSampleSummary(adjustment: NonNullable<LiveRow['scoreAdjustment']>): string {
  const summary = `${adjustment.independentSamples ?? 0} ${evidenceSampleLabel(adjustment.sampleUnit)}`;
  return adjustment.sampleUnit === 'ACCOUNTS_AND_STARTED_ATTEMPTS'
    ? `${summary}：${adjustment.participants ?? 0} 位独立参评者、${adjustment.startedAttempts ?? 0} 次已开始的尝试`
    : summary;
}
export function formatScore(metric: string | null | undefined, v: number | null | undefined): string {
  if (v == null || !Number.isFinite(v)) return '—';
  return metric === 'PREFERENCE' ? v.toFixed(1) : v.toFixed(2);
}
export const formatRaw = (v: number | null | undefined) => (v == null || !Number.isFinite(v) ? '—' : v.toFixed(2));

/** 成员可链接：撤回/不可用成员（无 slug 或 number）不生成链接。 */
export function memberLink(m?: LiveMember | null, tab = 'ranking'): string | null {
  if (!m?.slug || !m.number || m.category === 'UNAVAILABLE') return null;
  return `/b/${encodeURIComponent(m.slug)}/v/${encodeURIComponent(m.number)}?tab=${tab}`;
}

/** 模型档案链接：带上当前口径，便于档案页打开同一实时视图。 */
export function modelLink(row: LiveRow, q: { track?: string; metric?: string; source?: string }): RouteLocationRaw | string | null {
  if (row.modelIdentityId) {
    const query: Record<string, string> = { track: q.track ?? 'COMMUNITY', metric: q.metric ?? 'PREFERENCE' };
    if (query.metric === 'PREFERENCE' && q.source) query.source = q.source;
    if (row.configuration?.key && query.metric === 'RULE_SCORE') query.configuration = row.configuration.key;
    return { name: 'model-detail', params: { id: row.modelIdentityId }, query };
  }
  return row.profileUrl && row.profileUrl.startsWith('/') ? row.profileUrl : null;
}

export function isPendingIdentity(row: LiveRow): boolean {
  return (row.modelStatus ?? '') !== '' && row.modelStatus !== 'CONFIRMED';
}

/* ---------------- 成员分组 / 覆盖条带 ---------------- */

export interface DomainGroup {
  category: DomainKey;
  label: string;
  members: LiveMember[];
}
const byTitle = (a: LiveMember, b: LiveMember) => (a.title ?? '').localeCompare(b.title ?? '', 'zh-Hans-CN');

export function groupMembersByDomain(members: LiveMember[] | undefined): DomainGroup[] {
  const list = members ?? [];
  return DOMAIN_ORDER.map((category) => ({
    category,
    label: domainLabel(category),
    members: list.filter((m) => m.category === category).slice().sort(byTitle),
  }));
}
/** 不属于七领域的成员（如套件中已撤回成员，category=UNAVAILABLE）。 */
export function otherMembers(members: LiveMember[] | undefined): LiveMember[] {
  return (members ?? []).filter((m) => !DOMAIN_ORDER.includes(m.category as DomainKey));
}

export function partMap(row: LiveRow): Map<string, LivePart> {
  return new Map((row.parts ?? []).filter((p) => p.versionId).map((p) => [p.versionId!, p]));
}

export interface StripTick {
  id: string;
  title: string;
  status: string;
  /** 样本进度 0–1（仅样本不足时用于部分填充） */
  fill: number;
}
export interface StripSegment {
  key: string;
  label: string;
  /** 相对宽度：GLOBAL 按成员数（至少 1），SUITE 按成员权重 */
  grow: number;
  empty: boolean;
  ticks: StripTick[];
}

function tickFor(m: LiveMember, part: LivePart | undefined, min: number, i: number): StripTick {
  const status = part?.status ?? (m.category === 'UNAVAILABLE' ? 'UNAVAILABLE' : 'MISSING');
  const samples = part?.samples ?? 0;
  return {
    id: m.versionId || `member-${i}`,
    title: m.title || '不可用成员',
    status,
    fill: status === 'RANKED' ? 1 : Math.max(0, Math.min(1, samples / Math.max(min, 1))),
  };
}

export function stripSegments(board: LiveBoard, row: LiveRow): StripSegment[] {
  const parts = partMap(row);
  const min = board.minimumSamples ?? 3;
  if (board.scope === 'SUITE') {
    return (board.members ?? []).map((m, i) => ({
      key: m.versionId || `member-${i}`,
      label: m.title || '不可用成员',
      grow: Math.max(m.weight ?? 1, 1),
      empty: false,
      ticks: [tickFor(m, m.versionId ? parts.get(m.versionId) : undefined, min, i)],
    }));
  }
  return groupMembersByDomain(board.members).map((g) => ({
    key: g.category,
    label: g.label,
    grow: Math.max(g.members.length, 1),
    empty: g.members.length === 0,
    ticks: g.members.map((m, i) => tickFor(m, m.versionId ? parts.get(m.versionId) : undefined, min, i)),
  }));
}

/** 条带的完整文字替代：读屏用户不看图也能知道每个领域的依据。 */
export function stripText(segments: StripSegment[], scope?: string): string {
  return segments
    .map((s) => {
      if (s.empty) return `${s.label}：暂无收录基准`;
      const ranked = s.ticks.filter((t) => t.status === 'RANKED').length;
      if (scope === 'SUITE') return `${s.label}：${partStatus(s.ticks[0]?.status).label}`;
      if (ranked === 0) {
        const tested = s.ticks.some((t) => t.status !== 'MISSING');
        return `${s.label}：${tested ? '有结果但未计入' : '未测'}（共 ${s.ticks.length} 项）`;
      }
      return `${s.label}：${ranked} / ${s.ticks.length} 项计入`;
    })
    .join('；');
}

/* ---------------- 变化 / 名次移动 ---------------- */

/** 判断两次读取是否有可见变化（忽略 asOf）。 */
export function boardSignature(board: LiveBoard | undefined): string {
  if (!board) return '';
  return JSON.stringify([
    board.policy, board.minimumSamples, board.availableBenchmarks, board.qualifiedBenchmarks, board.excludedBenchmarks,
    (board.members ?? []).map((m) => m.versionId),
    (board.entries ?? []).map((e) => [e.key, e.rank, e.score, e.observedScore, e.scoreAdjustment, e.status, e.participants, e.startedAttempts, e.comparisons,
      (e.parts ?? []).map((p) => [p.versionId, p.status, p.score, p.samples])]),
  ]);
}

export type Movement = { kind: 'up' | 'down'; by: number } | { kind: 'new' } | null;

/** 与上一次读取比较名次；只描述两次实时读取之间的变化，不是历史趋势。 */
export function rankMovement(previous: LiveBoard | undefined, row: LiveRow): Movement {
  if (!previous || !row.key || row.rank == null) return null;
  const before = previous.entries?.find((e) => e.key === row.key);
  if (!before || before.rank == null) return { kind: 'new' };
  if (before.rank === row.rank) return null;
  return before.rank > row.rank ? { kind: 'up', by: before.rank - row.rank } : { kind: 'down', by: row.rank - before.rank };
}

/** 领域图：每个领域的收录基准数与「有可用领域分」的行数。 */
export function domainCoverage(board: LiveBoard): { category: DomainKey; label: string; benchmarks: number; scoredRows: number }[] {
  const groups = groupMembersByDomain(board.members);
  return groups.map((g) => ({
    category: g.category,
    label: g.label,
    benchmarks: g.members.length,
    scoredRows: (board.entries ?? []).filter((e) => e.domains?.some((d) => d.category === g.category && d.score != null)).length,
  }));
}

/** 领域分：缺失领域补 null 行，顺序固定。 */
export function rowDomains(row: LiveRow): { category: DomainKey; label: string; score: number | null; covered: number; total: number }[] {
  return DOMAIN_ORDER.map((category) => {
    const d = row.domains?.find((x) => x.category === category);
    return { category, label: domainLabel(category), score: d?.score ?? null, covered: d?.covered ?? 0, total: d?.total ?? 0 };
  });
}
