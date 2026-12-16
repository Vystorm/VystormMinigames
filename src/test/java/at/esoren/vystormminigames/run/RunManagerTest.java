package at.esoren.vystormminigames.run;

import static org.junit.jupiter.api.Assertions.*;

import at.esoren.vystormminigames.board.Leaderboards;
import at.esoren.vystormminigames.course.Course;
import at.esoren.vystormminigames.course.Gate;
import at.esoren.vystormminigames.course.GateShape;
import at.esoren.vystormminigames.course.Mode;
import at.esoren.vystormminigames.course.Rules;
import at.esoren.vystormminigames.course.Vec;
import at.esoren.vystormminigames.session.PlayerPort;
import at.esoren.vystormminigames.session.PlayerState;
import at.esoren.vystormminigames.session.Sessions;
import at.esoren.vystormminigames.session.SnapshotStore;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicLong;
import java.util.logging.Logger;
import org.bukkit.Bukkit;
import org.bukkit.event.Event;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.mockito.MockedStatic;
import org.mockito.Mockito;

/**
 * The run engine with a fake clock and fake players along a straight corridor in +x: START wall at x=10, a
 * pressure-plate checkpoint at x=20..21 (gate 1), a wall checkpoint at x=30 (gate 2, |z| <= 1.5), FINISH wall at x=40.
 * Moves come every 50 ms of the fake clock unless a test says otherwise.
 */
class RunManagerTest {
    static final long MS = 1_000_000L;
    @TempDir Path dir;
    private MockedStatic<Bukkit> bukkit;
    final AtomicLong clock = new AtomicLong(1_000_000_000_000L);
    final UUID p = UUID.randomUUID();
    final Map<UUID, FakePort> ports = new HashMap<>();
    final List<Event> events = new ArrayList<>();
    final List<String> teleports = new ArrayList<>();
    Sessions sessions;
    Leaderboards boards;
    RunManager runs;

    @BeforeEach void setUp() {
        bukkit = Mockito.mockStatic(Bukkit.class);
        bukkit.when(Bukkit::getLogger).thenReturn(Logger.getLogger("Bukkit"));
        sessions = new Sessions(new SnapshotStore(dir));
        boards = new Leaderboards();
        runs = new RunManager(clock::get, sessions, boards, id -> ports.computeIfAbsent(id, k -> new FakePort()));
        runs.events(events::add);
        runs.teleporter((id, feet, yaw, pitch) -> teleports.add(id + " " + feet));
        runs.names(id -> "Runner");
        runs.wallClock(() -> 1_700_000_000_000L);
    }

    @AfterEach void tearDown() { bukkit.close(); }

    /** Records calls; inventory is not modelled here (SessionsTest covers it). */
    static final class FakePort implements PlayerPort {
        final List<String> calls = new ArrayList<>();
        String marker;
        /** What capture() returns (no place by default) and the last state apply() got. */
        PlayerState captured = PlayerState.empty(), applied;
        @Override public PlayerState capture() { calls.add("capture"); return captured; }
        @Override public void apply(PlayerState state) { calls.add("apply"); applied = state; }
        @Override public void clearForRun() { calls.add("clearForRun"); }
        @Override public void giveKit(List<Map<String, Object>> kit) { calls.add("giveKit"); }
        @Override public void stripKitItems() { calls.add("stripKitItems"); }
        @Override public Optional<String> marker() { return Optional.ofNullable(marker); }
        @Override public void setMarker(String id) { marker = id; }
        @Override public void clearMarker() { marker = null; }
        @Override public void savePlayerData() { calls.add("savePlayerData"); }
    }

    static GateShape wall(double x) { return new GateShape.PlaneBox(new Vec(x, 65.5, 0), new Vec(1, 0, 0), 1.5, 1.5); }

    static Course corridor(Rules rules) {
        Course c = new Course("run", "Corridor", Mode.PARKOUR, "world", new Vec(0, 60, -5), new Vec(60, 80, 5), 61);
        c.gates(List.of(
                new Gate(0, Gate.Kind.START, wall(10), new Vec(9.5, 64, 0), -90f, 0f, ""),
                new Gate(1, Gate.Kind.CHECKPOINT, new GateShape.TouchBox(new Vec(20, 64, -0.5), new Vec(21, 64.0625, 0.5)), new Vec(20.5, 64, 0), -90f, 0f, ""),
                new Gate(2, Gate.Kind.CHECKPOINT, wall(30), new Vec(30.5, 64, 0), -90f, 0f, ""),
                new Gate(3, Gate.Kind.FINISH, wall(40), new Vec(40.5, 64, 0), -90f, 0f, "")));
        c.rules(rules);
        c.state(Course.State.OPEN);
        return c;
    }

    Course course = corridor(Rules.classic());

