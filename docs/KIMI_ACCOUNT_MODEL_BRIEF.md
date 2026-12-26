# Kimi K3 本轮前端任务

用户已授权实施 ACCOUNT_AND_MODEL_PROFILE_PLAN.md。你是实际 Kimi K3 前端负责人，Codex 同时在实现后端。只编辑 frontend/ 和本轮前端交付说明，不改后端、contracts、其他文档，不提交 Git、不启动部署、不添加业务假数据。保留当前宣纸/墨色/朱砂主题、字体、五幕首页与几何框品牌。重点 1280×960 / 1024×768 / 390×844。

第一阶段现在即可完成账户 UI 与模型页布局。契约由 Codex 稍后从服务生成，生成前可依据下述协议写代码，但不要手改生成契约或使用 any 来规避契约。完成后留待第二次调用联调。

## 账户
- POST /api/v1/auth/register {login,password,displayName?}；login 接受大小写 ASCII、归一小写，3–64，首位字母数字，其余可 _ -。显示名 1–40 Unicode 字符（Array.from 计数），去首尾空格，支持中文、可重复；关键展示带 @login。
- Actor 在旧 id/login/role 基础上增加 displayName；全站用户展示、注册、设置、管理员列表同步。登录只 ID+密码，不使用注册长度限制。
- 新密码至少 6 Unicode 字符、最多 72 UTF8 字节，无组合规则；登录/旧密码不套新密码下限。注册确认密码。
- PUT /api/v1/auth/profile {displayName} 返回 Actor；更新 store。账户设置分离显示名与密码操作。

## 模型 API（Codex 将按此实现）
- GET /api/v1/model-identities?q=&status=&page=0&size=20 → PageResult<ModelIdentityView>。默认隐藏 MERGED；status=PENDING/CONFIRMED 可选。
- ModelIdentityView: id,displayName,manufacturer,revision,variant,description,sourceUrl(nullable),status(PENDING/CONFIRMED/MERGED),canonicalId(nullable),detailUrl。
- GET /api/v1/model-identities/resolve?name=&provider=&modelIdentityId= → {status: RESOLVED/UNKNOWN/AMBIGUOUS/CONFLICT, normalizedKey, model(nullable), candidates:ModelIdentityView[]}；只读，无写入。
- GET /api/v1/model-identities/{id} → ModelIdentityView。合并旧 id 返回 MERGED + canonicalId，前端 replace 跳转并保留 query。
- 作品 CreateInput 顶层新增 modelIdentityId?；run.model/provider 保留原始声明。作品 View 新增 modelIdentity(nullable)；旧接口其余保持。
- /api/v1/models 仍是受控执行目录，新增 modelIdentityId?；受控管理不删除。

## 排名/模型详情
- RankingService.Identity 在旧 key/provider/model/harness/harnessVersion/attempts/networkUsed 上增加 modelIdentityId(nullable),modelStatus,profileUrl(nullable)。三层 RankingBoard、目录、作品名都可点击；链接 /models/{id}?track=COMMUNITY|PLATFORM&configuration={identity.key}&scope=GLOBAL|SUITE|VERSION&contextId={board.id}，GLOBAL contextId 是 snapshot ID；不要传 unpublished。
- GET /api/v1/model-identities/{id}/profile?track=COMMUNITY&configuration=&scope=GLOBAL&contextId= → {model,aliases:[{id,alias,scope,status}],configurations:Identity[],selectedConfiguration(nullable),board:Board,snapshot(nullable)}。board.entries 只包含当前模型选定配置的原榜行，名次不重排；多配置未选时 entries=[]，让用户选。GLOBAL 默认最新固定批次，SUITE/VERSION contextId 必须。选项应显示完整来源/Agent/版本/次数/联网；不可默选各题最佳配置。
- GET /api/v1/model-identities/{id}/results?track=COMMUNITY&configuration=&category=&versionId=&suiteId=&page=0&size=20 → PageResult<ModelVersionResult>，每项 {member:Member,entries:Row[]}，每行只有本题 part，保留全榜名次；都是公开结果。
- GET /api/v1/model-identities/{id}/artifacts?track=COMMUNITY&configuration=&versionId=&page=0&size=20 → PageResult<ModelArtifact>，{id,versionId,modelIdentityId,declaredModel,provider,harness,harnessVersion,createdAt}；链接原作品页。
- 六维：FRONTEND/BACKEND/MATH/ALGORITHM/RESEARCH/WRITING。左雷达右综合分/覆盖/有效样本，下面分项表。GLOBAL 六维等权；SUITE 为基准集分；VERSION 为单题分。空值不是 0，缺轴不画完整闭合填充；不能伪造测评成绩。UNCONFIRMED_MODEL、INSUFFICIENT_SAMPLES、MISSING 等状态要有自然中文。
- 结果/图表均只用 API；新模型无数据页必须完整；pending 明示待管理员归名确认、社区身份未核验。固定批次与实时全结果分区。
- 搜索选择模型组件：按关键词调用目录；保留原声明；未找到可自由声明待确认，不阻止作品提交。消除过期异步响应，分页/错误/空态/a11y/长名称处理。

## 管理身份 API
- GET /api/v1/admin/model-identities/backfill → {remainingSubmissions,remainingCatalog,items:[{submissionId,declaredModel,provider,resolution}]}。
- POST 同路径 {limit:1..100,note} → 同预览（可逐批执行）。不要自动执行，显示预览与按钮。
- POST /api/v1/admin/model-identities {displayName,manufacturer,revision,variant,description,sourceUrl?,note} → ModelIdentityView（管理员创建 CONFIRMED）。
- PUT /api/v1/admin/model-identities/{id} 同上 + status:PENDING|CONFIRMED → ModelIdentityView；note 必填。
- GET /api/v1/admin/model-identities/{id}/aliases → Alias[]
- POST /api/v1/admin/model-identities/{id}/aliases {alias,scope:'',note} → Alias；scope 是可选 provider 命名空间，空代表全球；允许歧义，不应假装已唯一。
- DELETE /api/v1/admin/model-identities/{id}/aliases/{aliasId}?note= → 204（撤销）。
- GET /api/v1/admin/model-identities/{id}/merge-preview?targetId= → {sourceId,targetId,submissions,catalogEntries,snapshots,revision}。
- POST /api/v1/admin/model-identities/{id}/merge {targetId,revision,note} → ModelIdentityView；先预览再操作。
- POST /api/v1/admin/model-identities/{id}/undo-merge {note} → ModelIdentityView（服务端拒绝后续合并链的不安全撤销）。
- PUT /api/v1/admin/submissions/{id}/model-identity {modelIdentityId,note} → ModelIdentityView（更正与审计）。
- PUT /api/v1/admin/models/{id}/identity {modelIdentityId,note} → ModelIdentityView（受控条目关联）。

请先浏览现有组件、路由、状态层并自行完成前端代码；不要等待 Codex 写完全部后端才开始。不伪造已通过构建。记录所改页面、尚需联调问题到 docs/KIMI_ACCOUNT_MODEL_DELIVERY.md。最终 API 文档以生成契约为准，若形状不符请记录后在第二轮接入。
