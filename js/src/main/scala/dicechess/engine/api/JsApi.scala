// SPDX-License-Identifier: AGPL-3.0-only
package dicechess.engine.api

import dicechess.engine.domain.*
import dicechess.engine.movegen.LegalMovesFilter
import dicechess.engine.search.{
  BotInfo,
  BotRegistry,
  Chess960Search,
  ClockState,
  MonteCarloConfig,
  MonteCarloEquity,
  OpeningBookBot,
  OpeningBookParser,
  ScoredSequence,
  SearchAlgorithm,
  TacticianConfig,
  TimeBudgetedSearch,
  TimeManager,
  TimePolicies
}
import scala.util.Random
import scala.scalajs.js
import scala.scalajs.js.annotation.*
import scala.scalajs.js.JSConverters.*

/** JavaScript API for the Dice Chess Engine.
  *
  * This object is exported to JavaScript as `DiceChess`. It provides high-level functions for FEN parsing, move
  * generation, and validation, optimized for UI consumption.
  *
  * Its rules-level functions delegate to [[dicechess.engine.api.RulesOps]], which is also what the rules-only export
  * root (`RulesApi` in `js-rules/`, npm subpath `./rules`) calls. Keep them delegating: inlining a body back here would
  * leave a second copy in the `main` module, and a reference the other way round would pull this object — and with it
  * the whole search package — into the module a rules-only host loads (#222). The legal turn tree delegates to
  * [[dicechess.engine.api.TurnTreeOps]] instead, because it reaches `TurnGenerator`, which `./rules` does not carry.
  */
