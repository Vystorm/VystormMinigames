package at.esoren.vystormminigames.ui;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;
import Vystorm.vystorm_core._coreMethods.eventRegulator.EventStageTesting;
import Vystorm.vystorm_core.commands.CommandRegistration;
import Vystorm.vystorm_core.commands.CommandTesting;
import Vystorm.vystorm_core.lang.Lang;
import Vystorm.vystorm_core.panel.PanelTesting;
import at.esoren.vystormminigames.Feature;
import at.esoren.vystormminigames.command.ArenaCommands;
import at.esoren.vystormminigames.command.GamesCommand;
import at.esoren.vystormminigames.command.GamesCommandTest;
import at.esoren.vystormminigames.course.Course;
import at.esoren.vystormminigames.course.Gate;
import at.esoren.vystormminigames.course.GateShape;
import at.esoren.vystormminigames.course.Mode;
import at.esoren.vystormminigames.course.Rules;
import at.esoren.vystormminigames.course.SpleefSettings;
import at.esoren.vystormminigames.course.Vec;
import at.esoren.vystormminigames.run.RunManager;
import at.esoren.vystormminigames.spleef.FloorTemplate;
import at.esoren.vystormminigames.spleef.SpleefRounds;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import java.io.File;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeSet;
import java.util.UUID;
import java.util.logging.Logger;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import org.bukkit.Bukkit;
import org.bukkit.configuration.file.YamlConfiguration;
import org.bukkit.entity.Player;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.mockito.MockedStatic;
import org.mockito.Mockito;

/** Spleef commands, the arena menu and the texts they use. */
/** Exercises games commands with a fake host. Any thread. */
class SpleefCommandsTest {
    static final List<String> LANGUAGES = CourseMenuTest.LANGUAGES;
    @TempDir Path dir;
    private MockedStatic<Bukkit> bukkit;
    FakeHost host;
    GamesCommand command;
    Course arena;
    static final FloorTemplate FLOOR;
    static {
        Map<String, String> blocks = new java.util.HashMap<>();
        for (int x = 0; x < 5; x++) for (int z = 0; z < 5; z++) blocks.put(x + "," + z, "minecraft:snow_block");
        try {
            FLOOR = FloorTemplate.capture(List.of(FloorTemplate.Box.of(0, 64, 0, 4, 64, 4)), Set.of("SNOW_BLOCK"), new FloorTemplate.BlockReader() {
                @Override public String material(int x, int y, int z) { return "SNOW_BLOCK"; }
                @Override public String data(int x, int y, int z) { return blocks.get(x + "," + z); }
            });
        } catch (FloorTemplate.FloorException impossible) { throw new IllegalStateException(impossible); }
    }

    @BeforeEach void setUp() throws Exception {
        bukkit = Mockito.mockStatic(Bukkit.class);
        bukkit.when(Bukkit::getLogger).thenReturn(Logger.getLogger("Bukkit"));
        host = new FakeHost(dir);
        command = new GamesCommand(host);
        arena = new Course("pit", "Snow Pit", Mode.SPLEEF, "world", new Vec(-2, 60, -2), new Vec(6, 70, 6), 63);
        arena.rules(Rules.spleefArena());
        arena.state(Course.State.OPEN);
        host.courses.add(arena);
        host.spleef.floor("pit", FLOOR);
    }

    @AfterEach void tearDown() {
        bukkit.close();
        Feature.Switches.apply(null);
    }

    static Player player(Vec feet) {
        Player player = GamesCommandTest.admin(feet, 0);
        when(player.isOnline()).thenReturn(true);
        return player;
    }

    @Test void queueButtonsVoteAndLeaveAndRoundEndNeedsConfirmation() {
        Player p = player(new Vec(0, 65, 0));
        PlayerMenu menu = new PlayerMenu(host);
        CourseChest chest = new CourseChest(host);
        java.util.function.Supplier<CourseChest.Item> stop = () -> chest.items(p, arena).stream()
                .filter(row -> row.id().equals("action.stop-round")).findFirst().orElseThrow();
        assertNull(stop.get().handler());
        command.arenas().join(p, "pit");
        var queue = menu.actions(p);
        assertEquals(List.of("leave-queue"), queue.stream().map(PlayerMenu.Action::key).toList());
        menu.action(p, queue.getLast());
        assertTrue(host.spleef.queue("pit").isEmpty());
        command.arenas().testRound(p, arena);
        assertEquals("leave-round", menu.actions(p).getFirst().key());
        stop.get().handler().click(p, CourseChest.Click.LEFT).next().accept(p);
        assertTrue(host.spleef.stoppable("pit"));
        host.accept.run();
        assertFalse(host.spleef.stoppable("pit"));
        assertNull(stop.get().handler());
    }

