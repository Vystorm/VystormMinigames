package at.esoren.vystormminigames.course;

import java.util.OptionalDouble;

/**
 * Swept gate tests on one movement step (feet position before and after a move event), as worked out in the offline
 * prototype: a point-in-slab check misses fast passes, so the step is tested against the gate itself.
 *
 * <ul>
 *   <li>PLANE gates use the body point (feet + 0.9) and a half-open sign test: the step counts only forwards, from a
 *   signed distance below 0 to one of 0 or more, and only where the crossing point lies inside the shape plus a
 *   margin of 0.3. Standing on the plane or jittering on it never starts a crossing from the far side.</li>
 *   <li>TOUCH boxes are swept against the player's box (0.6 wide, 1.8 high) and count when the step starts outside
 *   and touches the box somewhere along it.</li>
 * </ul>
 * Teleports and steps longer than {@link #MAX_STEP} are the caller's business: they break the chain of steps.
 */
public final class Crossing {
    /** Steps longer than this (blocks per move) are treated as teleports by the caller. */
    public static final double MAX_STEP = 5.0;
    /** Body centre above the feet. */
    public static final double BODY = 0.9;
    /** Tolerance around a plane gate's shape. */
    public static final double MARGIN = 0.3;
    static final double HALF_WIDTH = 0.3, HEIGHT = 1.8;
    private static final double EPS = 1e-6;

    private Crossing() {}

    public static Vec body(Vec feet) { return feet.plus(new Vec(0, BODY, 0)); }

    /**
     * The fraction t in [0,1] of the step from {@code from} to {@code to} (feet positions) at which the body point
     * crosses the plane of a PLANE gate forwards inside the shape; empty for a backward step, a step that does not
     * reach the plane, a miss, or a touch box.
     */
    public static OptionalDouble plane(GateShape shape, Vec from, Vec to) {
        Vec centre, normal;
        if (shape instanceof GateShape.PlaneBox box) { centre = box.centre(); normal = box.normal(); }
        else if (shape instanceof GateShape.Ring ring) { centre = ring.centre(); normal = ring.normal(); }
        else return OptionalDouble.empty();
        Vec n = normal.normalize();
        if (n.length() == 0) return OptionalDouble.empty();
        Vec a = body(from), b = body(to);
        double s0 = a.minus(centre).dot(n), s1 = b.minus(centre).dot(n);
        if (!(s0 < 0 && s1 >= 0)) return OptionalDouble.empty();
        double t = s0 / (s0 - s1);
        Vec d = a.plus(b.minus(a).scale(t)).minus(centre);
        Vec[] axes = axes(n);
        double du = d.dot(axes[0]), dv = d.dot(axes[1]);
        boolean inside = shape instanceof GateShape.Ring ring
                ? Math.hypot(du, dv) <= ring.radius() + MARGIN
                : Math.abs(du) <= ((GateShape.PlaneBox) shape).halfWidth() + MARGIN && Math.abs(dv) <= ((GateShape.PlaneBox) shape).halfHeight() + MARGIN;
        return inside ? OptionalDouble.of(t) : OptionalDouble.empty();
    }

    /**
     * The distance from the gate's centre at which the body point crosses the plane of a PLANE gate forwards (inside
     * or outside the shape); empty for backward steps, steps that do not reach the plane, and touch boxes.
     */
    public static OptionalDouble planeMiss(GateShape shape, Vec from, Vec to) {
        Vec centre, normal;
        if (shape instanceof GateShape.PlaneBox box) { centre = box.centre(); normal = box.normal(); }
        else if (shape instanceof GateShape.Ring ring) { centre = ring.centre(); normal = ring.normal(); }
        else return OptionalDouble.empty();
        Vec n = normal.normalize();
        if (n.length() == 0) return OptionalDouble.empty();
        Vec a = body(from), b = body(to);
        double s0 = a.minus(centre).dot(n), s1 = b.minus(centre).dot(n);
        if (!(s0 < 0 && s1 >= 0)) return OptionalDouble.empty();
        double t = s0 / (s0 - s1);
        return OptionalDouble.of(a.plus(b.minus(a).scale(t)).minus(centre).length());
    }

