# OpenBenchHub frontend reconstruction — handoff (Opus, 2026-10-05/06)

Scope: `project/frontend/**` only. No backend Java, migrations, generated contracts (`contracts/*`),
infrastructure, deployment configuration or credentials were changed. Nothing was deployed. Production
(`openbenchhub.com`) was visited read-only for reference only; no accounts, logins, uploads or votes.
The local API (`http://127.0.0.1:18080`) was used with GET/HEAD only.

Plan: `docs/OPUS_FRONTEND_REBUILD_PLAN.md` (sections 1–6 original plan, section 7 = revision 2 after owner
review). This document separates **completed and verified** work from **remaining / not verified** work.

---

## 1. Design rationale

The approved language is kept: rice-paper ground, ink type, vermilion seal accents, Noto Serif SC /
IBM Plex Mono / system sans, the geometric brand mark, the original type scale and density, no global
zoom. The homepage ink-logo artwork is untouched (see §6, protected hashes).

The rebuild turns the existing "bureau of measures" metaphor from decoration into operation:

- **One shell.** A sticky index bar (sections with a brush-ink indicator, command search `Ctrl K` / `/`,
  a 新建 menu, notification bell, account menu); on phones a compact header, slide-in drawer and a bottom
  bar. Workspace (`/me/*`) and administration (`/admin/*`) share `WorkspaceShell` + `SideNav`
  (scrollable rail on narrow screens).
- **One page grammar.** `BPageHeader` (crumbs, eyebrow, title, lede, actions, meta) on every page;
  records are real links; secondary controls are separate focusable controls.
- **States you can read.** Skeleton loading shaped like content (`BLoadingPlate`), error plates with
  reason, request id and retry (`BErrorPlate`, 404 wording per page), quiet empty plates with the next
  action (`BEmptyPlate`, tones `empty` / `error` / `locked`), stamped 403 / 404 pages.
- **Signature motion only on real moments.** Each signature comes from the bureau's physical vocabulary
  (seal, brush, balance, odometer, index cards, sealed envelope) and sits on an actual user event.
  Routine forms and tables stay quiet so these read clearly. All honour `prefers-reduced-motion`.

## 2. Standout components and how to experience them

All are implemented; the evidence column says how each was checked (headless Firefox frames in
`qa/motion/1440/`, the `keys` log, or unit tests). Numbers quoted are measured, not design targets.

