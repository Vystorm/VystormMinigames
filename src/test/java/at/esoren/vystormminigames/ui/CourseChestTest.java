package at.esoren.vystormminigames.ui;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

import Vystorm.vystorm_core.panel.PanelTesting;
import at.esoren.vystormminigames.course.Course;
import at.esoren.vystormminigames.course.Gate;
import at.esoren.vystormminigames.course.GateShape;
import at.esoren.vystormminigames.course.Mode;
import at.esoren.vystormminigames.course.Rules;
import at.esoren.vystormminigames.course.Vec;
import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import java.io.File;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import java.util.logging.Logger;
import org.bukkit.Bukkit;
import org.bukkit.configuration.file.YamlConfiguration;
import org.bukkit.entity.Player;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.mockito.MockedStatic;
import org.mockito.Mockito;

/**
 * The course menu for admins without screens. Core's automatic dialog lists every heading before every input, so the
 * plugin gives these admins a chest in the order of the screen instead.
 */
class CourseChestTest {
    @TempDir Path dir;
    private MockedStatic<Bukkit> bukkit;
    FakeHost host;
    CourseChest chest;
    Player player;

    @BeforeEach void setUp() throws Exception {
        bukkit = Mockito.mockStatic(Bukkit.class);
        bukkit.when(Bukkit::getLogger).thenReturn(Logger.getLogger("Bukkit"));
        host = new FakeHost(dir);
        chest = new CourseChest(host);
        player = mock(Player.class);
        when(player.getUniqueId()).thenReturn(UUID.randomUUID());
        when(player.hasPermission(anyString())).thenReturn(true);
        Course course = new Course("a", "Alpha", Mode.PARKOUR, "world", new Vec(0, 60, -5), new Vec(60, 80, 5), 61);
        course.gates(List.of(
                new Gate(0, Gate.Kind.START, new GateShape.PlaneBox(new Vec(10, 65.5, 0), new Vec(1, 0, 0), 1.5, 1.5), new Vec(9.5, 64, 0), 0, 0, ""),
                new Gate(1, Gate.Kind.CHECKPOINT, new GateShape.TouchBox(new Vec(20, 64, 0), new Vec(21, 64.0625, 1)), new Vec(20.5, 64, 0.5), 0, 0, ""),
                new Gate(2, Gate.Kind.FINISH, new GateShape.PlaneBox(new Vec(40, 65.5, 0), new Vec(1, 0, 0), 1.5, 1.5), new Vec(40.5, 64, 0), 0, 0, "")));
        host.courses.add(course);
    }

    @AfterEach void tearDown() { bukkit.close(); }

    private Course course() { return host.courses.get("a").orElseThrow(); }

    private CourseChest.Item item(String id) {
        return chest.items(player, course()).stream().filter(i -> i.id().equals(id)).findFirst().orElseThrow(() -> new AssertionError("no item " + id));
    }

    private CourseChest.Outcome click(String id, CourseChest.Click click) { return item(id).handler().click(player, click); }

    /** The rows of the screen document in their order, one id per row (gate buttons and boost fields fold into their row). */
    private static List<String> screenRows(JsonObject doc) {
        List<String> out = new ArrayList<>();
        for (String id : PanelTesting.ids(doc)) {
            String row;
            if (id.matches("(rule|elytra)\\.[a-z-]+") || id.startsWith("action.") || id.equals("gate.add")) row = id;
            else if (id.matches("gate\\.\\d+\\.(tp|move|del)")) row = id.substring(0, id.lastIndexOf('.'));
            else if (id.matches("gate\\.\\d+\\.(boost|strength)")) row = id.substring(0, id.lastIndexOf('.')) + ".boost";
            else continue;
            if (out.isEmpty() || !out.getLast().equals(row)) out.add(row);
        }
        return out;
    }

    // ------------------------------------------------------------------ why a chest

    @Test void theScreen_hasEveryRuleInsideTheRulesSection_soTheDialogOrderIsCoresAndNotThePlugins() {
        JsonObject doc = PanelTesting.render(new CourseMenu(host).spec("Course"), null, "a");
        List<JsonObject> sections = new ArrayList<>();
        collectSections(doc, sections);
        assertEquals(List.of("course.rules", "course.gates", "course.actions"), sections.stream().map(s -> PanelTesting.plain(s.get("title"))).toList());
        String rules = sections.get(0).toString(), gates = sections.get(1).toString(), actions = sections.get(2).toString();
        for (String name : Rules.names()) {
            String id = "\"rule." + CourseMenu.kebab(name) + "\"";
            assertTrue(rules.contains(id), name + " is a child of the Rules section");
            assertFalse(gates.contains(id) || actions.contains(id), name + " only there");
        }
        assertTrue(gates.contains("\"gate.0.tp\"") && actions.contains("\"action.test\""));
    }

