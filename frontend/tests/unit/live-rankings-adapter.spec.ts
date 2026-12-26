// 实时总榜适配层的请求形态（按生成契约的路径与参数）。fetch 在测试中被替换，不访问网络。
import { afterEach, describe, expect, it, vi } from 'vitest';
import { liveBoard, livePool, modelLiveRanking, setLiveExclusion } from '@/lib/api/liveRankings';
import { BROWSER_CSRF_HEADER } from '@/lib/client';

const calls: { url: string; init: RequestInit }[] = [];
function stubFetch(status = 200, body = '') {
  calls.length = 0;
  vi.stubGlobal('fetch', vi.fn(async (url: string, init: RequestInit) => {
    calls.push({ url: String(url), init });
    return new Response(body || null, { status });
  }));
}
// 默认读取最近一次请求
const query = () => Object.fromEntries(new URL(calls.at(-1)!.url, 'http://x').searchParams);
const pathOf = () => new URL(calls.at(-1)!.url, 'http://x').pathname;

afterEach(() => { vi.unstubAllGlobals(); });

describe('实时总榜适配层', () => {
  it('全站 PREFERENCE 发送 source；SUITE 带 scopeId；RULE_SCORE 不发送 source', async () => {
    stubFetch(200, '{"scope":"GLOBAL","entries":[]}');
    const b = await liveBoard({ scope: 'GLOBAL', track: 'COMMUNITY', metric: 'PREFERENCE', source: 'ANONYMOUS' });
    expect(b?.scope).toBe('GLOBAL');
    expect(pathOf()).toBe('/api/v1/rankings/live');
    expect(query()).toEqual({ scope: 'GLOBAL', track: 'COMMUNITY', metric: 'PREFERENCE', source: 'ANONYMOUS' });

    await liveBoard({ scope: 'SUITE', scopeId: 'fx-suite', track: 'PLATFORM', metric: 'RULE_SCORE', source: 'ANONYMOUS' });
    expect(query()).toEqual({ scope: 'SUITE', scopeId: 'fx-suite', track: 'PLATFORM', metric: 'RULE_SCORE' });
  });

  it('模型位置与管理员收录池走各自路径并透传中止信号', async () => {
    stubFetch(200, '[]');
    const ctl = new AbortController();
    await modelLiveRanking('fx id/a', { track: 'COMMUNITY', metric: 'PREFERENCE', source: 'ALL' }, { signal: ctl.signal });
    expect(pathOf()).toBe('/api/v1/model-identities/fx%20id%2Fa/live-ranking');
    expect(calls[0]!.init.signal).toBe(ctl.signal);
    await livePool({ track: 'COMMUNITY', metric: 'RULE_SCORE', source: 'ALL' });
    expect(pathOf()).toBe('/api/v1/admin/rankings/live/pool');
    expect(query()).toEqual({ track: 'COMMUNITY', metric: 'RULE_SCORE' });
  });

  it('排除/恢复：PUT JSON 正文并带浏览器防 CSRF 标记；200 空正文视为成功', async () => {
    stubFetch(200);
    await expect(setLiveExclusion('fx-bench', { excluded: true, reason: '夹具：重复基准' })).resolves.toBeUndefined();
    expect(pathOf()).toBe('/api/v1/admin/rankings/live/exclusions/fx-bench');
    expect(calls[0]!.init.method).toBe('PUT');
    expect(JSON.parse(String(calls[0]!.init.body))).toEqual({ excluded: true, reason: '夹具：重复基准' });
    const headers = calls[0]!.init.headers as Record<string, string>;
    expect(headers['Content-Type']).toBe('application/json');
    expect(headers[BROWSER_CSRF_HEADER]).toBe('1');
  });
});
