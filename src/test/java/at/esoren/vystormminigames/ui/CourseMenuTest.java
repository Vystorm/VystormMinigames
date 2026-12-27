package at.esoren.vystormminigames.ui;

import static org.junit.jupiter.api.Assertions.*;

import Vystorm.vystorm_core.panel.PanelTesting;
import at.esoren.vystormminigames.course.Course;
import at.esoren.vystormminigames.course.Gate;
import at.esoren.vystormminigames.course.GateShape;
import at.esoren.vystormminigames.course.Mode;
import at.esoren.vystormminigames.course.Rules;
import at.esoren.vystormminigames.course.Vec;
import com.google.gson.JsonObject;
import java.io.File;
import java.lang.reflect.RecordComponent;
import java.nio.file.Path;
import java.util.List;
import java.util.Locale;
import java.util.logging.Logger;
import org.bukkit.Bukkit;
import org.bukkit.configuration.file.YamlConfiguration;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.mockito.MockedStatic;
import org.mockito.Mockito;

/** The course menu rendered to the document Core sends (PanelTesting: texts come back as their keys). */
class CourseMenuTest {
    static final List<String> LANGUAGES = List.of("en", "de", "fr", "es", "it", "pt_br", "ru", "zh_cn", "nl", "pl", "id", "ja", "ko", "tr", "vi", "el");
    @TempDir Path dir;
    private MockedStatic<Bukkit> bukkit;
    FakeHost host;

    @BeforeEach void setUp() throws Exception {
        bukkit = Mockito.mockStatic(Bukkit.class);
        bukkit.when(Bukkit::getLogger).thenReturn(Logger.getLogger("Bukkit"));
        host = new FakeHost(dir);
        Course course = new Course("a", "Alpha", Mode.PARKOUR, "world", new Vec(0, 60, -5), new Vec(60, 80, 5), 61);
        course.gates(List.of(
                new Gate(0, Gate.Kind.START, new GateShape.PlaneBox(new Vec(10, 65.5, 0), new Vec(1, 0, 0), 1.5, 1.5), new Vec(9.5, 64, 0), 0, 0, ""),
                new Gate(1, Gate.Kind.CHECKPOINT, new GateShape.TouchBox(new Vec(20, 64, 0), new Vec(21, 64.0625, 1)), new Vec(20.5, 64, 0.5), 0, 0, ""),
                new Gate(2, Gate.Kind.FINISH, new GateShape.PlaneBox(new Vec(40, 65.5, 0), new Vec(1, 0, 0), 1.5, 1.5), new Vec(40.5, 64, 0), 0, 0, "")));
        host.courses.add(course);
    }

    @AfterEach void tearDown() { bukkit.close(); }

    static String kebab(String camel) { return camel.replaceAll("([a-z])([A-Z])", "$1-$2").toLowerCase(Locale.ROOT); }

    @Test void theRulesList_hasOneRowPerRulesField_withALabelAndADescriptionInEveryLanguage() {
        JsonObject doc = PanelTesting.render(new CourseMenu(host).spec("Course"), null, "a");
        RecordComponent[] components = Rules.class.getRecordComponents();
        for (RecordComponent component : components) {
            String id = "rule." + kebab(component.getName());
            JsonObject row = PanelTesting.find(doc, id);
            assertNotNull(row, "row for " + component.getName());
            assertEquals("rules." + kebab(component.getName()) + ".name", PanelTesting.plain(row.get("label")), id);
        }
        long rows = PanelTesting.ids(doc).stream().filter(i -> i.startsWith("rule.")).count();
        assertEquals(components.length, rows, "exactly one row per field");
        for (String code : LANGUAGES) {
            YamlConfiguration lang = YamlConfiguration.loadConfiguration(new File("src/main/resources/lang/" + code + ".yml"));
            for (RecordComponent component : components) {
                String key = CourseMenu.ruleKey(component.getName());
                assertFalse(lang.getString(key + ".name", "").isBlank(), code + " " + key + ".name");
                assertFalse(lang.getString(key + ".desc", "").isBlank(), code + " " + key + ".desc");
                if (component.getType().isEnum()) for (Object constant : component.getType().getEnumConstants()) {
                    String value = key + ".values." + ((Enum<?>) constant).name().toLowerCase(Locale.ROOT);
                    assertFalse(lang.getString(value, "").isBlank(), code + " " + value);
                }
            }
        }
    }

