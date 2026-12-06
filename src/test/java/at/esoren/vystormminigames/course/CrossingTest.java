package at.esoren.vystormminigames.course;

import static org.junit.jupiter.api.Assertions.*;

import java.util.ArrayList;
import java.util.List;
import java.util.OptionalDouble;
import org.junit.jupiter.api.Test;

/**
 * The traces of the offline prototype {@code sims/mg-parkour/gates.cjs} (20 samples per second) run through
 * {@link Crossing}; expected counts and crossing times are the "robust" columns of {@code gates-output.txt}.
 * The small detector below does what the run engine does with the results: only forward crossings count, a gate counts
 * once, a teleport or a step longer than {@link Crossing#MAX_STEP} per tick breaks the chain.
 */
class CrossingTest {
    /** Vertical box gate across a corridor at x=10, facing +x, 3 wide, 3 high, base y=64. */
    static final GateShape BOX = new GateShape.PlaneBox(new Vec(10, 65.5, 0), new Vec(1, 0, 0), 1.5, 1.5);
    /** Ring in the air at x=100, radius 2.5, centre y=100. */
    static final GateShape RING = new GateShape.Ring(new Vec(100, 100, 0), new Vec(1, 0, 0), 2.5);
    /** Pressure plate on a block top at y=65, x 20..21, z 0..1, 1/16 high. */
    static final GateShape.TouchBox PLATE = new GateShape.TouchBox(new Vec(20, 65, 0), new Vec(21, 65.0625, 1));
    static final double BODY = 0.9;

    record Sample(int tick, Vec p, boolean tp) {
        Sample(int tick, Vec p) { this(tick, p, false); }
    }

    static double mps(double v) { return v / 20; }

    static List<Sample> linear(Vec start, Vec vel, int ticks) { return linear(start, vel, ticks, 0); }

    static List<Sample> linear(Vec start, Vec vel, int ticks, int t0) {
        List<Sample> out = new ArrayList<>();
        for (int k = 0; k <= ticks; k++) out.add(new Sample(t0 + k, start.plus(vel.scale(k))));
        return out;
    }

    /** Vanilla-like sprint jump: 0.28 per tick forward, vy0 0.42, vy = (vy - 0.08) * 0.98, lands on ground. */
    static List<Sample> sprintJump(Vec start, double dirX, double ground, int ticks) {
        List<Sample> out = new ArrayList<>();
        double x = start.x(), y = start.y(), z = start.z(), vy = 0;
        boolean onGround = true;
        out.add(new Sample(0, new Vec(x, y, z)));
        for (int k = 1; k <= ticks; k++) {
            if (onGround && k == 3) { vy = 0.42; onGround = false; }
            x += 0.28 * dirX;
            if (!onGround) y += vy;
            if (!onGround) { vy = (vy - 0.08) * 0.98; if (y <= ground) { y = ground; onGround = true; } }
            out.add(new Sample(k, new Vec(x, y, z)));
        }
        return out;
    }

    static List<Sample> dropTicks(List<Sample> trace, int from, int n) {
        return trace.stream().filter(s -> !(s.tick() > from && s.tick() <= from + n)).toList();
    }

    /** Forward crossings counted by a run: once per gate, never across a teleport or an over-long step. */
    static List<Double> planeHits(GateShape gate, List<Sample> trace, boolean once) {
        List<Double> hits = new ArrayList<>();
        for (int i = 1; i < trace.size(); i++) {
            Sample a = trace.get(i - 1), b = trace.get(i);
            int dt = b.tick() - a.tick();
            if (b.tp() || b.p().minus(a.p()).length() > Crossing.MAX_STEP * dt) continue;
            OptionalDouble t = Crossing.plane(gate, a.p(), b.p());
            if (t.isEmpty()) continue;
            if (once && !hits.isEmpty()) continue;
            hits.add(a.tick() + t.getAsDouble() * dt);
        }
        return hits;
    }

    static int touchHits(List<Sample> trace) {
        int hits = 0;
        for (int i = 1; i < trace.size(); i++) {
            Sample a = trace.get(i - 1), b = trace.get(i);
            if (b.tp()) continue;
            if (Crossing.touchEntered(PLATE, a.p(), b.p())) hits++;
        }
        return hits;
    }

    static void once(GateShape gate, List<Sample> trace, double expectTicks) {
        List<Double> hits = planeHits(gate, trace, false);
        assertEquals(1, hits.size(), "forward crossings " + hits);
        assertEquals(expectTicks, hits.get(0), 0.001);
    }

    static void none(GateShape gate, List<Sample> trace) { assertEquals(List.of(), planeHits(gate, trace, false)); }

    // ------------------------------------------------------------------ plane gates

    @Test void walk43ThroughBox_countsOnce() { once(BOX, linear(new Vec(5, 64, 0), new Vec(mps(4.3), 0, 0), 40), 23.256); }

