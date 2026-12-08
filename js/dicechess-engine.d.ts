/**
 * TypeScript declarations for the Scala.js Dice Chess Engine.
 */
/**
 * Selects rules for a game. Omitted fields use the canonical profile, classical layout
 * and standard roll policy. Invalid options throw TypeError. The roll policy does not
 * alter the realized dice pool in the DFEN.
 */
export interface RulesOptions {
    readonly profile?: "dicechesscom";
    readonly layout?: "classical" | "chess960";
    readonly rollPolicy?: "standard" | "opening-pawn" | "choice-2x2d6";
}

export type PreparedRoll =
    | { kind: "pool"; dice: number[] }
    | { kind: "offers"; first: number[]; second: number[] };

export interface EngineFacadeApi {
    /**
     * Computes a bot move for the given DiceChess FEN (DFEN).
     */
    getBotMove(dfen: string, seed?: number): Record<string, string> | undefined;

    /**
     * Retrieves the dice value (1-6) of the piece at the specified square.
     */
    getPieceTypeAt(dfen: string, square: string): number | undefined;

    /**
     * Applies a move to the given DFEN and returns the resulting state, keeping the dice the move
     * did not spend (castling spends the king and the rook die) and, when the DFEN carries dice,
     * refusing a move no die allows.
     * Same as `DiceChess.applyMove`.
     */
    applyMove(dfen: string, from: string, to: string, promotion?: string, options?: RulesOptions): string | undefined;

    /**
     * Explicitly ends the current turn, toggling the active color, incrementing full moves,
     * and clearing any stale en-passant targets.
     * @param dfen The current board state in DiceChess FEN notation.
     */
    endTurn(dfen: string, options?: RulesOptions): string | undefined;
}

export const EngineFacade: EngineFacadeApi;
export const applyMoveFacade: EngineFacadeApi["applyMove"];
export const endTurnFacade: EngineFacadeApi["endTurn"];

/**
 * Every legal turn of a rolled position as a prefix tree of UCI micro-moves, in the shape of
 * dicechess-play-api's `MoveTree`, children in UCI order:
 *
 *     { "e2e3": { "e3e4": {} }, "e2e4": { "e4e5": {} } }
 *
 * A node with no children is a complete legal turn, and every complete legal turn is such a leaf:
 * a turn that captures the king ends there, and every other turn spends the most dice the roll
 * allows. An empty object means the roll has no legal move.
 */
export interface MoveTree {
    [uci: string]: MoveTree;
}

export type TimePolicyId = "empirical-v1" | "legacy-linear-v1";

export interface ClockStateOptions {
    remainingMs: number;
    incrementMs?: number;
    moveNumber?: number;
    movesToGo?: number;
}

declare const botRegistryBrand: unique symbol;

/** An immutable registry from this engine instance. */
export interface BotRegistry {
    readonly [botRegistryBrand]: never;
}

export interface BotOptions {
    algorithm?: string;
    /** Chess960 supports Random, Checkmate-aware, Greedy and Aggressive. */
    rules?: RulesOptions;
}

export interface BestMoveOptions extends BotOptions {
    clock?: ClockStateOptions;
    timePolicy?: TimePolicyId;
    timeBudgetMs?: number;
}

export interface TacticianConfig {
    candidateLimit: number;
    kingThreatCp: number;
    kingDangerCp: number;
    hangingWeight: number;
}

export interface BestMoveResult {
    moves: { from: string, to: string, promotion?: string }[];
    score: number;
    timeTakenMs: number;
    budgetMs: number;
}

export interface DiceChessApi {
    /**
     * Lists bots in the supplied registry or, when omitted, the legacy process-wide registry.
     */
    getAvailableBots(registry?: BotRegistry): { id: string, name: string, description: string, difficulty: number, isExperimental: boolean, supportsChess960?: boolean }[];

    /**
     * Returns stable ids of the built-in time-management policies.
     */
    getAvailableTimePolicies(): TimePolicyId[];

