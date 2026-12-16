package at.esoren.vystormminigames.run;

import at.esoren.vystormminigames.board.Leaderboards;
import at.esoren.vystormminigames.course.Course;
import at.esoren.vystormminigames.course.Crossing;
import at.esoren.vystormminigames.course.Gate;
import at.esoren.vystormminigames.course.GateShape;
import at.esoren.vystormminigames.course.Mode;
import at.esoren.vystormminigames.course.Vec;
import at.esoren.vystormminigames.session.PlayerPort;
import at.esoren.vystormminigames.session.Sessions;
import java.util.ArrayList;
import java.util.Collection;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.OptionalDouble;
import java.util.Set;
import java.util.UUID;
import java.util.function.BooleanSupplier;
import java.util.function.Consumer;
import java.util.function.Function;
import java.util.function.LongSupplier;
import java.util.function.Predicate;
import java.util.function.Supplier;
import org.bukkit.event.Event;

/**
 * The run engine. It gets every move of every player (feet before and after), the teleports, and a {@link #tick()}
 * a few times a second; it never asks the world. Rules from the design and the prototype:
 * <ul>
 *   <li>Only the next expected gate is tested (any checkpoint and then the finish with "any order"); a gate counts
 *   once; START counts again only to restart (rule "re-entering START restarts").</li>
 *   <li>A teleport, a move whose start is not where the last one ended, and a step longer than
 *   {@link Crossing#MAX_STEP} break the chain: that step is not tested.</li>
 *   <li>Time is the injected wall clock at the move events, with the crossing interpolated inside the step; never
 *   ticks, so lag cannot make a run faster. The duration of one step is the time since the player's previous move,
 *   at most {@link #MAX_STEP_NANOS}.</li>
 *   <li>Below the floor (or out through the bottom of the region): reset to the last checkpoint, plus the penalty.
 *   Out sideways or upwards: aborted after {@link #GRACE_NANOS} unless the player comes back.</li>
 *   <li>After a run ends (finish or any abort), a restore and a join, walking starts are locked for the player until
 *   the player has kept moving outside every START zone ({@link #START_ZONE}) for {@link #REARM_NANOS} (standing still
 *   does not count: a loading client stands still). A restored player whose saved place is at a START gate stands at the course's
 *   exit point instead (the step before the gate is where every walking start was saved).</li>
 * </ul>
 * Every call about a player runs on that player's thread (Paper, Purpur, Spigot: the main thread; Folia: his region);
 * work that does not come from the player's own events is handed there through {@link #onRunner}.
 */
public final class RunManager {
    public enum StartCause { WALK, COMMAND, MENU, TEST }

    /** STARTED and ARMED are successes; the rest are refusals with a reason. */
    public enum StartResult { STARTED, ARMED, IN_RUN, IN_ARENA, COURSE_CLOSED, DRAFT_NOT_ADMIN, FEATURE_OFF, VETOED, NO_START_GATE, SAVE_FAILED, IN_VEHICLE, DEAD, NO_GLIDER, WORLD_UNAVAILABLE;
        public boolean ok() { return this == STARTED || this == ARMED; }
    }

    /** DEATH (a death that skipped the damage event) and COURSE_REMOVED (a reload no longer found the course) are additions to the plan's list. */
    public enum AbortReason { LEFT, QUIT, REGION, TIME_LIMIT, FOREIGN_TELEPORT, WORLD_CHANGE, GAMEMODE, DISABLE, RULES_CHANGED, DEATH, COURSE_CLOSED, COURSE_REMOVED }

    /**
     * Gliding on elytra courses: {@code launch} after our own teleports (start, resets: start gliding, set this
     * velocity, no fall distance), {@code boost} when a boost ring was crossed (set this velocity). Blocks per tick.
     */
    public interface Glider {
        void launch(UUID player, Vec velocity);
        void boost(UUID player, Vec velocity);
    }

    /** Puts a player at a feet position with a view direction (our own teleports: start, resets). */
    @FunctionalInterface
    public interface Teleporter { void teleport(UUID player, Vec feet, float yaw, float pitch); }

