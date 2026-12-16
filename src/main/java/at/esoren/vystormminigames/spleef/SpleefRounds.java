package at.esoren.vystormminigames.spleef;

import at.esoren.vystormminigames.course.Course;
import at.esoren.vystormminigames.course.Vec;
import at.esoren.vystormminigames.course.Mode;
import at.esoren.vystormminigames.course.Rules;
import at.esoren.vystormminigames.course.SpleefSettings;
import java.util.ArrayList;
import java.util.Collection;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Random;
import java.util.Set;
import java.util.UUID;
import java.util.function.BooleanSupplier;
import java.util.function.Consumer;
import java.util.function.Function;
import java.util.function.LongSupplier;
import java.util.function.Predicate;

/**
 * The spleef round engine, one round state per arena (port of {@code sims/mg-spleef/sm.js}, whose fuzzer showed each
 * of these rules to be needed): WAITING, COUNTDOWN, RUNNING, ENDED, RESTORING.
 * <ul>
 *   <li>One role per player across the plugin: queued, alive or out (watching) in one arena.</li>
 *   <li>Falls, leaves, quits and deaths are collected and applied together at the next {@link #tick()}: one left =
 *   winner; none left and at least two fell = a draw among them; none left and one fell = that one wins; everyone
 *   left or quit = a void round. Leaving and quitting never win.</li>
 *   <li>A quit counts as out at once; the player's state is given back right then (inside the quit event), exactly once,
 *   and the player is never put back into the round.</li>
 *   <li>Joining during a round queues for the next one. The countdown stops when the queue drops below the minimum
 *   that started it (2 for a vote start, else the arena's minimum). Vote to start: 60 % of the queue, at least 2.</li>
 *   <li>No countdown while the floor is not whole: a round marker is written before a round starts and removed when
 *   the floor is restored; a marker found at the start restores the floor first.</li>
 *   <li>Plugin disabled or arena closed: a void round, everyone gets their things back, the floor is restored at once.</li>
 * </ul>
 * No Bukkit types: the plugin acts through {@link Port}. Server thread.
 */
public final class SpleefRounds {
    public enum State { WAITING, COUNTDOWN, RUNNING, ENDED, RESTORING }

    /** QUEUED and VOTED are successes. */
    public enum JoinResult { QUEUED, ALREADY_QUEUED, IN_OTHER_ARENA, IN_RUN, FEATURE_OFF, NOT_AN_ARENA, CLOSED, DRAFT_NOT_ADMIN, NO_FLOOR, FULL, DEAD, IN_VEHICLE, BUSY;
        public boolean ok() { return this == QUEUED; }
    }

    public enum VoteResult { VOTED, STARTING, NOT_QUEUED, NOT_WAITING }

    /** Why a player is out. LEFT and QUIT never win a round. */
    public enum Why { FALL, REGION, OFF_FLOOR, DEATH, LEFT, QUIT;
        boolean fell() { return this != LEFT && this != QUIT; }
    }

    public enum Kind { WINNER, DRAW, VOID }

    /** How a round ended: one winner, a draw among several, or void (nobody won). */
    public record Outcome(Kind kind, List<UUID> winners) {
        public static Outcome winner(UUID p) { return new Outcome(Kind.WINNER, List.of(p)); }
        public static Outcome draw(Collection<UUID> ps) { return new Outcome(Kind.DRAW, List.copyOf(ps)); }
        public static Outcome nobody() { return new Outcome(Kind.VOID, List.of()); }
    }

    /** What happened, for messages and Bukkit events. */
    public sealed interface Notice {
        String arena();
        record Queued(String arena, UUID player, int queued, int needed) implements Notice {}
        record Unqueued(String arena, UUID player) implements Notice {}
        record CountdownStarted(String arena, int seconds, List<UUID> queue) implements Notice {}
        record Countdown(String arena, int secondsLeft, List<UUID> queue) implements Notice {}
        record CountdownCancelled(String arena, List<UUID> queue) implements Notice {}
        record RoundStarted(String arena, List<UUID> players, boolean test) implements Notice {}
        record PlayerOut(String arena, UUID player, Why why, int left, List<UUID> roster) implements Notice {}
        record RoundEnded(String arena, Outcome outcome, List<UUID> roster, boolean counts, boolean test) implements Notice {}
        record FloorRestored(String arena) implements Notice {}
    }

