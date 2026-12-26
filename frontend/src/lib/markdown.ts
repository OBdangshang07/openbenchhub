/**
 * 用户内容 Markdown 渲染：marked 解析 + DOMPurify 消毒。
 * 红线：禁原始 HTML；引用 URL 只允许 HTTP(S)。渲染结果只用于 v-html=".markdown" 容器。
 */
import { marked } from 'marked';
import DOMPurify from 'dompurify';

marked.setOptions({ gfm: true, breaks: true });
// 不把用户直接输入的 HTML 当成 Markdown 生成的标签。
marked.use({ renderer: { html: ({ text }) => escapeText(text) } });

const SANITIZE_OPTS = {
  // 不允许原始 HTML 进入 DOM；仅保留 Markdown 产物标签
  ALLOWED_TAGS: [
    'h1', 'h2', 'h3', 'h4', 'h5', 'h6', 'p', 'br', 'hr',
    'ul', 'ol', 'li', 'blockquote', 'pre', 'code',
    'em', 'strong', 'del', 'a', 'table', 'thead', 'tbody', 'tr', 'th', 'td',
  ],
  ALLOWED_ATTR: ['href', 'title'],
  ALLOWED_URI_REGEXP: /^https?:\/\//i,
};

export function renderMarkdown(source: string | null | undefined): string {
  if (!source) return '';
  const raw = marked.parse(source, { async: false });
  return sanitizeMarkdownHtml(raw);
}

/** 供数学 Markdown 使用相同的标签和 URL 策略。 */
export function sanitizeMarkdownHtml(raw: string): string {
  return DOMPurify.sanitize(raw, SANITIZE_OPTS);
}

/** 纯文本转义展示（模型反馈、引用核查文字等不可信内容）。 */
export function escapeText(s: string | null | undefined): string {
  return (s ?? '').replace(/[&<>"']/g, (c) => ({
    '&': '&amp;', '<': '&lt;', '>': '&gt;', '"': '&quot;', "'": '&#39;',
  })[c]!);
}
