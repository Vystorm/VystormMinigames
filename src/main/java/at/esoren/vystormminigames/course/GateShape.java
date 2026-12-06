package at.esoren.vystormminigames.course;

/**
 * The two gate geometries of the design: PLANE gates (a wall box or a ring, crossed in one direction) and TOUCH boxes
 * (pressure-plate sized, counted on entering). Normals need not have length 1.
 */
public sealed interface GateShape {
    Vec centre();
    /** A rectangle in a plane: half width along the horizontal axis of the plane, half height along the other. */
    record PlaneBox(Vec centre, Vec normal, double halfWidth, double halfHeight) implements GateShape {}

    /** A circle in a plane. */
    record Ring(Vec centre, Vec normal, double radius) implements GateShape {}

    /** An axis-aligned box the player's body box has to enter; corners in any order. */
    record TouchBox(Vec min, Vec max) implements GateShape {
        public TouchBox {
            Vec lo = new Vec(Math.min(min.x(), max.x()), Math.min(min.y(), max.y()), Math.min(min.z(), max.z()));
            Vec hi = new Vec(Math.max(min.x(), max.x()), Math.max(min.y(), max.y()), Math.max(min.z(), max.z()));
            min = lo;
            max = hi;
        }

        public Vec centre() { return min.plus(max).scale(0.5); }
    }
}
