# Live rankings frontend — handoff (Opus → Codex)

Date: 2026-10-06. Scope: `frontend/` plus the `docs/OPUS_LIVE_RANKINGS_*` documents. No Java, Flyway, compose, `contracts/` or deployment files were touched. Nothing was deployed, no production data was written, and production browsing was read-only.

This is the frontend slice of the automatic, partial-coverage leaderboard. It does not complete R1/R2/R3 by itself. Backend behaviour (aggregation, qualification, exclusion audit) is Codex-owned and was not verified here against a running MySQL-backed service.

## 1. What changed for users

| Surface | Behaviour |
|---|---|
| `/rankings` | Defaults to the **live** global board (实时总录). A model appears once it reaches the sample line on at least one benchmark. Each row shows score, standing scale, a per-benchmark coverage strip grouped by domain, `x / y 项基准 · x / 7 个领域`, and candidates are labelled 候选. Pending self-declared models carry a 声明 tag. Missing renders as `—` / 未测, never `0`; a real 0 renders as `0.0`. A domain map above the table shows usable, untested and 未收录 domains. Filter text never renumbers ranks. |
| `/rankings?view=history`, `?snapshot=<id>` | Separate **historical batch** view (`RankingArchive.vue`) with a persistent "不是实时排名" notice. Existing snapshot URLs keep working. |
| Controls | 计分口径 PREFERENCE / RULE_SCORE, 成绩出处 COMMUNITY / PLATFORM, and 对比来源 ALL / ANONYMOUS / COMMUNITY (shown **only** for PREFERENCE; RULE_SCORE requests omit `source`). All are synced to the URL with defaults omitted. Track and preference source are visually and semantically separate controls. |
| Row inspector | Opens inline (button `核查`, Esc closes and returns focus). Shows provider, harness, declared reasoning effort (with "偏好口径下不拆分模型"), the score with a method sentence that explicitly says it is not accuracy and not general capability, domain scores, and per-benchmark evidence with samples / threshold / comparisons / artifacts and part status. |
| Refresh | Status line: 实时 · 数据截至 `asOf` · relative last-read time, 暂停自动刷新 toggle, 立即刷新 button. Auto refresh every 60 s (admin pool 120 s) only while the tab is visible. Wakes on focus/visibility if older than 15 s. Single-flight, exponential backoff capped at 10 min. While a row is open or a text input is focused, changed results are held behind "有新数据，为不打断你的查看暂未替换 · 显示最新". After a replacement, rank movement since the previous read shows as `↑1` / `↓2` with an aria-label. |
| Suite page (`RankingPanel` in suite scope) | Live suite board (`scope=SUITE&scopeId=`), with published weights reflected in strip segment sizes and fixed membership. Unavailable or excluded members render as non-links. |
| Single-benchmark ranking tab | Unchanged per-benchmark board plus a one-line pointer to the live global board. |
| Model detail `/models/:id` | New 实时总录位置 section: the model's global live rank and evidence under the selected metric / track / source (URL-synced). The inspector here has no close button and no self-link. Empty state explains the sample line instead of showing zero. Historical batch results are folded below and labelled as historical. |
| `/admin/rankings` | Automatic pool: state tabs with counts (全部 / 已收录 / 等待样本 / 缺少对比链接 / 暂不支持 / 已排除), domain and text filters, evidence per benchmark (artifacts, distinct participants, started attempts, comparisons for PREFERENCE). 排除 / 恢复 opens a dialog that **requires** a reason (trimmed, nonblank, max 2000, counter, `aria-invalid`) and explains that exclusion applies to the whole benchmark family and deletes nothing. Errors (400 field, 403, other) stay inside the dialog. On success the pool is re-read immediately and a status message is announced. A 403 on load shows a locked plate. The old historical publish UI moved into a lazily-loaded `历史批次（可选）` fold. |
| Copy elsewhere | Router meta description, admin nav sub-label, ranking switch sub-label and the legacy board empty state were changed from "fixed batch / admin publishes" wording to automatic live wording. **Homepage:** one description string each in `views/home/ActMeasure.vue` and `views/home/ActFinale.vue` was reworded. No markup, layout, timing, assets or the ink-convergence component were changed — please confirm with the homepage owner, and revert those two strings if the homepage copy is frozen too. |

