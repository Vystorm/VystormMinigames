package at.esoren.vystormminigames.iceball;

import at.esoren.vystormminigames.course.Course;
import at.esoren.vystormminigames.course.IceSettings;
import at.esoren.vystormminigames.course.Mode;
import at.esoren.vystormminigames.course.Vec;
import java.util.ArrayList;
import java.util.Collection;
import java.util.Collections;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Random;
import java.util.Set;
import java.util.TreeMap;
import java.util.UUID;
import java.util.function.BooleanSupplier;
import java.util.function.Consumer;
import java.util.function.Function;
import java.util.function.LongSupplier;
import java.util.function.Predicate;

/**
 * The ice-ball round engine, one state per arena: WAITING, COUNTDOWN, RUNNING, ENDED. There is no lobby: a player who
 * joins is put into the arena at once (state saved, inventory put away) and waits there; when enough players are in,
 * a countdown runs and the round starts where they stand (teams first go to their team spawns).
 * <ul>
 *   <li>Hearts are the lives: every player starts with the arena's hearts; an opponent's hit costs the arena's hit
 *   value; nothing heals during the round. At zero the player is out and watches (or gets the state back).</li>
 *   <li>Teams (optional): the players are shared out evenly and at random at the round start; hits on a team mate do
 *   nothing; a team is out when all its members are.</li>
 *   <li>The round ends when one player (one team) is left, or at the timer: then the most hearts left win (teams: the
 *   sum), a tie goes to the most hits, a tie after that is a draw. Leaving and quitting never win.</li>
 *   <li>Refill points give ice balls to an alive player who steps on them and are empty for the arena's refill time;
 *   team points only for their team. An optional automatic refill tops every alive player up by one ball at a time,
 *   never above the starting kit.</li>
 *   <li>Highscore arenas ({@link IceSettings#highscore()}) lose no hearts and nobody is out by hits: every hit scores
 *   the arena's points for the thrower, the hit player cannot be scored on again for {@link #HIT_IMMUNITY_NANOS}; at
 *   the timer the highest score wins (teams: the sum of the members), a tie goes to the fewest times hit, a tie after
 *   that is a draw. The mode is taken at the round start: a change in the menu applies to the next round.</li>
 * </ul>
 * No Bukkit types: the plugin acts through {@link Port}. Game time ({@code TickClock}), server thread.
 */
public final class IceRounds {
    public enum State { WAITING, COUNTDOWN, RUNNING, ENDED }

    public enum JoinResult { JOINED, ALREADY_JOINED, IN_OTHER_ARENA, IN_RUN, FEATURE_OFF, NOT_AN_ARENA, CLOSED, DRAFT_NOT_ADMIN,
        NO_SPAWNS, FULL, RUNNING, DEAD, IN_VEHICLE, BUSY;
        public boolean ok() { return this == JOINED; }
    }

    /** Why a player is out. LEFT and QUIT never win. */
    public enum Why { HEARTS, REGION, DEATH, LEFT, QUIT }

    /** What a hit did: nothing, a team mate, hearts lost, out, points scored (highscore), or the target was just hit (highscore). */
    public enum Hit { NONE, FRIENDLY, HIT, OUT, SCORED, IMMUNE }

    public enum Kind { WINNER, DRAW, VOID }

    /** How a round ended; {@code team} is the winning team (0 without teams or for a draw/void). */
    public record Outcome(Kind kind, List<UUID> winners, int team, boolean timeUp) {
        public static Outcome nobody(boolean timeUp) { return new Outcome(Kind.VOID, List.of(), 0, timeUp); }
    }

    public sealed interface Notice {
        String arena();
        record Joined(String arena, UUID player, int joined, int needed) implements Notice {}
        record Left(String arena, UUID player) implements Notice {}
        record CountdownStarted(String arena, int seconds, List<UUID> players) implements Notice {}
        record Countdown(String arena, int secondsLeft, List<UUID> players) implements Notice {}
        record CountdownCancelled(String arena, List<UUID> players) implements Notice {}
        record RoundStarted(String arena, List<UUID> players, Map<UUID, Integer> teams, boolean test) implements Notice {}
        record Struck(String arena, UUID shooter, UUID target, int halfHeartsLeft) implements Notice {}
        record PlayerOut(String arena, UUID player, Why why, UUID by, List<UUID> roster) implements Notice {}
        record Refilled(String arena, UUID player, int spot, int amount) implements Notice {}
        /** A highscore hit: {@code points} for the shooter, who now has {@code total}. */
        record Scored(String arena, UUID shooter, UUID target, int points, int total) implements Notice {}
        /** The last seconds of a running round (10 down to 1), once per second, to everyone still in the round. */
        record FinalSeconds(String arena, int secondsLeft, List<UUID> players) implements Notice {}
        /**
         * The round is over. {@code scores} are the points of everyone still in the arena (highscore rounds; empty in
         * elimination rounds); players who left or quit are not in it.
         */
        record RoundEnded(String arena, Outcome outcome, List<UUID> roster, boolean counts, boolean test,
                          boolean highscore, Map<UUID, Integer> scores) implements Notice {}
    }

