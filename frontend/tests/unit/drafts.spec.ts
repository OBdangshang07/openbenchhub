/**
 * drafts.ts 边界测试：账号隔离、防抖/落盘、过期清理、pending 未决不覆盖、
 * takePending 后不丢内容、clear 后不重写。
 */
import { beforeEach, describe, expect, it, vi } from 'vitest';
import { nextTick, ref } from 'vue';
import { createPinia, setActivePinia } from 'pinia';
import { useFormDraft } from '@/lib/drafts';
import { useAuthStore } from '@/stores/auth';

/** 内存 localStorage 替身。 */
function stubLocalStorage(): void {
  const store = new Map<string, string>();
  vi.stubGlobal('localStorage', {
    get length() { return store.size; },
    key: (i: number) => [...store.keys()][i] ?? null,
    getItem: (k: string) => store.get(k) ?? null,
    setItem: (k: string, v: string) => void store.set(k, String(v)),
    removeItem: (k: string) => void store.delete(k),
    clear: () => store.clear(),
  });
}

function loginAs(id: string): void {
  const auth = useAuthStore();
  // @ts-expect-error 测试直接写入内存会话
  auth.user = { id, login: id, displayName: id, role: 'USER' };
}

function readEntry(key: string): { savedAt: number; data: unknown } | null {
  const raw = localStorage.getItem(key);
  return raw ? JSON.parse(raw) : null;
}

beforeEach(() => {
  stubLocalStorage();
  setActivePinia(createPinia());
  vi.useFakeTimers();
});

describe('useFormDraft', () => {
  it('防抖后按 userId+scope 落盘', async () => {
    loginAs('alice');
    const text = ref('');
    useFormDraft('new-benchmark', () => ({ text: text.value }), [text]);
    text.value = '题目草稿';
    await nextTick();
    vi.advanceTimersByTime(700);
    expect(readEntry('obh:draft:alice:new-benchmark')?.data).toEqual({ text: '题目草稿' });
  });

  it('flush 立即落盘（pagehide/卸载路径）', async () => {
    loginAs('alice');
    const text = ref('');
    const draft = useFormDraft('new-benchmark', () => ({ text: text.value }), [text]);
    text.value = '最后 600ms 的输入';
    await nextTick();
    draft.flush();
    expect(readEntry('obh:draft:alice:new-benchmark')?.data).toEqual({ text: '最后 600ms 的输入' });
  });

  it('账号切换取消旧账号未执行的写入', async () => {
    loginAs('alice');
    const text = ref('');
    useFormDraft('new-benchmark', () => ({ text: text.value }), [text]);
    text.value = 'alice 的内容';
    await nextTick();
    loginAs('bob'); // 防抖窗口内切换账号
    vi.advanceTimersByTime(1000);
    expect(readEntry('obh:draft:alice:new-benchmark')).toBeNull();
    expect(readEntry('obh:draft:bob:new-benchmark')).toBeNull();
  });

  it('账号隔离：bob 读不到 alice 的暂存', async () => {
    localStorage.setItem('obh:draft:alice:new-benchmark', JSON.stringify({ savedAt: Date.now(), data: { text: 'A' } }));
    loginAs('bob');
    const text = ref('');
    const draft = useFormDraft('new-benchmark', () => ({ text: text.value }), [text]);
    expect(draft.pending.value).toBeNull();
  });

  it('过期条目被清理且不提供恢复', async () => {
    const old = Date.now() - 8 * 24 * 60 * 60 * 1000;
    localStorage.setItem('obh:draft:alice:new-benchmark', JSON.stringify({ savedAt: old, data: { text: '旧' } }));
    loginAs('alice');
    const text = ref('');
    const draft = useFormDraft('new-benchmark', () => ({ text: text.value }), [text]);
    expect(draft.pending.value).toBeNull();
    expect(readEntry('obh:draft:alice:new-benchmark')).toBeNull();
  });

  it('pending 未决时不覆盖磁盘上的旧暂存', async () => {
    localStorage.setItem('obh:draft:alice:new-benchmark', JSON.stringify({ savedAt: Date.now(), data: { text: '旧缓存' } }));
    loginAs('alice');
    const text = ref('');
    useFormDraft('new-benchmark', () => ({ text: text.value }), [text]);
    text.value = '初始化或新输入';
    await nextTick();
    vi.advanceTimersByTime(1000);
    expect(readEntry('obh:draft:alice:new-benchmark')?.data).toEqual({ text: '旧缓存' });
  });

  it('takePending 保留磁盘条目，恢复后刷新不丢；后续编辑正常覆盖', async () => {
    localStorage.setItem('obh:draft:alice:new-benchmark', JSON.stringify({ savedAt: Date.now(), data: { text: '暂存内容' } }));
    loginAs('alice');
    const text = ref('');
    const draft = useFormDraft('new-benchmark', () => ({ text: text.value }), [text]);
    const data = draft.takePending();
    expect(data).toEqual({ text: '暂存内容' });
    // 恢复但未再编辑：磁盘条目仍在，刷新不丢
    expect(readEntry('obh:draft:alice:new-benchmark')?.data).toEqual({ text: '暂存内容' });
    // 应用恢复值：相同内容不触发无意义重写
    text.value = '暂存内容';
    await nextTick();
    vi.advanceTimersByTime(1000);
    expect(readEntry('obh:draft:alice:new-benchmark')?.data).toEqual({ text: '暂存内容' });
    // 继续编辑后正常更新
    text.value = '暂存内容+新编辑';
    await nextTick();
    vi.advanceTimersByTime(1000);
    expect(readEntry('obh:draft:alice:new-benchmark')?.data).toEqual({ text: '暂存内容+新编辑' });
  });

  it('discardPending 删除条目', async () => {
    localStorage.setItem('obh:draft:alice:new-benchmark', JSON.stringify({ savedAt: Date.now(), data: { text: 'X' } }));
    loginAs('alice');
    const text = ref('');
    const draft = useFormDraft('new-benchmark', () => ({ text: text.value }), [text]);
    draft.discardPending();
    expect(readEntry('obh:draft:alice:new-benchmark')).toBeNull();
  });

  it('clear 后未决写入与 flush 被抑制，再次编辑后恢复暂存', async () => {
    loginAs('alice');
    const text = ref('');
    const draft = useFormDraft('new-benchmark', () => ({ text: text.value }), [text]);
    text.value = '已提交内容';
    await nextTick();
    draft.flush();
    expect(readEntry('obh:draft:alice:new-benchmark')).not.toBeNull();
    draft.clear(); // 提交成功清理
    expect(readEntry('obh:draft:alice:new-benchmark')).toBeNull();
    draft.flush(); // 卸载落盘不得重写
    expect(readEntry('obh:draft:alice:new-benchmark')).toBeNull();
    text.value = '下一份新内容'; // 再次编辑后恢复暂存
    await nextTick();
    vi.advanceTimersByTime(1000);
    expect(readEntry('obh:draft:alice:new-benchmark')?.data).toEqual({ text: '下一份新内容' });
  });

  it('未登录不持久化', async () => {
    const text = ref('');
    const draft = useFormDraft('new-benchmark', () => ({ text: text.value }), [text]);
    expect(draft.active.value).toBe(false);
    text.value = '匿名输入';
    await nextTick();
    vi.advanceTimersByTime(1000);
    expect(localStorage.length).toBe(0);
  });
});
