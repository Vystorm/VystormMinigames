package at.esoren.vystormminigames.ui;

import at.esoren.vystormminigames.course.CourseRegistry;
import at.esoren.vystormminigames.board.Leaderboards;
import at.esoren.vystormminigames.course.Course;
import at.esoren.vystormminigames.course.CourseStore;
import at.esoren.vystormminigames.course.Gate;
import at.esoren.vystormminigames.run.RunManager;
import at.esoren.vystormminigames.session.PlayerPort;
import at.esoren.vystormminigames.session.PlayerState;
import at.esoren.vystormminigames.session.Sessions;
import at.esoren.vystormminigames.session.SnapshotStore;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import org.bukkit.command.CommandSender;
import org.bukkit.entity.Player;

/** A host with real courses, runs and leaderboards in a folder; messages are recorded as "key" strings. */
public final class FakeHost implements Host {
    public final CourseRegistry courses;
    public final RunManager runs;
    public final Leaderboards boards = new Leaderboards();
    public final SetupWand wand = new SetupWand();
    public final List<String> said = new ArrayList<>();
    final List<String> opened = new ArrayList<>();

    public FakeHost(Path dir) {
        Sessions sessions = new Sessions(new SnapshotStore(dir));
        runs = new RunManager(System::nanoTime, sessions, boards, id -> new NullPort());
        courses = new CourseRegistry(new CourseStore(dir, line -> {}), runs, boards);
        runs.courses(courses::all);
        runs.enabled(mode -> at.esoren.vystormminigames.Feature.of(mode).on());
        // as the plugin wires them: nobody is in a run and in an arena at the same time
        runs.refusals(id -> spleef.busy(id) ? RunManager.StartResult.IN_ARENA : null);
        spleef.refusals(id -> runs.run(id).isPresent() ? at.esoren.vystormminigames.spleef.SpleefRounds.JoinResult.IN_RUN : null);
        spleef.enabled(at.esoren.vystormminigames.Feature.SPLEEF::on);
        courses.onChange(spleef::sync);
    }

    @Override public CourseRegistry courses() { return courses; }
    @Override public RunManager runs() { return runs; }
    @Override public Leaderboards boards() { return boards; }
    @Override public SetupWand wand() { return wand; }
    @Override public void say(CommandSender to, String key, Object... args) { said.add(key); }
    @Override public String text(CommandSender to, String key, Object... args) { return key; }
    @Override public RunManager.StartResult startRun(Player player, Course course, RunManager.StartCause cause) {
        RunManager.StartResult r = runs.start(player.getUniqueId(), course, cause);
        said.add("start." + r.name().toLowerCase());
        return r;
    }
    /** Tasks for the next tick, run by {@link #tick()}. */
    final List<Runnable> nextTick = new ArrayList<>();
    @Override public void nextTick(Runnable task) { nextTick.add(task); }
    void tick() { List<Runnable> due = List.copyOf(nextTick); nextTick.clear(); due.forEach(Runnable::run); }
    @Override public void openPlayerMenu(Player player) { opened.add("courses"); }
    boolean chestFails;
    @Override public void openPlayerChest(Player player, List<PlayerMenu.Entry> entries) {
        if (chestFails) throw new IllegalStateException("no inventory in this test");
        opened.add("chest " + String.join(",", entries.stream().map(PlayerMenu.Entry::courseId).toList()));
    }
    Runnable accept;
    @Override public void confirm(Player player, String title, String detail, Runnable yes, Runnable cancel) { accept = yes; }
    @Override public void openGateForm(Player player, Course course) { opened.add("gate " + course.id()); }
    @Override public void openEntries(Player player, Course course, String field) { opened.add(field); }
    @Override public void createForm(Player player) { opened.add("create"); }
    @Override public void showRanking(Player p, List<String> lines) { opened.add(String.join(", ", lines)); }
    @Override public void hub(Player player) { opened.add("hub"); }
    @Override public void openCourseMenu(Player player, Course course) { opened.add("course " + course.id()); }
    @Override public void openCourseChest(Player player, Course course) { opened.add("course chest " + course.id()); }
    @Override public void openKitEditor(Player player, Course course) { opened.add("kit " + course.id()); }
    @Override public void teleportTo(Player player, Course course, Gate gate) {}
    @Override public boolean giveWand(Player player) { opened.add("wand"); return true; }
    @Override public CourseRegistry.ReloadResult reloadCourses() { return courses.reload(); }

    /** Spleef rounds whose players are only recorded (began, restored). */
    final List<String> spleefCalls = new ArrayList<>();
    final at.esoren.vystormminigames.spleef.SpleefStats stats = new at.esoren.vystormminigames.spleef.SpleefStats();
    final at.esoren.vystormminigames.spleef.SpleefRounds spleef = new at.esoren.vystormminigames.spleef.SpleefRounds(System::nanoTime, new at.esoren.vystormminigames.spleef.SpleefRounds.Port() {
        @Override public boolean begin(java.util.UUID p, Course arena, Course.Exit spawn) { spleefCalls.add("begin"); return true; }
        @Override public boolean eliminated(java.util.UUID p, Course arena) { spleefCalls.add("out"); return false; }
        @Override public void restore(java.util.UUID p, Course arena) { spleefCalls.add("restore"); }
        @Override public void block(Course arena, int x, int y, int z, String data) {}
        @Override public void marker(String arena, boolean round) {}
    });
    @Override public at.esoren.vystormminigames.spleef.SpleefRounds spleef() { return spleef; }
    @Override public at.esoren.vystormminigames.spleef.SpleefStats spleefStats() { return stats; }
    final List<String> floorsSaved = new ArrayList<>();
    @Override public void saveFloor(Player admin, Course arena) { floorsSaved.add(arena.id()); }
    boolean pushingApplies = true;
    @Override public boolean pushingApplies(Player viewer) { return pushingApplies; }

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
}