    @Test void join_leave_andTheQueue() {
        Player p = player(new Vec(0, 65, 0));
        command.arenas().join(p, "pit");
        assertEquals(List.of(p.getUniqueId()), host.spleef.queue("pit"));
        assertEquals(List.of(), host.said, "the queue line comes from the round engine");
        command.arenas().join(p, "pit");
        assertEquals(List.of("spleef.join.already-queued"), host.said);
        host.said.clear();
        command.leave(p);
        assertTrue(host.spleef.queue("pit").isEmpty());
        command.arenas().join(p, "nope");
        assertEquals(List.of("unknown-course"), host.said);
        host.said.clear();
        command.play(p, "pit");
        assertEquals(List.of(p.getUniqueId()), host.spleef.queue("pit"), "/games play on an arena joins it");
    }

    @Test void queuedPlayerCannotStartRun_andRunnerCannotJoin() throws Exception {
        Course run = new Course("run", "Run", Mode.PARKOUR, "world", new Vec(0, 60, -5), new Vec(60, 80, 5), 61);
        run.gates(List.of(
                new Gate(0, Gate.Kind.START, new GateShape.PlaneBox(new Vec(10, 65.5, 0), new Vec(1, 0, 0), 1.5, 1.5), new Vec(9.5, 64, 0), 0, 0, ""),
                new Gate(1, Gate.Kind.FINISH, new GateShape.PlaneBox(new Vec(40, 65.5, 0), new Vec(1, 0, 0), 1.5, 1.5), new Vec(40.5, 64, 0), 0, 0, "")));
        run.state(Course.State.OPEN);
        host.courses.add(run);
        Player queued = player(Vec.ZERO), runner = player(Vec.ZERO);
        command.arenas().join(queued, "pit");
        assertEquals(RunManager.StartResult.IN_ARENA, host.runs.start(queued.getUniqueId(), run, RunManager.StartCause.COMMAND));
        assertEquals(RunManager.StartResult.ARMED, host.runs.start(runner.getUniqueId(), run, RunManager.StartCause.COMMAND));
        host.said.clear();
        command.arenas().join(runner, "pit");
        assertEquals(List.of("spleef.join.in-run"), host.said);
        assertFalse(host.spleef.busy(runner.getUniqueId()));
    }

    @Test void join_refusesAParkourCourse_andAnArenaWithoutFloor_andOpenNeedsTheFloor() throws Exception {
        Player p = player(Vec.ZERO);
        Course run = new Course("run", "Run", Mode.PARKOUR, "world", Vec.ZERO, Vec.ZERO, 0);
        host.courses.add(run);
        command.arenas().join(p, "run");
        assertEquals(List.of("spleef.not-an-arena"), host.said);
        host.said.clear();
        host.spleef.floor("pit", null);
        command.arenas().join(p, "pit");
        assertEquals(List.of("spleef.join.no-floor"), host.said);
        host.said.clear();
        host.courses.update("pit", c -> c.state(Course.State.DRAFT));
        command.state(p, "pit", Course.State.OPEN);
        assertEquals(List.of("spleef.no-floor"), host.said);
        host.spleef.floor("pit", FLOOR);
        host.said.clear();
        command.state(p, "pit", Course.State.OPEN);
        assertEquals(List.of("state.open"), host.said, "control: with a floor it opens without start and finish gates");
    }

    @Test void vote_answersByResult() {
        Player p = player(Vec.ZERO), q = player(Vec.ZERO), r = player(Vec.ZERO);
        command.arenas().vote(p);
        assertEquals(List.of("spleef.vote.not-queued"), host.said);
        host.courses.get("pit").ifPresent(c -> c.spleef(c.spleef().with("minPlayers", 4)));
        command.arenas().join(p, "pit");
        command.arenas().join(q, "pit");
        command.arenas().join(r, "pit");
        host.said.clear();
        command.arenas().vote(p);
        assertEquals(List.of("spleef.vote.voted"), host.said);
        host.said.clear();
        command.arenas().vote(q);
        assertEquals(List.of("spleef.countdown-started"), host.said);
    }