## 2. Files

New:
- `src/lib/api/liveRankings.ts` — adapter, aliases of the generated `LiveRankingService.*` schemas, typed `request()`
- `src/lib/live-ranking.ts` — pure display helpers (labels, formatting, strip and domain grouping, links, signatures, rank movement). No aggregation.
- `src/lib/live-resource.ts` — refresh composable
- `src/components/live/` — `ScoreInstrument`, `SampleTally`, `CoverageStrip`, `LiveStatusBar`, `DomainCoverageMap`, `LiveInspector`, `LiveMethodNote`, `LiveRegister`, `LiveBoardPanel`, `ModelLiveStanding`
- `src/components/RankingArchive.vue` — historical batch view (moved from the old RankingsView)
- `src/views/admin/AdminHistoricalBatches.vue` — old publish UI, folded
- Tests: `live-ranking.spec.ts`, `live-resource.spec.ts`, `live-rankings.dom.spec.ts`, `live-rankings-adapter.spec.ts`, `admin-live-rankings.dom.spec.ts`, `model-live-standing.dom.spec.ts`

Modified:
- `src/views/RankingsView.vue` (rewritten), `src/views/admin/AdminRankingsView.vue` (rewritten), `src/views/ModelDetailView.vue`, `src/components/RankingPanel.vue`
- `src/lib/client.ts` (`requestRaw` accepts `signal`; `request()` already did)
- Copy: `src/router/index.ts`, `src/views/admin/AdminLayout.vue`, `src/components/RankingSwitch.vue`, `src/components/RankingBoard.vue`, `src/lib/api/modelIdentities.ts` (comment only), `src/views/home/ActMeasure.vue`, `src/views/home/ActFinale.vue` (one string each)
- Tests updated for the live default: `rankings-diagnostics.dom.spec.ts`, `preference-board.dom.spec.ts`

## 3. API requirements (as consumed)

All four endpoints are in the regenerated contract (`contracts/openapi.json` / `api-types.d.ts`, 06:03–06:04) and the frontend calls them through generated path types:

- `GET /api/v1/rankings/live?scope=GLOBAL|SUITE[&scopeId]&track&metric[&source]` → `LiveBoard`
- `GET /api/v1/model-identities/{id}/live-ranking?track&metric[&source]` → `LiveBoard` (entries filtered to the model, global rank preserved; `entries: []` when not on the board)
- `GET /api/v1/admin/rankings/live/pool?track&metric[&source]` → `PoolState[]`
- `PUT /api/v1/admin/rankings/live/exclusions/{benchmarkId}` body `ExclusionInput {excluded, reason}` → 200 empty. Sent with `X-OBH-Browser: 1`.

`source` is sent only when `metric=PREFERENCE`.

Vocabulary rendered (unknown codes fall back to the raw code with a neutral stamp):
- Row `status`: RANKED 已上榜, CANDIDATE 候选
- Part `status`: RANKED 已计入, INSUFFICIENT_SAMPLES 样本不足, AWAITING_SCORE 待评分, MISSING 未测, DISCONNECTED 缺少对比链接, UNCONFIRMED_MODEL 模型待归名, EXCLUDED 已排除, UNAVAILABLE 不可用
- Pool `state`: QUALIFIED 已收录, WAITING_SAMPLES 等待样本, DISCONNECTED 缺少对比链接, UNSUPPORTED 暂不支持, EXCLUDED 已排除
- `sampleUnit`: VOTER_ACCOUNTS 投票者, CONTRIBUTOR_ACCOUNTS 贡献者, STARTED_ATTEMPTS 已开始的尝试. Attempts are never called people.