    /**
     * Returns legal first moves for the classical layout as a flat array of UCI strings (e.g., ["e2e4", "e7e8q"]).
     * They are the legal first actions of a turn from this position, judged in isolation: asked
     * again after each micro-move, the answer can admit actions the whole turn does not allow.
     * Use `getLegalTurnTree` to follow a turn.
     */
    getLegalUciMoves(dfen: string): string[];

    /**
     * Returns every legal turn of the rolled position as a prefix tree of UCI micro-moves.
     * For the classical layout its first level equals `getLegalUciMoves(dfen)`. Deeper levels can be narrower than
     * `getLegalUciMoves` asked again after each micro-move, so a client that follows a turn one
     * action at a time walks this tree. Empty for an invalid DFEN, a DFEN without dice, or a roll
     * with no legal move.
     */
    getLegalTurnTree(dfen: string, options?: RulesOptions): MoveTree;

    /**
     * Returns the dice that a legal turn can still spend once `moves` have been played: those that
     * at least one legal turn beginning with `moves` spends after them. A client can dim the other
     * dice, which no turn left can use.
     *
     * The turn is judged as a whole, so pass the rolled DFEN at the start of the turn, as for
     * `getLegalTurnTree`, and the UCI micro-moves played since, not the DFEN after them. `moves`
     * default to none. In the start position with `QRN` this returns `"NR"`: only a knight can
     * move first, but the rook can follow it.
     *
     * The dice come as the DFEN dice field writes them: ascending by face, in the case of the side
     * to move, and a face repeated as often as the most dice showing it that one legal turn spends.
     * The result is `""` when no legal turn continues: after a complete turn, a king capture
     * included, and for a roll with no legal move or a DFEN without dice. It is `undefined` for an
     * invalid DFEN, when `moves` is not an array of UCI strings, and when it is not the beginning
     * of a legal turn.
     *
     * A client holding the tree needs the call only when the current node has children but no path
     * below it has as many actions as there are dice left: an empty node means no die is playable,
     * and a path as long as the dice left means every one of them is.
     */
    getPlayableDice(dfen: string, moves?: readonly string[], options?: RulesOptions): string | undefined;

    /** Returns how many random faces to supply to prepareRoll for the active turn. */
    requiredRandomDice(firstTurnForPlayer: boolean, options?: RulesOptions): number;

    /**
     * Builds a pool or two ordered offers from the supplied random faces.
     * Set firstTurnForPlayer from the active player's game history, including passes.
     * Choose one whole offer before play and record its index (0 or 1) and both offers.
     * Returns undefined for invalid faces or a wrong number of random faces.
     */
    prepareRoll(randomFaces: readonly number[], firstTurnForPlayer: boolean, options?: RulesOptions): PreparedRoll | undefined;

    /**
     * Applies an exact complete turn path in the notation of the selected layout.
     * An empty path is accepted for a rolled forced pass. A king capture keeps the
     * winner active. The result has no dice. Invalid positions or paths yield undefined.
     */
    applyTurn(dfen: string, moves: readonly string[], options?: RulesOptions): string | undefined;

    /**
     * Returns the weight (0–216) of the ordered rolls that allow the active color to capture
     * the king on `targetSquare` within up to `maxActions` (1, 2, or 3, default 3).
     * @param dfen The starting board state in DiceChess FEN notation before the roll.
     * @param targetSquare The algebraic notation of the target king square (e.g. "d2").
     * @param maxActions Search depth bound in actions (1, 2, or 3, default 3).
     */
    threatWeight(dfen: string, targetSquare: string, maxActions?: number): number;

    /**
     * Executes perft (performance test) counting leaf nodes at given depth.
     * @param dfen The position in DFEN notation.
     * @param depth Search depth (0 or greater).
     */
    perft(dfen: string, depth: number): number;

    /**
     * Generates all pseudo-legal moves for the active color and dice pool (or all moves if dice pool is empty).
     * @param dfen The position in DFEN notation.
     */
    generateMoves(dfen: string): string[];

    /**
     * Benchmarks MoveGenerator.generateMoves in a tight loop without repeated FEN parsing.
     * Returns total move count generated across all iterations.
     * @param dfen The position in DFEN notation.
     * @param iterations Number of iterations to execute.
     */
    benchGenerateMoves(dfen: string, iterations: number): number;

