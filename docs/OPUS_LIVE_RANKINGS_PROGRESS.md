# Live rankings frontend — progress (Opus)

Newest entries first. Times are local (2026-10-06).

## Status
- [x] Source + production read-only review (`/rankings`, `/suites`, single-benchmark ranking tab, admin route). Production `/rankings` is empty under the latest batch despite 351 votes — confirms the redesign goal.
- [x] Design plan: `docs/OPUS_LIVE_RANKINGS_PLAN.md`
- [x] Adapter + types for the live endpoints — now aliases of the regenerated contract (`LiveRankingService.*`) via typed `request()`
- [x] Refresh composable (single-flight, visibility/focus, backoff, hold, race gate, manual refresh superseding background reads)
- [x] Live register components (coverage strip, standing scale, sample tally, inspector, domain map, status line, method note)
- [x] `/rankings` live by default + clearly separate historical archive view (`?view=history`, `?snapshot=` still honoured)
- [x] Suite panel live board; single-benchmark context line
- [x] Model detail live standing panel (metric / track / source controls written to the URL; historical batches folded below)
- [x] `/admin/rankings` automatic pool + exclusion/restore dialog with required reason; historical publish UI folded
- [x] Copy updates elsewhere (router meta, admin nav, ranking switch, legacy board empty state, two homepage description strings — see handoff)
- [x] DOM tests, typecheck, build
- [x] Switched to the regenerated contract (`contracts/` dated 06:03–06:04); no production mocks remain
- [x] Browser evidence (1440×900, 1024×768, 390×844) with labelled local fixtures — 24 captures
- [x] Handoff document: `docs/OPUS_LIVE_RANKINGS_HANDOFF.md`

## Log
- 06:40 — Adapter moved from `requestRaw` to typed `request()` with generated schema aliases; added `tests/unit/live-rankings-adapter.spec.ts` (wire format: query params, `source` omitted for RULE_SCORE, path encoding, abort signal, PUT body + `X-OBH-Browser`, empty 200). Typecheck clean, 27 files / 206 tests pass, build OK, fixture tour 24/24 with no unmatched API calls and no console errors besides the expected anonymous session 401.
- 06:35 — Inspector domain labels: spacing between name and `covered/total`.
- 06:32 — Admin pool at 1024×768: action column was off-screen (generic 680px table floor + admin sidebar). Domain merged into the benchmark cell, evidence stacked one fact per line, table floor lifted for this table only. All columns visible without horizontal scroll.
- 06:2x — Polish from the first fixture tour: inspector header no longer wraps the close button on mobile (44px target); model page inspector no longer links to itself; model page gained the 成绩出处 track control; manual refresh after an exclusion supersedes an in-flight background read (it could previously be swallowed by single-flight).
- Earlier — Tests: `live-ranking.spec.ts`, `live-resource.spec.ts`, `live-rankings.dom.spec.ts`, `admin-live-rankings.dom.spec.ts`, `model-live-standing.dom.spec.ts`; `rankings-diagnostics.dom.spec.ts` and `preference-board.dom.spec.ts` updated for the live default.
- Earlier — Components, views, admin and copy implemented against the draft contract with a narrow adapter.
- Plan written.
