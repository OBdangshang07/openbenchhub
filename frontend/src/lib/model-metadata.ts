import type { SubmissionView } from '@/lib/types';

export type ModelMetadata = NonNullable<SubmissionView['modelMetadata']>;
export const metadataSourceLabel = (source?: string) => ({
  AGENT: 'Agent 填写', UPLOADER: '上传者确认', ADMIN: '管理员更正', LEGACY: '历史上传声明', PLATFORM: '平台记录',
}[source ?? ''] ?? '上传声明');

export function reasoningLabel(metadata?: ModelMetadata): string {
  if (metadata?.reasoningStatus === 'NOT_OFFERED') return '工具未提供设置';
  if (metadata?.reasoningStatus === 'PENDING') return `${metadata.reasoningEffort || '未填写'} · 待确认`;
  return metadata?.reasoningEffort || '不清楚';
}