    /**
     * How far before, behind and beside a START gate a player still counts as "at the gate" for the walking-start
     * lock after a run (and for where a restored player stands), in blocks.
     */
    public static final double START_ZONE = 2.0;
    /**
     * After a run ended (any reason) or a join, walking starts stay off for that player until it has been moving outside
     * every START zone for this long (the time from its first such move; a move at a START gate starts the count again).
     */
    public static final long REARM_NANOS = 1_000_000_000L;
    public static final long GRACE_NANOS = 3_000_000_000L;
    public static final long MAX_STEP_NANOS = 250_000_000L;
    /** How long the split against the personal best stays in the action bar after a checkpoint. */
    public static final long SPLIT_SHOW_NANOS = 2_000_000_000L;
    static final long DEFAULT_STEP_NANOS = 50_000_000L;
    static final double CHAIN_TOLERANCE = 0.01;

    private final LongSupplier clock;
    private final Sessions sessions;
    private final Leaderboards boards;
    private final Function<UUID, PlayerPort> ports;
    // Per player; each player's entries are written on that player's thread (Folia: his region), so the maps are concurrent.
    private final Map<UUID, Run> runs = new java.util.concurrent.ConcurrentHashMap<>();
    private final Map<UUID, Long> lastMove = new java.util.concurrent.ConcurrentHashMap<>();
    private final Set<UUID> ownTeleport = java.util.concurrent.ConcurrentHashMap.newKeySet();
    private final Map<UUID, Course> settingUp = new java.util.concurrent.ConcurrentHashMap<>();
    /** Players whose walking starts are locked: the time of the first move away from every START gate, 0 = none yet. */
    private final Map<UUID, Long> disarmed = new java.util.concurrent.ConcurrentHashMap<>();
    /** Hands work about one runner to that runner's thread (at once on Paper, Purpur and Spigot and in tests). */
    private java.util.function.BiConsumer<UUID, Runnable> onRunner = (player, work) -> work.run();

    /**
     * Where work about one runner runs when it does not come from that runner's own event: ends of all runs on a course
     * (reload, close, switch off) and the clock. Default: at once.
     */
    public void onRunner(java.util.function.BiConsumer<UUID, Runnable> hand) { onRunner = hand == null ? (player, work) -> work.run() : hand; }
    private Consumer<Event> events = event -> {};
    private Teleporter teleporter = (player, feet, yaw, pitch) -> {};
    private Function<UUID, String> names = UUID::toString;
    private LongSupplier wallClock = System::currentTimeMillis;
    public interface ResetHint { void show(UUID player, String reason, int checkpoint, long penalty); }
    private ResetHint resetHint = (player, reason, checkpoint, penalty) -> {};
    public void resetHint(ResetHint value) { resetHint = value; }
    private Consumer<UUID> rearmHint = id -> {};
    public void rearmHint(Consumer<UUID> hint) { rearmHint = hint; }
    private Function<UUID, String> playerWorld;
    private Predicate<String> loadedWorld = world -> true;
    private java.util.function.BiConsumer<UUID, StartResult> walkRefusal = (id, result) -> {};
    private java.util.function.BiConsumer<String, Throwable> logFailure = (message, failure) -> {};

    public void playerWorld(Function<UUID, String> lookup) { playerWorld = lookup; }
    public void loadedWorld(Predicate<String> lookup) { loadedWorld = lookup; }
    public void walkRefusal(java.util.function.BiConsumer<UUID, StartResult> sink) { walkRefusal = sink; }
    public void logFailure(java.util.function.BiConsumer<String, Throwable> sink) { logFailure = sink; }
    private boolean sameWorld(UUID player, Course course) {
        return playerWorld == null || java.util.Objects.equals(playerWorld.apply(player), course.world());
    }

