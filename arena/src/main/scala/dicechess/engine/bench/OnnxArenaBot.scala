// SPDX-License-Identifier: AGPL-3.0-only
package dicechess.engine.bench

import dicechess.engine.search.{
  BotInfo,
  BotRegistry,
  ExpectimaxConfig,
  OnnxEvalSearch,
  OnnxExpectimaxSearch,
  OnnxSearchOptions,
  SearchAlgorithm
}

/** Builds an ONNX bot whose native session lives for the duration of a match or scenario run.
  *
  * Keep the bot inside a [[scala.util.Using]] scope when adding it to a local registry. Registry snapshots do not own
  * the session, so closing the bot invalidates entries that refer to it.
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

  final case class Bot(info: BotInfo, algorithm: SearchAlgorithm & AutoCloseable) extends AutoCloseable:
    def addTo(registry: BotRegistry): BotRegistry = registry.withCustomBot(info, algorithm)

    def close(): Unit = algorithm.close()

  /** Builds an ONNX bot with its registry metadata.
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
    */
  def build(
      id: String,
      model: ModelSpec,
      searchKind: SearchKind,
      config: ExpectimaxConfig,
      difficulty: Int,
      description: String,
      options: OnnxSearchOptions = OnnxSearchOptions()
  ): Bot =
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

    Bot(
      BotInfo(
        id = id,
        name = name,
        description = description,
        difficulty = difficulty,
        isExperimental = true
      ),
      bot
    )
