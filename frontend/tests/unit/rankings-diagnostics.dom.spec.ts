// @vitest-environment jsdom
import { afterEach, beforeEach, describe, expect, it, vi } from 'vitest';
import { mount, flushPromises } from '@vue/test-utils';
import { createMemoryHistory, createRouter } from 'vue-router';
import { createPinia } from 'pinia';
import RankingsView from '@/views/RankingsView.vue';
import * as api from '@/lib/api/rankings';

vi.mock('@/lib/api/rankings', () => ({ globalRanking: vi.fn(), globalRankingDiagnostics: vi.fn(), rankingSnapshots: vi.fn() }));
// 历史批次视图不应读取实时总榜；默认视图读取实时总榜（此处返回空看板，详细行为见 live-rankings.dom.spec.ts）。
const liveBoardMock = vi.fn();
vi.mock('@/lib/api/liveRankings', () => ({ liveBoard: (q: unknown) => liveBoardMock(q) }));
const member={ versionId:'fixture-v',slug:'synthetic',number:'1.0.0',title:'隔离合成基准',category:'FRONTEND',method:'HUMAN_RUBRIC_V1' };
const board={ snapshot:{ id:'fixture-batch',title:'合成批次',createdAt:'2026-10-06T00:00:00Z' },board:{ id:'fixture-batch',valid:true,entries:[],members:[member],minimumSamples:3,scope:'GLOBAL',track:'COMMUNITY' } };
const counts={ snapshotId:'fixture-batch',artifacts:8,preferenceVotes:12,preferenceParticipants:2,missingDomains:['BACKEND'],explanation:'实时数据不会改写固定批次。',
  members:[{ member,artifacts:8,completeDeclarations:1,unconfirmedArtifacts:8,comparableArtifacts:0,scoredArtifacts:0,preferenceVotes:12,preferenceParticipants:2,issues:['INCOMPLETE_DECLARATIONS','MISSING_RULE_SCORES'] }] };
let wrapper:ReturnType<typeof mount>;
async function start(url='/rankings?view=history') {
  const router=createRouter({ history:createMemoryHistory(),routes:[{ path:'/rankings',name:'rankings',component:RankingsView },{ path:'/b/:slug/v/:number',component:{template:'<div />'} }] });
  await router.push(url);await router.isReady();
  wrapper=mount(RankingsView,{ global:{ plugins:[createPinia(),router],stubs:{ RankingBoard:{template:'<div data-test="board">固定批次成绩</div>'} } } });
  await flushPromises();return router;
}
beforeEach(()=>{
  vi.clearAllMocks();
  vi.mocked(api.globalRanking).mockResolvedValue(board as never);
  vi.mocked(api.globalRankingDiagnostics).mockResolvedValue(counts as never);
  vi.mocked(api.rankingSnapshots).mockResolvedValue({items:[],totalPages:0} as never);
  liveBoardMock.mockReset();
  liveBoardMock.mockResolvedValue({ scope:'GLOBAL',metric:'PREFERENCE',track:'COMMUNITY',minimumSamples:3,members:[],entries:[] });
});
afterEach(()=>wrapper?.unmount());
describe('历史批次视图',()=>{
  it('默认进入实时总榜，不读取固定批次；?view=history 与 ?snapshot= 进入历史批次并明确标注',async()=>{
    await start('/rankings');
    expect(liveBoardMock).toHaveBeenCalledTimes(1);
    expect(api.globalRanking).not.toHaveBeenCalled();
    expect(wrapper.find('.view-tabs [aria-current="page"]').text()).toBe('实时总榜');
    wrapper.unmount();
    liveBoardMock.mockClear();
    await start('/rankings?snapshot=fixture-batch');
    expect(api.globalRanking).toHaveBeenCalledWith('COMMUNITY','fixture-batch');
    expect(liveBoardMock).not.toHaveBeenCalled();
    expect(wrapper.find('.view-tabs [aria-current="page"]').text()).toBe('历史批次');
    expect(wrapper.text()).toContain('不是实时排名');
  });
});
describe('总榜实时收录说明',()=>{
  it('公开缺项和按账户去重的人数，链接单基准偏好榜，并固定到返回的批次',async()=>{
    await start();
    expect(api.globalRankingDiagnostics).toHaveBeenCalledWith('COMMUNITY','fixture-batch');
    expect(wrapper.text()).toContain('当前公开作品 8 份');
    expect(wrapper.text()).toContain('参评 2 人');
    expect(wrapper.text()).toContain('运行信息未填全');
    expect(wrapper.text()).toContain('缺少按题目规则完成的评分');
    expect(wrapper.find('a[href="/b/synthetic/v/1.0.0?tab=ranking"]').exists()).toBe(true);
    expect(wrapper.find('[data-test="board"]').exists()).toBe(true);
  });
  it('诊断暂时失败仍保留已经取得的固定批次',async()=>{
    vi.mocked(api.globalRankingDiagnostics).mockRejectedValue(new Error('offline'));
    await start();expect(wrapper.find('[data-test="board"]').exists()).toBe(true);
    expect(wrapper.text()).toContain('重试');expect(wrapper.text()).not.toContain('当前公开作品');
  });
});