    private Predicate<UUID> admins = player -> false;
    private Predicate<Mode> enabled = mode -> mode == Mode.PARKOUR || mode == Mode.ELYTRA;
    private BooleanSupplier leaderboards = () -> true;
    private Supplier<Collection<Course>> courses = List::of;
    private Function<UUID, StartResult> refusals = player -> null;
    private Glider glider = new Glider() {
        @Override public void launch(UUID player, Vec velocity) {}
        @Override public void boost(UUID player, Vec velocity) {}
    };
    private Function<UUID, Vec> looks = player -> null;
    private Function<Course, List<java.util.Map<String, Object>>> kits = course -> course.rules().kit();

    public RunManager(LongSupplier nanoClock, Sessions sessions, Leaderboards boards, Function<UUID, PlayerPort> ports) {
        this.clock = nanoClock;
        this.sessions = sessions;
        this.boards = boards;
        this.ports = ports;
        // every restore (the end of a run, or at a join after a crash or a quit) goes through here
        sessions.placement(this::placeRestored);
        sessions.restored(this::disarm);
    }

    // ------------------------------------------------------------------ wiring

    /** Where events go (Bukkit's plugin manager on a server); a cancelled {@link RunEvents.RunStartingEvent} vetoes. */
    public void events(Consumer<Event> sink) { events = sink; }
    public void teleporter(Teleporter t) { teleporter = t; }
    public void names(Function<UUID, String> n) { names = n; }
    public void wallClock(LongSupplier c) { wallClock = c; }
    /** Who may run draft courses. */
    public void admins(Predicate<UUID> a) { admins = a; }
    /** Whether the jump and run switch is on (the other modes stay as they were set). */
    public void enabled(BooleanSupplier e) { Predicate<Mode> others = enabled; enabled = mode -> mode == Mode.PARKOUR ? e.getAsBoolean() : others.test(mode); }

    /** Whether the switch of a mode is on; only PARKOUR and ELYTRA courses can run at all. */
    public void enabled(Predicate<Mode> e) { enabled = e; }
    /** Whether finished runs are entered in the leaderboard. */
    public void leaderboards(BooleanSupplier on) { leaderboards = on; }
    /** Refusals the server knows about (in a vehicle, dead); null = no objection. */
    public void refusals(Function<UUID, StartResult> r) { refusals = r; }
    /** Launches and boosts of elytra runners. */
    public void glider(Glider g) { glider = g; }
    /** The view direction of a player (for LOOK boosts); null = along the step. */
    public void looks(Function<UUID, Vec> l) { looks = l; }

    /** The kit a run on a course gets (the course kit, plus the course elytra and rockets on elytra courses). */
    public void kits(Function<Course, List<java.util.Map<String, Object>>> k) { kits = k; }

    /** The courses a walking player may start (all loaded courses; closed ones are skipped). */
    public void courses(Supplier<Collection<Course>> c) { courses = c; }

    public Optional<Run> run(UUID player) { return Optional.ofNullable(runs.get(player)); }

    /** The rules a player runs under (empty when not in a run; also empty while the run is being set up). */
    public Optional<at.esoren.vystormminigames.course.Rules> rulesOf(UUID player) {
        Run run = runs.get(player);
        return run == null ? Optional.empty() : Optional.of(run.course.rules());
    }

    /** The course of a run, or of a run being set up right now (the kit is given then). */
    public Optional<Course> courseFor(UUID player) {
        Run run = runs.get(player);
        return Optional.ofNullable(run != null ? run.course : settingUp.get(player));
    }

    public Collection<Run> runs() { return List.copyOf(runs.values()); }

    /** Runners on one course. */
    public int playersOn(String courseId) {
        int n = 0;
        for (Run run : runs.values()) if (run.courseId.equals(courseId)) n++;
        return n;
    }

    public long now() { return clock.getAsLong(); }

    // ------------------------------------------------------------------ start

    /** Starts a run from a command or the menu (armed until the player leaves START) or by walking (timer at once). */
    public StartResult start(UUID player, Course course, StartCause cause) { return startAt(player, course, cause, -1, null); }