    /** What the engine does with players and blocks. Every call on the server thread. */
    public interface Port {
        /** Saves the player's state, gives the arena kit, survival, puts the player at the spawn; false = nothing changed. */
        boolean begin(UUID player, Course arena, Course.Exit spawn);
        /** The player is out: true when the player now watches as a spectator inside the arena (restored at round end), false when the state was given back now. */
        boolean eliminated(UUID player, Course arena);
        /** Gives the player's state back (the end of the player's part in a round); called once per begin. */
        void restore(UUID player, Course arena);
        /** Writes one floor block (decay: air) without physics. */
        default boolean spawnClear(Course arena, Vec feet) { return true; }
        default boolean worldLoaded(Course arena) { return true; }
        void block(Course arena, int x, int y, int z, String data);
        /** The round marker of an arena on disk. */
        void marker(String arena, boolean round);
    }

    /** How long the end of a round is shown before everyone gets their things back. */
    public static final long ENDED_NANOS = 3_000_000_000L;
    /** Share of the queue whose votes start the countdown (at least 2 players). */
    public static final double VOTE_SHARE = 0.6;
    public static final String AIR = "minecraft:air";

    final class Round {
        final String id;
        Course course;
        State state = State.WAITING;
        final List<UUID> queue = new ArrayList<>();
        final Set<UUID> votes = new HashSet<>();
        final Set<UUID> roster = new LinkedHashSet<>(), alive = new LinkedHashSet<>(), out = new LinkedHashSet<>(), done = new LinkedHashSet<>();
        final Map<UUID, Why> pending = new LinkedHashMap<>();
        final Map<UUID, Long> offFloorSince = new HashMap<>();
        int effectiveMin;
        long countdownEnd, startedAt, endedAt;
        int lastSecond;
        boolean test;
        boolean removed;
        DecayPlan plan;
        FloorTemplate.Cursor cursor;

        Round(Course course) { this.id = course.id(); this.course = course; }
    }

    private final LongSupplier clock;
    private final Port port;
    private final Map<String, Round> rounds = new LinkedHashMap<>();
    private final Map<String, FloorTemplate> floors = new HashMap<>();
    private final Map<UUID, String> where = new java.util.concurrent.ConcurrentHashMap<>();
    /**
     * The engine's monitor. Rounds are ticked on their arena's region thread and players' events arrive on their own
     * threads (Folia), so every public method holds it; {@link #busy} and {@link #arenaOf} read a concurrent map
     * without it (other engines ask them inside their own monitor). Spleef and ice-ball share one monitor, so no
     * order between two of them can deadlock.
     */
    private Object lock = this;

    /** Shares the monitor with another engine (before the first use). */
    public void shareLock(Object shared) { lock = shared == null ? this : shared; }

    /** The engine's monitor (for {@link #shareLock} of the next engine). */
    public Object monitor() { return lock; }

    private Consumer<Notice> notices = n -> {};
    private BooleanSupplier enabled = () -> true;
    private Function<UUID, JoinResult> refusals = p -> null;
    private Predicate<UUID> admins = p -> false;
    private Random random = new Random();
    private final Set<UUID> rematches = new HashSet<>();
    public boolean rematch(UUID player, boolean enabled) { synchronized (lock) {
        if (!enabled && rematches.remove(player)) return true;
        Round r = roundOf(player);
        if (r == null || r.test || !r.roster.contains(player)) return false;
        if (enabled) rematches.add(player); else rematches.remove(player);
        return true;
    }}
    private java.util.function.BiConsumer<UUID, Long> rimHint = (player, seconds) -> {};
    public void rimHint(java.util.function.BiConsumer<UUID, Long> hint) { synchronized (lock) { rimHint = hint; }}
    private Predicate<String> scanning = id -> false;
    public void scanning(Predicate<String> value) { synchronized (lock) { scanning = value; }}
    private int restoreBudget = 1000;

    public SpleefRounds(LongSupplier nanoClock, Port port) {
        this.clock = nanoClock;
        this.port = port;
    }

    // ------------------------------------------------------------------ wiring