object JsApi:

  @JSExportTopLevel("getChess960LegalTurnTree")
  def getChess960LegalTurnTree(dfen: String): js.Dictionary[js.Any] = TurnTreeOps.getChess960LegalTurnTree(dfen)

  @JSExportTopLevel("applyChess960Turn")
  def applyChess960Turn(dfen: js.Any, moves: js.Any): js.UndefOr[String] =
    TurnTreeOps.applyChess960Turn(dfen, moves)

  @JSExportTopLevel("applyChess960Castle")
  def applyChess960Castle(dfen: String, rook: String): js.UndefOr[String] = RulesOps.applyChess960Castle(dfen, rook)

  @JSExportTopLevel("chess960StartingDfen")
  def chess960StartingDfen(number: Double): js.UndefOr[String] = RulesOps.chess960StartingDfen(number)

  /** Normalizes Chess960 DFEN castling notation for interchange. */
  @JSExportTopLevel("normalizeChess960Dfen")
  def normalizeChess960Dfen(dfen: String): js.UndefOr[String] = RulesOps.normalizeChess960Dfen(dfen)

  /** Returns all available bots (search algorithms) supported by the engine.
    *
    * @return
    *   An array of bot metadata objects.
    */
  @JSExportTopLevel("getAvailableBots")
  def getAvailableBots(registry: js.UndefOr[BotRegistry] = js.undefined): js.Array[js.Dynamic] =
    val source = registry.getOrElse(BotRegistry.legacySnapshot)
    source.availableBots.map { bot =>
      js.Dynamic.literal(
        id = bot.id,
        name = bot.name,
        description = bot.description,
        difficulty = bot.difficulty,
        isExperimental = bot.isExperimental,
        supportsChess960 = source.getAlgorithm(bot.id).flatMap(Chess960Search.forAlgorithm).nonEmpty
      )
    }.toJSArray

  /** Returns stable ids of all built-in time-management policies, so a host can validate persisted configuration or
    * build a selector without duplicating the engine's policy registry.
    */
  @JSExportTopLevel("getAvailableTimePolicies")
  def getAvailableTimePolicies(): js.Array[String] = TimePolicies.available.map(_.id).toJSArray

  /** Returns all legal moves as an array of UCI strings (e.g., ["e2e4", "e7e8q"]).
    *
    * Useful for pawn promotion logic on the frontend to know exactly which pieces are allowed.
    *
    * @param dfen
    *   The position in DiceChess Forsyth-Edwards Notation (including the dice pool).
    * @return
    *   An array of full UCI move strings.
    */
  @JSExportTopLevel("getLegalUciMoves")
  def getLegalUciMoves(dfen: String): js.Array[String] = RulesOps.getLegalUciMoves(dfen)

  /** Returns every legal turn of the rolled position as a prefix tree of UCI micro-moves.
    *
    * The tree has play-api's `MoveTree` shape: plain nested objects keyed by micro-move, children in UCI order.
    *
    * ```json
    * { "e2e3": { "e3e4": {} }, "e2e4": { "e4e5": {} } }
    * ```
    *
    * A node with no children is a complete legal turn, and every complete legal turn is such a leaf: a turn that takes
    * the king ends there, and every other turn spends the most dice the roll allows (castling counts as two). The first
    * level is exactly [[getLegalUciMoves]]. Deeper levels can be narrower than [[getLegalUciMoves]] asked again after
    * each micro-move, because that call judges the new position in isolation and no longer knows how many dice the
    * whole turn could have used. A client that follows a turn one action at a time should therefore walk this tree.
    *
    * @param dfen
    *   The position in DiceChess Forsyth-Edwards Notation, including the dice pool.
    * @return
    *   The tree of legal turns; an empty object when the roll has no legal move, and for a DFEN without dice or an
    *   invalid one.
    */
  @JSExportTopLevel("getLegalTurnTree")
  def getLegalTurnTree(dfen: String, options: js.UndefOr[js.Any] = js.undefined): js.Dictionary[js.Any] =
    if RulesOptions.resolve(options).isChess960 then TurnTreeOps.getChess960LegalTurnTree(dfen)
    else TurnTreeOps.getLegalTurnTree(dfen)

  /** Returns the dice that a legal turn can still spend once `moves` have been played (#293).
    *
    * A die is playable while at least one legal turn that begins with `moves` spends it after them. A client can dim
    * every other die: none of the turns left can use it, and none will for the rest of the turn.
    *
    * The answer is about the whole turn. In the start position with dice `QRN`, only a knight can move first, yet the
    * rook can move after `b1a3`, so this returns `"NR"`: only the queen die is lost. After `b1a3` it returns `"R"`.
    *
    * Pass the DFEN of the roll, as for [[getLegalTurnTree]], and the micro-moves played since, not the DFEN after them.
    * The Maximum Micro-moves Rule counts the dice the whole turn could use, and a turn that takes the king ends there.
    * Judged afresh, the DFEN after a king capture would still have dice to spend.
    *
    * A client holding the tree needs the call only when the current node has children but no path below it has as many
    * actions as there are dice left. An empty node means no die is playable, and a path as long as the dice left means
    * every one of them is, since each action spends at least one.
    *
    * @param dfen
    *   The rolled position at the start of the turn, in DiceChess Forsyth-Edwards Notation, including the dice pool.
    * @param moves
    *   The UCI micro-moves played so far this turn, a path from the root of [[getLegalTurnTree]]. None when omitted.
    * @return
    *   The playable dice, written as the DFEN dice field writes them: ascending by face, upper case for White and lower
    *   case for Black, a face repeated as often as the most dice showing it that one legal turn spends. `""` when no
    *   legal turn continues: after a complete turn, a king capture included, and for a roll with no legal move or a
    *   DFEN without dice. `undefined` for an invalid DFEN, when `moves` is not an array of UCI strings, and when it is
    *   not the beginning of a legal turn.
    */
  @JSExportTopLevel("getPlayableDice")
  def getPlayableDice(
      dfen: String,
      moves: js.UndefOr[js.Array[String]] = js.undefined,
      options: js.UndefOr[js.Any] = js.undefined
  ): js.UndefOr[String] =
    if RulesOptions.resolve(options).isChess960 then TurnTreeOps.getChess960PlayableDice(dfen, moves)
    else TurnTreeOps.getPlayableDice(dfen, moves)

  /** Returns how many random faces to supply for the active turn. */
  @JSExportTopLevel("requiredRandomDice")
  def requiredRandomDice(firstTurnForPlayer: js.Any, options: js.UndefOr[js.Any] = js.undefined): js.UndefOr[Int] =
    val config = RulesOptions.resolve(options)
    if js.typeOf(firstTurnForPlayer) != "boolean" then js.undefined
    else config.requiredRandomDice(firstTurnForPlayer.asInstanceOf[Boolean])

  /** Builds the active player's pool or ordered offers from caller-supplied random faces. */
  @JSExportTopLevel("prepareRoll")
  def prepareRoll(
      randomFaces: js.Any,
      firstTurnForPlayer: js.Any,
      options: js.UndefOr[js.Any] = js.undefined
  ): js.UndefOr[js.Object] =
    val config = RulesOptions.resolve(options)
    if !js.Array.isArray(randomFaces) || js.typeOf(firstTurnForPlayer) != "boolean" then js.undefined
    else
      val firstTurn = firstTurnForPlayer.asInstanceOf[Boolean]
      val faces     = randomFaces.asInstanceOf[js.Array[js.Any]]
      if faces.length != config.requiredRandomDice(firstTurn) ||
        !faces.iterator.forall(face => js.typeOf(face) == "number" && face.asInstanceOf[Double].isValidInt)
      then js.undefined
      else
        val dice = faces.asInstanceOf[js.Array[Int]].iterator.toList
        config
          .prepareRoll(dice, firstTurn)
          .toOption
          .map:
            case pool: PreparedRoll.Pool =>
              js.Dynamic.literal(kind = "pool", dice = pool.dice.toJSArray)
            case offers: PreparedRoll.Offers =>
              js.Dynamic.literal(kind = "offers", first = offers.first.toJSArray, second = offers.second.toJSArray)
          .orUndefined

  /** Applies an exact complete turn from a rolled DFEN, or returns `undefined` for an invalid path. */
  @JSExportTopLevel("applyTurn")
  def applyTurn(dfen: js.Any, moves: js.Any, options: js.UndefOr[js.Any] = js.undefined): js.UndefOr[String] =
    TurnTreeOps.applyTurn(dfen, moves, RulesOptions.resolve(options))

  /** Returns the weight (0–216) of the ordered rolls that allow the active color to capture the king on `targetSquare`
    * within up to `maxActions` (1, 2, or 3, default 3).
    *
    * @param dfen
    *   The starting board state in DiceChess Forsyth-Edwards Notation before the roll.
    * @param targetSquare
    *   The algebraic notation of the target king square (e.g. "d2").
    * @param maxActions
    *   Search depth bound in actions (1, 2, or 3, default 3).
    * @return
    *   Total weight of ordered rolls out of 216.
    */
  @JSExportTopLevel("threatWeight")
  def threatWeight(dfen: String, targetSquare: String, maxActions: js.UndefOr[js.Any] = js.undefined): Int =
    KingThreatOps.threatWeight(dfen, targetSquare, maxActions)

  /** Counts the number of leaf nodes at a given depth for a DFEN position.
    *
    * If the DFEN does not contain a dice pool, standard chess move generation is used.
    *
    * @param dfen
    *   The position in DFEN notation.
    * @param depth
    *   Search depth (0 or greater).
    * @return
    *   Total number of leaf nodes as a Double.
    */
  @JSExportTopLevel("perft")
  def perft(dfen: String, depth: Int): Double = RulesOps.perft(dfen, depth)

  /** Generates pseudo-legal moves for the active color and current dice pool.
    *
    * If no dice pool is present in the DFEN, generates all pseudo-legal moves for all piece types.
    *
    * @param dfen
    *   The position in DFEN notation.
    * @return
    *   An array of UCI move strings.
    */
  @JSExportTopLevel("generateMoves")
  def generateMoves(dfen: String): js.Array[String] = RulesOps.generateMoves(dfen)

  /** Executes [[dicechess.engine.movegen.MoveGenerator.generateMoves]] in a tight loop for benchmarking, isolating the
    * hot path from repeated FEN parsing.
    *
    * @param dfen
    *   The position in DFEN notation.
    * @param iterations
    *   Number of iterations to run.
    * @return
    *   Total move count generated across all iterations.
    */
  @JSExportTopLevel("benchGenerateMoves")
  def benchGenerateMoves(dfen: String, iterations: Int): Double =
    if Option(dfen).isEmpty || iterations <= 0 then 0.0
    else
      FenParser.parse(dfen) match
        case Left(_)      => 0.0
        case Right(state) =>
          val useAll     = state.dicePool.isEmpty
          var totalMoves = 0L
          var i          = 0
          while i < iterations do
            val moves =
              if useAll then dicechess.engine.movegen.MoveGenerator.generateAllMoves(state)
              else dicechess.engine.movegen.MoveGenerator.generateMoves(state)
            totalMoves += moves.length.toLong
            i += 1
          totalMoves.toDouble

  /** Executes [[dicechess.engine.movegen.LegalMovesFilter.filterMaximalMoves]] in a tight loop for benchmarking,
    * isolating the hot path from repeated FEN parsing.
    *
    * @param dfen
    *   The position in DFEN notation.
    * @param iterations
    *   Number of iterations to run.
    * @return
    *   Total move count generated across all iterations.
    */
  @JSExportTopLevel("benchFilterMaximalMoves")
  def benchFilterMaximalMoves(dfen: String, iterations: Int): Double =
    if Option(dfen).isEmpty || iterations <= 0 then 0.0
    else
      FenParser.parse(dfen) match
        case Left(_)      => 0.0
        case Right(state) =>
          var totalMoves = 0L
          var i          = 0
          while i < iterations do
            val moves = LegalMovesFilter.filterMaximalMoves(state)
            totalMoves += moves.length.toLong
            i += 1
          totalMoves.toDouble

  /** Returns the piece type associated with a dice roll.
    *
    * @param dice
    *   The dice roll (1-6).
    * @return
    *   The piece notation (p, n, b, r, q, k) or null if invalid.
    */
  @JSExportTopLevel("getPieceFromDice")
  def getPieceFromDice(dice: Int): String | Null = RulesOps.getPieceFromDice(dice)

  /** Starts an independent bot registry with the engine's built-in bots. */
  @JSExportTopLevel("builtInBotRegistry")
  def builtInBotRegistry(): BotRegistry = BotRegistry.builtIns

  /** Derives a registry without the given bot id. */
  @JSExportTopLevel("withoutBot")
  def withoutBot(id: String, registry: js.UndefOr[BotRegistry] = js.undefined): BotRegistry =
    registry.getOrElse(BotRegistry.builtIns).withoutBot(id)

  /** Derives a registry with an opening-book decorator. An invalid TSV or missing base bot yields undefined. */
  @JSExportTopLevel("withOpeningBookBot")
  def withOpeningBookBot(
      tsvString: String,
      baseBotId: String,
      newBotId: String,
      newBotName: String,
      registry: js.UndefOr[BotRegistry] = js.undefined
  ): js.UndefOr[BotRegistry] =
    val source = registry.getOrElse(BotRegistry.builtIns)
    openingBookEntry(source, tsvString, baseBotId, newBotId, newBotName)
      .map(entry => source.withCustomBot(entry.info, entry.algorithm))
      .orUndefined

  /** Adds a configured Tactician to a derived registry. Invalid settings or an occupied id yield undefined. */
  @JSExportTopLevel("withTacticianBot")
  def withTacticianBot(
      config: js.Dynamic,
      newBotId: String,
      newBotName: String,
      registry: js.UndefOr[BotRegistry] = js.undefined
  ): js.UndefOr[BotRegistry] =
    val source = registry.getOrElse(BotRegistry.builtIns)
    tacticianConfig(config).flatMap(source.withTacticianBot(_, newBotId, newBotName)).orUndefined

  /** Registers an opening-book decorator for calls that omit a registry. */
  @deprecated("Use withOpeningBookBot and pass the resulting registry to bot calls.", "0.19.1")
  @JSExportTopLevel("registerOpeningBookBot")
  def registerOpeningBookBot(
      tsvString: String,
      baseBotId: String,
      newBotId: String,
      newBotName: String
  ): Boolean =
    openingBookEntry(BotRegistry.legacySnapshot, tsvString, baseBotId, newBotId, newBotName).exists { entry =>
      BotRegistry.registerCustomBot(entry.info, entry.algorithm)
      true
    }

  /** Registers a configured Tactician for calls that omit a registry. */
  @deprecated("Use withTacticianBot and pass the resulting registry to bot calls.", "0.19.1")
  @JSExportTopLevel("registerTacticianBot")
  def registerTacticianBot(config: js.Dynamic, newBotId: String, newBotName: String): Boolean =
    tacticianConfig(config).exists(profile => BotRegistry.registerTacticianBot(profile, newBotId, newBotName).isDefined)

  private def openingBookEntry(
      registry: BotRegistry,
      tsvString: String,
      baseBotId: String,
      newBotId: String,
      newBotName: String
  ): Option[BotRegistry.Entry] =
    for
      tsv  <- Option(tsvString)
      id   <- Option(newBotId)
      name <- Option(newBotName)
      base <- registry.getBot(baseBotId)
      book <- OpeningBookParser.parse(tsv).toOption
    yield BotRegistry.Entry(
      BotInfo(id, name, s"Opening-book bot decorating '$baseBotId'.", base.info.difficulty, isExperimental = true),
      OpeningBookBot.decorate(base.algorithm, book)
    )

  private def tacticianConfig(config: js.Dynamic): Option[TacticianConfig] =
    Option(config.asInstanceOf[AnyRef])
      .filter(_ => js.typeOf(config) == "object" && !js.Array.isArray(config))
      .flatMap { _ =>
        def integer(key: String): Option[Int] =
          numField(config, key).filter(n => n >= 0 && n <= Int.MaxValue && n == math.floor(n)).map(_.toInt)
        for
          limit   <- integer("candidateLimit").filter(_ > 0)
          attack  <- integer("kingThreatCp")
          danger  <- integer("kingDangerCp")
          hanging <- numField(config, "hangingWeight").filter(_ >= 0)
        yield TacticianConfig(limit, attack, danger, hanging)
      }

  /** Web Worker transport + rollout-granularity slack subtracted from the time-managed budget (see
    * [[dicechess.engine.search.TimeManager.budgetMs]]). The engine runs inside a worker, so a `postMessage` round-trip
    * plus one uninterruptible rollout can push the realised think time past the deadline; this margin keeps that
    * overrun off the game clock.
    */
  private val WorkerOverheadBufferMs: Long = 150L

  /** Upper bound on a budget (ms) before converting it to a nanosecond deadline, so `budgetMs * 1_000_000` cannot
    * overflow `Long`. Unreachable for any realistic clock (it is ~292 years); a pure guard against absurd input.
    */
  private val MaxDeadlineBudgetMs: Long = Long.MaxValue / 1_000_000L

  /** Computes the best sequence of micro-moves for the given position.
    *
    * @param dfen
    *   The position in DiceChess Forsyth-Edwards Notation.
    * @param options
    *   Optional configuration. `rules.layout = "chess960"` selects rook-targeted castling and is supported by Random,
    *   Checkmate-aware, Greedy, and Aggressive. An unsupported Chess960 algorithm throws `TypeError`. Two ways to bound
    *   a time-budgeted bot (a [[dicechess.engine.search.TimeBudgetedSearch]] such as Monte-Carlo); other algorithms
    *   ignore both:
    *   ```json
    *   { "algorithm": "monte-carlo", "clock": { "remainingMs": 600000, "incrementMs": 10000 } }
    *   ```
    *   - `clock` (preferred): the live game clock; the engine derives the per-turn budget via
    *     [[dicechess.engine.search.TimeManager]], handling sudden-death and Fischer increment. Fields: `remainingMs`
    *     (required), `incrementMs` (default 0), `moveNumber` (default: the DFEN full-move), and an optional explicit
    *     `movesToGo`. Optional `timePolicy` selects a built-in policy by id; an absent or unknown id uses
    *     [[dicechess.engine.search.TimePolicies.default]].
    *   - `timeBudgetMs` (advanced override): a precomputed per-move budget in ms, bypassing time management. Used by
    *     tests and arena tuning; ignored when `clock` is present.
    * @return
    *   An object with `moves`, `score`, `timeTakenMs`, and `budgetMs` (the time-managed allocation actually used, or 0
    *   when the search was unbounded).
    */
  @JSExportTopLevel("getBestMove")
  def getBestMove(
      dfen: String,
      options: js.UndefOr[js.Dynamic] = js.undefined,
      registry: js.UndefOr[BotRegistry] = js.undefined
  ): js.Dynamic =
    if botRules(options).isChess960 then
      val strategy = chess960Bot(options, registry)
      Option(dfen).flatMap(Chess960Dfen.parse(_).toOption) match
        case None           => bestMoveResult(None, 0)
        case Some(position) =>
          val start  = System.currentTimeMillis()
          val scored = strategy.findBestMove(position, new Random())
          bestMoveResult(scored, (System.currentTimeMillis() - start).toInt)
    else classicalBestMove(dfen, options, registry)

  private def classicalBestMove(
      dfen: String,
      options: js.UndefOr[js.Dynamic],
      registry: js.UndefOr[BotRegistry]
  ): js.Dynamic =
    classicalBotPosition(dfen, options, registry) match
      case None                      => bestMoveResult(None, 0)
      case Some((state, searchAlgo)) =>
        val start    = System.currentTimeMillis()
        val budgetMs = searchAlgo match
          case _: TimeBudgetedSearch =>
            clockOption(options, state.fullMoveNumber)
              .map(clock => timeManagerOption(options).budgetMs(clock, WorkerOverheadBufferMs))
              .orElse(intOption(options, "timeBudgetMs").filter(_ > 0).map(_.toLong))
              .getOrElse(0L)
          case _ => 0L

        val scored = searchAlgo match
          case tb: TimeBudgetedSearch if budgetMs > 0 =>
            val deadlineNanos = System.nanoTime() + math.min(budgetMs, MaxDeadlineBudgetMs) * 1_000_000L
            tb.findBestMove(state, deadlineNanos, new Random())
          case _ =>
            searchAlgo.findBestMove(state)

        bestMoveResult(scored, (System.currentTimeMillis() - start).toInt, budgetMs)

  private def bestMoveResult(scored: Option[ScoredSequence], timeTakenMs: Int, budgetMs: Long = 0L): js.Dynamic =
    val moves = scored.toList
      .flatMap(_.moves)
      .map { move =>
        js.Dynamic.literal(
          from = move.fromSquare.toNotation,
          to = move.toSquare.toNotation,
          promotion = move.promotionPieceType.map(_.asNotation).orUndefined
        )
      }
      .toJSArray
    js.Dynamic.literal(
      moves = moves,
      score = scored.fold(0)(_.score),
      timeTakenMs = timeTakenMs,
      budgetMs = math.min(budgetMs, Int.MaxValue.toLong).toInt
    )

  /** Applies a move to the given DFEN and returns the resulting state.
    *
    * The result keeps the dice the move did not spend, so a turn can be played one micro-move at a time; castling
    * spends the king and the rook die. A move that no die in the pool allows is refused like a pseudo-illegal one, and
    * a position without dice accepts any pseudo-legal move; that includes the position returned once the last die is
    * spent, because DFEN cannot tell spent dice from dice not yet rolled. Up to 0.12.3 the pool was emptied after every
    * move and the dice were not checked (#279).
    *
    * @param dfen
    *   The starting board state in DiceChess Forsyth-Edwards Notation (DFEN).
    * @param from
    *   The algebraic notation of the starting square.
    * @param to
    *   The algebraic notation of the target square.
    * @param promotion
    *   The optional piece type to promote to (e.g. "q").
    * @return
    *   The updated DFEN string after applying the move, or `undefined` if the move is pseudo-illegal or no die allows
    *   it.
    */
  @JSExportTopLevel("applyMove")
  def applyMove(
      dfen: String,
      from: String,
      to: String,
      promotion: js.UndefOr[String],
      options: js.UndefOr[js.Any] = js.undefined
  ): js.UndefOr[String] =
    RulesOps.applyMove(dfen, from, to, promotion, options)

  /** Explicitly ends the current turn to mark a clear boundary between players in a multi-micro-move sequence.
    *
    * Frontend consumers should call this when a player has exhausted their dice or finished their sequence. This
    * function guarantees the game state is correctly finalized for the next player by cleaning up stale en-passant
    * targets from the previous turn, clearing the dice pool, and advancing the turn markers (color toggle, move
    * counts). It serves as the single entrypoint for advancing the DFEN state between player turns.
    *
    * @param dfen
    *   The current board state in DiceChess Forsyth-Edwards Notation.
    * @return
    *   The updated DFEN string finalized for the next player, or `undefined` if invalid.
    */
  @JSExportTopLevel("endTurn")
  def endTurn(dfen: String, options: js.UndefOr[js.Any] = js.undefined): js.UndefOr[String] =
    RulesOps.endTurn(dfen, options)

  /** Determines whether the bot should offer a double before its dice roll.
    */
  @JSExportTopLevel("shouldBotOfferDouble")
  def shouldBotOfferDouble(
      dfen: String,
      currentStake: Int,
      options: js.UndefOr[js.Dynamic] = js.undefined,
      registry: js.UndefOr[BotRegistry] = js.undefined
  ): Boolean =
    botPosition(dfen, options, registry).exists { case (state, algorithm) =>
      algorithm.shouldOfferDouble(state, currentStake)
    }

  /** Determines whether the bot should accept (Take) or decline (Drop) a double from the opponent.
    */
  @JSExportTopLevel("shouldBotAcceptDouble")
  def shouldBotAcceptDouble(
      dfen: String,
      currentStake: Int,
      options: js.UndefOr[js.Dynamic] = js.undefined,
      registry: js.UndefOr[BotRegistry] = js.undefined
  ): Boolean =
    botPosition(dfen, options, registry).exists { case (state, algorithm) =>
      algorithm.shouldAcceptDouble(state, currentStake)
    }

  /** Determines whether the bot should offer a draw.
    */
  @JSExportTopLevel("shouldBotOfferDraw")
  def shouldBotOfferDraw(
      dfen: String,
      options: js.UndefOr[js.Dynamic] = js.undefined,
      registry: js.UndefOr[BotRegistry] = js.undefined
  ): Boolean =
    botPosition(dfen, options, registry).exists { case (state, algorithm) =>
      algorithm.shouldOfferDraw(state)
    }

  /** Determines whether the bot should accept a draw offered by the opponent.
    */
  @JSExportTopLevel("shouldBotAcceptDraw")
  def shouldBotAcceptDraw(
      dfen: String,
      options: js.UndefOr[js.Dynamic] = js.undefined,
      registry: js.UndefOr[BotRegistry] = js.undefined
  ): Boolean =
    botPosition(dfen, options, registry).exists { case (state, algorithm) =>
      algorithm.shouldAcceptDraw(state)
    }

  /** Estimates pre-roll equity for `dfen` with a Rao-Blackwellized Monte-Carlo rollout.
    *
    * Designed for **progressive / anytime** client use: call repeatedly in batches (varying `seed`) and pool the
    * per-batch results in JS — each call returns the `rollouts` count and `standardError` needed to combine batches, so
    * the browser can show a quick estimate and keep tightening it off the main thread without loading the backend.
    *
    * @param dfen
    *   the position in DFEN.
    * @param options
    *   optional `{ rollouts?, maxPlies?, seed? }`. `seed` makes a batch deterministic (omit for a fresh source).
    * @return
    *   `{ whiteWin, blackWin, undecided, rollouts, standardError, varianceReductionVsVanilla }`; a neutral
    *   `undecided = 1` result for an invalid DFEN.
    */
  @JSExportTopLevel("estimateEquity")
  def estimateEquity(dfen: String, options: js.UndefOr[js.Dynamic]): js.Dynamic =
    if Option(dfen).isEmpty then equityFallback
    else
      FenParser.parse(dfen) match
        case Left(_)      => equityFallback
        case Right(state) =>
          val config = MonteCarloConfig(
            rollouts = intOption(options, "rollouts").getOrElse(DefaultEquityRollouts),
            maxPlies = intOption(options, "maxPlies").getOrElse(DefaultEquityMaxPlies)
          )
          val rng = intOption(options, "seed").map(s => new Random(s.toLong)).getOrElse(new Random())
          val est = MonteCarloEquity.estimate(state, config, rng)
          js.Dynamic.literal(
            whiteWin = est.whiteWin,
            blackWin = est.blackWin,
            undecided = est.undecided,
            rollouts = est.rollouts,
            standardError = est.standardError,
            varianceReductionVsVanilla = est.varianceReductionVsVanilla
          )

  /** Returns the canonical key of `dfen` — the DFEN of the position's symmetry-class representative, shared by all
    * symmetry-equivalent positions. Useful as a cache key (e.g. for client-side equity estimates).
    *
    * @return
    *   the canonical DFEN, or `undefined` for an invalid DFEN.
    */
  @JSExportTopLevel("canonicalKey")
  def canonicalKey(dfen: String): js.UndefOr[String] = RulesOps.canonicalKey(dfen)

  private val DefaultEquityRollouts = 200
  private val DefaultEquityMaxPlies = 60

  private val equityFallback: js.Dynamic =
    js.Dynamic.literal(
      whiteWin = 0.0,
      blackWin = 0.0,
      undecided = 1.0,
      rollouts = 0,
      standardError = 0.0,
      varianceReductionVsVanilla = 0.0
    )

  private def intOption(options: js.UndefOr[js.Dynamic], key: String): Option[Int] =
    options.toOption
      .filter(Option(_).isDefined)
      .flatMap { opt =>
        val v = opt.selectDynamic(key)
        if scala.scalajs.js.typeOf(v) == "number" then Some(v.asInstanceOf[Double].toInt)
        else None
      }

  private def stringOption(options: js.UndefOr[js.Dynamic], key: String): Option[String] =
    options.toOption
      .filter(Option(_).isDefined)
      .flatMap { opt =>
        val v = opt.selectDynamic(key)
        if scala.scalajs.js.typeOf(v) == "string" then Some(v.asInstanceOf[String])
        else None
      }

  private def timeManagerOption(options: js.UndefOr[js.Dynamic]): TimeManager =
    stringOption(options, "timePolicy")
      .flatMap(TimePolicies.get)
      .map(TimeManager(_))
      .getOrElse(TimeManager.default)

  /** Reads a finite numeric field from a JS object as a [[Double]], or `None` when absent, not a number, or non-finite.
    *
    * `NaN` and `±Infinity` are JS numbers, so they are rejected explicitly here to keep them out of [[ClockState]] and
    * the deadline arithmetic (an `Infinity` clock would otherwise overflow the nanosecond deadline).
    */
  private def numField(obj: js.Dynamic, key: String): Option[Double] =
    val v = obj.selectDynamic(key)
    if scala.scalajs.js.typeOf(v) == "number" then
      val d = v.asInstanceOf[Double]
      if d.isNaN || d.isInfinite then None else Some(d)
    else None

  /** Reads an optional `clock` object from the options into a [[dicechess.engine.search.ClockState]].
    *
    * Returns `None` unless `clock` is a non-null object carrying a numeric `remainingMs`. `moveNumber` defaults to the
    * position's full-move number so the caller need not duplicate it.
    */
  private def clockOption(options: js.UndefOr[js.Dynamic], fallbackMoveNumber: Int): Option[ClockState] =
    options.toOption
      .filter(Option(_).isDefined)
      .flatMap { opt =>
        val clk = opt.selectDynamic("clock")
        // typeof null is "object", so guard the null case via Option(...) before reading any field.
        Option(clk.asInstanceOf[AnyRef])
          .filter(_ => scala.scalajs.js.typeOf(clk) == "object")
          .map(_ => clk)
      }
      .flatMap { clk =>
        numField(clk, "remainingMs").map { remaining =>
          ClockState(
            remainingMs = math.max(0L, remaining.toLong),
            incrementMs = math.max(0L, numField(clk, "incrementMs").map(_.toLong).getOrElse(0L)),
            moveNumber = numField(clk, "moveNumber").map(_.toInt).getOrElse(fallbackMoveNumber),
            movesToGo = numField(clk, "movesToGo").map(_.toInt)
          )
        }
      }

  private def botPosition(
      dfen: String,
      options: js.UndefOr[js.Dynamic],
      registry: js.UndefOr[BotRegistry]
  ): Option[(GameState, SearchAlgorithm)] =
    if botRules(options).isChess960 then
      val strategy = chess960Bot(options, registry)
      Option(dfen).flatMap(Chess960Dfen.parse(_).toOption).map(position => (position.position, strategy.algorithm))
    else classicalBotPosition(dfen, options, registry)

  private def classicalBotPosition(
      dfen: String,
      options: js.UndefOr[js.Dynamic],
      registry: js.UndefOr[BotRegistry]
  ): Option[(GameState, SearchAlgorithm)] =
    val id        = stringOption(options, "algorithm").getOrElse("greedy")
    val algorithm = registry.toOption match
      case Some(source) => source.getAlgorithm(id).orElse(source.getAlgorithm("greedy"))
      case None         => Some(BotRegistry.legacySnapshot.getAlgorithm(id).getOrElse(BotRegistry.defaultAlgorithm))
    for
      fen   <- Option(dfen)
      state <- FenParser.parse(fen).toOption
      bot   <- algorithm
    yield (state, bot)

  private def botRules(options: js.UndefOr[js.Dynamic]): RulesConfig =
    RulesOptions.resolve(options.toOption.flatMap(Option(_)).map(_.selectDynamic("rules"): js.Any).orUndefined)

  private def chess960Bot(options: js.UndefOr[js.Dynamic], registry: js.UndefOr[BotRegistry]): Chess960Search =
    val id = stringOption(options, "algorithm").getOrElse("greedy")
    registry
      .getOrElse(BotRegistry.legacySnapshot)
      .getAlgorithm(id)
      .flatMap(Chess960Search.forAlgorithm)
      .getOrElse(js.special.`throw`(new js.TypeError(s"Bot '$id' does not support Chess960")))

/** A JavaScript object exposes its methods to consumers on both the JS and Wasm backends. */
@JSExportTopLevel("DiceChess")
object DiceChessExport extends js.Object:
  // The historical Chess960 helpers are standalone module exports.
  export JsApi.{
    applyChess960Castle as _,
    applyChess960Turn as _,
    chess960StartingDfen as _,
    getChess960LegalTurnTree as _,
    normalizeChess960Dfen as _,
    *
  }