    private StartResult startAt(UUID player, Course course, StartCause cause, long instant, Vec feet) {
        if (!playable(course.mode()) || !enabled.test(course.mode())) return StartResult.FEATURE_OFF;
        if (runs.containsKey(player) || sessions.active(player)) return StartResult.IN_RUN;
        StartResult refused = refusals.apply(player);
        if (refused != null) return refused;
        if (course.state() == Course.State.CLOSED) return StartResult.COURSE_CLOSED;
        if (course.state() == Course.State.DRAFT && !admins.test(player)) return StartResult.DRAFT_NOT_ADMIN;
        if (!loadedWorld.test(course.world())) return StartResult.WORLD_UNAVAILABLE;
        Gate start = course.start();
        if (start == null || course.finish() == null) return StartResult.NO_START_GATE;
        // an elytra course without the course elytra and without a glider in the kit: every launch would end on the ground
        if (!at.esoren.vystormminigames.elytra.CourseItems.canGlide(course)) return StartResult.NO_GLIDER;
        RunEvents.RunStartingEvent starting = new RunEvents.RunStartingEvent(player, course.id(), cause);
        events.accept(starting);
        if (starting.isCancelled()) return StartResult.VETOED;
        PlayerPort port = ports.apply(player);
        settingUp.put(player, course);
        try { sessions.begin(player, port, kits.apply(course)); }
        catch (Sessions.SessionException failed) {
            logFailure.accept("Could not start " + course.id() + " for player " + player, failed);
            return StartResult.SAVE_FAILED;
        }
        finally { settingUp.remove(player); }
        Run run = new Run(player, course, cause);
        run.lastCheckpoint = start.index();
        runs.put(player, run);
        if (instant >= 0) {
            run.lastFeet = feet;
            begin(run, instant);
            return StartResult.STARTED;
        }
        ownTeleport(run, start);
        return StartResult.ARMED;
    }

    /** The modes this version can run. */
    public static boolean playable(Mode mode) { return mode == Mode.PARKOUR || mode == Mode.ELYTRA; }

    private void begin(Run run, long instant) {
        boolean restarted = run.started;
        run.started = true;
        run.startNanos = instant;
        run.nextGateIndex = run.course.start().index() + 1;
        run.penaltyMillis = 0;
        run.resets = 0;
        run.lastCheckpoint = run.course.start().index();
        run.visited.clear();
        run.splits.clear();
        run.splitDelta = null;
        events.accept(new RunEvents.RunStartedEvent(run.player, run.courseId, restarted));
    }

    // ------------------------------------------------------------------ moves

    /** One move of a player (feet before and after). */
    public void move(UUID player, Vec feetFrom, Vec feetTo) {
        long now = clock.getAsLong();
        Long previous = lastMove.put(player, now);
        long dt = previous == null ? DEFAULT_STEP_NANOS : Math.max(0, Math.min(now - previous, MAX_STEP_NANOS));
        Run run = runs.get(player);
        if (run == null) { walkStart(player, feetFrom, feetTo, now, dt, previous == null || now - previous > MAX_STEP_NANOS); return; }
        Course course = run.course;
        boolean chain = (run.lastFeet == null || run.lastFeet.minus(feetFrom).length() <= CHAIN_TOLERANCE)
                && feetTo.minus(feetFrom).length() <= Crossing.MAX_STEP;
        run.lastFeet = feetTo;
        if (feetTo.y() < course.floorY() || feetTo.y() < course.regionMin().y()) { reset(player, "fall", 0); return; }
        if (course.inRegion(feetTo)) run.outsideSince = 0;
        else if (run.outsideSince == 0) run.outsideSince = now;
        if (!chain) return;
        Gate start = course.start();
        if (!run.started) {
            OptionalDouble t = leaves(start, feetFrom, feetTo);
            if (t.isPresent()) { begin(run, instant(now, dt, t.getAsDouble())); boostAt(run, start, feetFrom, feetTo); }
            return;
        }
        if (course.rules().restartOnStart()) {
            OptionalDouble t = enters(start, feetFrom, feetTo);
            if (t.isPresent()) {
                if (run.resumingStart) run.resumingStart = false;
                else begin(run, instant(now, dt, t.getAsDouble()));
                return;
            }
        }
        Gate hit = null;
        double best = 2;
        for (Gate candidate : expected(run)) {
            OptionalDouble t = enters(candidate, feetFrom, feetTo);
            if (t.isPresent() && t.getAsDouble() < best) { best = t.getAsDouble(); hit = candidate; }
        }
        if (hit == null) { missedRing(run, feetFrom, feetTo); return; }
        long at = instant(now, dt, best);
        if (hit.kind() == Gate.Kind.FINISH) { finish(run, at); return; }
        run.visited.add(hit.index());
        run.lastCheckpoint = hit.index();
        boostAt(run, hit, feetFrom, feetTo);
        run.nextGateIndex = course.rules().anyOrder() ? expected(run).get(0).index() : hit.index() + 1;
        long split = millis(run, at);
        run.splits.put(hit.index(), split);
        Long bestSplit = leaderboards.getAsBoolean() ? boards.bestSplits(run.courseId, run.layoutVersion, player).get(hit.index()) : null;
        run.splitDelta = bestSplit == null ? null : split - bestSplit;
        run.splitGate = hit.index();
        run.splitAtNanos = now;
        events.accept(new RunEvents.CheckpointEvent(player, run.courseId, hit.index(), split, run.splitDelta));
    }

