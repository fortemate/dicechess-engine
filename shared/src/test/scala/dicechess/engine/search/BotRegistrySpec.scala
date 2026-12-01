// SPDX-License-Identifier: AGPL-3.0-only
package dicechess.engine.search

import dicechess.engine.domain.GameState
import munit.FunSuite
import scala.annotation.nowarn

/** @nowarn
  *   "cat=deprecation"
  */
@nowarn("cat=deprecation")
class BotRegistrySpec extends FunSuite:
  override def beforeEach(context: BeforeEach): Unit =
    BotRegistry.reset()

  // === Tests for the new immutable API ===

  test("builtIns provides the 7 built-in bots sorted by difficulty") {
    val bots = BotRegistry.builtIns.availableBots

    assertEquals(bots.size, 7)
    assertEquals(bots(0).id, "random")
    assertEquals(bots(6).id, "monte-carlo")
  }

  test("builtIns.getAlgorithm looks up bots case-insensitively") {
    assertEquals(BotRegistry.builtIns.getAlgorithm("greedy"), Some(GreedySearch))
    assertEquals(BotRegistry.builtIns.getAlgorithm("GREEDY"), Some(GreedySearch))
    assertEquals(BotRegistry.builtIns.getAlgorithm("unknown"), None)
  }

  test("withCustomBot creates a new registry containing the custom bot") {
    val customInfo = BotInfo("custom-bot", "Custom Bot", "A custom bot", 8, true)
    val registry   = BotRegistry.builtIns.withCustomBot(customInfo, RandomSearch)

    assertEquals(registry.getAlgorithm("custom-bot"), Some(RandomSearch))
    assertEquals(registry.availableBots.size, 8)
    // Original registry is unchanged
    assertEquals(BotRegistry.builtIns.availableBots.size, 7)
    assertEquals(BotRegistry.builtIns.getAlgorithm("custom-bot"), None)
  }

  test("withCustomBot replaces an existing bot under the same id") {
    val customInfo = BotInfo("greedy", "Custom Greedy", "Replaces built-in greedy", 9, false)
    val registry   = BotRegistry.builtIns.withCustomBot(customInfo, AggressiveSearch)

    assertEquals(registry.getAlgorithm("greedy"), Some(AggressiveSearch))
    assertEquals(registry.availableBots.size, 7) // still 7, just replaced
    // Original registry is unchanged
    assertEquals(BotRegistry.builtIns.getAlgorithm("greedy"), Some(GreedySearch))
  }

  test("withoutBot removes a bot and returns a new registry") {
    val registry = BotRegistry.builtIns.withoutBot("monte-carlo")

    assertEquals(registry.getAlgorithm("monte-carlo"), None)
    assertEquals(registry.availableBots.size, 6)
    // Original registry is unchanged
    assertEquals(BotRegistry.builtIns.getAlgorithm("monte-carlo"), Some(MonteCarloSearch))
    assertEquals(BotRegistry.builtIns.availableBots.size, 7)
  }

  test("withoutBot is a no-op for non-existent bots") {
    val registry = BotRegistry.builtIns.withoutBot("non-existent")

    assertEquals(registry.availableBots.size, 7)
  }

  test("containsBot checks membership case-insensitively") {
    assert(BotRegistry.builtIns.containsBot("greedy"))
    assert(BotRegistry.builtIns.containsBot("GREEDY"))
    assert(!BotRegistry.builtIns.containsBot("unknown"))
  }

  test("immutable registries can be chained") {
    val registry = BotRegistry.builtIns
      .withCustomBot(BotInfo("bot-a", "Bot A", "A", 8, true), RandomSearch)
      .withCustomBot(BotInfo("bot-b", "Bot B", "B", 9, true), GreedySearch)
      .withoutBot("monte-carlo")

    assertEquals(registry.getAlgorithm("bot-a"), Some(RandomSearch))
    assertEquals(registry.getAlgorithm("bot-b"), Some(GreedySearch))
    assertEquals(registry.getAlgorithm("monte-carlo"), None)
    assertEquals(registry.availableBots.size, 8) // 7 built-ins - 1 removed + 2 added
  }

  test("availableBots returns a list of configured bots sorted by difficulty") {
    val bots = BotRegistry.availableBots

    assertEquals(bots.size, 7)
    assertEquals(bots(0).id, "random")
    assertEquals(bots(0).difficulty, 1)

    assertEquals(bots(1).id, "random-king-capture")
    assertEquals(bots(1).difficulty, 2)

    assertEquals(bots(2).id, "checkmate-aware")
    assertEquals(bots(2).difficulty, 3)

    assertEquals(bots(3).id, "greedy")
    assertEquals(bots(3).difficulty, 4)

    assertEquals(bots(4).id, "greedy-v2")
    assertEquals(bots(4).difficulty, 5)

    assertEquals(bots(5).id, "aggressive")
    assertEquals(bots(5).difficulty, 6)

    assertEquals(bots(6).id, "monte-carlo")
    assertEquals(bots(6).difficulty, 7)
  }

  test("getAlgorithm returns the correct algorithm for a given id (case-insensitive)") {
    assertEquals(BotRegistry.getAlgorithm("random"), Some(RandomSearch))
    assertEquals(BotRegistry.getAlgorithm("RANDOM"), Some(RandomSearch))

    assertEquals(BotRegistry.getAlgorithm("random-king-capture"), Some(RandomKingCaptureSearch))
    assertEquals(BotRegistry.getAlgorithm("RANDOM-KING-CAPTURE"), Some(RandomKingCaptureSearch))

    assertEquals(BotRegistry.getAlgorithm("checkmate-aware"), Some(CheckmateAwareSearch))
    assertEquals(BotRegistry.getAlgorithm("CHECKMATE-AWARE"), Some(CheckmateAwareSearch))

    assertEquals(BotRegistry.getAlgorithm("greedy"), Some(GreedySearch))
    assertEquals(BotRegistry.getAlgorithm("GrEeDy"), Some(GreedySearch))

    assertEquals(BotRegistry.getAlgorithm("greedy-v2"), Some(GreedySearchV2))

    assertEquals(BotRegistry.getAlgorithm("aggressive"), Some(AggressiveSearch))
    assertEquals(BotRegistry.getAlgorithm("AGGRESSIVE"), Some(AggressiveSearch))

    assertEquals(BotRegistry.getAlgorithm("monte-carlo"), Some(MonteCarloSearch))
    assertEquals(BotRegistry.getAlgorithm("MONTE-CARLO"), Some(MonteCarloSearch))

    assertEquals(BotRegistry.getAlgorithm("unknown"), None)
    assertEquals(BotRegistry.getAlgorithm(null.asInstanceOf[String]), None) // scalafix:ok(DisableSyntax.null)
  }
  test("defaultAlgorithm returns GreedySearch") {
    assertEquals(BotRegistry.defaultAlgorithm, GreedySearch)
  }

  test("Tactician registration preserves its explicit profile and can be removed") {
    val profile      = TacticianConfig(2, 3, 7, 0.0)
    val registration = BotRegistry.registerTacticianBot(profile, "configured-tactician", "Configured Tactician").get
    try
      val search = BotRegistry.getAlgorithm("CONFIGURED-TACTICIAN").get
      assert(search.isInstanceOf[TacticianSearch])
      assertEquals(search.asInstanceOf[TacticianSearch].config, profile)
      val info = BotRegistry.availableBots.find(_.id == "configured-tactician").get
      assertEquals(info.name, "Configured Tactician")
      assert(info.isExperimental)
      assertEquals(BotRegistry.defaultAlgorithm, GreedySearch)
    finally registration.close()
    assertEquals(BotRegistry.getAlgorithm("configured-tactician"), None)
  }

  test("Tactician registration refuses existing case-insensitive ids without replacing their algorithms") {
    val profile      = TacticianConfig(2, 3, 7, 0.0)
    val registration = BotRegistry.registerTacticianBot(profile, "configured-tactician", "First").get
    try
      val original = BotRegistry.getAlgorithm("configured-tactician").get
      assertEquals(BotRegistry.registerTacticianBot(profile, "CONFIGURED-TACTICIAN", "Second"), None)
      assertEquals(BotRegistry.registerTacticianBot(profile, "AGGRESSIVE", "Replacement"), None)
      assert(BotRegistry.getAlgorithm("configured-tactician").get eq original)
      assertEquals(BotRegistry.getAlgorithm("aggressive"), Some(AggressiveSearch))
    finally registration.close()
  }

  test("Tactician registration rejects missing profiles and blank identities") {
    val profile = TacticianConfig(2, 3, 7, 0.0)
    val absent  = null.asInstanceOf[String] // scalafix:ok(DisableSyntax.null)
    for id <- List("", " ", absent) do assertEquals(BotRegistry.registerTacticianBot(profile, id, "Name"), None)
    for name <- List("", " ", absent) do
      assertEquals(BotRegistry.registerTacticianBot(profile, "invalid-tactician", name), None)
    assertEquals(
      BotRegistry.registerTacticianBot(
        null.asInstanceOf[TacticianConfig],
        "invalid-tactician",
        "Name"
      ), // scalafix:ok(DisableSyntax.null)
      None
    )
    assertEquals(BotRegistry.availableBots.size, 7)
  }

  // #589: a caller that owns a closeable algorithm must be able to make a registered id stop resolving again.
  test("registerCustomBot's Registration.close() removes the id and does not disturb built-in bots") {
    val info         = BotInfo("test-removable", "Test Removable", "regression fixture for #589", 5, true)
    val registration = BotRegistry.registerCustomBot(info, RandomSearch)
    assertEquals(BotRegistry.getAlgorithm("test-removable"), Some(RandomSearch))

    registration.close()

    assertEquals(BotRegistry.getAlgorithm("test-removable"), None)
    assertEquals(BotRegistry.getAlgorithm("greedy"), Some(GreedySearch))
    assertEquals(BotRegistry.availableBots.size, 7)
  }

  test("Registration.close() closes an AutoCloseable algorithm") {
    var closed       = false
    val closeableBot = new SearchAlgorithm with AutoCloseable:
      def findBestMove(state: GameState): Option[ScoredSequence] = RandomSearch.findBestMove(state)
      def close(): Unit                                          = closed = true

    val registration =
      BotRegistry.registerCustomBot(BotInfo("test-closeable", "Test Closeable", "#589", 5, true), closeableBot)
    registration.close()

    assert(closed, "closing the registration should close the AutoCloseable algorithm")
    assertEquals(BotRegistry.getAlgorithm("test-closeable"), None)
  }

  test("Registration.close() is a no-op on the registry when a newer registration replaced the id") {
    val id           = "test-replaced"
    val firstInfo    = BotInfo(id, "First", "#589", 5, true)
    val firstHandle  = BotRegistry.registerCustomBot(firstInfo, RandomSearch)
    val secondInfo   = BotInfo(id, "Second", "#589", 5, true)
    val secondHandle = BotRegistry.registerCustomBot(secondInfo, GreedySearch)
    try
      firstHandle.close() // a stale handle for the old registration under the same id

      assertEquals(BotRegistry.getAlgorithm(id), Some(GreedySearch))
    finally secondHandle.close() // keep the registry clean for other tests sharing this process-wide singleton
  }

  test(
    "Registration.close() is a no-op when the same algorithm instance was re-registered under the same id"
  ) {
    // Reproduces the case a plain `registered eq algorithm` check cannot distinguish: registering the same
    // singleton bot object twice under one id, then closing the FIRST handle after the second registration exists.
    val id           = "test-same-instance-reregistered"
    val info         = BotInfo(id, "Same Instance", "#589", 5, true)
    val firstHandle  = BotRegistry.registerCustomBot(info, RandomSearch)
    val secondHandle = BotRegistry.registerCustomBot(info, RandomSearch)
    try
      firstHandle.close()

      assertEquals(BotRegistry.getAlgorithm(id), Some(RandomSearch))
    finally secondHandle.close()
  }

  test("Registration.close() closes an AutoCloseable algorithm at most once") {
    var closeCount   = 0
    val closeableBot = new SearchAlgorithm with AutoCloseable:
      def findBestMove(state: GameState): Option[ScoredSequence] = RandomSearch.findBestMove(state)
      def close(): Unit                                          = closeCount += 1

    val registration =
      BotRegistry.registerCustomBot(BotInfo("test-idempotent-close", "Test Idempotent", "#589", 5, true), closeableBot)
    registration.close()
    registration.close()

    assertEquals(closeCount, 1)
  }