    /** Walks in x from x0 to x1 (inclusive end) in steps of dx at height y and depth z, 50 ms per move. */
    Vec walk(double x0, double x1, double dx, double y, double z) {
        Vec at = new Vec(x0, y, z);
        int steps = (int) Math.round(Math.abs(x1 - x0) / Math.abs(dx));
        for (int k = 1; k <= steps; k++) {
            Vec next = new Vec(k == steps ? x1 : x0 + k * dx, y, z);
            clock.addAndGet(50 * MS);
            runs.move(p, at, next);
            at = next;
        }
        return at;
    }

    Vec walk(double x0, double x1) { return walk(x0, x1, x1 > x0 ? 0.25 : -0.25, 64, 0); }

    @BeforeEach void courses() { runs.courses(() -> List.of(course)); }

    // ------------------------------------------------------------------ starting

    @Test void lockedCrossingHintsOnceAndWalkingRefusalsMatchCommandRefusals() {
        var hints = new ArrayList<UUID>();
        var reasons = new ArrayList<RunManager.StartResult>();
        runs.rearmHint(hints::add);
        runs.walkRefusal((id, reason) -> reasons.add(reason));
        runs.refusals(id -> RunManager.StartResult.IN_ARENA);
        walk(8, 12);
        assertEquals(List.of(RunManager.StartResult.IN_ARENA), reasons);
        runs.joined(p);
        walk(8, 12);
        assertEquals(List.of(p), hints);
    }

    @Test void crossingStartAfterResetPreservesItsPenalty() {
        course.rules(course.rules().with("resetPenaltyMillis", 700));
        walk(8, 12);
        Run run = runs.run(p).orElseThrow();
        long started = run.startNanos();
        runs.reset(p);
        walk(9.5, 12);
        assertEquals(started, run.startNanos());
        assertEquals(700, run.penaltyMillis());
        assertEquals(1, run.resets());
    }

    @Test void unloadedDestinationRefusesBeforeSnapshot() {
        runs.loadedWorld(world -> false);
        assertEquals(RunManager.StartResult.WORLD_UNAVAILABLE, runs.start(p, course, RunManager.StartCause.COMMAND));
        assertFalse(sessions.store().exists(p));
        assertTrue(ports.isEmpty());
    }

    @Test void adminTestOfOpenCourseIsPractice() {
        runs.start(p, course, RunManager.StartCause.TEST);
        walk(9, 45);
        var finish = events.stream().filter(RunEvents.RunFinishedEvent.class::isInstance)
                .map(RunEvents.RunFinishedEvent.class::cast).findFirst().orElseThrow();
        assertTrue(finish.practice());
        assertFalse(finish.firstFinish());
        assertEquals(0, boards.size(course.id()));
    }

    @Test void walkingInAnotherWorldCannotStartOrPreventRearming() {
        runs.playerWorld(id -> "lobby");
        walk(5, 15);
        assertTrue(runs.run(p).isEmpty());
        runs.joined(p);
        walk(7, 13, 0.1, 64, 0);
        runs.playerWorld(id -> "world");
        walk(9, 12);
        assertTrue(runs.run(p).isPresent());
    }

    @Test void walkingThroughStartForwards_startsTheTimerAtTheInterpolatedInstant() {
        clock.addAndGet(50 * MS);
        runs.move(p, new Vec(9.6, 64, 0), new Vec(9.8, 64, 0));       // the step before: first move seen
        long before = clock.get();
        clock.addAndGet(50 * MS);
        runs.move(p, new Vec(9.8, 64, 0), new Vec(10.1, 64, 0));      // crosses x=10 two thirds into the step
        Run run = runs.run(p).orElseThrow();
        assertTrue(run.started());
        assertEquals(before + Math.round(50 * MS * (0.2 / 0.3)), run.startNanos(), 1000);
        assertTrue(sessions.active(p));
        assertTrue(events.stream().anyMatch(e -> e instanceof RunEvents.RunStartedEvent));
    }

    @Test void standingOnOrPastThePlane_doesNotStart() {
        walk(10.0, 14.0);
        assertTrue(runs.run(p).isEmpty(), "started on the plane");
        walk(10.1, 14.0);
        assertTrue(runs.run(p).isEmpty(), "started past the plane");
        walk(14.0, 5.0);
        assertTrue(runs.run(p).isEmpty(), "backwards through START");
    }

    @Test void walkStartOff_onlyCommandOrMenuStarts() {
        course.rules(course.rules().with("startByWalking", false));
        walk(5, 14);
        assertTrue(runs.run(p).isEmpty());
    }

    @Test void commandStart_armsAndTeleports_thenStartsOnLeavingTheStartBox() {
        assertEquals(RunManager.StartResult.ARMED, runs.start(p, course, RunManager.StartCause.COMMAND));
        assertEquals(List.of(p + " " + new Vec(9.5, 64, 0)), teleports);
        Run run = runs.run(p).orElseThrow();
        assertFalse(run.started());
        walk(9.5, 9.9);
        assertFalse(run.started(), "still before the plane");
        walk(9.9, 10.4);
        assertTrue(run.started());
    }

