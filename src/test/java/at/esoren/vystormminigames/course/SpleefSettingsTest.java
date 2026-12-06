package at.esoren.vystormminigames.course;

import static org.junit.jupiter.api.Assertions.*;

import java.nio.file.Files;
import java.nio.file.Path;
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

class SpleefSettingsTest {
    @TempDir Path dir;
    private MockedStatic<Bukkit> bukkit;

    @BeforeEach void bukkitLogger() {
        bukkit = Mockito.mockStatic(Bukkit.class);
        bukkit.when(Bukkit::getLogger).thenReturn(Logger.getLogger("Bukkit"));
    }

    @AfterEach void closeBukkit() { bukkit.close(); }

    @Test void defaults_areTheStudyValues() {
        SpleefSettings s = SpleefSettings.defaults();
        assertEquals(2, s.minPlayers());
        assertEquals(16, s.maxPlayers());
        assertEquals(10, s.countdownSeconds());
        assertEquals(120, s.decaySeconds());
        assertEquals(2.0, s.ringSeconds());
        assertEquals(List.of("SNOW_BLOCK"), s.floorMaterials());
        assertEquals(0, s.snowballs());
        assertEquals(3, s.statsMinPlayers());
        assertEquals(2, s.offFloorSeconds());
    }

    @Test void values_areClamped() {
        SpleefSettings s = new SpleefSettings(1, 1, 0, -5, 0.1, List.of(), 99, 1, 0);
        assertEquals(2, s.minPlayers());
        assertEquals(2, s.maxPlayers(), "max is at least min");
        assertEquals(3, s.countdownSeconds());
        assertEquals(0, s.decaySeconds());
        assertEquals(0.5, s.ringSeconds());
        assertEquals(List.of("SNOW_BLOCK"), s.floorMaterials(), "an empty list falls back to snow");
        assertEquals(64, s.snowballs());
        assertEquals(2, s.statsMinPlayers());
        assertEquals(1, s.offFloorSeconds());
        assertEquals(10, new SpleefSettings(10, 4, 10, 120, 2, List.of(), 0, 3, 2).maxPlayers());
    }

    @Test void materials_upperCaseWithoutNamespaceAndWithoutGravityBlocks() {
        SpleefSettings s = SpleefSettings.defaults().with("floorMaterials", List.of("minecraft:snow_block", " white_wool ", "SAND", "red_concrete_powder", "gravel", "WHITE_WOOL"));
        assertEquals(List.of("SNOW_BLOCK", "WHITE_WOOL"), s.floorMaterials());
        assertTrue(SpleefSettings.isGravity("LIME_CONCRETE_POWDER"));
        assertFalse(SpleefSettings.isGravity("SNOW_BLOCK"));
    }

    @Test void with_rejectsUnknownNamesAndWrongTypes() {
        assertThrows(IllegalArgumentException.class, () -> SpleefSettings.defaults().with("nope", 1));
        assertThrows(IllegalArgumentException.class, () -> SpleefSettings.defaults().with("minPlayers", "two"));
        assertEquals(1.5, SpleefSettings.defaults().with("ringSeconds", 1.5).ringSeconds());
        assertEquals(3.0, SpleefSettings.defaults().with("ringSeconds", 3).ringSeconds(), "an int is taken as a decimal");
    }

    @Test void spleefSettings_doNotChangeTheLayout() {
        Course arena = new Course("arena", "Arena", Mode.SPLEEF, "world", Vec.ZERO, new Vec(10, 10, 10), 0);
        int before = arena.layoutVersion();
        arena.spleef(arena.spleef().with("minPlayers", 4));
        arena.spawns(List.of(new Course.Exit(new Vec(1, 2, 3), 0, 0)));
        assertEquals(before, arena.layoutVersion());
    }

    @Test void roundTrip_ofAnArenaWithSpawnsSignsAndNonDefaults_isEqual() throws Exception {
        Course arena = new Course("arena", "Snow Pit", Mode.SPLEEF, "world", new Vec(0, 60, 0), new Vec(20, 80, 20), 59);
        arena.rules(Rules.spleefArena());
        arena.spleef(new SpleefSettings(3, 8, 15, 60, 1.5, List.of("SNOW_BLOCK", "WHITE_WOOL"), 16, 4, 3));
        arena.spawns(List.of(new Course.Exit(new Vec(5.5, 65, 5.5), 45f, 10f), new Course.Exit(new Vec(15.5, 65, 5.5), -45f, 0f),
                new Course.Exit(new Vec(10.5, 65, 15.5), 180f, 0f)));
        arena.signs(List.of(new Vec(-3, 64, 2)));
        arena.state(Course.State.OPEN);
        CourseStore store = new CourseStore(dir, line -> fail(line));
        store.save(arena);
        Map<String, Course> loaded = new CourseStore(dir, line -> fail(line)).loadAll();
        assertEquals(arena, loaded.get("arena"));
        assertTrue(CourseStore.text(arena).contains("spleef:"));
        assertFalse(CourseStore.text(CourseStoreTest.sample("sky")).contains("spleef:"), "parkour files have no spleef section");
        assertFalse(CourseStore.text(CourseStoreTest.sample("sky")).contains("spawns:"));
    }

    @Test void anArenaFileWithoutTheSection_loadsDefaults() throws Exception {
        Files.createDirectories(dir.resolve("courses"));
        Files.writeString(dir.resolve("courses/old.yml"), "id: old\nmode: SPLEEF\nworld: world\nregion:\n  min: [0, 0, 0]\n  max: [5, 5, 5]\n");
        Course old = new CourseStore(dir, line -> fail(line)).loadAll().get("old");
        assertEquals(SpleefSettings.defaults(), old.spleef());
        assertEquals(List.of(), old.spawns());
        assertEquals(List.of(), old.signs());
    }
}