    /** What the engine does with players. Every call on the server thread. */
    public interface Port {
        /** Saves the player's state, puts the inventory away and the player into the arena at this spawn; false = nothing changed. */
        boolean enter(UUID player, Course arena, Course.Spot spawn);
        /** The round starts: kit, hearts, team look; the player stands at this spawn. */
        void begin(UUID player, Course arena, Course.Spot spawn, int team, int halfHearts);
        /** The player was hit: show the hearts left (never 0: an out player is {@link #eliminated}). */
        void hearts(UUID player, int halfHearts, UUID shooter);
        /** The player is out: true when the player now watches inside the arena (restored at round end), false when the state was given back now. */
        boolean eliminated(UUID player, Course arena);
        /** Gives the player's state back (the end of the player's part); once per enter. */
        void restore(UUID player, Course arena);
        /** Ice balls from a refill point. */
        void refill(UUID player, Course arena, int amount);
        /** A highscore hit: show it on the target (it stays in the game) and tell the shooter. */
        void scored(UUID target, UUID shooter, int points);
        /** The automatic refill: one ice ball when the player holds fewer than {@code upTo}. */
        void topUp(UUID player, Course arena, int upTo);
    }

    /** How long the end of a round is shown before everyone gets their things back. */
    public static final long ENDED_NANOS = 3_000_000_000L;
    /** A refill point is picked up within this horizontal distance (blocks) of its centre and 1.5 blocks up or down. */
    public static final double PICKUP_RADIUS = 1.2, PICKUP_HEIGHT = 1.5;
    /** Highscore: after a hit the player cannot be scored on again for this long (no multi-hit spam). */
    public static final long HIT_IMMUNITY_NANOS = 1_000_000_000L;
    /** Highscore: the health bar stays full (hearts mean nothing there). */
    static final int FULL_HALF_HEARTS = 20;
    /** The last seconds that are counted down. */
    public static final int FINAL_SECONDS = 10;

    final class Round {
        final String id;
        Course course;
        State state = State.WAITING;
        final List<UUID> joined = new ArrayList<>();
        final Set<UUID> roster = new LinkedHashSet<>(), alive = new LinkedHashSet<>(), out = new LinkedHashSet<>();
        final Map<UUID, Integer> hearts = new HashMap<>(), hits = new HashMap<>(), teams = new HashMap<>();
        final Map<Integer, Long> refillReady = new HashMap<>();
        /** Highscore: points, times hit, immune until (nanos); automatic refill: next ball at (nanos). */
        final Map<UUID, Integer> points = new HashMap<>(), taken = new HashMap<>();
        final Map<UUID, Long> immuneUntil = new HashMap<>(), nextBall = new HashMap<>();
        int teamCount;
        long countdownEnd, startedAt, endedAt;
        int lastSecond, lastFinal;
        boolean test, highscore;
        Round(Course course) { this.id = course.id(); this.course = course; }
    }

    private final LongSupplier clock;
    private final Port port;
    private final Map<String, Round> rounds = new LinkedHashMap<>();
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

    public IceRounds(LongSupplier nanoClock, Port port) {
        this.clock = nanoClock;
        this.port = port;
    }

    public void notices(Consumer<Notice> sink) { synchronized (lock) { notices = sink == null ? n -> {} : sink; }}
    public void enabled(BooleanSupplier on) { synchronized (lock) { enabled = on; }}
    public void refusals(Function<UUID, JoinResult> r) { synchronized (lock) { refusals = r; }}
    public void admins(Predicate<UUID> a) { synchronized (lock) { admins = a; }}
    public void random(Random r) { synchronized (lock) { random = r; }}

    /** Follows the loaded courses: an arena that is gone, closed or switched off ends its round (void, everyone restored). */
    public void sync(Collection<Course> courses) { synchronized (lock) {
        Map<String, Course> arenas = new HashMap<>();
        for (Course c : courses) if (c.mode() == Mode.ICEBALL) arenas.put(c.id(), c);
        for (Round r : List.copyOf(rounds.values())) {
            Course now = arenas.get(r.id);
            if (now == null) { stop(r); rounds.remove(r.id); continue; }
            r.course = now;
            if (!enabled.getAsBoolean() || now.state() == Course.State.CLOSED) stop(r);
        }
        for (Course c : arenas.values()) rounds.computeIfAbsent(c.id(), id -> new Round(c));
    }}