    private static void collectSections(JsonElement e, List<JsonObject> out) {
        if (e instanceof JsonObject o) {
            if (o.has("title") && o.has("children") && o.has("type") && o.get("type").getAsString().equals("section")) out.add(o);
            for (var child : o.entrySet()) collectSections(child.getValue(), out);
        } else if (e instanceof JsonArray a) for (JsonElement child : a) collectSections(child, out);
    }

    @Test void withoutAScreen_theCourseMenuOpensTheChestOfTheCourseAskedFor() {
        CourseMenu menu = new CourseMenu(host);
        menu.opening(player, "a");
        menu.fallback(player);
        assertEquals(List.of("course chest a"), host.opened);
        menu.fallback(player);
        assertEquals(List.of("course chest a"), host.opened, "no course asked for: no chest");
        assertTrue(host.said.contains("course.unknown"));
    }

    // ------------------------------------------------------------------ order

    @Test void theChest_hasTheRowsOfTheScreenInTheSameOrder_eachSectionStartingWithItsTitle() {
        List<CourseChest.Item> items = chest.items(player, course());
        List<String> rows = items.stream().map(CourseChest.Item::id).filter(id -> !id.startsWith("section.")).toList();
        assertEquals(screenRows(PanelTesting.render(new CourseMenu(host).spec("Course"), null, "a")), rows);
        List<String> ids = items.stream().map(CourseChest.Item::id).toList();
        assertEquals(0, ids.indexOf("section.course.rules"));
        assertEquals(ids.indexOf("section.course.gates") + 1, ids.indexOf("gate.add"));
        assertEquals(ids.indexOf("gate.add") + 1, ids.indexOf("gate.0"));
        assertEquals(ids.indexOf("section.course.actions") + 1, ids.indexOf("action.test"));
        assertTrue(ids.indexOf("rule.finish-commands") < ids.indexOf("section.course.gates"), "every rule before the gates");
    }

    @Test void anElytraCourse_hasTheElytraSectionAndOneBoostItemPerRing_inScreenOrder() throws Exception {
        Course wings = new Course("w", "Wings", Mode.ELYTRA, "world", new Vec(0, 60, -5), new Vec(60, 200, 300), 61);
        wings.rules(Rules.elytraCourse());
        wings.gates(List.of(
                new Gate(0, Gate.Kind.START, new GateShape.Ring(new Vec(0, 100, 10), new Vec(0, 0, 1), 4), new Vec(0, 99, 9.5), 0, 0, ""),
                new Gate(1, Gate.Kind.FINISH, new GateShape.Ring(new Vec(0, 100, 90), new Vec(0, 0, 1), 4), new Vec(0, 99, 90.5), 0, 0, "")));
        host.courses.add(wings);
        List<String> rows = chest.items(player, wings).stream().map(CourseChest.Item::id).filter(id -> !id.startsWith("section.")).toList();
        assertEquals(screenRows(PanelTesting.render(new CourseMenu(host).spec("Course"), null, "w")), rows);
        assertTrue(rows.contains("gate.1.boost") && rows.contains("elytra.boost-cap") && rows.contains("action.check"));
        assertFalse(rows.contains("rule.elytra"), "hidden on elytra courses as on the screen");
    }

    @Test void pages_holdFortyFiveItems_andTheLastPageTheRest() {
        List<CourseChest.Item> items = new ArrayList<>();
        for (int i = 0; i < 50; i++) items.add(new CourseChest.Item("i" + i, CourseChest.Icon.NOTE, "", List.of(), null));
        assertEquals(2, CourseChest.pages(items));
        assertEquals(45, CourseChest.page(items, 0).size());
        assertEquals("i45", CourseChest.page(items, 1).getFirst().id());
        assertEquals("i45", CourseChest.page(items, 9).getFirst().id(), "clamped to the last page");
        assertEquals(1, CourseChest.pages(List.of()));
    }

    // ------------------------------------------------------------------ values and clicks

    @Test void aToggleRule_showsCoresOnOffColours_andAClickSwitchesIt() {
        assertFalse(course().rules().pearls());
        CourseChest.Item pearls = item("rule.pearls");
        assertEquals(CourseChest.Icon.OFF, pearls.icon());
        assertEquals("§c" + "course.chest.off", pearls.lore().getFirst());
        assertEquals("§7" + "rules.pearls.desc", pearls.lore().get(1), "description under the value");
        assertFalse(click("rule.pearls", CourseChest.Click.LEFT).close());
        assertTrue(course().rules().pearls());
        assertEquals("§a" + "course.chest.on", item("rule.pearls").lore().getFirst());
    }

    @Test void aChoiceRule_cyclesForwardOnLeftAndBackOnRight() {
        assertEquals(Rules.Damage.OFF, course().rules().damage());
        click("rule.damage", CourseChest.Click.LEFT);
        assertEquals(Rules.Damage.FALL_ONLY, course().rules().damage());
        click("rule.damage", CourseChest.Click.RIGHT);
        click("rule.damage", CourseChest.Click.RIGHT);
        assertEquals(Rules.Damage.ON, course().rules().damage(), "wraps around");
        assertEquals("§6" + "rules.effects.values.cleared", item("rule.effects").lore().getFirst(), "a choice in Core's choice colour");
    }

