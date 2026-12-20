package at.esoren.vystormminigames;

import Vystorm.vystorm_core.API;
import Vystorm.vystorm_core.CoreApi;
import Vystorm.vystorm_core._coreMethods.eventRegulator.EventStage;
import Vystorm.vystorm_core._coreMethods.eventRegulator.EventStages;
import Vystorm.vystorm_core._uiMethods.settings.ConfigEditorInterface;
import Vystorm.vystorm_core.lang.Lang;
import Vystorm.vystorm_core.region.Region;
import Vystorm.vystorm_core.region.RegionShape;
import Vystorm.vystorm_core.schedule.TaskGroup;
import at.esoren.vystormminigames.arena.ArenaFeedback;
import at.esoren.vystormminigames.arena.ArenaService;
import at.esoren.vystormminigames.board.FinishRewards;
import at.esoren.vystormminigames.board.LeaderboardProvider;
import at.esoren.vystormminigames.board.LeaderboardStore;
import at.esoren.vystormminigames.board.Leaderboards;
import at.esoren.vystormminigames.board.MinigamesPlaceholders;
import at.esoren.vystormminigames.command.GamesCommand;
import at.esoren.vystormminigames.course.Course;
import at.esoren.vystormminigames.course.CourseRegistry;
import at.esoren.vystormminigames.course.CourseStore;
import at.esoren.vystormminigames.course.Gate;
import at.esoren.vystormminigames.course.Vec;
import at.esoren.vystormminigames.course.internal.CourseGeometry;
import at.esoren.vystormminigames.elytra.CourseCheck;
import at.esoren.vystormminigames.elytra.CourseChecks;
import at.esoren.vystormminigames.platform.GameServer;
import at.esoren.vystormminigames.platform.Teleports;
import at.esoren.vystormminigames.platform.Threads;
import at.esoren.vystormminigames.rules.CourseProtection;
import at.esoren.vystormminigames.run.Run;
import at.esoren.vystormminigames.run.RunManager;
import at.esoren.vystormminigames.run.RunService;
import at.esoren.vystormminigames.session.Sessions;
import at.esoren.vystormminigames.session.SnapshotStore;
import at.esoren.vystormminigames.storage.YamlCheck;
import at.esoren.vystormminigames.ui.GameMenus;
import at.esoren.vystormminigames.ui.GatePreview;
import at.esoren.vystormminigames.ui.Host;
import at.esoren.vystormminigames.ui.PlayerMenu;
import at.esoren.vystormminigames.ui.SetupWand;
import java.io.File;
import java.io.IOException;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Collection;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import org.bukkit.Location;
import org.bukkit.World;
import org.bukkit.command.CommandSender;
import org.bukkit.entity.Player;
import org.bukkit.plugin.Plugin;
import org.bukkit.plugin.java.JavaPlugin;

/** Starts and stops minigames and connects the services used by commands and menus. Server thread only. */
final class FullMode implements Host {
    private final JavaPlugin plugin;

    FullMode(JavaPlugin plugin) {
        this.plugin = plugin;
    }

    /** Spigot resource id for Core's update check; 0 while the plugin has no Spigot page yet (no check registered). */
    static final int SPIGOT_RESOURCE_ID = 0;

    /** The Core hub; set first thing in onEnable. */
    private API core;
    private Lang lang;
    /** The YAML error of config.yml found by the last load ("line L, column C: ..."), null when it parsed. */
    private String configProblem;
    private boolean configLoaded;
    /** The switches online players last got their command list for (null before the first registration). */
    private Feature.Switches commandSwitches;

    private Leaderboards boards;
    private LeaderboardStore boardStore;
    private Sessions sessions;
    private RunManager runs;
    private CourseRegistry courses;
    private SetupWand wand;
    private CourseChecks checks;
    /** Config {@code elytra.check-after-edit}: the reachability check after every ring edit (off by default). */
    private volatile boolean checkAfterEdit;
    private TaskGroup tasks;
    /** Where world work runs: at once on Paper, Purpur and Spigot; on Folia on the thread of the player or place. */
    private Threads threads = Threads.INLINE;
    private Teleports teleports;
    /** Config {@code iceball.weapon}: auto (ice ball where the server has it) or snowball. */
    private volatile String iceWeapon = "auto";
    private GameServer server;
    private GameMenus menus;
    private RunService runners;
    private ArenaService arenas;
    private ArenaFeedback feedback;