    // ------------------------------------------------------------------ views

    public Optional<State> state(String arena) { synchronized (lock) { return Optional.ofNullable(rounds.get(arena)).map(r -> r.state); }}
    public List<UUID> joined(String arena) { synchronized (lock) { Round r = rounds.get(arena); return r == null ? List.of() : List.copyOf(r.joined); }}
    public Set<UUID> alive(String arena) { synchronized (lock) { Round r = rounds.get(arena); return r == null ? Set.of() : Set.copyOf(r.alive); }}
    public Set<UUID> watching(String arena) { synchronized (lock) { Round r = rounds.get(arena); return r == null ? Set.of() : Set.copyOf(r.out); }}
    public Set<UUID> roster(String arena) { synchronized (lock) { Round r = rounds.get(arena); return r == null ? Set.of() : Set.copyOf(r.roster); }}
    public boolean test(String arena) { synchronized (lock) { Round r = rounds.get(arena); return r != null && r.test; }}
    public Optional<String> arenaOf(UUID player) { return Optional.ofNullable(where.get(player)); }
    /** Whether a player is in an arena (waiting, playing or watching): no run, no other arena. */
    public boolean busy(UUID player) { return where.containsKey(player); }
    public boolean playing(UUID player) { synchronized (lock) { Round r = roundOf(player); return r != null && r.state == State.RUNNING && r.alive.contains(player); }}
    public boolean waiting(UUID player) { synchronized (lock) { Round r = roundOf(player); return r != null && r.joined.contains(player); }}
    public boolean watchingNow(UUID player) { synchronized (lock) { Round r = roundOf(player); return r != null && r.out.contains(player); }}
    public Optional<Course> courseOf(UUID player) { synchronized (lock) { Round r = roundOf(player); return r == null ? Optional.empty() : Optional.of(r.course); }}
    /** Half hearts left (0 when not in a round). */
    public int halfHearts(UUID player) { synchronized (lock) { Round r = roundOf(player); return r == null ? 0 : r.hearts.getOrDefault(player, 0); }}
    public int hits(UUID player) { synchronized (lock) { Round r = roundOf(player); return r == null ? 0 : r.hits.getOrDefault(player, 0); }}
    /** Whether the running (or just ended) round of an arena is a highscore round. */
    public boolean highscore(String arena) { synchronized (lock) { Round r = rounds.get(arena); return r != null && r.highscore && (r.state == State.RUNNING || r.state == State.ENDED); }}
    /** Highscore points of the player in the current round (0 when not in one). */
    public int points(UUID player) { synchronized (lock) { Round r = roundOf(player); return r == null ? 0 : r.points.getOrDefault(player, 0); }}
    /** How often the player was hit in the current highscore round. */
    public int timesHit(UUID player) { synchronized (lock) { Round r = roundOf(player); return r == null ? 0 : r.taken.getOrDefault(player, 0); }}
    /** Whether the player was just hit and cannot be scored on yet (highscore). */
    public boolean immune(UUID player) { synchronized (lock) { Round r = roundOf(player); return r != null && r.immuneUntil.getOrDefault(player, Long.MIN_VALUE) > clock.getAsLong(); }}
    /** Points of every player of the round, highest first (ties: fewer times hit first). */
    public List<Map.Entry<UUID, Integer>> ranking(String arena) { synchronized (lock) {
        Round r = rounds.get(arena);
        if (r == null) return List.of();
        List<Map.Entry<UUID, Integer>> out = new ArrayList<>();
        for (UUID p : r.roster) if (r.id.equals(where.get(p))) out.add(Map.entry(p, r.points.getOrDefault(p, 0)));
        out.sort((x, y) -> x.getValue().equals(y.getValue())
                ? Integer.compare(r.taken.getOrDefault(x.getKey(), 0), r.taken.getOrDefault(y.getKey(), 0))
                : Integer.compare(y.getValue(), x.getValue()));
        return out;
    }}
    /** Sum of the points of a team's members (also of members who are out but still in the arena). */
    public int teamPoints(String arena, int team) { synchronized (lock) {
        Round r = rounds.get(arena);
        if (r == null) return 0;
        int sum = 0;
        for (UUID p : r.roster) if (r.teams.getOrDefault(p, 0) == team && r.id.equals(where.get(p))) sum += r.points.getOrDefault(p, 0);
        return sum;
    }}
    /** The player's team in the running round (0 = no teams). */
    public int team(UUID player) { synchronized (lock) { Round r = roundOf(player); return r == null ? 0 : r.teams.getOrDefault(player, 0); }}
    public int teamCount(String arena) { synchronized (lock) { Round r = rounds.get(arena); return r == null ? 0 : r.teamCount; }}
    /** Half hearts of a team's alive members. */
    public int teamHalfHearts(String arena, int team) { synchronized (lock) {
        Round r = rounds.get(arena);
        if (r == null) return 0;
        int sum = 0;
        for (UUID p : r.alive) if (r.teams.getOrDefault(p, 0) == team) sum += r.hearts.getOrDefault(p, 0);
        return sum;
    }}
    public int countdownLeft(String arena) { synchronized (lock) {
        Round r = rounds.get(arena);
        if (r == null || r.state != State.COUNTDOWN) return 0;
        return (int) Math.max(0, (r.countdownEnd - clock.getAsLong() + 999_999_999L) / 1_000_000_000L);
    }}
    /** Seconds left on the round timer (0 when no round runs). */
    public long secondsLeft(String arena) { synchronized (lock) {
        Round r = rounds.get(arena);
        if (r == null || r.state != State.RUNNING) return 0;
        long end = r.startedAt + r.course.ice().roundSeconds() * 1_000_000_000L;
        return Math.max(0, (end - clock.getAsLong() + 999_999_999L) / 1_000_000_000L);
    }}
    /** Whether refill point {@code index} has ice balls now (always outside a running round). */
    public boolean refillReady(String arena, int index) { synchronized (lock) {
        Round r = rounds.get(arena);
        return r == null || r.state != State.RUNNING || r.refillReady.getOrDefault(index, 0L) <= clock.getAsLong();
    }}
    public boolean stoppable(String arena) { synchronized (lock) { State s = state(arena).orElse(State.WAITING); return s == State.RUNNING || s == State.COUNTDOWN || !joined(arena).isEmpty(); }}