    @Test void commandStartOnAPlate_armsAndStartsWhenThePlayerStepsOff() {
        Course plate = corridor(Rules.classic());
        List<Gate> gates = new ArrayList<>(plate.gates());
        gates.set(0, new Gate(0, Gate.Kind.START, new GateShape.TouchBox(new Vec(9, 64, -0.5), new Vec(10, 64.0625, 0.5)), new Vec(9.5, 64, 0), -90f, 0f, ""));
        plate.gates(gates);
        runs.courses(() -> List.of(plate));
        runs.start(p, plate, RunManager.StartCause.MENU);
        Run run = runs.run(p).orElseThrow();
        walk(9.5, 10.2, 0.1, 64, 0);
        assertFalse(run.started(), "box still touched (player 0.6 wide)");
        long before = clock.get();
        clock.addAndGet(50 * MS);
        runs.move(p, new Vec(10.2, 64, 0), new Vec(10.5, 64, 0));     // leaves the box at x = 10.3
        assertTrue(run.started());
        assertEquals(before + Math.round(50 * MS / 3.0), run.startNanos(), 1000);
    }

    @Test void refusals() {
        runs.start(p, course, RunManager.StartCause.COMMAND);
        assertEquals(RunManager.StartResult.IN_RUN, runs.start(p, course, RunManager.StartCause.COMMAND));
        UUID other = UUID.randomUUID();
        course.state(Course.State.CLOSED);
        assertEquals(RunManager.StartResult.COURSE_CLOSED, runs.start(other, course, RunManager.StartCause.COMMAND));
        course.state(Course.State.DRAFT);
        assertEquals(RunManager.StartResult.DRAFT_NOT_ADMIN, runs.start(other, course, RunManager.StartCause.COMMAND));
        runs.admins(id -> id.equals(other));
        assertEquals(RunManager.StartResult.ARMED, runs.start(other, course, RunManager.StartCause.COMMAND), "admins test drafts");
        course.state(Course.State.OPEN);
        UUID third = UUID.randomUUID();
        runs.enabled(() -> false);
        assertEquals(RunManager.StartResult.FEATURE_OFF, runs.start(third, course, RunManager.StartCause.COMMAND));
        runs.enabled(() -> true);
        runs.events(e -> { if (e instanceof RunEvents.RunStartingEvent starting) starting.setCancelled(true); });
        assertEquals(RunManager.StartResult.VETOED, runs.start(third, course, RunManager.StartCause.COMMAND));
        assertFalse(sessions.active(third), "a vetoed start touches nothing");
        assertTrue(ports.get(third) == null || ports.get(third).calls.isEmpty());
    }

    // ------------------------------------------------------------------ gates

    @Test void gatesInOrderAdvance_aSkippedGateDoesNot() {
        walk(5, 25);                                    // START, then the plate
        Run run = runs.run(p).orElseThrow();
        assertEquals(2, run.nextGateIndex());
        assertEquals(1, run.lastCheckpoint());
        walk(25, 45);
        assertTrue(runs.run(p).isEmpty(), "finished");
        assertTrue(events.stream().anyMatch(e -> e instanceof RunEvents.RunFinishedEvent));

        UUID q = UUID.randomUUID();
        Vec at = new Vec(5, 64, 3);                     // beside the plate (z=3) and beside CP 2
        for (double x = 5.25; x <= 45; x += 0.25) { clock.addAndGet(50 * MS); runs.move(q, at, new Vec(x, 64, x < 12 ? 0 : 3)); at = new Vec(x, 64, x < 12 ? 0 : 3); }
        Run skipped = runs.run(q).orElseThrow();
        assertEquals(1, skipped.nextGateIndex(), "the plate was skipped, nothing after it counts");
    }

    @Test void anyOrder_acceptsAnyCheckpoint_finishNeedsAll() {
        course.rules(course.rules().with("anyOrder", true));
        walk(5, 12);
        Vec at = new Vec(12, 64, 0);
        for (double x = 12.25; x <= 35; x += 0.25) { Vec next = new Vec(x, 64, x < 15 || x > 25 ? 0 : 3); clock.addAndGet(50 * MS); runs.move(p, at, next); at = next; }
        Run run = runs.run(p).orElseThrow();
        assertEquals(2, run.lastCheckpoint(), "CP 2 counted before CP 1");
        walk(35, 45);
        assertTrue(runs.run(p).isPresent(), "finish does not count while the plate is missing");
        assertEquals(List.of(), events.stream().filter(e -> e instanceof RunEvents.RunFinishedEvent).toList());
    }

