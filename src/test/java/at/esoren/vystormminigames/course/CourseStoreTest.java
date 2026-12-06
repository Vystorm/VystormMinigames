package at.esoren.vystormminigames.course;

import static org.junit.jupiter.api.Assertions.*;

import java.io.File;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.logging.Logger;
import org.bukkit.Bukkit;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.mockito.MockedStatic;
import org.mockito.Mockito;

class CourseStoreTest {
    @TempDir Path dir;
    private final List<String> log = new ArrayList<>();
    /** Bukkit's loadConfiguration logs through Bukkit.getLogger(), which needs a server. */
    private MockedStatic<Bukkit> bukkit;

    @BeforeEach void bukkitLogger() {
        bukkit = Mockito.mockStatic(Bukkit.class);
        bukkit.when(Bukkit::getLogger).thenReturn(Logger.getLogger("Bukkit"));
    }

    @AfterEach void closeBukkit() { bukkit.close(); }

    static Course sample(String id) {
        List<Gate> gates = List.of(
                new Gate(0, Gate.Kind.START, new GateShape.PlaneBox(new Vec(10, 65.5, 0), new Vec(1, 0, 0), 1.5, 1.5), new Vec(9.5, 64, 0), -90f, 0f, ""),
                new Gate(1, Gate.Kind.CHECKPOINT, new GateShape.TouchBox(new Vec(20, 65, 0), new Vec(21, 65.0625, 1)), new Vec(20.5, 65, 0.5), -90f, 10f, "Halfway!"),
                new Gate(2, Gate.Kind.FINISH, new GateShape.Ring(new Vec(40, 70, 0), new Vec(1, 0, 0), 2.5), new Vec(39, 68, 0), -90f, 0f, "Done"));
        Rules rules = Rules.classic().with("pearls", true).with("damage", Rules.Damage.FALL_ONLY).with("resetPenaltyMillis", 2500)
                .with("timeLimitSeconds", 300).with("allowedCommands", List.of("msg", "r"))
                .with("finishMode", Rules.FinishCommands.EVERY).with("finishCooldownSeconds", 60)
                .with("finishCommands", List.of("give {player} diamond 1"))
                .with("kit", List.of(Map.of("type", "ENDER_PEARL", "amount", 2)))
                .with("fixedEffects", List.of(Map.of("effect", "speed", "amplifier", 1)));
        Course course = new Course(id, "Sky Run", Mode.PARKOUR, "world", new Vec(0, 60, -10), new Vec(50, 90, 10), 58.5);
        course.state(Course.State.OPEN);
        course.gates(gates);
        course.rules(rules);
        return course;
    }

    @Test void roundTrip_ofACourseWithThreeGatesAndNonDefaultRules_isEqual() throws Exception {
        CourseStore store = new CourseStore(dir, log::add);
        Course course = sample("sky");
        store.save(course);
        assertTrue(Files.isRegularFile(dir.resolve("courses/sky.yml")));
        Map<String, Course> loaded = new CourseStore(dir, log::add).loadAll();
        assertEquals(course, loaded.get("sky"));
        assertEquals(course.layoutFingerprint(), loaded.get("sky").layoutFingerprint());
        assertEquals(course.layoutVersion(), loaded.get("sky").layoutVersion());
        assertEquals(List.of(), log);
    }

    @Test void exitPoint_roundTrips_andIsNoTimingValue() throws Exception {
        Course course = sample("sky");
        String fingerprint = course.layoutFingerprint();
        int version = course.layoutVersion();
        assertEquals(new Course.Exit(new Vec(9.5, 64, 0), -90f, 0f), course.exitPoint(), "default: the START spawn");
        course.exit(new Course.Exit(new Vec(-3.5, 64, 2.5), 90f, 5f));
        assertEquals(fingerprint, course.layoutFingerprint(), "the exit point does not change times");
        assertEquals(version, course.layoutVersion());
        new CourseStore(dir, log::add).save(course);
        Course loaded = new CourseStore(dir, log::add).loadAll().get("sky");
        assertEquals(course, loaded);
        assertEquals(new Course.Exit(new Vec(-3.5, 64, 2.5), 90f, 5f), loaded.exitPoint());
        loaded.exit(null);
        new CourseStore(dir, log::add).save(loaded);
        assertTrue(new CourseStore(dir, log::add).loadAll().get("sky").exit().isEmpty(), "cleared: no exit key left");
        assertEquals(List.of(), log);
    }

