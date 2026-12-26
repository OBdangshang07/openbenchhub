# OpenBenchHub frontend reconstruction plan (Opus, 2026-10-05)

Status: plan written before implementation. Completed work and verification are recorded separately in
`docs/OPUS_FRONTEND_REBUILD_HANDOFF.md`; this file is not a completion claim.

## 1. Scope and boundaries I am designing within

- Starting point: the owner's approved working tree (`project/`), not the rejected candidate. I did not open
  the rejected candidate's plans, screenshots or source; its two stale Vite servers were the only contact
  (identified by command line, never visited).
- Brand language kept: rice-paper `--paper` ground and paper grain, ink typography, vermilion `--seal`,
  Noto Serif SC + IBM Plex Mono + system sans, double rules, hairlines, stamps, geometric open-frame mark.
- Typography scale and density kept: the `--text-*` tokens in `tokens.css` (14/16/18/20/24/28 px) are not
  changed, there is no zoom, and no blanket enlargement or reduction. Changes are to structure, components,
  behaviour and motion. Individual components may pick a different step on the existing scale where the
  hierarchy calls for it.
- Protected and untouched: `views/home/AIInkMorph.vue`, `aiInkEngine.ts`, `aiInkLogos.ts`,
  `public/brand/ai/*`. The hero grid in `ActSeal` that gives the ink column its width
  (`minmax(0,1.12fr) minmax(0,1fr)`, same container width and padding) is preserved, so the artwork keeps its
  rendered size, proportions, autoplay and click-to-switch behaviour.
- No backend, contract, migration, infra or credential changes. Every API call that exists today stays
  wired. No fabricated scores, votes or identities. Dev-only fixtures stay out of production bundles.

## 2. Problems observed (evidence: source review + headless renders at 1440 and 390)

Operation and semantics
1. Catalog cards (`BCatCard`) are `<article role="link">` click handlers. Middle-click, open-in-new-tab,
   link previews and copy-link do not work. The same applies to clickable table rows (benchmark
   submissions, suites, collection members) and to tag "links" built from `<span role="link">`.
2. Tabs (`BFolioTabs`) are buttons without `tablist/tab/tabpanel` roles, roving focus or arrow keys.
   Filter chips have no group label or pressed state. Track selectors are bare `<select>`s even where only
   two options exist.
3. Global search is an input inside the header strip; on mobile it lives inside a menu. There is no
   keyboard shortcut and no quick results; it only redirects to `/explore?q=`.
4. Account actions (`退出`, `管理后台`, name, bell) are loose items in the nav strip. Creating content is a
   single "新建基准" button; suites and Agent authoring are buried.
5. `/me/*` (13 pages) share no navigation. Each page links back to `/me`, which is a wall of 13 equal cards
   followed by password forms. Moving between "我的作品" and "通知" costs two navigations.
6. Benchmark detail: actions are scattered (top action row, Agent row inside the tab area, compare bar at the
   bottom). The submissions table has a permanently empty "分数" column. Version switching is a chip row
   labelled with a fake chip. On mobile the large circular seal consumes most of the first screen and the
   tab strip is clipped.
7. Submission detail uses the benchmark title as the page title; the work itself (declared model) is only in
   the aside.
8. Long authoring forms (submit, create, edit, suite) have no orientation, no persistent action area and
   no per-section status. Domain choice is a plain select, permissions are tiny checkboxes, the rubric
   weight total is a coloured number.
9. Homepage archive pins the page and converts vertical scroll into horizontal travel; the acts are hidden
   (`autoAlpha: 0`) until their scroll triggers fire, so content can be invisible.

Consistency
10. Nearly every view repeats crumb + heading + inline-styled lede + loading/error/empty triads with
    copy-pasted markup and inline styles (`style="font-size:30px"` etc.). Headings range from 26 to 42 px
    for equivalent page levels.
11. Loading is a dotted text plate; errors and empties share the same striped plate, so state is hard to
    read at a glance.

Motion
12. Motion is a single `rise` fade on page mount plus card hover. State changes (tab change, vote saved,
    bookmark, copy, filter applied, dialog open, toast) give no motion feedback.

## 3. Design direction: "the working bureau"