    @Test void teleport_breaksTheChain_noCrossingAcrossIt() {
        walk(5, 15);
        runs.teleported(p, new Vec(25, 64, 0), true);
        clock.addAndGet(50 * MS);
        runs.move(p, new Vec(15, 64, 0), new Vec(25.2, 64, 0));      // a stale "from" before the teleport
        walk(25.2, 26);
        assertEquals(1, runs.run(p).orElseThrow().nextGateIndex(), "the plate was not counted");
    }

    @Test void foreignTeleport_abortsTheRun() {
        walk(5, 15);
        runs.teleported(p, new Vec(100, 64, 100), false);
        assertTrue(runs.run(p).isEmpty());
        assertEquals(RunManager.AbortReason.FOREIGN_TELEPORT, aborted().reason());
        assertFalse(sessions.active(p));
    }

    // Seen in the client: /games during a run opens a Core screen that seats the player; closing it puts the player
    // back on the same spot with a plugin teleport, and the run ended with "you were teleported away".
    @Test void aForeignTeleportBackToTheSameSpot_keepsTheRun_oneAwayStillEndsIt() {
        walk(5, 15);
        runs.teleported(p, new Vec(15, 64.6, 0), false);
        assertTrue(runs.run(p).isPresent(), "back on the spot where the last move ended");
        walk(15, 22);
        assertEquals(2, runs.run(p).orElseThrow().nextGateIndex(), "the plate after it still counts");
        runs.teleported(p, new Vec(23.5, 64, 0), false);
        assertTrue(runs.run(p).isEmpty(), "more than a block away is a foreign teleport");
        assertEquals(RunManager.AbortReason.FOREIGN_TELEPORT, aborted().reason());
    }

    @Test void stepLongerThanMaxStep_isTreatedAsATeleport() {
        walk(5, 15);
        clock.addAndGet(50 * MS);
        runs.move(p, new Vec(15, 64, 0), new Vec(15 + 5.5, 64, 0));  // over the plate in one step
        walk(20.5, 22);
        assertEquals(1, runs.run(p).orElseThrow().nextGateIndex());
    }

    @Test void fallingBelowTheFloor_resetsToTheLastCheckpointWithThePenalty() {
        course.rules(course.rules().with("resetPenaltyMillis", 2000));
        walk(5, 25);
        teleports.clear();
        clock.addAndGet(50 * MS);
        runs.move(p, new Vec(25, 64, 0), new Vec(25, 60.5, 0));
        Run run = runs.run(p).orElseThrow();
        assertEquals(1, run.resets());
        assertEquals(2000, run.penaltyMillis());
        assertEquals(List.of(p + " " + new Vec(20.5, 64, 0)), teleports);
        walk(20.5, 22);
        assertEquals(2, run.nextGateIndex(), "the plate is not counted again after the reset onto it");
    }

    @Test void leavingTheRegionSideways_abortsAfterTheGraceTime_comingBackDoesNot() {
        walk(5, 15);
        clock.addAndGet(50 * MS);
        runs.move(p, new Vec(15, 64, 4.8), new Vec(15, 64, 6.2));
        clock.addAndGet(2_000 * MS);
        runs.tick();
        assertTrue(runs.run(p).isPresent(), "2 s outside");
        clock.addAndGet(50 * MS);
        runs.move(p, new Vec(15, 64, 6.2), new Vec(15, 64, 4.5));
        clock.addAndGet(5_000 * MS);
        runs.tick();
        assertTrue(runs.run(p).isPresent(), "came back within the grace time");
        clock.addAndGet(50 * MS);
        runs.move(p, new Vec(15, 64, 4.5), new Vec(15, 64, 6.2));
        clock.addAndGet(3_100 * MS);
        runs.tick();
        assertTrue(runs.run(p).isEmpty());
        assertEquals(RunManager.AbortReason.REGION, aborted().reason());
    }

    @Test void leavingTheRegionUpwards_startsTheGraceTimeToo_notAReset() {
        walk(5, 15);
        clock.addAndGet(50 * MS);
        runs.move(p, new Vec(15, 80.5, 0), new Vec(15, 81.2, 0));     // region max y 80: out over the top
        assertEquals(0, runs.run(p).orElseThrow().resets(), "not a reset");
        clock.addAndGet(3_100 * MS);
        runs.tick();
        assertEquals(RunManager.AbortReason.REGION, aborted().reason());
    }

    @Test void startInAVehicleOrWhileDead_isRefusedWithAReason() {
        runs.refusals(id -> id.equals(p) ? RunManager.StartResult.IN_VEHICLE : null);
        assertEquals(RunManager.StartResult.IN_VEHICLE, runs.start(p, course, RunManager.StartCause.COMMAND));
        walk(5, 15);
        assertTrue(runs.run(p).isEmpty(), "walking through START does not start either");
        assertFalse(sessions.active(p));
        runs.refusals(id -> RunManager.StartResult.DEAD);
        assertEquals(RunManager.StartResult.DEAD, runs.start(UUID.randomUUID(), course, RunManager.StartCause.COMMAND));
    }

