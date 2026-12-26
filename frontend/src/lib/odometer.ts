/**
 * 计数轮的字位拆分：按从右往左的位次给每个字符稳定 key（数值位数变化时高位新增、低位不重排），
 * 低位滚动更久、更晚停，形成机械计数器的错落感。
 */
export interface OdoCell { key: string; char: string; digit: number | null; delay: number; duration: number }

export function odometerCells(text: string): OdoCell[] {
  const chars = [...text];
  const n = chars.length;
  return chars.map((char, i) => {
    const fromRight = n - 1 - i;
    const digit = /\d/.test(char) ? Number(char) : null;
    return {
      key: `p${fromRight}`,
      char,
      digit,
      // 低位（fromRight 小）多转一会儿：时长 620–980ms，延迟 0–120ms
      delay: Math.min(120, fromRight * 30),
      duration: Math.max(620, 980 - fromRight * 90),
    };
  });
}
