package at.esoren.vystormminigames.run;

import static org.junit.jupiter.api.Assertions.*;

import at.esoren.vystormminigames.board.Leaderboards;
import at.esoren.vystormminigames.course.Boost;
import at.esoren.vystormminigames.course.Course;
import at.esoren.vystormminigames.course.ElytraSettings;
import at.esoren.vystormminigames.course.Gate;
import at.esoren.vystormminigames.course.GateShape;
import at.esoren.vystormminigames.course.Mode;
import at.esoren.vystormminigames.course.Rules;
import at.esoren.vystormminigames.course.Vec;
import at.esoren.vystormminigames.session.Sessions;
import at.esoren.vystormminigames.session.SnapshotStore;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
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
 * Elytra runs along +z at y = 100 (feet; body at 100.9): START ring at z = 10 (launch point z = 0), rings at z = 40
 * (gate 1, boost FACING 0.3), z = 80 (gate 2, no boost), FINISH ring at z = 120; radius 4, facing +z. One move per
 * 50 ms of the fake clock; a move is one client tick, so its length is the speed in blocks per tick.
 */
class ElytraRunTest {
    static final long MS = 1_000_000L;
    @TempDir Path dir;
    private MockedStatic<Bukkit> bukkit;
    final AtomicLong clock = new AtomicLong(1_000_000_000_000L);
    final UUID p = UUID.randomUUID();
    final Map<UUID, RunManagerTest.FakePort> ports = new HashMap<>();
    final List<Event> events = new ArrayList<>();
    final List<String> launches = new ArrayList<>();
    final List<Vec> boosts = new ArrayList<>();
    final List<Vec> teleports = new ArrayList<>();
    Sessions sessions;
    RunManager runs;
    Course course;

    static Gate ring(int index, Gate.Kind kind, double z, Boost boost) {
        return new Gate(index, kind, new GateShape.Ring(new Vec(0, 100.9, z), new Vec(0, 0, 1), 4), new Vec(0, 100, z + 0.5), 0f, 0f, "", boost);
    }

    static Course wings() {
        Course c = new Course("wings", "Wings", Mode.ELYTRA, "world", new Vec(-60, 0, -20), new Vec(60, 200, 200), 10);
        c.rules(Rules.elytraCourse());
        c.gates(List.of(
                new Gate(0, Gate.Kind.START, new GateShape.Ring(new Vec(0, 100.9, 10), new Vec(0, 0, 1), 4), new Vec(0, 100, 0), 0f, 0f, ""),
                ring(1, Gate.Kind.CHECKPOINT, 40, Boost.DEFAULT),
                ring(2, Gate.Kind.CHECKPOINT, 80, Boost.NONE),
                ring(3, Gate.Kind.FINISH, 120, Boost.NONE)));
        c.state(Course.State.OPEN);
        return c;
    }

    @BeforeEach void setUp() {
        bukkit = Mockito.mockStatic(Bukkit.class);
        bukkit.when(Bukkit::getLogger).thenReturn(Logger.getLogger("Bukkit"));
        sessions = new Sessions(new SnapshotStore(dir));
        runs = new RunManager(clock::get, sessions, new Leaderboards(), id -> ports.computeIfAbsent(id, k -> new RunManagerTest.FakePort()));
        runs.events(events::add);
        runs.teleporter((id, feet, yaw, pitch) -> teleports.add(feet));
        runs.glider(new RunManager.Glider() {
            @Override public void launch(UUID player, Vec velocity) { launches.add(String.format(java.util.Locale.ROOT, "%.3f %.3f %.3f", velocity.x() + 0.0, velocity.y() + 0.0, velocity.z() + 0.0)); }
            @Override public void boost(UUID player, Vec velocity) { boosts.add(velocity); }
        });
        course = wings();
        runs.courses(() -> List.of(course));
    }

    @AfterEach void tearDown() { bukkit.close(); }

