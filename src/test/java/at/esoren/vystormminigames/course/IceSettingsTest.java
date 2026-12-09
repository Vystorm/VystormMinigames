package at.esoren.vystormminigames.course;

import static org.junit.jupiter.api.Assertions.*;

import Vystorm.vystorm_core._uiMethods.settings.SetupDefinition;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Map;
import java.util.logging.Logger;
import org.bukkit.Bukkit;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.mockito.MockedStatic;
import org.mockito.Mockito;

class IceSettingsTest {
    @Test void defaults_areThoseOfTheDesign() {
        IceSettings s = IceSettings.defaults();
        assertEquals(3, s.hearts());
        assertEquals(1.0, s.hitHearts());
        assertEquals(16, s.projectiles());
        assertEquals(0, s.teams());
        assertEquals(6, s.halfHearts());
        assertEquals(2, s.hitHalfHearts());
    }

    @Test void values_areClampedAndHitsRoundToHalfHearts() {
        IceSettings s = IceSettings.defaults().with("hearts", 50).with("hitHearts", 0.7).with("maxPlayers", 1).with("teams", 20);
        assertEquals(10, s.hearts());
        assertEquals(0.5, s.hitHearts());
        assertEquals(s.minPlayers(), s.maxPlayers());
        assertEquals(IceSettings.MAX_TEAMS, s.teams());
    }

    @Test void oneTeam_isNoTeamPlay_aStepUpGivesTwo_aStepDownGivesNone() {
        assertEquals(2, IceSettings.defaults().with("teams", 1).teams());
        assertEquals(0, IceSettings.defaults().with("teams", 2).with("teams", 1).teams());
        assertFalse(IceSettings.defaults().teamPlay());
    }

    @Test void wrongTypes_andUnknownNames_throw() {
        assertThrows(IllegalArgumentException.class, () -> IceSettings.defaults().with("hearts", "three"));
        assertThrows(IllegalArgumentException.class, () -> IceSettings.defaults().with("nope", 1));
    }

    @Test void mode_defaultsToElimination_switchesByWordOrValue_andUnknownWordsThrow() {
        IceSettings s = IceSettings.defaults();
        assertEquals(IceSettings.Play.ELIMINATION, s.mode());
        assertFalse(s.highscore());
        assertEquals(1, s.hitPoints());
        assertEquals(0, s.autoRefillSeconds(), "automatic refill off by default");
        assertTrue(s.with("mode", "HighScore").highscore());
        assertTrue(s.with("mode", IceSettings.Play.HIGHSCORE).highscore());
        assertThrows(IllegalArgumentException.class, () -> s.with("mode", "tag"));
        assertThrows(IllegalArgumentException.class, () -> s.with("mode", 1));
        assertFalse(IceSettings.names().contains("mode"), "mode is no number row");
        assertEquals(100, s.with("hitPoints", 500).hitPoints());
        assertEquals(0, s.with("autoRefillSeconds", -4).autoRefillSeconds());
    }

    @Test void theMenuRows_followTheMode() {
        IceSettings elimination = IceSettings.defaults(), highscore = elimination.with("mode", "highscore");
        assertTrue(elimination.applies("hearts") && elimination.applies("hitHearts") && !elimination.applies("hitPoints"));
        assertTrue(!highscore.applies("hearts") && !highscore.applies("hitHearts") && highscore.applies("hitPoints"));
        assertTrue(highscore.applies("roundSeconds") && highscore.applies("autoRefillSeconds") && elimination.applies("autoRefillSeconds"));
    }

    @Test void everySettingHasARange() {
        for (String name : IceSettings.names()) assertEquals(3, IceSettings.range(name).length, name);
    }

    @TempDir Path dir;

    @Test void anIceArena_roundTripsWithItsSpotsAndSettings() throws Exception {
        try (MockedStatic<Bukkit> bukkit = Mockito.mockStatic(Bukkit.class)) {
            bukkit.when(Bukkit::getLogger).thenReturn(Logger.getLogger("Bukkit"));
            Course c = new Course("frost", "Frost", Mode.ICEBALL, "world", new Vec(0, 60, 0), new Vec(20, 70, 20), 59);
            c.ice(c.ice().with("teams", 3).with("hitHearts", 1.5).with("roundSeconds", 240).with("mode", "highscore").with("hitPoints", 3).with("autoRefillSeconds", 8));
            c.iceSpawns(List.of(new Course.Spot(new Vec(1.5, 61, 1.5), 90f, 5f, 1), new Course.Spot(new Vec(18.5, 61, 18.5), -90f, 0f, 2)));
            c.refills(List.of(new Course.Spot(new Vec(10, 61, 10), 0f, 0f, 0)));
            CourseStore store = new CourseStore(dir, line -> fail(line));
            store.save(c);
            Map<String, Course> loaded = new CourseStore(dir, line -> fail(line)).loadAll();
            assertEquals(c, loaded.get("frost"));
            assertEquals(c.ice(), loaded.get("frost").ice());
            assertEquals(c.iceSpawns(), loaded.get("frost").iceSpawns());
            assertTrue(Files.readString(dir.resolve("courses/frost.yml")).contains("refills"));
            assertTrue(Files.readString(dir.resolve("courses/frost.yml")).contains("mode: highscore"));
            assertTrue(loaded.get("frost").ice().highscore());
        }
    }

    @Test void anUnknownModeWord_keepsTheArenaAsElimination() throws Exception {
        try (MockedStatic<Bukkit> bukkit = Mockito.mockStatic(Bukkit.class)) {
            bukkit.when(Bukkit::getLogger).thenReturn(Logger.getLogger("Bukkit"));
            Course c = new Course("frost", "Frost", Mode.ICEBALL, "world", new Vec(0, 60, 0), new Vec(20, 70, 20), 59);
            c.ice(c.ice().with("hearts", 5));
            CourseStore store = new CourseStore(dir, line -> fail(line));
            store.save(c);
            Path file = dir.resolve("courses/frost.yml");
            Files.writeString(file, Files.readString(file).replace("mode: elimination", "mode: tag"));
            Course loaded = new CourseStore(dir, line -> {}).loadAll().get("frost");
            assertNotNull(loaded, "the arena is kept");
            assertFalse(loaded.ice().highscore());
            assertEquals(5, loaded.ice().hearts(), "the other settings are read");
        }
    }

    @Test void setupYml_declaresTheIceBallSwitch_offOnAFreshInstall() throws Exception {
        SetupDefinition setup = SetupDefinition.fromResources(Path.of("src/main/resources"));
        var gameplay = setup.gameplay();
        var target = new SetupDefinition.Target("config.yml", "iceball.enabled");
        assertTrue(gameplay.switches().contains(target));
        assertEquals(false, gameplay.inertValues().get(target));
        // the other modes only work on courses an admin builds (features-off audit class D): no switch for them
        assertFalse(gameplay.switches().contains(new SetupDefinition.Target("config.yml", "spleef.enabled")));
    }
}
