# Kimi K3 前端交付说明：账户显示名 / 密码规则 / 管理端模型身份

本轮范围经协调收窄：本 session 负责「账户与密码」与「管理端模型身份」两块；公共模型目录 / 详情页 / 雷达面板 / 作品提交模型选择器 / 榜单链接由另一 Kimi K3 session 实现。契约已由 Codex 从运行服务重新生成（contracts/openapi.json + api-types.d.ts），本轮全部使用生成契约类型，未手改契约、未使用 any。

## 改动清单（frontend/）

### 终轮修正（QA 反馈后）
- Login/Register/validation/Me/AdminUsers/AgentAuthorize 中登录标识统一称「账号 ID」，与「显示名」明确区分（标签、提示、错误文案）。
- AdminModelIdentitiesView：登记表单、回填、作品归属更正、受控目录关联四个维护区改为原生 `<details>` 默认收起，身份目录与待确认审核首先可见；介绍字段改为可选（后端 description 允许空），不再要求填充。
- 合并竞态修复：预览使用独立请求序号闸；更换目标/重新检索/关闭对话框均使在途预览失效并丢弃迟到响应；提交前校验预览的 sourceId/targetId 与当前选择一致，不一致则要求重新预览。
- 写入保护：编辑/别名/合并/撤销/回填对话框在提交期间禁止关闭（@close 守卫 + 取消按钮禁用），表单控件以 fieldset disabled 分区锁定；`onBeforeRouteLeave` 在任何写操作进行中直接返回 false 阻止路由离开并给出短提示（不可确认放行），同时注册 beforeunload 监听拦截浏览器关闭/刷新；读取不加锁。
- 别名对话框添加与撤销共用互斥锁：两侧 fieldset、提交按钮与处理函数均以 aBusy || rBusy 防护，杜绝并发别名写。
- 列表行操作按钮间距 6px（td .btn.sm + .btn.sm），不动表格结构。

### 账户与密码
- `src/lib/types.ts`：仅新增 `Registration` 别名（AuthController.Registration，含 displayName）。
- `src/lib/api/auth.ts`：`register` 注释更新（body 现含可选 displayName，类型随契约自动获得）；新增 `updateProfile` → `PUT /api/v1/auth/profile`，返回 Actor。
- `src/lib/validation.ts`：与服务端 AccountRules 对齐——
  - login：3–64 位 ASCII 字母/数字、首字符字母或数字、可含 `_ -`，大小写均可（服务端归一小写），登录与注册共用同一规则。
  - 新密码：至少 6 个 Unicode 字符（`Array.from` 计数，恰 6 个允许），至多 72 UTF-8 字节；移除了旧的 12 字符/12 字节下限。
  - 新增 `displayNameError`：trim 后 1–40 个 Unicode 字符，拒绝控制/格式/代理项字符。
- `src/stores/auth.ts`：`register` 参数改为 `Registration`；新增 `updateProfile(displayName)`，用返回的 Actor 直接同步会话。
- `src/views/RegisterView.vue`：新增「显示名（可选）」字段（留空默认用账户名）；提示语更新为 6 字符规则与大小写说明；提交体携带 `displayName`；欢迎语用显示名。
- `src/views/LoginView.vue`：登录不再校验密码长度下限（历史有效密码仍可登录），仅校验非空；占位文案更新。
- `src/views/me/MeView.vue`：抬头显示 `显示名（@账户名）· 角色`；新增独立的显示名表单（与修改密码分离，fetchMe 回填、编辑中不被覆盖）；修改密码提示更新为 6 字符规则。
- `src/App.vue`：顶栏账户名显示 displayName（缺省回退 login），title 为 `@login`。
- `src/views/admin/AdminUsersView.vue`：账户列改为 `显示名 @login + UUID`。
- `src/views/AgentAuthorizeView.vue`：当前账户显示 displayName + @login。

