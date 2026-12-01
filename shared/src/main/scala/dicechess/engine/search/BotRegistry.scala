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

/** A registered entry. `token` identifies *this particular registration* (a fresh object per
  * [[BotRegistry.withCustomBot]] call) — distinct from `algorithm` identity, since the same algorithm instance can be
  * registered more than once (e.g. under different ids, or re-registered under the same one).
  */
private case class Entry(info: BotInfo, algorithm: SearchAlgorithm, token: AnyRef)

/** Immutable registry of search algorithms (bots) in the engine.
  *
  * The registry is a persistent data structure: [[withCustomBot]] and [[withoutBot]] return new instances rather than
  * mutating this one. This eliminates process-wide mutable state, making the registry thread-safe and trivially
  * testable. Consumers compose registries as needed — arena runners create their own instances with the bots they want
  * to test, and host applications can register custom bots (e.g. opening book bots) without affecting other callers.
  *
  * @param entries
  *   map from lower-cased bot ID to its [[Entry]]
  */
case class BotRegistry private (entries: Map[String, Entry]):

  /** Returns all bots sorted by difficulty. */
  def availableBots: List[BotInfo] = entries.values.map(_.info).toList.sortBy(_.difficulty)

  /** Looks up a search algorithm by its bot ID.
    *
    * @param id
    *   The bot ID to lookup (case-insensitive)
    * @return
    *   The algorithm if found, or None.
    */
  def getAlgorithm(id: String): Option[SearchAlgorithm] =
    Option(id).flatMap(i => entries.get(i.toLowerCase)).map(_.algorithm)

  /** Returns a new registry with `algorithm` registered under `info.id` (lower-cased). Replaces any existing entry with
    * the same ID.
    *
    * @param info
    *   metadata for the bot; `info.id` is the lookup key (lower-cased)
    * @param algorithm
    *   the search algorithm to register
    * @return
    *   a new [[BotRegistry]] containing the registered bot
    */
  def withCustomBot(info: BotInfo, algorithm: SearchAlgorithm): BotRegistry =
    val id = info.id.toLowerCase
    copy(entries = entries + (id -> Entry(info, algorithm, new Object)))

  /** Returns a new registry without the bot identified by `id`. A no-op if the bot is not present.
    *
    * @param id
    *   The bot ID to remove (case-insensitive)
    * @return
    *   a new [[BotRegistry]] without the specified bot
    */
  def withoutBot(id: String): BotRegistry =
    copy(entries = entries - id.toLowerCase)

  /** Checks whether a bot with the given ID is registered.
    *
    * @param id
    *   The bot ID to check (case-insensitive)
    * @return
    *   `true` if a bot with this ID exists in the registry
    */
  def containsBot(id: String): Boolean = entries.contains(id.toLowerCase)

/** Companion object providing the default immutable registry and deprecated mutable API.
  *
  * The primary API is the immutable [[BotRegistry]] case class: create registries via
  * `BotRegistry.builtIns.withCustomBot(...)` and pass them explicitly. The deprecated methods below maintain a
  * process-wide mutable override map for backwards compatibility with existing callers (arena runners, JS API). This
  * mutable layer is a migration bridge and will be removed in a future major release.
  */