    /**
     * Whether a player with feet at {@code feet} is at a gate: a PLANE gate's body point within {@code distance} before
     * or behind its plane and beside its shape by at most the margin plus {@code distance}; a TOUCH box grown by
     * {@code distance} on every side touched by the player's box.
     */
    public static boolean near(GateShape shape, Vec feet, double distance) {
        if (shape instanceof GateShape.TouchBox box) {
            Vec grow = new Vec(distance, distance, distance);
            return touching(new GateShape.TouchBox(box.min().minus(grow), box.max().plus(grow)), feet);
        }
        Vec centre = shape instanceof GateShape.PlaneBox b ? b.centre() : ((GateShape.Ring) shape).centre();
        Vec n = (shape instanceof GateShape.PlaneBox b ? b.normal() : ((GateShape.Ring) shape).normal()).normalize();
        if (n.length() == 0) return false;
        Vec d = body(feet).minus(centre);
        if (Math.abs(d.dot(n)) > distance) return false;
        Vec[] axes = axes(n);
        double du = d.dot(axes[0]), dv = d.dot(axes[1]), reach = MARGIN + distance;
        if (shape instanceof GateShape.Ring ring) return Math.hypot(du, dv) <= ring.radius() + reach;
        GateShape.PlaneBox box = (GateShape.PlaneBox) shape;
        return Math.abs(du) <= box.halfWidth() + reach && Math.abs(dv) <= box.halfHeight() + reach;
    }

    /** Two unit axes in the plane with normal n: u horizontal (unless the plane is flat), v = n x u. */
    static Vec[] axes(Vec n) {
        Vec up = Math.abs(n.y()) > 0.9 ? new Vec(1, 0, 0) : new Vec(0, 1, 0);
        Vec u = up.cross(n).normalize();
        return new Vec[]{u, n.cross(u)};
    }

    /** Whether the player's box was outside the touch box at {@code feetFrom} and touches it somewhere along the step. */
    public static boolean touchEntered(GateShape.TouchBox box, Vec feetFrom, Vec feetTo) { return touchEntry(box, feetFrom, feetTo).isPresent(); }

    /** The fraction of the step at which the player's box first touches the box; empty if it started inside or misses. */
    public static OptionalDouble touchEntry(GateShape.TouchBox box, Vec feetFrom, Vec feetTo) {
        // the player's box against the box = the feet point against the box grown by the player's size
        double[] lo = {box.min().x() - HALF_WIDTH, box.min().y() - HEIGHT, box.min().z() - HALF_WIDTH};
        double[] hi = {box.max().x() + HALF_WIDTH, box.max().y(), box.max().z() + HALF_WIDTH};
        double[] p0 = {feetFrom.x(), feetFrom.y(), feetFrom.z()};
        double[] p1 = {feetTo.x(), feetTo.y(), feetTo.z()};
        if (inside(lo, hi, p0)) return OptionalDouble.empty();
        double t0 = 0, t1 = 1;
        for (int i = 0; i < 3; i++) {
            double l = lo[i] - EPS, h = hi[i] + EPS, d = p1[i] - p0[i];
            if (Math.abs(d) < 1e-12) { if (p0[i] < l || p0[i] > h) return OptionalDouble.empty(); continue; }
            double ta = (l - p0[i]) / d, tb = (h - p0[i]) / d;
            if (ta > tb) { double s = ta; ta = tb; tb = s; }
            t0 = Math.max(t0, ta);
            t1 = Math.min(t1, tb);
            if (t0 > t1) return OptionalDouble.empty();
        }
        return OptionalDouble.of(t0);
    }

    /** Whether the player standing with feet at {@code feet} touches the box. */
    public static boolean touching(GateShape.TouchBox box, Vec feet) {
        double[] lo = {box.min().x() - HALF_WIDTH, box.min().y() - HEIGHT, box.min().z() - HALF_WIDTH};
        double[] hi = {box.max().x() + HALF_WIDTH, box.max().y(), box.max().z() + HALF_WIDTH};
        return inside(lo, hi, new double[]{feet.x(), feet.y(), feet.z()});
    }

    private static boolean inside(double[] lo, double[] hi, double[] p) {
        for (int i = 0; i < 3; i++) if (p[i] < lo[i] - EPS || p[i] > hi[i] + EPS) return false;
        return true;
    }
}
