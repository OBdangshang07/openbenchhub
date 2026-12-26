# 实时作品偏好榜

## 用户行为与计分

每次提交 LEFT / RIGHT / TIE 即保存并参与统计，不依赖整轮完成、揭晓或评完所有作品。未评价不记零分，ABSTAIN 不算平局也不进入得分或参评人数。作品隐藏后，涉及它的整场对比从实时统计排除，原始记录保留。

基准页默认展示作品偏好榜（支持在线文本/网页对比的基准），第一位用户的一票就产生暂定结果。黑洞基准的主评分方式是 HUMAN_RUBRIC，对比是补充偏好证据；不得修改发布定义或将偏好冒充评分表成绩。原来的可比条件成绩、基准集、总榜快照保持原口径。

模型按 canonical model identity 合并，不按上传时的名字或不同运行配置拆行；未确认身份明确标记，归名不等于调用真实性验证。偏好榜评价已上传作品，可以含未知运行条件或人工修改的作品，不代表受控模型能力。

每人对同一模型组合的多份作品投票先平均，再等权计入该组合，避免重复上传叠票。平局贡献双方各 0.5。V2 使用固定每模型 L2 约束的 Bradley–Terry 估计分，log-strength 精度为 1，不再对每个已遇到的对手添加 0.5 虚拟胜负。范围 0–100，非正确率或原始胜率。每个连通组独立拟合；多个组之间不可比较，不给跨组名次。尚未评价的模型没有分数。少于 3 位该模型参评者标记样本不足；即便超过 3 人也仅为暂定偏好，不能据此推断统计显著性。固定参数、公式、实际战绩与计分权重的区别见 [PREFERENCE_RANKING_V2.md](PREFERENCE_RANKING_V2.md)。

## 新只读 API

`GET /api/v1/rankings/versions/{id}/preferences?track=COMMUNITY&source=ALL`

- track: COMMUNITY（用户上传）/ PLATFORM（平台产物），与投票模式无关。
- source: ALL / ANONYMOUS / COMMUNITY。ANONYMOUS 按 comparison_rounds.mode 识别，不用 ranking_eligible 替代；历史无 round 的票保守归入 COMMUNITY。ALL 为默认。
- 返回 `PreferenceBoard`：versionId, track, source, policy=`LIVE_ARTIFACT_PREFERENCE_V2`, supported, participants, comparisons, abstentions, anonymousParticipants, communityParticipants, anonymousComparisons, communityComparisons, comparableComparisons, evaluatedModels, totalModels, groups, entries, explanation。
- participants 是当前筛选下参与有效跨模型 LEFT/RIGHT/TIE 对比的去重账户数；一个账户多次投票仍为一人，跨模式人数有交集不能相加。comparisons 为原始有效对比场数，不是加权后的票数。comparableComparisons 仅指满足旧排行榜条件的票数，不代表已经获得正式名次。
- 每个 `PreferenceRow`：key, modelIdentityId(nullable), model, modelStatus, profileUrl(nullable), score(nullable), rank(nullable), group(nullable), groupRank(nullable), participants, comparisons, anonymousParticipants, communityParticipants, artifacts, status, wins, ties, losses, winRate(nullable), opponents, effectiveComparisons。胜平负为原始场次，和为 comparisons；winRate 为 100×(胜+半平)/场次，无票 null。opponents 是不同 canonical 对手数；effectiveComparisons 是每账户/模型组合平均后计分的权重数，不能当作独立参评者人数。
- status: AWAITING_VOTES / SMALL_SAMPLE / PROVISIONAL。所有已公开、所选来源的模型均列出，未投票行分数和名次 null。
- 只有一个有票连通组时 rank 才有值；多组时 rank=null，使用 group/groupRank 展示组内暂定名次。组号仅用于区分，不是组间强弱顺序。
- `supported=false` 时保留原来的成绩页，不渲染偏好榜。TEXT、STATIC_SITE 等与 comparison-status 支持范围相同；不限于 HUMAN_PAIRWISE。
- 响应不含投票者 ID、对阵、作品 ID、轮次 ID，不提供直接揭晓入口。极少样本的实时公开聚合仍可能被差分推断，不能宣称为严格防推断机制。

## Kimi K3 前端任务

仅改 frontend；Codex 负责后端、生成 contracts 和部署。保留纸张主题、现有布局语言、移动端卡片，不使用 Computer Use，不访问生产写接口。

1. 新增 PreferenceBoard.vue，清楚显示“作品偏好榜 / 暂定”，顶部去重参评人数、有效对比数、已评价模型数；每行模型可点档案、相对分、参评人数、对比场数、样本不足/待评价。多连通组按组展示或明确组内排名，不能跨组混排成全榜 1/2/3。组内得分不可跨组比较。未评价使用破折号。
2. RankingPanel 的 version 范围并行读取新端点与现有严格榜单；supported 时默认偏好榜，可切“按基准规则计分”保留原功能；suite 不变。提供来源筛选 全部对比/匿名对比/社区对比，成绩来源 track 仍独立。请求防竞态、错误重试、切换基准重置、不要旧榜闪现。
3. 用中文简要解释：每票即时保存，中途离开仍有效，无需评完；同人重复投票不增加人数，重复模型组合先平均；分数只比较当前组已上传作品。明确未知运行信息/作者参评可能包含在偏好榜。模式人数不要相加。
4. PairVoteView/BenchmarkDetailView 及相关前端文案若写“不计入模型排行榜”，更新为“计入作品偏好榜，不计入按基准规则的成绩”；票后提醒“已保存，可随时离开”，不提前揭晓。不要改变当前五组匿名轮次行为。
5. 扩展 lib/api/rankings.ts、lib/types.ts，最终必须依赖 Codex 导出的类型，不手改 contracts。契约稍后生成；可以先实现展示组件。
6. 前端有意义的 DOM 测试：1 人有分、0 票无零分、多组无跨组排名、人数显示、默认偏好/切回严格榜、筛选或请求失败重试、suite 保持旧行为。运行 test、typecheck、build。交付记录 `.runtime/live-preference-20260926/kimi-delivery.md`。