    @Test void deathWithoutADamageEvent_restoresAfterTheRespawn_abortsMeanwhileWait() {
        course.rules(course.rules().with("timeLimitSeconds", 5));
        walk(5, 15);
        runs.died(p);
        clock.addAndGet(10_000 * MS);
        runs.tick();
        runs.abortCourse("run", RunManager.AbortReason.RULES_CHANGED);
        assertTrue(runs.run(p).isPresent(), "nothing is restored onto a dead player");
        assertFalse(ports.get(p).calls.contains("apply"));
        runs.respawned(p);
        assertTrue(runs.run(p).isEmpty());
        assertTrue(ports.get(p).calls.contains("apply"), "restored after the respawn");
        assertEquals(RunManager.AbortReason.RULES_CHANGED, aborted().reason(), "the first reason that came while dead");
    }

    @Test void deathWithoutADamageEvent_plainRespawn_isDeath_quitWhileDeadEndsAtOnce() {
        walk(5, 15);
        runs.died(p);
        runs.respawned(p);
        assertEquals(RunManager.AbortReason.DEATH, aborted().reason());
        UUID q = UUID.randomUUID();
        runs.start(q, course, RunManager.StartCause.COMMAND);
        runs.died(q);
        runs.abort(q, RunManager.AbortReason.QUIT);
        assertTrue(runs.run(q).isEmpty(), "quit and disable never wait");
    }

    @Test void fallingOutThroughTheBottomOfTheRegion_isAReset() {
        Course deep = corridor(Rules.classic());
        deep.floorY(-64);
        runs.courses(() -> List.of(deep));
        walk(5, 15);
        clock.addAndGet(50 * MS);
        runs.move(p, new Vec(15, 61, 0), new Vec(15, 59.5, 0));
        assertEquals(1, runs.run(p).orElseThrow().resets());
    }

    // ------------------------------------------------------------------ time

    @Test void lagDoesNotShortenTime() {
        Course straight = new Course("lag", "Lag", Mode.PARKOUR, "world", new Vec(0, 60, -5), new Vec(60, 80, 5), 61);
        straight.gates(List.of(new Gate(0, Gate.Kind.START, wall(10), new Vec(9.5, 64, 0), -90f, 0f, ""),
                new Gate(1, Gate.Kind.FINISH, wall(40), new Vec(40.5, 64, 0), -90f, 0f, "")));
        straight.state(Course.State.OPEN);
        runs.courses(() -> List.of(straight));
        clock.addAndGet(50 * MS);
        runs.move(p, new Vec(9.8, 64, 0), new Vec(10.0, 64, 0));      // ends exactly on START: t = 1
        long start = clock.get();
        assertEquals(start, runs.run(p).orElseThrow().startNanos());
        // the server lags: in 30 s only 400 moves arrive (one every 75 ms instead of every 50 ms)
        Vec at = new Vec(10, 64, 0);
        for (int k = 1; k <= 400; k++) {
            Vec next = new Vec(k == 400 ? 40.0 : 10 + k * 0.075, 64, 0);
            clock.addAndGet(75 * MS);
            runs.move(p, at, next);
            at = next;
        }
        RunEvents.RunFinishedEvent finished = finished();
        assertEquals(30_000, finished.millis());
    }

    @Test void timeLimit_abortsWithTimeLimit() {
        course.rules(course.rules().with("timeLimitSeconds", 5));
        walk(5, 12);
        clock.addAndGet(4_000 * MS);
        runs.tick();
        assertTrue(runs.run(p).isPresent());
        clock.addAndGet(1_500 * MS);
        runs.tick();
        assertTrue(runs.run(p).isEmpty());
        assertEquals(RunManager.AbortReason.TIME_LIMIT, aborted().reason());
    }

    @Test void restartOnStart_restartsWhenCrossingStartAgain() {
        course.rules(course.rules().with("resetPenaltyMillis", 1000));
        walk(5, 25);
        runs.reset(p);
        Run run = runs.run(p).orElseThrow();
        assertEquals(1, run.resets());
        runs.teleported(p, new Vec(8, 64, 0), true);
        walk(8, 9.9);
        long before = clock.get();
        walk(9.9, 10.1, 0.2, 64, 0);
        Run again = runs.run(p).orElseThrow();
        assertEquals(before + 25 * MS, again.startNanos(), 1000, "restarted at the new crossing");
        assertEquals(0, again.resets());
        assertEquals(0, again.penaltyMillis());
        assertEquals(1, again.nextGateIndex());

        course.rules(course.rules().with("restartOnStart", false));
        UUID q = UUID.randomUUID();
        Vec at = new Vec(5, 64, 0);
        for (double x = 5.25; x <= 15; x += 0.25) { clock.addAndGet(50 * MS); runs.move(q, at, new Vec(x, 64, 0)); at = new Vec(x, 64, 0); }
        long first = runs.run(q).orElseThrow().startNanos();
        runs.teleported(q, new Vec(8, 64, 0), true);
        at = new Vec(8, 64, 0);
        for (double x = 8.25; x <= 12; x += 0.25) { clock.addAndGet(50 * MS); runs.move(q, at, new Vec(x, 64, 0)); at = new Vec(x, 64, 0); }
        assertEquals(first, runs.run(q).orElseThrow().startNanos(), "no restart");
    }