    /**
     * The boost of a ring just crossed (elytra courses). A move is one client tick, so the step is the velocity in
     * blocks per tick (the arrival time of the packet says nothing about it); the view comes from {@link #looks}
     * (along the step if unknown).
     */
    private void boostAt(Run run, Gate gate, Vec from, Vec to) {
        if (run.course.mode() != Mode.ELYTRA || gate.boost().none()) return;
        Vec velocity = to.minus(from);
        Vec look = looks.apply(run.player);
        if (look == null || look.length() == 0) look = velocity.length() > 0 ? velocity : gate.facing();
        glider.boost(run.player, at.esoren.vystormminigames.elytra.Boosts.apply(velocity, gate.boost(), gate.facing(), look, run.course.elytra().boostCap()));
    }

    /**
     * Elytra courses in order: the expected ring's plane passed outside it (within 3 radii + 5 blocks), or a later
     * ring flown through while the expected one is missing. Told once per expected ring.
     */
    private void missedRing(Run run, Vec from, Vec to) {
        Course course = run.course;
        if (course.rules().anyOrder() || !run.started || run.missedReported == run.nextGateIndex) return;
        List<Gate> gates = course.gates();
        if (run.nextGateIndex >= gates.size()) return;
        Gate expected = gates.get(run.nextGateIndex);
        boolean missed = false;
        if (expected.shape() instanceof GateShape.Ring ring) {
            OptionalDouble miss = Crossing.planeMiss(ring, from, to);
            missed = miss.isPresent() && miss.getAsDouble() <= 3 * ring.radius() + 5;
        }
        for (int i = run.nextGateIndex + 1; !missed && i < gates.size(); i++)
            missed = enters(gates.get(i), from, to).isPresent();
        if (!missed) return;
        run.missedReported = run.nextGateIndex;
        events.accept(new RunEvents.RingMissedEvent(run.player, run.courseId, run.nextGateIndex));
    }

    private static long instant(long now, long dt, double t) { return now - dt + Math.round(t * dt); }

    private static long millis(Run run, long at) { return Math.round((at - run.startNanos) / 1_000_000.0) + run.penaltyMillis; }

    /** The gates a started run may cross next. */
    public static List<Integer> nextGates(Run run) {
        return run.started() ? expected(run).stream().map(Gate::index).toList() : List.of(run.course().start().index());
    }

    private static List<Gate> expected(Run run) {
        List<Gate> gates = run.course.gates();
        if (!run.course.rules().anyOrder()) return run.nextGateIndex < gates.size() ? List.of(gates.get(run.nextGateIndex)) : List.of();
        List<Gate> out = new ArrayList<>();
        boolean allCheckpoints = true;
        for (Gate g : gates) if (g.kind() == Gate.Kind.CHECKPOINT && !run.visited.contains(g.index())) { out.add(g); allCheckpoints = false; }
        if (allCheckpoints) for (Gate g : gates) if (g.kind() == Gate.Kind.FINISH) out.add(g);
        return out;
    }

