package at.esoren.vystormminigames.elytra;

import static org.junit.jupiter.api.Assertions.*;

import at.esoren.vystormminigames.course.GateShape;
import at.esoren.vystormminigames.course.Vec;
import java.util.List;
import org.junit.jupiter.api.Test;

class RingLayoutTest {
    @Test void segmentCounts_followTheRadius_withinTheBudget() {
        assertEquals(13, RingLayout.segments(ring(2.5, new Vec(0, 0, 1)), RingLayout.PER_RING).size());
        assertEquals(21, RingLayout.segments(ring(4, new Vec(0, 0, 1)), RingLayout.PER_RING).size());
        assertEquals(24, RingLayout.segments(ring(20, new Vec(0, 0, 1)), RingLayout.PER_RING).size());
        assertEquals(8, RingLayout.segments(ring(0.5, new Vec(0, 0, 1)), RingLayout.PER_RING).size(), "at least 8");
        assertEquals(12, RingLayout.segments(ring(20, new Vec(0, 0, 1)), RingLayout.HIGHLIGHT).size());
    }

    @Test void everySegment_liesOnTheCircleInTheRingsPlane_alongTheCircle() {
        for (Vec normal : List.of(new Vec(0, 0, 1), new Vec(1, 0, 0), new Vec(0.6, -0.3, 0.74), new Vec(0, 1, 0))) {
            GateShape.Ring ring = ring(4, normal);
            Vec n = normal.normalize();
            for (RingLayout.Segment s : RingLayout.segments(ring, RingLayout.PER_RING)) {
                Vec radial = s.centre().minus(ring.centre());
                assertEquals(4, radial.length(), 1e-9);
                assertEquals(0, radial.dot(n), 1e-9, "in the plane");
                assertEquals(0, s.tangent().dot(radial), 1e-9, "tangent perpendicular to the radius");
                assertEquals(0, s.tangent().dot(n), 1e-9, "tangent in the plane");
                assertEquals(1, s.tangent().length(), 1e-9);
                assertTrue(s.length() > 2 * Math.PI * 4 / 21, "segments overlap a little");
            }
        }
    }

    static GateShape.Ring ring(double r, Vec normal) { return new GateShape.Ring(new Vec(10, 100, -5), normal, r); }
}
