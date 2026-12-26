/**
 * 重构后交互与动效的纯逻辑：权重分配、计数轮字位、笔触指示器边缘时序、天平角度、落印位置、页码条。
 */
import { describe, expect, it } from 'vitest';
import { boundaryPositions, moveBoundary, normalizeWeights, weightSum } from '@/lib/weights';
import { odometerCells } from '@/lib/odometer';
import { edgeTargets, edgeTiming } from '@/lib/ink-indicator';
import { balanceAngle, BALANCE_TILT } from '@/lib/balance';
import { sealCenter } from '@/lib/seal';
import { pageTokens } from '@/lib/pagination';

describe('权重分配账条', () => {
  it('移动分界只在相邻两项间转移，总和不变', () => {
    const next = moveBoundary([40, 30, 30], 0, 10);
    expect(next).toEqual([50, 20, 30]);
    expect(weightSum(next)).toBe(100);
    expect(moveBoundary([40, 30, 30], 1, -5)).toEqual([40, 25, 35]);
  });
  it('不会出现负数：超出部分被截断', () => {
    expect(moveBoundary([40, 30, 30], 0, 99)).toEqual([70, 0, 30]);
    expect(moveBoundary([40, 30, 30], 0, -99)).toEqual([0, 70, 30]);
  });
  it('越界索引与非法增量不改变数据，空值按 0 处理', () => {
    expect(moveBoundary([50, 50], 1, 5)).toEqual([50, 50]);
    expect(moveBoundary([50, 50], 0, Number.NaN)).toEqual([50, 50]);
    expect(moveBoundary([Number.NaN, 20], 0, -5)).toEqual([0, 20]);
  });
  it('按比例调整为 100：整数、总和精确、最大余数分配', () => {
    expect(normalizeWeights([1, 1, 1])).toEqual([34, 33, 33]);
    expect(normalizeWeights([30, 30])).toEqual([50, 50]);
    expect(normalizeWeights([0, 0, 0, 0])).toEqual([25, 25, 25, 25]);
    const n = normalizeWeights([7, 13, 29, 2]);
    expect(weightSum(n)).toBe(100);
    expect(normalizeWeights([])).toEqual([]);
  });
  it('设下限时（基准集成员权重 ≥ 1）拖动不会把任一项压到下限以下', () => {
    expect(moveBoundary([3, 2], 0, 99, 1)).toEqual([4, 1]);
    expect(moveBoundary([3, 2], 0, -99, 1)).toEqual([1, 4]);
    // 已低于下限的项不会被继续压低，但可以被加回
    expect(moveBoundary([0, 5], 0, -3, 1)).toEqual([0, 5]);
    expect(moveBoundary([0, 5], 0, 2, 1)).toEqual([2, 3]);
  });
  it('设下限时按比例换算仍保证每项 ≥ 下限且总和精确', () => {
    const n = normalizeWeights([100, 1, 1, 1], 100, 1);
    expect(n.every((v) => v >= 1)).toBe(true);
    expect(weightSum(n)).toBe(100);
    const tiny = normalizeWeights([200, 1], 100, 1);
    expect(tiny).toEqual([99, 1]);
    expect(normalizeWeights([3, 2], 100, 1)).toEqual([60, 40]);
  });
  it('分界位置为左侧累计权重', () => {
    expect(boundaryPositions([20, 30, 50])).toEqual([20, 50]);
  });
});

describe('计数轮字位', () => {
  it('数字与非数字分开，按从右数的位次给稳定 key', () => {
    const cells = odometerCells('62.50');
    expect(cells.map((c) => c.digit)).toEqual([6, 2, null, 5, 0]);
    expect(cells.map((c) => c.key)).toEqual(['p4', 'p3', 'p2', 'p1', 'p0']);
    expect(odometerCells('—')[0]!.digit).toBeNull();
  });
  it('位数增加时，低位 key 不变（不会整体重排）', () => {
    const a = odometerCells('99').map((c) => c.key);
    const b = odometerCells('100').map((c) => c.key);
    expect(b.slice(1)).toEqual(a);
  });
  it('低位转得更久', () => {
    const cells = odometerCells('123');
    expect(cells[2]!.duration).toBeGreaterThan(cells[0]!.duration);
  });
});