    /**
     * Benchmarks LegalMovesFilter.filterMaximalMoves in a tight loop without repeated FEN parsing.
     * Returns total move count generated across all iterations.
     * @param dfen The position in DFEN notation.
     * @param iterations Number of iterations to execute.
     */
    benchFilterMaximalMoves(dfen: string, iterations: number): number;


    /**
     * Returns the piece type associated with a dice roll.
     */
    getPieceFromDice(dice: number): string | null;

    /**
     * Registers a runtime bot that consults an opening book before delegating to an existing bot.
     * `tsvString` contains tab-separated lines mapping canonical keys
     * ("<placement> <color> <castling> <enPassant> <dice>") to comma-separated moves ("e2e4,f1c4").
     * The decorated bot wraps `baseBotId` and is exposed under `newBotId` for later `getBestMove` calls.
     * Returns `true` when registered, `false` when the base bot is unknown or the TSV is malformed.
     * @deprecated Use withOpeningBookBot and pass the result to bot calls.
     */
    registerOpeningBookBot(tsvString: string, baseBotId: string, newBotId: string, newBotName: string): boolean;

    /**
     * Registers an experimental Tactician under an unused id with a host-supplied profile.
     * @deprecated Use withTacticianBot and pass the result to bot calls.
     */
    registerTacticianBot(config: TacticianConfig, newBotId: string, newBotName: string): boolean;

    /** Returns the immutable registry containing the engine's built-in bots. */
    builtInBotRegistry(): BotRegistry;

    /** Derives a registry without the given case-insensitive id. Defaults to the built-ins. */
    withoutBot(id: string, registry?: BotRegistry): BotRegistry;

    /** Adds or replaces a bot with an opening-book decorator. Defaults to the built-ins.
     * Returns undefined for an unknown base bot or malformed TSV.
     */
    withOpeningBookBot(tsvString: string, baseBotId: string, newBotId: string, newBotName: string, registry?: BotRegistry): BotRegistry | undefined;

    /** Adds a configured Tactician under an unused id. Defaults to the built-ins.
     * Returns undefined for an invalid profile, identity or occupied id.
     */
    withTacticianBot(config: TacticianConfig, newBotId: string, newBotName: string, registry?: BotRegistry): BotRegistry | undefined;

    /**
     * Computes the best sequence of micro-moves for the given position.
     * `timeBudgetMs`, when positive and supported by the chosen algorithm (e.g. "monte-carlo"),
     * bounds per-move thinking time by a wall-clock deadline; other algorithms ignore it.
     * With an explicit registry, an unknown id falls back to greedy in that registry.
     * If greedy is absent too, the result has no moves. Omission uses the legacy registry.
     * When `rules.layout` is `"chess960"`, castling moves target the eligible rook's origin.
     * Chess960 rejects unsupported algorithms with `TypeError`, including opening-book bots.
     */
    getBestMove(dfen: string, options?: BestMoveOptions, registry?: BotRegistry): BestMoveResult;

    /**
     * Applies a move to the given DFEN and returns the resulting state.
     * The result keeps the dice the move did not spend; castling spends the king and the rook die.
     * Pass it back unchanged: while dice remain, appending dice to it yields an eight-field DFEN,
     * which is rejected. `undefined` when the move is not pseudo-legal, when no die in the pool
     * allows it, or when an argument is invalid. A position without dice, including the one
     * returned once the last die is spent, accepts any pseudo-legal move.
     * @param dfen The starting board state in DiceChess FEN notation.
     * @param from The algebraic notation of the starting square.
     * @param to The target square. For Chess960 castling, use the eligible rook’s origin.
     * @param promotion The optional piece type to promote to (e.g. "q").
     */
    applyMove(dfen: string, from: string, to: string, promotion?: string, options?: RulesOptions): string | undefined;

    /**
     * Explicitly ends the current turn, toggling the active color, incrementing full moves,
     * and clearing any stale en-passant targets.
     * @param dfen The current board state in DiceChess FEN notation.
     */
    endTurn(dfen: string, options?: RulesOptions): string | undefined;