    private Round roundOf(UUID player) { String id = where.get(player); return id == null ? null : rounds.get(id); }

    // ------------------------------------------------------------------ players

    public JoinResult join(UUID player, Course arena) { synchronized (lock) { return join(player, arena, false); }}

    /** An admin's test round alone: starts at once (no countdown), ends at the timer or on leaving; nothing counts. */
    public JoinResult testRound(UUID admin, Course arena) { synchronized (lock) { return join(admin, arena, true); }}

    private JoinResult join(UUID player, Course arena, boolean test) {
        if (arena.mode() != Mode.ICEBALL) return JoinResult.NOT_AN_ARENA;
        if (!enabled.getAsBoolean()) return JoinResult.FEATURE_OFF;
        String at = where.get(player);
        if (at != null) return at.equals(arena.id()) ? JoinResult.ALREADY_JOINED : JoinResult.IN_OTHER_ARENA;
        JoinResult refused = refusals.apply(player);
        if (refused != null) return refused;
        if (arena.state() == Course.State.CLOSED) return JoinResult.CLOSED;
        if ((test || arena.state() == Course.State.DRAFT) && !admins.test(player)) return JoinResult.DRAFT_NOT_ADMIN;
        if (arena.iceSpawns().isEmpty()) return JoinResult.NO_SPAWNS;
        Round r = rounds.computeIfAbsent(arena.id(), id -> new Round(arena));
        if (r.state == State.RUNNING || r.state == State.ENDED) return JoinResult.RUNNING;
        if (test && !r.joined.isEmpty()) return JoinResult.BUSY;
        if (r.joined.size() >= arena.ice().maxPlayers()) return JoinResult.FULL;
        Course.Spot spawn = arena.iceSpawns().get(r.joined.size() % arena.iceSpawns().size());
        boolean entered;
        try { entered = port.enter(player, arena, spawn); } catch (RuntimeException failed) { entered = false; }
        if (!entered) return JoinResult.BUSY;
        r.joined.add(player);
        where.put(player, r.id);
        if (test) { r.test = true; startRound(r); return JoinResult.JOINED; }
        notices.accept(new Notice.Joined(r.id, player, r.joined.size(), arena.ice().minPlayers()));
        maybeCountdown(r);
        return JoinResult.JOINED;
    }

    /** {@code /games leave}: out of the waiting group, out of the round (never wins), or done watching. */
    public boolean leave(UUID player) { synchronized (lock) { return gone(player, Why.LEFT); }}

    /** The player left the server: the state is given back now (inside the quit event). */
    public void quit(UUID player) { synchronized (lock) { gone(player, Why.QUIT); }}

