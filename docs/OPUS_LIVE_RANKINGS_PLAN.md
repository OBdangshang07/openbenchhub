# Live, partial-coverage leaderboard — frontend design plan (Opus)

Owner: Opus (frontend design + implementation). Backend, generated contract, integration and release: Codex.
Contract source during design: `docs/LIVE_RANKING_FRONTEND_CONTRACT.en.md` (draft). Final integration targets the regenerated `contracts/openapi.json` / `api-types.d.ts`.
The product UI stays Simplified Chinese; this document and all coordination are in English.

## 1. What production shows today (read-only browse, 2026-10-06)

- `/rankings` defaults to the latest *published batch*. The batch has no qualifying rows, so the page is an empty plate under a long "inclusion progress" notice — even though production holds 68 public artifacts and 351 preference votes from 10 accounts.
- The page explains *why it is empty* in dense paragraphs (missing domains, missing declarations), which reads as "the board is broken" rather than "evidence is partial".
- Single-benchmark preference boards (e.g. `/b/pelican-riding-bicycle-svg-animation?tab=ranking`) are rich and lively; the global page is not connected to them.
- `/admin/rankings` is a manual "pick a pool → preview → publish" console.

The redesign turns the global page from "a published certificate that is usually empty" into "a live register of measured evidence", while keeping the certificate (historical batches) intact as a separate archive.

## 2. Design idea: the live register (实时总录) and the archive (历史档案)

The site's metaphor is the Bureau of Measures (度量衡档案局). I keep it and extend it:

- **Live view = a register being written.** Rows are entries in a ledger that the bureau keeps updating. Visual cues: a small "实时" stamp, a status line with time of the last read, a calm ink "breathing" dot while auto-update is active (static under reduced motion).
- **Historical view = an archived folio.** Same data shapes as before (existing `RankingBoard`), but presented inside an archive band: `paper-2` background, double rule, a "历史批次 · 已固定" stamp and an explicit sentence that its scores never recompute. A historical batch can never be mistaken for the live register, and the live register never claims to be a batch.

Switching between them is a two-folio tab bar at the top of `/rankings` (`实时总录` / `历史批次`). URLs:

| URL | View |
| --- | --- |
| `/rankings` | Live (defaults: GLOBAL, COMMUNITY, PREFERENCE, ALL) |
| `/rankings?metric=RULE_SCORE&track=PLATFORM` | Live with filters (shareable) |
| `/rankings?view=history` | Latest published batch (historical) |
| `/rankings?snapshot=<id>` | That exact batch (historical) — all existing links keep working |

## 3. Information hierarchy on `/rankings` (live)

