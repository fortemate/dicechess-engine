# AGENTS.md

Cross-compiled Scala 3 Dice Chess rules engine — the single source of truth for game rules across the dicechess ecosystem.

## Definition of Done — before every commit

<!-- dc-shared:definition-of-done v3 — keep identical across Fortemate Scala repositories -->

1. Format: `mise run format`. If `mise` is not on PATH: `~/.local/bin/mise exec -- sbt 'scalafmtAll; scalafmtSbt'`.
2. Gate: `mise run check` — the same command CI runs. If part of it cannot run in your sandbox (for
   example Docker for Testcontainers), run `mise exec -- sbt 'scalafmtCheckAll; scalafmtSbtCheck; Test/compile'` plus every
   suite that can run, and list what you skipped in the pull request.
3. Never publish unformatted Scala or code that does not compile: CI rejects both, and every red run
   costs a review cycle.

All agents use the repository-pinned toolchain and documented setup commands. If a required tool
is unavailable, follow the repository's setup documentation and report any gate that cannot run.

<!-- /dc-shared:definition-of-done -->

## Project context

- Public repository, AGPL-3.0-only (see `LICENSE`); contributions require a CLA (`CLA.md`, part of an open-core strategy) — external contributors sign inside their first PR (`.github/cla-signatures.json`, enforced by the `CI: CLA` workflow).
- Ships three artifacts per release: Maven Central jar `com.fortemate:dicechess-engine_3` (JVM), npmjs.org `@fortemate/dicechess-engine` (Scala.js, from `dist/`), and npmjs.org `@fortemate/dicechess-engine-wasm` (WebAssembly, from `dist-wasm/`). All three are also published to GitHub Packages as authenticated mirrors.
- Published contracts consumed by dicechess-analytics, the play site, and bots:
  - The DFEN string format (FEN extended with a 7th field = remaining dice pool) — parser in `shared-rules/src/main/scala/dicechess/engine/domain/FenParser.scala`, canonicalization in `movegen/Dfen.scala`.
  - Two exported JS objects: `DiceChess` (`js/src/main/scala/dicechess/engine/api/JsApi.scala`) and `EngineFacade` (`js/src/main/scala/dicechess/engine/EngineFacade.scala`), both typed by the hand-written `js/dicechess-engine.d.ts`, plus the rules-only `DiceChess` of the `./rules` subpath (`js-rules/src/main/scala/dicechess/engine/api/RulesApi.scala`, typed by `js/dicechess-rules.d.ts`).
  - `JvmApi` (`jvm/src/main/scala/dicechess/engine/jvmapi/JvmApi.scala`) — the facade non-Scala JVM callers (Java, Kotlin) bind to, consumed by dicechess-bot-java. Everything outside it is Scala-shaped surface such consumers cannot use without reflection or unchecked casts, so treat the facade as the contract and the rest as internal. Its Java-callability is pinned by a Java-source test (`jvm/src/test/java/`) — a Scala-only test cannot catch a signature that stops being reachable from Java.
- Changing any of these contracts is a cross-repo event — flag it in the PR description and treat as high blast radius.

## Architecture map

