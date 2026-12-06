package at.esoren.vystormminigames.elytra;

import at.esoren.vystormminigames.course.Vec;
import java.util.Optional;

/**
 * A "skilled pilot" without rockets, ported from {@code sims/mg-elytra/pilot.cjs}: for the next ring it tries two-phase
 * pitch programs (pitch a for k ticks, then pitch b) with the yaw always aimed at the ring centre, and keeps the one
 * that crosses the ring plane forwards inside the radius with the best score (speed − |vy| − 0.02 · miss; the first
 * of equal scores wins). About ten thousand short flights per ring: run it off the server thread.
 */
public final class Pilot {
    static final int MAX_TICKS = 600;
    static final double[] PITCHES;
    static final int[] K = {0, 3, 6, 10, 15, 20, 30, 45, 60, 90, 130, 200};

    static {
        PITCHES = new double[29];
        for (int i = 0; i < PITCHES.length; i++) PITCHES[i] = -60 + 5 * i;
    }

    private Pilot() {}

    /** The crossing of the best program: whether inside the radius, distance from the centre, state after the crossing step. */
    public record Result(boolean hit, double miss, FlightModel.State state, int ticks, double speed) {
        double score() { return speed - Math.abs(state.vy) - 0.02 * miss; }
    }

    /** The best program that passes the ring, if any. */
    public static Optional<Result> best(FlightModel.State start, Vec centre, Vec normal, double radius) {
        Result best = null;
        for (double a : PITCHES) for (int k : K) for (double b : PITCHES) {
            if (k == 0 && b != PITCHES[0]) continue;
            Result r = k == 0 ? flyTo(start, centre, normal, radius, 0, 0, a) : flyTo(start, centre, normal, radius, a, k, b);
            if (r != null && r.hit() && (best == null || r.score() > best.score())) best = r;
        }
        return Optional.ofNullable(best);
    }

    /** One program: pitch a for k ticks, then b; the first forward crossing of the plane, or null. */
    static Result flyTo(FlightModel.State s0, Vec centre, Vec normal, double radius, double a, int k, double b) {
        FlightModel.State s = s0.copy();
        Vec n = normal.normalize();
        for (int t = 0; t < MAX_TICKS; t++) {
            double dx = centre.x() - s.x, dz = centre.z() - s.z;
            double yaw = StrictMath.atan2(-dx, dz) * 180 / Math.PI;
            double pitch = t < k ? a : b;
            double bx = s.x, by = s.y, bz = s.z;
            FlightModel.step(s, yaw, pitch, false);
            double d0 = (bx - centre.x()) * n.x() + (by - centre.y()) * n.y() + (bz - centre.z()) * n.z();
            double d1 = (s.x - centre.x()) * n.x() + (s.y - centre.y()) * n.y() + (s.z - centre.z()) * n.z();
            if (d0 < 0 && d1 >= 0) {
                double f = d0 / (d0 - d1);
                double cx = bx + (s.x - bx) * f, cy = by + (s.y - by) * f, cz = bz + (s.z - bz) * f;
                double miss = Math.sqrt((cx - centre.x()) * (cx - centre.x()) + (cy - centre.y()) * (cy - centre.y()) + (cz - centre.z()) * (cz - centre.z()));
                return new Result(miss <= radius, miss, s, t, s.speed());
            }
            if (s.y < centre.y() - 300) return null;
        }
        return null;
    }
}
