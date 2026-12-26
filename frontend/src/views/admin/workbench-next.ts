/**
 * 管理工作台「下一项待办」辅助。
 *
 * 审核/处理动作成功后重读 GET /admin/workbench（以服务端重读为准，
 * 已处理项由后端移除，不靠前端正跳），返回排除刚处理项之后的第一项待办。
 * 接口未部署或调取失败时返回 undefined，调用方静默降级，不影响已完成的操作。
 */
import { adminWorkbench, type WorkbenchItem } from '@/lib/api/pending';

const KIND_LABELS: Record<string, string> = {
  VERSION: '待审版本',
  SUITE: '待审基准集',
  MODEL: '待审模型',
  REPORT: '举报',
};

/** 待办类别的中文标签；契约未核对的类别原样显示，不臆造。 */
export function workbenchKindLabel(kind: string | null | undefined): string {
  return KIND_LABELS[kind ?? ''] ?? kind ?? '';
}

/**
 * 重读工作台待办，返回排除 excludeId 之后的第一项；
 * 无剩余待办返回 null；接口失败或未部署（404）返回 undefined。
 * 各类待办 ID 全局唯一，按 ID 排除即覆盖「id/kind 不同」的语义。
 */
export async function nextWorkbenchTodo(excludeId: string): Promise<WorkbenchItem | null | undefined> {
  try {
    const wb = await adminWorkbench();
    if (!wb) return null;
    return (wb.items ?? []).find((i) => i.id !== excludeId) ?? null;
  } catch {
    return undefined;
  }
}
