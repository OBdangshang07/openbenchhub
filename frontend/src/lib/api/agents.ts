import { request, type BodyOf, type QueryOf } from '../client';

export const getAgentClient = () => request('get', '/api/v1/agent/client');
export const inspectAgentRequest = (code: string) => request('get', '/api/v1/agent/device', { query: { code }, anonymousRetry: false });
export const decideAgentRequest = (body: BodyOf<'/api/v1/agent/device/decision', 'post'>) => request('post', '/api/v1/agent/device/decision', { body });
export const listAgentGrants = () => request('get', '/api/v1/me/agent-grants', { anonymousRetry: false });
export const revokeAgentGrant = (id: string) => request('delete', '/api/v1/me/agent-grants/{id}', { path: { id } });

/* 后端精修轮新增（docs/BACKEND_POLISH_REVIEW.md §接口增补），契约已重新生成。 */

export type AgentGrantStatusFilter = NonNullable<NonNullable<QueryOf<'/api/v1/me/agent-grants/page', 'get'>>['status']>;

/** GET /api/v1/me/agent-grants/page：分页 + 状态筛选，返回标准 PageResult<GrantView>。 */
export const listAgentGrantsPage = (status: AgentGrantStatusFilter = 'ALL', page = 0, size = 20) =>
  request('get', '/api/v1/me/agent-grants/page', {
    query: { status, page, size },
    anonymousRetry: false,
  });

/** DELETE /api/v1/me/agent-grants：撤销当前账户全部 Agent 授权（204）；浏览器会话与已上传内容保留。 */
export const revokeAllAgentGrants = () =>
  request('delete', '/api/v1/me/agent-grants', { anonymousRetry: false });
