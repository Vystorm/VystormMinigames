package at.esoren.vystormminigames;

import static org.junit.jupiter.api.Assertions.*;

import java.io.File;
import java.util.*;
import org.bukkit.configuration.file.YamlConfiguration;
import org.junit.jupiter.api.Test;

/**
 * {@code /vadmin features} lists every boolean {@code enabled} key and every top-level boolean of config.yml, plus the
 * declared ones. Each of them must have a readable name and a description in all seven languages, so the screen never
 * falls back to a name built from the config key, in English only.
 */
class FeatureLabelsTest {
    private static final List<String> LANGUAGES = List.of("en", "de", "fr", "es", "it", "pt_br", "ru", "zh_cn", "nl", "pl", "id", "ja", "ko", "tr", "vi", "el");
    /** Core's housekeeping names that are never listed as features (ConfigEditorService.NOT_FEATURES). */
    private static final Set<String> NOT_FEATURES = Set.of("metrics", "debug", "verbose", "sound", "console-log", "placeholderapi", "update-check");

    private static boolean listedByCore(String path) {
        if (path.equals("enabled") || path.endsWith(".enabled")) return true;
        return path.indexOf('.') < 0 && !NOT_FEATURES.contains(path);
    }

    @Test void givenEveryBooleanCoreListsAsAFeature_whenChecked_thenItIsADeclaredSwitch() {
        YamlConfiguration config = YamlConfiguration.loadConfiguration(new File("src/main/resources/config.yml"));
        Set<String> declared = new HashSet<>();
        for (Feature feature : Feature.values()) declared.add(feature.path());
        for (String path : config.getKeys(true))
            if (config.isBoolean(path) && listedByCore(path)) assertTrue(declared.contains(path), "feature without a name: " + path);
    }

    @Test void givenTheRealDeclaration_whenCoreRecordsIt_thenEverySwitchCoreListsGetsANamedLabelAndDescription() {
        RecordingConfigEditor core = new RecordingConfigEditor();
        FullMode.declareSwitches(core, org.mockito.Mockito.mock(org.bukkit.plugin.Plugin.class), RecordingConfigEditor.lang("vystormminigames"));
        core.assertEverySwitchNamed(new File("src/main/resources/config.yml"), new File("src/main/resources/lang"));
    }

    @Test void givenEveryLanguage_whenRead_thenEverySwitchHasANameThatIsNotAKeyPathAndADescription() {
        for (String code : LANGUAGES) {
            YamlConfiguration lang = YamlConfiguration.loadConfiguration(new File("src/main/resources/lang/" + code + ".yml"));
            for (Feature feature : Feature.values()) {
                String name = lang.getString(feature.label(), "");
                assertFalse(name.isBlank(), code + " " + feature.label());
                assertFalse(name.contains(".") || name.equals(feature.path()) || name.matches("[a-z0-9_-]+"), code + " name looks like a key: " + name);
                assertFalse(lang.getString(feature.description(), "").isBlank(), code + " " + feature.description());
            }
        }
    }

    @Test void givenEveryLanguage_whenComparedWithEnglish_thenTheKeySetsAreEqual() {
        YamlConfiguration en = YamlConfiguration.loadConfiguration(new File("src/main/resources/lang/en.yml"));
        Set<String> keys = leaves(en);
        for (String code : LANGUAGES) {
            Set<String> other = leaves(YamlConfiguration.loadConfiguration(new File("src/main/resources/lang/" + code + ".yml")));
            Set<String> missing = new TreeSet<>(keys); missing.removeAll(other);
            // The pagination link is a literal command. Other bundles inherit it from English.
            if (!code.equals("en") && !code.equals("de")) missing.remove("check.next-page");
            Set<String> extra = new TreeSet<>(other); extra.removeAll(keys);
            assertTrue(missing.isEmpty() && extra.isEmpty(), code + " missing " + missing + " extra " + extra);
        }
    }

    @Test void givenEveryLanguage_whenRenderingTheNextPage_thenTheCommandIsUnchanged() throws Exception {
        Map<String, String> bundles = new HashMap<>();
        for (String code : LANGUAGES) bundles.put(code, java.nio.file.Files.readString(
                java.nio.file.Path.of("src/main/resources/lang/" + code + ".yml")));
        var lang = Vystorm.vystorm_core.lang.Lang.create("VystormMinigames", bundles);
        for (String code : LANGUAGES)
            assertEquals("/games checkpage 1234", lang.plain(code, "check.next-page", "page", 1234), code);
    }

    private static Set<String> leaves(YamlConfiguration yaml) {
        Set<String> out = new TreeSet<>();
        for (String key : yaml.getKeys(true)) if (!yaml.isConfigurationSection(key)) out.add(key);
        return out;
    }
}