    /** The Core hub (null before onEnable). */
    public API core() { return core; }

    public Lang lang() { return lang; }

    void enable() {
        core = CoreApi.api().orElseThrow();
        plugin.saveDefaultConfig();
        loadSettings();
        lang = core.lang().register(plugin);
        registerSettings();
        if (SPIGOT_RESOURCE_ID > 0) core.admin().updates().spigot(plugin, SPIGOT_RESOURCE_ID);
        commandSwitches = currentSwitches();

        Path data = plugin.getDataFolder().toPath();
        var files = core.data().files();
        var finishRewards = new FinishRewards(data, files::write);
        tasks = core.tasks().of(plugin, "minigames");
        threads = Threads.of(core.tasks(), tasks);
        teleports = new Teleports(core.tasks(), core.compat().platform(), threads);
        boards = new Leaderboards();
        boardStore = new LeaderboardStore(data, plugin.getLogger()::severe, files::write);
        boardStore.loadInto(boards);
        sessions = new Sessions(new SnapshotStore(data, files::write), plugin.getLogger()::severe);
        sessions.pending(id -> say(plugin.getServer().getPlayer(id), "recovery-pending"));
        runs = new RunManager(System::nanoTime, sessions, boards, id -> runners.port(plugin.getServer().getPlayer(id)));
        server = new GameServer(plugin, core, lang, this, tasks, threads, teleports);
        runners = new RunService(server, finishRewards);
        runners.configure();
        courses = new CourseRegistry(new CourseStore(data, plugin.getLogger()::severe, files::write), runs, boards);
        courses.onStaged((id, count) -> {
            for (var entry : wand.editors().entrySet()) if (id.equals(entry.getValue()))
                say(server.online(entry.getKey()), "course-staged", "course", id, "n", count);
        });
        courses.onChange(this::coursesChanged);
        feedback = new ArenaFeedback(server, player -> menus.chatActions(player));
        arenas = new ArenaService(server, feedback, sessions, runners);
        arenas.start(data, files, () -> iceWeapon);
        courses.load();
        arenas.loadFloors(false);
        runs.courses(courses::all);
        wand = new SetupWand();

        EventStages stages = core.priority().stages();
        runners.register(stages, sessions);
        arenas.register(stages);
        new CourseProtection(plugin, this::courseAt, (p, id) -> p.hasPermission(ADMIN) && wand.editing(p.getUniqueId(), id), this::say)
                .namedHint((p, id) -> p.sendMessage(legacy(p, "protect.denied") + " (" + feedback.arenaName(id) + ")"))
                .playBreaks(arenas::playBreak)
                .arenas(id -> courses.get(id).map(c -> c.mode().arena()).orElse(false))
                .register(stages);
        stages.handle(plugin, org.bukkit.event.block.BlockBreakEvent.class, EventStage.OBSERVE, event -> arenas.floors().floorEdited(event.getPlayer(), event.getBlock()));
        stages.handle(plugin, org.bukkit.event.block.BlockPlaceEvent.class, EventStage.OBSERVE, event -> arenas.floors().floorEdited(event.getPlayer(), event.getBlockPlaced()));
        wand.register(plugin, stages, ADMIN, (p, args) -> {
            say(p, "wand.corner", "n", args[0], "pos", args[1]);
            wand.corners(p.getUniqueId()).ifPresent(pair -> say(p, "region-preview", "a", CourseGeometry.pos(pair[0]), "b", CourseGeometry.pos(pair[1]),
                    "size", CourseGeometry.dimensions(pair[0], pair[1])));
        });
        runners.registerVisibility(stages);

        core.command().register(plugin, lang, GamesCommand.spec(new GamesCommand(this)));
        menus = new GameMenus(server);
        try { MinigamesPlaceholders.register(core.placeholders(), plugin, boards, spleefStats(), iceScores(), Feature.LEADERBOARDS::on); }
        catch (RuntimeException failure) { plugin.getLogger().warning("Placeholders not registered: " + failure); }
        new LeaderboardProvider(boards, spleefStats(), iceScores(), Feature.LEADERBOARDS::on).register(plugin.getServer().getServicesManager(), plugin);

        GatePreview preview = new GatePreview(this, core.particle().visuals());
        runners.startDisplays();
        checks = new CourseChecks(server);
        tasks.timer(5, 5, runs::tick);
        // the clocks count here; each arena with a round ticks on its own region's thread (at once on Paper)
        tasks.timer(1, 1, arenas::tick);
        tasks.timer(10, 10, feedback::iceMarkers);
        tasks.timer(5, 10, feedback::iceBars);
        tasks.timer(20, 20, arenas::updateSigns);
        tasks.asyncTimer(LeaderboardStore.DEBOUNCE_SECONDS * 20L, LeaderboardStore.DEBOUNCE_SECONDS * 20L, arenas::flushStats);
        tasks.timer(4, 4, runners::actionBars);
        tasks.timer(1, 20, feedback::spleefBars);
        tasks.timer(GatePreview.PERIOD_TICKS, GatePreview.PERIOD_TICKS, preview::tick);
        tasks.asyncTimer(LeaderboardStore.DEBOUNCE_SECONDS * 20L, LeaderboardStore.DEBOUNCE_SECONDS * 20L, () -> boardStore.flush(boards));
        // a reload: players online now joined before this plugin could settle their saved state
        for (Player player : plugin.getServer().getOnlinePlayers()) threads.player(player, () -> {
            try { sessions.onJoin(player.getUniqueId(), runners.port(player)); }
            catch (RuntimeException failure) { plugin.getLogger().severe("Could not settle the saved state of " + player.getName() + ": " + failure); }
            runs.joined(player.getUniqueId());
        });
        plugin.getLogger().info(courses.all().size() + " courses loaded.");
    }

