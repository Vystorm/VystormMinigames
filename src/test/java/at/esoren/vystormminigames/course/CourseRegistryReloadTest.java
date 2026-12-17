package at.esoren.vystormminigames.course;

import static org.junit.jupiter.api.Assertions.*;

import at.esoren.vystormminigames.board.LeaderboardStore;
import at.esoren.vystormminigames.board.Leaderboards;
import at.esoren.vystormminigames.course.Course;
import at.esoren.vystormminigames.course.CourseStore;
import at.esoren.vystormminigames.course.Gate;
import at.esoren.vystormminigames.course.GateShape;
import at.esoren.vystormminigames.course.Mode;
import at.esoren.vystormminigames.course.Vec;
import at.esoren.vystormminigames.run.RunEvents;
import at.esoren.vystormminigames.run.RunManager;
import at.esoren.vystormminigames.session.PlayerPort;
import at.esoren.vystormminigames.session.PlayerState;
import at.esoren.vystormminigames.session.Sessions;
import at.esoren.vystormminigames.session.SnapshotStore;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Collection;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import java.util.logging.Logger;
import org.bukkit.Bukkit;
import org.bukkit.event.Event;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.mockito.MockedStatic;
import org.mockito.Mockito;

/** {@code /games reload}: course files and leaderboards are read again from disk while the server runs. */
/** Exercises CourseRegistry without a live server. Any thread. */
class CourseRegistryReloadTest {
    @TempDir Path dir;
    private MockedStatic<Bukkit> bukkit;
    final List<Event> events = new ArrayList<>();
    final List<String> log = new ArrayList<>();
    final List<Collection<Course>> synced = new ArrayList<>();
    final UUID p = UUID.randomUUID();
    Leaderboards boards;
    LeaderboardStore boardStore;
    RunManager runs;
    CourseRegistry registry;

    @BeforeEach void setUp() {
        bukkit = Mockito.mockStatic(Bukkit.class);
        bukkit.when(Bukkit::getLogger).thenReturn(Logger.getLogger("Bukkit"));
        boards = new Leaderboards();
        boardStore = new LeaderboardStore(dir, log::add, AtomicTestWriter::write);
        boardStore.loadInto(boards);
        runs = new RunManager(System::nanoTime, new Sessions(new SnapshotStore(dir, AtomicTestWriter::write)), boards, id -> new NullPort());
        runs.events(events::add);
        registry = new CourseRegistry(new CourseStore(dir, log::add, AtomicTestWriter::write), runs, boards);
        registry.onChange(synced::add);
        registry.load();
        runs.courses(registry::all);
    }

    @AfterEach void tearDown() { bukkit.close(); }

    static final class AtomicTestWriter {
        static void write(Path file, org.bukkit.configuration.file.YamlConfiguration yaml) throws java.io.IOException {
            Files.writeString(file, yaml.saveToString(), StandardCharsets.UTF_8);
        }
    }

    static final class NullPort implements PlayerPort {
        String marker;
        @Override public PlayerState capture() { return PlayerState.empty(); }
        @Override public void apply(PlayerState state) {}
        @Override public void clearForRun() {}
        @Override public void giveKit(List<Map<String, Object>> kit) {}
        @Override public void stripKitItems() {}
        @Override public Optional<String> marker() { return Optional.ofNullable(marker); }
        @Override public void setMarker(String id) { marker = id; }
        @Override public void clearMarker() { marker = null; }
        @Override public void savePlayerData() {}
    }

    static Course course(String id) {
        Course c = new Course(id, "Course " + id, Mode.PARKOUR, "world", new Vec(0, 60, -5), new Vec(60, 80, 5), 61);
        c.gates(List.of(
                new Gate(0, Gate.Kind.START, new GateShape.PlaneBox(new Vec(10, 65.5, 0), new Vec(1, 0, 0), 1.5, 1.5), new Vec(9.5, 64, 0), -90f, 0f, ""),
                new Gate(1, Gate.Kind.FINISH, new GateShape.PlaneBox(new Vec(40, 65.5, 0), new Vec(1, 0, 0), 1.5, 1.5), new Vec(40.5, 64, 0), -90f, 0f, "")));
        c.state(Course.State.OPEN);
        return c;
    }