| # | Component (files) | Where / how to experience | Evidence |
|---|---|---|---|
| 1 | **Balance beam** `components/motion/VoteBalance.vue`, `lib/balance.ts` | `/versions/{id}/pairs` (logged in). Hover or focus 左侧更好 → the beam leans half-way; click → a weight drops into the chosen pan and the beam settles at full tilt; 平局 levels with a damped wobble; 弃权 lifts away. | `vote_0_idle`, `vote_1_preview_left`, `vote_2_after_click_0120…1100ms.jpg`; measured beam rotation ≈ −3.6° after a left vote. |
| 2 | **Seal press** `lib/seal.ts`, `components/motion/SealStamp.vue` | Vote recorded (pairs), 收藏 on `/b/<slug>`, publish / send-for-review in authoring and 我的基准, admin approve/reject/publish. A vermilion seal descends, presses (paper recoil on the anchor at ~36 %), leaves an feTurbulence rough-edged impression, fades. Max 3 on screen. Skipped under reduced motion (toast + state still report the result). | `bookmark_0200/0520/0900ms.jpg`, `vote_2_after_click_0420ms.jpg` (seal on the chosen pane); seal present at 420 ms; unit tests `seal-reduced-motion.dom.spec.ts`. |
| 3 | **Seal-break reveal** (in `views/PairVoteView.vue`) | End a pairs round (结束本轮) → each model name is covered by a 封 strip that tears apart group by group. | `reveal_0150/0500/0900/1500ms.jpg` (frames after 结束本轮 → confirm); round logic in `pair-rounds.dom.spec.ts`. |
| 4 | **Brush ink indicator** `lib/ink-indicator.ts` (used by `BTabs`, `SiteHeader`, `SideNav`, `BSegmented`) | Switch tabs on `/b/<slug>`, move between main nav sections, or between `/me/*` items. The leading edge travels first, the trailing edge catches up (two GSAP-tweened edges, capped lag). | `tabs_after.jpg`; edge-timing unit tests in `motion-logic.spec.ts`. |
| 5 | **Weight splitter** `components/bureau/BWeightSplitter.vue`, `lib/weights.ts` | `/new/benchmark` rubric: drag the dividers of one 100-point ledger bar; each divider is a `role=slider` (←/→ 1 point, Shift 5). `/suites/{id}/edit` (relative mode): shows each member's share, every weight ≥ 1, optional 换算为百分制. | `weights.jpg`; measured 50/30/20 → 55/25/20 after a drag; DOM + logic tests incl. relative mode. |
| 6 | **Odometer + gauge needle** `BOdometer.vue`, `lib/odometer.ts`, `BMeter.vue` | `/rankings`: digits roll into place (low digits spin longer), meters grow and the needle overshoots then settles; rows expand. | `rankings_0250/0600/1400ms.jpg`, `rankings_expanded.jpg`. |
| 7 | **Index-card riffle + paper tilt** (`lib/motion.ts` `vTilt`, riffle transition) | `/explore`: change domain → cards flip up in sequence; on a fine pointer a card tilts toward the cursor with sheen. | `riffle_0060/0200/0420ms.jpg`, `tilt.jpg`. |
| 8 | **Command palette** `components/shell/CommandPalette.vue`, `lib/palette.ts` | `Ctrl K` anywhere. Live benchmark/model results (debounced, request-gated — the stale-query regression is fixed and mutation-checked), page jumps, ↑/↓/Enter, Escape returns focus. | `palette.jpg`; `command-palette.dom.spec.ts`; keys log. |
| 9 | **Brush-write titles, ink bloom on press, measured reveal** | Every page title is written on once per visit; buttons bloom ink from the pointer. | Visible in the page captures; no frame sequence recorded. |
| 10 | **Brand mark assembly** `components/AuthLayout.vue` | `/login`, `/register`, `/reset-password`: the geometric mark assembles from its two parts. | public captures `login_*`, `register_*`. |
| 11 | **Stamped 403 / 404** `ForbiddenView.vue`, `PlaceholderView.vue` | `/403` or any unknown path: a pressed 禁 / 404 seal with useful exits and an inline search launcher. | `403_*`, `does_not_exist_*`; `qa/auth/user/admin_1440.jpg` (USER role denied at `/admin`). |
| 12 | **Light-table gallery** `components/ImageGallery.vue` | Multimodal submissions: images on a light table, keyboard navigable. | **Not verified in a browser** (no multimodal submission locally, no fixture); build/typecheck only. |

Reduced motion (implemented): indicators jump (transition 0.00001 s measured in the browser), reveals and
cards render without entrance animation, odometers render final values, no seal overlay (unit-tested).

## 3. Route and component coverage

Legend — **Rebuilt**: template/behaviour reconstructed in this assignment (vs. the baseline snapshot in
`qa/baseline-src`). **Public**: captured at 1920×1080, 1440×1080, 1280×960, 834×1112 and 390×844 with the
live local API (see §5 caveat for 834/390). **Auth**: captured through the labelled fixture harness
(`qa/harness.cjs`); viewports listed.