The site keeps its archive/bureau metaphor, but the metaphor now serves operation:

- **Index strip as instrument.** The masthead's top band scrolls away; the index strip becomes a sticky
  instrument bar with a sliding vermilion ink indicator under the current section, a command-search
  trigger (`Ctrl K` / `/`), a "新建" menu, the notification bell and an account menu.
- **Every record is a link.** Cards and list rows render real anchors (`RouterLink`). Secondary controls
  inside them (compare checkbox, tag filter) are separate focusable controls, not nested in the anchor.
- **One header grammar.** `BPageHeader` (crumbs, eyebrow, title, lede, actions, meta) gives every page the
  same hierarchy; titles use one scale step per level.
- **States you can read.** Loading is an ink-wash skeleton shaped like the content; errors are a seal-edged
  plate with the reason, request id and retry; empties are a quiet plate with the next useful action.
- **Seal feedback.** Confirmations (vote recorded, bookmark, copy, publish result) use a short "press"
  motion: the stamp lands with a slight overshoot and settles. Used sparingly, only on real state changes.
- **Ink motion vocabulary.** (a) ink underline that slides between tabs/segments/nav items; (b) ink-wash
  skeleton shimmer; (c) ruler progress line for route loading and uploads; (d) paper lift on hover for
  links; (e) measured reveal (fade + 8 px rise, 40 ms stagger, once) for lists entering the viewport;
  (f) height-animated disclosures. Durations 120–320 ms with the existing `--ease-out-emphasis`.
  `prefers-reduced-motion` turns all of it into instant state changes (indicator jumps, no shimmer, no
  count-up).

## 4. Component architecture

New or rebuilt shared components (in `src/components/bureau/`, exported from the barrel):

| Component | Purpose / behaviour |
|---|---|
| `BPageHeader` | Crumbs (`nav aria-label="面包屑"`), eyebrow, title (h1), lede, `actions`, `meta` slots. |
| `BTabs` | Accessible tablist with roving tabindex, ←/→/Home/End, sliding ink indicator, optional counts, horizontal scroll with edge fade on small screens. `BFolioTabs` becomes an alias with the same `v-model`. |
| `BSegmented` | Radio-group segmented control with sliding thumb (track source, view mode, comparison mode). |
| `BMenu` | Disclosure menu (button + `role=menu`), arrow keys, typeahead-free, Escape/outside close, focus return. Items may be links or actions. |
| `BCommandPalette` | Global search dialog: live benchmark and model results from existing list APIs (debounced, request-gated), quick page jumps, ↑/↓/Enter, "在基准库中搜索" fallback. |
| `BCatCard` | Rebuilt as a real link card (`to` prop) with paper lift, punched-hole detail and stamp; `@open` kept for compatibility. |
| `BRecordRow` | Linked list row for ledgers that are really navigation lists (suites, members, bookmarks, versions). |
| `BLoadingPlate` / `BSkeleton` | Ink-wash skeleton in `lines`, `cards`, `rows` shapes; `role=status` label retained. |
| `BEmptyPlate` | Tone `empty` / `error` / `locked`, `actions` slot. |
| `BErrorPlate` | Wraps `describeError`, request id and a retry event; replaces the copy-pasted error triads. |
| `BPager` | Numbered pages when `total` is known (with ellipses), prev/next always; same `update:page` API. |
| `BCopyField` | Read-only value + copy button whose icon morphs to a check; uses the existing clipboard fallback. |
| `BFacts` | Definition-list facts grid (replaces `.aside-block .kv` stacks where used in new layouts). |
| `BMeter` | Animated horizontal meter for scores/coverage/progress with numeric label; never invents values (null renders "—" with an empty track). |
| `BCountUp` | Count-up of real numbers on first reveal; reduced motion renders the final value. |
| `BSwitch` | `role=switch` toggle for booleans (permissions, keyboard voting). |
| `BFormSection` + `BStepRail` | Numbered form sections and a sticky outline with scroll-spy and completion/error marks. |
| `BActionBar` | Sticky bottom action area for forms and review pages. |
| `BFileDrop` | Drag-and-drop zone around the native file input (input stays real and labelled). |
| `BDialog` | Same API; animated entry, stamped header, focus trap kept. |
| `AppToasts` | Slide-in stack with icon, auto-dismiss progress line, pause on hover/focus. |
| `RouteProgress` | Top ruler line during lazy route loads. |
| `SiteHeader`, `SiteDrawer`, `WorkspaceShell`, `SideNav` | App shell pieces (below). |