    @Test void aNumberRule_stepsByItsStep_tenStepsWithShift_neverBelowZero() {
        int step = CourseMenu.range("timeLimitSeconds")[1];
        click("rule.time-limit-seconds", CourseChest.Click.LEFT);
        assertEquals(step, course().rules().timeLimitSeconds());
        click("rule.time-limit-seconds", CourseChest.Click.SHIFT_LEFT);
        assertEquals(11 * step, course().rules().timeLimitSeconds());
        click("rule.time-limit-seconds", CourseChest.Click.SHIFT_RIGHT);
        click("rule.time-limit-seconds", CourseChest.Click.SHIFT_RIGHT);
        assertEquals(0, course().rules().timeLimitSeconds());
    }

    @Test void textRulesOpenTheEntryEditor() {
        CourseChest.Item commands = item("rule.allowed-commands");
        commands.handler().click(player, CourseChest.Click.LEFT).next().accept(player);
        assertTrue(host.opened.contains("allowedCommands"));
    }

    @Test void deletingAGate_needsASecondShiftRightClick() {
        click("gate.1", CourseChest.Click.SHIFT_RIGHT);
        assertEquals(3, course().gates().size(), "first click only asks");
        assertTrue(item("gate.1").lore().stream().anyMatch(l -> l.contains("course.chest.confirm-delete")));
        click("gate.1", CourseChest.Click.SHIFT_RIGHT);
        assertEquals(2, course().gates().size());
    }

    @Test void closingTheChest_forgetsAHalfDoneDelete() {
        click("gate.1", CourseChest.Click.SHIFT_RIGHT);
        chest.closed(player);
        click("gate.1", CourseChest.Click.SHIFT_RIGHT);
        assertEquals(3, course().gates().size());
    }

    @Test void resettingTheLeaderboard_needsTwoClicks() {
        host.boards.submit("a", course().layoutVersion(), UUID.randomUUID(), "Runner", 12_345, 1L);
        click("action.reset-board", CourseChest.Click.LEFT);
        assertFalse(host.said.contains("course.reset-done"));
        assertEquals(1, host.boards.size("a"), "first click only asks");
        click("action.reset-board", CourseChest.Click.LEFT);
        assertTrue(host.said.contains("course.reset-done"));
        assertEquals(0, host.boards.size("a"));
    }

    @Test void theTestRun_closesTheChestFirstAndThenStarts() {
        CourseChest.Outcome outcome = click("action.test", CourseChest.Click.LEFT);
        assertTrue(outcome.close());
        assertTrue(host.said.stream().noneMatch(s -> s.startsWith("start.")), "nothing before the chest is closed");
        outcome.next().accept(player);
        assertTrue(host.said.stream().anyMatch(s -> s.startsWith("start.")));
    }

    @Test void openingADraftWithoutAFinish_isRefusedWithTheReason() throws Exception {
        host.courses.update("a", c -> c.gates(List.of(c.gates().getFirst())));
        click("action.open", CourseChest.Click.LEFT);
        assertNotEquals(Course.State.OPEN, course().state());
        assertTrue(host.said.contains("course.cannot-open"));
    }

    @Test void sectionTitlesAndNotes_cannotBeClicked() {
        for (CourseChest.Item i : chest.items(player, course())) if (i.id().startsWith("section.")) assertNull(i.handler(), i.id());
    }

    // ------------------------------------------------------------------ languages

    @Test void chestTexts_existInEveryLanguage_andOnOffAreCoresWords() {
        List<String> keys = List.of("on", "off", "hint-toggle", "hint-choice", "hint-number", "hint-text", "hint-kit", "hint-effects", "hint-gate",
                "hint-boost", "hint-twice", "confirm", "confirm-delete", "previous", "next", "page");
        for (String code : CourseMenuTest.LANGUAGES) {
            YamlConfiguration lang = YamlConfiguration.loadConfiguration(new File("src/main/resources/lang/" + code + ".yml"));
            for (String key : keys) assertFalse(lang.getString("course.chest." + key, "").isBlank(), code + " course.chest." + key);
            assertEquals(CourseMenuTest.CORE_OFF_ON.get(code).get(0), lang.getString("course.chest.off"), code);
            assertEquals(CourseMenuTest.CORE_OFF_ON.get(code).get(1), lang.getString("course.chest.on"), code);
            assertTrue(lang.getString("course.chest.hint-number").contains("{step}"), code);
            assertTrue(lang.getString("course.chest.page").contains("{page}") && lang.getString("course.chest.page").contains("{pages}"), code);
        }
    }
}
