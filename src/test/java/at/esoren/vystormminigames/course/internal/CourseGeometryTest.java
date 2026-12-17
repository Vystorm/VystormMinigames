package at.esoren.vystormminigames.course.internal;

import static org.junit.jupiter.api.Assertions.*;

import at.esoren.vystormminigames.course.Course;
import at.esoren.vystormminigames.course.Mode;
import at.esoren.vystormminigames.course.Vec;
import java.util.List;
import org.junit.jupiter.api.Test;

/** Checks course validation without a server. Any thread. */
class CourseGeometryTest {
    private final Course arena = new Course("a", "Arena", Mode.SPLEEF, "world",
            new Vec(-5, 0, -5), new Vec(5, 10, 5), 2);

    @Test void givenArenaWithoutGates_whenRegionHasArea_thenPlayable() {
        assertTrue(CourseGeometry.playable(arena));
        arena.world(null);
        assertFalse(CourseGeometry.playable(arena));
    }

    @Test void givenUnsafeSpawns_whenListed_thenKeepOrderAndTruncateCoordinates() {
        arena.spawns(List.of(new Course.Exit(new Vec(-1.9, 1, 0), 0, 0),
                new Course.Exit(new Vec(0, 2, 0), 0, 0), new Course.Exit(new Vec(8, 3, 0), 0, 0)));
        assertEquals("-1 1 0, 8 3 0", CourseGeometry.unsafePositions(arena));
    }

    @Test void givenReversedCorners_whenFormattingDimensions_thenIncludeBothEndpoints() {
        assertEquals("4 × 1 × 3", CourseGeometry.dimensions(new Vec(3, 0, -2), Vec.ZERO));
    }
}