Motion utilities in `src/lib/motion.ts`: reactive reduced-motion flag, `vReveal` directive
(IntersectionObserver, once, staggered, content visible without JS), `vDisclosure` directive for animated
`<details>`, count-up helper. GSAP remains for the homepage narrative and count-ups; everything else uses CSS
transitions and Vue `<Transition>` / `<TransitionGroup>` (FLIP for list changes).

No new dependencies are planned. `lucide-vue-next` (already a dependency) supplies icons.

## 5. Page coverage (planned reconstruction)

| Area | Routes | Planned reconstruction |
|---|---|---|
| Shell | all | Masthead top band + sticky index strip with ink indicator, command search, 新建 menu, account menu, bell; mobile header + slide-in drawer + bottom bar with indicator; route progress; page transitions. |
| Home | `/` | Ink artwork and hero grid untouched. Hero copy column gains a search launcher and live counts; "度量" principles become a ruler-indexed ledger; archive becomes a domain-filtered, scroll-snap shelf with prev/next (no scroll pinning); balance device restyled with segmented source; entries become an action index. Content visible without scroll triggers. |
| Catalog | `/explore` | Toolbar: in-page search synced to `?q`, domain segmented filter, kind filter, grid/list view toggle (remembered), active filter tokens, result count; link cards; list view; skeletons; numbered pager; compact "first use" guide. |
| Benchmark | `/b/:slug`, `/b/:slug/v/:n` | Header with domain/kind, title, summary, inline seal, version menu, primary actions (提交作品, 交给 Agent 执行, 收藏 toggle, 更多 menu); copy field for fixed URL; facts row; sticky `BTabs` synced to `?tab`; linked submission rows with compare selection and a compare tray; spec tab as reading layout with rule facts and permission pills; vote statistics with stacked meters; facts aside. |
| Submission | `/submissions/:id` | Title is the declared model; benchmark/version as linked subtitle; facts; body; declaration/attachments as facts panels; compare basket tray; evaluations section. |
| Compare | `/versions/:id/compare` | Shared header, column headers with model + status, synced pane layout kept. |
| Anonymous comparison | `/versions/:id/pairs` | Stage header with mode segmented control and five-step progress; paired panes; sticky vote dock with arrow affordances; seal press on recorded vote; staged reveal results. All privacy rules and two-step finish kept. |
| Rankings | `/rankings`, `/suites`, `/suites/:id` | Shared header; segmented source; batch menu; expandable rank rows with score and coverage meters, domain mini-meters and parts; suites as link cards; suite detail header with version tabs. Preference board keeps its data model and tested hooks with meters added. |
| Models | `/models`, `/models/:id`, `/harnesses` | Debounced search + status segmented; model rows as link cards; model profile hero (radar + count-up score + facts), segmented source, results grouped by benchmark. |
| Collections | `/collections`, `/collections/:id` | Link cards; member list as linked rows. |
| Agent | `/agent`, `/agent/authorize`, `/me/agents` | Three-step ruler timeline; instruction kinds as tabs with copy fields and collapsible full text; authorize page as a consent card. |
| Account entry | `/login`, `/register`, `/reset-password`, `/account/email-confirm` | Entry layout with brand panel; password visibility toggle; caps-lock hint; inline validation unchanged. |
| Workspace | `/me` and 13 `/me/*` routes | `WorkspaceShell` with grouped side navigation and unread badge (mobile: scrollable tab rail); `/me` becomes an overview (identity, shortcuts, account settings) instead of a card wall; lists become linked rows with status stamps and next-step hints. |
| Authoring | `/new/benchmark`, `/versions/:id/edit`, `/versions/:id/submit`, `/new/suite`, `/suites/:id/edit` | `BFormSection` + `BStepRail` + sticky `BActionBar`; domain picker cards; output-kind segmented; `BSwitch` permissions; rubric weight meter; file drop zones; existing validation, drafts, idempotency locks and leave guards unchanged. |
| Administration | `/admin` + 16 routes | `AdminLayout` rebuilt on the shared `SideNav`; overview with counters and to-do list; page headers; tables, dialogs and forms inherit the rebuilt primitives. Admin business logic is retained. |
| System | `/403`, 404 | Seal-styled plates with useful exits. |

