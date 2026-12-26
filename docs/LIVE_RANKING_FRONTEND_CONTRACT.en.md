# Automatic leaderboard contract (implemented, 2026-10-06)

Codex owns this data contract and backend policy. Opus owns visual design and frontend behavior. OpenAPI and TypeScript schemas have been regenerated from the running build and delivered for integration. All below endpoints use existing cookie/Bearer auth handling; public reads never expose voter identities, anonymous pair identities, private moderation notes, draft assets, or hidden grading keys.

## Public automatic board

GET `/api/v1/rankings/live?scope=GLOBAL&track=COMMUNITY&metric=PREFERENCE&source=ALL`

Scope GLOBAL or SUITE (SUITE requires `scopeId`). Track COMMUNITY or PLATFORM. Metric PREFERENCE or RULE_SCORE. Preference source ALL, ANONYMOUS, COMMUNITY. Defaults as above. Do not mix metric score scales. Published historical results stay available at existing `/rankings/global?track=...&snapshotId=...` endpoints and their scores are never recomputed.

Response schema `LiveRankingService.LiveBoard`:

- `scope`, `scopeId` (nullable), `track`, `metric`, `source`, `policy`, `asOf`, `minimumSamples`, `sampleUnit`, `explanation`.
- `availableBenchmarks`, `qualifiedBenchmarks`, `excludedBenchmarks`.
- `members`: adopted, qualified fixed versions, each `{ versionId, slug, number, title, category, weight, manifestHash, method }`. Use links to `/b/{slug}/v/{number}?tab=ranking`.
- `entries`: `LiveRow[]` with `key`, nullable `modelIdentityId`, `model`, `modelStatus`, nullable `profileUrl`, nullable `configuration` (RankingService.Identity for RULE_SCORE), nullable `rank`, nullable `score`, `status` (RANKED or CANDIDATE), `coveredBenchmarks`, `totalBenchmarks`, `coveredDomains`, `totalDomains`, `participants`, `startedAttempts`, `comparisons`, `parts`, `domains`.
- `parts`: `{ versionId, score(nullable), rawScore(nullable), samples, sampleUnit, comparisons, artifacts, status }`. Status RANKED / INSUFFICIENT_SAMPLES / AWAITING_SCORE / MISSING / DISCONNECTED / UNCONFIRMED_MODEL / EXCLUDED / UNAVAILABLE. Preference part score is the normalized standing index; rawScore is the old within-task BT score. RULE_SCORE retains the grading score.
- `domains`: `{ category, score(nullable), covered, total }`. Include all seven categories, including null for untested fields. Null must not render as an actual zero score.

Ranked rows have one or more qualified parts. A candidate may have scored individual results below threshold but no aggregate score/rank. Benchmark coverage denominators reference the current adopted qualified pool (or the fixed published suite membership). Domain coverage is always out of all seven domains, so a model tested only in frontend displays 1/7 domains, never an apparent 1/1 full coverage. These denominators are not requirements to rank. Score only qualified evidence. Do not add participants across tasks: row participants are deduplicated as declared by the schema. Qualification is per model and benchmark, not based on total benchmark popularity.

As of 1.2.1, GLOBAL uses policy `AUTOMATIC_EVIDENCE_ADJUSTED_V2`. `observedScore` retains the average within scored domains, then the equal average of scored domains. `score` is the server ranking value: `max(0,min(100,observedScore-15/sqrt(B)-15/sqrt(N)))`. B counts distinct qualifying benchmark families; N counts typed independent evidence IDs deduplicated across qualifying parts only. Insufficient parts never increase N. This is a transparent conservative ranking policy, not a confidence interval or inferred untested capability. Null candidates stay null; genuine zeros stay zero. The frontend must never recalculate the adjustment or rank.