    @Test void elytraMenu_hasARowPerElytraSetting_andBoostRowsPerRing_withTextsInEveryLanguage() throws Exception {
        Course wings = new Course("w", "Wings", Mode.ELYTRA, "world", new Vec(0, 60, -5), new Vec(60, 200, 300), 61);
        wings.rules(Rules.elytraCourse());
        wings.gates(List.of(
                new Gate(0, Gate.Kind.START, new GateShape.Ring(new Vec(0, 100, 10), new Vec(0, 0, 1), 4), new Vec(0, 99, 9.5), 0, 0, ""),
                new Gate(1, Gate.Kind.CHECKPOINT, new GateShape.Ring(new Vec(0, 100, 50), new Vec(0, 0, 1), 4), new Vec(0, 99, 50.5), 0, 0, "", at.esoren.vystormminigames.course.Boost.DEFAULT),
                new Gate(2, Gate.Kind.FINISH, new GateShape.Ring(new Vec(0, 100, 90), new Vec(0, 0, 1), 4), new Vec(0, 99, 90.5), 0, 0, "")));
        host.courses.add(wings);
        JsonObject doc = PanelTesting.render(new CourseMenu(host).spec("Course"), null, "w");
        for (String name : at.esoren.vystormminigames.course.ElytraSettings.names()) {
            JsonObject row = PanelTesting.find(doc, "elytra." + kebab(name));
            assertNotNull(row, "row for " + name);
            assertEquals(CourseMenu.elytraKey(name) + ".name", PanelTesting.plain(row.get("label")));
        }
        assertNull(PanelTesting.find(doc, "rule.elytra"), "gliding is what the course is about");
        assertNull(PanelTesting.find(doc, "rule.fireworks"), "rockets follow the elytra fireworks row");
        assertNotNull(PanelTesting.find(doc, "rule.pearls"));
        for (int i = 0; i < 3; i++) {
            assertNotNull(PanelTesting.find(doc, "gate." + i + ".boost"), "boost row " + i);
            assertNotNull(PanelTesting.find(doc, "gate." + i + ".strength"), "strength row " + i);
        }
        assertNull(PanelTesting.find(PanelTesting.render(new CourseMenu(host).spec("Course"), null, "a"), "elytra.boost-cap"), "parkour menus have no elytra rows");
        assertNotNull(PanelTesting.find(doc, "action.check"), "the reachability check button");
        assertNull(PanelTesting.find(PanelTesting.render(new CourseMenu(host).spec("Course"), null, "a"), "action.check"), "not on parkour courses");
        for (String code : LANGUAGES) {
            YamlConfiguration lang = YamlConfiguration.loadConfiguration(new File("src/main/resources/lang/" + code + ".yml"));
            for (String name : at.esoren.vystormminigames.course.ElytraSettings.names()) {
                String key = CourseMenu.elytraKey(name);
                assertFalse(lang.getString(key + ".name", "").isBlank(), code + " " + key + ".name");
                assertFalse(lang.getString(key + ".desc", "").isBlank(), code + " " + key + ".desc");
                Class<?> type = at.esoren.vystormminigames.course.ElytraSettings.type(name);
                if (type.isEnum()) for (Object constant : type.getEnumConstants()) {
                    String value = key + ".values." + ((Enum<?>) constant).name().toLowerCase(Locale.ROOT);
                    assertFalse(lang.getString(value, "").isBlank(), code + " " + value);
                }
            }
            for (at.esoren.vystormminigames.course.Boost.Kind kind : at.esoren.vystormminigames.course.Boost.Kind.values())
                assertFalse(lang.getString("boost." + kind.name().toLowerCase(Locale.ROOT), "").isBlank(), code + " boost " + kind);
        }
    }

    /** Core's toggle values in the list rows (Core lang {@code features.state-off/on}): red OFF, green ON. */
    static final java.util.Map<String, List<String>> CORE_OFF_ON = java.util.Map.ofEntries(
            java.util.Map.entry("en", List.of("OFF", "ON")), java.util.Map.entry("de", List.of("AUS", "AN")), java.util.Map.entry("fr", List.of("NON", "OUI")),
            java.util.Map.entry("es", List.of("NO", "SÍ")), java.util.Map.entry("it", List.of("OFF", "ON")), java.util.Map.entry("pt_br", List.of("OFF", "ON")),
            java.util.Map.entry("ru", List.of("ВЫКЛ", "ВКЛ")), java.util.Map.entry("zh_cn", List.of("关", "开")),
            java.util.Map.entry("nl", List.of("UIT", "AAN")), java.util.Map.entry("pl", List.of("WYŁ.", "WŁ.")), java.util.Map.entry("id", List.of("MATI", "AKTIF")),
            java.util.Map.entry("ja", List.of("オフ", "オン")), java.util.Map.entry("ko", List.of("꺼짐", "켜짐")), java.util.Map.entry("tr", List.of("KAPALI", "AÇIK")),
            java.util.Map.entry("vi", List.of("TẮT", "BẬT")), java.util.Map.entry("el", List.of("ΑΝΕΝΕΡΓΟ", "ΕΝΕΡΓΟ")));

