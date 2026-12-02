// SPDX-License-Identifier: AGPL-3.0-only
package dicechess.engine.search

/** Metadata representing a Search Algorithm (Bot) in the engine.
  *
  * @param id
  *   Unique identifier (e.g., "random", "greedy")
  * @param name
  *   Human-readable name
  * @param description
  *   Brief description of the bot's behavior
  * @param difficulty
  *   Difficulty level from 1 to 10
  * @param isExperimental
  *   True if the bot is in beta or experimental phase
  */
case class BotInfo(
    id: String,
    name: String,
    description: String,
    difficulty: Int,
    isExperimental: Boolean
)

/** An immutable catalog of bots. The caller owns the lifetime of any algorithm it adds. */
final case class BotRegistry private (private val entries: Map[String, BotRegistry.Entry]):
  import BotRegistry.*

  /** Adds or replaces a bot by its case-insensitive id. */
  def withCustomBot(info: BotInfo, algorithm: SearchAlgorithm): BotRegistry =
    copy(entries = entries.updated(key(info.id), Entry(info, algorithm)))

  /** Returns a registry without the given bot. The algorithm is left open for other snapshots that may use it. */
  def withoutBot(id: String): BotRegistry =
    Option(id).fold(this)(value => copy(entries = entries.removed(key(value))))

  def getBot(id: String): Option[Entry] =
    Option(id).flatMap(value => entries.get(key(value)))

  def getAlgorithm(id: String): Option[SearchAlgorithm] = getBot(id).map(_.algorithm)

  def availableBots: List[BotInfo] = entries.valuesIterator.map(_.info).toList.sortBy(_.difficulty)

  /** Adds a host-configured Tactician under an unused id. The host supplies its work limit and evaluation weights. */
  def withTacticianBot(config: TacticianConfig, newBotId: String, newBotName: String): Option[BotRegistry] =
    tacticianEntry(this, config, newBotId, newBotName).map(entry => withCustomBot(entry.info, entry.algorithm))

object BotRegistry:
  final case class Entry(info: BotInfo, algorithm: SearchAlgorithm)

  val builtIns: BotRegistry = BotRegistry(
    Map(
      "random" -> Entry(
        BotInfo(
          id = "random",
          name = "Random",
          description = "Makes a random valid move.",
          difficulty = 1,
          isExperimental = false
        ),
        RandomSearch
      ),
      "random-king-capture" -> Entry(
        BotInfo(
          id = "random-king-capture",
          name = "Random King Capture",
          description = "Makes a random valid move, but captures the King whenever its first micro-move can.",
          difficulty = 2,
          isExperimental = false
        ),
        RandomKingCaptureSearch
      ),
      "checkmate-aware" -> Entry(
        BotInfo(
          id = "checkmate-aware",
          name = "Checkmate Aware",
          description = "Prioritizes immediate checkmate and king safety, but remains material-blind.",
          difficulty = 3,
          isExperimental = false
        ),
        CheckmateAwareSearch
      ),
      "greedy" -> Entry(
        BotInfo(
          id = "greedy",
          name = "Greedy",
          description = "Always tries to capture the highest value piece without considering consequences.",
          difficulty = 4,
          isExperimental = false
        ),
        GreedySearch
      ),
      "greedy-v2" -> Entry(
        BotInfo(
          id = "greedy-v2",
          name = "Cautious Greedy",
          description =
            "Tries to capture the highest value piece, but avoids leaving the King exposed to immediate capture.",
          difficulty = 5,
          isExperimental = false
        ),
        GreedySearchV2
      ),
      "aggressive" -> Entry(
        BotInfo(
          id = "aggressive",
          name = "Aggressive",
          description = "Actively hunts your pieces and targets your king, pushing pawns forward aggressively.",
          difficulty = 6,
          isExperimental = false
        ),
        AggressiveSearch
      ),
      "monte-carlo" -> Entry(
        BotInfo(
          id = "monte-carlo",
          name = "Monte-Carlo",
          description =
            "Estimates the full-game win probability of each candidate turn with Rao-Blackwellized Monte-Carlo rollouts and plays the highest.",
          difficulty = 7,
          isExperimental = true
        ),
        MonteCarloSearch
      )
    )
  )

  private def key(id: String): String = id.toLowerCase

  /** The historical fallback for the JavaScript facade. */
  def defaultAlgorithm: SearchAlgorithm = GreedySearch

  // Keep the compatibility snapshot independent from builtIns and from all explicitly supplied registries.
  @volatile private var legacyRegistry: BotRegistry = builtIns
  private var registrationTokens                    = Map.empty[String, AnyRef]

  private[engine] def legacySnapshot: BotRegistry = legacyRegistry

  private[engine] def reset(): Unit = synchronized {
    legacyRegistry = builtIns
    registrationTokens = Map.empty
  }

  @deprecated("Use a BotRegistry instance's availableBots instead.", "0.19.1")
  def availableBots: List[BotInfo] = legacySnapshot.availableBots

  @deprecated("Use a BotRegistry instance's getAlgorithm instead.", "0.19.1")
  def getAlgorithm(id: String): Option[SearchAlgorithm] = legacySnapshot.getAlgorithm(id)

  /** Closing removes only this registration and closes its algorithm if it owns a closeable resource. */
  final class Registration private[BotRegistry] (id: String, token: AnyRef, algorithm: SearchAlgorithm)
      extends AutoCloseable:
    private var closed = false

    def close(): Unit =
      val firstClose = synchronized {
        if closed then false
        else
          closed = true
          true
      }
      if firstClose then
        BotRegistry.synchronized {
          if registrationTokens.get(id).exists(_ eq token) then
            legacyRegistry = legacyRegistry.withoutBot(id)
            registrationTokens = registrationTokens.removed(id)
        }
        algorithm match
          case closeable: AutoCloseable => closeable.close()
          case _                        => ()

  /** Installs a bot in the process-wide compatibility registry. Closing its handle removes this registration and closes
    * the algorithm. Dropping the handle leaves it registered for the process lifetime.
    */
  @deprecated("Use a BotRegistry instance's withCustomBot instead.", "0.19.1")
  def registerCustomBot(info: BotInfo, algorithm: SearchAlgorithm): Registration = synchronized {
    val id    = key(info.id)
    val token = new Object
    legacyRegistry = legacyRegistry.withCustomBot(info, algorithm)
    registrationTokens = registrationTokens.updated(id, token)
    Registration(id, token, algorithm)
  }

  /** Validates and installs a configured Tactician atomically for callers using the compatibility registry. */
  @deprecated("Use a BotRegistry instance's withTacticianBot instead.", "0.19.1")
  def registerTacticianBot(config: TacticianConfig, newBotId: String, newBotName: String): Option[Registration] =
    synchronized {
      tacticianEntry(legacyRegistry, config, newBotId, newBotName)
        .map(entry => registerCustomBot(entry.info, entry.algorithm))
    }

  private def tacticianEntry(
      registry: BotRegistry,
      config: TacticianConfig,
      id: String,
      name: String
  ): Option[Entry] =
    val valid = Option(config).isDefined && Option(id).exists(_.trim.nonEmpty) && Option(name).exists(_.trim.nonEmpty)
    Option.when(valid && registry.getBot(id).isEmpty) {
      Entry(BotInfo(id, name, "Experimental roll-aware tactical search.", 7, true), new TacticianSearch(config))
    }