    /** Fraction at which a step passes a gate: forwards through a plane, or onto a touch box. */
    static OptionalDouble enters(Gate gate, Vec from, Vec to) {
        if (gate.shape() instanceof GateShape.TouchBox box) return Crossing.touchEntry(box, from, to);
        return Crossing.plane(gate.shape(), from, to);
    }

    /** Fraction at which an armed run starts: forwards through a START plane, or off a START touch box. */
    static OptionalDouble leaves(Gate gate, Vec from, Vec to) {
        if (gate.shape() instanceof GateShape.TouchBox box) {
            if (!Crossing.touching(box, from) || Crossing.touching(box, to)) return OptionalDouble.empty();
            OptionalDouble back = Crossing.touchEntry(box, to, from);
            return OptionalDouble.of(back.isPresent() ? 1 - back.getAsDouble() : 0);
        }
        return Crossing.plane(gate.shape(), from, to);
    }

    /** A course a player can start by walking or falling through its START gate. */
    private static boolean walkable(Course course) {
        return course.rules().startByWalking() && course.state() != Course.State.CLOSED && course.start() != null;
    }

    /** Whether feet at this place are at the START gate of a course that starts by walking. */
    private boolean atAnyStart(UUID player, Vec feet) {
        for (Course course : courses.get()) if (sameWorld(player, course) && walkable(course) && Crossing.near(course.start().shape(), feet, START_ZONE)) return true;
        return false;
    }

    /**
     * Locks walking starts for a player (a run ended, a restore, a join): a player put back in front of START, or one
     * still walking or falling forwards, must not be thrown into a new run at once.
     */
    public void disarm(UUID player) { disarmed.put(player, 0L); }

    /** A player joined: walking starts wait as after a run (a rejoin after a quit or a crash ends where the run began). */
    public void joined(UUID player) { disarm(player); }

    /** Whether walking starts are locked for this player right now. */
    public boolean disarmed(UUID player) { return disarmed.containsKey(player); }

    /**
     * Where a restored player stands: the saved place, unless it lies at the START gate of a course that starts by
     * walking (a walking start saves the step right before the gate); then that course's exit point (set with
     * {@code /games exit}, else the START spawn).
     */
    public at.esoren.vystormminigames.session.PlayerState placeRestored(UUID player, at.esoren.vystormminigames.session.PlayerState saved) {
        if (saved == null || saved.world() == null) return saved;
        Vec feet = new Vec(saved.x(), saved.y(), saved.z());
        for (Course course : courses.get()) {
            if (!walkable(course) || !saved.world().equals(course.world())) continue;
            if (!Crossing.near(course.start().shape(), feet, START_ZONE)) continue;
            Course.Exit exit = course.exitPoint();
            if (exit == null) continue;
            return saved.at(course.world(), exit.feet().x(), exit.feet().y(), exit.feet().z(), exit.yaw(), exit.pitch());
        }
        return saved;
    }

    private void walkStart(UUID player, Vec from, Vec to, long now, long dt, boolean afterAPause) {
        Long movingAway = disarmed.get(player);
        if (movingAway != null) {
            // only moves count: a client that stands still (loading after a join or a teleport) is not "away"
            if (atAnyStart(player, from) || atAnyStart(player, to)) {
                disarmed.put(player, 0L);
                for (Course course : courses.get()) {
                    if (walkable(course) && sameWorld(player, course) && enters(course.start(), from, to).isPresent()) {
                        rearmHint.accept(player);
                        break;
                    }
                }
            }
            else if (movingAway == 0L || afterAPause) disarmed.put(player, now); // the first move away, or the first after standing still
            else if (now - movingAway >= REARM_NANOS) disarmed.remove(player); // nothing to start on this step: it ends away from every START
            return;
        }
        if (to.minus(from).length() > Crossing.MAX_STEP) return;
        for (Course course : courses.get()) {
            if (!sameWorld(player, course) || !course.rules().startByWalking() || course.state() == Course.State.CLOSED) continue;
            if (!course.inRegion(to) && !course.inRegion(from)) continue;
            Gate start = course.start();
            if (start == null) continue;
            OptionalDouble t = enters(start, from, to);
            if (t.isEmpty()) continue;
            if (course.state() == Course.State.DRAFT && !admins.test(player)) continue;
            StartResult result = startAt(player, course, StartCause.WALK, instant(now, dt, t.getAsDouble()), to);
            if (!result.ok()) walkRefusal.accept(player, result);
            return;
        }
    }