    private boolean gone(UUID player, Why why) {
        Round r = roundOf(player);
        if (r == null) return false;
        if (r.joined.remove(player)) {
            where.remove(player);
            port.restore(player, r.course);
            notices.accept(new Notice.Left(r.id, player));
            if (r.state == State.COUNTDOWN && r.joined.size() < r.course.ice().minPlayers()) {
                r.state = State.WAITING;
                notices.accept(new Notice.CountdownCancelled(r.id, List.copyOf(r.joined)));
            }
            return true;
        }
        if (r.alive.contains(player)) {
            r.alive.remove(player);
            where.remove(player);
            port.restore(player, r.course);
            notices.accept(new Notice.PlayerOut(r.id, player, why, null, List.copyOf(r.roster)));
            checkEnd(r);
            return true;
        }
        if (r.out.remove(player)) { where.remove(player); port.restore(player, r.course); return true; }
        return false;
    }

    /** An alive player left the arena region or died: out. */
    public void out(UUID player, Why why) { synchronized (lock) {
        Round r = roundOf(player);
        if (r == null || r.state != State.RUNNING || !r.alive.contains(player)) return;
        eliminate(r, player, why, null);
        checkEnd(r);
    }}

    /** A waiting player walked out of the arena: no longer waiting. */
    public void leftArena(UUID player) { synchronized (lock) {
        Round r = roundOf(player);
        if (r == null) return;
        if (r.joined.contains(player)) leave(player);
        else if (r.alive.contains(player)) out(player, Why.REGION);
    }}

    /**
     * An ice ball of {@code shooter} hit {@code target}. Only counts when both are alive in the same running round and
     * not team mates; the hit costs the arena's hit value, at zero hearts the target is out.
     */
    public Hit hit(UUID shooter, UUID target) { synchronized (lock) {
        Round r = roundOf(target);
        if (r == null || r.state != State.RUNNING || shooter == null || shooter.equals(target)) return Hit.NONE;
        // a ball still in the air counts when its thrower got out meanwhile
        if (!r.alive.contains(target) || !r.roster.contains(shooter)) return Hit.NONE;
        if (r.teamCount >= 2 && r.teams.getOrDefault(shooter, 0).equals(r.teams.getOrDefault(target, -1))) return Hit.FRIENDLY;
        if (r.highscore) return score(r, shooter, target);
        int left = Math.max(0, r.hearts.getOrDefault(target, 0) - r.course.ice().hitHalfHearts());
        r.hearts.put(target, left);
        r.hits.merge(shooter, 1, Integer::sum);
        if (left > 0) {
            port.hearts(target, left, shooter);
            notices.accept(new Notice.Struck(r.id, shooter, target, left));
            return Hit.HIT;
        }
        eliminate(r, target, Why.HEARTS, shooter);
        checkEnd(r);
        return Hit.OUT;
    }}

    private Hit score(Round r, UUID shooter, UUID target) {
        long now = clock.getAsLong();
        if (r.immuneUntil.getOrDefault(target, Long.MIN_VALUE) > now) return Hit.IMMUNE;
        r.immuneUntil.put(target, now + HIT_IMMUNITY_NANOS);
        int points = r.course.ice().hitPoints();
        int total = r.points.merge(shooter, points, Integer::sum);
        r.taken.merge(target, 1, Integer::sum);
        r.hits.merge(shooter, 1, Integer::sum);
        port.scored(target, shooter, points);
        notices.accept(new Notice.Scored(r.id, shooter, target, points, total));
        return Hit.SCORED;
    }