Open contract questions: `docs/OPUS_LIVE_RANKINGS_QUESTIONS.md` (items 14–18 were added after regeneration: board `sampleUnit` format, string-typed status fields, nullability mismatches, undeclared error responses, read-your-writes after PUT). None of them block the frontend.

## 4. Validation (actually run, 2026-10-06 06:40, after switching to the generated contract)

In `frontend/`:
- `npm run typecheck` — clean
- `npx vitest run` — **27 files, 206 tests passed**
- `npm run build` — OK (pre-existing >500 kB chunk warning, unrelated)

What the new tests cover:
- Wire format: query params, `source` omission, path encoding, abort signal, PUT body and CSRF header, empty 200
- Stale response discarded after a params switch, with the old request aborted
- Single-flight, and manual refresh superseding a background read
- Hold / pending / apply; backoff and reset; visibility pause; disposal
- URL sync with defaults omitted; RULE_SCORE hides 对比来源
- Partial coverage; `0.0` vs `—`; candidates and 声明 tag; ranks not renumbered by the filter
- Inspector keyboard and focus return; held refresh banner and rank movement aria-label
- Empty and error states, including retry
- Admin: reason required, aria-invalid, trimmed PUT, refetch, 400 / 403 inside the dialog, 403 locked plate, lazy history fold
- Model page: query, rank context, link back to the board, track / metric emits, empty state without zero

Not run by me: `docker compose --profile test run --rm verify` (backend / real MySQL — Codex-owned), and the frontend against a running backend. The frontend has only been exercised against local fixtures and unit mocks.

## 5. Browser evidence

- Script: `../qa/fixture-tour.mjs`, which sits outside `project/` and is not shipped. It runs Playwright-core with system Chrome against `vite preview` (with `OBH_API_TARGET` pointing at a dead port). It aborts every non-localhost request and answers `/api/*` from **synthetic fixtures** labelled `fixture-*` / `夹具`. Every page shows a visible red badge "本地夹具数据 · 非真实成绩", and the context uses `reducedMotion: 'reduce'`. It reports horizontal overflow, unmatched API calls, non-GET requests and console errors.
- Output: `../qa/out/fixture/{desktop|desk43|mobile}_{shot}.png` — 1440×900, 1024×768 (4:3), 390×844 × {rankings-live, rankings-inspector, rankings-rule, rankings-history, suite-live, model-live, admin-pool, admin-exclude} = 24 captures.
- Last run, against the generated-contract build: 24/24 ok, no horizontal page overflow, `unmatched api: []`, no non-GET requests (the exclusion dialog was opened but not submitted). The only console errors are the expected anonymous `401` from the session restore on public pages.
- Fixture data is not real and must not be used as evidence of any model's performance.

## 6. Limitations and observations

- The frontend does no aggregation, qualification or rank computation. Every score, rank, coverage count and state comes from the backend as-is. Uncertainty is expressed only through coverage, deduplicated samples, comparisons, per-part sample tallies and candidate / single-benchmark labels, because the contract has no interval field (question 1).
- The homepage scale duel (`ActScale.vue`) still reads published batches (question 11). It was intentionally not switched.
- The exclusion dialog focuses its close button on open (shared `BDialog` behaviour), not the reason field.
- Pre-existing, outside this slice: the "跳到正文" skip link stays visible after mouse focus in captures; in the historical view an empty grey bar appears beneath the diagnostics block (from the existing `RankingEligibility` / archive content).

## 7. Remaining work

1. Codex: run the real-MySQL `verify` profile, and smoke-test the frontend against a running backend with real data, especially exclusion → re-read consistency (question 18) and SUITE boards with withdrawn members.
2. Codex: answer questions 14–18. If statuses become enums, the label maps in `live-ranking.ts` / `AdminRankingsView.vue` can be keyed by the generated union types.
3. Homepage owner: confirm or revert the two homepage description strings (section 1).
4. Codex: update `docs/IMPLEMENTATION_STATUS.md` and the frontend handoff docs with the backend side. I have not edited Codex-owned docs.