    @Test void refusedWriteKeepsThePublishedCourse() throws Exception {
        boolean[] fail = {false};
        CourseRegistry isolated = new CourseRegistry(new CourseStore(dir, log::add, (path, yaml) -> {
            if (fail[0]) throw new java.io.IOException("disk full");
            AtomicTestWriter.write(path, yaml);
        }), runs, boards);
        Course original = course("test");
        isolated.add(original);
        int layout = original.layoutVersion();
        fail[0] = true;
        assertThrows(java.io.IOException.class, () -> isolated.update("test", c -> c.floorY(77)));
        assertEquals(61, original.floorY());
        assertEquals(layout, original.layoutVersion());
        assertEquals(layout, boards.layoutVersion("test"));
    }

    Path file(String id) { return dir.resolve("courses").resolve(id + ".yml"); }

    String read(String id) throws Exception { return Files.readString(file(id), StandardCharsets.UTF_8); }

    void edit(String id, String from, String to) throws Exception {
        String text = read(id);
        assertTrue(text.contains(from), "test file has " + from);
        Files.writeString(file(id), text.replace(from, to), StandardCharsets.UTF_8);
    }

    RunEvents.RunAbortedEvent aborted() {
        return events.stream().filter(e -> e instanceof RunEvents.RunAbortedEvent).map(e -> (RunEvents.RunAbortedEvent) e).findFirst().orElse(null);
    }

    @Test void reload_picksUpAHandWrittenCourse_andSyncsTheRegions() throws Exception {
        Files.createDirectories(file("hand").getParent());
        Files.writeString(file("hand"), CourseStore.text(course("hand")), StandardCharsets.UTF_8);
        int before = synced.size();
        CourseRegistry.ReloadResult result = registry.reload();
        assertTrue(registry.get("hand").isPresent());
        assertEquals(1, result.courses());
        assertEquals(0, result.abortedRuns());
        assertTrue(synced.size() > before, "regions synced again");
        assertTrue(synced.getLast().stream().anyMatch(c -> c.id().equals("hand")));
    }

    @Test void reload_courseWhoseLayoutChanged_abortsItsRunsWithRulesChanged_andStartsANewLeaderboard() throws Exception {
        registry.add(course("a"));
        registry.add(course("b"));
        UUID q = UUID.randomUUID();
        assertTrue(runs.start(p, registry.get("a").orElseThrow(), RunManager.StartCause.COMMAND).ok());
        assertTrue(runs.start(q, registry.get("b").orElseThrow(), RunManager.StartCause.COMMAND).ok());
        int version = registry.get("a").orElseThrow().layoutVersion();
        edit("a", "pearls: false", "pearls: true");

        CourseRegistry.ReloadResult result = registry.reload();

        assertTrue(runs.run(p).isEmpty(), "run on the changed course ended");
        assertEquals(RunManager.AbortReason.RULES_CHANGED, aborted().reason());
        assertTrue(runs.run(q).isPresent(), "run on the unchanged course goes on");
        assertEquals(1, result.abortedRuns());
        assertEquals(List.of("a"), result.changed());
        Course a = registry.get("a").orElseThrow();
        assertTrue(a.rules().pearls());
        assertEquals(version + 1, a.layoutVersion(), "a timing change is a new layout even when the file kept its number");
        assertTrue(read("a").contains("layout-version: " + (version + 1)), "the new number is saved");
        assertEquals(version + 1, boards.layoutVersion("a"));
    }

    @Test void reload_unchangedLayout_runGoesOnWithTheNewCourseObject() throws Exception {
        registry.add(course("a"));
        assertTrue(runs.start(p, registry.get("a").orElseThrow(), RunManager.StartCause.COMMAND).ok());
        edit("a", "name: Course a", "name: Renamed");
        registry.reload();
        assertTrue(runs.run(p).isPresent());
        assertEquals("Renamed", runs.run(p).orElseThrow().course().name());
        assertNull(aborted());
    }