    @Test void finish_endsTheSessionAndReportsTimeResetsAndRank() {
        course.rules(course.rules().with("resetPenaltyMillis", 500));
        walk(5, 25);
        runs.reset(p);
        walk(20.5, 45);
        RunEvents.RunFinishedEvent finished = finished();
        assertEquals(1, finished.resets());
        assertEquals(1, finished.rank());
        assertTrue(finished.firstFinish());
        assertTrue(finished.personalBest());
        assertFalse(sessions.active(p));
        assertTrue(ports.get(p).calls.contains("apply"));
        assertEquals(finished.millis(), boards.best("run", p).orElseThrow().millis());
        assertTrue(finished.millis() >= 500);
        assertTrue(runs.run(p).isEmpty());
    }

    @Test void finishOnADraft_doesNotEnterTheLeaderboard() {
        course.state(Course.State.DRAFT);
        runs.admins(id -> true);
        walk(5, 45);
        assertEquals(0, finished().rank());
        assertTrue(boards.top("run", 10).isEmpty());
    }

    @Test void quit_endsTheSessionSynchronously() {
        walk(5, 15);
        runs.abort(p, RunManager.AbortReason.QUIT);
        assertFalse(sessions.active(p));
        assertTrue(ports.get(p).calls.contains("apply"), "restored inside the call");
        assertTrue(runs.run(p).isEmpty());
        assertEquals(RunManager.AbortReason.QUIT, aborted().reason());
    }

    private List<RunEvents.CheckpointEvent> checkpoints() {
        return events.stream().filter(e -> e instanceof RunEvents.CheckpointEvent).map(e -> (RunEvents.CheckpointEvent) e).toList();
    }

    @Test void splits_againstThePersonalBestOfThisLayout_penaltiesIncluded_noneWithoutABestRun() {
        course = corridor(Rules.classic().with("resetPenaltyMillis", 1000));
        walk(5, 45);                                                     // first run: nothing to compare with
        List<RunEvents.CheckpointEvent> first = checkpoints();
        assertEquals(2, first.size());
        assertTrue(first.stream().allMatch(c -> c.deltaMillis().isEmpty()), "no splits without a best run");
        Map<Integer, Long> stored = boards.best("run", p).orElseThrow().splits();
        assertEquals(Map.of(1, first.get(0).splitMillis(), 2, first.get(1).splitMillis()), stored, "splits stored with the best run");

        events.clear();
        walk(5, 45, 0.5, 64, 0);                                         // a faster run
        List<RunEvents.CheckpointEvent> second = checkpoints();
        long d1 = second.get(0).deltaMillis().orElseThrow();
        assertEquals(second.get(0).splitMillis() - stored.get(1), d1);
        assertTrue(d1 < 0, "ahead: " + d1);
        Map<Integer, Long> best = boards.best("run", p).orElseThrow().splits();
        assertEquals(second.get(1).splitMillis(), best.get(2), "the new best run's splits replace the old ones");

        events.clear();
        walk(5, 25);                                                     // slower, with a reset after checkpoint 1
        runs.reset(p);
        Run run = runs.run(p).orElseThrow();
        assertEquals(1000, run.penaltyMillis());
        walk(20.5, 30.0);                                                // the step that ends on the plane crosses it
        RunEvents.CheckpointEvent behind = checkpoints().get(1);
        long elapsed = (clock.get() - run.startNanos()) / MS;
        assertEquals(elapsed + 1000, behind.splitMillis(), 60, "the split includes the penalty");
        assertEquals(behind.splitMillis() - best.get(2), behind.deltaMillis().orElseThrow());
        assertTrue(behind.deltaMillis().getAsLong() > 1000);
        assertEquals(behind.deltaMillis(), run.splitDelta(clock.get()), "shown in the action bar for a moment");
        assertEquals(2, run.splitGate());
        assertTrue(run.splitDelta(clock.get() + RunManager.SPLIT_SHOW_NANOS + 1).isEmpty(), "then the plain timer again");
        walk(30.0, 45);
        assertEquals(best, boards.best("run", p).orElseThrow().splits(), "a slower run keeps the best run's splits");

        events.clear();
        course.layoutVersion(course.layoutVersion() + 1);
        boards.newLayout("run", course.layoutVersion());
        walk(5, 45);
        assertEquals(2, checkpoints().size(), "the run after the walk away from the finish started");
        assertTrue(checkpoints().stream().allMatch(c -> c.deltaMillis().isEmpty()), "a new layout has no best run yet");
    }

