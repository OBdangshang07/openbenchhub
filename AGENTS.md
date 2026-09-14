# OpenBenchHub development rules

- This repository owns the backend and API contract. The product frontend is a separate assignment; coordinate through OpenAPI rather than changing another Agent's UI work.
- Stack: Java 21, Spring Boot, Spring Data JPA, MySQL, Flyway. Do not silently replace MySQL with an in-memory database for integration verification.
- Keep published benchmark definitions and sealed artifacts immutable. Corrections require a new version or an explicit append-only record.
- Uploader declarations, artifact evaluation and official leaderboard eligibility are separate facts. Never fabricate model calls, votes, logs or official scores. Development fixtures must be explicitly labelled and isolated.
- Never execute uploaded code in the API process or give it access to host credentials. Unsupported evaluation capabilities must be visibly disabled.
- Authentication and authorization are enforced server-side. Public responses must not expose draft assets, hidden answer keys, tokens or private audit notes.
- Keep secrets and runtime output out of Git. `.env`, `.runtime/`, `target/` and local credentials are ignored.
- For meaningful changes, run the relevant real-MySQL tests using `docker compose --profile test run --rm verify`. Test services are isolated from the main database. Do not remove existing volumes to make tests pass.
- When API shapes change, update frontend handoff documentation and regenerate `contracts/openapi.json` plus `contracts/api-types.d.ts` from the running service.
- Record actual validation and remaining work in `docs/IMPLEMENTATION_STATUS.md`. Do not declare full R1/R2/R3 completion from a partial slice.