    @Test void spawnAdd_removeAndClear_onTheEditedArena() throws Exception {
        Player admin = player(new Vec(1.5, 65, 1.5));
        host.wand.edit(admin.getUniqueId(), "pit");
        command.arenas().spawnAdd(admin);
        assertEquals(List.of("spleef.spawn.added"), host.said);
        assertEquals(new Vec(1.5, 65, 1.5), host.courses.get("pit").orElseThrow().spawns().get(0).feet());
        Player outside = player(new Vec(50, 65, 50));
        host.wand.edit(outside.getUniqueId(), "pit");
        host.said.clear();
        command.arenas().spawnAdd(outside);
        assertEquals(List.of("spleef.spawn.outside"), host.said);
        host.said.clear();
        command.arenas().spawnRemove(admin, 2);
        assertEquals(List.of("spleef.spawn.no-such"), host.said);
        host.said.clear();
        command.arenas().spawnRemove(admin, 1);
        assertEquals(List.of(), host.courses.get("pit").orElseThrow().spawns());
        command.arenas().spawnAdd(admin);
        command.arenas().spawnClear(admin);
        assertEquals(List.of(), host.courses.get("pit").orElseThrow().spawns());
        command.arenas().spleefFloor(admin);
        assertEquals(List.of("pit"), host.floorsSaved);
    }

    @Test void top_ofAnArena_listsWins() {
        Player p = player(Vec.ZERO);
        UUID a = UUID.randomUUID();
        host.stats.record("pit", List.of(a, UUID.randomUUID(), UUID.randomUUID()), SpleefRounds.Outcome.winner(a), id -> "Alex", 1);
        command.top(p, "pit");
        assertEquals(List.of("spleef.top.header", "spleef.top.line"), host.said);
    }

    @Test void testRound_onAnArena_startsAlone() {
        Player admin = player(Vec.ZERO);
        command.test(admin, "pit");
        assertTrue(host.spleef.playing(admin.getUniqueId()));
        assertTrue(host.spleef.test("pit"));
    }

    @Test void theSpleefCommands_areListedOnlyWithTheSwitch() throws Exception {
        Lang lang = Lang.create("VystormMinigames", Map.of("en", Files.readString(Path.of("src/main/resources/lang/en.yml"))));
        CommandRegistration registration = CommandTesting.detached(EventStageTesting.plugin("VystormMinigames"), lang, GamesCommand.spec(command));
        Player p = player(Vec.ZERO);
        assertTrue(GamesCommand.spec(command).children().get("join").visibleTo(null));
        Feature.Switches.apply(Feature.Switches.without(Feature.SPLEEF, Feature.ICEBALL));
        for (String[] args : List.of(new String[]{"join", "pit"}, new String[]{"start"}, new String[]{"spleef", "floor"}, new String[]{"spleef", "stop", "pit"})) {
            host.said.clear();
            registration.execute(p, "games", args);
            assertEquals(List.of("feature-off"), host.said, String.join(" ", args));
        }
        for (String sub : List.of("join", "start", "spleef")) assertFalse(GamesCommand.spec(command).children().get(sub).visibleTo(null), sub);
    }

    // ------------------------------------------------------------------ the arena menu

    @Test void arenaMenu_hasARowPerSpleefSetting_hidesTheParkourRows_andHasNoGates() {
        JsonObject doc = PanelTesting.render(new CourseMenu(host).spec("Course"), null, "pit");
        for (String name : SpleefSettings.names()) {
            JsonObject row = PanelTesting.find(doc, "spleef." + CourseMenuTest.kebab(name));
            assertNotNull(row, "row for " + name);
            assertEquals(CourseMenu.spleefKey(name) + ".name", PanelTesting.plain(row.get("label")));
        }
        for (String hidden : CourseMenu.SPLEEF_HIDDEN) assertNull(PanelTesting.find(doc, "rule." + CourseMenuTest.kebab(hidden)), hidden);
        assertNotNull(PanelTesting.find(doc, "rule.pvp"));
        assertNotNull(PanelTesting.find(doc, "rule.kit"));
        assertNotNull(PanelTesting.find(doc, "arena.floor"));
        assertNotNull(PanelTesting.find(doc, "spawn.add"));
        assertNotNull(PanelTesting.find(doc, "action.reset-stats"));
        assertNull(PanelTesting.find(doc, "action.reset-board"), "no times on an arena");
        assertTrue(PanelTesting.ids(doc).stream().noneMatch(id -> id.startsWith("gate.")), "no gates on an arena");
        for (String code : LANGUAGES) {
            YamlConfiguration lang = YamlConfiguration.loadConfiguration(new File("src/main/resources/lang/" + code + ".yml"));
            for (String name : SpleefSettings.names()) {
                assertFalse(lang.getString(CourseMenu.spleefKey(name) + ".name", "").isBlank(), code + " " + name);
                assertFalse(lang.getString(CourseMenu.spleefKey(name) + ".desc", "").isBlank(), code + " " + name);
            }
        }
    }

