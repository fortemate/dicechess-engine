# Contributing

## Contributor License Agreement

Before your first pull request can be accepted, you must sign the project's
[Contributor License Agreement](CLA.md). Signing is self-service: append yourself to the `signatures`
array in [`.github/cla-signatures.json`](.github/cla-signatures.json) in the same pull request
(see [CLA.md](CLA.md), "How to Sign"). The `CI: CLA` status check fails until the
entry is present. Pull requests from repository owners, organization members,
explicit collaborators, and bot accounts are exempt.

Why a CLA: the project follows an open-core model. The public repositories are
AGPL-3.0-only, and the project owner retains the ability to combine the code with
closed-source modules and to offer it under additional licenses. The CLA preserves
that option while your contribution always remains available under AGPL-3.0-only — and
you keep the copyright to your work. A plain DCO (`Signed-off-by`) would not grant
relicensing rights, which is why a CLA is used instead.

## Development Workflow

**Workflow order for issue-driven work: Issue → Branch → Implementation → PR.** Routine work (`refactor`, `chore`, `docs`, `ci`, `test`, `perf`) may skip the issue.

- For issue-driven work, create an issue (Context, Objective, Definition of Done) before implementation.
- Create a branch: `<type>/<short-desc>`, optionally `<type>/<id>-<short-desc>` to link an issue. Types: `task` / `feat` / `bug` (issue-driven), `refactor` / `chore` / `docs` / `ci` / `test` / `perf` (issueless).
- Implement changes on that branch only. Do not work directly on `main`.
- Run `mise run check` to validate formatting, compilation, and tests before opening a PR.
- When the branch references an issue, include `Closes #<issue-number>` in the PR body and a checklist matching the issue DoD.

See `AGENTS.md` for branch-name patterns and agent-specific guidance.

## Releases

Maintainers start [Ops: Release](https://github.com/fortemate/dicechess-engine/actions/workflows/release.yaml) from
`main`. It validates the candidate, creates the release tag, publishes the JVM
and npm artifacts, and opens the next-SNAPSHOT pull request.

See [Initiating and recovering a release](docs/src/content/docs/architecture/releases.md#initiating-and-recovering-a-release)
for release commands and recovery after a partial release.