    @Test void reload_brokenFile_isSetAside_runOnItEnds_othersStay() throws Exception {
        registry.add(course("a"));
        registry.add(course("b"));
        assertTrue(runs.start(p, registry.get("a").orElseThrow(), RunManager.StartCause.COMMAND).ok());
        String broken = "id: a\nname: A\n\tmode: PARKOUR\n";
        Files.writeString(file("a"), broken, StandardCharsets.UTF_8);

        CourseRegistry.ReloadResult result = registry.reload();

        assertEquals(broken, read("a"), "broken file untouched");
        assertTrue(Files.exists(file("a").resolveSibling("a.yml.broken-1")));
        assertTrue(log.stream().anyMatch(l -> l.contains("a.yml.broken-1") && l.contains("/games reload")), "console names the copy and the reload: " + log);
        assertTrue(registry.get("a").isEmpty());
        assertTrue(registry.get("b").isPresent());
        assertTrue(runs.run(p).isEmpty());
        assertEquals(RunManager.AbortReason.COURSE_REMOVED, aborted().reason());
        assertEquals(1, result.broken());
        assertTrue(registry.exists("a"), "the id stays taken while the file is broken");

        Files.writeString(file("a"), CourseStore.text(course("a")), StandardCharsets.UTF_8);
        registry.reload();
        assertTrue(registry.get("a").isPresent(), "fixed file loads at the next reload");
        registry.update("a", c -> c.name("Saved again")); // and may be saved again
    }

    @Test void reload_closedInTheFile_endsTheRuns() throws Exception {
        registry.add(course("a"));
        assertTrue(runs.start(p, registry.get("a").orElseThrow(), RunManager.StartCause.COMMAND).ok());
        edit("a", "state: OPEN", "state: CLOSED");
        registry.reload();
        assertTrue(runs.run(p).isEmpty());
        assertEquals(RunManager.AbortReason.COURSE_CLOSED, aborted().reason());
    }

    // ------------------------------------------------------------------ hand edits while the server was off

    /** A server restart: new leaderboards and registry read from the same folder. */
    void restart() {
        boardStore.flush(boards);
        boards = new Leaderboards();
        boardStore = new LeaderboardStore(dir, log::add, AtomicTestWriter::write);
        boardStore.loadInto(boards);
        runs = new RunManager(System::nanoTime, new Sessions(new SnapshotStore(dir, AtomicTestWriter::write)), boards, id -> new NullPort());
        registry = new CourseRegistry(new CourseStore(dir, log::add, AtomicTestWriter::write), runs, boards);
        registry.load();
    }

    @Test void theFingerprintIsSavedInTheCourseFile() throws Exception {
        registry.add(course("a"));
        assertTrue(read("a").contains(CourseStore.FINGERPRINT + ": " + registry.get("a").orElseThrow().layoutFingerprint()), read("a"));
    }

    @Test void layoutEditedWhileTheServerWasOff_startsANewLeaderboardAtTheNextStart_oldListKeptAsPrevious() throws Exception {
        registry.add(course("a"));
        int version = registry.get("a").orElseThrow().layoutVersion();
        boards.submit("a", version, p, "Pia", 5000, 1);
        boardStore.flush(boards);
        edit("a", "pearls: false", "pearls: true");   // server off, file edited

        restart();

        Course a = registry.get("a").orElseThrow();
        assertTrue(a.rules().pearls());
        assertEquals(version + 1, a.layoutVersion(), "a new layout, as /games reload does");
        assertTrue(read("a").contains("layout-version: " + (version + 1)), "the new number is saved");
        assertTrue(read("a").contains(CourseStore.FINGERPRINT + ": " + a.layoutFingerprint()), "and the new fingerprint");
        Leaderboards.Snapshot board = boards.snapshot("a").orElseThrow();
        assertEquals(version + 1, board.layoutVersion());
        assertTrue(board.current().isEmpty(), "new list");
        assertEquals(5000, board.previous().get(0).millis(), "old list kept as previous");
        assertTrue(log.stream().anyMatch(l -> l.contains("courses/a.yml") && l.contains("new leaderboard")), log.toString());

        int lines = log.size();
        restart();
        assertEquals(version + 1, registry.get("a").orElseThrow().layoutVersion(), "the next start counts the edit only once");
        assertEquals(lines, log.size());
    }