    // ------------------------------------------------------------------ teleports, resets, ends

    /** A teleport of a player: ours (start, reset, an allowed pearl) breaks the chain; any other aborts the run. */
    public void teleported(UUID player, Vec to, boolean ours) {
        Run run = runs.get(player);
        if (run == null) return;
        boolean inPlace = run.lastFeet != null && run.lastFeet.minus(to).length() <= IN_PLACE;
        if (!ours && !inPlace && !ownTeleport.contains(player)) { abort(player, AbortReason.FOREIGN_TELEPORT); return; }
        run.lastFeet = to;
    }

    /**
     * A teleport that leaves the player where the last move ended (within this many blocks) is not "teleported away":
     * a Core screen opened with {@code /games} during a run seats the player and puts them back on the same spot when
     * it closes.
     */
    static final double IN_PLACE = 1.0;

    /** Whether a teleport of this player now is one of ours (the adapter asks during the teleport event). */
    public boolean ownTeleport(UUID player) { return ownTeleport.contains(player); }

    private void ownTeleport(Run run, Gate gate) {
        ownTeleport.add(run.player);
        try { teleporter.teleport(run.player, gate.respawn(), gate.yaw(), gate.pitch()); }
        finally { ownTeleport.remove(run.player); }
        run.lastFeet = gate.respawn();
        run.outsideSince = 0;
        if (run.course.mode() == Mode.ELYTRA) {
            Vec facing = gate.kind() == Gate.Kind.START ? Gate.look(gate.yaw(), gate.pitch()) : gate.facing();
            glider.launch(run.player, at.esoren.vystormminigames.elytra.Boosts.launch(facing, run.course.elytra().startSpeed()));
        }
    }

    /**
     * An elytra runner touched something: the course's rule decides. GROUND and WATER reset unless allowed, TRAP
     * resets only with the rule "reset", WALL always resets and adds the wall penalty on top of the reset penalty.
     * Returns whether the player was reset. Other modes: nothing.
     */
    public boolean contact(UUID player, Contact contact) {
        Run run = runs.get(player);
        if (run == null || run.course.mode() != Mode.ELYTRA) return false;
        at.esoren.vystormminigames.course.ElytraSettings e = run.course.elytra();
        boolean reset = switch (contact) {
            case GROUND -> e.ground() == at.esoren.vystormminigames.course.ElytraSettings.Contact.RESET;
            case WATER -> e.water() == at.esoren.vystormminigames.course.ElytraSettings.Contact.RESET;
            case TRAP -> e.traps() == at.esoren.vystormminigames.course.ElytraSettings.Trap.RESET;
            case WALL -> true;
        };
        if (!reset) return false;
        reset(player, contact.name().toLowerCase(java.util.Locale.ROOT), contact == Contact.WALL ? e.wallPenaltyMillis() : 0);
        return true;
    }

    /** Back to the last checkpoint (or the start), with the course's penalty when the timer runs. */
    public void reset(UUID player) { reset(player, "manual", 0); }

    private void reset(UUID player, String reason, long extra) {
        Run run = runs.get(player);
        if (run == null) return;
        if (run.started) {
            run.resets++;
            run.penaltyMillis += run.course.rules().resetPenaltyMillis() + extra;
        }
        Gate target = run.course.gates().get(Math.min(run.lastCheckpoint, run.course.gates().size() - 1));
        run.resumingStart = run.started && target.kind() == Gate.Kind.START;
        ownTeleport(run, target);
        resetHint.show(player, reason, target.index(), run.started ? run.course.rules().resetPenaltyMillis() + extra : 0);
    }

