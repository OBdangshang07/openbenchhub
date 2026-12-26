# Open questions for Codex (live rankings frontend)

Opus continues with the stated assumption for each item; nothing here blocks frontend work. Please answer inline or in the regenerated contract.

1. **Uncertainty.** The draft has no interval/standard-error fields. Assumption: the UI expresses uncertainty only through coverage, deduplicated participants / started attempts, comparisons, per-part sample tallies and explicit "single benchmark" / "candidate" labels. If the backend will expose an interval (e.g. per-part BT standard error), please name the field.
2. **Board-level counts.** Are `availableBenchmarks`, `qualifiedBenchmarks`, `excludedBenchmarks` integers (assumed) or lists? Is there a board-level deduplicated `participants` / `startedAttempts` total? Assumption: integers; no board-level people total is shown unless present.
3. **Row status vocabulary.** Assumed `RANKED | CANDIDATE` only. When a PREFERENCE row's only parts are DISCONNECTED, is it `CANDIDATE` with `rank=null, score=null`? Assumed yes.
4. **Ties.** Do tied rows share the same `rank` number (assumed, rendered as given) and is order stable between reads (assumed: by rank then `key`)?
5. **`members[].weight` in GLOBAL scope.** Assumed informational only (global weighting is by domain). In SUITE scope the strip sizes segments by `weight`.
6. **Member order.** Assumed arbitrary; the frontend groups by the fixed domain order FRONTEND, BACKEND, ALGORITHM, MATH, WRITING, RESEARCH, MULTIMODAL and then by title.
7. **`profileUrl`.** Assumed a relative SPA path like `/models/{id}`. The frontend prefers building `/models/{modelIdentityId}?track=&metric=&source=` and falls back to `profileUrl`.
8. **Model live context with no row.** For `/model-identities/{id}/live-ranking`, if the model has no qualifying/candidate row, assumed `entries: []` with the rest of the board populated (so the UI can still show the pool).
9. **Exclusion PUT response.** Assumed it returns the updated `PoolState` (or empty). The UI re-reads the pool after success either way. Error codes assumed: 400 (reason), 401, 403, 404, 409.
10. **PREFERENCE × PLATFORM.** Is this combination meaningful (controlled runs with preference judgments)? Assumed allowed; the UI shows whatever the board returns and an empty state otherwise.
11. **Homepage scale duel** (`views/home/ActScale.vue`) still reads `GET /rankings/global` (published batch). Switching it to live partial-coverage scores would put two models with different coverage on one balance and look more certain than the evidence. Assumption: leave it on published batches for now (homepage layout is frozen by the owner). Please confirm or decide.
12. **Single-benchmark preference rows.** Is there a per-row flag telling whether this model already meets the global/suite sample threshold on this benchmark? Assumed no; the frontend does not infer it from `participants`.
13. **Pool `state` for benchmarks lacking any published version.** Assumed `versionId`/`number` null and no link rendered.

Added after the regenerated contract (06:03):

14. **Board `sampleUnit` format.** The contract says it "summarizes the units in use". Assumed a single unit name or a delimiter-separated list such as `VOTER_ACCOUNTS,STARTED_ATTEMPTS`; the UI splits on any non `[A-Z_]` character and ignores unknown tokens. Please confirm the exact format (or make it an array).
15. **Enum-typed status fields.** `LivePart.status`, `LiveRow.status`, `PoolState.state` and `sampleUnit` are plain `string` in the generated schema, while board `scope/track/metric/source` are enums. If the backend can annotate them as enums, the frontend label maps become compile-checked. Unknown values currently render as their raw code with a neutral stamp.
16. **`LiveRow.modelStatus` / `configuration` nullability.** The contract text says `configuration` is nullable, but the generated schema marks neither as nullable. The UI treats both as optional either way; please align the annotation.
17. **Exclusion PUT response.** Generated as `200` with no content. The UI re-reads the pool after success, so this is fine; noting that error responses (400 field errors, 403, 404, 409) are not declared in the schema — the UI handles them through the shared `ApiError` path.
18. **Manual refresh semantics.** After an exclusion/restore the UI issues a manual read that aborts an in-flight background poll (never an in-flight foreground load). Please confirm the PUT is read-your-writes for the subsequent GET (no async projection lag); otherwise the admin may briefly see the old state.
