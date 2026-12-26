/**
 * 评分维度权重分配：一条 100 分的账条，拖动分隔线在相邻两项之间转移权重。
 * 所有函数纯整数运算，总和保持不变；不会产生负数。
 */

const toInt = (v: number | null | undefined): number => (Number.isFinite(v as number) ? Math.max(0, Math.round(v as number)) : 0);

/** 在第 i 项与第 i+1 项之间移动分隔线：第 i 项增加 delta，第 i+1 项相应减少（双方都不低于 min，默认 0）。 */
export function moveBoundary(weights: readonly number[], i: number, delta: number, min = 0): number[] {
  const w = weights.map(toInt);
  if (i < 0 || i >= w.length - 1 || !Number.isFinite(delta)) return w;
  const d = Math.round(delta);
  const left = w[i]!;
  const right = w[i + 1]!;
  const applied = Math.max(Math.min(0, min - left), Math.min(Math.max(0, right - min), d));
  w[i] = left + applied;
  w[i + 1] = right - applied;
  return w;
}

/**
 * 按比例把权重调整为整数且总和为 total（最大余数法）；全为 0 时平均分配。
 * min > 0 时低于 min 的项补足到 min，差额从当前最大项扣除（项数 × min 不超过 total 时总和仍为 total）。
 */
export function normalizeWeights(weights: readonly number[], total = 100, min = 0): number[] {
  const out = proportional(weights, total);
  if (min <= 0 || out.length * min > total) return out;
  for (let i = 0; i < out.length; i++) {
    while (out[i]! < min) {
      const j = out.reduce((best, v, k) => (v > out[best]! ? k : best), 0);
      if (out[j]! <= min) return out;
      out[j]! -= 1;
      out[i]! += 1;
    }
  }
  return out;
}

function proportional(weights: readonly number[], total: number): number[] {
  const w = weights.map(toInt);
  if (!w.length) return [];
  const sum = w.reduce((a, b) => a + b, 0);
  const base = sum > 0 ? w : w.map(() => 1);
  const baseSum = base.reduce((a, b) => a + b, 0);
  const exact = base.map((v) => (v / baseSum) * total);
  const floors = exact.map(Math.floor);
  let rest = total - floors.reduce((a, b) => a + b, 0);
  const order = exact.map((v, i) => ({ i, frac: v - Math.floor(v) })).sort((a, b) => b.frac - a.frac || a.i - b.i);
  for (const { i } of order) {
    if (rest <= 0) break;
    floors[i]! += 1;
    rest -= 1;
  }
  return floors;
}

/** 分隔线位置（从左累计的权重），用于 slider 的 aria-valuenow。 */
export function boundaryPositions(weights: readonly number[]): number[] {
  const out: number[] = [];
  let acc = 0;
  for (let i = 0; i < weights.length - 1; i++) {
    acc += toInt(weights[i]);
    out.push(acc);
  }
  return out;
}

export function weightSum(weights: readonly number[]): number {
  return weights.reduce<number>((a, b) => a + toInt(b), 0);
}