## 6. Implementation sequence

1. Motion utilities and core primitives (header, tabs, segmented, menu, states, pager, copy field, meter,
   count-up, switch, toasts, dialog). Unit tests for the interaction logic.
2. App shell: header, drawer, command palette, route progress, workspace shell, page transitions.
3. Public discovery: explore, benchmark detail, home surroundings.
4. Rankings, suites, models, collections, harnesses, submission detail, compare, anonymous comparison.
5. Agent, account entry, workspace pages.
6. Authoring flows.
7. Administration shell and pages.
8. Verification: typecheck, build, unit tests, protected hashes, headless renders at 1920x1080, 1440x1080,
   1280x960, tablet 834x1112 and 390x844, keyboard and touch checks, labelled fixture harness for
   authenticated flows (external to `frontend/`).
9. Handoff document.

Checkpoints: after each stage the build must pass; progress is noted in the handoff draft so a quota
interruption can resume at the right stage.

## 7. Revision 2 (2026-10-06): creative direction after owner review

The owner approved the structure and operation of the checkpoint but found the motion ordinary. The ink
morph on the homepage is the quality bar; it stays untouched. My answer is a small set of signature
interactions that each come from the bureau's own physical vocabulary (seals, brushes, balances, rulers,
index cards, sealed envelopes) and each sit on a real user moment, rather than decoration added
everywhere. Routine forms and tables stay quiet so that these moments read clearly.

Signature components (all honour `prefers-reduced-motion`, keyboard and touch):

| Signature | Where it lives | What it communicates |
|---|---|---|
| **Seal press** (`SealStamp` overlay + `stampSeal()`) | vote recorded, work published, draft sent for review, bookmark, admin approve/reject | A committed, recorded act. A vermilion seal descends, presses with a slight paper recoil, leaves a rough ink impression (SVG turbulence edge), then settles into the record. |
| **Brush indicator** (elastic ink stroke) | main nav, tabs, segmented controls, side navigation | Where you are. The stroke's leading edge travels first and the trailing edge catches up, with tapered brush ends, so moving between tabs feels like one brush movement. |
| **Balance beam** (`VoteBalance`) | anonymous / community comparison | The site's name 衡. The beam leans to preview a choice on hover/focus, then a weight drops into the chosen pan when the vote is saved; tie levels with a damped wobble; abstain lifts the beam away. |
| **Seal-break reveal** | end-of-round reveal | Identities were sealed. Each model name is covered by a 封 strip that tears apart group by group. |
| **Odometer readings** (`BOdometer`) + gauge needle (`BMeter`) | scores, vote counts, catalogue counts, model profile | Measurement. Digits roll into place like a mechanical counter; meters grow and the needle overshoots then settles like an instrument. Never shows a placeholder zero for off-screen numbers. |
| **Index-card riffle + paper tilt** | catalogue, suites, collections | Card catalogue drawers. Cards flip up in sequence when results change; on fine pointers a card tilts toward the cursor with a paper sheen. |
| **Ink bloom** | every button press | Touch feedback as ink spreading from the pointer through the paper, irregular edge, very short. |
| **Weight splitter** (`BWeightSplitter`) | rubric criteria in benchmark authoring; suite member weights (relative mode, each ≥ 1, shows shares, optional one-click conversion to a 100 scale) | A genuinely better control: drag the dividers of a single 100-point ledger bar to reallocate weights (sliders for keyboard), instead of typing numbers that must add up. |
| **Brush title** | page titles on entry | Each page title is written on with a left-to-right brush mask once per visit. |
| **Mark assembly** | account entry pages | The geometric brand mark assembles from its two parts. |

Implementation order: motion primitives and their tests; integrate into already-migrated pages; then
finish account entry, workspace, authoring (weight splitter, seal on publish/review), multimodal flows,
administration (seal on decisions), verification and handoff.
