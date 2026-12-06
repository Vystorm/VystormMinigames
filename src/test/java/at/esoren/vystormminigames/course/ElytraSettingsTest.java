package at.esoren.vystormminigames.course;

import static org.junit.jupiter.api.Assertions.*;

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

/** Elytra settings, boosts and what of them the leaderboard fingerprint covers. */
class ElytraSettingsTest {
    @TempDir Path dir;
    private MockedStatic<Bukkit> bukkit;

    @BeforeEach void bukkitLogger() {
        bukkit = Mockito.mockStatic(Bukkit.class);
        bukkit.when(Bukkit::getLogger).thenReturn(Logger.getLogger("Bukkit"));
    }

    @AfterEach void closeBukkit() { bukkit.close(); }

    static Gate ring(int index, Gate.Kind kind, double z, double y, Boost boost) {
        return new Gate(index, kind, new GateShape.Ring(new Vec(0, y, z), new Vec(0, 0, 1), 4), new Vec(0, y - 0.9, z + 0.5), 0f, 0f, "", boost);
    }

    static Course wings() {
        Course c = new Course("wings", "Wings", Mode.ELYTRA, "world", new Vec(-50, 0, -20), new Vec(50, 200, 300), 10);
        c.rules(Rules.elytraCourse());
        c.gates(List.of(
                new Gate(0, Gate.Kind.START, new GateShape.Ring(new Vec(0, 120, 10), new Vec(0, 0, 1), 4), new Vec(0, 119.1, 0), 0f, 0f, ""),
                ring(1, Gate.Kind.CHECKPOINT, 60, 115, Boost.DEFAULT),
                ring(2, Gate.Kind.FINISH, 110, 110, Boost.NONE)));
        return c;
    }

    @Test void defaults_areTheStartingValuesOfTheFindings() {
        ElytraSettings d = ElytraSettings.defaults();
        assertEquals(3.0, d.boostCap());
        assertEquals(1.5, d.startSpeed());
        assertTrue(d.courseElytra());
        assertEquals(ElytraSettings.Fireworks.FORBIDDEN, d.fireworks());
        assertEquals(3, d.rockets());
        assertEquals(1, d.rocketPower());
        assertEquals(ElytraSettings.Contact.RESET, d.ground());
        assertEquals(ElytraSettings.Contact.RESET, d.water());
        assertEquals(ElytraSettings.Trap.TRAP, d.traps());
        assertEquals(0, d.wallPenaltyMillis());
        assertFalse(d.movementItems());
        assertFalse(d.foreignPushes());
        assertEquals(new Boost(Boost.Kind.FACING, 0.3), Boost.DEFAULT);
    }

    @Test void values_areClampedIntoTheirRanges() {
        ElytraSettings d = ElytraSettings.defaults();
        assertEquals(3.5, d.with("boostCap", 9.0).boostCap());
        assertEquals(0.5, d.with("boostCap", 0.1).boostCap());
        assertEquals(3.0, d.with("startSpeed", 7.0).startSpeed());
        assertEquals(0.0, d.with("startSpeed", -1.0).startSpeed());
        assertEquals(0, d.with("rockets", -1).rockets());
        assertEquals(64, d.with("rockets", 100).rockets());
        assertEquals(3, d.with("rocketPower", 9).rocketPower());
        assertEquals(1, d.with("rocketPower", 0).rocketPower());
        assertEquals(0.05, new Boost(Boost.Kind.FACING, 0.01).strength());
        assertEquals(1.5, new Boost(Boost.Kind.RESTORE, 2.0).strength());
        assertEquals(Boost.NONE, new Boost(Boost.Kind.NONE, 0.7), "a boost of kind none has no strength");
        assertThrows(IllegalArgumentException.class, () -> d.with("nope", 1));
        assertThrows(IllegalArgumentException.class, () -> d.with("rockets", "x"));
    }

