# Independent frontend candidate review

Observed UTC: 2026-10-06T06:41:04.218305+00:00
Candidate: `G:/projects/openbenchhub-frontend-rebuild-20261006`
Design owner: Claude Opus 5.5, high effort. This review added external QA and documentation only.

## Current result

The implementation session ended naturally and the remote supervisor reports `ready_for_retrieval`.
The final source was imported and independently built/tested: 20 test files, 165 passing tests.
The original project and all nine protected ink source files are preserved. No production deployment
or owner acceptance is implied.

Local preview is running at http://localhost:5175/ from the final candidate with a detached process
and file logs. The API and frontend return HTTP 200. Remote API access is also restored: the
previous outage was a missing SSH reverse-forward listener; the local Docker backend stayed healthy.
The completed watchdog disabled its scheduled task, as designed; no further model inference is running.

## Additional browser evidence

- 52 read-only public page captures: 22 routes each at 834x1112 and 390x844,
  six desktop captures at 1440x1080, plus the real local model identity at 1920x1080 and 1280x960.
  No horizontal overflow, page exceptions or API 5xx. Raw logs retain expected guest-session 401
  resource messages and explicit missing-record 404 messages, rather than pretending they are absent.
- Keyboard, touch and reduced-motion harness: 19/19 passing, zero skips and zero errors.
- Fresh motion harness: zero errors; the voting beam rotates, tab ink edges move, ranking rows expand,
  and keyboard weight adjustment produces 55/25/20/0. All four write requests were intercepted.
- External labelled 36-image gallery fixture: 21/21 checks pass at 1440 and 390 widths, covering
  arrows, last-image selection, wraparound, thumbnails, fullscreen state retention, reduced motion
  and a synthetic touch-pointer event. No server records or assets were created.
- Latest rankings, authoring and admin screenshots were captured from the final source with the
  visible `QA 夹具 · 非真实数据` label. They are not real model scores or real accounts.

An initial gallery QA failure was caused by Playwright matching string `35` to option label `35`
instead of its zero-based value. Specifying `{value:'35'}` fixed the harness; product source was
not edited. The diagnostic before correction is preserved alongside the final passing report.

## Limits for acceptance

Authenticated server writes still need an owner review with real local accounts. Published suites,
collections and total-ranking batches are absent in the local database; populated layouts use
isolated labelled fixtures. No production login, writes or deployment were attempted.
Submission domain body renderers and the AdminReviews template remain inherited; this was not a
literal redesign of every template. The existing main-chunk warning (611.72 kB) remains.

Evidence: `FINAL_LOCAL_VERIFICATION.json`, `local-final-qa/public/`,
`local-final-qa/keys-final.log`, `local-final-qa/motion-final.log`,
`local-final-qa/gallery/report.json`, `AUTO_BUILD.log`, `AUTO_TESTS.log`.


## Owner approval and deployment follow-up

The owner explicitly approved deployment on 2026-10-06. The candidate was promoted with an original-source backup and deployed as `release-20261006T071355Z`. Production read-only verification passed (26 HTTP checks, 36 screenshots, 10 interactions; no page errors/5xx/overflow). Existing votes and content hashes were preserved. Prior limitations concerning actual authenticated writes and inherited templates remain. See `SERVER_DEPLOYMENT.md`. Recorded 2026-10-06T07:26:52.751483+00:00.
