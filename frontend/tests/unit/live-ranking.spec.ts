// 实时总榜展示规则（纯函数）。所有数据均为测试夹具（fixture-*），不代表任何真实模型或成绩。
import { describe, expect, it } from 'vitest';
import {
  boardSignature, boardUnitSentence, domainCoverage, formatScore, memberLink, modelLink, partStatus,
  rankMovement, rowDomains, scoreLabel, stripSegments, stripText, boardScoreLabel, evidenceSampleLabel,
} from '@/lib/live-ranking';
import type { LiveBoard, LiveRow } from '@/lib/api/liveRankings';

const members = [
  { versionId: 'fx-fe-1', slug: 'fixture-fe', number: '1.0.0', title: '夹具·前端甲', category: 'FRONTEND' },
  { versionId: 'fx-fe-2', slug: 'fixture-fe2', number: '1.0.0', title: '夹具·前端乙', category: 'FRONTEND' },
  { versionId: 'fx-math', slug: 'fixture-math', number: '2.0.0', title: '夹具·数学', category: 'MATH' },
];
const row: LiveRow = {
  key: 'fixture-model-a', modelIdentityId: 'fx-id-a', model: 'fixture-model-a', rank: 1, score: 61.2, status: 'RANKED',
  parts: [
    { versionId: 'fx-fe-1', status: 'RANKED', score: 61.2, samples: 4 },
    { versionId: 'fx-math', status: 'INSUFFICIENT_SAMPLES', score: null, samples: 2 },
  ],
  domains: [{ category: 'FRONTEND', score: 61.2, covered: 1, total: 2 }],
};
const board: LiveBoard = { scope: 'GLOBAL', metric: 'PREFERENCE', minimumSamples: 3, members, entries: [row] };

describe('分数与缺失', () => {
  it('总榜与原始得分的名称区分，计分证据变化会触发刷新', () => {
    expect(boardScoreLabel(board)).toBe('总榜分');
    expect(boardScoreLabel({ ...board, scope: 'SUITE' })).toBe('位次指数');
    expect(evidenceSampleLabel('STARTED_ATTEMPTS')).toBe('次已开始的尝试');
    expect(evidenceSampleLabel('ACCOUNTS_AND_STARTED_ATTEMPTS')).not.toMatch(/位|人/);
    expect(boardSignature(board)).not.toBe(boardSignature({ ...board, entries: [{ ...row, observedScore: 99 }] }));
  });
  it('null 显示为缺失而不是 0；0 是真实分数', () => {
    expect(formatScore('PREFERENCE', null)).toBe('—');
    expect(formatScore('PREFERENCE', undefined)).toBe('—');
    expect(formatScore('PREFERENCE', 0)).toBe('0.0');
    expect(formatScore('RULE_SCORE', 0)).toBe('0.00');
    expect(formatScore('RULE_SCORE', Number.NaN)).toBe('—');
  });
  it('分数名称不称为正确率或综合智力', () => {
    expect(scoreLabel('PREFERENCE')).toBe('位次指数');
    expect(scoreLabel('RULE_SCORE')).toBe('规则得分');
    for (const s of [scoreLabel('PREFERENCE'), scoreLabel('RULE_SCORE')]) expect(s).not.toMatch(/正确率|准确率|智力|智能/);
  });
  it('缺失领域补 null 行且顺序固定', () => {
    const d = rowDomains(row);
    expect(d.map((x) => x.category)).toEqual(['FRONTEND', 'BACKEND', 'ALGORITHM', 'MATH', 'WRITING', 'RESEARCH', 'MULTIMODAL']);
    expect(d[0].score).toBe(61.2);
    expect(d[3].score).toBeNull();
  });
  it('未知分项状态不会被当作已计入', () => {
    expect(partStatus('SOMETHING_NEW').glyph).toBe('missing');
    expect(partStatus(undefined).label).toBe('—');
  });
});