    public void notices(Consumer<Notice> sink) { synchronized (lock) { notices = sink == null ? n -> {} : sink; }}
    /** Whether the spleef switch is on. */
    public void enabled(BooleanSupplier on) { synchronized (lock) { enabled = on; }}
    /** Reasons the server knows to refuse a join (in a run, dead, in a vehicle); null = none. */
    public void refusals(Function<UUID, JoinResult> r) { synchronized (lock) { refusals = r; }}
    /** Who may join draft arenas and start test rounds. */
    public void admins(Predicate<UUID> a) { synchronized (lock) { admins = a; }}
    public void random(Random r) { synchronized (lock) { random = r; }}
    /** Floor blocks written per tick while restoring. */
    public void restoreBudget(int blocks) { synchronized (lock) { restoreBudget = Math.max(1, blocks); }}

    /** The saved floor of an arena (null removes it). */
    public void floor(String arena, FloorTemplate floor) { synchronized (lock) {
        if (floor == null) floors.remove(arena); else floors.put(arena, floor);
    }}

    public void scanEnded(String arena) { synchronized (lock) {
        Round round = rounds.get(arena);
        if (round != null && enabled.getAsBoolean() && round.course.state() != Course.State.CLOSED) maybeCountdown(round);
    }}

    public Optional<FloorTemplate> floor(String arena) { synchronized (lock) { return Optional.ofNullable(floors.get(arena)); }}

    /**
     * Follows the loaded courses: new arenas get a round state; an arena that is gone, closed or no longer a spleef
     * arena ends its round (void, everyone restored, floor restored at once) and drops its queue; the others go on with
     * the new course object. With the switch off every round ends.
     */
    public void sync(Collection<Course> courses) { synchronized (lock) {
        Map<String, Course> arenas = new HashMap<>();
        for (Course c : courses) if (c.mode() == Mode.SPLEEF) arenas.put(c.id(), c);
        for (Round r : List.copyOf(rounds.values())) {
            Course now = arenas.get(r.id);
            if (now == null) {
                r.removed = true;
                stop(r);
                if (r.state != State.RESTORING) rounds.remove(r.id);
                continue;
            }
            r.removed = false;
            r.course = now;
            if (!enabled.getAsBoolean() || now.state() == Course.State.CLOSED) stop(r);
        }
        for (Course c : arenas.values()) rounds.computeIfAbsent(c.id(), id -> new Round(c));
    }}

    /** At the start: an arena whose marker survived a crash restores its floor before anything else. */
    public void recover(String arena) { synchronized (lock) {
        Round r = rounds.get(arena);
        if (r == null) return;
        r.state = State.RESTORING;
        r.cursor = new FloorTemplate.Cursor();
    }}

    // ------------------------------------------------------------------ views

    public Optional<State> state(String arena) { synchronized (lock) { return Optional.ofNullable(rounds.get(arena)).map(r -> r.state); }}
    public List<UUID> queue(String arena) { synchronized (lock) { Round r = rounds.get(arena); return r == null ? List.of() : List.copyOf(r.queue); }}
    public Set<UUID> alive(String arena) { synchronized (lock) { Round r = rounds.get(arena); return r == null ? Set.of() : Set.copyOf(r.alive); }}
    public Set<UUID> watching(String arena) { synchronized (lock) { Round r = rounds.get(arena); return r == null ? Set.of() : Set.copyOf(r.out); }}
    /** The players of the running (or ending) round of an arena: alive, out and done. */
    public Set<UUID> roster(String arena) { synchronized (lock) { Round r = rounds.get(arena); return r == null ? Set.of() : Set.copyOf(r.roster); }}
    /** Seconds left in the countdown (0 when none runs). */
    public int countdownLeft(String arena) { synchronized (lock) {
        Round r = rounds.get(arena);
        if (r == null || r.state != State.COUNTDOWN) return 0;
        return (int) Math.max(0, (r.countdownEnd - clock.getAsLong() + 999_999_999L) / 1_000_000_000L);
    }}
    /** Seconds since the round started (0 when none runs). */
    public long secondsRunning(String arena) { synchronized (lock) {
        Round r = rounds.get(arena);
        return r == null || r.state != State.RUNNING ? 0 : (clock.getAsLong() - r.startedAt) / 1_000_000_000L;
    }}
    /** Seconds until the floor starts to vanish (negative when it already does; 0 when no round runs). */
    public long secondsToDecay(String arena) { synchronized (lock) {
        Round r = rounds.get(arena);
        return r == null || r.state != State.RUNNING ? 0 : r.course.spleef().decaySeconds() - secondsRunning(arena);
    }}
    public boolean test(String arena) { synchronized (lock) { Round r = rounds.get(arena); return r != null && r.test; }}

