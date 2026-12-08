// SPDX-License-Identifier: AGPL-3.0-only
package dicechess.engine.search

import dicechess.engine.domain.*
import scala.util.Random

/** One-turn strategies can use the existing evaluators on the resulting board. The Chess960 turn generator owns
  * castling legality and execution, including a stationary king and an inner eligible rook.
  */
private[engine] enum Chess960Search(val algorithm: SearchAlgorithm):
  case Uniform        extends Chess960Search(RandomSearch)
  case CheckmateAware extends Chess960Search(CheckmateAwareSearch)
  case Greedy         extends Chess960Search(GreedySearch)
  case Aggressive     extends Chess960Search(AggressiveSearch)

  def findBestMove(position: Chess960Dfen, random: Random): Option[ScoredSequence] =
    if !position.hasBothKings then None
    else
      Chess960TurnGenerator.pathsWithCastling(position) match
        case None        => algorithm.findBestMove(position.position, random)
        case Some(paths) => select(position, paths, random)

  private def select(position: Chess960Dfen, paths: List[List[Move]], random: Random): Option[ScoredSequence] =
    this match
      case Uniform        => scorePath(position, paths(random.nextInt(paths.size)), Evaluator.evaluateMaterial)
      case CheckmateAware =>
        best(paths.flatMap(scorePath(position, _, Evaluator.evaluateKingSafety)), random, winsByLength = false)
          .map(result => if isWin(result) then result else result.copy(score = 0))
      case Greedy =>
        best(paths.flatMap(scorePath(position, _, Evaluator.evaluateMaterial)), random, winsByLength = true)
      case Aggressive =>
        best(paths.flatMap(scorePath(position, _, Evaluator.evaluateAggressive)), random, winsByLength = true)

  private def isWin(result: ScoredSequence): Boolean = result.score == SearchScoring.TerminalWinScore

  private def scorePath(
      position: Chess960Dfen,
      path: List[Move],
      evaluate: (GameState, Color) => Int
  ): Option[ScoredSequence] =
    Chess960TurnGenerator
      .replay(position, path)
      .toOption
      .map: end =>
        val score =
          if end.hasBothKings then evaluate(end.position.endTurn(), position.position.activeColor)
          else SearchScoring.TerminalWinScore
        ScoredSequence(path, score)

  private def best(
      candidates: List[ScoredSequence],
      random: Random,
      winsByLength: Boolean
  ): Option[ScoredSequence] =
    def rank(candidate: ScoredSequence): (Int, Int) =
      (candidate.score, if winsByLength && isWin(candidate) then -candidate.moves.length else 0)
    candidates
      .maxByOption(rank)
      .map: highest =>
        val tied = candidates.filter(rank(_) == rank(highest))
        tied(random.nextInt(tied.length))

private[engine] object Chess960Search:
  def forAlgorithm(algorithm: SearchAlgorithm): Option[Chess960Search] =
    algorithm match
      case RandomSearch         => Some(Chess960Search.Uniform)
      case CheckmateAwareSearch => Some(Chess960Search.CheckmateAware)
      case GreedySearch         => Some(Chess960Search.Greedy)
      case AggressiveSearch     => Some(Chess960Search.Aggressive)
      case _                    => None