describe('覆盖条带', () => {
  it('GLOBAL 按七领域分段；无成员的领域标为暂无收录，未覆盖的成员是未测', () => {
    const segs = stripSegments(board, row);
    expect(segs).toHaveLength(7);
    const fe = segs.find((s) => s.key === 'FRONTEND')!;
    expect(fe.ticks.map((t) => t.status)).toEqual(['RANKED', 'MISSING']);
    expect(segs.find((s) => s.key === 'BACKEND')!.empty).toBe(true);
    const math = segs.find((s) => s.key === 'MATH')!;
    expect(math.ticks[0].fill).toBeCloseTo(2 / 3);
    const text = stripText(segs, 'GLOBAL');
    expect(text).toContain('前端：1 / 2 项计入');
    expect(text).toContain('数学：有结果但未计入（共 1 项）');
    expect(text).toContain('后端：暂无收录基准');
  });
  it('SUITE 按成员与权重分段，撤回成员显示不可用', () => {
    const suite: LiveBoard = { scope: 'SUITE', minimumSamples: 3, members: [{ ...members[0], weight: 3 }, { category: 'UNAVAILABLE', weight: 1 }] };
    const segs = stripSegments(suite, row);
    expect(segs.map((s) => s.grow)).toEqual([3, 1]);
    expect(segs[1].ticks[0].status).toBe('UNAVAILABLE');
    expect(stripText(segs, 'SUITE')).toBe('夹具·前端甲：已计入；不可用成员：不可用');
  });
  it('领域图统计每个领域的基准数与有领域分的行数', () => {
    const cov = domainCoverage(board);
    expect(cov.find((c) => c.category === 'FRONTEND')).toMatchObject({ benchmarks: 2, scoredRows: 1 });
    expect(cov.find((c) => c.category === 'MATH')).toMatchObject({ benchmarks: 1, scoredRows: 0 });
  });
});

describe('链接与口径', () => {
  it('撤回成员不生成链接', () => {
    expect(memberLink(members[0])).toBe('/b/fixture-fe/v/1.0.0?tab=ranking');
    expect(memberLink({ category: 'UNAVAILABLE', slug: 'x', number: '1' })).toBeNull();
    expect(memberLink({ title: 'no slug' })).toBeNull();
  });
  it('模型链接带上口径；RULE_SCORE 不带对比来源；外部链接被拒绝', () => {
    expect(modelLink(row, { track: 'PLATFORM', metric: 'PREFERENCE', source: 'ANONYMOUS' }))
      .toEqual({ name: 'model-detail', params: { id: 'fx-id-a' }, query: { track: 'PLATFORM', metric: 'PREFERENCE', source: 'ANONYMOUS' } });
    const rule = modelLink({ ...row, configuration: { key: 'cfg-1' } as never }, { track: 'COMMUNITY', metric: 'RULE_SCORE', source: 'ANONYMOUS' });
    expect(rule).toEqual({ name: 'model-detail', params: { id: 'fx-id-a' }, query: { track: 'COMMUNITY', metric: 'RULE_SCORE', configuration: 'cfg-1' } });
    expect(modelLink({ key: 'x', profileUrl: 'https://evil.example/' }, {})).toBeNull();
    expect(modelLink({ key: 'x', profileUrl: '/models/x' }, {})).toBe('/models/x');
  });
  it('样本线句子区分人和尝试', () => {
    expect(boardUnitSentence({ minimumSamples: 3, sampleUnit: 'VOTER_ACCOUNTS' })).toBe('每个模型在每项基准至少 3 位独立投票者');
    expect(boardUnitSentence({ minimumSamples: 5, sampleUnit: 'STARTED_ATTEMPTS' })).toBe('每个模型在每项基准至少 5 次已开始的尝试');
    expect(boardUnitSentence({ minimumSamples: 3, sampleUnit: 'CONTRIBUTOR_ACCOUNTS,STARTED_ATTEMPTS' })).toContain('贡献者账户 / 已开始的尝试');
  });
});

describe('变化检测', () => {
  it('签名忽略 asOf，但对名次与样本变化敏感', () => {
    expect(boardSignature({ ...board, asOf: '2026-10-06T00:00:00Z' })).toBe(boardSignature({ ...board, asOf: '2026-10-06T00:05:00Z' }));
    const moved = { ...board, entries: [{ ...row, parts: [{ ...row.parts![0], samples: 5 }] }] };
    expect(boardSignature(moved)).not.toBe(boardSignature(board));
  });
  it('名次移动只比较上一次读取', () => {
    const prev: LiveBoard = { entries: [{ key: 'fixture-model-a', rank: 3 }] };
    expect(rankMovement(undefined, row)).toBeNull();
    expect(rankMovement(prev, row)).toEqual({ kind: 'up', by: 2 });
    expect(rankMovement({ entries: [] }, row)).toEqual({ kind: 'new' });
    expect(rankMovement(prev, { ...row, rank: 3 })).toBeNull();
    expect(rankMovement(prev, { ...row, rank: null })).toBeNull();
  });
});