    /** An alive player stands at {@code feet}: a ready refill point there (of the player's team or for all) gives ice balls. */
    public boolean touch(UUID player, Vec feet) { synchronized (lock) {
        Round r = roundOf(player);
        if (r == null || r.state != State.RUNNING || !r.alive.contains(player)) return false;
        List<Course.Spot> spots = r.course.refills();
        long now = clock.getAsLong();
        int team = r.teams.getOrDefault(player, 0);
        for (int i = 0; i < spots.size(); i++) {
            Course.Spot s = spots.get(i);
            if (r.teamCount >= 2 && s.team() != 0 && s.team() != team) continue;
            if (r.refillReady.getOrDefault(i, 0L) > now) continue;
            double dx = feet.x() - s.feet().x(), dz = feet.z() - s.feet().z(), dy = feet.y() - s.feet().y();
            if (dx * dx + dz * dz > PICKUP_RADIUS * PICKUP_RADIUS || Math.abs(dy) > PICKUP_HEIGHT) continue;
            r.refillReady.put(i, now + r.course.ice().refillSeconds() * 1_000_000_000L);
            int amount = r.course.ice().refillAmount();
            port.refill(player, r.course, amount);
            notices.accept(new Notice.Refilled(r.id, player, i, amount));
            return true;
        }
        return false;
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

    /** The arenas whose round needs the clock now: a countdown, a round or its end (not idle ones). */
    public List<String> ticking() { synchronized (lock) {
        List<String> out = new ArrayList<>();
        for (Round r : rounds.values()) if (r.state != State.WAITING) out.add(r.id);
        return out;
    }}

    private void tick(Round r, long now) {
        {
            switch (r.state) {
                case COUNTDOWN -> {
                    if (now >= r.countdownEnd) { startRound(r); break; }
                    int left = (int) ((r.countdownEnd - now + 999_999_999L) / 1_000_000_000L);
                    if (left != r.lastSecond) { r.lastSecond = left; notices.accept(new Notice.Countdown(r.id, left, List.copyOf(r.joined))); }
                }
                case RUNNING -> {
                    if (now - r.startedAt >= r.course.ice().roundSeconds() * 1_000_000_000L) { timeUp(r); break; }
                    int left = (int) secondsLeft(r.id);
                    if (left <= FINAL_SECONDS && left > 0 && left != r.lastFinal) {
                        r.lastFinal = left;
                        notices.accept(new Notice.FinalSeconds(r.id, left, inArena(r)));
                    }
                    autoRefill(r, now);
                }
                case ENDED -> { if (now - r.endedAt >= ENDED_NANOS) endRound(r); }
                case WAITING -> { }
            }
        }
    }

    /** One ice ball for every alive player whose automatic refill is due (setting 0 = off). */
    private void autoRefill(Round r, long now) {
        int every = r.course.ice().autoRefillSeconds();
        if (every <= 0) { r.nextBall.clear(); return; }
        for (UUID p : List.copyOf(r.alive)) {
            Long due = r.nextBall.get(p);
            if (due == null) { r.nextBall.put(p, now + every * 1_000_000_000L); continue; }
            if (due > now) continue;
            r.nextBall.put(p, now + every * 1_000_000_000L);
            try { port.topUp(p, r.course, r.course.ice().projectiles()); } catch (RuntimeException ignored) { /* the next one comes anyway */ }
        }
    }

    /** Everyone of the round still in the arena (alive or watching). */
    private List<UUID> inArena(Round r) {
        List<UUID> out = new ArrayList<>();
        for (UUID p : r.roster) if (r.id.equals(where.get(p))) out.add(p);
        return out;
    }

    private void maybeCountdown(Round r) {
        if (r.state != State.WAITING || r.joined.size() < r.course.ice().minPlayers()) return;
        r.state = State.COUNTDOWN;
        int seconds = r.course.ice().countdownSeconds();
        r.countdownEnd = clock.getAsLong() + seconds * 1_000_000_000L;
        r.lastSecond = seconds;
        notices.accept(new Notice.CountdownStarted(r.id, seconds, List.copyOf(r.joined)));
    }

    /** Teams for a round: the players in random order, dealt out in turn (sizes differ by at most one). */
    static Map<UUID, Integer> deal(List<UUID> players, int teams, Random random) {
        Map<UUID, Integer> out = new LinkedHashMap<>();
        if (teams < 2) return out;
        List<UUID> order = new ArrayList<>(players);
        Collections.shuffle(order, random);
        for (int i = 0; i < order.size(); i++) out.put(order.get(i), i % teams + 1);
        return out;
    }

    /** The spawns of a team: its own points, else the shared ones (team 0), else all. */
    static List<Course.Spot> spawnsFor(List<Course.Spot> spawns, int team) {
        List<Course.Spot> own = spawns.stream().filter(s -> team > 0 && s.team() == team).toList();
        if (!own.isEmpty()) return own;
        List<Course.Spot> shared = spawns.stream().filter(s -> s.team() == 0).toList();
        return shared.isEmpty() ? spawns : shared;
    }

    private void startRound(Round r) {
        List<UUID> players = new ArrayList<>(r.joined);
        IceSettings s = r.course.ice();
        if (players.size() < (r.test ? 1 : 2) || r.course.iceSpawns().isEmpty()) {
            r.state = State.WAITING;
            r.test = false;
            notices.accept(new Notice.CountdownCancelled(r.id, List.copyOf(r.joined)));
            return;
        }
        r.joined.clear();
        clearRound(r);
        r.highscore = s.highscore();
        r.lastFinal = 0;
        r.teamCount = s.teamPlay() && !r.test ? Math.min(s.teams(), players.size()) : 0;
        if (r.teamCount < 2) r.teamCount = 0;
        r.teams.putAll(deal(players, r.teamCount, random));
        r.state = State.RUNNING;
        r.startedAt = clock.getAsLong();
        Map<Integer, Integer> used = new HashMap<>();
        int startHearts = r.highscore ? FULL_HALF_HEARTS : s.halfHearts();
        for (UUID p : players) {
            int team = r.teams.getOrDefault(p, 0);
            List<Course.Spot> spawns = spawnsFor(r.course.iceSpawns(), team);
            int n = used.merge(team, 1, Integer::sum) - 1;
            try { port.begin(p, r.course, spawns.get(n % spawns.size()), team, startHearts); }
            catch (RuntimeException failed) { where.remove(p); port.restore(p, r.course); continue; }
            r.roster.add(p);
            r.alive.add(p);
            r.hearts.put(p, startHearts);
        }
        notices.accept(new Notice.RoundStarted(r.id, List.copyOf(r.roster), Map.copyOf(r.teams), r.test));
        if (r.test ? r.alive.isEmpty() : r.alive.size() < 2) finish(r, Outcome.nobody(false));
        else checkEnd(r);
    }

    private void eliminate(Round r, UUID p, Why why, UUID by) {
        r.alive.remove(p);
        r.hearts.put(p, 0);
        if (port.eliminated(p, r.course)) r.out.add(p);
        else where.remove(p);
        notices.accept(new Notice.PlayerOut(r.id, p, why, by, List.copyOf(r.roster)));
    }

    /** One player (one team) left wins; nobody left = void. */
    private void checkEnd(Round r) {
        if (r.state != State.RUNNING) return;
        if (r.test) { if (r.alive.isEmpty()) finish(r, Outcome.nobody(false)); return; }
        if (r.alive.isEmpty()) { finish(r, Outcome.nobody(false)); return; }
        if (r.teamCount >= 2) {
            Set<Integer> teamsLeft = new java.util.HashSet<>();
            for (UUID p : r.alive) teamsLeft.add(r.teams.getOrDefault(p, 0));
            if (teamsLeft.size() == 1) {
                int team = teamsLeft.iterator().next();
                finish(r, new Outcome(Kind.WINNER, members(r, team), team, false));
            }
        } else if (r.alive.size() == 1) finish(r, new Outcome(Kind.WINNER, List.copyOf(r.alive), 0, false));
    }

    private List<UUID> members(Round r, int team) {
        List<UUID> out = new ArrayList<>();
        for (UUID p : r.roster) if (r.teams.getOrDefault(p, 0) == team && where.containsKey(p) && r.id.equals(where.get(p))) out.add(p);
        return out;
    }

    /** The timer ran out: most hearts left (teams: the sum of alive members), then most hits; else a draw. */
    private void timeUp(Round r) {
        if (r.test) { finish(r, Outcome.nobody(true)); return; }
        if (r.highscore) { highscoreTimeUp(r); return; }
        if (r.teamCount >= 2) {
            Map<Integer, int[]> score = new TreeMap<>();   // team -> {hearts, hits}
            for (UUID p : r.roster) {
                int team = r.teams.getOrDefault(p, 0);
                int[] s = score.computeIfAbsent(team, t -> new int[2]);
                if (r.alive.contains(p)) s[0] += r.hearts.getOrDefault(p, 0);
                s[1] += r.hits.getOrDefault(p, 0);
            }
            score.entrySet().removeIf(e -> e.getValue()[0] == 0);
            List<Integer> best = best(score);
            if (best.isEmpty()) { finish(r, Outcome.nobody(true)); return; }
            if (best.size() == 1) { finish(r, new Outcome(Kind.WINNER, members(r, best.get(0)), best.get(0), true)); return; }
            List<UUID> tied = new ArrayList<>();
            for (int t : best) tied.addAll(members(r, t));
            finish(r, new Outcome(Kind.DRAW, tied, 0, true));
            return;
        }
        Map<UUID, int[]> score = new LinkedHashMap<>();
        for (UUID p : r.alive) score.put(p, new int[]{r.hearts.getOrDefault(p, 0), r.hits.getOrDefault(p, 0)});
        List<UUID> best = best(score);
        if (best.isEmpty()) finish(r, Outcome.nobody(true));
        else finish(r, new Outcome(best.size() == 1 ? Kind.WINNER : Kind.DRAW, best, 0, true));
    }

    /**
     * Highscore at the timer: the highest score (teams: the sum of the members still in the arena, a team needs one
     * member still playing), then the fewest times hit; else a draw. Players out by the region or a death keep their
     * points for their team but cannot win alone.
     */
    private void highscoreTimeUp(Round r) {
        if (r.teamCount >= 2) {
            Map<Integer, int[]> score = new TreeMap<>();   // team -> {points, -times hit}
            Set<Integer> playing = new java.util.HashSet<>();
            for (UUID p : r.alive) playing.add(r.teams.getOrDefault(p, 0));
            for (UUID p : r.roster) {
                if (!r.id.equals(where.get(p))) continue;
                int team = r.teams.getOrDefault(p, 0);
                int[] s = score.computeIfAbsent(team, t -> new int[2]);
                s[0] += r.points.getOrDefault(p, 0);
                s[1] -= r.taken.getOrDefault(p, 0);
            }
            score.keySet().retainAll(playing);
            finish(r, teamOutcome(r, best(score)));
            return;
        }
        Map<UUID, int[]> score = new LinkedHashMap<>();
        for (UUID p : r.alive) score.put(p, new int[]{r.points.getOrDefault(p, 0), -r.taken.getOrDefault(p, 0)});
        List<UUID> best = best(score);
        if (best.isEmpty()) finish(r, Outcome.nobody(true));
        else finish(r, new Outcome(best.size() == 1 ? Kind.WINNER : Kind.DRAW, best, 0, true));
    }

    private Outcome teamOutcome(Round r, List<Integer> best) {
        if (best.isEmpty()) return Outcome.nobody(true);
        if (best.size() == 1) return new Outcome(Kind.WINNER, members(r, best.get(0)), best.get(0), true);
        List<UUID> tied = new ArrayList<>();
        for (int t : best) tied.addAll(members(r, t));
        return new Outcome(Kind.DRAW, tied, 0, true);
    }

    /** The keys with the highest {hearts, hits} (highscore: {points, minus times hit}). */
    static <K> List<K> best(Map<K, int[]> score) {
        int hearts = -1, hits = -1;
        List<K> out = new ArrayList<>();
        for (Map.Entry<K, int[]> e : score.entrySet()) {
            int h = e.getValue()[0], k = e.getValue()[1];
            if (h > hearts || h == hearts && k > hits) { hearts = h; hits = k; out.clear(); out.add(e.getKey()); }
            else if (h == hearts && k == hits) out.add(e.getKey());
        }
        return out;
    }

    private void finish(Round r, Outcome outcome) {
        r.state = State.ENDED;
        r.endedAt = clock.getAsLong();
        boolean counts = !r.test && outcome.kind() != Kind.VOID && r.roster.size() >= r.course.ice().statsMinPlayers();
        Map<UUID, Integer> scores = new LinkedHashMap<>();
        if (r.highscore) for (UUID p : inArena(r)) scores.put(p, r.points.getOrDefault(p, 0));
        notices.accept(new Notice.RoundEnded(r.id, outcome, List.copyOf(r.roster), counts, r.test, r.highscore, Collections.unmodifiableMap(scores)));
    }

    /** ENDED is over: everybody still in the round gets their things back. */
    private void endRound(Round r) {
        for (UUID p : List.copyOf(r.roster)) {
            if (!r.id.equals(where.get(p)) || r.joined.contains(p)) continue;
            where.remove(p);
            port.restore(p, r.course);
        }
        clearRound(r);
        r.teamCount = 0;
        r.test = false;
        r.highscore = false;
        r.state = State.WAITING;
        maybeCountdown(r);
    }

    private static void clearRound(Round r) {
        r.roster.clear(); r.alive.clear(); r.out.clear(); r.hearts.clear(); r.hits.clear(); r.teams.clear(); r.refillReady.clear();
        r.points.clear(); r.taken.clear(); r.immuneUntil.clear(); r.nextBall.clear();
    }

    /** Ends the round of an arena now (closed, deleted, switched off, an admin): void, everyone restored. */
    private void stop(Round r) {
        if (r.state == State.RUNNING) finish(r, Outcome.nobody(false));
        if (r.state == State.ENDED) endRound(r);
        for (UUID p : List.copyOf(r.joined)) { where.remove(p); port.restore(p, r.course); notices.accept(new Notice.Left(r.id, p)); }
        r.joined.clear();
        r.state = State.WAITING;
    }

    public void stop(String arena) { synchronized (lock) { Round r = rounds.get(arena); if (r != null) stop(r); }}

    public void stopAll() { synchronized (lock) { for (Round r : List.copyOf(rounds.values())) stop(r); }}

    /** Every player with a role, by arena (tests). */
    Map<UUID, String> roles() { return Map.copyOf(where); }
}