New `LiveRow` fields: nullable `observedScore`, and `scoreAdjustment` `{applied,benchmarkFamilies,participants,startedAttempts,independentSamples,sampleUnit,benchmarkDeduction(nullable),sampleDeduction(nullable)}`. `scoreAdjustment.participants` counts only qualifying evidence accounts, unlike the existing row `participants` covering all adopted parts. `sampleUnit` is VOTER_ACCOUNTS / INDEPENDENT_ACCOUNTS / STARTED_ATTEMPTS / ACCOUNTS_AND_STARTED_ATTEMPTS. Preserve human and attempt counts separately; never label attempts or mixed evidence as people. The independent evidence union includes typed accounts plus attempts when both kinds occur in PLATFORM RULE_SCORE.

SUITE retains `AUTOMATIC_PARTIAL_COVERAGE_V1` and the published weights renormalized over qualified members, `score=observedScore`, `scoreAdjustment.applied=false`, null deductions. Single-benchmark scores, raw domain scores and immutable historical snapshots remain unchanged. GLOBAL rows show "总榜分" with "已测表现" beneath, qualifying evidence counts alongside coverage, and adjustment details in the inspector / model standing. The board signature includes policy, observedScore and adjustment even if clamped scores remain zero.

Sample counts are independent voter accounts, contributors, or controlled attempts; raw comparisons are shown separately. Default threshold 3; suite minimumRuns remains effective. Pending self-reported model names may rank on PREFERENCE and remain visibly pending. PREFERENCE does not require complete run telemetry or the old ranking_eligible flag.

`participants` always means distinct human account IDs, deduplicated across adopted tasks; `startedAttempts` counts distinct actual controlled attempt IDs, never fabricated people. Part `sampleUnit` is VOTER_ACCOUNTS / CONTRIBUTOR_ACCOUNTS / STARTED_ATTEMPTS. Board sampleUnit summarizes the units in use. Do not label controlled attempts as voters or people. Global candidate rows originate only from adopted qualified tasks; waiting-only tasks remain in the administration pool and single-benchmark views. Published suite membership remains fixed, including excluded or withdrawn members: missing parts show EXCLUDED/UNAVAILABLE; unavailable member descriptors have empty slug/number/hash, generic title, category/method UNAVAILABLE. Do not generate broken links for those members.

Within-benchmark preference standing is `100 * (modelsBelow + 0.5 * (tiedModels - 1)) / (evaluatedModels - 1)` with score ties at tolerance 1e-6. The population includes all evaluated models in the connected graph, even those whose individual sample counts are not yet sufficient. There is no overall preference part score if the graph is disconnected. Explain the index as relative standing, never accuracy, win rate, or a calibrated measure of general model capability.

## Model context

GET `/api/v1/model-identities/{id}/live-ranking?track=COMMUNITY&metric=PREFERENCE&source=ALL`

Returns the same LiveBoard with entries filtered to the current canonical model, preserving the global rank and score context. Link model IDs normally; historical configuration links continue functioning. RULE_SCORE rows can have several declared configurations (including optional reasoningEffort), whereas preference rows use canonical model identity.

## Administrator automatic pool

GET `/api/v1/admin/rankings/live/pool?track=COMMUNITY&metric=PREFERENCE&source=ALL`

Admin only. Returns `PoolState[]` containing benchmarkId, versionId(nullable), slug, title, category, number(nullable), state (QUALIFIED / WAITING_SAMPLES / EXCLUDED / UNSUPPORTED / DISCONNECTED), qualifiedModels, artifacts, participants, startedAttempts, comparisons, excluded, moderationReason(nullable), updatedAt(nullable). This shows automatically selected versions and waiting benchmarks rather than requiring manual admission.

PUT `/api/v1/admin/rankings/live/exclusions/{benchmarkId}` with `{ excluded: boolean, reason: string }` (nonblank, maximum 2000).

Admin only. Exclusion/restoration updates the current projection and writes an audit record. Exclusions span the benchmark family and immediately affect automatic global/suite aggregates. They do not delete the benchmark, erase votes, or rewrite fixed historical batches. Noncompliance of the artifact itself still uses existing content moderation. Private reason stays admin-only. Do not execute a write just by viewing a page.

Historical pool and publish endpoints stay compatible for explicitly historical batches; publishing is not a prerequisite for the live board. Existing source filters, version preference endpoint, account roles and authoring contracts remain compatible.