    void disable() {
        if (arenas != null) arenas.stop();
        if (runs != null) runs.abortAll(RunManager.AbortReason.DISABLE);
        if (arenas != null) arenas.save();
        if (runners != null) {
            runners.removeDisplays();
            runners.showAll();
            runners.cleanupTeam();
        }
        if (boardStore != null && boards != null) boardStore.flush(boards);
        if (tasks != null) tasks.close();
        Feature.Switches.apply(null);
    }

    // ------------------------------------------------------------------ settings

    /** True (and the shared message sent) when the feature is off. */
    boolean off(CommandSender sender, Feature feature) {
        if (feature.on()) return false;
        lang.send(sender, "feature-off");
        return true;
    }

    String configProblem() { return configProblem; }

    /**
     * Reads config.yml for start and reload. A file with a YAML error is left byte-identical and the error logged once;
     * false is returned so that a reload keeps the last good settings (Bukkit would hand back the jar defaults).
     */
    boolean readConfig() {
        configProblem = YamlCheck.problem(new File(plugin.getDataFolder(), "config.yml"));
        if (configProblem != null) {
            plugin.getLogger().severe("config.yml has a YAML error at " + configProblem + ". The file was left unchanged; "
                    + (configLoaded ? "the last working settings stay in use." : "the default settings are used.") + " Fix it and reload it with /vadmin.");
            return false;
        }
        plugin.reloadConfig();
        return true;
    }

    /** Reads the settings; also the reload hook of Core's config editor and feature switches. */
    void loadSettings() {
        if (!readConfig() && configLoaded) return; // a broken config.yml on reload: keep the last good settings
        configLoaded = true;
        Feature.Switches switches = Feature.Switches.read(plugin.getConfig());
        checkAfterEdit = plugin.getConfig().getBoolean("elytra.check-after-edit", false);
        iceWeapon = plugin.getConfig().getString("iceball.weapon", "auto");
        Feature.Switches.apply(switches);
        if (runs != null) for (Run run : runs.runs())
            if (!switches.on(Feature.of(run.course().mode()))) server.forRunner(run.player(), () -> runs.abort(run.player(), RunManager.AbortReason.DISABLE));
        if (runners != null && !switches.on(Feature.HIDE_PLAYERS)) runners.showAll();
        if (spleef() != null) {
            spleef().restoreBudget(plugin.getConfig().getInt("spleef.restore-blocks-per-tick", 1000));
            if (courses != null) spleef().sync(courses.all());   // switched off: every round ends
        }
        if (ice() != null && courses != null) ice().sync(courses.all());
        // help and tab completion ask the switches at every completion; when one changed, online players get their
        // command list again (the commands are not registered again)
        if (arenas != null) arenas.refreshSigns();
        if (commandSwitches != null && !commandSwitches.equals(switches)) {
            commandSwitches = switches;
            try { core.command().refresh(); } catch (RuntimeException failure) { plugin.getLogger().warning("Command lists could not be sent again: " + failure); }
        }
    }

