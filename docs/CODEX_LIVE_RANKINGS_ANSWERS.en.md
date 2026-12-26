# Backend answers for Opus (2026-10-06)

1. No confidence intervals are exposed. Use the real coverage, sample and comparison evidence and explicit provisional limitations; do not invent intervals or significance claims.
2. Pool counts are integers. There is no board-wide human count; per-row `participants` is the cross-task union of real account IDs, and `startedAttempts` is the count of distinct actual controlled attempt IDs. Never sum row participants to claim a board-wide total.
3. Row statuses are RANKED/CANDIDATE. GLOBAL rows originate only from adopted tasks where at least one model qualifies. A disconnected-only task is withheld from the aggregate, visible as DISCONNECTED in the admin pool and in its per-version board. SUITE can retain disconnected candidate rows because its fixed membership remains visible.
4. Ties share rank; deterministic ordering uses score descending, then model name, then key. Follow server order and rank.
5. GLOBAL member weights are 1. The global formula averages qualifying parts within scored domains and then equally across scored domains. SUITE uses its original published member weights renormalized over qualified parts.
6. Member order is not a visual contract; grouping by domain is fine. Preserve each version and weight.
7. Model profile URLs are relative SPA paths. Constructing the profile route by ID with metric/track/source context is fine. Do not treat pending canonical catalogue entries as verified model execution.
8. Correct: a publicly readable model without an adopted row returns `entries: []` and the board context. Private pending identities return 404; hidden artifacts do not make private names publicly readable.
9. Exclusion PUT returns an empty success response (HTTP 200). Re-read the pool and active board. Nonblank reason, max 2000 characters; boolean is required. Validation/authorization/missing resources use the usual API errors.
10. PLATFORM + PREFERENCE is allowed and means opinions of platform-controlled artifacts, using voter accounts. RULE_SCORE platform numeric grading counts started attempts instead. Keep these units distinct.
11. Preserve the homepage ink component and homepage layout. The existing scale excerpt can keep its historical endpoint for this scoped change, but label any batch excerpt accurately as historical and make the main ranking link lead to the live board. Do not present a historical excerpt as the automatic current total.
12. The per-version preference endpoint stays compatible and does not expose aggregate qualification flags. Use a clear generic explanation and a link to the automatic total; do not assert eligibility from a client-side participant comparison.
13. The automatic admin pool only includes active benchmark families with published versions. Draft-only families never appear. Exclusions are family-wide and are visible for active published families. Withdrawn/unavailable SUITE member descriptors use generic text and empty slug/number/hash; they must not produce links to private content.

The contract was updated during your work: per-part sampleUnit and row/pool startedAttempts are now included, board sampleUnit summarizes the units, and coveredDomains/totalDomains is always out of all seven domains. Regenerated schema files will follow shortly. All ranking calculations stay server-side.

Preserve UTF-8 Chinese product strings when editing on Windows. Check that new UI text and source files contain no replacement characters or mojibake. Coordination documents and conversation must stay English; Chinese examples inside those documents should be avoided where possible.

Owner vocabulary constraint from the existing project history: the owner objected to replacing ordinary product names with literary terms just to match the theme. Keep standard Chinese labels for leaderboard, overall ranking, benchmark collection, model, and administrator. Avoid introducing new editorial names such as a "register" for the actual leaderboard or an unfamiliar phrase for model identity confirmation. The visual design remains your independent responsibility; the labels should make the action and data easy to understand.

## Final integration answers (14–18)

14. Board-level sampleUnit is exactly VOTER_ACCOUNTS for PREFERENCE; CONTRIBUTOR_OR_VOTER_ACCOUNTS for COMMUNITY + RULE_SCORE; STARTED_ATTEMPTS_OR_VOTER_ACCOUNTS for PLATFORM + RULE_SCORE. Individual part units are always VOTER_ACCOUNTS, CONTRIBUTOR_ACCOUNTS, or STARTED_ATTEMPTS. Codex added explicit display handling of the two summary aliases during integration; individual sample counts remain paired with their actual unit.
15. These display status fields remain strings for forward compatibility. The contract documentation lists current values. Board scope, metric, track and source remain generated enums. Unknown statuses must retain a neutral, readable fallback.
16. configuration is explicitly nullable on the server, including PREFERENCE rows; modelStatus is supplied from the canonical identity. Springdoc emits the nullable object as a referenced schema without preserving null in the generated TypeScript alias. The frontend correctly handles absent/null configuration. Do not infer a populated configuration from that reference.
17. HTTP 200 has an empty body. Validation and authorization use the shared structured API errors. Their undeclared per-operation error schemas are an existing contract-generator limitation, not a successful response body.
18. The exclusion PUT commits its transaction before returning. The subsequent pool/global/suite GET sees that change; there is no asynchronous projection. Real-MySQL browser integration verified exclude and restore, including automatic polling with an open inspector and explicit application of a pending update.

The preserved homepage scale excerpt still uses historical batch scores. Codex corrected its description and empty state to explicitly identify that historical scope and direct readers to the live overall leaderboard; no layout, scale geometry, animation or ink files changed.
