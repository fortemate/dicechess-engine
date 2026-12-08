// SPDX-License-Identifier: AGPL-3.0-only
package dicechess.engine.search

import dicechess.engine.domain.Chess960Dfen
import munit.FunSuite
import scala.util.Random

class Chess960SearchSuite extends FunSuite:
  private def parse(dfen: String): Chess960Dfen = Chess960Dfen.parse(dfen).fold(fail(_), identity)

  private def completedPosition(dfen: String, path: List[String]): Chess960Dfen =
    parse(Chess960TurnGenerator.applyTurn(dfen, path).fold(fail(_), identity))

  test("the four starter bots play complete legal turns and score the resulting board when a castle is available"):
    val dfen     = "k7/8/8/8/8/8/P7/6KR w K - 0 1 PRK"
    val position = parse(dfen)
    val color    = position.position.activeColor
    val legal    = Chess960TurnGenerator.legalPaths(position)
    assert(legal.exists(_.contains("g1h1")))

    for strategy <- Chess960Search.values do
      val result = strategy.findBestMove(position, new Random(11L)).getOrElse(fail(strategy.toString))
      val path   = result.moves.map(_.toUci)
      assert(legal.contains(path), strategy.toString)
      val end      = completedPosition(dfen, path).position
      val expected = strategy match
        case Chess960Search.Uniform | Chess960Search.Greedy => Evaluator.evaluateMaterial(end, color)
        case Chess960Search.Aggressive                      => Evaluator.evaluateAggressive(end, color)
        case Chess960Search.CheckmateAware                  =>
          val bestSafety =
            legal.iterator.map(p => Evaluator.evaluateKingSafety(completedPosition(dfen, p).position, color)).max
          assertEquals(Evaluator.evaluateKingSafety(end, color), bestSafety)
          0
      assertEquals(result.score, expected, strategy.toString)

  test("scoring bots find a castle-assisted king capture, and greedy and aggressive prefer an immediate win"):
    val castleWin = parse("8/8/8/8/8/8/5PPP/k5KR w K - 0 1 KRR")
    for strategy <- List(Chess960Search.CheckmateAware, Chess960Search.Greedy, Chess960Search.Aggressive) do
      val result = strategy.findBestMove(castleWin, new Random(11L)).getOrElse(fail(strategy.toString))
      assertEquals(result.moves.map(_.toUci), List("g1h1", "f1a1"), strategy.toString)
      assertEquals(result.score, SearchScoring.TerminalWinScore)

    val quickWin = parse("6k1/8/8/8/8/8/P7/5KR1 w K - 0 1 KRP")
    val paths    = Chess960TurnGenerator.legalPaths(quickWin)
    assert(paths.exists(_.contains("f1g1")))
    assert(paths.contains(List("a2a4", "g1g8")))
    for strategy <- List(Chess960Search.Greedy, Chess960Search.Aggressive) do
      val result = strategy.findBestMove(quickWin, new Random(11L)).getOrElse(fail(strategy.toString))
      assertEquals(result.moves.map(_.toUci), List("g1g8"), strategy.toString)
      assertEquals(result.score, SearchScoring.TerminalWinScore)

  test("a roll without a Chess960 castle uses the existing strategy with exactly the supplied random seed"):
    val position = parse("k7/8/8/8/8/8/P7/6KR w K - 0 1 PNN")
    assertEquals(Chess960TurnGenerator.pathsWithCastling(position), None)
    for strategy <- Chess960Search.values do
      assertEquals(
        strategy.findBestMove(position, new Random(11L)),
        strategy.algorithm.findBestMove(position.position, new Random(11L)),
        strategy.toString
      )

  test("all Chess960 starter bots return no move for a forced pass or an ended game"):
    val pass  = parse("4k3/8/8/8/8/8/4P3/4K3 w - - 0 1 Q")
    val ended = parse("8/8/8/8/8/8/4P3/4K3 w - - 0 1 P")
    for strategy <- Chess960Search.values do
      assertEquals(strategy.findBestMove(pass, new Random(11L)), None, strategy.toString)
      assertEquals(strategy.findBestMove(ended, new Random(11L)), None, strategy.toString)

  test("only the four starter algorithms in the built-in registry support Chess960"):
    val registry  = BotRegistry.builtIns
    val supported = registry.availableBots.collect {
      case bot if registry.getAlgorithm(bot.id).flatMap(Chess960Search.forAlgorithm).isDefined => bot.id
    }.toSet
    assertEquals(supported, Set("random", "checkmate-aware", "greedy", "aggressive"))
