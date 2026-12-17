package at.esoren.vystormminigames.course.internal;

import at.esoren.vystormminigames.course.Course;
import at.esoren.vystormminigames.course.Gate;
import at.esoren.vystormminigames.course.Vec;
import java.util.List;

/** Checks course geometry and formats block positions. Any thread.
 * Internal, not API.
 */
public final class CourseGeometry {
    private CourseGeometry() {}

    /** Signed distance of the body point (feet + 0.9) from a plane gate's plane (negative = before it). */
    public static double beforePlane(Gate gate, Vec feet) {
        Vec centre = gate.centre(), normal = gate.facing();
        return at.esoren.vystormminigames.course.Crossing.body(feet).minus(centre).dot(normal);
    }

    public static String pos(Vec v) { return (int) v.x() + " " + (int) v.y() + " " + (int) v.z(); }

    /** Whether a course has what it needs to be played: a region, a start and a finish (an arena: a region). */
    public static boolean playable(Course course) {
        Vec size = course.regionMax().minus(course.regionMin());
        boolean region = course.world() != null && size.x() > 0 && size.z() > 0;
        if (course.mode().arena()) return region;
        return region && course.start() != null && course.finish() != null;
    }

    public static String unsafePositions(Course course) {
        List<String> problems = new java.util.ArrayList<>();
        for (Gate gate : course.gates()) {
            if (!course.inRegion(gate.centre()) || !course.inRegion(gate.respawn()) || gate.respawn().y() < course.floorY())
                problems.add("#" + gate.index() + " (" + pos(gate.respawn()) + ")");
        }
        for (Course.Exit spawn : course.spawns())
            if (!course.inRegion(spawn.feet()) || spawn.feet().y() < course.floorY()) problems.add(pos(spawn.feet()));
        for (Course.Spot spot : course.iceSpawns()) if (!course.inRegion(spot.feet())) problems.add(pos(spot.feet()));
        for (Course.Spot spot : course.refills()) if (!course.inRegion(spot.feet())) problems.add(pos(spot.feet()));
        return String.join(", ", problems);
    }

    public static String dimensions(Vec a, Vec b) {
        return (int) (1 + Math.abs(a.x() - b.x())) + " × " + (int) (1 + Math.abs(a.y() - b.y())) + " × " + (int) (1 + Math.abs(a.z() - b.z()));
    }

}