    @Test void arenaChest_hasTheSameRowsInScreenOrder() {
        List<CourseChest.Item> items = new CourseChest(host).items(null, host.courses.get("pit").orElseThrow());
        List<String> ids = items.stream().map(CourseChest.Item::id).toList();
        assertTrue(ids.indexOf("section.course.spleef") < ids.indexOf("spleef.min-players"));
        assertTrue(ids.indexOf("section.course.arena") < ids.indexOf("arena.floor"));
        assertTrue(ids.contains("spawn.add"));
        assertTrue(ids.contains("action.reset-stats"));
        assertFalse(ids.contains("rule.start-by-walking"));
        assertTrue(ids.stream().noneMatch(id -> id.startsWith("gate.")));
    }

    @Test void playerMenu_listsTheArena_andAClickJoins() {
        Player p = player(Vec.ZERO);
        PlayerMenu menu = new PlayerMenu(host);
        PlayerMenu.Entry entry = menu.entries(p).stream().filter(e -> e.courseId().equals("pit")).findFirst().orElseThrow();
        assertEquals(List.of("spleef.menu.wins", "spleef.menu.queue", "spleef.menu.join"), entry.lore());
        menu.play(p, "pit");
        assertTrue(host.spleef.busy(p.getUniqueId()));
    }

    // ------------------------------------------------------------------ texts

    /** Keys of the plugin's texts in the main sources: literal keys and the enum families behind a prefix. */
    @Test void everySpleefTextKey_existsInEveryLanguage() throws Exception {
        Set<String> keys = new TreeSet<>();
        Pattern literal = Pattern.compile("\"((?:spleef|spleef-rules|course\\.spleef|course\\.arena)[a-z0-9.-]*[a-z0-9])\"");
        Set<String> config = Set.of("spleef.enabled", "spleef.spectators", "spleef.join-signs", "spleef.restore-blocks-per-tick", "spleef");
        try (var files = Files.walk(Path.of("src/main/java"))) {
            for (Path file : files.filter(f -> f.toString().endsWith(".java")).toList()) {
                Matcher m = literal.matcher(Files.readString(file));
                while (m.find()) if (!config.contains(m.group(1))) keys.add(m.group(1));
            }
        }
        for (SpleefRounds.JoinResult r : SpleefRounds.JoinResult.values()) keys.add(ArenaCommands.joinKey(r));
        for (SpleefRounds.VoteResult r : SpleefRounds.VoteResult.values()) keys.add("spleef.vote." + r.name().toLowerCase().replace('_', '-'));
        for (SpleefRounds.Why w : SpleefRounds.Why.values()) keys.add("spleef.why." + w.name().toLowerCase().replace('_', '-'));
        for (SpleefRounds.State s : SpleefRounds.State.values()) keys.add("spleef.state." + s.name().toLowerCase());
        keys.add("start.in-arena");
        List<String> missing = new ArrayList<>();
        for (String code : LANGUAGES) {
            YamlConfiguration lang = YamlConfiguration.loadConfiguration(new File("src/main/resources/lang/" + code + ".yml"));
            for (String key : keys) if (!lang.isString(key)) missing.add(code + " " + key);
        }
        assertEquals(List.of(), missing);
        assertTrue(keys.size() > 80, "the scan found the keys: " + keys.size());
    }

    @Test void theMenusTexts_existInEnglish() {
        YamlConfiguration en = YamlConfiguration.loadConfiguration(new File("src/main/resources/lang/en.yml"));
        JsonObject doc = PanelTesting.render(new CourseMenu(host).spec("Course"), null, "pit");
        List<String> missing = new ArrayList<>();
        collect(doc, missing, en);
        assertEquals(List.of(), missing);
    }

    private static void collect(JsonElement e, List<String> missing, YamlConfiguration en) {
        if (e == null || e.isJsonNull()) return;
        if (e.isJsonObject()) { for (var entry : e.getAsJsonObject().entrySet()) if (!entry.getKey().equals("id")) collect(entry.getValue(), missing, en); return; }
        if (e.isJsonArray()) { for (JsonElement x : e.getAsJsonArray()) collect(x, missing, en); return; }
        String s = e.getAsString();
        if (s.matches("(spleef|spleef-rules|course)\\.[a-z0-9.-]+") && !en.isString(s)) missing.add(s);
    }
}
