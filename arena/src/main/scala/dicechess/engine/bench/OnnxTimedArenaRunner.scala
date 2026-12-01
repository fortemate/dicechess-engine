// SPDX-License-Identifier: AGPL-3.0-only
package dicechess.engine.bench

import com.monovore.decline.*
import cats.implicits.*

import dicechess.engine.search.{BotRegistry, ExpectimaxConfig, OnnxSearchOptions, TimeManager}

/** Time-controlled arena for the 2-ply ONNX expectimax bot — the clock-aware counterpart of
  * [[OnnxExpectimaxArenaRunner]], filling the one cell [[TimedArenaRunner]] cannot reach on its own: it resolves both
  * sides through [[dicechess.engine.search.BotRegistry]] by id, and an ONNX model is not a registry bot until
  * registered as one. This wrapper closes exactly that gap — register the model as a custom bot, then hand its id to
  * the engine's own timed-match code, so the measurement logic stays [[BotMatchRunner]]'s and only the wiring lives
  * here.
  *
  * Every strength number this project publishes elsewhere is untimed, where a search runs to completion no matter how
  * long it takes. Production plays a real clock (e.g. `Fischer(300, 3)`), under which the *cost* of a position becomes
  * a strength term of its own — a model twice as expensive searches half as wide inside the same budget, a blind spot
  * the untimed arena cannot see. This is a live suspect whenever the seeded untimed arena and a live ladder disagree
  * about which of two models is stronger.
  *
  * ⚠️ Unlike the seeded untimed arena, timed results are **not** machine-independent: a slower box means fewer
  * candidates per move at the same wall-clock budget. Only compare models to each other on **one box, in one session**
  * — never against a number measured elsewhere. This is the single easiest way to misread this harness.
  *
  * ⚠️ And within that one session, **interleave A/B runs** (A, B, A, B — not A, A, B, B): concurrent load on the box
  * lands on whichever run is unlucky enough to overlap it. A back-to-back Star1 comparison once showed a bogus 15×
  * wall-clock difference for exactly this reason — the second run coincided with unrelated sbt builds; the interleaved
  * rerun measured the true effect at −11%.
  *
  * Usage:
  * `sbt 'arena/runMain dicechess.engine.bench.OnnxTimedArenaRunner <modelPath> --features material --baseline aggressive --games 10 --candidate-limit 24 --presets 1+0,3+2,10+10 --seed 42'`
  */
object OnnxTimedArenaRunner:
  def main(args: Array[String]): Unit =
    val command = Command(
      name = "OnnxTimedArenaRunner",
      header = "Dice Chess Bot Arena - ONNX Timed Arena Runner"
    ) {
      import ArenaOptions.*
      (
        modelPathOpt,
        featuresOpt("material"),
        baselineOpt("aggressive"),
        gamesOpt(10),
        candidateLimitOpt(),
        presetsOpt("1+0,3+2,10+10"),
        seedOpt(),
        timePolicyOpt("bot-time-policy", "ONNX bot"),
        timePolicyOpt("baseline-time-policy", "baseline")
      ).mapN { (modelPath, featureSet, baseline, games, candidateLimit, presets, seed, botPolicy, baselinePolicy) =>
        val baselineInfo = BotRegistry.builtIns.availableBots
          .find(_.id.equalsIgnoreCase(baseline))
          .getOrElse(sys.error(s"Baseline bot with ID '$baseline' not found in BotRegistry!"))

        val botId = "onnx-timed"
        // Measurement probe: when STATS_OUT is set, one RootSearchStats line per bot move is appended there,
        // prefixed by the active time control — raw material for effective-width comparisons across builds.
        val statsWriter = sys.env.get("STATS_OUT").map(p => new java.io.PrintWriter(new java.io.FileWriter(p), true))
        @volatile var currentPreset                               = ""
        val sink: dicechess.engine.search.RootSearchStats => Unit =
          s => statsWriter.foreach(w => w.println(s"$currentPreset\t$s"))
        try
          val (botInfo, bot) = OnnxArenaBot.build(
            id = botId,
            model = OnnxArenaBot.ModelSpec(modelPath, featureSet),
            // This runner is the 2-ply counterpart of OnnxExpectimaxArenaRunner by definition; one ply is offered by
            // OnnxModelDuelRunner, where the choice is part of the question being asked (#610).
            searchKind = SearchKind.Expectimax,
            config = ExpectimaxConfig(candidateLimit),
            difficulty = baselineInfo.difficulty,
            description = s"clock-aware timed arena over $modelPath",
            options = OnnxSearchOptions(statsSink = sink)
          )
          try
            val registry = BotRegistry.builtIns.withCustomBot(botInfo, bot)
            println(
              s"Timed arena: $modelPath (features=$featureSet, K=$candidateLimit) vs $baseline, controls=$presets, seed=$seed"
            )
            val controls = TimedArenaRunner.parsePresets(presets)
            val results  =
              controls.map { tc =>
                currentPreset = tc.toString
                BotMatchRunner.runTimedMatch(
                  botId,
                  baseline,
                  TimedMatchSetup(
                    games,
                    tc,
                    seed = seed,
                    botTimeManager = TimeManager(botPolicy),
                    baselineTimeManager = TimeManager(baselinePolicy)
                  ),
                  registry
                )
              }
            BotMatchRunner.printTimedSummary(botId, baseline, results)
          finally
            bot match
              case c: AutoCloseable => c.close()
              case _                => ()
        finally
          // A measurement file that silently lost lines is worse than no file: PrintWriter swallows I/O failures,
          // so close in all exit paths and surface any accumulated error explicitly.
          statsWriter.foreach { w =>
            w.close()
            if w.checkError() then
              System.err.println("STATS_OUT: write errors occurred — the stats file may be incomplete")
          }
      }
    }
    ArenaOptions.runCommand(command, args)