    private void finish(Run run, long at) {
        long time = millis(run, at);
        runs.remove(run.player);
        disarm(run.player);
        sessions.end(run.player, ports.apply(run.player));
        Course course = run.course;
        int rank = 0;
        boolean practice = run.practice || course.state() != Course.State.OPEN;
        boolean first = false, personalBest = false;
        if (!practice && run.layoutVersion == course.layoutVersion() && leaderboards.getAsBoolean()) {
            Optional<Leaderboards.Entry> before = boards.best(run.courseId, run.player);
            first = before.isEmpty();
            personalBest = first || time < before.get().millis();
            rank = boards.submit(run.courseId, run.layoutVersion, run.player, names.apply(run.player), time, wallClock.getAsLong(), run.splits);
        }
        events.accept(new RunEvents.RunFinishedEvent(run.player, run.courseId, time, run.resets, rank, personalBest, first, practice));
    }

    /**
     * Ends a run without a time; the player gets everything back at once. While the runner is dead (a death that
     * skipped the damage event) only QUIT and DISABLE end it at once: anything else waits for the respawn, because a
     * dead player cannot be restored or teleported.
     */
    public void abort(UUID player, AbortReason reason) {
        Run waiting = runs.get(player);
        if (waiting == null) return;
        if (waiting.dead && reason != AbortReason.QUIT && reason != AbortReason.DISABLE) {
            if (waiting.pendingAbort == null) waiting.pendingAbort = reason;
            return;
        }
        Run run = runs.remove(player);
        disarm(player);
        try { sessions.end(player, ports.apply(player)); }
        finally { events.accept(new RunEvents.RunAbortedEvent(player, run.courseId, reason)); }
    }

    /** Ends every run on one course (rules changed, course closed or deleted). */
    public int abortCourse(String courseId, AbortReason reason) {
        int n = 0;
        for (Run run : List.copyOf(runs.values())) if (run.courseId.equals(courseId)) { onRunner.accept(run.player, () -> abort(run.player, reason)); n++; }
        return n;
    }

    /** Runs on this course's id go on with this course object (a reload read the course again, its layout unchanged). */
    public void rebind(Course course) {
        for (Run run : runs.values()) if (run.courseId.equals(course.id())) run.course = course;
    }

    /** Ends every run (plugin disabled). */
    public void abortAll(AbortReason reason) { for (UUID player : List.copyOf(runs.keySet())) onRunner.accept(player, () -> abort(player, reason)); }

    /** The runner died without a damage event (e.g. /kill): time limit and grace time wait, ends wait for the respawn. */
    public void died(UUID player) {
        Run run = runs.get(player);
        if (run != null) run.dead = true;
    }

    /** The dead runner respawned: the run ends now (with the reason that came meanwhile, else DEATH) and restores. */
    public void respawned(UUID player) {
        Run run = runs.get(player);
        if (run == null) return;
        run.dead = false;
        abort(player, run.pendingAbort != null ? run.pendingAbort : AbortReason.DEATH);
    }

    /** Forgets the move timing of a player who left. */
    public void forget(UUID player) { lastMove.remove(player); disarmed.remove(player); }

    /** Time limits and the region grace time. */
    public void tick() {
        for (Run run : List.copyOf(runs.values())) onRunner.accept(run.player, () -> tick(run.player));
    }

    /** Time limit and region grace time of one runner (on the runner's thread). */
    public void tick(UUID player) {
        Run run = runs.get(player);
        if (run == null || run.dead) return;
        long now = clock.getAsLong();
        int limit = run.course.rules().timeLimitSeconds();
        if (run.started && limit > 0 && now - run.startNanos > limit * 1_000_000_000L) { abort(run.player, AbortReason.TIME_LIMIT); return; }
        if (run.outsideSince != 0 && now - run.outsideSince > GRACE_NANOS) abort(run.player, AbortReason.REGION);
    }
}
