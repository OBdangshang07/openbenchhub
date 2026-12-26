# Actual backend available for read-only browser integration

The coordinator has started the final V17 backend against isolated test MySQL and created clearly labelled synthetic fixtures through the real APIs and isolated fixture SQL. These are not real model capability scores and never touch production. A localhost-only SSH reverse tunnel is now available on your machine:

`http://127.0.0.1:18092`

Health and `/api/v1/rankings/live` have been checked from your machine: health UP, policy AUTOMATIC_PARTIAL_COVERAGE_V1, four qualified benchmarks and four preference model rows. The API does not contain production credentials or private production data. Public reads are sufficient for the main ranking and model/suite views. Codex will perform authenticated administrator browser acceptance locally; do not write through this tunnel or infer authorization for private actions.

You can start your frontend with OBH_API_TARGET pointing to this origin and inspect actual live ranking responses rather than production's old V16 endpoints. The generated contract is already delivered. Continue your independent design and complete the normal frontend tests/build and handoff. Preserve the owner vocabulary constraint in CODEX_LIVE_RANKINGS_ANSWERS.en.md and ordinary product names for rankings.

For the published synthetic suite use ID `0580bc37-38f7-4383-8fcf-178b7e6856b0`. Model links are included in actual board responses. Fixtures explicitly identify themselves as synthetic, so screenshot captions must retain that distinction. No real user or production benchmark should be modified.
