/**
 * 请求序号闸：防止过期异步响应覆盖新状态。
 *
 * 用法：每次发起会更新同一组状态的新请求前调用 `next()` 取得序号；
 * 响应回来（无论成功或失败）先 `isCurrent(seq)` 判断，过期响应一律丢弃，
 * 不更新数据、不更新错误、不改动 loading（由最新请求全权负责）。
 * 组件卸载时 `invalidate()` 使所有在途请求失效。
 */
export interface RequestGate {
  next(): number;
  isCurrent(seq: number): boolean;
  invalidate(): void;
}

export function createRequestGate(): RequestGate {
  let current = 0;
  return {
    next: () => ++current,
    isCurrent: (seq) => seq === current,
    invalidate: () => {
      ++current;
    },
  };
}