    /** The arena a player is queued in or plays in. */
    public Optional<String> arenaOf(UUID player) { return Optional.ofNullable(where.get(player)); }

    /** Whether a player is queued or in a round (then no run may start, and no other queue). */
    public boolean busy(UUID player) { return where.containsKey(player); }

    /** Whether the player is alive in a running round. */
    public boolean playing(UUID player) { synchronized (lock) {
        Round r = roundOf(player);
        return r != null && r.state == State.RUNNING && r.alive.contains(player);
    }}

    /** Whether the player is out and watches the rest of the round. */
    public boolean watchingNow(UUID player) { synchronized (lock) { Round r = roundOf(player); return r != null && r.out.contains(player); }}

    /** The rules an alive player of a running round plays under (empty for everyone else). */
    public Optional<Rules> rulesOf(UUID player) { synchronized (lock) {
        Round r = roundOf(player);
        return r != null && r.state == State.RUNNING && r.alive.contains(player) ? Optional.of(r.course.rules()) : Optional.empty();
    }}

    /** The arena course of an alive or watching player. */
    public Optional<Course> courseOf(UUID player) { synchronized (lock) {
        Round r = roundOf(player);
        return r == null || !r.roster.contains(player) ? Optional.empty() : Optional.of(r.course);
    }}

    /** Whether this player may break this block now: alive in a running round and a floor block of its arena. */
    public boolean mayBreak(UUID player, int x, int y, int z) { synchronized (lock) {
        Round r = roundOf(player);
        if (r == null || r.state != State.RUNNING || !r.alive.contains(player)) return false;
        FloorTemplate floor = floors.get(r.id);
        return floor != null && floor.floor(x, y, z);
    }}

    /** Whether a round of this arena is running, ending or restoring (the floor must not be saved then). */
    public int restorePercent(String arena) { synchronized (lock) {
        Round r = rounds.get(arena);
        FloorTemplate floor = floors.get(arena);
        return r == null || r.cursor == null || floor == null ? 0 : r.cursor.written() * 100 / Math.max(1, floor.size());
    }}

    public boolean busyArena(String arena) { synchronized (lock) {
        Round r = rounds.get(arena);
        return r != null && r.state != State.WAITING && r.state != State.COUNTDOWN;
    }}

    public boolean stoppable(String arena) { synchronized (lock) {
        State state = state(arena).orElse(State.WAITING);
        return state == State.RUNNING || state == State.COUNTDOWN;
    }}

    private Round roundOf(UUID player) { String id = where.get(player); return id == null ? null : rounds.get(id); }

    // ------------------------------------------------------------------ players

    public JoinResult join(UUID player, Course arena) { synchronized (lock) {
        if (arena.mode() != Mode.SPLEEF) return JoinResult.NOT_AN_ARENA;
        if (!enabled.getAsBoolean()) return JoinResult.FEATURE_OFF;
        String at = where.get(player);
        if (at != null) return at.equals(arena.id()) ? JoinResult.ALREADY_QUEUED : JoinResult.IN_OTHER_ARENA;
        JoinResult refused = refusals.apply(player);
        if (refused != null) return refused;
        if (arena.state() == Course.State.CLOSED) return JoinResult.CLOSED;
        if (arena.state() == Course.State.DRAFT && !admins.test(player)) return JoinResult.DRAFT_NOT_ADMIN;
        if (arena.floorStale()) return JoinResult.NO_FLOOR;
        if (scanning.test(arena.id())) return JoinResult.BUSY;
        if (floors.get(arena.id()) == null) return JoinResult.NO_FLOOR;
        Round r = rounds.computeIfAbsent(arena.id(), id -> new Round(arena));
        r.queue.add(player);
        where.put(player, r.id);
        notices.accept(new Notice.Queued(r.id, player, r.queue.size(), r.course.spleef().minPlayers()));
        maybeCountdown(r);
        return JoinResult.QUEUED;
    }}