| Route | Rebuilt | States covered | Verified |
|---|---|---|---|
| `/` | Surroundings only (acts, scroll director, CSS); ink artwork untouched | live counts, unavailable notice | Public ×5 |
| `/explore` | Yes | loading skeleton, empty, error, filters, grid/list | Public ×5; keys (segmented ←/→); reduced-motion run |
| `/b/:slug`, `/b/:slug/v/:n` | Yes (same component) | loading, 404, external index, tabs, bookmark, compare tray | Public ×5 (2 example benchmarks); motion (tabs, bookmark seal) |
| `/collections`, `/collections/:id` | Yes | empty (no local data), 404 | Public ×5 |
| `/models`, `/models/:id` | Yes | list, empty, 404 | `/models` Public ×5; `/models/:id` **not captured** (needs API; see §7) |
| `/harnesses` | Yes | list, empty | Public ×5 |
| `/rankings` | Yes | odometer, needle, expandable rows, empty | Public ×5; motion |
| `/suites`, `/suites/:id` | Yes | empty, locked (unpublished), 404 wording via `BErrorPlate` | Public ×5 (`/suites/0000…` = 404) |
| `/submissions/:id` | Yes (frame); `views/submission/*` body renderers unchanged | loading, 404, evaluations | Public ×5 |
| `/versions/:id/compare` | Yes | panes, empty | Public ×5 |
| `/versions/:id/pairs` | Yes | preview, vote, seal, end round, reveal | Auth 1440 (motion) |
| `/agent` | Yes | instruction tabs, copy fields | Public ×5 |
| `/agent/authorize`, `/me/agents` | Yes | consent card, grants list | Auth 1440 |
| `/login`, `/register`, `/reset-password`, `/account/email-confirm` | Yes (`AuthLayout`, `PasswordField`) | validation, caps-lock hint, token flow | Public ×5; `email-confirm.dom.spec.ts` |
| `/me` | Yes (overview) | guest → login redirect | Public ×5 (guest); Auth 1920/1440/1280/834/390 |
| `/me/versions`, `/me/submissions`, `/me/notifications`, `/me/suites` | Yes | lists, empty, send-for-review seal | Auth 1920/1440/1280/834/390 |
| `/me/bookmarks`, `/me/collections`, `/me/jobs`, `/me/review-assignments`, `/me/controlled-runs`, `/me/reports`, `/me/storage`, `/me/email` | Yes | lists, empty | Auth 1440 (bookmarks also USER 1440/390) |
| `/new/benchmark` | Yes (form sections, step rail, weight splitter, domain cards) | validation, draft restore | Auth 1440 |
| `/versions/:id/edit` | Yes | DRAFT workflow strip, sections, load error | Auth 1440 (fixture draft derived from a real version, renamed `QA 夹具 ·`) |
| `/versions/:id/submit` | Yes (file drop, step rail) | upload states, publish seal | Auth 1440; `submit-upload.dom.spec.ts` |
| `/new/suite`, `/suites/:id/edit` | Yes (relative weight ledger; load-error plate added this session) | load error + retry, locked when published | Auth 1920/1440/1280/834/390; `suite-edit-load.dom.spec.ts` |
| `/admin` | Yes (overview, unified to-do) | partial-count failure (one merged toast) | Auth 1920/1440/1280/834/390; USER role → 403 at 1440/390 |
| `/admin/reviews` | **Template unchanged** (inherits rebuilt shell, primitives and CSS) | — | Auth 1920/1440/1280/834/390 |
| `/admin/workers`, `/admin/suite-reviews`, `/admin/audit` | Yes | lists, empty | Auth 1920/1440/1280/834/390 |
| `/admin/submissions`, `/admin/collections`, `/admin/reports`, `/admin/users`, `/admin/review-assignments`, `/admin/models`, `/admin/model-identities`, `/admin/harnesses`, `/admin/suites`, `/admin/controlled-runs`, `/admin/rankings` | Yes | lists, empty, decision dialogs with seal | Auth 1440 (`/admin/users` also USER → 403) |
| `/403`, 404 | Yes (stamped) | — | Public ×5; Auth ×5 |

Component inventory (src relative to `frontend/src`): 42 files added, 87 changed, 1 removed
(`styles/readability.css`, merged), 84 unchanged — full list in `qa/filediff.txt`.

- **Added**: shell (`SiteHeader`, `SiteDrawer`, `BottomBar`, `CommandPalette`, `RouteProgress`,
  `WorkspaceShell`, `SideNav`, `nav.ts`); bureau primitives (`BPageHeader`, `BTabs`, `BSegmented`,
  `BMenu`/`BMenuItem`, `BErrorPlate`, `BCopyField`, `BFacts`, `BMeter`, `BOdometer`, `BCountUp`, `BSwitch`,
  `BFormSection`, `BStepRail`, `BActionBar`, `BFileDrop`, `BWeightSplitter`); motion (`SealStamp`,
  `VoteBalance`); `AuthLayout`, `PasswordField`, `RankingSwitch`, `SystemNotice`; libs (`motion`, `seal`,
  `ink-indicator`, `balance`, `odometer`, `weights`, `pagination`, `palette`, `clipboard`);
  `styles/components.css`.