    // ------------------------------------------------------------------ after a run: no new walking start at once

    @Test void afterAFinish_aStepThroughStartAtOnceStartsNoRun_afterASecondAwayFromStartItDoes() {
        walk(9.0, 41.0);
        assertTrue(runs.run(p).isEmpty(), "finished");
        // the player stands in front of START again (restored there, or walked back) and steps through it
        clock.addAndGet(50 * MS);
        runs.move(p, new Vec(9.8, 64, 0), new Vec(10.1, 64, 0));
        assertTrue(runs.run(p).isEmpty(), "no new run right after the end");
        walk(10.1, 9.0);
        clock.addAndGet(5 * RunManager.REARM_NANOS);
        walk(9.0, 12.0);
        assertTrue(runs.run(p).isEmpty(), "still at START all the time: no run, however long it waited");
        walk(12.0, 5.0);                                        // away from START (more than 2 blocks before it)
        clock.addAndGet(RunManager.REARM_NANOS);
        walk(5.0, 6.5);
        walk(6.5, 5.0);
        assertTrue(runs.disarmed(p), "standing still away from START does not count, only moving there");
        walk(5.0, 0.5);                                         // over a second of moves away from START
        walk(0.5, 14.0);
        assertTrue(runs.run(p).orElseThrow().started(), "after a second away from START, walking through starts again");
    }

    @Test void afterAnAbort_too_andAJoinDisarmsForASecond() {
        walk(5, 14);
        runs.abort(p, RunManager.AbortReason.LEFT);
        walk(14.0, 9.0);
        walk(9.0, 11.0);
        assertTrue(runs.run(p).isEmpty(), "no walking start right after /games leave");
        walk(11.0, 5.0);
        clock.addAndGet(RunManager.REARM_NANOS);
        runs.joined(p);                                          // e.g. a rejoin: the second starts again
        walk(5.0, 6.0);
        walk(6.0, 5.0);
        assertTrue(runs.run(p).isEmpty());
        clock.addAndGet(RunManager.REARM_NANOS);
        walk(5.0, 14.0);
        assertTrue(runs.run(p).isEmpty(), "waiting a second without moving does not count");
        walk(14.0, 0.5);
        walk(0.5, 14.0);
        assertTrue(runs.run(p).isPresent(), "after a second of moves away from START it starts");
    }

    /** A START entered by falling: a horizontal plane at y 60 facing down, the spawn 2 blocks above it. */
    static Course drop() {
        GateShape down = new GateShape.PlaneBox(new Vec(100.5, 60, 0.5), new Vec(0, -1, 0), 2, 2);
        GateShape finish = new GateShape.PlaneBox(new Vec(100.5, 30, 0.5), new Vec(0, -1, 0), 2, 2);
        Course c = new Course("drop", "Drop", Mode.PARKOUR, "world", new Vec(95, 5, -5), new Vec(105, 90, 5), 10);
        c.gates(List.of(new Gate(0, Gate.Kind.START, down, new Vec(100.5, 62, 0.5), 0f, 0f, ""),
                new Gate(1, Gate.Kind.FINISH, finish, new Vec(100.5, 29, 0.5), 0f, 0f, "")));
        c.state(Course.State.OPEN);
        return c;
    }

    /** Falls straight down at x/z 100.5/0.5 in steps of 0.5. */
    Vec fall(double y0, double y1) {
        Vec at = new Vec(100.5, y0, 0.5);
        for (double y = y0 - 0.5; y >= y1 - 1e-9; y -= 0.5) { Vec next = new Vec(100.5, y, 0.5); clock.addAndGet(50 * MS); runs.move(p, at, next); at = next; }
        return at;
    }

