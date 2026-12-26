# Anonymous comparison rounds

Implementation contract (2026-09-26). Existing warm-paper design stays intact.

- A round contains up to five pairs. Refresh resumes the current pair and recorded vote. Next is explicit. A work (including identical file hashes) appears at most once within a round.
- Voting never returns model names or submission IDs. Only an explicit “结束本轮并查看模型” action reveals identities. Early finish is allowed, including an unvoted current pair; it is labelled 未投票 and its identities also become known.
- Known identities persist per account across devices. Revealed works, own uploads and authenticated human visits to individual work details are excluded from anonymous selection, using file SHA-256 / text SHA-256. Lists alone do not mark works as viewed.
- Community comparison is an explicit separate mode. It supports own/known works and is never ranking eligible. No automatic silent fallback. Historical votes are preserved; already-voted legacy pairs are conservatively treated as revealed.
- An artifact itself or an outside visit can reveal its author/model; the platform does not claim strict double-blind evaluation.

## API (Codex owns backend and generated contracts)

`POST /api/v1/versions/{id}/comparison-rounds` with `{mode: "ANONYMOUS" | "COMMUNITY"}` starts/resumes an active round in that mode. `GET /api/v1/comparison-rounds/{id}` reads it. `POST /api/v1/comparison-rounds/{id}/next` advances only after the current vote or replacement of an unavailable/expired pair. `POST /api/v1/comparison-rounds/{id}/reveal` closes and reveals, idempotently. All require the owning human user. GET/POST round responses use no-store.

RoundView: `{id,versionId,mode,status:"ACTIVE"|"REVEALED",maxPairs:5,completedPairs,issuedPairs,canContinue,message,pair:PairView|null,vote:VoteView|null,results:RevealedPair[]}`.

PairView retains existing fields: `{id,versionId,expiresAt,left,right,provenanceNotice,rankingEligible}`. BlindArtifact retains textContent,previewUrl,downloadableFileOnly.

VoteView: `{pairId,choice,votedAt,roundId:string|null}`. **No leftSubmissionId/rightSubmissionId.** Existing `POST /pairs/{id}/vote` remains the vote endpoint.

RevealedPair: `{pairId,choice:Choice|null,votedAt:string|null,left:RevealedArtifact,right:RevealedArtifact}`. RevealedArtifact: `{available:boolean,submissionId:string|null,model:string|null,modelIdentityId:string|null,previewUrl:string|null,textContent:string|null}`. Unavailable/hidden work has all identifying fields null. Results is empty before explicit reveal. Revealed rounds have pair/vote null.

`GET /versions/{id}/comparison-status?mode=ANONYMOUS|COMMUNITY` defaults ANONYMOUS. Retains old fields supported,canParticipate,code,message,availableSubmissions. NO_UNSEEN_PAIRS means anonymous pool exhausted; explicit community choice is available. Other codes retained. Legacy `POST /versions/{id}/pairs?mode=...` is retained as a round-aware wrapper.

PAIR_SOURCE_KNOWN (409) means another visit/device revealed a current anonymous work; reject the vote and offer next/reload or end/reveal. PAIR_EXPIRED (410) and hidden/withdrawn works must recover without losing earlier votes. ROUND_CLOSED (409) rejects new votes/advancement after reveal. Same-choice vote retry stays idempotent. Cross-user reads/reveals denied.

PAIR_ALREADY_VOTED (409) means this combination was sealed in another round/mode. Refresh the round, then advance or finish. Unvoted allocations may coexist across modes; V13 uses a generated sealed-pair key to enforce one recorded vote for the combination. If start returns an empty ACTIVE round, the frontend must show the server reason and an explicit community option. It must also handle pair=null with canContinue=true as a recoverable state, not a blank page.

## Validation and operations

`AnonymousRoundsIntegrationTest` covers five pairs without repeated content, no identities before reveal, persistence and authorization, idempotent vote/reveal, known-source rejection, own works, file/text duplicates, expiry, hidden works, concurrent starts/reveals, and mode switching. All business fixtures are isolated in real MySQL. A separate V11→V13 upgrade rehearsal checks legacy vote/eligibility/hash preservation and known-source backfill including hidden works. No production test votes are permitted.

Deploy both API and frontend together. Old frontends expect IDs in VoteView and are not compatible with the new flow. Existing sealed votes stay unchanged. Legacy unvoted pairs require entering the new flow; the API returns LEGACY_PAIR_RESTART rather than accepting a vote without a round. Do not roll back to a version that exposes identities immediately after a vote or ignores known-source/community eligibility. Preserve V12/V13 records in any forward repair.

## Frontend assignment — Kimi Code K3

Implement the entire round experience in PairVoteView.vue and lib/api/pairs.ts, add focused tests, and update comparison entry text where stale wording conflicts. Before reveal, show only A/B and anonymous preview URLs, never load submission detail or model identity. After vote show 投票已记录 / 下一组 / 结束本轮并查看模型. Display progress, explicit mode label, appropriate no-unseen fallback, reveal list with model links / work detail links only after closing, and ability to start another round. Preserve mobile layout and iframe isolation. Guard all late responses, route changes, concurrent clicks and reveal/vote transitions. Do not touch backend/contracts; Codex regenerates them. Do not access production or create real votes.