    @Test void saveGoesThroughTheInjectedWriter() throws Exception {
        List<Path> written = new ArrayList<>();
        CourseStore store = new CourseStore(dir, log::add, (path, yaml) -> { written.add(path); yaml.save(path.toFile()); });
        store.save(sample("a"));
        assertEquals(List.of(dir.resolve("courses/a.yml")), written);
    }

    @Test void brokenCourseFile_isSetAside_othersLoad() throws Exception {
        CourseStore store = new CourseStore(dir, log::add);
        store.save(sample("b"));
        String broken = "id: a\nname: [Sky\ngates:\n  - kind START\n";
        Path a = dir.resolve("courses/a.yml");
        Files.writeString(a, broken);

        Map<String, Course> loaded = new CourseStore(dir, log::add).loadAll();

        assertArrayEquals(broken.getBytes(), Files.readAllBytes(a), "the file is left as it is");
        File[] copies = dir.resolve("courses").toFile().listFiles((d, name) -> name.matches("a\\.yml\\.broken-\\d+"));
        assertEquals(1, copies.length);
        assertArrayEquals(broken.getBytes(), Files.readAllBytes(copies[0].toPath()));
        assertTrue(log.stream().anyMatch(line -> line.contains(copies[0].getName())), "log names the copy: " + log);
        assertTrue(loaded.containsKey("b"));
        assertFalse(loaded.containsKey("a"));

        // a second start does not pile up copies of the same content, and a save of that id does not overwrite it
        CourseStore again = new CourseStore(dir, log::add);
        again.loadAll();
        assertEquals(1, dir.resolve("courses").toFile().listFiles((d, name) -> name.startsWith("a.yml.broken-")).length);
        assertTrue(again.broken("a"));
        assertThrows(java.io.IOException.class, () -> again.save(sample("a")));
        assertArrayEquals(broken.getBytes(), Files.readAllBytes(a));
    }

    @Test void delete_movesTheFileToDeleted() throws Exception {
        CourseStore store = new CourseStore(dir, log::add);
        store.save(sample("old"));
        store.delete("old");
        assertFalse(Files.exists(dir.resolve("courses/old.yml")));
        assertTrue(Files.isRegularFile(dir.resolve("courses/deleted/old.yml")));
        assertFalse(new CourseStore(dir, log::add).loadAll().containsKey("old"));
        store.save(sample("old"));
        store.delete("old");
        assertEquals(2, dir.resolve("courses/deleted").toFile().list().length, "a second delete keeps the first copy");
    }

    @Test void ids_areRestricted() {
        for (String ok : List.of("a", "sky_run-2", "x".repeat(32))) assertTrue(Course.validId(ok), ok);
        for (String bad : List.of("", "Sky", "a b", "x".repeat(33), "../evil", "a.yml", "ü")) assertFalse(Course.validId(bad), bad);
        assertThrows(IllegalArgumentException.class, () -> new Course("Bad Id", "x", Mode.PARKOUR, "world", Vec.ZERO, Vec.ZERO, 0));
    }

    @Test void layoutVersion_bumpsOnlyWhenTheLayoutFingerprintChanges() {
        Course course = sample("v");
        int v = course.layoutVersion();
        course.rules(course.rules().with("hidePlayers", true));
        course.name("Other name");
        assertEquals(v, course.layoutVersion());
        course.rules(course.rules().with("riptide", true));
        assertEquals(v + 1, course.layoutVersion());
        List<Gate> gates = new ArrayList<>(course.gates());
        gates.set(1, gates.get(1).withText("Another text"));
        course.gates(gates);
        assertEquals(v + 1, course.layoutVersion(), "texts do not affect times");
        gates.set(1, new Gate(1, Gate.Kind.CHECKPOINT, new GateShape.TouchBox(new Vec(22, 65, 0), new Vec(23, 65.0625, 1)), new Vec(22.5, 65, 0.5), -90f, 10f, ""));
        course.gates(gates);
        assertEquals(v + 2, course.layoutVersion(), "a moved gate");
    }
}