    /** {@code /games leave}: out of the queue, out of the round (counts as out, never wins), or done watching. */
    public boolean leave(UUID player) { synchronized (lock) {
        rematches.remove(player);
        Round r = roundOf(player);
        if (r == null) return false;
        if (r.queue.remove(player)) {
            r.votes.remove(player);
            where.remove(player);
            notices.accept(new Notice.Unqueued(r.id, player));
            checkCountdownMin(r);
            return true;
        }
        if (r.alive.contains(player)) { r.pending.putIfAbsent(player, Why.LEFT); return true; }
        if (r.out.remove(player) || r.done.remove(player)) { finishPlayer(r, player); return true; }
        return false;
    }}

    /** The player left the server: out of the queue, or out of the round with the state given back now. */
    public void quit(UUID player) { synchronized (lock) {
        rematches.remove(player);
        Round r = roundOf(player);
        if (r == null) return;
        if (r.queue.contains(player)) { leave(player); return; }
        if (r.alive.contains(player)) {
            r.pending.put(player, Why.QUIT);
            port.restore(player, r.course);   // inside the quit event, while the player can still be written
            return;
        }
        if (r.out.remove(player) || r.done.remove(player)) finishPlayer(r, player);
    }}

    /** An alive player fell below the lose height, left the arena, stood off the floor too long, or died. */
    public Object roundToken(UUID player) { synchronized (lock) {
        Round r = roundOf(player);
        return r != null && r.alive.contains(player) && !r.pending.containsKey(player) ? r.plan : null;
    }}

    public void out(UUID player, Why why) { synchronized (lock) {
        Round r = roundOf(player);
        if (r == null || r.state != State.RUNNING || !r.alive.contains(player)) return;
        r.pending.putIfAbsent(player, why);
    }}

    /** Where an alive player stands: on a block that is not floor (true) or not (false). */
    public long rimSeconds(UUID player) { synchronized (lock) {
        Round r = roundOf(player);
        Long since = r == null ? null : r.offFloorSince.get(player);
        return since == null ? -1 : Math.max(0, r.course.spleef().offFloorSeconds() - (clock.getAsLong() - since) / 1_000_000_000L);
    }}

    public void offFloor(UUID player, boolean off) { synchronized (lock) {
        Round r = roundOf(player);
        if (r == null || r.state != State.RUNNING || !r.alive.contains(player)) return;
        if (off) {
            if (r.offFloorSince.putIfAbsent(player, clock.getAsLong()) == null)
                rimHint.accept(player, (long) r.course.spleef().offFloorSeconds());
        } else r.offFloorSince.remove(player);
    }}

    /** {@code /games start}: a vote to start with fewer than the arena's minimum. */
    public VoteResult vote(UUID player) { synchronized (lock) {
        Round r = roundOf(player);
        if (r == null || !r.queue.contains(player)) return VoteResult.NOT_QUEUED;
        if (r.state != State.WAITING) return r.state == State.COUNTDOWN ? VoteResult.STARTING : VoteResult.NOT_WAITING;
        r.votes.add(player);
        maybeCountdown(r);
        return r.state == State.COUNTDOWN ? VoteResult.STARTING : VoteResult.VOTED;
    }}

    /** Votes still needed for a vote start (0 once the countdown runs). */
    public boolean voteUseful(UUID player) { synchronized (lock) {
        Round r = roundOf(player);
        return r != null && r.queue.contains(player) && r.state == State.WAITING && r.course.spleef().minPlayers() > 2;
    }}

    public int votesNeeded(String arena) { synchronized (lock) {
        Round r = rounds.get(arena);
        if (r == null || r.state != State.WAITING) return 0;
        int need = Math.max(2, (int) Math.ceil(r.queue.size() * VOTE_SHARE));
        return Math.max(0, need - r.votes.size());
    }}

