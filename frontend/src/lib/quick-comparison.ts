import type { RoundView } from './types';

// One-use handoff, bound to the account/session. No storage or identity prefetch.
let pending: { userId: string; epoch: number; round: RoundView; createdAt: number } | null = null;
export function rememberQuickRound(round: RoundView, userId: string, epoch: number): void {
  pending = { round, userId, epoch, createdAt: Date.now() };
}
export function takeQuickRound(versionId: string, userId: string | undefined, epoch: number): RoundView | null {
  const value = pending;
  pending = null;
  return value && value.userId === userId && value.epoch === epoch && value.round.versionId === versionId
    && value.round.mode === 'ANONYMOUS' && Date.now() - value.createdAt < 15000 ? value.round : null;
}
