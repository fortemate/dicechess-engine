// SPDX-License-Identifier: AGPL-3.0-only
package dicechess.engine.bench

import dicechess.engine.search.{
  BotInfo,
  ExpectimaxConfig,
  OnnxEvalSearch,
  OnnxExpectimaxSearch,
  OnnxSearchOptions,
  SearchAlgorithm
}

/** Makes an ONNX model playable by the arena.
  *
  * Builds the ONNX-backed search algorithm and its [[BotInfo]] metadata. Callers create an immutable [[BotRegistry]]
  * via `BotRegistry.builtIns.withCustomBot(info, algorithm)` and pass it to [[BotMatchRunner.runArena]] or
  * [[BotMatchRunner.runTimedMatch]], so the bot is scoped to a single arena run without mutating process-wide state.
  *
  * Both search depths live here because the arena needs whichever one the bot under discussion actually runs:
  * `dicechess-house-bots` picks between them with `ORACLE_SEARCH`, and an expensive evaluator that is only viable at
  * one ply cannot be reproduced by a 2-ply-only harness.
  *
  * The bot owns a native onnxruntime session. Callers must close the algorithm directly (e.g. via [[scala.util.Using]])
  * when the run finishes, since the immutable registry does not manage its lifecycle (#589).
  */
private[bench] object OnnxArenaBot:

  /** Specification for an ONNX model asset and its feature extractor identifier.
    *
    * @param path
    *   file system path to the serialized ONNX model
    * @param featureSet
    *   identifier of the feature extractor used by the model
    */
  final case class ModelSpec(path: String, featureSet: String)

  /** Builds an ONNX bot and its metadata.
    *
    * @param id
    *   registry identifier for the custom bot
    * @param model
    *   model specification (path and feature set)
    * @param searchKind
    *   one-ply or expectimax lookahead
    * @param config
    *   expectimax configuration; unused at one ply, where there is no candidate pre-ranking to limit. Callers that
    *   expose a `--candidate-limit` flag should reject it for one ply rather than let it be silently dropped here.
    * @param difficulty
    *   registry presentation metadata only — the arena never reads it when running a match.
    * @param description
    *   human-readable description for the registry
    * @param options
    *   search-tuning options (stats sink, root rescoring, pre-ranking, transposition table)
    * @return
    *   the bot's metadata and algorithm instance; callers register it in an immutable [[BotRegistry]] via
    *   `withCustomBot` and close the algorithm directly when the run finishes.
    */
  def build(
      id: String,
      model: ModelSpec,
      searchKind: SearchKind,
      config: ExpectimaxConfig,
      difficulty: Int,
      description: String,
      options: OnnxSearchOptions = OnnxSearchOptions()
  ): (BotInfo, SearchAlgorithm) =
    val extract     = ArenaOptions.extractFeatures(model.featureSet)
    val (bot, name) = searchKind match
      case SearchKind.OnePly =>
        (new OnnxEvalSearch(model.path, extract), s"ONNX One-Ply (${model.featureSet})")
      case SearchKind.Expectimax =>
        (
          new OnnxExpectimaxSearch(
            model.path,
            config,
            extract,
            rootRescore = options.rootRescore,
            preRankWithModel = options.preRankWithModel,
            statsSink = options.statsSink,
            tt = options.tt
          ),
          s"ONNX Expectimax (${model.featureSet}, K=${config.candidateLimit})"
        )

    (
      BotInfo(
        id = id,
        name = name,
        description = description,
        difficulty = difficulty,
        isExperimental = true
      ),
      bot
    )
