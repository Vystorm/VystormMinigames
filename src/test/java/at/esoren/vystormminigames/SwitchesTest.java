package at.esoren.vystormminigames;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

import Vystorm.vystorm_core.lang.Lang;
import java.io.File;
import java.lang.reflect.Field;
import java.util.List;
import java.util.Set;
import org.bukkit.command.CommandSender;
import org.bukkit.configuration.file.YamlConfiguration;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;

/**
 * Every switch is declared with Core's {@code config().feature(path, label, desc)}; the packaged config has every key
 * with its default; an off switch makes the parts behind it answer {@code feature-off}; the three later game modes are
 * not available in this version whatever the config says.
 */
class SwitchesTest {
    private static final List<String> LANGUAGES = List.of("en", "de", "fr", "es", "it", "pt_br", "ru", "zh_cn", "nl", "pl", "id", "ja", "ko", "tr", "vi", "el");

    @AfterEach void reset() { Feature.Switches.apply(null); }

    @Test void givenTheDeclaration_whenRecorded_thenEverySwitchIsDeclaredWithALabelAndADescription() {
        RecordingConfigEditor core = new RecordingConfigEditor();
        FullMode.declareSwitches(core, mock(org.bukkit.plugin.Plugin.class), RecordingConfigEditor.lang("vystormminigames"));
        for (Feature feature : Feature.values()) {
            assertTrue(core.features.contains(feature.path()), feature.path());
            assertEquals("{lang:vystormminigames:" + feature.label() + "}", core.labels.get(feature.path()));
            assertEquals("{lang:vystormminigames:" + feature.description() + "}", core.descriptions.get(feature.path()));
        }
        assertEquals(Feature.values().length, core.features.size());
    }

    @Test void givenPackagedConfig_whenRead_thenEverySwitchHasItsDefaultAndAComment() {
        YamlConfiguration config = YamlConfiguration.loadConfiguration(new File("src/main/resources/config.yml"));
        for (Feature feature : Feature.values()) {
            assertTrue(config.isBoolean(feature.path()), feature.path());
            assertEquals(feature.defaultOn(), config.getBoolean(feature.path()), feature.path());
            String parent = feature.path().substring(0, feature.path().lastIndexOf('.'));
            assertFalse(config.getComments(feature.path()).isEmpty() && config.getComments(parent).isEmpty(), "comment for " + feature.path());
        }
        assertEquals(Set.of(Feature.MINECART), Feature.Switches.read(config).off());
        assertTrue(config.getBoolean(Feature.ELYTRA.path()), "elytra courses are on by default since 0.2.0");
        assertTrue(config.getBoolean(Feature.SPLEEF.path()), "spleef arenas are on by default since 0.3.0");
    }

    /** Since 0.2.0 elytra courses and since 0.3.0 spleef arenas are available; minecart courses are still not. */
    @Test void givenTheLaterModes_whenSwitchedOnInTheConfig_thenOnlyMinecartIsUnavailable() {
        YamlConfiguration config = new YamlConfiguration();
        for (Feature feature : Feature.values()) config.set(feature.path(), true);
        Feature.Switches.apply(Feature.Switches.read(config));
        assertTrue(Feature.PARKOUR.on());
        assertTrue(Feature.ELYTRA.on());
        assertTrue(Feature.SPLEEF.on());
        assertTrue(Feature.SPLEEF_SPECTATORS.on());
        assertTrue(Feature.JOIN_SIGNS.on());
        assertFalse(Feature.MINECART.on());
        for (String code : LANGUAGES) {
            YamlConfiguration lang = YamlConfiguration.loadConfiguration(new File("src/main/resources/lang/" + code + ".yml"));
            assertTrue(lang.getString(Feature.MINECART.description(), "").contains(lang.getString("not-available-yet", "@@")), code + " minecart");
            for (Feature now : List.of(Feature.ELYTRA, Feature.SPLEEF, Feature.SPLEEF_SPECTATORS, Feature.JOIN_SIGNS))
                assertFalse(lang.getString(now.description(), "@@").contains(lang.getString("not-available-yet", "@@")), code + " " + now);
        }
    }

    @Test void givenAMode_whenAskedForItsSwitch_thenEachModeHasItsOwn() {
        assertEquals(Feature.PARKOUR, Feature.of(at.esoren.vystormminigames.course.Mode.PARKOUR));
        assertEquals(Feature.ELYTRA, Feature.of(at.esoren.vystormminigames.course.Mode.ELYTRA));
        assertEquals(Feature.SPLEEF, Feature.of(at.esoren.vystormminigames.course.Mode.SPLEEF));
        assertEquals(Feature.MINECART, Feature.of(at.esoren.vystormminigames.course.Mode.MINECART));
        assertEquals(Feature.ICEBALL, Feature.of(at.esoren.vystormminigames.course.Mode.ICEBALL));
        Feature.Switches.apply(Feature.Switches.without(Feature.PARKOUR));
        assertTrue(Feature.anyMode(), "elytra still on");
        Feature.Switches.apply(Feature.Switches.without(Feature.PARKOUR, Feature.ELYTRA, Feature.SPLEEF, Feature.ICEBALL));
        assertFalse(Feature.anyMode());
    }

    @Test void givenASwitchOff_whenItsPartIsUsed_thenItAnswersFeatureOff() throws Exception {
        FullMode plugin = plugin();
        CommandSender sender = mock(CommandSender.class);
        Feature.Switches.apply(Feature.Switches.without(Feature.LEADERBOARDS));
        assertTrue(plugin.off(sender, Feature.LEADERBOARDS));
        assertFalse(plugin.off(sender, Feature.PARKOUR));
        verify(langOf(plugin), times(1)).send(sender, "feature-off");
        Feature.Switches.apply(Feature.Switches.without());
        assertFalse(plugin.off(sender, Feature.LEADERBOARDS), "on again");
        verifyNoMoreInteractions(langOf(plugin));
    }

    @Test void givenEveryLanguage_whenRead_thenTheSharedOffTextExists() {
        for (String code : LANGUAGES) {
            YamlConfiguration lang = YamlConfiguration.loadConfiguration(new File("src/main/resources/lang/" + code + ".yml"));
            assertFalse(lang.getString("feature-off", "").isBlank(), code);
        }
        assertEquals("<red>This feature is switched off on this server.",
                YamlConfiguration.loadConfiguration(new File("src/main/resources/lang/en.yml")).getString("feature-off"));
    }

    static FullMode plugin() throws Exception {
        FullMode plugin = mock(FullMode.class, CALLS_REAL_METHODS);
        Field field = FullMode.class.getDeclaredField("lang");
        field.setAccessible(true);
        field.set(plugin, mock(Lang.class));
        return plugin;
    }

    static Lang langOf(FullMode plugin) throws Exception {
        Field field = FullMode.class.getDeclaredField("lang");
        field.setAccessible(true);
        return (Lang) field.get(plugin);
    }
}
