package at.esoren.vystormminigames.elytra;

import static org.junit.jupiter.api.Assertions.*;

import at.esoren.vystormminigames.course.Boost;
import at.esoren.vystormminigames.course.Course;
import at.esoren.vystormminigames.course.ElytraSettings;
import at.esoren.vystormminigames.course.Gate;
import at.esoren.vystormminigames.course.GateShape;
import at.esoren.vystormminigames.course.Mode;
import at.esoren.vystormminigames.course.Vec;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.LinkedBlockingQueue;
import java.util.concurrent.TimeUnit;
import org.junit.jupiter.api.Test;

class CourseCheckTest {
    /** Launch at z = 0 (body at y 100.9), START ring at z = 10, then rings at the given (z, y) with a boost. */
    static List<Gate> line(double[][] rings, Boost boost) {
        List<Gate> gates = new ArrayList<>();
        gates.add(new Gate(0, Gate.Kind.START, new GateShape.Ring(new Vec(0, 100.9, 10), new Vec(0, 0, 1), 4), new Vec(0, 100, 0), 0, 0, ""));
        for (int i = 0; i < rings.length; i++) {
            boolean last = i == rings.length - 1;
            gates.add(new Gate(i + 1, last ? Gate.Kind.FINISH : Gate.Kind.CHECKPOINT,
                    new GateShape.Ring(new Vec(0, rings[i][1], rings[i][0]), new Vec(0, 0, 1), 4), new Vec(0, rings[i][1] - 0.9, rings[i][0] + 0.5), 0, 0, "", last ? Boost.NONE : boost));
        }
        return gates;
    }

    static List<CourseCheck.Warning> check(List<Gate> gates) { return CourseCheck.check(new CourseCheck.Input(gates, ElytraSettings.defaults())); }

    @Test void aLevelLineOfBoostRings40Apart_hasNoWarnings() {
        List<CourseCheck.Warning> w = check(line(new double[][]{{50, 100.9}, {90, 100.9}, {130, 100.9}, {170, 100.9}}, Boost.DEFAULT));
        assertEquals(List.of(), w);
    }

    @Test void aRing60AboveAt20Ahead_isUnreachable() {
        List<CourseCheck.Warning> w = check(line(new double[][]{{30, 160.9}, {70, 150}}, Boost.DEFAULT));
        assertTrue(w.stream().anyMatch(x -> x.ring() == 1 && x.kind() == CourseCheck.Kind.UNREACHABLE), w.toString());
    }

    @Test void threeRestoreRingsClimbing_areAnEndlessLadder() {
        List<CourseCheck.Warning> w = check(line(new double[][]{{50, 105}, {90, 125}, {130, 145}, {170, 165}, {210, 160}}, new Boost(Boost.Kind.RESTORE, 1.5)));
        assertEquals(1, w.stream().filter(x -> x.kind() == CourseCheck.Kind.CLIMBS_FOREVER).count(), w.toString());
        assertEquals(3, w.stream().filter(x -> x.kind() == CourseCheck.Kind.CLIMBS_FOREVER).findFirst().orElseThrow().ring());
    }

    @Test void check_runsOffTheServerThread_andAnswersOnIt() throws Exception {
        LinkedBlockingQueue<Runnable> serverThread = new LinkedBlockingQueue<>();
        List<String> threads = new java.util.concurrent.CopyOnWriteArrayList<>();
        CourseCheck.Runner runner = new CourseCheck.Runner(task -> new Thread(task, "check-async").start(), serverThread::add,
                input -> { threads.add("check " + Thread.currentThread().getName()); return List.of(); });
        List<CourseCheck.Warning>[] got = new List[1];
        assertTrue(runner.submit(new CourseCheck.Input(List.of(), ElytraSettings.defaults()), w -> { threads.add("answer " + Thread.currentThread().getName()); got[0] = w; }));
        Runnable answer = serverThread.poll(10, TimeUnit.SECONDS);
        assertNotNull(answer, "the answer is handed to the server thread");
        assertNull(got[0], "and not delivered before the server thread runs it");
        answer.run();
        assertEquals(List.of("check check-async", "answer " + Thread.currentThread().getName()), threads);
        assertEquals(List.of(), got[0]);
        assertFalse(runner.busy());
    }

    @Test void aFailingCheck_isLoggedOnceWithTheCourseId_andAnswersNull() {
        List<String> log = new ArrayList<>();
        List<Throwable> causes = new ArrayList<>();
        CourseCheck.Runner runner = new CourseCheck.Runner(Runnable::run, Runnable::run, input -> { throw new IllegalStateException("model broke"); })
                .log((line, failure) -> { log.add(line); causes.add(failure); });
        Course c = new Course("sky-wings", "Sky", Mode.ELYTRA, "world", Vec.ZERO, new Vec(9, 9, 9), 0);
        List<List<CourseCheck.Warning>> answers = new ArrayList<>();
        assertTrue(runner.submit(CourseCheck.Input.of(c), answers::add));
        assertEquals(1, log.size(), "one line: " + log);
        assertTrue(log.get(0).contains("sky-wings") && log.get(0).contains("model broke"), log.get(0));
        assertInstanceOf(IllegalStateException.class, causes.get(0), "the stack trace goes along");
        assertEquals(1, answers.size());
        assertNull(answers.get(0), "the admin gets the failed answer");
        assertFalse(runner.busy());
        // control: a check that works writes nothing
        CourseCheck.Runner fine = new CourseCheck.Runner(Runnable::run, Runnable::run, input -> List.of()).log((line, failure) -> log.add(line));
        assertTrue(fine.submit(CourseCheck.Input.of(c), w -> {}));
        assertEquals(1, log.size());
    }

    @Test void onlyOneCheckAtATime() {
        List<Runnable> async = new ArrayList<>();
        CourseCheck.Runner runner = new CourseCheck.Runner(async::add, Runnable::run, input -> List.of());
        assertTrue(runner.submit(new CourseCheck.Input(List.of(), ElytraSettings.defaults()), w -> {}));
        assertFalse(runner.submit(new CourseCheck.Input(List.of(), ElytraSettings.defaults()), w -> {}), "busy");
        async.get(0).run();
        assertTrue(runner.submit(new CourseCheck.Input(List.of(), ElytraSettings.defaults()), w -> {}));
    }

    @Test void theAutomaticCheck_needsTheSwitch_anElytraCourse_andAtMost40Rings() {
        Course c = new Course("w", "w", Mode.ELYTRA, "world", Vec.ZERO, new Vec(9, 9, 9), 0);
        double[][] forty = new double[39][];
        for (int i = 0; i < forty.length; i++) forty[i] = new double[]{50 + 40 * i, 100.9};
        c.gates(line(forty, Boost.DEFAULT));
        assertEquals(40, c.gates().size());
        assertTrue(CourseCheck.autoRun(true, c));
        assertFalse(CourseCheck.autoRun(false, c), "off by default");
        double[][] fortyOne = new double[40][];
        for (int i = 0; i < fortyOne.length; i++) fortyOne[i] = new double[]{50 + 40 * i, 100.9};
        c.gates(line(fortyOne, Boost.DEFAULT));
        assertFalse(CourseCheck.autoRun(true, c), "41 rings");
        Course parkour = new Course("p", "p", Mode.PARKOUR, "world", Vec.ZERO, new Vec(9, 9, 9), 0);
        assertFalse(CourseCheck.autoRun(true, parkour));
    }
}