    @Test void choiceValues_offAndOnLookLikeCoresToggleValues_andEveryOtherValueKeepsTheChoiceColour() {
        List<String[]> enums = new java.util.ArrayList<>();   // {lang key prefix, enum constant}
        for (RecordComponent component : Rules.class.getRecordComponents())
            if (component.getType().isEnum()) for (Object c : component.getType().getEnumConstants()) enums.add(new String[]{CourseMenu.ruleKey(component.getName()), ((Enum<?>) c).name()});
        for (String name : at.esoren.vystormminigames.course.ElytraSettings.names()) {
            Class<?> type = at.esoren.vystormminigames.course.ElytraSettings.type(name);
            if (type.isEnum()) for (Object c : type.getEnumConstants()) enums.add(new String[]{CourseMenu.elytraKey(name), ((Enum<?>) c).name()});
        }
        assertTrue(enums.stream().anyMatch(e -> e[1].equals("OFF")), "control: the damage rule has an off value");
        for (String code : LANGUAGES) {
            YamlConfiguration lang = YamlConfiguration.loadConfiguration(new File("src/main/resources/lang/" + code + ".yml"));
            for (String[] e : enums) {
                String key = e[0] + ".values." + e[1].toLowerCase(Locale.ROOT), value = lang.getString(key, "");
                switch (e[1]) {
                    case "OFF" -> assertEquals("<red>" + CORE_OFF_ON.get(code).get(0), value, code + " " + key);
                    case "ON" -> assertEquals("<green>" + CORE_OFF_ON.get(code).get(1), value, code + " " + key);
                    default -> assertFalse(value.contains("<"), code + " " + key + " is drawn in Core's choice colour: " + value);
                }
            }
        }
    }

    @Test void pushingRow_saysWhenTheRuleIsNotActiveForTheViewer() {
        assertFalse(PanelTesting.render(new CourseMenu(host).spec("Course"), null, "a").toString().contains("rules.pushing.not-active"));
        host.pushingApplies = false;
        JsonObject doc = PanelTesting.render(new CourseMenu(host).spec("Course"), null, "a");
        assertTrue(PanelTesting.find(doc, "rule.pushing").toString().contains("rules.pushing.not-active"), "note on the pushing row");
        assertFalse(PanelTesting.find(doc, "rule.pvp").toString().contains("not-active"));
    }

    @Test void gatesAndActions_areListed() {
        JsonObject doc = PanelTesting.render(new CourseMenu(host).spec("Course"), null, "a");
        for (int i = 0; i < 3; i++) for (String action : List.of("tp", "move", "del")) assertNotNull(PanelTesting.find(doc, "gate." + i + "." + action), i + " " + action);
        assertNotNull(PanelTesting.find(doc, "action.test"));
        assertNotNull(PanelTesting.find(doc, "action.open"), "a draft can be opened");
        assertNotNull(PanelTesting.find(doc, "action.reset-board"));
    }

    @Test void openButton_refusesAnElytraCourseWithNothingToGlideWith_namingTheFix() throws Exception {
        Course wings = new Course("w", "Wings", Mode.ELYTRA, "world", new Vec(-30, 60, -30), new Vec(30, 140, 120), 61);
        wings.gates(List.of(
                new Gate(0, Gate.Kind.START, new GateShape.Ring(new Vec(0, 100.9, 10), new Vec(0, 0, 1), 4), new Vec(0, 100, 0), 0, 0, ""),
                new Gate(1, Gate.Kind.FINISH, new GateShape.Ring(new Vec(0, 100.9, 60), new Vec(0, 0, 1), 4), new Vec(0, 100, 60.5), 0, 0, "")));
        assertNull(CourseMenu.openRefusal(wings), "control: course elytra on");
        wings.elytra(wings.elytra().with("courseElytra", false));
        assertEquals("course.no-glider", CourseMenu.openRefusal(wings));
        java.util.Map<String, Object> elytra = new java.util.LinkedHashMap<>();
        elytra.put("type", "ELYTRA");
        wings.rules(wings.rules().with("kit", List.of(elytra)));
        assertNull(CourseMenu.openRefusal(wings), "an elytra in the kit is enough");
        assertEquals("course.cannot-open", CourseMenu.openRefusal(new Course("e", "E", Mode.ELYTRA, "world", Vec.ZERO, Vec.ZERO, 0)));
        assertNull(CourseMenu.openRefusal(host.courses.get("a").orElseThrow()), "jump and run courses need no glider");
    }

    @Test void anUnknownCourse_rendersAHintInsteadOfFailing() {
        JsonObject doc = PanelTesting.render(new CourseMenu(host).spec("Course"), null, "nope");
        assertNull(PanelTesting.find(doc, "rule.pearls"));
    }

    @Test void thePlayerMenu_listsOpenCoursesOnly() throws Exception {
        JsonObject closed = PanelTesting.render(new PlayerMenu(host).spec("Minigames"), null, null);
        assertNotNull(PanelTesting.find(closed, "courses"));
        host.courses.update("a", c -> c.state(Course.State.OPEN));
        JsonObject open = PanelTesting.render(new PlayerMenu(host).spec("Minigames"), null, null);
        assertTrue(open.toString().contains("Alpha"));
        assertFalse(closed.toString().contains("Alpha"));
    }
}