    /**
     * An admin's test round alone (the arena menu's "Test round"): starts at once when nothing runs and nobody waits,
     * ends when the admin is out; no winner, nothing counts.
     */
    public JoinResult testRound(UUID admin, Course arena) { synchronized (lock) {
        if (arena.mode() != Mode.SPLEEF) return JoinResult.NOT_AN_ARENA;
        if (!enabled.getAsBoolean()) return JoinResult.FEATURE_OFF;
        if (where.containsKey(admin)) return JoinResult.ALREADY_QUEUED;
        JoinResult refused = refusals.apply(admin);
        if (refused != null) return refused;
        if (arena.floorStale()) return JoinResult.NO_FLOOR;
        if (scanning.test(arena.id())) return JoinResult.BUSY;
        if (floors.get(arena.id()) == null) return JoinResult.NO_FLOOR;
        Round r = rounds.computeIfAbsent(arena.id(), id -> new Round(arena));
        if (r.state != State.WAITING || !r.queue.isEmpty()) return JoinResult.BUSY;
        r.queue.add(admin);
        where.put(admin, r.id);
        r.test = true;
        startRound(r);
        return JoinResult.QUEUED;
    }}

    // ------------------------------------------------------------------ the clock

    /** Every server tick. */
    public void tick() { synchronized (lock) {
        long now = clock.getAsLong();
        for (Round r : List.copyOf(rounds.values())) tick(r, now);
    }}

    /** One arena's tick (on the arena's region thread); nothing for an arena without a round. */
    public void tick(String arena) { synchronized (lock) {
        Round r = rounds.get(arena);
        if (r != null) tick(r, clock.getAsLong());
    }}

    /** The arenas whose round needs the clock now: a countdown, a round, its end or the floor restore (not idle ones). */
    public List<String> ticking() { synchronized (lock) {
        List<String> out = new ArrayList<>();
        for (Round r : rounds.values()) if (r.state != State.WAITING) out.add(r.id);
        return out;
    }}

    /**
     * A round start handed to the player's thread (he stood elsewhere, Folia) could not save or prepare him: he never
     * played and has nothing to get back. With too few players left the round ends void, as when the start failed at once.
     */
    public void beginFailed(UUID player) { synchronized (lock) {
        Round r = roundOf(player);
        if (r == null || !r.alive.contains(player)) return;
        r.alive.remove(player);
        r.roster.remove(player);
        r.offFloorSince.remove(player);
        r.pending.remove(player);
        where.remove(player);
        if (r.state == State.RUNNING && (r.test ? r.alive.isEmpty() : r.alive.size() < 2)) finish(r, Outcome.nobody());
    }}

    private void tick(Round r, long now) {
        {
            processPending(r);
            switch (r.state) {
                case COUNTDOWN -> {
                    if (now >= r.countdownEnd) { startRound(r); break; }
                    int left = (int) ((r.countdownEnd - now + 999_999_999L) / 1_000_000_000L);
                    if (left != r.lastSecond) { r.lastSecond = left; notices.accept(new Notice.Countdown(r.id, left, List.copyOf(r.queue))); }
                }
                case RUNNING -> running(r, now);
                case ENDED -> { if (now - r.endedAt >= ENDED_NANOS) endRound(r); }
                case RESTORING -> restoring(r);
                case WAITING -> { }
            }
        }
    }

    private void running(Round r, long now) {
        FloorTemplate floor = floors.get(r.id);
        long elapsedMillis = (now - r.startedAt) / 1_000_000L;
        if (r.plan != null && floor != null)
            for (DecayPlan.Step s : r.plan.due(elapsedMillis)) port.block(r.course, s.x(), s.y(), s.z(), AIR);
        long limit = r.course.spleef().offFloorSeconds() * 1_000_000_000L;
        for (Map.Entry<UUID, Long> e : List.copyOf(r.offFloorSince.entrySet()))
            if (now - e.getValue() >= limit) r.pending.putIfAbsent(e.getKey(), Why.OFF_FLOOR);
    }

    private void restoring(Round r) {
        FloorTemplate floor = floors.get(r.id);
        if (floor == null || !port.worldLoaded(r.course)) return;
        if (floor.restore((x, y, z, data) -> port.block(r.course, x, y, z, data), r.cursor, restoreBudget)) {
            port.marker(r.id, false);
            r.state = State.WAITING;
            r.cursor = null;
            r.test = false;
            notices.accept(new Notice.FloorRestored(r.id));
            if (r.removed) rounds.remove(r.id);
            else maybeCountdown(r);
        }
    }