describe('笔触指示器', () => {
  it('横向与纵向起止边', () => {
    const el = { offsetLeft: 10, offsetTop: 4, offsetWidth: 80, offsetHeight: 30 };
    expect(edgeTargets(el, 'x')).toEqual({ start: 10, end: 90 });
    expect(edgeTargets(el, 'y')).toEqual({ start: 4, end: 34 });
  });
  it('向前移动：后边（end）先走，前边延迟追上；向后相反', () => {
    const fwd = edgeTiming({ start: 0, end: 80 }, { start: 200, end: 290 });
    expect(fwd.end.delay).toBe(0);
    expect(fwd.start.delay).toBeGreaterThan(0);
    const back = edgeTiming({ start: 200, end: 290 }, { start: 0, end: 80 });
    expect(back.start.delay).toBe(0);
    expect(back.end.delay).toBeGreaterThan(0);
  });
  it('拖尾延迟有上限，不拖慢操作', () => {
    const far = edgeTiming({ start: 0, end: 10 }, { start: 5000, end: 5100 });
    expect(far.start.delay).toBeLessThanOrEqual(0.11);
    expect(far.start.delay + far.start.duration).toBeLessThan(0.5);
  });
});

describe('天平角度', () => {
  it('已记录倾足、预览倾一半、平局与弃权水平；左侧下沉为负角', () => {
    expect(balanceAngle('LEFT', null)).toBe(-BALANCE_TILT);
    expect(balanceAngle('RIGHT', null)).toBe(BALANCE_TILT);
    expect(balanceAngle(null, 'LEFT')).toBe(-BALANCE_TILT / 2);
    expect(balanceAngle(null, 'TIE')).toBe(0);
    expect(balanceAngle('ABSTAIN', 'LEFT')).toBe(0);
    expect(balanceAngle(null, null)).toBe(0);
  });
  it('已记录的选择优先于预览', () => {
    expect(balanceAngle('RIGHT', 'LEFT')).toBe(BALANCE_TILT);
  });
});

describe('落印位置', () => {
  it('落在锚点中心；靠边时钳制在视口内', () => {
    expect(sealCenter({ left: 100, top: 200, width: 200, height: 100 }, { width: 1440, height: 900 }, 120)).toEqual({ x: 200, y: 250 });
    const edge = sealCenter({ left: -50, top: 880, width: 60, height: 40 }, { width: 1440, height: 900 }, 120);
    expect(edge.x).toBe(68);
    expect(edge.y).toBe(900 - 68);
  });
  it('无锚点时落在视口中央', () => {
    expect(sealCenter(null, { width: 800, height: 600 }, 100)).toEqual({ x: 400, y: 300 });
  });
});

describe('页码条', () => {
  it('7 页以内全部列出', () => {
    expect(pageTokens(0, 5)).toEqual([0, 1, 2, 3, 4]);
  });
  it('多页时保留首尾与当前邻近页，其余省略；不出现只省略一页的空档', () => {
    expect(pageTokens(10, 20)).toEqual([0, 'gap', 9, 10, 11, 'gap', 19]);
    expect(pageTokens(0, 20)).toEqual([0, 1, 2, 3, 4, 'gap', 19]);
    expect(pageTokens(19, 20)).toEqual([0, 'gap', 15, 16, 17, 18, 19]);
    expect(pageTokens(3, 20)).toEqual([0, 1, 2, 3, 4, 'gap', 19]);
  });
  it('越界页码被钳制，空数据返回空', () => {
    expect(pageTokens(99, 3)).toEqual([0, 1, 2]);
    expect(pageTokens(0, 0)).toEqual([]);
  });
});
