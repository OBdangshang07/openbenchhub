import katex from 'katex';
import { Marked } from 'marked';
import { escapeText, sanitizeMarkdownHtml } from './markdown';

/** 公式先作为 Markdown token 保留，消毒正文后再渲染，避免下标和括号被 Markdown 改写。 */
export function renderMathMarkdown(source: string): string {
  const formulas = new Map<string, { raw: string; expression: string; displayMode: boolean }>();
  const prefix = `OBHMATH${crypto.randomUUID().replaceAll('-', '')}X`;
  const parser = new Marked({
    gfm: true,
    breaks: true,
    renderer: { html: ({ text }) => escapeText(text) },
    extensions: [{
      name: 'math',
      level: 'inline',
      start: (text) => text.search(/\$|\\[([]/),
      tokenizer(text) {
        if (this.lexer.state.inLink) return undefined;
        const match = /^(?:\$\$([\s\S]+?)\$\$|\\\[([\s\S]+?)\\\]|\\\(([^\n]+?)\\\)|\$([^$\n]+?)\$)/.exec(text);
        if (!match) return undefined;
        return { type: 'math', raw: match[0], expression: match[1] ?? match[2] ?? match[3] ?? match[4] ?? '', displayMode: !!(match[1] ?? match[2]) };
      },
      renderer(token) {
        const marker = `${prefix}${formulas.size}END`;
        formulas.set(marker, { raw: token.raw, expression: token.expression as string, displayMode: token.displayMode as boolean });
        return marker;
      },
    }],
  });
  const document = new DOMParser().parseFromString(sanitizeMarkdownHtml(parser.parse(source, { async: false })), 'text/html');
  const walker = document.createTreeWalker(document.body, NodeFilter.SHOW_TEXT);
  const nodes: Text[] = [];
  while (walker.nextNode()) {
    const node = walker.currentNode as Text;
    if (!node.parentElement?.closest('pre,code,a')) nodes.push(node);
  }
  const formula = new RegExp(`${prefix}\\d+END`, 'g');
  for (const node of nodes) {
    const text = node.textContent ?? '';
    const fragment = document.createDocumentFragment();
    let offset = 0;
    for (const match of text.matchAll(formula)) {
      fragment.append(document.createTextNode(text.slice(offset, match.index)));
      const { raw, expression, displayMode } = formulas.get(match[0])!;
      const span = document.createElement('span');
      try {
        if (expression.length > 12000) throw new Error('Formula exceeds rendering limit');
        span.innerHTML = katex.renderToString(expression, { trust: false, throwOnError: true, maxSize: 10, maxExpand: 300, displayMode });
      } catch { span.textContent = raw; }
      fragment.append(span);
      offset = match.index + match[0].length;
    }
    if (offset) { fragment.append(document.createTextNode(text.slice(offset))); node.replaceWith(fragment); }
  }
  return document.body.innerHTML;
}