    private void maybeCountdown(Round r) {
        if (r.state != State.WAITING || floors.get(r.id) == null || r.course.floorStale() || scanning.test(r.id)) return;
        int min = r.course.spleef().minPlayers();
        boolean voted = r.queue.size() >= 2 && r.votes.size() >= Math.max(2, (int) Math.ceil(r.queue.size() * VOTE_SHARE));
        if (r.queue.size() < min && !voted) return;
        r.effectiveMin = r.queue.size() >= min ? min : 2;
        r.state = State.COUNTDOWN;
        int seconds = r.course.spleef().countdownSeconds();
        r.countdownEnd = clock.getAsLong() + seconds * 1_000_000_000L;
        r.lastSecond = seconds;
        notices.accept(new Notice.CountdownStarted(r.id, seconds, List.copyOf(r.queue)));
    }

    private void checkCountdownMin(Round r) {
        if (r.state != State.COUNTDOWN || r.queue.size() >= r.effectiveMin) return;
        r.state = State.WAITING;
        notices.accept(new Notice.CountdownCancelled(r.id, List.copyOf(r.queue)));
    }

    private void startRound(Round r) {
        FloorTemplate floor = floors.get(r.id);
        if (floor == null || r.course.floorStale()) { r.state = State.WAITING; return; }
        int n = Math.min(r.queue.size(), r.course.spleef().maxPlayers());
        List<Course.Exit> spawns = Spawns.place(n, r.course.spawns(), floor, feet -> port.spawnClear(r.course, feet));
        n = Math.min(n, spawns.size());
        if (n < (r.test ? 1 : 2)) {
            r.test = false;
            r.state = State.WAITING;
            notices.accept(new Notice.CountdownCancelled(r.id, List.copyOf(r.queue)));
            return;
        }
        List<UUID> players = new ArrayList<>(r.queue.subList(0, n));
        r.queue.removeAll(players);
        r.votes.removeAll(players);
        r.roster.clear(); r.alive.clear(); r.out.clear(); r.done.clear(); r.pending.clear(); r.offFloorSince.clear();
        port.marker(r.id, true);   // before anything breaks: a crash from here on restores the floor at the next start
        r.state = State.RUNNING;
        r.startedAt = clock.getAsLong();
        for (int i = 0; i < players.size(); i++) {
            UUID p = players.get(i);
            boolean began;
            try { began = port.begin(p, r.course, spawns.get(i)); } catch (RuntimeException failed) { began = false; }
            if (began) { r.roster.add(p); r.alive.add(p); }
            else where.remove(p);
        }
        SpleefSettings s = r.course.spleef();
        r.plan = DecayPlan.of(floor, s.decaySeconds() * 1000L, Math.round(s.ringSeconds() * 1000), random);
        notices.accept(new Notice.RoundStarted(r.id, List.copyOf(r.roster), r.test));
        if (r.test ? r.alive.isEmpty() : r.alive.size() < 2) finish(r, Outcome.nobody());
        else if (!r.queue.isEmpty()) for (UUID waiting : r.queue) notices.accept(new Notice.Queued(r.id, waiting, r.queue.size(), s.minPlayers()));
    }

    private void processPending(Round r) {
        if (r.pending.isEmpty()) return;
        Map<UUID, Why> batch = new LinkedHashMap<>();
        for (Map.Entry<UUID, Why> e : r.pending.entrySet()) if (r.alive.contains(e.getKey())) batch.put(e.getKey(), e.getValue());
        r.pending.clear();
        if (batch.isEmpty()) return;
        for (Map.Entry<UUID, Why> e : batch.entrySet()) {
            UUID p = e.getKey();
            r.alive.remove(p);
            r.offFloorSince.remove(p);
            if (e.getValue() == Why.QUIT) where.remove(p);   // restored in the quit event
            else if (e.getValue() == Why.LEFT) { port.restore(p, r.course); where.remove(p); }   // leaving means leaving, not watching
            else if (r.state == State.RUNNING && port.eliminated(p, r.course)) r.out.add(p);
            else where.remove(p);
            notices.accept(new Notice.PlayerOut(r.id, p, e.getValue(), r.alive.size(), List.copyOf(r.roster)));
        }
        if (r.state != State.RUNNING) return;
        if (r.test) { if (r.alive.isEmpty()) finish(r, Outcome.nobody()); return; }
        if (r.alive.size() == 1) { finish(r, Outcome.winner(r.alive.iterator().next())); return; }
        if (!r.alive.isEmpty()) return;
        List<UUID> fell = new ArrayList<>();
        for (Map.Entry<UUID, Why> e : batch.entrySet()) if (e.getValue().fell()) fell.add(e.getKey());
        finish(r, fell.size() >= 2 ? Outcome.draw(fell) : fell.size() == 1 ? Outcome.winner(fell.get(0)) : Outcome.nobody());
    }