    @Test void controlEdit_thatDoesNotAffectTimes_keepsTheLeaderboard() throws Exception {
        registry.add(course("a"));
        int version = registry.get("a").orElseThrow().layoutVersion();
        boards.submit("a", version, p, "Pia", 5000, 1);
        edit("a", "name: Course a", "name: Renamed");
        restart();
        assertEquals("Renamed", registry.get("a").orElseThrow().name());
        assertEquals(version, registry.get("a").orElseThrow().layoutVersion());
        assertEquals(5000, boards.best("a", p).orElseThrow().millis());
    }

    @Test void aFileWithoutTheStoredValue_fromAnOlderVersion_isAcceptedAsItIs_andGetsTheValueAtTheNextSave() throws Exception {
        registry.add(course("a"));
        int version = registry.get("a").orElseThrow().layoutVersion();
        boards.submit("a", version, p, "Pia", 5000, 1);
        String text = read("a").replaceAll("(?m)^" + CourseStore.FINGERPRINT + ": .*\\R", "");
        assertFalse(text.contains(CourseStore.FINGERPRINT));
        Files.writeString(file("a"), text.replace("pearls: false", "pearls: true"), StandardCharsets.UTF_8);
        restart();
        assertEquals(version, registry.get("a").orElseThrow().layoutVersion(), "0.2.0 files carry no value: nothing to compare");
        assertEquals(text.replace("pearls: false", "pearls: true"), read("a"), "and the file is not written at the start");
        assertEquals(5000, boards.best("a", p).orElseThrow().millis());
        registry.update("a", c -> c.name("Saved"));
        assertTrue(read("a").contains(CourseStore.FINGERPRINT + ": " + registry.get("a").orElseThrow().layoutFingerprint()), "written at the next save");
    }

    @Test void kitAndFixedEffects_surviveTheRoundTrip_withoutANewLayout() throws Exception {
        Course a = course("a");
        Map<String, Object> item = new java.util.LinkedHashMap<>();
        item.put("v", 4671);
        item.put("type", "DIAMOND_SWORD");
        item.put("amount", 2);
        Map<String, Object> effect = new java.util.LinkedHashMap<>();
        effect.put("effect", "minecraft:speed");
        effect.put("duration", 200);
        effect.put("amplifier", 1);
        effect.put("ambient", false);
        a.rules(a.rules().with("kit", List.of(item)).with("fixedEffects", List.of(effect)).with("resetPenaltyMillis", 750));
        registry.add(a);
        int version = registry.get("a").orElseThrow().layoutVersion();
        restart();
        restart();
        assertEquals(version, registry.get("a").orElseThrow().layoutVersion());
        assertTrue(log.stream().noneMatch(l -> l.contains("new leaderboard")), log.toString());
    }

    @Test void reload_ofALayoutEditWhoseNumberWasRaisedByHand_savesTheFingerprint_soTheNextStartDoesNotCountItAgain() throws Exception {
        registry.add(course("a"));
        int version = registry.get("a").orElseThrow().layoutVersion();
        edit("a", "pearls: false", "pearls: true");
        edit("a", "layout-version: " + version, "layout-version: " + (version + 5));
        registry.reload();
        assertEquals(version + 5, registry.get("a").orElseThrow().layoutVersion());
        restart();
        assertEquals(version + 5, registry.get("a").orElseThrow().layoutVersion());
    }

    @Test void reloadLeaderboards_writesPendingTimesFirst_thenReadsTheFiles() throws Exception {
        registry.add(course("a"));
        UUID x = UUID.randomUUID();
        boards.submit("a", boards.layoutVersion("a"), x, "Xena", 5000, 1);
        // nothing flushed yet: reload must not lose this time
        boardStore.reload(boards);
        assertEquals(5000, boards.best("a", x).orElseThrow().millis());
        // a hand edit of the file is picked up
        Path lb = dir.resolve("leaderboards").resolve("a.yml");
        String text = Files.readString(lb, StandardCharsets.UTF_8);
        Files.writeString(lb, text.replace("millis: 5000", "millis: 4000"), StandardCharsets.UTF_8);
        boardStore.reload(boards);
        assertEquals(4000, boards.best("a", x).orElseThrow().millis());
    }
}
