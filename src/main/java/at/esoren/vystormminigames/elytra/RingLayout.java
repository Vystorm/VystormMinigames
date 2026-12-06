package at.esoren.vystormminigames.elytra;

import at.esoren.vystormminigames.course.GateShape;
import at.esoren.vystormminigames.course.Vec;
import java.util.ArrayList;
import java.util.List;

/**
 * How a ring is drawn for players: straight segments around the circle, about 1.2 blocks each, at least 8 and at
 * most the budget per ring (24), slightly overlapping so the outline looks closed. Pure.
 */
public final class RingLayout {
    /** Display entities per ring at most. */
    public static final int PER_RING = 24;
    /** Segments of the per-runner "next ring" highlight. */
    public static final int HIGHLIGHT = 12;
    static final double SEGMENT = 1.2, MIN_SEGMENTS = 8, OVERLAP = 1.05;

    private RingLayout() {}

    /** One straight piece of the outline: its middle, its direction along the ring, the ring's facing, its length. */
    public record Segment(Vec centre, Vec tangent, Vec normal, double length) {}

    public static List<Segment> segments(GateShape.Ring ring, int budget) {
        double r = ring.radius();
        int count = (int) Math.max(MIN_SEGMENTS, Math.min(budget, Math.round(2 * Math.PI * r / SEGMENT)));
        Vec n = ring.normal().normalize();
        Vec up = Math.abs(n.y()) > 0.9 ? new Vec(1, 0, 0) : new Vec(0, 1, 0);
        Vec u = up.cross(n).normalize(), v = n.cross(u);
        double length = 2 * Math.PI * r / count * OVERLAP;
        List<Segment> out = new ArrayList<>(count);
        for (int i = 0; i < count; i++) {
            double a = 2 * Math.PI * (i + 0.5) / count;
            Vec radial = u.scale(Math.cos(a)).plus(v.scale(Math.sin(a)));
            Vec tangent = u.scale(-Math.sin(a)).plus(v.scale(Math.cos(a)));
            out.add(new Segment(ring.centre().plus(radial.scale(r)), tangent, n, length));
        }
        return out;
    }
}