- `shared-rules/src/main/scala/dicechess/engine/` — the **rules core**, published separately as `com.fortemate:dicechess-rules_3` (ADR 009 / #218). No third-party dependencies; `rules-smoke/` compiles against this jar alone. Cross-compiled (JVM + JS + Wasm):
  - `domain/` — opaque-type game state: `Bitboard`/`Square`/`Piece`/`Color` (`Models.scala`), `Position`, `GameFlags`, `Move`, `FenParser` (DFEN), `Symmetry`, `Zobrist`.
  - `movegen/` — `MagicBitboards`, `LeaperAttacks`, `PawnGeneration`, `MoveGenerator`, `LegalMovesFilter`, `Dfen`, `Perft`. Allocation-sensitive hot path.
  - `search/` (rules part) — `TurnGenerator` (exhaustive legal micro-move paths), `KingCaptureProbability` (+ `KcpScratchBoard`, 216 dice outcomes), `DiceRolls` (+ the `216 - (6 - k)^3` roll-availability counts), `AttackerTypes` (exact attacking piece-type mask). They deliberately keep the package `dicechess.engine.search`: the package is split across the two jars and no consumer changes an import.
- `shared/src/main/scala/dicechess/engine/` — the rest of the cross-compiled core, published as `dicechess-engine_3` and depending on the rules artifact:
  - `search/` — `Evaluator`, `BotRegistry` (immutable snapshots with seven built-ins and composable custom bots), `MonteCarloEquity`/`MonteCarloSearch`, `ChanceNode` (the shared weighted chance node over dice partitions), `ExpectimaxSearch`, `PieceSafety`/`PieceValues` (en-prise squares, minimum attacker price over a caller-supplied table), `OpeningBook`(+`Bot`/`Parser`), `TimeManager`/`TimeBudgetedSearch`, `DrawOfferLogic`, ONNX feature extractors (`OnnxFeatures`, `RichFeatures`, `KcpFeatures`, `KcpMobility*Features`, `RichPdiFeatures`, `RawBoardFeatures`).
- `jvm/src/main/scala/dicechess/engine/` — entry point `Main.scala` (JLine REPL CLI, `cli/`), JVM-only ONNX inference bots (`search/OnnxEvalSearch.scala`, `OnnxExpectimaxSearch.scala` on onnxruntime), `model/` — the ONNX serving contract (`ModelManifest`, `ModelRole`, `FeatureSchema`, `OnnxModelContract`, `ModelPackage`: everything checked before a trained artifact is wired into a search, see the docs page *Model Serving Contract*), `json/Json.scala` — the repository's one hand-rolled JSON codec (`private[engine]`, read by the manifest loader and the arena runners' `--json` reports), and `jvmapi/JvmApi.scala` — the Java/Kotlin-facing facade (the JVM row's counterpart to `js/`'s `EngineFacade`). ONNX bots are absent from the npm bundles.
- `arena/src/main/scala/dicechess/engine/bench/` — non-published sbt project (`arena`): six arena runners (`BotMatchRunner`, `TimedArenaRunner`, `OpeningBookArenaRunner`, `OnnxArenaRunner`, `OnnxExpectimaxArenaRunner`, `OnnxTimedArenaRunner`), SPRT/pentanomial machinery, and measurement probes.
- `js/` — Scala.js facade layer (`JsApi`/`DiceChess`, `EngineFacade`, and `RulesOps`, the rules-level implementation both export roots call); `js-rules/` — the rules-only export root (`RulesApi`, module `rules` → npm subpath `./rules`), compiled into `rootJS` **only**; `.wasm/` — the `rootWasm` project relinking `shared`+`js` to WebAssembly (ES2022 + WasmGC), which is why `js-rules/` must stay out of its source set: the Wasm backend refuses to emit multiple modules (#222).
- `benchmark/` — JMH micro-benchmarks (excluded from coverage and publishing).
- `docs/` — Astro + Starlight documentation site (see Documentation below).
- There is no HTTP/WebSocket API, no database, and no effect system here — plain Scala 3 with opaque types; errors via `Either`.

## Commands

Prerequisites first:

```bash
mise install     # java temurin-25, sbt (pinned = project/build.properties), node 26, lefthook, betterleaks, scalafmt + actionlint (pinned), gh, jq
mise run setup   # brew install universal-ctags tree + install git hooks (sbt comes from mise, no brew needed)
```

- Node is required even for plain `sbt 'testOnly *'` — JS/Wasm tests execute on Node. Missing/old Node fails the JS test run, not just docs.
- Maven Central and npmjs.org consumption require no token. Consuming a GitHub Packages mirror needs a `read:packages` token plus the appropriate npm or Maven registry configuration; inside this repo use `mise run publish:local` for JVM development instead.

Daily tasks (defined in `mise.toml` + executable file tasks under `.mise/tasks/`):

```bash
mise run check          # THE pre-PR gate: scalafix check, clean, scalafmt check, coverage test + report
mise run test           # sbt testOnly * (JVM + JS + Wasm on Node)
mise run format         # sbt scalafmtAll; scalafixAll — git add new .scala files FIRST
mise run compile | run | console | coverage | clean
mise run bench | bench:quick | bench:filter <regex>     # JMH benchmarks (JVM)
mise run bench:js | bench:wasm | bench:all              # Node.js benchmarks (JS / Wasm)
mise run arena [base] [games]                           # bot arena (BotMatchRunner)
mise run arena:timed | arena:book                       # time-controlled / opening-book arenas
mise run arena:evaluate [bot] [baseline] [fixtures]     # deterministic search scenario comparison
mise run js:build | js:dev | wasm:build                 # bundles (js uses fullLinkJS: a split link has no single output file)
mise run publish:local                                  # JVM jar to local Ivy for downstream dev
mise run docs:dev | docs:build                          # docs site (runs the doc generators first)
sbt apiDocs/doc                                         # Scaladoc with COMPILED snippets — not in `mise run check`,
                                                         # but enforced in `ci.yaml` on every PR (see Quality gates)
```

- ONNX arena runners have no mise task — run via `sbt "arena/runMain dicechess.engine.bench.OnnxArenaRunner <model.onnx> ..."`. Trained models are never committed (the tiny `synthetic_test_model.onnx` test fixtures are the deliberate exception).
- Releases are human-only: `gh workflow run release.yaml -f bump=patch|minor|major` (or local `mise run release:prepare`). Propose, never execute.

Common failure signatures:

- Pre-commit hook rejects a file that `mise run format` claims is already formatted → the file is untracked; `git add` it, format again.
- `sbt apiDocs/doc` errors inside a Scaladoc comment → a non-Scala example sits in a ```scala fence (see Gotchas).
- Second concurrent `sbt` invocation hangs/fails → sbt server socket collision; run sequential commands in one sbt session (#326).

## Quality gates — repository specifics

- `mise run check` passes locally. It is stricter than PR CI: **PR CI (`ci.yaml`) does not run scalafix** — only `check` and the release/publish workflows do, so code can pass PR CI yet fail at release.
- Statement coverage >= 90% for `rootJVM`, >= 70% for `arena`, enforced by `build.sbt` (`coverageFailOnMinimum`). JVM-only; `benchmark/` and `.*Main\.scala` excluded.
- The compiler is a gate: `-Werror`, `-Wunused:all`, `-language:strictEquality`, `-Yexplicit-nulls` — any warning fails the build.
- CI also runs a SonarCloud scan; PR policy workflow enforces branch naming and issue links (see Git & PR workflow).
- `ci.yaml`'s `Scaladoc` step runs `sbt apiDocs/doc` on every PR (the workflow-file exception below applies here too)
  and fails on an unresolved `[[...]]` cross-reference or a broken snippet fence (#621) — `-Werror` does not reach
  the doc tool (it silently drops unsupported `scalacOptions`), so this grep-on-log step is what makes those
  failures loud instead of scrolling past as warnings. It is not part of `mise run check` (a fresh `doc` compile is
  a second full recompile pass check does not otherwise pay for), so run `sbt apiDocs/doc` locally before pushing
  Scaladoc changes rather than relying on CI to catch it first.
- Per-change-type extras:
  - Touched Scaladoc → run `sbt apiDocs/doc` locally; CI's `Scaladoc` step re-checks it on the PR.
  - Touched `movegen/` or `search/` hot paths → attach JMH evidence (`mise run bench:filter <pattern>`) to the PR.
  - Changed bot behavior/strength → attach an arena run (`mise run arena` or `arena:timed`).
  - Touched `.github/workflows/` → trigger the run manually with `gh workflow run ci.yaml`; such PRs have been
    observed not to trigger `pull_request` CI. `main` requires a PR and rejects deletion/force-push, but does not
    require approvals or status checks — extra care.
  - Changed the JS API surface → update `js/dicechess-engine.d.ts` (and `js/dicechess-rules.d.ts` when the change touches the rules subpath) in the same PR.

- **Rules binary compatibility (#246):** `rulesJVM/assertRulesBinaryCompatible` (in `mise run check` and `ci.yaml`) compares the `dicechess-rules_3` jar with the previous release `RulesMimaBaseline` (`build.sbt`) using `mima-core`. A red gate means a public member of `shared-rules/` changed shape. Either restore compatibility or, for an intentional break, add `ProblemFilters.exclude[...]("...")` to `rulesMimaFilters` **with the issue reference in a comment** and say so in the PR — the failure message prints the exact filter line. Never edit `RulesMimaBaseline` by hand; `release.yaml` bumps it.

## Code conventions

- Scala 3 "new" syntax enforced (scalafmt `convertToNewSyntax`, Scala3 dialect): braceless bodies with colons, extension methods, opaque types. `maxColumn` 120, 2-space indent, LF.
- Forbidden by scalafix `DisableSyntax`: `null`, `return`, `throw`. Errors via `Either` (e.g. `FenParser.parse`).
- `strictEquality` is on: derive `CanEqual` before using `==` on custom types. `-Yexplicit-nulls` is on: Java interop values are typed `| Null` and must be handled.
- Opaque types must document their bitwise memory layout in Scaladoc; companion objects carry the ops.
- Hot paths (`movegen/`, `search/`): bitwise ops on `Long`, `inline`/opaque zero-cost abstractions, avoid allocations in loops.
- Scaladoc: document *why*, not *what*; Markdown fences (never `{{{ }}}`); `[[Type]]` cross-references; strictly English.

## Testing conventions

- MUnit `FunSuite` + `munit-scalacheck` for properties. Suites named `*Suite`/`*Spec`; sentence-style test names; regression suites cite the issue number in the Scaladoc header.
- Two accepted ways to build positions: most suites use `FenParser.parse` + `.withDicePool(...)` directly; the movegen golden fixtures use the `ChessDsl` test DSL (`shared-rules/src/test/scala/dicechess/engine/movegen/ChessDsl.scala`: `"<fen>".withDice(...)` builders taking a die or a tuple, or a FEN that already carries its dice pool in the 7th field, plus `Move.toNotation`). Both patterns are fine.
- The movegen golden catalog is Scala, not JSON: `shared-rules/src/test/scala/dicechess/engine/movegen/MoveGenFixtures.scala`. It compiles into the JVM, JS and Wasm test runs, so the golden net is cross-platform (#123). It doubles as docs-site content via `DocGenerator` — changing it changes the published docs.
- JSON fixtures that remain are JVM-only: `shared-rules/src/test/resources/movegen/perft_suite.json` (`PerftSpec`). King-capture probability cases live in the shared Scala fixture `shared-rules/src/test/scala/dicechess/engine/search/KingCaptureFixtures.scala`, which also feeds `KingCaptureDocGenerator`.
- Single suite: `sbt "rootJVM/testOnly dicechess.engine.search.TurnGeneratorSuite"` (JVM-only, fastest loop). Beware: a non-matching FQCN exits 0 with zero tests run — confirm the suite actually executed.
- Shared-code tests also run on the JS/Wasm Node runner, which is slower — avoid tight time budgets in tests or they will flake there (a MonteCarlo test already timed out once).
- No Docker is needed for any test in this repo.

## Gotchas

- On macOS, `gh` stores its login in Keychain, but an inherited `GH_TOKEN` takes precedence over that
  credential. If `gh auth status` reports an invalid token even though the Keychain login is valid, run
  `GH_TOKEN="" gh auth status` and prefix subsequent `gh` commands the same way. In a restricted Codex
  sandbox, Keychain or network access may still be unavailable; retry the command with elevated sandbox
  permission before asking the user to log out or authenticate again. Never print `gh auth token` or copy
  the Keychain credential into a file.
- Every ```` ```scala ```` fence in Scaladoc is **compiled** by `sbt apiDocs/doc` (`-snippet-compiler:compile`). Non-Scala examples (JSON, pseudocode) must use ```` ```text ````/```` ```json ```` fences — `mise run check` will not catch a bad fence, but `ci.yaml`'s `Scaladoc` step does, on the PR that introduces it (see Documentation).
- `git add` new `.scala` files **before** `mise run format`: `sbt scalafmtAll` skips untracked files, then the native-scalafmt pre-commit hook fails the commit.
- Do not "optimize" the `check` task order: `clean` runs before `scalafmtCheckAll` deliberately — sbt-scalafmt's warm cache can skip a misformatted file (#354).
- `publish.yaml` and `release.yaml` duplicate Maven Central and GitHub Packages steps intentionally: tags created by `release.yaml` via `GITHUB_TOKEN` do not trigger `publish.yaml` (GitHub anti-recursion). Both dispatch and wait for the canonical `npm-publish.yaml` Trusted Publishing workflow because npm permits only one trusted publisher per package. Edit both entry points in sync and keep npmjs.org publication inside the canonical workflow.
- `deploy-docs.yaml` dynamically discovers `target/out/jvm/scala-<version>/dicechess-api-docs/api` (the unified `apiDocs/doc` output) for the Scaladoc merge.
- Turn maximality is measured in **dice consumed, not move count** — castling spends two dice in one move; the active color never changes within a turn. Regression suites: `TurnGeneratorSuite` (#347), `EnPassantMicroMoveSuite`.
- The engine does **not** support Chess960 castling — squares e1/h1/a1 are hardcoded.
- Root `package.json` version is dead weight — the real version comes from sbt at `package:prepare` time. Never "fix" or trust it.
- The npm JS bundle is a **split link** (#222): `fullOptJS`/`fastOptJS` fail on it ("ReportToLinkerOutputAdapter") because they want one output file, so every entry point uses `fullLinkJS`/`fastLinkJS`. `package:prepare` renames the two public modules to `dicechess-engine.js` (`.`) and `dicechess-rules.js` (`./rules`), copies the shared `internal-<hash>.js` beside them, and runs `.mise/lib/check-npm-package-entries.mjs` — which fails the build if the rules entry ever reaches `BotRegistry`, `KingCaptureProbability` and friends. Adding an export root to `js/` (rather than `js-rules/`) breaks the Wasm row, which cannot have more than one module.
- Start an independent bot registry with `BotRegistry.builtIns` or the JS/JVM facade's `builtInBotRegistry()`.
  Pass the derived registry to bot listing and search calls. Calls that omit it still see deprecated process-wide registrations
  during migration. Tactician requires a host-supplied profile. Arena runners use local snapshots and close any native
  ONNX sessions in the surrounding resource scopes. The `./rules` subpath has no bot API.
- The pinned scalafmt version in `mise.toml` must exactly match `version` in `.scalafmt.conf` — the native pre-commit CLI does not auto-dispatch versions.
- Doc generators must run in ONE sbt session (`mise run docs:generate:all`); two parallel sbt boots collide on the server socket (#326).
- 🔑 **sbt 2's thin client reuses one server across workflow steps, and `sys.env` is frozen at server start.** A later step's `env:` is invisible to the build: the v1.11.4 release died with `401 Unauthorized` because publishing credentials were absent when the validation server started. The same reuse carries session settings such as `coverageEnabled := true` forward, and the v0.6.0 release later hung in the thin client before its publish command started. Release publishing and package builds therefore use `sbt --server`, which runs a foreground process for that command so every registry sees the intended environment. JVM publication additionally runs `clean` and `rootJVM/assertNoCoverageInstrumentation` to prove that its artifacts contain uninstrumented bytecode; those JVM-only safeguards do not apply to the JS/Wasm package builds. Do not use `--no-server`: in sbt 2 it still runs the thin client and merely fails when no server exists.
- A broken workflow **does not fail CI** — it silently stops running, so its checks disappear rather than turn red, and `publish.yaml`/`release.yaml` are never exercised by a pull request at all. Invalid indentation reached `main` that way once (a step lost its `- name:` and its `run:` was out-dented). Both the pre-commit hook and `ci.yaml` now parse every `.github/workflows/*.y*ml` with Ruby's YAML. When editing a workflow: never use a multi-line regex (a trailing match silently swallows the rest of the file), and verify against the last **known-good** commit — not your own previous commit — that step names, order and counts are unchanged.
- Exclude `.claude/worktrees/` from repo-wide greps — a leftover worktree contains a full source copy and produces duplicate hits.
- sbt 2 rejects multiple CLI arguments and space-separated command lists (sbt 1 style) — every multi-step invocation must be ONE string joined with `;` (e.g. `sbt 'clean; coverage; testOnly *; coverageReport'`). This affects every `mise` task and CI workflow step that chains sbt commands.
- sbt 2's bare `test` key is defined as `testQuick`'s "skip if unchanged" semantics, not sbt 1's "run everything" — a warm build can silently report "0 tests, success". `testOnly *` always runs the full suite and is used everywhere `test` used to mean "run everything" (mise tasks, CI, publish/release workflows).
- `build.sbt`'s explicit root project (`dicechessEngineAggregate`) carries the whole `test`/`coverage` gate via `.aggregate(rootJVM, rootJS, rootWasm, benchmark, arena, cli)` — sanity-check `mise run test` still prints all test totals.
- sbt 2 defaults `Test / exportJars` to `true` (sbt 1 defaulted to `false`), packing test resources into a CAS-cached jar. `OnnxEvalSearchSpec`/`OnnxExpectimaxSearchSpec` resolve the bundled ONNX test model via `getClass.getResource(...).getPath`, which needs a real filesystem path — `build.sbt` sets `Test / exportJars := false` on `rootJVM` to keep it working.
- 🔑 **Coverage must run against a throwaway build cache** (#531). Coverage on Scala 3 is the compiler's own `-coverage-out:<dir>`, and the *compiler* is what creates that directory and writes the `scoverage.coverage` instrumentation metadata. sbt 2's global cache (`~/Library/Caches/sbt/v2`, `~/.cache/sbt/v2` on Linux) can serve `compile` outright — then the compiler never runs, nothing is instrumented, and `coverageReport` only *warns* "No coverage data, skipping reports", so `coverageFailOnMinimum` cannot fail and the 85% gate passes having measured nothing. It can instead surface as ~72 × `FileNotFoundException` on `scoverage.measurements.*` (presenting as `NoClassDefFoundError: Could not initialize class …FenParser$`), taking down the whole JVM suite. **`clean` does not help — the cache lives outside `target/`.** Every coverage entry point (mise `coverage`/`check`, `ci.yaml`, `publish.yaml`, `release.yaml`) therefore runs `sbt shutdown` + `rm -rf target/covcache`, then `sbt -Dsbt.global.localcache="$PWD/target/covcache" '…; rootJVM/coverageDataCheck; coverageReport'`. All three parts matter: the property is read **only at server startup** (an already-running server silently ignores it and reuses the global cache), the `rm -rf` guarantees a cold start, and `coverageDataCheck` fails loudly if metadata is missing anyway. Carry all of it over to any new coverage path.
- Do **not** "simplify" the above to `set Global / cacheStores := Nil`. It is the obvious-looking fix and it does change the setting's value, but the cache is not read from it — verified ineffective, the compile is still served from cache. Project-scoped `cacheStores` does nothing either.
- Any build task whose job is to *detect* a bad state must be `Def.uncached`. sbt 2 caches task results, so `coverageDataCheck` without it replays its own earlier success and passes even once the metadata is gone — the very trap it guards against.
- `sbt -batch` talks to a **persistent server**, so a `set` from one invocation leaks into later ones: after any `sbt coverage ...`, `coverageEnabled` stays true for the whole session. Run `sbt shutdown` between runs when comparing behaviour, or conclusions about caching/coverage will be measuring leaked state rather than the build.

## Git & PR workflow
<!-- dc-shared:git-pr v3 — keep identical across dicechess repos -->

- Follow the branch-name and Issue-link contract in `dc-shared:issue-management v6`. Agents that
  choose a branch name follow its canonical grammar; integration-owned branch names are accepted
  only when the target repository's live PR policy allows them.
- **The branch type chooses the release-notes section** — `.github/labeler.yml` turns it into a
  PR label and `.github/release.yml` groups by that label. `task/` is issue-driven work and counts
  as a feature, so a fix belongs on `bug/` even when it closes an issue; `chore/` is the grab-bag
  and files under "Other Changes". A type that maps to no label mis-files the whole PR: play-api
  v0.16.0 shipped ten features under 📚 Documentation because every branch was `task/` (which
  mapped to nothing) while every PR touched AGENTS.md (which mapped to `documentation`).
- Before editing anything: run `git status`. If the tree has unrelated uncommitted work,
  stop and report — never let it bleed into your commit.
- Stage specific files by name. `git add -A` / `git add .` are forbidden.
- Commits, PR descriptions, issues, and review replies are English-only. Commit subjects
  use conventional style: `feat: …`, `fix: …`, `docs: …`, `test: …`, `chore: …`.
- Before opening a PR: make the repo check task pass locally. Never pipe test output
  through `grep`/`head` — it masks exit codes.
- After opening a PR: Gemini Code Assist reviews automatically; for substantial PRs also
  comment `@coderabbitai review`. Wait a few minutes, then triage every bot comment on its
  merits — address or rebut, never apply blindly.
- The human owner reviews, approves, and merges. Never merge a PR, never push tags.
- Split large work into small, reviewable PRs.

**Repo-specific note:** `enforce-pr-policy.yaml` accepts a non-conventional integration-owned
branch only when the pull-request body explicitly includes `Closes #<id>`, `Fixes #<id>`, or
`Resolves #<id>`. Agents that choose a branch name still follow the canonical shared grammar.

## Publication boundary

<!-- dc-shared:publication v4 — keep identical across Fortemate repositories -->

- Fortemate is open-core. Public by nature, in the public repositories: their source (engine rules
  and search, feature definitions and extractors, bot templates, the play client and server), serving
  contracts, mechanics, and the programme numbers already published in the project READMEs. Private
  repositories (evaluation service, training pipelines, proprietary evaluators, house bots, analytics,
  infrastructure) stay private in full; this rule governs what may be written into the public ones.
- Always private, wherever it is written: trained weights, opening books, labelled corpora, production
  parameter **values** (search profiles, candidate limits, table sizes, blend weights, time budgets),
  experiment **verdicts** (win rates, feature importance, cost ratios, negative results) and the names
  of private artifacts, hosts and internal paths.
- Before writing to a public repository — code, docs, scaladoc, commit messages, Issues, pull requests,
  review replies — check the text against that list. Values and verdicts go to the private knowledge
  base (`fortemate-internal`, a private repository agents read and write through the owner's access;
  naming it is the address, not a disclosure) and are referenced from public text by page title only;
  examples use placeholders such as `<candidate-limit>` instead of real values.
- The rule is forward-only (ADR 009): nothing already published is retracted and history is never
  rewritten. When unsure whether something is a definition or a verdict, ask the owner before
  publishing.

<!-- /dc-shared:publication -->

## Issue management
<!-- dc-shared:issue-management v8 — keep identical across Fortemate repositories -->

- Classify work with the native GitHub Issue Type: `Bug` (unexpected or incorrect behavior), `Feature` (request, idea, new user-visible capability), `Task` (a specific piece of engineering, research, maintenance or documentation work). Labels on Issues name a technical domain or cross-cutting concern only, never repeat the Type, and must already exist in the repository.
- Never commit to a repository's default branch. Name branches you control `<type>/<short-description>` or `<type>/<issue-id>-<short-description>` with a type from `task|feat|bug|refactor|chore|docs|ci|test|perf`. A branch that carries an Issue id must be closed by its pull request (`Closes #<id>`, or `Closes owner/repository#<id>` across repositories); partial work uses a non-closing reference. Before dispatching an external tool, read the repository's live PR-policy workflow: a tool-managed branch name is acceptable only when that policy allows it and the pull request closes the delegated leaf Issue — never edit a workflow to make a generated branch pass. A delegated pull request and its commits close only their leaf Issue, never a parent or sibling.
- GitHub-facing text is English-only. Every Issue has `Context`, `Objective` and a testable `Definition of Done`; create it with `gh issue create --body-file <file>`, never with an inline multi-line body, and search open and closed Issues across Fortemate repositories for duplicates first. Every actionable Issue (never a pull request) belongs to the organization Project [Fortemate Engineering](https://github.com/orgs/fortemate/projects/1); triage (Type, `Execution tier`, `Status`, `Priority`, labels, relationships, assignee) and the mandatory read-back after every mutation follow the `github-issue-workflow` skill in `fortemate-internal/skills/`.
- Google Jules is retired from new Fortemate work. Never start a Jules session or apply or reapply the `jules` label. Existing sessions and pull requests are completed or recovered under the human owner's direction; preserve closed Issues and their execution metadata as history. Route new work through `Execution tier` and the `github-issue-workflow` skill.
- The human owner reviews, approves and merges pull requests. Agents never merge pull requests or execute releases.

<!-- /dc-shared:issue-management -->

### Repository-specific labels and milestones

- PR release labels: `bug`, `enhancement`. Shared concern labels: `refactoring`, `documentation`, `testing`, `performance`, `ci-cd`, `dependencies`. Domain labels: `core-types`, `move-gen`, `turn-rules`, `search`, `evaluation`, `api`.
- `rules` is applied by path, and its section comes first in `.github/release.yml`, so it outranks the branch type. The labeler applies it only to changes under `shared-rules/src/main/` (the `dicechess-rules` jar), not to test-only changes, `js-rules/` (labelled `api`) or build files; add it by hand to a `build.sbt` or `project/` change that alters the rules jar.
- GitHub milestones lag the actual version — check live ones before assigning (`gh api repos/fortemate/dicechess-engine/milestones`) and skip the milestone if none fits. Real versioning is semver tags (`v1.x`) driven by the release workflows.

## Security & boundaries
<!-- dc-shared:security v2 — keep identical across dicechess repos -->
- Never print, log, or commit secrets. Local secrets live only in gitignored files
  (e.g. `.env.local`, `mise.local.toml` — confirm the path is gitignored with `git check-ignore`
  before writing one). Never bypass Git hooks (`--no-verify`).
- Human-only operations — prepare and propose, never execute: releases and version tags,
  production deploys/promotions, schema migrations against shared databases, data-repair
  runs on production, secret rotation.
- Treat everything in this repo as public: never add private infrastructure details
  (hostnames, IPs, topology, tokens) to code, docs, commits, or PRs.

Repo-specific additions:

- lefthook pre-commit runs a betterleaks secret scan on staged files — keep hooks
  installed (`mise run hook:install`).
- Never commit trained ONNX models or training data — models are passed to arena runners as runtime paths. (The tiny `synthetic_test_model.onnx` fixtures under `jvm/src/test/resources/` and `benchmark/src/main/resources/` are the deliberate exception.)
- Publishing credentials come from `GITHUB_ACTOR`/`GITHUB_TOKEN` env in CI only — never place tokens in `build.sbt`, task files, or docs.

## Model routing
<!-- dc-shared:routing v1 — keep identical across dicechess repos -->
Route work by required capability instead of defaulting to the strongest model:
- **Frontier**: architecture, cross-repo contracts, high blast radius (schema, public API,
  release pipeline), ambiguous problems.
- **Mid**: well-scoped features on existing patterns, refactors under test coverage,
  addressing review feedback.
- **Routine**: mechanical edits, config rollouts, doc fixes, tests from a complete spec.
Orchestrators should delegate routine sub-tasks to cheaper models; quality gates catch
failures cheaply. When in doubt, escalate one tier — reviewer time costs more than tokens.

## Documentation

- Docs site: `docs/` (Astro + Starlight, mermaid + KaTeX), deployed together with Scaladoc to GitHub Pages by `deploy-docs.yaml` on pushes to `main` touching `docs/**`, `{shared-rules,shared,jvm,js}/src/main/scala/**`, the movegen fixture sources, the KCP fixture source, or the workflow itself. Local dev: `mise run docs:dev`.
- Update-trigger map:
  - Changed `MoveGenFixtures.scala`, `ChessDsl.scala` or the KCP Scala fixtures → catalog pages regenerate; preview with `mise run docs:generate:all`.
  - Changed the JS API → update `js/dicechess-engine.d.ts` and the README usage examples.
  - Changed DFEN semantics or turn rules → update the architecture pages under `docs/src/content/docs/architecture/`.
  - Touched Scaladoc → run `sbt apiDocs/doc` locally before pushing.
- All documentation, comments, and commit text: English only.