    /** Core's reload hook (a save in /vadmin config or /vadmin features): the settings, then the course files and leaderboards. */
    void reloadHook() {
        loadSettings();
        if (courses != null) reloadCourses();
    }

    private static Feature.Switches currentSwitches() {
        Feature.Switches current = Feature.Switches.current;
        return current == null ? Feature.Switches.defaults() : current;
    }

    /** Core's config editor and feature switches (/vadmin config, /vadmin features). */
    private void registerSettings() {
        try {
            var config = core.settings().config();
            config.register(plugin, "config.yml", this::reloadHook);
            declareSwitches(config, plugin, lang);
        } catch (RuntimeException failure) { plugin.getLogger().fine("Config editor not registered: " + failure); }
    }

    /** Every switch in /vadmin features with its readable name and one-line description in the admin's language. */
    static void declareSwitches(ConfigEditorInterface config, Plugin plugin, Lang lang) {
        for (Feature feature : Feature.values()) config.feature(plugin, feature.path(), lang.ref(feature.label()), lang.ref(feature.description()));
    }

    // ------------------------------------------------------------------ Host

    @Override public CourseRegistry courses() { return courses; }
    @Override public RunManager runs() { return runs; }
    @Override public Leaderboards boards() { return boards; }
    @Override public SetupWand wand() { return wand; }

    @Override public void say(CommandSender to, String key, Object... args) {
        if (to instanceof Player player && !threads.owns(player)) threads.player(player, () -> lang.send(player, key, args));
        else if (to != null) lang.send(to, key, args);
    }

    @Override public String text(CommandSender to, String key, Object... args) { return lang.plain(to, key, args); }

    @Override public String legacy(CommandSender to, String key, Object... args) { return lang.text(to, key, args); }

    @Override public void nextTick(Runnable task) { tasks.later(1, task); }

    @Override public void nextTick(Player player, Runnable task) { threads.playerLater(player, 1, task); }

    @Override public void onPlayer(Player player, Runnable work) { threads.player(player, work); }

    @Override public void openPlayerMenu(Player player) { menus.openPlayerMenu(player); }
    @Override public void hub(Player p) { menus.hub(p); }
    @Override public void showRanking(Player p, List<String> lines) { menus.showRanking(p, lines); }
    @Override public void confirm(Player p, String title, String detail, Runnable accept, Runnable cancel) { menus.confirm(p, title, detail, accept, cancel); }
    @Override public void createForm(Player p) { menus.createForm(p); }
    @Override public void openGateForm(Player p, Course course) { menus.openGateForm(p, course); }
    @Override public void openEntries(Player p, Course course, String field) { menus.openEntries(p, course, field); }
    @Override public void openCourseMenu(Player player, Course course) { menus.openCourseMenu(player, course); }
    @Override public void openCourseChest(Player player, Course course) { menus.openCourseChest(player, course); }
    @Override public void openPlayerChest(Player player, List<PlayerMenu.Entry> entries) { menus.openPlayerChest(player, entries); }
    @Override public boolean giveWand(Player player) { return menus.giveWand(player); }
    @Override public void openKitEditor(Player player, Course course) { menus.openKitEditor(player, course); }
    @Override public RunManager.StartResult startRun(Player player, Course course, RunManager.StartCause cause) { return runners.startRun(player, course, cause); }
    @Override public void nextGate(Player player) { runners.nextGate(player); }
    @Override public boolean pushingApplies(Player viewer) { return runners.pushingApplies(viewer); }
    @Override public void quietHud(Player player, boolean enabled) { server.quietHud(player, enabled); }
    @Override public boolean quietHud(Player player) { return server.quiet(player); }
    @Override public void previewFloor(Player admin, Course arena) { arenas.floors().previewFloor(admin, arena); }
    @Override public void saveFloor(Player admin, Course arena) { arenas.floors().saveFloor(admin, arena); }
    @Override public void registerSign(Player admin, Course arena) { arenas.registerSign(admin, arena); }
    @Override public at.esoren.vystormminigames.spleef.SpleefStats spleefStats() { return arenas.spleefStats(); }
    @Override public boolean importStats(String id) throws IOException { return arenas.importStats(id); }
    @Override public void prepareNewArena(String id) throws IOException { arenas.prepareNewArena(id); }
    @Override public at.esoren.vystormminigames.iceball.IceHighscores iceScores() { return arenas.iceScores(); }
    @Override public void arenaDeleted(String id) throws IOException { arenas.arenaDeleted(id); }
    @Override public at.esoren.vystormminigames.spleef.SpleefRounds spleef() { return arenas == null ? null : arenas.spleef(); }
    @Override public at.esoren.vystormminigames.iceball.IceRounds ice() { return arenas == null ? null : arenas.ice(); }
    @Override public void teleportTo(Player player, Course course, Gate gate) {
        World world = course.world() == null ? null : plugin.getServer().getWorld(course.world());
        if (world != null) teleports.teleport(player, new Location(world, gate.respawn().x(), gate.respawn().y(), gate.respawn().z(), gate.yaw(), gate.pitch()), null);
    }