    @Test void sprint56ThroughBox_countsOnce() { once(BOX, linear(new Vec(5, 64, 0), new Vec(mps(5.6), 0, 0), 40), 17.857); }

    @Test void sprintJumpThroughBox_countsOnceAtTheExactInstant() { once(BOX, sprintJump(new Vec(7.5, 64, 0), 1, 64, 30), 8.929); }

    @Test void elytraStraightThroughRing_at30_50_80_countsOnce() {
        once(RING, linear(new Vec(60, 100, 0.5), new Vec(mps(30), 0, 0), 60), 26.667);
        once(RING, linear(new Vec(60, 100, 0.5), new Vec(mps(50), 0, 0), 60), 16);
        once(RING, linear(new Vec(60, 100, 0.5), new Vec(mps(80), 0, 0), 60), 10);
    }

    @Test void elytraDiagonalAndDivingThroughRing_countsOnce() {
        once(RING, linear(new Vec(60, 140, 0.3), new Vec(1, -1, 0).normalize().scale(mps(80)), 60), 14.142);
        double a = Math.PI / 3;
        once(RING, linear(new Vec(80, 100 + 20 * Math.tan(a), 0), new Vec(Math.cos(a), -Math.sin(a), 0).scale(mps(80)), 60), 10);
    }

    @Test void teleportAcrossBox_doesNotCount() {
        List<Sample> t = new ArrayList<>(linear(new Vec(5, 64, 0), new Vec(mps(4.3), 0, 0), 10));
        int last = t.get(t.size() - 1).tick();
        t.add(new Sample(last + 1, new Vec(14, 64, 0), true));
        t.addAll(linear(new Vec(14, 64, 0), new Vec(mps(4.3), 0, 0), 10, last + 1).subList(1, 11));
        none(BOX, t);
    }

    @Test void unflaggedJumpOf8mInOneTick_isATeleportAndDoesNotCount() {
        List<Sample> t = new ArrayList<>(linear(new Vec(5, 64, 0), new Vec(mps(4.3), 0, 0), 10));
        t.add(new Sample(11, new Vec(14, 64, 0)));
        assertTrue(t.get(11).p().minus(t.get(10).p()).length() > Crossing.MAX_STEP);
        none(BOX, t);
    }

    @Test void lagGapOf10Ticks_straightElytra50_countsOnce() {
        once(RING, dropTicks(linear(new Vec(60, 100, 0.5), new Vec(mps(50), 0, 0), 60), 15, 10), 16);
    }

    @Test void sCurveThroughRing_countsOnce_arcAroundRing_doesNot() {
        List<Sample> s = new ArrayList<>();
        for (int k = 0; k <= 60; k++) { double x = 90 + k * 0.6; double z = x < 100 ? 0 : -Math.pow(x - 100, 2) * 0.5; s.add(new Sample(k, new Vec(x, 100, z))); }
        once(RING, s, 16.667);
        List<Sample> arc = new ArrayList<>();
        for (int k = 0; k <= 40; k++) { double x = 94 + k * 0.6; double z = Math.abs(x - 100) < 6 ? 6 * Math.cos((x - 100) / 6 * Math.PI / 2) * 1.2 : 0; arc.add(new Sample(k, new Vec(x, 100, z))); }
        none(RING, arc);
    }

    @Test void startPlacedBeforeOnOrPastThePlane_onlyBeforeCounts() {
        once(BOX, linear(new Vec(9.8, 64, 0), new Vec(mps(4.3), 0, 0), 20), 0.93);
        none(BOX, linear(new Vec(10.0, 64, 0), new Vec(mps(4.3), 0, 0), 20));
        none(BOX, linear(new Vec(10.1, 64, 0), new Vec(mps(4.3), 0, 0), 20));
    }

    @Test void backwardsCrossing_isEmpty() {
        none(BOX, linear(new Vec(14, 64, 0), new Vec(-mps(4.3), 0, 0), 40));
        assertTrue(Crossing.plane(BOX, new Vec(10.2, 64, 0), new Vec(9.8, 64, 0)).isEmpty());
    }

    @Test void backwardsThenForwardsAgain_countsOnce() {
        List<Sample> t = new ArrayList<>(linear(new Vec(14, 64, 0), new Vec(-mps(4.3), 0, 0), 30));
        Sample last = t.get(t.size() - 1);
        t.addAll(linear(last.p(), new Vec(mps(4.3), 0, 0), 30, last.tick()).subList(1, 31));
        once(BOX, t, 41.395);
    }

    @Test void stepEndingExactlyOnThePlane_countsOnceOverTwoSteps() {
        List<Sample> t = linear(new Vec(9.0, 64, 0), new Vec(0.2, 0, 0), 12);
        assertEquals(10.0, t.get(5).p().x(), 0.0, "sample 5 ends exactly on the plane");
        once(BOX, t, 5);
        assertEquals(1.0, Crossing.plane(BOX, t.get(4).p(), t.get(5).p()).getAsDouble(), 1e-9, "sTo == 0 counts");
        assertTrue(Crossing.plane(BOX, t.get(5).p(), t.get(6).p()).isEmpty(), "sFrom == 0 does not");
    }