    /** Flies along +z from z0 to z1 at a constant step (blocks per move) at feet height y and side x. */
    Vec fly(double z0, double z1, double dz, double y, double x) {
        Vec at = new Vec(x, y, z0);
        int steps = (int) Math.round(Math.abs(z1 - z0) / Math.abs(dz));
        for (int k = 1; k <= steps; k++) {
            Vec next = new Vec(x, y, k == steps ? z1 : z0 + k * dz);
            clock.addAndGet(50 * MS);
            runs.move(p, at, next);
            at = next;
        }
        return at;
    }

    long missed() { return events.stream().filter(e -> e instanceof RunEvents.RingMissedEvent).count(); }

    @Test void commandStart_teleportsToTheLaunchPoint_andLaunchesAlongItsView() {
        assertEquals(RunManager.StartResult.ARMED, runs.start(p, course, RunManager.StartCause.COMMAND));
        assertEquals(List.of(new Vec(0, 100, 0)), teleports);
        assertEquals(List.of("0.000 0.000 1.500"), launches, "start speed 1.5 along yaw 0, pitch 0");
        fly(0, 12, 1.5, 100, 0);
        assertTrue(runs.run(p).orElseThrow().started(), "the timer starts at the START ring");
    }

    @Test void aReset_launchesAlongTheLastRingsFacing_atTheStartSpeed() {
        course.elytra(course.elytra().with("startSpeed", 1.2));
        runs.start(p, course, RunManager.StartCause.COMMAND);
        fly(0, 45, 1.5, 100, 0);
        launches.clear();
        runs.reset(p);
        assertEquals(new Vec(0, 100, 40.5), teleports.get(teleports.size() - 1));
        assertEquals(List.of("0.000 0.000 1.200"), launches);
    }

    @Test void aFacingBoostRing_addsItsStrengthAlongTheRing_andTheCapLimitsIt() {
        runs.start(p, course, RunManager.StartCause.COMMAND);
        fly(0, 45, 1.5, 100, 0);
        assertEquals(1, boosts.size(), "ring 1 boosts, the START ring has no boost");
        assertEquals(1.8, boosts.get(0).z(), 1e-9);
        assertEquals(0, boosts.get(0).x(), 1e-9);
        // fast through a strong ring: capped
        Course strong = wings();
        strong.gates(List.of(strong.gates().get(0), strong.gates().get(1).withBoost(new Boost(Boost.Kind.FACING, 1.5)), strong.gates().get(2), strong.gates().get(3)));
        course = strong;
        UUID q = UUID.randomUUID();
        runs.start(q, strong, RunManager.StartCause.COMMAND);
        Vec at = new Vec(0, 100, 0);
        for (double z = 2.5; z <= 45; z += 2.5) { Vec next = new Vec(0, 100, z); clock.addAndGet(50 * MS); runs.move(q, at, next); at = next; }
        assertEquals(3.0, boosts.get(boosts.size() - 1).length(), 1e-9, "2.5 + 1.5 capped at 3.0");
    }

    @Test void missedRing_nextRingDoesNotCount_andIsReportedOnce() {
        runs.start(p, course, RunManager.StartCause.COMMAND);
        fly(0, 30, 1.5, 100, 0);                 // through START
        fly(30, 50, 1.5, 100, 9);                // beside ring 1: x = 9 > radius 4 (+ margin)
        assertEquals(0, runs.run(p).orElseThrow().lastCheckpoint(), "ring 1 not reached");
        assertEquals(1, missed(), "told when passing ring 1's plane outside it");
        fly(50, 85, 1.5, 100, 0);                // through ring 2 dead centre
        Run run = runs.run(p).orElseThrow();
        assertEquals(0, run.lastCheckpoint(), "ring 2 does not count while ring 1 is missing");
        assertEquals(1, run.nextGateIndex(), "still waiting for ring 1");
        assertEquals(1, missed(), "the same missed ring is reported once");
        // fly back and take ring 1, then ring 2 counts
        runs.teleported(p, new Vec(0, 100, 30), true);
        fly(30, 45, 1.5, 100, 0);
        assertEquals(1, runs.run(p).orElseThrow().lastCheckpoint());
        runs.teleported(p, new Vec(0, 100, 70), true);
        fly(70, 85, 1.5, 100, 0);
        assertEquals(2, runs.run(p).orElseThrow().lastCheckpoint());
        assertEquals(1, missed());
    }

