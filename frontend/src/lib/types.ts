/**
 * 契约类型的统一出口。类型全部取自生成文件 contracts/api-types.d.ts 与
 * contracts/evaluation-details.ts，禁止手工猜测或复制字段。
 */
import type { components } from '../../../contracts/api-types';

export type { paths, components } from '../../../contracts/api-types';
export type * from '../../../contracts/evaluation-details';

type S = components['schemas'];
export type AdminContentSummary = S['io.openbenchhub.community.AdminContentController.Summary'];
export type AdminVersionItem = S['io.openbenchhub.community.AdminContentController.VersionItem'];
export type AdminSubmissionItem = S['io.openbenchhub.community.AdminContentController.SubmissionItem'];
export type AdminVersionDetail = S['io.openbenchhub.community.AdminContentController.VersionDetail'];
export type AdminSubmissionDetail = S['io.openbenchhub.community.AdminContentController.SubmissionDetail'];
export type RankingBoard = S['io.openbenchhub.ranking.RankingService.Board'];
export type RankingGlobal = S['io.openbenchhub.ranking.RankingService.Global'];
export type RankingDiagnostics = S['io.openbenchhub.ranking.RankingDiagnosticsService.Diagnostics'];
export type RankingSnapshot = S['io.openbenchhub.ranking.RankingService.Snapshot'];
export type RankingPoolMember = S['io.openbenchhub.ranking.RankingService.PoolMember'];
export type RankingPreview = S['io.openbenchhub.ranking.RankingService.Preview'];

/* ---- 实时作品偏好榜（docs/PREFERENCE_RANKING_V2.md，policy=LIVE_ARTIFACT_PREFERENCE_V2） ---- */
export type PreferenceBoard = S['io.openbenchhub.ranking.PreferenceRankingService.PreferenceBoard'];
export type PreferenceRow = S['io.openbenchhub.ranking.PreferenceRankingService.PreferenceRow'];

/* ---- 认证 ---- */
export type Credentials = S['io.openbenchhub.auth.AuthController.Credentials'];
export type Registration = S['io.openbenchhub.auth.AuthController.Registration'];
export type Actor = S['io.openbenchhub.auth.Actor'];
export type Session = S['io.openbenchhub.auth.AuthService.Session'];
export type PasswordChange = S['io.openbenchhub.auth.AccountController.PasswordChange'];
export type UserView = S['io.openbenchhub.auth.AccountController.UserView'];
export type AgentClientInfo = S['io.openbenchhub.auth.AgentClientController.ClientInfo'];
export type AgentDeviceView = S['io.openbenchhub.auth.AgentAccessService.DeviceView'];
export type AgentGrantView = S['io.openbenchhub.auth.AgentAccessService.GrantView'];

/* ---- 基准与目录 ---- */
export type Catalog = S['io.openbenchhub.benchmark.BenchmarkController.Catalog'];
export type Capability = S['io.openbenchhub.benchmark.BenchmarkController.Capability'];
export type BenchmarkCard = S['io.openbenchhub.benchmark.BenchmarkService.Card'];
export type VersionView = S['io.openbenchhub.benchmark.BenchmarkService.VersionView'];
/** 便利别名：版本摘要即 VersionView（列表/详情共用）。 */
export type VersionSummary = VersionView;
export type DiscussionComment = S['io.openbenchhub.community.DiscussionController.Comment'];
export type BenchmarkSpec = S['io.openbenchhub.benchmark.BenchmarkSpec'];
export type Criterion = S['io.openbenchhub.benchmark.BenchmarkSpec.Criterion'];
export type EvaluationRule = S['io.openbenchhub.benchmark.BenchmarkSpec.EvaluationRule'];
export type CreateBenchmarkInput = S['io.openbenchhub.benchmark.BenchmarkService.CreateInput'];
export type VersionInput = S['io.openbenchhub.benchmark.BenchmarkService.VersionInput'];
export type UpdateVersionInput = S['io.openbenchhub.benchmark.BenchmarkService.UpdateInput'];
export type ReviewInput = S['io.openbenchhub.benchmark.BenchmarkService.ReviewInput'];
export type NumericKey = S['io.openbenchhub.benchmark.BenchmarkService.NumericKey'];
export type GraderConfig = S['io.openbenchhub.execution.GraderService.Config'];
export type PublicGraderConfig = S['io.openbenchhub.execution.GraderService.PublicConfig'];