    @Test void jitterOnThePlane_givesForwardCrossingsButNeverOneStartingOnOrPastIt() {
        List<Sample> t = new ArrayList<>();
        for (int k = 0; k <= 40; k++) t.add(new Sample(k, new Vec(10 + (k < 5 ? (k - 5) * 0.2 : (k % 2 == 1 ? 0.01 : -0.01)), 64, 0)));
        List<Double> raw = planeHits(BOX, t, false);
        assertTrue(raw.size() > 1, "the plane sees the jitter: " + raw.size());
        for (int i = 1; i < t.size(); i++) {
            Vec from = t.get(i - 1).p(), to = t.get(i).p();
            if (Crossing.plane(BOX, from, to).isPresent()) assertTrue(from.x() < 10, "sFrom < 0 at step " + i);
        }
        List<Double> counted = planeHits(BOX, t, true);
        assertEquals(1, counted.size());
        assertEquals(4.952, counted.get(0), 0.001);
    }

    @Test void ringGraze_bodyInsideMarginCounts_outsideDoesNot() {
        once(RING, linear(new Vec(60, 100 - BODY, 2.45), new Vec(mps(40), 0, 0), 60), 20);   // r - 0.05
        once(RING, linear(new Vec(60, 100 - BODY, 2.7), new Vec(mps(40), 0, 0), 60), 20);    // r + 0.2, inside the margin
        none(RING, linear(new Vec(60, 100 - BODY, 2.9), new Vec(mps(40), 0, 0), 60));         // r + 0.4
        none(RING, linear(new Vec(60, 100 + 2.4, 0), new Vec(mps(40), 0, 0), 60));            // feet 2.4 above, body 3.3
    }

    @Test void boxEdgeGraze_feet02BesideTheEdge_countsWithTheMargin() {
        once(BOX, linear(new Vec(5, 64, 1.7), new Vec(mps(5.6), 0, 0), 40), 17.857);
    }

    @Test void bodyPoint_isFeetPlus09() { assertEquals(new Vec(1, 2.9, 3), Crossing.body(new Vec(1, 2, 3))); }

    @Test void touchBox_isNeverAPlane() { assertTrue(Crossing.plane(PLATE, new Vec(15, 65, 0.5), new Vec(25, 65, 0.5)).isEmpty()); }

    // ------------------------------------------------------------------ touch boxes

    @Test void walkOntoPlateAndStop_oneEnter_standing44Steps_noMore() {
        List<Sample> t = new ArrayList<>(linear(new Vec(17, 65, 0.5), new Vec(mps(4.3), 0, 0), 16));
        t.addAll(linear(new Vec(17 + 16 * mps(4.3), 65, 0.5), new Vec(0, 0, 0), 40, 16).subList(1, 41));
        assertEquals(1, touchHits(t));
        List<Sample> standing = linear(new Vec(20.5, 65, 0.5), new Vec(0, 0, 0), 44);
        assertEquals(0, touchHits(standing), "standing on it for 44 steps");
    }

    @Test void walkAndSprintAcrossPlate_oneEnter() {
        assertEquals(1, touchHits(linear(new Vec(17, 65, 0.5), new Vec(mps(4.3), 0, 0), 40)));
        assertEquals(1, touchHits(linear(new Vec(17, 65, 0.5), new Vec(mps(5.6), 0, 0), 40)));
        assertEquals(1, touchHits(linear(new Vec(17, 65.00001, 0.5), new Vec(mps(4.3), 0, 0), 40)), "float noise above the block top");
    }

    @Test void sprintJumpOverPlate_none_landingOnIt_one() {
        assertEquals(0, touchHits(sprintJump(new Vec(17.6, 65, 0.5), 1, 65, 30)));
        assertEquals(1, touchHits(sprintJump(new Vec(17.1, 65, 0.5), 1, 65, 16)));
    }

    @Test void elytraSkimming_aboveNone_throughPlateHeightOne() {
        assertEquals(0, touchHits(linear(new Vec(10, 65.5, 0.5), new Vec(mps(40), 0, 0), 40)));
        assertEquals(1, touchHits(linear(new Vec(10, 65.03, 0.5), new Vec(mps(40), 0, 0), 40)));
    }

    @Test void stepStartingInside_none_teleportedOntoPlate_none() {
        assertFalse(Crossing.touchEntered(PLATE, new Vec(20.5, 65, 0.5), new Vec(20.6, 65, 0.5)));
        List<Sample> t = new ArrayList<>(linear(new Vec(17, 65, 0.5), new Vec(mps(4.3), 0, 0), 10));
        t.add(new Sample(11, new Vec(20.5, 65, 0.5), true));
        t.addAll(linear(new Vec(20.5, 65, 0.5), new Vec(0, 0, 0), 10, 11).subList(1, 11));
        assertEquals(0, touchHits(t));
    }
}