    @Override public CourseRegistry.ReloadResult reloadCourses() {
        boardStore.reload(boards);
        arenas.reloadStats();
        CourseRegistry.ReloadResult result = courses.reload();
        arenas.loadFloors(true);
        for (Player player : plugin.getServer().getOnlinePlayers()) threads.player(player, () -> {
            UUID id = player.getUniqueId();
            if (!sessions.active(id) && runs.run(id).isEmpty() && !spleef().busy(id) && !ice().busy(id) && sessions.store().exists(id))
                sessions.onJoin(id, runners.port(player));
        });
        plugin.getLogger().info("Reloaded: " + result.courses() + " courses loaded, " + result.abortedRuns() + " runs ended"
                + (result.changed().isEmpty() ? "" : ", new layout for " + String.join(", ", result.changed()))
                + (result.broken() > 0 ? ", " + result.broken() + " files with errors" : "") + ".");
        return result;
    }

    @Override public void checkPage(Player player, int page) { checks.checkPage(player, page); }
    @Override public void checkCourse(Player admin, Course course) { if (checks != null) checks.checkCourse(admin, course); }
    @Override public void afterRingEdit(Player admin, Course course) {
        if (CourseCheck.autoRun(checkAfterEdit, course)) checkCourse(admin, course);
    }

    @Override public void teleportTo(Player player, Course course, Course.Exit point) {
        World world = course.world() == null ? null : plugin.getServer().getWorld(course.world());
        if (world != null) player.teleport(new Location(world, point.feet().x(), point.feet().y(), point.feet().z(), point.yaw(), point.pitch()));
    }

    // ------------------------------------------------------------------ regions

    private void coursesChanged(Collection<Course> all) {
        List<Region> regions = new ArrayList<>();
        for (Course course : all) {
            if (course.world() == null) continue;
            World world = plugin.getServer().getWorld(course.world());
            Vec min = course.regionMin(), max = course.regionMax();
            if (world == null || max.minus(min).length() == 0) continue;
            regions.add(Region.of(CourseProtection.REGION_KIND, course.id(), new RegionShape.Box(world.getUID(),
                            (int) Math.floor(min.x()), (int) Math.floor(min.y()), (int) Math.floor(min.z()),
                            (int) Math.floor(max.x()), (int) Math.floor(max.y()), (int) Math.floor(max.z())))
                    .withOwner(plugin.getName()).withAttributes(Map.of("name", course.name(), "mode", course.mode().name().toLowerCase(Locale.ROOT))));
        }
        try { core.area().regions().sync(plugin, CourseProtection.REGION_KIND, regions); }
        catch (RuntimeException failure) { plugin.getLogger().warning("Course regions not registered with Core: " + failure); }
        if (menus != null) menus.refresh();
        runners.syncDisplays(all);
        arenas.sync(all);
    }

    private Optional<String> courseAt(Location location) {
        return core.area().regions().top(location, CourseProtection.REGION_KIND)
                .filter(region -> plugin.getName().equals(region.owner())).map(Region::id);
    }
}
