// SPDX-License-Identifier: AGPL-3.0-only
package dicechess.engine.api

import scala.annotation.nowarn
import scala.scalajs.js
import munit.FunSuite
import dicechess.engine.domain.*
import dicechess.engine.search.{
  BotInfo,
  BotRegistry,
  ClockState,
  OpeningBook,
  ScoredSequence,
  SearchAlgorithm,
  TimeManager,
  TimePolicies,
  TurnGenerator
}

@nowarn("cat=deprecation") // Exercises existing JavaScript entry points during the compatibility window.
class JsApiSpec extends FunSuite:

  test("getAvailableBots: returns a list of supported bots") {
    val bots = JsApi.getAvailableBots().toList
    assert(bots.nonEmpty)

    val randomBot = bots.find(_.id.asInstanceOf[String] == "random").get
    assertEquals(randomBot.name.asInstanceOf[String], "Random")
    assertEquals(randomBot.difficulty.asInstanceOf[Int], 1)

    val greedyBot = bots.find(_.id.asInstanceOf[String] == "greedy").get
    assertEquals(greedyBot.name.asInstanceOf[String], "Greedy")
    assertEquals(greedyBot.difficulty.asInstanceOf[Int], 4)
  }

  test("getAvailableTimePolicies: returns stable built-in policy ids") {
    assertEquals(JsApi.getAvailableTimePolicies().toList, TimePolicies.available.map(_.id))
    assertEquals(JsApi.getAvailableTimePolicies().toList, List("empirical-v1", "legacy-linear-v1"))
  }

  test("applyMove: simple pawn push updates FEN correctly") {
    val initialFen = "rnbqkbnr/pppppppp/8/8/8/8/PPPPPPPP/RNBQKBNR w KQkq - 0 1"
    val expected   = "rnbqkbnr/pppppppp/8/8/4P3/8/PPPP1PPP/RNBQKBNR w KQkq e3 0 1"
    val result     = JsApi.applyMove(initialFen, "e2", "e4", js.undefined)
    assertEquals(result.toOption, Some(expected))
  }

  test("applyMove: castling rights are lost when king moves") {
    val initialFen = "rnbqkbnr/pppppppp/8/8/8/8/PPPPPPPP/R3K2R w KQkq - 0 1"
    val expected   = "rnbqkbnr/pppppppp/8/8/8/8/PPPPPPPP/R4K1R w kq - 1 1"
    val result     = JsApi.applyMove(initialFen, "e1", "f1", js.undefined)
    assertEquals(result.toOption, Some(expected))
  }

  test("applyMove: en passant capture removes pawn correctly") {
    val initialFen = "rnbqkbnr/p1pppppp/8/8/1pP5/8/PP1PPPPP/RNBQKBNR b KQkq c3 0 2"
    val expected   = "rnbqkbnr/p1pppppp/8/8/8/2p5/PP1PPPPP/RNBQKBNR b KQkq - 0 2"
    val result     = JsApi.applyMove(initialFen, "b4", "c3", js.undefined)
    assertEquals(result.toOption, Some(expected))
  }

  test("applyMove: pawn promotion to queen") {
    val initialFen = "rnbq1bnr/ppppPppp/8/8/8/8/PPP1PPPP/RNBQKBNR w KQ - 0 1"
    val expected   = "rnbqQbnr/pppp1ppp/8/8/8/8/PPP1PPPP/RNBQKBNR w KQ - 0 1"
    val result     = JsApi.applyMove(initialFen, "e7", "e8", "q")
    assertEquals(result.toOption, Some(expected))
  }

  test("applyMove: a named promotion piece must match, an omitted one still promotes") {
    val initialFen = "rnbq1bnr/ppppPppp/8/8/8/8/PPP1PPPP/RNBQKBNR w KQ - 0 1"
    assertEquals(
      JsApi.applyMove(initialFen, "e7", "e8", "n").toOption,
      Some("rnbqNbnr/pppp1ppp/8/8/8/8/PPP1PPPP/RNBQKBNR w KQ - 0 1")
    )
    assertEquals(JsApi.applyMove(initialFen, "e7", "e8", "x").toOption, None)
    assert(JsApi.applyMove(initialFen, "e7", "e8", js.undefined).isDefined)
  }

  test("applyMove: returns undefined for pseudo-illegal move") {
    val initialFen = "rnbqkbnr/pppppppp/8/8/8/8/PPPPPPPP/RNBQKBNR w KQkq - 0 1"
    val result     = JsApi.applyMove(initialFen, "e2", "e5", js.undefined)
    assertEquals(result.toOption, None)
  }

  test("endTurn: explicitly transitions turn, toggles color, increments full-move for Black, and clears stale EP") {
    // White's turn ends. Black had created an EP on c6 previously.
    // White also created an EP on e3.
    // When White ends turn, c6 must be cleared (White missed the chance). e3 must remain (for Black to capture).
    // The FEN also has 'PN' in the 7th field, simulating leftover dice. endTurn should clear them.
    val beforeFen = "rnbqkbnr/p1pppppp/8/8/4P3/8/PPPP1PPP/RNBQKBNR w KQkq c6e3 0 1 PN"
    val expected  = "rnbqkbnr/p1pppppp/8/8/4P3/8/PPPP1PPP/RNBQKBNR b KQkq e3 0 1"
    val result    = JsApi.endTurn(beforeFen)
    assertEquals(result.toOption, Some(expected))
  }

  test("endTurn: increments full-move when transitioning from Black to White") {
    val beforeFen = "rnbqkbnr/pppppppp/8/8/8/8/PPPPPPPP/RNBQKBNR b KQkq - 0 1"
    val expected  = "rnbqkbnr/pppppppp/8/8/8/8/PPPPPPPP/RNBQKBNR w KQkq - 0 2"
    val result    = JsApi.endTurn(beforeFen)
    assertEquals(result.toOption, Some(expected))
  }

  test("getLegalUciMoves: pawn promotion generates UCI moves with promotion pieces") {
    // White pawn on e7, can promote to e8. Dice: [1] (Pawn)
    val dfen = "k7/4P3/8/8/8/8/8/4K3 w - - 0 1 P"

    val moves = JsApi.getLegalUciMoves(dfen).toList

    // Should generate all 4 promotions for e7e8
    assert(moves.contains("e7e8q"))
    assert(moves.contains("e7e8r"))
    assert(moves.contains("e7e8b"))
    assert(moves.contains("e7e8n"))
  }

  // --- Negative and Boundary Tests ---

  test("applyMove: handles null parameters gracefully by returning undefined") {
    val initialFen = "rnbqkbnr/pppppppp/8/8/8/8/PPPPPPPP/RNBQKBNR w KQkq - 0 1"
    assertEquals(
      JsApi.applyMove(null.asInstanceOf[String], "e2", "e4", js.undefined).toOption,
      None
    ) // scalafix:ok(DisableSyntax.null)
    assertEquals(
      JsApi.applyMove(initialFen, null.asInstanceOf[String], "e4", js.undefined).toOption,
      None
    ) // scalafix:ok(DisableSyntax.null)
    assertEquals(
      JsApi.applyMove(initialFen, "e2", null.asInstanceOf[String], js.undefined).toOption,
      None
    ) // scalafix:ok(DisableSyntax.null)
  }

  test("applyMove: handles malformed FEN or coordinates by returning undefined") {
    val initialFen = "rnbqkbnr/pppppppp/8/8/8/8/PPPPPPPP/RNBQKBNR w KQkq - 0 1"
    assertEquals(JsApi.applyMove("invalid-fen", "e2", "e4", js.undefined).toOption, None)
    assertEquals(JsApi.applyMove(initialFen, "e9", "e4", js.undefined).toOption, None)
    assertEquals(JsApi.applyMove(initialFen, "e2", "z4", js.undefined).toOption, None)
    assertEquals(JsApi.applyMove(initialFen, "foo", "bar", js.undefined).toOption, None)
  }

  test("endTurn: handles null parameter gracefully by returning undefined") {
    assertEquals(JsApi.endTurn(null.asInstanceOf[String]).toOption, None) // scalafix:ok(DisableSyntax.null)
  }

  test("endTurn: handles malformed FEN gracefully by returning undefined") {
    assertEquals(JsApi.endTurn("invalid-fen").toOption, None)
  }

  test("getLegalUciMoves: handles null parameters gracefully by returning empty array") {
    assertEquals(JsApi.getLegalUciMoves(null.asInstanceOf[String]).length, 0) // scalafix:ok(DisableSyntax.null)
  }

  test("getLegalUciMoves: handles FEN without dice by returning empty array if no moves possible") {
    val dfen = "k7/4P3/8/8/8/8/8/4K3 w - - 0 1"
    assertEquals(JsApi.getLegalUciMoves(dfen).length, 0)
  }

  test("getLegalUciMoves: handles invalid FEN by returning empty array") {
    assertEquals(JsApi.getLegalUciMoves("invalid-fen").length, 0)
  }

  test("getPieceFromDice: returns null for invalid dice values") {
    assertEquals(JsApi.getPieceFromDice(0), null) // scalafix:ok(DisableSyntax.null)
    assertEquals(JsApi.getPieceFromDice(7), null) // scalafix:ok(DisableSyntax.null)
  }

  test("getBestMove: handles null parameters gracefully by returning zero structure") {
    val res1 = JsApi.getBestMove(null.asInstanceOf[String], js.undefined) // scalafix:ok(DisableSyntax.null)
    assert(res1.moves.length.asInstanceOf[Int] == 0)
    assert(res1.score.asInstanceOf[Int] == 0)
  }

  test("getBestMove: handles invalid FEN gracefully by returning zero structure") {
    val res = JsApi.getBestMove("invalid-fen", js.undefined)
    assertEquals(res.moves.length.asInstanceOf[Int], 0)
    assertEquals(res.score.asInstanceOf[Int], 0)
  }

  // White pawn on e7 with a Pawn die: exactly one legal (promotion) turn, no king capture — a position the
  // time-budgeted Monte-Carlo path must evaluate via rollouts rather than short-circuit.
  private val budgetDfen = "k7/4P3/8/8/8/8/8/4K3 w - - 0 1 P"

  test("getBestMove: honours a time budget for monte-carlo and still returns a legal move") {
    val res = JsApi.getBestMove(budgetDfen, js.Dynamic.literal(algorithm = "monte-carlo", timeBudgetMs = 25))
    assert(res.moves.length.asInstanceOf[Int] >= 1)
  }

  test("getBestMove: a time budget is ignored by a non-time-budgeted algorithm") {
    val res = JsApi.getBestMove(budgetDfen, js.Dynamic.literal(algorithm = "greedy", timeBudgetMs = 25))
    assert(res.moves.length.asInstanceOf[Int] >= 1)
  }

  test("getBestMove: works without a time budget (backward compatible)") {
    val res = JsApi.getBestMove(budgetDfen, js.Dynamic.literal(algorithm = "monte-carlo"))
    assert(res.moves.length.asInstanceOf[Int] >= 1)
    assertEquals(res.budgetMs.asInstanceOf[Int], 0) // unbounded search reports a zero budget
  }

  // A near-flag clock keeps these tests fast: the time-managed budget floors to MinThinkMs, so the
  // search runs only a sliver while still exercising the full clock -> deadline wiring.
  test("getBestMove: a clock budgets monte-carlo via TimeManager and reports the chosen budgetMs") {
    val clock = js.Dynamic.literal(remainingMs = 400, incrementMs = 0, moveNumber = 40)
    val res   = JsApi.getBestMove(budgetDfen, js.Dynamic.literal(algorithm = "monte-carlo", clock = clock))
    assert(res.moves.length.asInstanceOf[Int] >= 1)
    assertEquals(res.budgetMs.asInstanceOf[Int], TimeManager.budgetMs(ClockState(400, 0, 40), 150L).toInt)
  }

  test("getBestMove: a clock accepts a named time policy and unknown ids preserve the default") {
    val clock = js.Dynamic.literal(remainingMs = 5000, incrementMs = 0, moveNumber = 1)
    val named = JsApi.getBestMove(
      budgetDfen,
      js.Dynamic.literal(algorithm = "monte-carlo", clock = clock, timePolicy = "legacy-linear-v1")
    )
    val unknown = JsApi.getBestMove(
      budgetDfen,
      js.Dynamic.literal(algorithm = "monte-carlo", clock = clock, timePolicy = "unknown")
    )
    val legacyMs  = TimeManager(TimePolicies.LegacyLinear).budgetMs(ClockState(5000, 0, 1), 150L).toInt
    val defaultMs = TimeManager.budgetMs(ClockState(5000, 0, 1), 150L).toInt
    assertEquals(named.budgetMs.asInstanceOf[Int], legacyMs)
    assertEquals(unknown.budgetMs.asInstanceOf[Int], defaultMs)
    assertNotEquals(legacyMs, defaultMs)
  }

  test("getBestMove: a clock takes precedence over a raw timeBudgetMs") {
    val clock = js.Dynamic.literal(remainingMs = 400, incrementMs = 0, moveNumber = 40)
    val res   =
      JsApi.getBestMove(budgetDfen, js.Dynamic.literal(algorithm = "monte-carlo", clock = clock, timeBudgetMs = 9999))
    // The reported budget is the clock-derived one, not the 9999 override.
    assertEquals(res.budgetMs.asInstanceOf[Int], TimeManager.budgetMs(ClockState(400, 0, 40), 150L).toInt)
  }

  test("getBestMove: clock moveNumber defaults to the position's full-move number") {
    val clock = js.Dynamic.literal(remainingMs = 400, incrementMs = 0) // no moveNumber -> DFEN full-move (1)
    val res   = JsApi.getBestMove(budgetDfen, js.Dynamic.literal(algorithm = "monte-carlo", clock = clock))
    assertEquals(res.budgetMs.asInstanceOf[Int], TimeManager.budgetMs(ClockState(400, 0, 1), 150L).toInt)
  }

  test("getBestMove: a clock is ignored by a non-time-budgeted algorithm (budgetMs = 0)") {
    val clock = js.Dynamic.literal(remainingMs = 60000, incrementMs = 0)
    val res   = JsApi.getBestMove(budgetDfen, js.Dynamic.literal(algorithm = "greedy", clock = clock))
    assert(res.moves.length.asInstanceOf[Int] >= 1)
    assertEquals(res.budgetMs.asInstanceOf[Int], 0)
  }

  test("getBestMove: a malformed clock (no remainingMs) falls back to timeBudgetMs") {
    val clock = js.Dynamic.literal(incrementMs = 5000) // missing required remainingMs
    val res   =
      JsApi.getBestMove(budgetDfen, js.Dynamic.literal(algorithm = "monte-carlo", clock = clock, timeBudgetMs = 25))
    assert(res.moves.length.asInstanceOf[Int] >= 1)
    assertEquals(res.budgetMs.asInstanceOf[Int], 25)
  }

  test("getBestMove: a non-finite clock (Infinity/NaN) is rejected, not turned into an overflowing deadline") {
    // An Infinity remainingMs must NOT propagate into the nanosecond deadline (it would overflow and hang);
    // the clock is rejected and the advanced timeBudgetMs override is used instead.
    val clock = js.Dynamic.literal(remainingMs = Double.PositiveInfinity, incrementMs = Double.NaN)
    val res   =
      JsApi.getBestMove(budgetDfen, js.Dynamic.literal(algorithm = "monte-carlo", clock = clock, timeBudgetMs = 25))
    assert(res.moves.length.asInstanceOf[Int] >= 1)
    assertEquals(res.budgetMs.asInstanceOf[Int], 25)
  }

  private val initialDfen = "rnbqkbnr/pppppppp/8/8/8/8/PPPPPPPP/RNBQKBNR w KQkq - 0 1"

  test("estimateEquity: outcome masses sum to 1 and rollouts match the request") {
    val r   = JsApi.estimateEquity(initialDfen, js.Dynamic.literal(rollouts = 8, maxPlies = 6, seed = 1))
    val sum = r.whiteWin.asInstanceOf[Double] + r.blackWin.asInstanceOf[Double] + r.undecided.asInstanceOf[Double]
    assertEqualsDouble(sum, 1.0, 1e-9)
    assertEquals(r.rollouts.asInstanceOf[Int], 8)
  }

  test("estimateEquity: is deterministic for a fixed seed") {
    val opts = js.Dynamic.literal(rollouts = 12, maxPlies = 6, seed = 7)
    val a    = JsApi.estimateEquity(initialDfen, opts).whiteWin.asInstanceOf[Double]
    val b    = JsApi.estimateEquity(initialDfen, opts).whiteWin.asInstanceOf[Double]
    assertEqualsDouble(a, b, 0.0)
  }

  test("estimateEquity: invalid DFEN returns a neutral undecided result") {
    val r = JsApi.estimateEquity("not-a-fen", js.undefined)
    assertEquals(r.rollouts.asInstanceOf[Int], 0)
    assertEqualsDouble(r.undecided.asInstanceOf[Double], 1.0, 1e-9)
  }

  test("canonicalKey: returns an idempotent canonical DFEN; undefined for invalid input") {
    val key = JsApi.canonicalKey(initialDfen).toOption.getOrElse(fail("expected a canonical key"))
    assert(key.nonEmpty)
    assertEquals(JsApi.canonicalKey(key).toOption, Some(key)) // idempotent
    assertEquals(JsApi.canonicalKey("not-a-fen").toOption, None)
  }

  test("bot decisions look up the supplied registry, including a scoped replacement of greedy") {
    val algorithm = new SearchAlgorithm:
      def findBestMove(state: GameState): Option[ScoredSequence]                    = None
      override def shouldOfferDouble(state: GameState, currentStake: Int): Boolean  = true
      override def shouldAcceptDouble(state: GameState, currentStake: Int): Boolean = true
      override def shouldOfferDraw(state: GameState): Boolean                       = true
      override def shouldAcceptDraw(state: GameState): Boolean                      = true
    val builtIns = JsApi.builtInBotRegistry()
    val registry = builtIns.withCustomBot(BotInfo("greedy", "Scoped Greedy", "#555", 4, true), algorithm)
    assertEquals(
      JsApi.getBestMove(budgetDfen, js.undefined, registry).moves.asInstanceOf[js.Array[js.Dynamic]].length,
      0
    )
    assert(JsApi.getBestMove(budgetDfen, js.undefined, builtIns).moves.asInstanceOf[js.Array[js.Dynamic]].nonEmpty)
    assert(JsApi.shouldBotOfferDouble(budgetDfen, 1, js.undefined, registry))
    assert(JsApi.shouldBotAcceptDouble(budgetDfen, 1, js.undefined, registry))
    assert(JsApi.shouldBotOfferDraw(budgetDfen, js.undefined, registry))
    assert(JsApi.shouldBotAcceptDraw(budgetDfen, js.undefined, registry))

    val removed = JsApi.withoutBot("GREEDY", registry)
    assert(!JsApi.shouldBotOfferDraw(budgetDfen, js.undefined, removed))
    assertEquals(
      JsApi.getBestMove(budgetDfen, js.undefined, removed).moves.asInstanceOf[js.Array[js.Dynamic]].length,
      0
    )
  }

  test("registerOpeningBookBot: registers a decorator that plays the booked move; rejects bad input") {
    try
      val dfen   = "rnbqkbnr/pppppppp/8/8/8/8/PPPPPPPP/RNBQKBNR w KQkq - 0 1 BPR"
      val state  = FenParser.parse(dfen).toOption.get
      val path   = TurnGenerator.generateAllLegalTurnPaths(state).head
      val booked = path.map(m => m.fromSquare.toNotation + m.toSquare.toNotation)
      val tsv    = s"${OpeningBook.key(state).get}\t${booked.mkString(",")}\n"

      assert(JsApi.registerOpeningBookBot(tsv, "greedy", "greedy-book-test", "Greedy + Book"))
      assert(!JsApi.registerOpeningBookBot(tsv, "no-such-bot", "x", "X"))                 // unknown base bot
      assert(!JsApi.registerOpeningBookBot("not tsv\tformat\textra", "greedy", "y", "Y")) // malformed TSV

      val result = JsApi.getBestMove(dfen, js.Dynamic.literal(algorithm = "greedy-book-test"))
      val played = result.moves
        .asInstanceOf[js.Array[js.Dynamic]]
        .toList
        .map(m => m.from.asInstanceOf[String] + m.to.asInstanceOf[String])
      assertEquals(played.sorted, booked.sorted)
    finally dicechess.engine.search.BotRegistry.reset()
  }

  test("registerTacticianBot: a configured experimental bot plays while existing opponents remain intact") {
    val registry   = BotRegistry
    val aggressive = registry.getAlgorithm("aggressive").get
    try
      val config = js.Dynamic.literal(candidateLimit = 2, kingThreatCp = 3, kingDangerCp = 7, hangingWeight = 0)
      assert(JsApi.registerTacticianBot(config, "tactician-test", "Tactician test"))
      assert(!JsApi.registerTacticianBot(config, "aggressive", "Replacement"))
      assert(!JsApi.registerTacticianBot(config, "tactician-test", "Duplicate"))
      assert(!JsApi.registerTacticianBot(config, "TACTICIAN-TEST", "Case-insensitive duplicate"))
      assert(registry.getAlgorithm("aggressive").get eq aggressive)
      val result = JsApi.getBestMove("7k/8/8/8/8/8/8/K6R w - - 0 1 R", js.Dynamic.literal(algorithm = "tactician-test"))
      val moves  = result.moves.asInstanceOf[js.Array[js.Dynamic]]
      assertEquals(moves.length, 1)
      assertEquals(moves.head.to.asInstanceOf[String], "h8")
      assert(
        JsApi
          .getAvailableBots()
          .exists(b => b.id.asInstanceOf[String] == "tactician-test" && b.isExperimental.asInstanceOf[Boolean])
      )
    finally registry.reset()
  }

  test("registerTacticianBot: invalid profiles and empty identities do not register a bot") {
    val good = js.Dynamic.literal(candidateLimit = 2, kingThreatCp = 3, kingDangerCp = 7, hangingWeight = 0)
    val bad  = List(
      js.undefined.asInstanceOf[js.Dynamic],
      js.JSON.parse("null").asInstanceOf[js.Dynamic],
      js.Array(2, 3, 7, 0).asInstanceOf[js.Dynamic],
      js.Dynamic.literal(),
      js.Dynamic.literal(candidateLimit = 0, kingThreatCp = 3, kingDangerCp = 7, hangingWeight = 0),
      js.Dynamic.literal(candidateLimit = 2.5, kingThreatCp = 3, kingDangerCp = 7, hangingWeight = 0),
      js.Dynamic.literal(candidateLimit = 2, kingThreatCp = -1, kingDangerCp = 7, hangingWeight = 0),
      js.Dynamic
        .literal(candidateLimit = 2, kingThreatCp = 3, kingDangerCp = Double.PositiveInfinity, hangingWeight = 0),
      js.Dynamic.literal(candidateLimit = 2, kingThreatCp = 3, kingDangerCp = 7, hangingWeight = "0")
    )
    for config <- bad do assert(!JsApi.registerTacticianBot(config, "bad-tactician", "Invalid"))
    assert(!JsApi.registerTacticianBot(good, " ", "Empty id"))
    assert(!JsApi.registerTacticianBot(good, "empty-name", " "))
    assert(dicechess.engine.search.BotRegistry.getAlgorithm("bad-tactician").isEmpty)
  }

  test("perft: computes leaf node count correctly and handles edge cases") {
    assertEquals(JsApi.perft(initialDfen, 0), 1.0)
    assertEquals(JsApi.perft(initialDfen, 1), 20.0)
    assertEquals(JsApi.perft(initialDfen, 2), 400.0)

    // With dice pool
    assertEquals(JsApi.perft(budgetDfen, 1), 4.0) // 4 promotion moves

    // Edge cases
    assertEquals(JsApi.perft(null.asInstanceOf[String], 1), 0.0) // scalafix:ok(DisableSyntax.null)
    assertEquals(JsApi.perft("invalid-fen", 1), 0.0)
    assertEquals(JsApi.perft(initialDfen, -1), 0.0)
  }

  test("generateMoves: generates pseudo-legal moves and handles edge cases") {
    val initialMoves = JsApi.generateMoves(initialDfen).toList
    assertEquals(initialMoves.length, 20)
    assert(initialMoves.contains("e2e4"))
    assert(initialMoves.contains("g1f3"))

    val pawnMoves = JsApi.generateMoves(budgetDfen).toList
    assertEquals(pawnMoves.length, 4) // e7e8q, e7e8r, e7e8b, e7e8n

    // Edge cases
    assertEquals(JsApi.generateMoves(null.asInstanceOf[String]).length, 0) // scalafix:ok(DisableSyntax.null)
    assertEquals(JsApi.generateMoves("invalid-fen").length, 0)
  }

  test("benchGenerateMoves: runs iterations in tight loop and returns cumulative move count") {
    val totalMoves = JsApi.benchGenerateMoves(initialDfen, 5)
    assertEquals(totalMoves, 100.0) // 5 iterations * 20 moves

    // Edge cases
    assertEquals(JsApi.benchGenerateMoves(null.asInstanceOf[String], 5), 0.0) // scalafix:ok(DisableSyntax.null)
    assertEquals(JsApi.benchGenerateMoves("invalid-fen", 5), 0.0)
    assertEquals(JsApi.benchGenerateMoves(initialDfen, 0), 0.0)
    assertEquals(JsApi.benchGenerateMoves(initialDfen, -5), 0.0)
  }

  test("benchFilterMaximalMoves: runs iterations in tight loop and returns cumulative move count") {
    val singleMoves = JsApi.getLegalUciMoves(budgetDfen).length
    val totalMoves  = JsApi.benchFilterMaximalMoves(budgetDfen, 4)
    assertEquals(totalMoves, (4 * singleMoves).toDouble)

    // Edge cases
    assertEquals(JsApi.benchFilterMaximalMoves(null.asInstanceOf[String], 4), 0.0) // scalafix:ok(DisableSyntax.null)
    assertEquals(JsApi.benchFilterMaximalMoves("invalid-fen", 4), 0.0)
    assertEquals(JsApi.benchFilterMaximalMoves(budgetDfen, 0), 0.0)
    assertEquals(JsApi.benchFilterMaximalMoves(budgetDfen, -3), 0.0)
  }

  // --- applyMove keeps the surviving dice (#279) ---

  test("applyMove: keeps the dice the action did not spend") {
    val dfen = s"$initialDfen PPN"
    assertEquals(
      JsApi.applyMove(dfen, "e2", "e4", js.undefined).toOption,
      Some("rnbqkbnr/pppppppp/8/8/4P3/8/PPPP1PPP/RNBQKBNR w KQkq e3 0 1 PN")
    )
  }

  test("applyMove: castling spends both the king and the rook die") {
    assertEquals(
      JsApi.applyMove("4k3/8/8/8/8/8/4P3/4K2R w K - 0 1 PRK", "e1", "g1", js.undefined).toOption,
      Some("4k3/8/8/8/8/8/4P3/5RK1 w - - 1 1 P")
    )
  }

  test("applyMove: refuses an action no die allows, castling included, while a position without dice stays lenient") {
    assertEquals(JsApi.applyMove(s"$initialDfen NNN", "e2", "e4", js.undefined).toOption, None)
    // Castling needs the rook die as well as the king die; the king alone may still step.
    val kingOnly = "4k3/8/8/8/8/8/4P3/4K2R w K - 0 1 PK"
    assertEquals(JsApi.applyMove(kingOnly, "e1", "g1", js.undefined).toOption, None)
    assertEquals(
      JsApi.applyMove(kingOnly, "e1", "f1", js.undefined).toOption,
      Some("4k3/8/8/8/8/8/4P3/5K1R w - - 1 1 P")
    )
    assertEquals(
      JsApi.applyMove(initialDfen, "e2", "e4", js.undefined).toOption,
      Some("rnbqkbnr/pppppppp/8/8/4P3/8/PPPP1PPP/RNBQKBNR w KQkq e3 0 1")
    )
  }

  // --- The legal turn tree (#279) ---

  /** White: Ka1, Nb3, Pc2. Black: Kc5. Dice: knight, pawn, pawn. c2c4 is a legal first action only because Nb3xc5 takes
    * the king next; a quiet knight move after it would end a two-dice turn while c2c3, c3c4, Nb3xc5 uses three.
    */
  private val kingCaptureDfen = "8/8/8/2k5/8/1N6/2P5/K7 w - - 0 1 NPP"

  private def node(tree: js.Any): js.Dictionary[js.Any] = tree.asInstanceOf[js.Dictionary[js.Any]]

  /** Every root-to-leaf path of a tree, as UCI micro-moves. */
  private def leafPaths(tree: js.Dictionary[js.Any]): List[List[String]] =
    tree.toList.flatMap { (move, child) =>
      val below = leafPaths(node(child))
      if below.isEmpty then List(List(move)) else below.map(move :: _)
    }

  private val chess960BotIds = List("random", "checkmate-aware", "greedy", "aggressive")

  private def bestMovePath(dfen: String, rules: js.Dynamic, result: js.Dynamic): List[String] =
    val path = result.moves.asInstanceOf[js.Array[js.Dynamic]].toList.map { move =>
      val promotion = move.promotion.asInstanceOf[js.UndefOr[String]].getOrElse("")
      move.from.asInstanceOf[String] + move.to.asInstanceOf[String] + promotion
    }
    val legal = leafPaths(JsApi.getLegalTurnTree(dfen, rules))
    assert(if path.isEmpty then legal.isEmpty else legal.contains(path), s"$dfen: ${path.mkString(" ")}")
    assert(JsApi.applyTurn(dfen, js.Array(path*), rules).isDefined, s"$dfen: ${path.mkString(" ")}")
    path

  test("getBestMove: Chess960 starter bots return complete legal turns under both roll policies"):
    val dfen     = "k7/8/8/8/8/8/P7/6KR w K - 0 1 PRK"
    val registry = JsApi.builtInBotRegistry()
    for
      rollPolicy <- List("standard", "opening-pawn")
      algorithm  <- chess960BotIds
    do
      val rules  = js.Dynamic.literal(layout = "chess960", rollPolicy = rollPolicy)
      val result = JsApi.getBestMove(dfen, js.Dynamic.literal(algorithm = algorithm, rules = rules), registry)
      assert(bestMovePath(dfen, rules, result).nonEmpty, s"$algorithm ($rollPolicy)")
      assertEquals(
        js.Object.keys(result.asInstanceOf[js.Object]).toList.sorted,
        List("budgetMs", "moves", "score", "timeTakenMs")
      )
      assertEquals(result.budgetMs.asInstanceOf[Int], 0)

  test("getBestMove: Chess960 scoring bots can castle by targeting the designated rook"):
    val rules    = js.Dynamic.literal(layout = "chess960")
    val registry = JsApi.builtInBotRegistry()
    // Pawns restrict the ordinary king moves. Castling puts the rook on f1, from which the remaining rook die
    // captures the king on a1. The first castle keeps the king on g1, and the last designates the inner rook on f1.
    val positions = List(
      ("8/8/8/8/8/8/5PPP/k5KR w K - 0 1 KRR", "g1h1", "g1g1"),
      ("8/8/8/8/8/8/3PPP2/k3K2R w K - 0 1 KRR", "e1h1", "e1g1"),
      ("8/8/8/8/8/8/3PPP2/k3KR1R w F - 0 1 KRR", "e1f1", "e1h1")
    )
    for (dfen, castle, wrongTarget) <- positions do
      val winning = List(castle, "f1a1")
      assert(!JsApi.getLegalTurnTree(dfen, rules).contains(wrongTarget))
      for algorithm <- chess960BotIds.filterNot(_ == "random") do
        val result = JsApi.getBestMove(dfen, js.Dynamic.literal(algorithm = algorithm, rules = rules), registry)
        assertEquals(bestMovePath(dfen, rules, result), winning, algorithm)
      val default = JsApi.getBestMove(dfen, js.Dynamic.literal(rules = rules), registry)
      assertEquals(bestMovePath(dfen, rules, default), winning)

  test("getBestMove: Chess960 returns an empty forced pass and rejects unsupported rules or algorithms"):
    val dfen     = "4k3/8/8/8/8/8/4P3/4K3 w - - 0 1 Q"
    val rules    = js.Dynamic.literal(layout = "chess960")
    val registry = JsApi.builtInBotRegistry()
    val passed   = JsApi.getBestMove(dfen, js.Dynamic.literal(algorithm = "greedy", rules = rules), registry)
    assertEquals(bestMovePath(dfen, rules, passed), Nil)

    val unsupported = List(
      js.Dynamic.literal(algorithm = "monte-carlo", rules = rules),
      js.Dynamic.literal(algorithm = "unregistered", rules = rules),
      js.Dynamic
        .literal(algorithm = "greedy", rules = js.Dynamic.literal(layout = "chess960", rollPolicy = "choice-2x2d6"))
    )
    for options <- unsupported do
      val error = intercept[js.JavaScriptException](JsApi.getBestMove(dfen, options, registry))
      assertEquals(error.exception.asInstanceOf[js.Dynamic].name.asInstanceOf[String], "TypeError")

    val invalid = JsApi.getBestMove("invalid-fen", js.Dynamic.literal(algorithm = "greedy", rules = rules), registry)
    assertEquals(invalid.moves.length.asInstanceOf[Int], 0)
    assertEquals(invalid.score.asInstanceOf[Int], 0)
    assertEquals(invalid.timeTakenMs.asInstanceOf[Int], 0)
    val classical = js.Dynamic.literal(layout = "classical")
    val fallback  =
      JsApi.getBestMove(budgetDfen, js.Dynamic.literal(algorithm = "unregistered", rules = classical), registry)
    assert(bestMovePath(budgetDfen, classical, fallback).nonEmpty)

  test("getAvailableBots: only Chess960-capable bots advertise support in their registry"):
    val builtIns = JsApi.builtInBotRegistry()
    val state    = FenParser.parse(budgetDfen).toOption.get
    val tsv      = s"${OpeningBook.key(state).get}\te7e8q\n"
    val withBook = JsApi.withOpeningBookBot(tsv, "greedy", "book", "Greedy + Book", builtIns).toOption.get
    val custom   = new SearchAlgorithm:
      def findBestMove(state: GameState): Option[ScoredSequence] = None
    val replaced = withBook.withCustomBot(BotInfo("greedy", "Host Greedy", "Custom bot", 4, false), custom)

    def support(registry: BotRegistry): Set[String] =
      JsApi
        .getAvailableBots(registry)
        .toList
        .collect {
          case bot if bot.supportsChess960.asInstanceOf[js.UndefOr[Boolean]].getOrElse(false) =>
            bot.id.asInstanceOf[String]
        }
        .toSet

    assertEquals(support(builtIns), chess960BotIds.toSet)
    assert(JsApi.getAvailableBots(replaced).exists(_.id.asInstanceOf[String] == "book"))
    assertEquals(support(replaced), chess960BotIds.toSet - "greedy")

  test("getLegalTurnTree: after c2c4 only the king capture continues the turn, and it is a leaf") {
    val afterPush = node(JsApi.getLegalTurnTree(kingCaptureDfen)("c2c4"))
    assertEquals(afterPush.keys.toList, List("b3c5"))
    assertEquals(node(afterPush("b3c5")).keys.toList, Nil)
  }

  test("getLegalTurnTree: a king capture ends the turn even while dice remain") {
    assertEquals(node(JsApi.getLegalTurnTree(kingCaptureDfen)("b3c5")).keys.toList, Nil)
  }

  test("getLegalTurnTree: the leaves are exactly the complete legal turns") {
    for dfen <- List(kingCaptureDfen, s"$initialDfen PNB", "4k3/8/8/8/8/8/4P3/4K2R w K - 0 1 PRK") do
      val state    = FenParser.parse(dfen).toOption.get
      val expected = TurnGenerator.generateAllLegalTurnPaths(state).map(_.map(_.toUci)).sortBy(_.mkString(","))
      assertEquals(leafPaths(JsApi.getLegalTurnTree(dfen)).sortBy(_.mkString(",")), expected, dfen)
  }

  test("getLegalTurnTree: the first level is exactly getLegalUciMoves") {
    for dfen <- List(kingCaptureDfen, s"$initialDfen PNB", budgetDfen) do
      assertEquals(JsApi.getLegalTurnTree(dfen).keys.toList.sorted, JsApi.getLegalUciMoves(dfen).toList.sorted, dfen)
  }

  test("getLegalTurnTree: serializes like play-api's MoveTree, children sorted by UCI") {
    assertEquals(
      js.JSON.stringify(JsApi.getLegalTurnTree("4k3/8/8/8/8/8/4P3/4K3 w - - 0 1 PP")),
      """{"e2e3":{"e3e4":{}},"e2e4":{"e4e5":{}}}"""
    )
    assertEquals(
      js.JSON.stringify(JsApi.getLegalTurnTree(budgetDfen)),
      """{"e7e8b":{},"e7e8n":{},"e7e8q":{},"e7e8r":{}}"""
    )
  }

  test("getLegalTurnTree: an empty object for a roll with no legal move and for a dice-less, invalid or null DFEN") {
    assertEquals(js.JSON.stringify(JsApi.getLegalTurnTree("4k3/8/8/8/8/8/4P3/4K3 w - - 0 1 Q")), "{}")
    assertEquals(js.JSON.stringify(JsApi.getLegalTurnTree(initialDfen)), "{}")
    assertEquals(js.JSON.stringify(JsApi.getLegalTurnTree("invalid-fen")), "{}")
    assertEquals(
      js.JSON.stringify(JsApi.getLegalTurnTree(null.asInstanceOf[String])), // scalafix:ok(DisableSyntax.null)
      "{}"
    )
  }

  test("getLegalTurnTree: following the tree with applyMove leaves the dice each action needs") {
    val afterPush = JsApi.applyMove(kingCaptureDfen, "c2", "c4", js.undefined).toOption
    assertEquals(afterPush, Some("8/8/8/2k5/2P5/1N6/8/K7 w - c3 0 1 PN"))
    val afterCapture = afterPush.flatMap(JsApi.applyMove(_, "b3", "c5", js.undefined).toOption)
    assertEquals(afterCapture, Some("8/8/8/2N5/2P5/8/8/K7 w - c3 0 1 P"))
  }

  test("getChess960LegalTurnTree: a rook-targeted castle can precede or follow a pawn move") {
    val dfen = "6k1/8/8/8/8/8/P7/5KR1 w K - 0 1 KRP"
    val tree = JsApi.getChess960LegalTurnTree(dfen)
    assertEquals(js.JSON.stringify(node(tree("f1g1"))), """{"a2a3":{},"a2a4":{}}""")
    assertEquals(js.JSON.stringify(node(node(tree("a2a4"))("f1g1"))), "{}")
    assertEquals(js.JSON.stringify(node(tree("g1g8"))), "{}")
  }

  test("getChess960LegalTurnTree: an empty object for a forced pass, absent roll or invalid DFEN") {
    val board = "6k1/8/8/8/8/8/P7/5KR1 w K - 0 1"
    for dfen <- List(s"$board Q", board, "invalid-fen") do
      assertEquals(js.JSON.stringify(JsApi.getChess960LegalTurnTree(dfen)), "{}", dfen)
  }

  test("applyChess960Turn: applies a castle and pawn move, a forced pass, and a king capture") {
    val board = "6k1/8/8/8/8/8/P7/5KR1 w K - 0 1"
    assertEquals(
      JsApi.applyChess960Turn(s"$board KRP", js.Array("f1g1", "a2a3")).toOption,
      Some("6k1/8/8/8/8/P7/8/5RK1 b - - 0 1")
    )
    assertEquals(
      JsApi.applyChess960Turn("6k1/8/8/8/8/P7/8/5RK1 b - - 0 1 qqq", js.Array[String]()).toOption,
      Some("6k1/8/8/8/8/P7/8/5RK1 w - - 0 2")
    )
    assertEquals(
      JsApi.applyChess960Turn(s"$board KRP", js.Array("g1g8")).toOption,
      Some("6R1/8/8/8/8/8/P7/5K2 w - - 0 1")
    )
  }

  test("applyChess960Turn: rejects invalid inputs and paths that do not complete the turn") {
    val board        = "6k1/8/8/8/8/8/P7/5KR1 w K - 0 1"
    val invalidPaths = List[js.Any](
      js.Array[String](),
      js.Array("f1g1"),
      js.Array("g1g8", "a2a3"),
      js.Array[js.Any]("f1g1", 1),
      js.Dynamic.literal(length = 0),
      js.undefined
    )
    for moves <- invalidPaths do assert(js.isUndefined(JsApi.applyChess960Turn(s"$board KRP", moves)))
    assert(js.isUndefined(JsApi.applyChess960Turn(board, js.Array[String]())))
    assert(js.isUndefined(JsApi.applyChess960Turn(1, js.Array[String]())))
  }

  // --- The dice a legal turn can still spend (#293) ---

  private def played(ucis: String*): js.Array[String] = js.Array(ucis*)

  /** The DFEN's dice field in upper case, the dice the turn has left. */
  private def diceField(dfen: String): String = dfen.split(' ').lift(6).getOrElse("").toUpperCase

  /** `dfen` after the micro-move `uci`, as `applyMove` returns it. */
  private def applied(dfen: String, uci: String): String =
    val promotion: js.UndefOr[String] = if uci.length > 4 then uci.drop(4) else js.undefined
    JsApi.applyMove(dfen, uci.take(2), uci.slice(2, 4), promotion).toOption.getOrElse(fail(s"$uci refused on $dfen"))

  /** For each piece letter, the most dice showing it that one continuation in `subtree` spends, read off the dice field
    * `applyMove` leaves after every micro-move.
    */
  private def mostSpent(dfen: String, subtree: js.Dictionary[js.Any]): Map[Char, Int] =
    subtree.toList.foldLeft(Map.empty[Char, Int]) { case (most, (uci, child)) =>
      val next  = applied(dfen, uci)
      val spent = diceField(dfen).diff(diceField(next))
      val below = mostSpent(next, node(child))
      (spent.toSet ++ below.keySet).foldLeft(most) { (m, letter) =>
        m.updated(letter, math.max(m.getOrElse(letter, 0), spent.count(_ == letter) + below.getOrElse(letter, 0)))
      }
    }

  /** Checks `subtree`, reached from `start` by `path`, and every node below it. */
  private def agreesWithTree(start: String, dfen: String, subtree: js.Dictionary[js.Any], path: List[String]): Unit =
    val most     = mostSpent(dfen, subtree)
    val expected = "PNBRQK".flatMap(letter => letter.toString * most.getOrElse(letter, 0))
    assertEquals(JsApi.getPlayableDice(start, js.Array(path*)).toOption, Some(expected), s"$start after $path")
    subtree.toList.foreach((uci, child) => agreesWithTree(start, applied(dfen, uci), node(child), path :+ uci))

  test("getPlayableDice: the dice the whole turn can spend, not only the next action") {
    // Only a knight can move first, but after b1a3 the rook can go a1b1: the queen die alone is lost.
    assertEquals(JsApi.getPlayableDice(s"$initialDfen QRN").toOption, Some("NR"))
    assertEquals(JsApi.getPlayableDice(s"$initialDfen QRN", played("b1a3")).toOption, Some("R"))
    assertEquals(JsApi.getPlayableDice(s"$initialDfen QRN", played("b1a3", "a1b1")).toOption, Some(""))
    assertEquals(JsApi.getPlayableDice(s"$initialDfen BNQ").toOption, Some("N"))
  }

  test("getPlayableDice: written as the DFEN writes its dice field, in the case of the side to move") {
    assertEquals(
      JsApi.getPlayableDice("rnbqkbnr/pppppppp/8/8/8/8/PPPPPPPP/RNBQKBNR b KQkq - 0 1 qrn").toOption,
      Some("nr")
    )
    // Where every die is playable, the answer is the dice field the engine itself writes for the roll.
    for dfen <- List(s"$initialDfen QPB", "4k3/8/8/8/8/8/8/4K2R w K - 0 1 KR", "4k3/8/8/8/8/8/4P3/4K3 w - - 0 1 PP") do
      val written = FenParser.serialize(FenParser.parse(dfen).toOption.get).split(' ')(6)
      assertEquals(JsApi.getPlayableDice(dfen).toOption, Some(written), dfen)
  }

  test("getPlayableDice: moves that are omitted, undefined, null or empty mean none played") {
    val dfen = s"$initialDfen QRN"
    assertEquals(JsApi.getPlayableDice(dfen, js.undefined).toOption, Some("NR"))
    assertEquals(
      JsApi.getPlayableDice(dfen, null.asInstanceOf[js.Array[String]]).toOption, // scalafix:ok(DisableSyntax.null)
      Some("NR")
    )
    assertEquals(JsApi.getPlayableDice(dfen, played()).toOption, Some("NR"))
  }

  test("getPlayableDice: nothing is playable after a king capture, and before one only the capturing die") {
    assertEquals(JsApi.getPlayableDice(kingCaptureDfen, played("b3c5")).toOption, Some(""))
    assertEquals(JsApi.getPlayableDice(kingCaptureDfen, played("c2c4")).toOption, Some("N"))
    // The DFEN after the capture still carries both pawn dice, so asked afresh they would look playable.
    assertEquals(JsApi.getPlayableDice(applied(kingCaptureDfen, "b3c5")).toOption, Some("PP"))
  }

  test("getPlayableDice: an empty string for a roll with no legal move and for a DFEN without dice") {
    assertEquals(JsApi.getPlayableDice("4k3/8/8/8/8/8/4P3/4K3 w - - 0 1 Q").toOption, Some(""))
    assertEquals(JsApi.getPlayableDice(initialDfen).toOption, Some(""))
  }

  test("getPlayableDice: undefined for an invalid DFEN and for moves that begin no legal turn") {
    assertEquals(JsApi.getPlayableDice("invalid-fen").toOption, None)
    assertEquals(JsApi.getPlayableDice(null.asInstanceOf[String]).toOption, None) // scalafix:ok(DisableSyntax.null)
    // Legal step by step, but a quiet knight move after c2c4 begins no legal turn.
    assertEquals(JsApi.getPlayableDice(kingCaptureDfen, played("c2c4", "b3a5")).toOption, None)
    // No die allows a pawn move.
    assertEquals(JsApi.getPlayableDice(s"$initialDfen BNQ", played("e2e4")).toOption, None)
    // Nothing follows a complete turn.
    assertEquals(JsApi.getPlayableDice(s"$initialDfen BNQ", played("b1a3", "a3b5")).toOption, None)
    assertEquals(JsApi.getPlayableDice(s"$initialDfen BNQ", played("not-a-move")).toOption, None)
    assertEquals(
      JsApi
        .getPlayableDice(s"$initialDfen BNQ", played(null.asInstanceOf[String]))
        .toOption, // scalafix:ok(DisableSyntax.null)
      None
    )
  }

  test("getPlayableDice: undefined, not an exception, when moves is not an array of strings") {
    val dfen = s"$initialDfen QRN"
    // JavaScript can pass any value, and an object or an array with the length of a UCI string is still not a string.
    for element <- List[Any](42, js.undefined, js.Dynamic.literal(length = 4), js.Array("b", "1", "a", "3")) do
      val moves = js.Array[Any](element).asInstanceOf[js.Array[String]]
      assertEquals(JsApi.getPlayableDice(dfen, moves).toOption, None, s"element $element")
    for moves <- List[Any]("b1a3", 42, js.Dynamic.literal(length = 1)) do
      assertEquals(JsApi.getPlayableDice(dfen, moves.asInstanceOf[js.Array[String]]).toOption, None, s"moves $moves")
  }

  test("getPlayableDice: at every node of the turn tree, the dice some continuation below it spends") {
    val choice   = "4k3/8/8/8/8/8/PP2P1P1/QN2KB2 w - - 0 1 PBQ"
    val castling = "4k3/8/8/8/8/8/8/4K2R w K - 0 1 RK"
    for dfen <- List(kingCaptureDfen, choice, castling, s"$initialDfen QRN", budgetDfen) do
      agreesWithTree(dfen, dfen, JsApi.getLegalTurnTree(dfen), Nil)
  }

  test("threatWeight: returns expected threat weight and handles edge cases") {
    // Known critical position: direct queen/bishop attack
    val crit = "8/8/7p/p1p5/k5p1/5K2/n7/5b2 b - - 0 18"
    assertEquals(JsApi.threatWeight(crit, "f3", 1), 91)
    assertEquals(JsApi.threatWeight(crit, "f3", 2), 104)
    assertEquals(JsApi.threatWeight(crit, "f3", 3), 104)
    assertEquals(JsApi.threatWeight(crit, "f3"), 104) // default maxActions = 3

    // Initial position: 0
    assertEquals(JsApi.threatWeight(initialDfen, "e8", 3), 0)

    // Invalid arguments return 0
    assertEquals(JsApi.threatWeight("invalid-dfen", "e8", 3), 0)
    assertEquals(JsApi.threatWeight(initialDfen, "invalid-square", 3), 0)
    assertEquals(JsApi.threatWeight(initialDfen, "e8", 0), 0)
    assertEquals(JsApi.threatWeight(crit, "f3", (-1).asInstanceOf[scala.scalajs.js.Any]), 0)
    assertEquals(JsApi.threatWeight(crit, "f3", 2.5.asInstanceOf[scala.scalajs.js.Any]), 0)
    assertEquals(JsApi.threatWeight(crit, "f3", Double.NaN.asInstanceOf[scala.scalajs.js.Any]), 0)
    assertEquals(JsApi.threatWeight(crit, "f3", Double.PositiveInfinity.asInstanceOf[scala.scalajs.js.Any]), 0)
    assertEquals(JsApi.threatWeight(crit, "f3", "3".asInstanceOf[scala.scalajs.js.Any]), 0)
    assertEquals(
      JsApi.threatWeight(crit, "f3", null.asInstanceOf[scala.scalajs.js.Any]), // scalafix:ok(DisableSyntax.null)
      0
    )
    assertEquals(
      JsApi.threatWeight(null.asInstanceOf[String], "e8", 3), // scalafix:ok(DisableSyntax.null)
      0
    )
  }

  test("configured operations on the same rolled DFEN use the selected castling token"):
    val start     = "k7/8/8/8/8/8/P7/4K2R w K - 0 1 KRP"
    val canonical = js.Dynamic.literal(profile = "dicechesscom", layout = "classical", rollPolicy = "standard")
    val chess960  = js.Dynamic.literal(layout = "chess960")
    val classical = JsApi.getLegalTurnTree(start)
    assertEquals(js.JSON.stringify(JsApi.getLegalTurnTree(start, canonical)), js.JSON.stringify(classical))
    assert(classical.contains("e1g1"))
    assert(!classical.contains("e1h1"))
    assert(JsApi.getLegalTurnTree(start, chess960).contains("e1h1"))
    assert(!JsApi.getLegalTurnTree(start, chess960).contains("e1g1"))
    assertEquals(JsApi.getPlayableDice(start, js.Array("e1h1"), chess960).toOption, Some("P"))
    assertEquals(JsApi.getPlayableDice(start, js.Array("e1g1"), chess960).toOption, None)
    val path = js.Array("e1h1", "a2a4")
    assertEquals(JsApi.applyTurn(start, path, chess960).toOption, JsApi.applyChess960Turn(start, path).toOption)
    assertEquals(
      JsApi.applyTurn(start, js.Array("e1g1", "a2a4"), canonical).toOption,
      Some("k7/8/8/8/P7/8/8/5RK1 b - a3 0 1")
    )
    assertEquals(JsApi.applyTurn(start, js.Array("e1h1"), chess960).toOption, None)

  test("configured whole-turn replay handles castling and en passant across turns"):
    val chess960 = js.Dynamic.literal(layout = "chess960")
    val start    = "k7/8/8/8/1p6/8/P7/6KR w K - 0 1 KRP"
    val castle   = JsApi.applyMove(start, "g1", "h1", js.undefined, chess960).toOption.get
    assertEquals(castle, "k7/8/8/8/1p6/8/P7/5RK1 w - - 1 1 P")
    val pushed = JsApi.applyMove(castle, "a2", "a4", js.undefined, chess960).toOption.get
    val handed = JsApi.endTurn(pushed, chess960).toOption.get
    assertEquals(JsApi.applyTurn(start, js.Array("g1h1", "a2a4"), chess960).toOption, Some(handed))
    assertEquals(
      JsApi.applyTurn(s"$handed p", js.Array("b4a3"), chess960).toOption,
      Some("k7/8/8/8/8/p7/8/5RK1 w - - 0 2")
    )

  test("configured whole-turn replay distinguishes forced pass from no roll and handles a short capture"):
    val end       = "4k3/8/8/8/8/8/4P3/4K3"
    val canonical = js.Dynamic.literal()
    for options <- List(canonical, js.Dynamic.literal(layout = "chess960")) do
      assertEquals(JsApi.applyTurn(s"$end w - - 0 1 Q", js.Array[String](), options).toOption, Some(s"$end b - - 0 1"))
      assertEquals(JsApi.applyTurn(s"$end w - - 0 1", js.Array[String](), options).toOption, None)
      assertEquals(
        JsApi.applyTurn(kingCaptureDfen, js.Array("b3c5"), options).toOption,
        Some("8/8/8/2N5/8/8/2P5/K7 w - - 0 1")
      )
      assertEquals(JsApi.getPlayableDice(kingCaptureDfen, js.Array("b3c5"), options).toOption, Some(""))

  test("roll preparation uses the required number of random faces for each preset"):
    val standard = js.Dynamic.literal()
    val chess960 = js.Dynamic.literal(layout = "chess960")
    val opening  = js.Dynamic.literal(rollPolicy = "opening-pawn")
    val combined = js.Dynamic.literal(layout = "chess960", rollPolicy = "opening-pawn")
    val choice   = js.Dynamic.literal(rollPolicy = "choice-2x2d6")
    for options <- List(standard, chess960) do
      assertEquals(JsApi.requiredRandomDice(true, options).toOption, Some(3))
      assertEquals(JsApi.requiredRandomDice(false, options).toOption, Some(3))
      assertEquals(
        js.JSON.stringify(JsApi.prepareRoll(js.Array(2, 4, 6), true, options)),
        """{"kind":"pool","dice":[2,4,6]}"""
      )
    for options <- List(opening, combined) do
      assertEquals(JsApi.requiredRandomDice(true, options).toOption, Some(2))
      assertEquals(JsApi.requiredRandomDice(false, options).toOption, Some(3))
      assertEquals(
        js.JSON.stringify(JsApi.prepareRoll(js.Array(1, 1), true, options)),
        """{"kind":"pool","dice":[1,1,1]}"""
      )
      assertEquals(
        js.JSON.stringify(JsApi.prepareRoll(js.Array(2, 4, 6), false, options)),
        """{"kind":"pool","dice":[2,4,6]}"""
      )
    assertEquals(JsApi.requiredRandomDice(true, choice).toOption, Some(4))
    assertEquals(JsApi.requiredRandomDice(false, choice).toOption, Some(4))
    assertEquals(JsApi.requiredRandomDice("false").toOption, None)
    assertEquals(
      js.JSON.stringify(JsApi.prepareRoll(js.Array(2, 4, 2, 4), false, choice)),
      """{"kind":"offers","first":[2,4],"second":[2,4]}"""
    )
    assertEquals(JsApi.prepareRoll(js.Array(1, 3.5, 2), false).toOption, None)
    assertEquals(JsApi.prepareRoll(js.Array(0, 1, 2), false).toOption, None)
    assertEquals(JsApi.prepareRoll(js.Array(1, 2), false).toOption, None)

  test("choice replay consumes only the recorded selected pair"):
    val options                       = js.Dynamic.literal(rollPolicy = "choice-2x2d6")
    val board                         = "4k3/8/8/8/8/8/4P3/4K3"
    val offers                        = JsApi.prepareRoll(js.Array(2, 2, 1, 5), false, options).toOption.get
    val restored                      = js.JSON.parse(js.JSON.stringify(offers)).asInstanceOf[js.Dynamic]
    val first                         = restored.first.asInstanceOf[js.Array[Int]].toList
    val second                        = restored.second.asInstanceOf[js.Array[Int]].toList
    def dfen(dice: List[Int]): String =
      val field = dice.map(face => PieceType.fromDice(face).get.asNotation.toUpperCase).mkString
      s"$board w - - 0 1 $field"
    assertEquals(JsApi.applyTurn(dfen(first), js.Array[String](), options).toOption, Some(s"$board b - - 0 1"))
    assertEquals(JsApi.applyTurn(dfen(second), js.Array[String](), options).toOption, None)
    assertEquals(
      JsApi.applyTurn(dfen(second), js.Array("e2e3"), options).toOption,
      Some("4k3/8/8/8/8/4P3/8/4K3 b - - 0 1")
    )