    @Test void aRestoreInFrontOfAStart_putsThePlayerAtTheExitPoint_fallingThroughStartsNoRun() {
        Course drop = drop();
        runs.courses(() -> List.of(course, drop));
        FakePort port = ports.computeIfAbsent(p, k -> new FakePort());
        // the walking start is seen in the move that crosses the plane: the saved place is the step before it
        port.captured = PlayerState.empty().at("world", 100.5, 60.4, 0.5, 0f, 0f);
        fall(61.0, 59.0);
        assertTrue(runs.run(p).orElseThrow().started(), "started by falling through START");
        fall(59.0, 29.0);
        assertTrue(runs.run(p).isEmpty(), "finished");
        assertEquals(PlayerState.empty().at("world", 100.5, 62, 0.5, 0f, 0f), port.applied, "the START spawn, not the place above the plane");
        // the restored player falls again, through START: no new run
        fall(62.0, 40.0);
        assertTrue(runs.run(p).isEmpty(), "no run after the restore");

        // with an exit point set, the player stands there
        drop.exit(new Course.Exit(new Vec(90.5, 64, 0.5), 90f, 0f));
        clock.addAndGet(2 * RunManager.REARM_NANOS);
        fall(50.0, 35.0);                                       // 1.5 s of moves away from START
        fall(61.0, 59.0);
        assertTrue(runs.run(p).orElseThrow().started(), "away from START for a second: falling through starts again");
        runs.abort(p, RunManager.AbortReason.LEFT);
        assertEquals(PlayerState.empty().at("world", 90.5, 64, 0.5, 90f, 0f), port.applied);

        // control: a command start from far away goes back to that place
        port.captured = PlayerState.empty().at("world", 40, 64, 0, 0f, 0f);
        assertEquals(RunManager.StartResult.ARMED, runs.start(p, drop, RunManager.StartCause.COMMAND));
        runs.abort(p, RunManager.AbortReason.LEFT);
        assertEquals(PlayerState.empty().at("world", 40, 64, 0, 0f, 0f), port.applied);
        // another world: kept as saved
        port.captured = PlayerState.empty().at("nether", 100.5, 60.4, 0.5, 0f, 0f);
        assertEquals(RunManager.StartResult.ARMED, runs.start(p, drop, RunManager.StartCause.COMMAND));
        runs.abort(p, RunManager.AbortReason.LEFT);
        assertEquals("nether", port.applied.world());
        assertEquals(60.4, port.applied.y());
    }

    @Test void theRestoreAtAJoinAfterACrash_isPlacedAndDisarmed_too() {
        Course drop = drop();
        runs.courses(() -> List.of(course, drop));
        FakePort port = ports.computeIfAbsent(p, k -> new FakePort());
        port.captured = PlayerState.empty().at("world", 100.5, 60.4, 0.5, 0f, 0f);
        fall(61.0, 59.0);
        assertTrue(runs.run(p).isPresent());
        // the server dies: a new engine on the same snapshot folder
        Sessions after = new Sessions(new SnapshotStore(dir));
        RunManager restarted = new RunManager(clock::get, after, boards, id -> port);
        restarted.courses(() -> List.of(course, drop));
        clock.addAndGet(60 * RunManager.REARM_NANOS);
        after.onJoin(p, port);
        restarted.joined(p);
        assertEquals(PlayerState.empty().at("world", 100.5, 62, 0.5, 0f, 0f), port.applied);
        // a client that loads for seconds after the join stands still above START (26.3 client, run 2026-11-20-20-55-13)
        clock.addAndGet(5 * RunManager.REARM_NANOS);
        Vec at = new Vec(100.5, 62, 0.5);
        for (double y = 61.5; y >= 50; y -= 0.5) { Vec next = new Vec(100.5, y, 0.5); clock.addAndGet(50 * MS); restarted.move(p, at, next); at = next; }
        assertTrue(restarted.run(p).isEmpty(), "falling from the restore place through START starts no run");
    }

    private RunEvents.RunAbortedEvent aborted() {
        return (RunEvents.RunAbortedEvent) events.stream().filter(e -> e instanceof RunEvents.RunAbortedEvent).reduce((a, b) -> b).orElseThrow();
    }

    @Test void onRunner_handsTheTickAndAbortsToTheRunnersThread() {
        var handed = new ArrayList<Runnable>();
        runs.onRunner((id, work) -> handed.add(work));
        course.rules(course.rules().with("timeLimitSeconds", 5));
        walk(5, 12);
        clock.addAndGet(6_000 * MS);
        runs.tick();
        assertTrue(runs.run(p).isPresent(), "nothing happens before the runner's thread runs it");
        assertEquals(1, handed.size());
        handed.remove(0).run();
        assertTrue(runs.run(p).isEmpty());
        assertEquals(RunManager.AbortReason.TIME_LIMIT, aborted().reason());
    }

    @Test void tickOfOnePlayer_timeLimitAbortsOnlyHim() {
        course.rules(course.rules().with("timeLimitSeconds", 5));
        walk(5, 12);
        clock.addAndGet(6_000 * MS);
        runs.tick(UUID.randomUUID());
        assertTrue(runs.run(p).isPresent(), "a stranger's tick");
        runs.tick(p);
        assertTrue(runs.run(p).isEmpty());
    }

    private RunEvents.RunFinishedEvent finished() {
        return (RunEvents.RunFinishedEvent) events.stream().filter(e -> e instanceof RunEvents.RunFinishedEvent).reduce((a, b) -> b).orElseThrow();
    }
}
