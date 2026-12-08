# Dice Chess Engine 🎲♟️

[![OpenSSF Scorecard](https://api.securityscorecards.dev/projects/github.com/fortemate/dicechess-engine/badge)](https://securityscorecards.dev/viewer/?uri=github.com/fortemate/dicechess-engine)
[![CI Pipeline](https://github.com/fortemate/dicechess-engine/actions/workflows/ci.yaml/badge.svg)](https://github.com/fortemate/dicechess-engine/actions/workflows/ci.yaml)
[![Architecture Docs](https://img.shields.io/badge/Docs-Architecture-orange)](https://fortemate.github.io/dicechess-engine/)
[![Scaladoc API](https://img.shields.io/badge/Scaladoc-API-blue)](https://fortemate.github.io/dicechess-engine/api/)
[![License: AGPL-3.0-only](https://img.shields.io/badge/License-AGPL--3.0--only-blue.svg)](LICENSE)

An open-source, high-performance, cross-platform game engine and AI search for **Dice Chess**, built with **Scala 3** targeting **JVM**, **JavaScript (Scala.js)**, and **WebAssembly (WasmGC)**.

## Built with the engine

- **[Dice Chess Play](https://fortemate.com)** ([GitHub](https://github.com/fortemate/dicechess-play)) — the public
  SvelteKit play application, with local bot search in a Web Worker and online multiplayer.
- **[Dice Chess TV](https://dicechess-tv.fortemate.com/)** ([GitHub](https://github.com/fortemate/dicechess-tv)) — React
  Native for Vega, with remote-controlled hotseat play and on-device bots using the `@fortemate/dicechess-engine` npm package.
  Its public demo was recorded on the Vega Virtual Device; see the TV project for device-testing status.

Choose your package and application path in **[Build with the Engine](https://fortemate.github.io/dicechess-engine/guides/integrations/)**:
JavaScript/TypeScript, Scala, Java/Kotlin or WasmGC.

---

## 📖 Dice Chess Rules & Turn Structure

Dice Chess is a stochastic chess variant where players roll **three six-sided dice** before making their moves.

### Core Concepts:
1. **The Turn Structure**:
   * A player's turn consists of **one roll of 3 dice** and **up to 3 micro-moves**.
   * The active color in the FEN **does not change** within the turn (during micro-moves). It only changes when the turn ends — after the playable dice have been consumed, or immediately when no legal moves exist (a forced pass; there is no voluntary pass).

2. **The Dice Roll**:
   * Each die determines which piece type may move:
     * `1` = Pawn (♙)
     * `2` = Knight (♘)
     * `3` = Bishop (♗)
     * `4` = Rook (♖)
     * `5` = Queen (♕)
     * `6` = King (♔)

3. **Micro-moves**:
   * Each micro-move consumes one die matching the moved piece's type. Castling consumes **two dice** — King (`6`) and Rook (`4`) — in a single move.
   * You can move **different pieces** or the **same piece** multiple times during your turn, as long as each move matches one of the remaining dice.
   * **Victory Condition**: The game is won by **capturing the opponent's king** directly (no check/checkmate).
   * **Maximum Micro-moves Rule**: Players must choose move sequences that maximize the number of dice consumed over the whole turn; any sequence that captures the opponent's king is always legal regardless of length.

---

## 🛠️ Architecture & Multi-Platform Delivery

This project compiles from a single Scala 3 codebase into four published artifacts, all at one version per release:

* **Maven rules artifact** (`com.fortemate:dicechess-rules_3`, from 0.11.0): the rules of the game only — board and DFEN model, move generation, legal turn enumeration and canonical turn traversal, dice probabilities. Depends on the Scala standard library and nothing else.
* **Maven engine artifact** (`com.fortemate:dicechess-engine_3`): bots, evaluators, feature extractors and the Java/Kotlin facade `JvmApi`. Depends on `dicechess-rules_3` of the same version; `onnxruntime` is an optional dependency that ONNX consumers declare themselves. The JMH benchmarks, the bot arena and the CLI live in this repository but are not part of the jar.
* **NPM JavaScript Package** (`@fortemate/dicechess-engine`): ES Module for browsers and Node.js, including the rules-only `./rules` subpath.
* **NPM WebAssembly Package** (`@fortemate/dicechess-engine-wasm`): WasmGC build running on modern WebAssembly runtimes.

What each artifact contains, what is deliberately left out and how to pick or switch a coordinate: [Published Artifacts & Rules-Only Migration](https://fortemate.github.io/dicechess-engine/architecture/artifacts/).

---

## 🚀 Getting Started

### Prerequisites
- [mise](https://mise.jdx.dev/) (manages Java Temurin 25, Node.js 26, sbt, scalafmt, and tooling)

```bash
# Clone the repository
git clone https://github.com/fortemate/dicechess-engine.git
cd dicechess-engine

# Install toolchain and register git hooks
mise install
mise run hook:install

# Run full test suite and quality gates
mise run check

# Performance benchmarks
mise run bench          # JVM JMH benchmarks
mise run bench:js       # JavaScript (Scala.js / ES2022) on Node.js
mise run bench:wasm     # WebAssembly (Scala.js / WasmGC) on Node.js
mise run bench:all      # Cross-platform JS vs Wasm vs JVM comparison
```

For optional developer utilities (`universal-ctags` and `tree`), use
`mise run setup:tools` with Homebrew on macOS or Linux, or with WinGet on Windows.
You can also install those utilities with your system package manager.

---

## 🔌 API Quickstart

### JavaScript / TypeScript

Install from npmjs.org without a token or custom registry configuration:

```bash
npm install @fortemate/dicechess-engine
```

```typescript
import { DiceChess } from '@fortemate/dicechess-engine';

// A Dice Chess FEN (DFEN) carries the rolled dice as a 7th field: "PN" = a Pawn and a Knight die.
const dfen = 'rnbqkbnr/pppppppp/8/8/8/8/PPPPPPPP/RNBQKBNR w KQkq - 0 1 PN';

// Every legal first micro-move for this position and roll, as UCI strings
const legalMoves = DiceChess.getLegalUciMoves(dfen); // e.g. ["e2e3", "e2e4", "b1c3", ...]

// Every legal turn as a prefix tree of micro-moves; a client follows a turn by walking it
const turns = DiceChess.getLegalTurnTree(dfen); // e.g. { "e2e4": { "g1f3": {}, ... }, ... }

// The dice the rest of the turn can still spend, given the roll and the moves played; dim the others
const playable = DiceChess.getPlayableDice(dfen, ['e2e4']); // "N": the knight die can still be used

// Play the turn one micro-move at a time (each result keeps the unspent dice), then close it
const afterPawn = DiceChess.applyMove(dfen, 'e2', 'e4'); // knight die left
if (afterPawn === undefined) throw new Error('Could not apply e2e4');
const afterKnight = DiceChess.applyMove(afterPawn, 'g1', 'f3'); // a leaf of the tree: the turn is complete
if (afterKnight === undefined) throw new Error('Could not apply g1f3');
const nextTurn = DiceChess.endTurn(afterKnight);
if (nextTurn === undefined) throw new Error('Could not end the turn');

// Chess960 castling names the king and participating rook, here f1 and g1.
const chess960 = '6k1/8/8/8/8/8/P7/5KR1 w K - 0 1 KRP';
const rules = { layout: 'chess960' } as const;
const chess960Turns = DiceChess.getLegalTurnTree(chess960, rules);
console.log(chess960Turns['f1g1']['a2a4']); // {} means the pawn move completes the turn after castling
const afterChess960Turn = DiceChess.applyTurn(chess960, ['f1g1', 'a2a4'], rules);
// '6k1/8/8/8/P7/8/8/5RK1 b - a3 0 1'
const chess960Bot = DiceChess.getBestMove(chess960, { algorithm: 'aggressive', rules });
console.log('Chess960 bot plays:', chess960Bot.moves);

// Ask a built-in bot for its turn (ids from DiceChess.getAvailableBots())
const bot = DiceChess.getBestMove(`${nextTurn} pn`, { algorithm: 'greedy' }); // Black rolled a Pawn and a Knight
console.log('Bot plays:', bot.moves, 'score', bot.score);
```

The full surface (`getLegalTurnTree`, `getPlayableDice`, `getAvailableBots`, clock-aware `getBestMove`, doubling and draw decisions, `estimateEquity`) is documented in the [JavaScript API Reference](https://fortemate.github.io/dicechess-engine/architecture/javascript-api/).

The default rules are `{ profile: 'dicechesscom', layout: 'classical', rollPolicy: 'standard' }`.
The supported presets are Standard Dice Chess, Chess960, guaranteed opening pawn
(`opening-pawn`), Chess960 with the same opening policy, and classical Fortemate Choice
(`choice-2x2d6`). Each uses canonical en passant. The full JavaScript and WebAssembly
APIs accept the options on `getLegalTurnTree`, `getPlayableDice`, `applyTurn`,
`requiredRandomDice` and `prepareRoll`. The full packages and JavaScript `./rules` entry also accept them on
`applyMove` and `endTurn`. An explicit `null` configuration throws `TypeError`.
`prepareRoll` uses host-drawn faces. The opening policy adds a fixed pawn to both supplied
faces on each player's first turn. Fortemate Choice offers two ordered pairs, and the player
commits one whole pair before play.
[Rules configuration and roll preparation](https://fortemate.github.io/dicechess-engine/architecture/javascript-api/#rules-configuration)

The full engine supports independent bot registries. A worker can derive one with
an opening book or a host-configured Tactician, then pass the same registry to
listing, search, and doubling or draw decisions.

```typescript
import { DiceChess, type TacticianConfig } from '@fortemate/dicechess-engine';

function playTactician(dfen: string, profile: TacticianConfig) {
  const registry = DiceChess.withTacticianBot(profile, 'tactician', 'Tactician');
  if (!registry) throw new Error('Invalid profile or occupied bot id');

  const bots = DiceChess.getAvailableBots(registry);
  const turn = DiceChess.getBestMove(dfen, { algorithm: 'tactician' }, registry);
  return { bots, turn };
}
```

The profile contains `candidateLimit`, `kingThreatCp`, `kingDangerCp` and
`hangingWeight`. The candidate limit bounds tactical rescoring, and the search
runs synchronously. Calls that omit a registry still see bots installed through
the deprecated `registerOpeningBookBot` and `registerTacticianBot` methods.

### Java / Kotlin (JVM Facade)

`JvmApi` ships in `com.fortemate:dicechess-engine_3` on Maven Central. Rules-only JVM
projects can call Scala APIs from `dicechess-rules_3`.

`JvmApi.legalTurnPaths(dfen)` and `JvmApi.applyTurn(dfen, moves)` use standard rules.
Each has a final `RulesConfig` overload, for example with `RulesConfig.Chess960()`.
`JvmApi.prepareRoll(randomFaces, firstTurnForPlayer, config)` returns an ordered list
containing one playable pool or two Choice offers. An explicit `null` configuration
throws `IllegalArgumentException`.
[JVM rules API](https://fortemate.github.io/dicechess-engine/architecture/jvm-api/#configurable-turn-rules)

```java
import dicechess.engine.domain.GameState;
import dicechess.engine.jvmapi.JvmApi;
import java.util.List;

public class BotExample {
    public static void main(String[] args) {
        GameState state = JvmApi.parseDfen("rnbqkbnr/pppppppp/8/8/8/8/PPPPPPPP/RNBQKBNR w KQkq - 0 1");
        GameState rolled = JvmApi.withDice(state, List.of(1, 2, 4)); // Pawn, Knight, Rook

        JvmApi.bestTurn(rolled, "greedy").ifPresentOrElse(
            turn -> System.out.println("Best turn: " + turn.uci() + " score " + turn.score()),
            () -> System.out.println("No legal turn for this roll: forced pass"));
    }
}
```

Java and Kotlin hosts can derive a registry with
`JvmApi.withTacticianBot(candidateLimit, kingThreatCp, kingDangerCp, hangingWeight, id, name)`
and pass the resulting registry to `JvmApi.algorithms(registry)` and
`JvmApi.bestTurn(rolled, id, registry)`. Calls without a registry still see bots
installed through the deprecated `registerTacticianBot` method.

The facade's contract — `legalTurns`, `evaluate`, thinking-time budgets, game-over queries — is documented in the [JVM API Reference](https://fortemate.github.io/dicechess-engine/architecture/jvm-api/).

---

## 📄 License & Contributing

- Licensed under **[AGPL-3.0-only](LICENSE)** (SPDX `AGPL-3.0-only`; the GNU Affero General Public License version 3, without the "or any later version" option).
- Contributions require signing the [Contributor License Agreement](CLA.md) (see [CONTRIBUTING.md](CONTRIBUTING.md)).
- Security vulnerability reports should follow [SECURITY.md](SECURITY.md).