    @Test void fingerprint_coversBoostCapStartSpeedRockets() {
        String base = wings().layoutFingerprint();
        List<java.util.function.Consumer<Course>> changes = new ArrayList<>(List.of(
                c -> c.gates(List.of(c.gates().get(0), c.gates().get(1).withBoost(new Boost(Boost.Kind.LOOK, 0.3)), c.gates().get(2))),
                c -> c.gates(List.of(c.gates().get(0), c.gates().get(1).withBoost(new Boost(Boost.Kind.FACING, 0.4)), c.gates().get(2))),
                c -> c.elytra(c.elytra().with("boostCap", 3.5)),
                c -> c.elytra(c.elytra().with("startSpeed", 1.0)),
                c -> c.elytra(c.elytra().with("fireworks", ElytraSettings.Fireworks.COURSE)),
                c -> c.elytra(c.elytra().with("rockets", 4)),
                c -> c.elytra(c.elytra().with("rocketPower", 2)),
                c -> c.gates(List.of(c.gates().get(0).withRespawn(new Vec(0, 125, 0), 0f, 10f), c.gates().get(1), c.gates().get(2)))));
        for (int i = 0; i < changes.size(); i++) {
            Course c = wings();
            int version = c.layoutVersion();
            changes.get(i).accept(c);
            assertNotEquals(base, c.layoutFingerprint(), "change " + i);
            assertEquals(version + 1, c.layoutVersion(), "change " + i + " starts a new leaderboard");
        }
        Course renamed = wings();
        renamed.name("Other name");
        assertEquals(base, renamed.layoutFingerprint());
    }

    @Test void geometryEditsVersionTheLayoutAndIdenticalValuesDoNot() {
        Course c = wings();
        int version = c.layoutVersion();
        c.floorY(c.floorY());
        c.region(c.regionMax(), c.regionMin());
        assertEquals(version, c.layoutVersion());
        c.floorY(20);
        c.region(c.regionMin(), c.regionMax().plus(new Vec(1, 0, 0)));
        c.world("other");
        assertEquals(version + 3, c.layoutVersion());
    }

    @Test void parkourFingerprint_isTheSameAsInStep1() {
        // value of CourseStoreTest.sample("sky").layoutFingerprint() computed with 0.1.0 (before boosts and elytra settings)
        assertEquals(STEP1_SKY_FINGERPRINT, CourseStoreTest.sample("sky").legacyFingerprint());
    }

    static final String STEP1_SKY_FINGERPRINT = "900d6c3c6364d84b";

    @Test void roundTrip_ofAnElytraCourseWithNonDefaultSettings_isEqual() throws Exception {
        Course c = wings();
        c.elytra(ElytraSettings.defaults().with("boostCap", 3.5).with("fireworks", ElytraSettings.Fireworks.COURSE).with("rockets", 5)
                .with("ground", ElytraSettings.Contact.ALLOWED).with("traps", ElytraSettings.Trap.RESET).with("wallPenaltyMillis", 2000)
                .with("startSpeed", 1.2));
        c.gates(List.of(c.gates().get(0), c.gates().get(1).withBoost(new Boost(Boost.Kind.RESTORE, 1.25)), c.gates().get(2)));
        CourseStore store = new CourseStore(dir, line -> {});
        store.save(c);
        Course loaded = new CourseStore(dir, line -> {}).loadAll().get("wings");
        assertEquals(c, loaded);
        assertEquals(c.layoutFingerprint(), loaded.layoutFingerprint());
        assertEquals(new Boost(Boost.Kind.RESTORE, 1.25), loaded.gates().get(1).boost());
        assertEquals(Boost.NONE, loaded.gates().get(2).boost());
    }

    @Test void aStep1File_withoutBoostsOrElytraSettings_loadsWithTheDefaults() throws Exception {
        java.nio.file.Files.createDirectories(dir.resolve("courses"));
        String text = CourseStore.text(CourseStoreTest.sample("sky"));
        assertFalse(text.contains("boost") || text.contains("elytra:\n"), "a parkour file stays as in step 1");
        java.nio.file.Files.writeString(dir.resolve("courses/sky.yml"), text);
        Course loaded = new CourseStore(dir, line -> {}).loadAll().get("sky");
        assertEquals(Boost.NONE, loaded.gates().get(1).boost());
        assertEquals(ElytraSettings.defaults(), loaded.elytra());
        assertEquals(CourseStoreTest.sample("sky").layoutVersion(), loaded.layoutVersion());
    }
}