    private void finish(Round r, Outcome outcome) {
        r.done.addAll(r.alive);
        r.alive.clear();
        r.offFloorSince.clear();
        r.state = State.ENDED;
        r.endedAt = clock.getAsLong();
        boolean counts = !r.test && outcome.kind() != Kind.VOID && r.roster.size() >= r.course.spleef().statsMinPlayers();
        notices.accept(new Notice.RoundEnded(r.id, outcome, List.copyOf(r.roster), counts, r.test));
    }

    /** ENDED is over: everybody still in the round gets their things back; the floor is restored next. */
    private void endRound(Round r) {
        List<UUID> again = r.roster.stream().filter(p -> !where.containsKey(p) || r.id.equals(where.get(p))).filter(rematches::remove).toList();
        for (UUID p : List.copyOf(r.out)) finishPlayer(r, p);
        for (UUID p : List.copyOf(r.done)) finishPlayer(r, p);
        r.out.clear();
        r.done.clear();
        r.roster.clear();
        r.plan = null;
        r.state = State.RESTORING;
        for (UUID p : again) join(p, r.course);
        r.cursor = new FloorTemplate.Cursor();
    }

    /** One player's part in a round is over: the state comes back (once). */
    private void finishPlayer(Round r, UUID p) {
        r.out.remove(p);
        r.done.remove(p);
        if (r.id.equals(where.get(p))) where.remove(p);
        port.restore(p, r.course);
    }

    /** Ends the round of an arena now (closed, deleted, switched off, plugin disabled): void, all restored, floor whole. */
    private void stop(Round r) {
        rematches.removeAll(r.roster);
        if (r.state == State.RUNNING) {
            processPendingQuitsOnly(r);
            finish(r, Outcome.nobody());
        }
        if (r.state == State.ENDED) endRound(r);
        for (UUID p : List.copyOf(r.queue)) { where.remove(p); notices.accept(new Notice.Unqueued(r.id, p)); }
        r.queue.clear();
        r.votes.clear();
        if (r.state == State.COUNTDOWN) r.state = State.WAITING;
        if (r.state == State.RESTORING) {
            FloorTemplate floor = floors.get(r.id);
            if (floor == null || !port.worldLoaded(r.course)) return;
            if (!floor.restore((x, y, z, data) -> port.block(r.course, x, y, z, data), r.cursor, restoreBudget)) return;
            port.marker(r.id, false);
            r.state = State.WAITING;
            r.cursor = null;
            r.test = false;
        }
    }

    /** Before a forced end: quitters already got their things back and must not be restored again. */
    private void processPendingQuitsOnly(Round r) {
        for (Map.Entry<UUID, Why> e : List.copyOf(r.pending.entrySet()))
            if (e.getValue() == Why.QUIT && r.alive.remove(e.getKey())) where.remove(e.getKey());
        r.pending.clear();
    }

    /** The plugin is disabled or the server stops: every round ends now. */
    public void stopAll() { synchronized (lock) { for (Round r : List.copyOf(rounds.values())) stop(r); }}

    /** Ends one arena's round now (an admin action). */
    public void stop(String arena) { synchronized (lock) { Round r = rounds.get(arena); if (r != null) stop(r); }}

    /** The round state of an arena (tests check the engine's invariants on it). */
    Round round(String arena) { return rounds.get(arena); }

    /** Every player with a role, by arena (tests). */
    Map<UUID, String> roles() { return Map.copyOf(where); }
}
