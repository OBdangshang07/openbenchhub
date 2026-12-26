/**
 * 复制到剪贴板：优先 Clipboard API，失败或不可用时退回 execCommand。
 * 抛出错误表示两种方式都失败，由调用方提示手动复制。
 */
export async function copyText(text: string): Promise<void> {
  if (typeof navigator !== 'undefined' && typeof navigator.clipboard?.writeText === 'function') {
    try {
      await navigator.clipboard.writeText(text);
      return;
    } catch {
      /* 权限或非安全上下文：退回 execCommand */
    }
  }
  const ta = document.createElement('textarea');
  ta.value = text;
  ta.setAttribute('readonly', '');
  ta.style.position = 'fixed';
  ta.style.opacity = '0';
  document.body.appendChild(ta);
  ta.select();
  try {
    if (!document.execCommand('copy')) throw new Error('复制失败');
  } finally {
    ta.remove();
  }
}