object BotRegistry:

  /** The default immutable registry containing all built-in bots.
    *
    * This is the registry used by API facades (`JsApi`, `JvmApi`) when no custom registry is supplied. Consumers that
    * need custom bots should create a derived registry via [[BotRegistry.withCustomBot]] and pass it explicitly.
    */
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
        RandomSearch,
        new Object
      ),
      "random-king-capture" -> Entry(
        BotInfo(
          id = "random-king-capture",
          name = "Random King Capture",
          description = "Makes a random valid move, but captures the King whenever its first micro-move can.",
          difficulty = 2,
          isExperimental = false
        ),
        RandomKingCaptureSearch,
        new Object
      ),
      "checkmate-aware" -> Entry(
        BotInfo(
          id = "checkmate-aware",
          name = "Checkmate Aware",
          description = "Prioritizes immediate checkmate and king safety, but remains material-blind.",
          difficulty = 3,
          isExperimental = false
        ),
        CheckmateAwareSearch,
        new Object
      ),
      "greedy" -> Entry(
        BotInfo(
          id = "greedy",
          name = "Greedy",
          description = "Always tries to capture the highest value piece without considering consequences.",
          difficulty = 4,
          isExperimental = false
        ),
        GreedySearch,
        new Object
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
        GreedySearchV2,
        new Object
      ),
      "aggressive" -> Entry(
        BotInfo(
          id = "aggressive",
          name = "Aggressive",
          description = "Actively hunts your pieces and targets your king, pushing pawns forward aggressively.",
          difficulty = 6,
          isExperimental = false
        ),
        AggressiveSearch,
        new Object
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
        MonteCarloSearch,
        new Object
      )
    )
  )

  /** Mutable override map for backwards compatibility. Custom bots registered via the deprecated [[registerCustomBot]]
    * are stored here and merged on top of [[builtIns]] when the deprecated lookup methods are called. This is a
    * migration bridge — new code should use the immutable API.
    */
  @volatile private var overrides: Map[String, Entry] = Map.empty

  /** Resets the mutable override map to empty. Intended for test isolation across suites sharing the process-wide
    * deprecated API.
    */
  private[engine] def reset(): Unit = synchronized {
    overrides = Map.empty
  }

  /** Merges the mutable overrides on top of the built-in registry. */
  private def mergedRegistry: BotRegistry =
    if overrides.isEmpty then builtIns
    else builtIns.copy(entries = builtIns.entries ++ overrides)

  /** @deprecated
    *   Use the immutable [[BotRegistry]] case class instead: pass a registry explicitly to API methods, or use
    *   `BotRegistry.builtIns.getAlgorithm(id)` for the built-in registry.
    */
  @deprecated("Use BotRegistry.builtIns.getAlgorithm or pass a registry explicitly", "2.0")
  def getAlgorithm(id: String): Option[SearchAlgorithm] = mergedRegistry.getAlgorithm(id)

  /** @deprecated
    *   Use the immutable [[BotRegistry]] case class instead: pass a registry explicitly to API methods, or use
    *   `BotRegistry.builtIns.availableBots` for the built-in registry.
    */
  @deprecated("Use BotRegistry.builtIns.availableBots or pass a registry explicitly", "2.0")
  def availableBots: List[BotInfo] = mergedRegistry.availableBots

  /** A live registration created by the deprecated [[registerCustomBot]]. Closing it removes the entry from the mutable
    * override map and, if the registered algorithm is itself [[java.lang.AutoCloseable]] (e.g. an ONNX bot holding a
    * native onnxruntime session), closes the algorithm too.
    *
    * @deprecated
    *   Use the immutable [[BotRegistry]] case class instead: create a registry via
    *   `BotRegistry.builtIns.withCustomBot(info, algorithm)` and close the algorithm directly when done.
    */
  @deprecated("Use BotRegistry.builtIns.withCustomBot and close the algorithm directly", "2.0")
  final class Registration private[BotRegistry] (id: String, token: AnyRef, algorithm: SearchAlgorithm)
      extends AutoCloseable:
    @volatile private var closed = false

    def close(): Unit =
      val firstClose = synchronized {
        if closed then false
        else
          closed = true
          true
      }
      if firstClose then
        BotRegistry.synchronized {
          overrides.get(id).foreach(entry => if entry.token eq token then overrides = overrides - id)
        }
        algorithm match
          case closeable: AutoCloseable => closeable.close()
          case _                        => ()

  /** @deprecated
    *   Use the immutable [[BotRegistry]] case class instead: create a new registry via
    *   `BotRegistry.builtIns.withCustomBot(info, algorithm)` and pass it explicitly.
    */
  @deprecated("Use BotRegistry.builtIns.withCustomBot and pass the registry explicitly", "2.0")
  def registerCustomBot(info: BotInfo, algorithm: SearchAlgorithm): Registration =
    val id    = info.id.toLowerCase
    val token = new Object
    synchronized {
      overrides = overrides + (id -> Entry(info, algorithm, token))
    }
    Registration(id, token, algorithm)

  /** @deprecated
    *   Use the immutable [[BotRegistry]] case class instead: create a registry via `BotRegistry.builtIns.withCustomBot`
    *   with a [[TacticianSearch]] instance.
    */
  @deprecated("Use BotRegistry.builtIns.withCustomBot with a TacticianSearch instance", "2.0")
  def registerTacticianBot(config: TacticianConfig, newBotId: String, newBotName: String): Option[Registration] =
    synchronized {
      val valid = Option(config).isDefined && Option(newBotId).exists(_.trim.nonEmpty) &&
        Option(newBotName).exists(_.trim.nonEmpty)
      if !valid || mergedRegistry.containsBot(newBotId) then None
      else
        val info = BotInfo(newBotId, newBotName, "Experimental roll-aware tactical search.", 7, true)
        Some(registerCustomBot(info, new TacticianSearch(config)))
    }

  /** Returns the default algorithm (Greedy). */
  def defaultAlgorithm: SearchAlgorithm = GreedySearch