/* ---- 作品与评测 ---- */
export type SubmissionView = S['io.openbenchhub.submission.SubmissionService.View'];
export type RunConfig = S['io.openbenchhub.submission.RunConfig'];
export type CreateSubmissionInput = S['io.openbenchhub.submission.SubmissionService.CreateInput'];
export type EvaluationView = S['io.openbenchhub.review.ReviewService.EvaluationView'];
export type RubricInput = S['io.openbenchhub.review.ReviewService.RubricInput'];
export type PairView = S['io.openbenchhub.review.ReviewService.PairView'];
export type ComparisonStatus = S['io.openbenchhub.review.ReviewService.ComparisonStatus'];
export type BlindArtifact = S['io.openbenchhub.review.ReviewService.BlindArtifact'];
export type VoteInput = S['io.openbenchhub.review.ReviewService.VoteInput'];
export type VoteView = S['io.openbenchhub.review.ReviewService.VoteView'];
export type RoundInput = S['io.openbenchhub.review.ReviewService.RoundInput'];
export type RoundView = S['io.openbenchhub.review.ReviewService.RoundView'];
export type QuickComparisonView = S['io.openbenchhub.review.ReviewService.QuickView'];
export type RevealedPair = S['io.openbenchhub.review.ReviewService.RevealedPair'];
export type RevealedArtifact = S['io.openbenchhub.review.ReviewService.RevealedArtifact'];
/** 对比模式：匿名（默认，排除已知/本人作品）/ 社区（显式选择；计入作品偏好榜，不计入按基准规则的成绩）。 */
export type ComparisonMode = NonNullable<RoundInput['mode']>;
export type Statistics = S['io.openbenchhub.review.ReviewService.Statistics'];
export type ArtifactCount = S['io.openbenchhub.review.ReviewService.ArtifactCount'];

/* ---- 研究证据 ---- */
export type EvidenceInput = S['io.openbenchhub.review.ResearchController.EvidenceInput'];
export type EvidenceView = S['io.openbenchhub.review.ResearchController.EvidenceView'];
export type EvidenceSource = S['io.openbenchhub.review.ResearchController.Source'];
export type EvidenceClaim = S['io.openbenchhub.review.ResearchController.Claim'];
export type CitationInput = S['io.openbenchhub.review.ResearchController.CitationInput'];
export type CitationView = S['io.openbenchhub.review.ResearchController.CitationView'];
export type AssignmentInput = S['io.openbenchhub.review.ResearchController.AssignmentInput'];
export type AssignmentView = S['io.openbenchhub.review.ResearchController.AssignmentView'];

/* ---- 社区 ---- */
export type CollectionInput = S['io.openbenchhub.community.CommunityController.CollectionInput'];
export type CollectionView = S['io.openbenchhub.community.CommunityController.CollectionView'];
export type ReportInput = S['io.openbenchhub.community.CommunityController.ReportInput'];
export type ReportView = S['io.openbenchhub.community.CommunityController.ReportView'];
export type ResolutionInput = S['io.openbenchhub.community.CommunityController.ResolutionInput'];

/* ---- 平台运行 / 测试集 / 目录 ---- */
export type ModelInput = S['io.openbenchhub.controlled.SuiteService.ModelInput'];
export type ModelView = S['io.openbenchhub.controlled.SuiteService.ModelView'];
export type HarnessInput = S['io.openbenchhub.controlled.SuiteService.HarnessInput'];
export type HarnessView = S['io.openbenchhub.controlled.SuiteService.HarnessView'];
export type SuiteInput = S['io.openbenchhub.controlled.SuiteService.SuiteInput'];
export type SuiteView = S['io.openbenchhub.controlled.SuiteService.SuiteView'];
export type Leaderboard = S['io.openbenchhub.controlled.SuiteService.Leaderboard'];
export type LeaderboardRow = S['io.openbenchhub.controlled.SuiteService.LeaderboardRow'];
export type ControlledRunInput = S['io.openbenchhub.controlled.ControlledService.RunInput'];
export type ControlledRunView = S['io.openbenchhub.controlled.ControlledService.RunView'];
export type ControlledItemView = S['io.openbenchhub.controlled.ControlledService.ItemView'];
export type AuxiliaryJudgeInput = S['io.openbenchhub.controlled.AuxiliaryJudge.Input'];
export type AuxiliaryJudgementView = S['io.openbenchhub.controlled.AuxiliaryJudge.View'];

/* ---- 执行与存储 ---- */
export type JobView = S['io.openbenchhub.execution.ExecutionService.JobView'];
export type Attempt = S['io.openbenchhub.execution.ExecutionService.Attempt'];
export type WorkerInput = S['io.openbenchhub.execution.ExecutionService.WorkerInput'];
export type WorkerView = S['io.openbenchhub.execution.ExecutionService.WorkerView'];
export type WorkerCredential = S['io.openbenchhub.execution.ExecutionService.WorkerCredential'];
export type AssetView = S['io.openbenchhub.storage.AssetService.AssetView'];

/* ---- 审计 ---- */
export type AuditEvent = S['io.openbenchhub.common.AuditEvent'];

export type DisableInput = S['io.openbenchhub.auth.AccountController.DisableInput'];
export type Note = S['io.openbenchhub.benchmark.BenchmarkService.Note'];