    /**
     * Determines whether the bot should offer a double before its dice roll.
     */
    shouldBotOfferDouble(dfen: string, currentStake: number, options?: BotOptions, registry?: BotRegistry): boolean;

    /**
     * Determines whether the bot should accept (Take) or decline (Drop) a double from the opponent.
     */
    shouldBotAcceptDouble(dfen: string, currentStake: number, options?: BotOptions, registry?: BotRegistry): boolean;

    /**
     * Determines whether the bot should offer a draw.
     */
    shouldBotOfferDraw(dfen: string, options?: BotOptions, registry?: BotRegistry): boolean;

    /**
     * Determines whether the bot should accept a draw offered by the opponent.
     */
    shouldBotAcceptDraw(dfen: string, options?: BotOptions, registry?: BotRegistry): boolean;

    /**
     * Estimates pre-roll equity with a Rao-Blackwellized Monte-Carlo rollout.
     * For progressive use, call in batches (varying `seed`) and pool the per-batch results
     * (`rollouts` is the batch size and `standardError` lets you combine batches).
     * Returns a neutral `undecided = 1` result for an invalid DFEN.
     */
    estimateEquity(dfen: string, options?: { rollouts?: number, maxPlies?: number, seed?: number }): { whiteWin: number, blackWin: number, undecided: number, rollouts: number, standardError: number, varianceReductionVsVanilla: number };

    /**
     * Returns the canonical key (the DFEN of the position's symmetry-class representative),
     * shared by all symmetry-equivalent positions — useful as a cache key. `undefined` for an invalid DFEN.
     */
    canonicalKey(dfen: string): string | undefined;
}

export const DiceChess: DiceChessApi;
export const builtInBotRegistry: DiceChessApi["builtInBotRegistry"];
export const withOpeningBookBot: DiceChessApi["withOpeningBookBot"];
export const withTacticianBot: DiceChessApi["withTacticianBot"];
export const withoutBot: DiceChessApi["withoutBot"];
export const getAvailableBots: DiceChessApi["getAvailableBots"];
export const getBestMove: DiceChessApi["getBestMove"];
export const shouldBotOfferDouble: DiceChessApi["shouldBotOfferDouble"];
export const shouldBotAcceptDouble: DiceChessApi["shouldBotAcceptDouble"];
export const shouldBotOfferDraw: DiceChessApi["shouldBotOfferDraw"];
export const shouldBotAcceptDraw: DiceChessApi["shouldBotAcceptDraw"];
export const getLegalTurnTree: DiceChessApi["getLegalTurnTree"];
export const getPlayableDice: DiceChessApi["getPlayableDice"];
export const applyMove: DiceChessApi["applyMove"];
export const endTurn: DiceChessApi["endTurn"];
export const requiredRandomDice: DiceChessApi["requiredRandomDice"];
export const prepareRoll: DiceChessApi["prepareRoll"];
export const applyTurn: DiceChessApi["applyTurn"];

/** Normalizes Chess960 DFEN for interchange. Invalid input yields undefined. */
export function normalizeChess960Dfen(dfen: string): string | undefined;

/** Returns the starting DFEN for a Scharnagl number (0–959), or undefined for invalid input. */
export function chess960StartingDfen(number: number): string | undefined;

/** Applies a rolled Chess960 castling micro-move. Invalid input or unavailable castling yields undefined. */
export function applyChess960Castle(dfen: string, rook: string): string | undefined;

/** Complete legal turns in UCI_Chess960 notation. Invalid, finished, dice-less and forced-pass positions yield an empty tree. */
export function getChess960LegalTurnTree(dfen: string): MoveTree;

/**
 * Applies an exact complete UCI_Chess960 path from a rolled DFEN. An empty path is accepted for a forced pass.
 * The resulting DFEN has no dice. A king capture keeps the winner on move. Invalid input yields undefined.
 */
export function applyChess960Turn(dfen: string, moves: readonly string[]): string | undefined;