- **Changed**: `App.vue`, `main.ts`, toasts store, all bureau components that existed before, every view
  except those listed below, home acts and CSS (not the ink files).
- **Unchanged by design**: all `lib/api/*`, `client.ts`, router, stores other than toast, the protected
  ink files, `views/submission/*` body renderers, `AdminReviewsView.vue`, `workbench-next.ts`.

## 4. Fixes made in this final session

- Suite editor: a failed read (e.g. member versions unavailable) used to show a disabled form with the
  misleading 当前基准集不可编辑 note; it now shows a retryable `BErrorPlate` (基准集读取失败, back link).
  Regression test mutation-checked (fails on the old code).
- Toasts: identical visible toasts collapse to the newest (keeps the latest request id); admin overview
  merges failing counters into one toast that names them (before: three context-free
  "Internal Server Error" toasts during an outage).
- `BWeightSplitter` relative mode for suite members (each ≥ 1, shares, 换算为百分制).
- Suite detail 404 uses page-specific wording; remaining views use `describeError` instead of raw
  `e.message`.
- QA harness: fixtures for array endpoints now match the contract; workbench fixture kind `VERSION`;
  5xx responses are logged so outages cannot pass silently.

## 5. Verification actually run (2026-10-05, Windows, headless Firefox via playwright-core)

| Check | Result |
|---|---|
| `npm.cmd run typecheck` (`vue-tsc -p tsconfig.json`) | clean |
| `npx.cmd vitest run` | **20 files / 165 tests passed** (baseline before the rebuild: 65 tests) |
| `npm.cmd run build` | OK; existing warning: `index` chunk 611.64 kB (> 500 kB) |
| Fixture leakage | `dist/` contains 0 occurrences of `QA 夹具` / `qa-fixture` |
| Protected ink files | 9/9 match `PROTECTED_INK_MANIFEST.json` (sha256) |
| Ink stage dimensions and click/tap switch vs. baseline | identical at all 5 viewports; switch works in both (see §6) |
| Palette stale-query regression | test fails on the old code, passes on the fix (mutation-checked) |
| Public routes (22) × 1920 / 1440 / 1280 | horizontal overflow 0, console/page errors 0, live API data |
| Public routes (22) × 834 / 390 | overflow 0, console/page errors 0 — **captured while the API was down** (see §7) |
| Authenticated fixture routes (SUPER_ADMIN, 39 routes at 1440; 13 key routes at 1920/1280/834/390; USER at 1440/390) | overflow 0, no console/page errors; the only logged errors at 1920/1280/834/390 are API 5xx from the public pass-through during the outage |
| Keyboard / touch / reduced motion (`node qa/harness.cjs keys`, log `qa/keys/keys_log.txt`) | **16 passed, 0 failed, 3 skipped** (skips need live API data): skip link → `#main-content`; palette opens from trigger and `Ctrl K`, ↓ moves `aria-activedescendant`, Escape closes and returns focus; menu button Enter/↓/Escape with focus return; segmented ←/→ selection follows focus; 390 touch: tap opens drawer, Escape closes, bottom-bar tap navigates, header/bottom-bar targets ≥ 40 px, workspace rail visible; reduced motion: ink indicator transition 0.00001 s. Skipped: tabs ←/→ on a live page (covered by `interaction-controls.dom.spec.ts`); reduced-motion bookmark seal (covered by `seal-reduced-motion.dom.spec.ts`); reduced-motion visibility of catalogue cards (**not verified** — no cards render without the API). |
| Motion (`node qa/harness.cjs motion 1440x1080`, earlier in the session with the API up) | 0 errors; balance −3.6°, seal at 420 ms, tab ink edges sampled, splitter 50/30/20 → 55/25/20 |

Screenshots (all outside `frontend/`, not bundled):

