/** Local, pinned SVG silhouettes; provenance and license live beside the assets. */
export const AI_INK_LOGOS = [
  { id: 'gpt', name: 'GPT', src: '/brand/ai/openai.svg' },
  { id: 'claude', name: 'Claude', src: '/brand/ai/claude.svg' },
  { id: 'gemini', name: 'Gemini', src: '/brand/ai/gemini.svg' },
  { id: 'grok', name: 'Grok', src: '/brand/ai/grok.svg' },
] as const;

export type InkPhase = 'scatter' | 'ring' | 'gather' | 'formed';

export function inkPhase(seconds: number): InkPhase {
  if (seconds < .22) return 'scatter';
  if (seconds < .62) return 'ring';
  return seconds < 1.85 ? 'gather' : 'formed';
}
