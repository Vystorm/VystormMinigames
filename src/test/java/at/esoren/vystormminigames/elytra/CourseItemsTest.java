package at.esoren.vystormminigames.elytra;

import static org.junit.jupiter.api.Assertions.*;

import at.esoren.vystormminigames.course.Course;
import at.esoren.vystormminigames.course.ElytraSettings;
import at.esoren.vystormminigames.course.Mode;
import at.esoren.vystormminigames.course.Rules;
import at.esoren.vystormminigames.course.Vec;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;

/** What a run's kit is made of: the course kit, plus the course elytra and course rockets on elytra courses. */
class CourseItemsTest {
    static final Map<String, Object> FOOD = Map.of("type", "BREAD", "amount", 3);

    static Course course(Mode mode) {
        Course c = new Course("c", "C", mode, "world", Vec.ZERO, new Vec(10, 10, 10), 0);
        c.rules((mode == Mode.ELYTRA ? Rules.elytraCourse() : Rules.classic()).with("kit", List.of(FOOD)));
        return c;
    }

    @Test void elytraCourseWithDefaults_getsTheKitAndTheCourseElytraInTheChestSlot_noRockets() {
        List<Map<String, Object>> kit = CourseItems.kit(course(Mode.ELYTRA));
        assertEquals(2, kit.size());
        assertEquals(FOOD, kit.get(0));
        assertEquals("elytra", kit.get(1).get(CourseItems.COURSE_ITEM));
        assertEquals("chest", kit.get(1).get("slot"));
    }

    @Test void courseRockets_areGivenOnlyInCourseMode_withTheirCountAndPower() {
        Course c = course(Mode.ELYTRA);
        c.elytra(ElytraSettings.defaults().with("fireworks", ElytraSettings.Fireworks.COURSE).with("rockets", 3));
        List<Map<String, Object>> kit = CourseItems.kit(c);
        Map<String, Object> rockets = kit.get(kit.size() - 1);
        assertEquals("rockets", rockets.get(CourseItems.COURSE_ITEM));
        assertEquals(3, rockets.get("amount"));
        assertEquals(1, rockets.get("power"));
        c.elytra(c.elytra().with("rockets", 0));
        assertTrue(CourseItems.kit(c).stream().noneMatch(m -> "rockets".equals(m.get(CourseItems.COURSE_ITEM))), "no rockets at count 0");
        c.elytra(c.elytra().with("rockets", 5).with("fireworks", ElytraSettings.Fireworks.FORBIDDEN));
        assertTrue(CourseItems.kit(c).stream().noneMatch(m -> "rockets".equals(m.get(CourseItems.COURSE_ITEM))), "none when forbidden");
        c.elytra(c.elytra().with("fireworks", ElytraSettings.Fireworks.ALLOWED));
        assertTrue(CourseItems.kit(c).stream().noneMatch(m -> "rockets".equals(m.get(CourseItems.COURSE_ITEM))), "allowed means any rocket, none given");
    }

    @Test void withoutTheCourseElytraRule_noElytraIsGiven_andParkourKitsArePlain() {
        Course c = course(Mode.ELYTRA);
        c.elytra(ElytraSettings.defaults().with("courseElytra", false));
        assertEquals(List.of(FOOD), CourseItems.kit(c));
        assertEquals(List.of(FOOD), CourseItems.kit(course(Mode.PARKOUR)));
    }
}