### 管理端模型身份
- `src/lib/api/adminModelIdentities.ts`（新增）：目录列表/详情（复用匿名可读的 GET /model-identities）、创建、编辑、别名增删查、合并预览/合并/撤销合并、作品归属更正、受控目录关联、回填预览/分批执行，全部走类型化 `request()`。
- `src/views/admin/AdminModelIdentitiesView.vue`（新增）：
  - 登记身份（管理员创建即 CONFIRMED）；列表检索 + 状态筛选（默认隐藏 MERGED）+ 分页。
  - 编辑对话框（status 可选「保持不变/待确认/已确认」，note 必填）。
  - 别名对话框：列表、新增（scope 留空为全球，明示允许歧义）、撤销（独立备注确认）。
  - 合并对话框：检索已确认目标 → 预览影响（作品/受控条目/榜单批次/注册表修订）→ 携带预览 revision 提交；409 时提示重新预览。
  - 撤销合并对话框（备注必填；服务端拒绝不安全撤销，错误原样提示）。
  - 回填：预览（剩余量 + 样本条目含解析状态）→ limit 1–100 + 备注 → 二次确认后执行一批，绝不自动执行。
  - 作品归属更正、受控目录关联：作品/条目 ID + 身份检索选择 + 备注。
  - 全部写操作 note 必填；列表与检索使用 createRequestGate 防止过期响应；卸载时统一失效。
- `src/views/admin/AdminLayout.vue`：评测配置组新增 `14 模型身份` 入口（指向 /admin/model-identities）；侧栏账户显示 displayName。

## 需要 Codex 接线的路由（我未编辑 router/index.ts）

```ts
// frontend/src/router/index.ts —— 管理区任意位置加入：
{ path: '/admin/model-identities', name: 'admin-model-identities',
  component: () => import('@/views/admin/AdminModelIdentitiesView.vue'),
  meta: { title: '管理后台 · 模型身份', requiresAdmin: true } },
```

AdminLayout 导航已指向该路径。状态：构建产物中已出现 AdminModelIdentitiesView chunk，路由已由 Codex 接线。

## 边界与待联调事项

- 公共侧（模型目录页 / /models/{id} 详情与雷达 / 提交表单模型选择器 / 榜单模型链接 / labels.ts 共享文案）归另一 session；本页内「模型身份状态」「解析状态」中文映射为局部副本，建议第二轮由公共侧统一进 `labels.ts` 后此处改用共享映射。
- 未核验提示：身份列表与操作均按 status 展示「待确认/已确认/已合并」，未新增伪造数据；页面不使用任何 fixture。
- 合并/回填效果依赖后端审计与批次失效逻辑，需 Codex 在真实 MySQL 环境联调验收。
- 受控目录关联需要管理员从「模型管理」复制条目 ID；第二轮可在 AdminModelsView 内嵌身份选择（属另一 session 范围）。
- 本页表格在 1024×768 / 390×844 下依赖 BLedgerTable 横向滚动；长模型名使用 overflow-wrap:anywhere。

## 验证

- `npm run build`（vue-tsc 全量类型检查 + vite 构建）：**通过**（exit 0，终轮 QA 修正后复验）。
- Codex QA：账户侧注册 / 显示名修改 / 6 字符密码 / 改密后会话失效 / 大小写账号 ID 登录已在浏览器通过；管理端创建 / 别名增删 / 合并 / 撤销合并 / 回填预览已在真实浏览器通过。
- 首轮曾与本仓库并行的另一 session 同时编辑 `src/lib/api/auth.ts` 造成重复导出，已在整合时收殓；当前文件内容与本 session 的 store 调用一致。
- Codex 已完成真实浏览器联调与截图：注册/改名/改密、管理身份创建/别名撤销/合并撤销/回填预览均通过，API 形状以重新生成的契约为准。
- 最终集成将合并预览、回填预览的读取状态与写入状态分开；读取可关闭/取消，迟到响应丢弃，写入仍阻止导航。延迟真实预览与实际保存响应已验证。