1. **Header** – title, one-sentence lede: "一个模型只要在任一基准达到样本线就会自动上榜；没测的领域显示为未测，不记零分。"
2. **Controls (three different questions, visually separated)**
   - `计分口径` (metric) – primary segmented control: `作品偏好` / `规则计分`, each with a one-line descriptor under the control explaining what it measures (preference: community judgments of uploaded artifacts, self-reported declarations included; rule score: the benchmark's published grading rules, stricter conditions).
   - `成绩出处` (track / provenance) – `社区提交` / `平台受控运行`.
   - `对比来源` (preference source) – `全部` / `匿名对比` / `社区对比`, *only shown for PREFERENCE*, with an inline hint that it filters how comparisons were collected and is not the provenance track. Different label vocabulary ("出处" vs "来源") prevents confusion.
   - State lives in the URL (`replace`, not `push`, so the back button is not polluted).
3. **Live status line** – `实时 · 读取于 14:02:31（约 1 分钟前） · 页面可见时每 60 秒自动更新 [立即刷新] [暂停自动更新]`. If a refresh arrives while the user is inspecting a row or typing in the model filter, it is held: `有新数据待应用（名次可能变化） [应用]`.
4. **Evidence summary (stat row)** – qualified benchmarks `X / available Y`, excluded `Z`, ranked models, candidates, sample threshold with unit ("每个模型在每项基准至少 3 位独立投票者").
5. **Domain coverage map (七域图)** – seven tiles in fixed order. Each tile shows: number of adopted benchmarks in that domain, how many rows have a usable domain score, or a hatched `未测 · 暂无收录基准`. Tiles are toggle buttons (`aria-pressed`) that filter rows to "models with a usable score in this domain"; ranks are never re-numbered by filtering.
6. **The register** – ranked rows, then a separated `候选` section (rows with individual results but no aggregate). A local `筛选模型` text input narrows rows by name.
7. **Method notes** – a structured disclosure, not a wall of text: threshold & sample units, global aggregation (within-domain average → equal-weight available domains, missing = null), suite aggregation (published weights renormalised over qualified members), the preference standing index formula with plain-language gloss, disconnected graphs, version selection & exclusions, "this is not accuracy or verified general intelligence".
8. **Adopted benchmarks** – grouped by domain with links to `/b/{slug}/v/{number}?tab=ranking`; UNAVAILABLE suite members render as plain text (no broken links).

## 4. Distinctive components

### 4.1 Coverage strip (覆盖印条) — on every row
A horizontal strip of seven domain segments (fixed order). Inside each segment, one tick per adopted benchmark in that domain. Tick glyph = part status:

| Status | Glyph |
| --- | --- |
| RANKED | solid ink tick (usable, counted) |
| INSUFFICIENT_SAMPLES | outlined amber tick, filled from the bottom by `samples / minimum` |
| AWAITING_SCORE | dashed amber outline |
| MISSING | faint hairline dot (untested) |
| DISCONNECTED | split tick with a gap (no comparison link) |
| UNCONFIRMED_MODEL | outlined tick with a dot |
| EXCLUDED / UNAVAILABLE | struck-through grey tick |

Empty domains (no adopted benchmark) are hatched. In SUITE scope, segments are members sized by their published weight. The strip is `role="img"` with a complete Chinese text alternative ("前端 2/3 项可用；后端 未测…"), and a legend lives once in the method notes. It answers "which domains/benchmarks back this rank?" at a glance without opening anything.

### 4.2 Two different score instruments
- PREFERENCE → **standing scale**: a 0–100 ruler with quartile ticks and a vermilion caret at the index — it reads as *position*, not as *quantity*, matching the "relative standing, not accuracy" semantics. Label: `位次指数`.
- RULE_SCORE → the existing filled meter, label `规则得分`.
- `null` → hatched empty track and `—`, never a zero-length bar.

### 4.3 Row inspector (逐项核查)
Selecting a row (click / Enter / Space) opens the inspector:
- Desktop ≥ 1180px: sticky side panel beside the register (the list keeps its scroll; keyboard focus moves into the panel; Esc closes and returns focus to the row).
- Narrower: the row expands in place (accordion with grid-rows transition; instant under reduced motion).

Inspector contents: rank and status; score with the instrument; coverage sentence (with the explicit note that denominators describe the current pool and are *not* requirements); deduplicated participants / started attempts / raw comparisons (labelled separately, attempts never called people); seven domain lines (score, or `未测` vs `有基准但未达样本线`); per-benchmark parts grouped by domain with status stamp, standing index and raw within-task BT score (preference) or grading score, sample tally (`■■□ 2 / 3 位投票者`), artifacts and comparisons; links to the benchmark's ranking tab and the model profile; pending identities labelled `上传者声明 · 待归名`.

### 4.4 Since-last-read movement
Within a session, after a background refresh the register marks rows whose rank changed (`↑2`, `↓1`, `新上榜`) labelled `较上次读取`. It compares two live reads only; it is not a historical trend claim. Fades after the next refresh; no animation under reduced motion.

## 5. Refresh and race safety (frontend policy)
- One composable (`useLiveResource`) owns the board: single-flight (never two board requests in parallel), AbortController + request gate for parameter changes (latest wins, stale responses dropped), unmount invalidation.
- Auto-refresh every 60 s only while `document.visibilityState === 'visible'`; on `visibilitychange`→visible or window `focus`, refresh if the last read is older than 15 s. Error backoff 60 → 120 → 240 → max 600 s, reset on success. Paused entirely while the user pauses auto-update.
- Parameter changes are foreground loads (loading plate, old rows cleared so a COMMUNITY board never flashes under PLATFORM labels). Background refreshes keep the visible data and show a quiet "正在更新" state; failures keep the last good data with a non-blocking error line and retry.
- Holding: if the inspector is open or the filter input has focus, a changed result is staged, not applied; it applies on "应用", on closing the inspector, or on blur of the filter.

## 6. Other surfaces
- **Suite panel** (`/suites/:id`): live SUITE board (same register component, compact) with metric/track/source controls; strips sized by published weight; fixed membership incl. excluded/unavailable members shown honestly.
- **Single-benchmark panel**: unchanged boards (smaller samples still visible) plus a short context line explaining that global/suite qualification is separate (≥ minimum per model per benchmark) and linking to the live register. No client-side qualification guesses.
- **Model detail**: new `实时总录位置` panel from `/model-identities/{id}/live-ranking` (metric + track + source controls, rank/score in global context, coverage strip, seven domain lines, per-benchmark parts). The existing configuration/batch profile panel becomes the historical/context panel: shown prominently when the user arrives from a historical or suite/version board (`contextId`), otherwise folded under `历史批次成绩`.
- **Admin `/admin/rankings`**: becomes the *automatic pool* console: state tabs with counts (已收录 / 等待样本 / 未连通 / 不支持 / 已排除), metric/track/source filters, a ledger with selected version, qualified models, participants/attempts, comparisons, artifacts, updated time and the private moderation reason. `排除` / `恢复` open a dialog requiring a reason (non-blank, ≤ 2000, live counter), stating consequences (whole family incl. future versions; votes and historical batches untouched). Viewing never writes. 401/403 render as permission plates. The old manual pool/publish UI is preserved in a folded `历史批次（可选）` section because historical endpoints stay compatible.
- **Copy updates**: ranking switch sub-label, admin nav sub-label, router meta description, homepage feature-card descriptions (text only; the ink-convergence component, its timing/assets/geometry/scale and the homepage layout are untouched). The homepage scale duel still reads the published batch; see questions.

## 7. Accessibility, motion, responsive
- All controls are native buttons / radiogroups with arrow-key support (existing `BSegmented`), rows are buttons with `aria-expanded`/`aria-controls`, the inspector is a labelled region, live status uses `aria-live="polite"` only for meaningful changes (not every tick).
- Reduced motion: no breathing dot, no FLIP/expansion transitions, no count-up.
- Breakpoints follow existing conventions (760px mobile, 1100px tablet); register rows collapse to cards ≤ 760px; tap targets ≥ 44px on mobile; nothing scrolls horizontally at 360px. 4:3 desktop (1024×768) uses the in-place inspector.
- Loading / error / empty states for every request: first-load plate, background-failure line, "no models yet" plate that still shows the coverage map and pool counts.

## 8. Explicit non-goals
- No client-side aggregation, qualification or rank computation; the frontend renders server facts only.
- No mock data in production code. Dev fixtures live in tests (labelled `合成样例 · 仅测试`).
- No Java / Flyway / compose / generated contract changes.