    @Test void groundContact_resetsWithThePenalty_orIsAllowed() {
        course.rules(course.rules().with("resetPenaltyMillis", 1000));
        runs.start(p, course, RunManager.StartCause.COMMAND);
        fly(0, 45, 1.5, 100, 0);
        launches.clear();
        assertTrue(runs.contact(p, Contact.GROUND));
        assertEquals(1000, runs.run(p).orElseThrow().penaltyMillis());
        assertEquals(1, launches.size(), "relaunched at ring 1");
        course.elytra(course.elytra().with("ground", ElytraSettings.Contact.ALLOWED));
        runs.rebind(course);
        assertFalse(runs.contact(p, Contact.GROUND));
        assertFalse(runs.contact(p, Contact.TRAP), "traps are traps by default");
        assertEquals(1000, runs.run(p).orElseThrow().penaltyMillis());
        assertTrue(runs.contact(p, Contact.WATER), "water still resets");
    }

    @Test void wallHit_addsTheWallPenaltyOnTopOfTheResetPenalty() {
        course.rules(course.rules().with("resetPenaltyMillis", 1000));
        course.elytra(course.elytra().with("wallPenaltyMillis", 3000));
        runs.start(p, course, RunManager.StartCause.COMMAND);
        fly(0, 20, 1.5, 100, 0);
        assertTrue(runs.contact(p, Contact.WALL));
        assertEquals(4000, runs.run(p).orElseThrow().penaltyMillis());
        assertEquals(1, runs.run(p).orElseThrow().resets());
    }

    @Test void parkourRuns_neverCallTheGlider_andIgnoreContacts() {
        Course parkour = RunManagerTest.corridor(Rules.classic());
        course = parkour;
        runs.start(p, parkour, RunManager.StartCause.COMMAND);
        assertEquals(List.of(), launches);
        assertFalse(runs.contact(p, Contact.GROUND));
        assertEquals(List.of(), boosts);
    }

    @Test void courseElytraOff_andNoGliderInTheKit_isRefused_insteadOfResettingForever() {
        course.elytra(course.elytra().with("courseElytra", false));
        assertEquals(RunManager.StartResult.NO_GLIDER, runs.start(p, course, RunManager.StartCause.COMMAND));
        assertTrue(runs.run(p).isEmpty(), "no run");
        assertFalse(sessions.active(p), "nothing of the player was put away");
        assertEquals(List.of(), teleports);
        assertEquals(List.of(), launches);
    }

    @Test void courseElytraOff_withAnElytraInTheKit_starts() {
        course.elytra(course.elytra().with("courseElytra", false));
        Map<String, Object> elytra = new java.util.LinkedHashMap<>();
        elytra.put("v", 4671);
        elytra.put("type", "ELYTRA");
        course.rules(course.rules().with("kit", List.of(elytra)));
        assertEquals(RunManager.StartResult.ARMED, runs.start(p, course, RunManager.StartCause.COMMAND));
    }

    @Test void courseElytraOff_onAParkourCourse_doesNotMatter() {
        Course jump = new Course("jump", "Jump", Mode.PARKOUR, "world", new Vec(-60, 0, -20), new Vec(60, 200, 200), 10);
        jump.gates(List.of(ring(0, Gate.Kind.START, 10, Boost.NONE), ring(1, Gate.Kind.FINISH, 40, Boost.NONE)));
        jump.state(Course.State.OPEN);
        jump.elytra(jump.elytra().with("courseElytra", false));
        assertEquals(RunManager.StartResult.ARMED, runs.start(p, jump, RunManager.StartCause.COMMAND));
    }
}
