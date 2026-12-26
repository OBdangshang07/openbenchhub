/** 天平横梁角度：已记录的选择倾足 7°，预览只倾一半；平局与弃权保持水平。负角为左侧下沉。 */
export type BalanceChoice = 'LEFT' | 'RIGHT' | 'TIE' | 'ABSTAIN';

export const BALANCE_TILT = 7;

export function balanceAngle(recorded: BalanceChoice | null | undefined, preview: BalanceChoice | null | undefined): number {
  const pick = recorded ?? preview ?? null;
  const factor = recorded ? 1 : 0.5;
  if (pick === 'LEFT') return -BALANCE_TILT * factor;
  if (pick === 'RIGHT') return BALANCE_TILT * factor;
  return 0;
}