- `qa/final/public/` — 110 captures, 22 public routes × 5 viewports, with `log_<w>.json`.
- `qa/auth/super_admin/` (91), `qa/auth/user/` (9) — fixture-harness captures; every frame carries the
  "QA 夹具 · 非真实数据" label.
- `qa/motion/1440/` — 24 frame sequences for the signature interactions.
- `qa/keys/keys_log.txt` — keyboard/touch/reduced-motion assertions.
- `qa/baseline/` — pre-rebuild captures; `qa/work/` — intermediate checks.

Fixture policy: the harness intercepts `/api/**` in the browser. All writes are answered locally and
never reach the API; private reads are synthetic and labelled `QA 夹具`; public reads pass through as
GETs. The one derived fixture (draft version) is a GET of a real version rewritten to DRAFT with a
`QA 夹具 ·` title prefix. No model calls, votes, logs or scores were fabricated in the product.

## 6. Protected artwork

`views/home/AIInkMorph.vue`, `aiInkEngine.ts`, `aiInkLogos.ts` and `public/brand/ai/*` are byte-identical
to the manifest; renderer, autoplay, physics and click-to-switch are unchanged; no controls added below it.

Measured, not inferred: the baseline source (`qa/baseline-src`) was served temporarily on port 5177 next
to the current build on 5173 (`qa/ink_measure.cjs`, `qa/ink_click.cjs`; the temporary copy lives in
`qa/baseline-app`, outside the product tree, and the server was stopped afterwards).

| Viewport | `.ai-ink-stage` baseline | current |
|---|---|---|
| 1920×1080 | 569.8 × 460 | 569.8 × 460 |
| 1440×1080 | 576.6 × 460 | 576.6 × 460 |
| 1280×960 | 519.3 × 409.6 | 519.3 × 409.6 |
| 834×1112 | 750.6 × 320 | 750.6 × 320 |
| 390×844 | 350 × 241.8 | 350 × 241.8 |

The section and canvas boxes are identical too. Clicking (1440) or tapping (390) the stage switches
`gpt → claude` with the canvas renderer and autoplay active, in both builds, with 0 page errors. The only
change in the hero is an added search launcher in the copy column (`ActSeal.vue`); the hero grid rules
are untouched.

## 7. Limitations and remaining work (not done or not verified)

- **API outage during final verification.** The local API forward on `127.0.0.1:18080` stopped accepting
  connections around 22:00 and had not returned at the time of writing. Consequences:
  - The 834×1112 and 390×844 public captures show the connection-error states (system notice, error
    plates) rather than live content. Overflow and console checks passed, but **live-data layouts at
    834 and 390 still need to be re-captured**:
    `QA_SCROLL=1 node qa/shot.cjs final/public 834x1112 <routes>` (and `390x844`).
  - `/models/:id` with a real identity was not captured.
  - Three keyboard/reduced-motion steps were skipped in the browser; two are covered by unit/DOM tests,
    reduced-motion card visibility on `/explore` was confirmed by the coordinator with live data on the
    0824 checkpoint but has not been re-verified on the final source. Re-run `node qa/harness.cjs keys`
    when the API is back.
  - The motion sequence was not re-run after the suite-splitter integration (unit/DOM tests cover it).
- Authenticated and write flows are verified only through the labelled fixture harness; no real account
  was used (none was supplied).
- The local database has no published suites, collections or ranking snapshots, so populated states of
  those pages are verified by fixture/unit tests, not by real data.
- The light-table `ImageGallery` was not exercised in a browser (no multimodal submission available).
- `views/submission/*` body renderers and `AdminReviewsView` template were not rebuilt; they inherit the
  new shell, primitives and styles.
- The pre-existing > 500 kB `index` chunk warning remains (no code-splitting changes made).
- The seal overlay is intentionally absent under reduced motion; the toast and page state convey the
  result.
- QA tooling reused the rejected candidate's `node_modules`/browsers as binaries only; none of its
  plans, screenshots or source were consulted.

## 8. Backend requests

None required. The frontend uses the existing API shapes; `contracts/openapi.json` and
`contracts/api-types.d.ts` were not regenerated because no API shape changed.
