package at.esoren.vystormminigames;

import Vystorm.vystorm_core.compat.InventoryCompat;
import Vystorm.vystorm_core.API;
import Vystorm.vystorm_core.CoreApi;
import Vystorm.vystorm_core._coreMethods.eventRegulator.EventStage;
import Vystorm.vystorm_core._coreMethods.eventRegulator.EventStages;
import Vystorm.vystorm_core._uiMethods.autoGui.GuiCallbacks;
import Vystorm.vystorm_core._uiMethods.menu.MenuCategory;
import Vystorm.vystorm_core._uiMethods.settings.ConfigEditorInterface;
import Vystorm.vystorm_core.lang.Lang;
import Vystorm.vystorm_core.panel.Panels;
import Vystorm.vystorm_core.region.Region;
import Vystorm.vystorm_core.region.RegionShape;
import Vystorm.vystorm_core.schedule.TaskGroup;
import at.esoren.vystormminigames.board.LeaderboardProvider;
import at.esoren.vystormminigames.board.LeaderboardStore;
import at.esoren.vystormminigames.board.Leaderboards;
import at.esoren.vystormminigames.board.MinigamesPlaceholders;
import at.esoren.vystormminigames.board.Times;
import at.esoren.vystormminigames.course.Course;
import at.esoren.vystormminigames.course.CourseStore;
import at.esoren.vystormminigames.course.Gate;
import at.esoren.vystormminigames.course.Rules;
import at.esoren.vystormminigames.course.Vec;
import at.esoren.vystormminigames.rules.CourseProtection;
import at.esoren.vystormminigames.rules.ElytraGuard;
import at.esoren.vystormminigames.rules.ElytraListeners;
import at.esoren.vystormminigames.rules.HiddenPlayers;
import at.esoren.vystormminigames.rules.NoPushTeam;
import at.esoren.vystormminigames.rules.RuleGuard;
import at.esoren.vystormminigames.rules.RuleListeners;
import at.esoren.vystormminigames.run.MoveAdapter;
import at.esoren.vystormminigames.run.Run;
import at.esoren.vystormminigames.run.RunEvents;
import at.esoren.vystormminigames.run.RunManager;
import at.esoren.vystormminigames.session.BukkitPlayerPort;
import at.esoren.vystormminigames.session.PlayerPort;
import at.esoren.vystormminigames.session.Sessions;
import at.esoren.vystormminigames.session.SnapshotStore;
import at.esoren.vystormminigames.ui.AdminForms;
import at.esoren.vystormminigames.ui.CourseChest;
import at.esoren.vystormminigames.ui.CourseMenu;
import at.esoren.vystormminigames.ui.GamesCommand;
import at.esoren.vystormminigames.ui.GatePreview;
import at.esoren.vystormminigames.ui.Host;
import at.esoren.vystormminigames.ui.PlayerMenu;
import at.esoren.vystormminigames.ui.SetupWand;
import java.io.File;
import java.io.IOException;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Collection;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import org.bukkit.Location;
import org.bukkit.Material;
import org.bukkit.OfflinePlayer;
import org.bukkit.World;
import org.bukkit.command.CommandSender;
import org.bukkit.command.PluginCommand;
import org.bukkit.entity.Player;
import org.bukkit.event.Event;
import org.bukkit.event.inventory.InventoryClickEvent;
import org.bukkit.event.inventory.InventoryCloseEvent;
import org.bukkit.event.inventory.InventoryDragEvent;
import org.bukkit.event.player.PlayerJoinEvent;
import org.bukkit.event.player.PlayerQuitEvent;
import org.bukkit.inventory.Inventory;
import org.bukkit.inventory.ItemStack;
import org.bukkit.plugin.Plugin;
import org.bukkit.plugin.java.JavaPlugin;

/**
 * Vystorm Minigames: jump and run courses with gates, rules per course, crash-safe sessions, timing and leaderboards;
 * elytra courses (0.2.0) and spleef arenas (0.3.0) on the same course, session and rules types. Minecart courses
 * come in a later step.
 */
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
    private RuleListeners ruleListeners;
    private ElytraListeners elytraListeners;
    private at.esoren.vystormminigames.elytra.RingDisplays ringDisplays;
    private at.esoren.vystormminigames.elytra.CourseCheck.Runner checks;
    /** Config {@code elytra.check-after-edit}: the reachability check after every ring edit (off by default). */
    private volatile boolean checkAfterEdit;
    private TaskGroup tasks;
    /** Where world work runs: at once on Paper, Purpur and Spigot; on Folia on the thread of the player or place. */
    private Threads threads = Threads.INLINE;
    /** Glides that wait for the runner's own teleport to land (Folia teleports asynchronously). */
    private final Map<UUID, Runnable> afterLanding = new ConcurrentHashMap<>();
    private Panels panels;
    private PlayerMenu playerMenu;
    private AdminForms forms;
    private CourseMenu courseMenu;
    private CourseChest courseChest;
    private HiddenPlayers hidden;
    private NoPushTeam noPush;
    private at.esoren.vystormminigames.spleef.SpleefRounds spleef;
    private at.esoren.vystormminigames.spleef.TickClock spleefClock;
    private at.esoren.vystormminigames.spleef.SpleefStats spleefStats;
    private at.esoren.vystormminigames.spleef.StatsStore statsStore;
    private at.esoren.vystormminigames.spleef.FloorStore floorStore;
    private at.esoren.vystormminigames.spleef.BukkitRoundPort roundPort;
    private at.esoren.vystormminigames.spleef.SpleefListeners spleefListeners;
    private at.esoren.vystormminigames.spleef.JoinSigns joinSigns;
    private at.esoren.vystormminigames.iceball.IceRounds ice;
    private at.esoren.vystormminigames.spleef.TickClock iceClock;
    private at.esoren.vystormminigames.iceball.BukkitIcePort icePort;
    private at.esoren.vystormminigames.iceball.IceTeams iceTeams;
    private at.esoren.vystormminigames.iceball.IceHighscores iceScores;
    private at.esoren.vystormminigames.iceball.IceScoreStore iceScoreStore;
    /** Config {@code iceball.weapon}: auto (ice ball where the server has it) or snowball. */
    private volatile String iceWeapon = "auto";
    /** Runners whose course effects and hidden players were applied. */
    private final Set<UUID> prepared = ConcurrentHashMap.newKeySet();
    /** Last finish-command run per player and course (rule "every finish" with a cooldown). */
    private at.esoren.vystormminigames.board.FinishRewards finishRewards;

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
        finishRewards = new at.esoren.vystormminigames.board.FinishRewards(data, files::write);
        tasks = core.tasks().of(plugin, "minigames");
        threads = Threads.of(tasks);
        Teleports.threads(threads);
        boards = new Leaderboards();
        boardStore = new LeaderboardStore(data, plugin.getLogger()::severe, files::write);
        boardStore.loadInto(boards);
        sessions = new Sessions(new SnapshotStore(data, files::write), plugin.getLogger()::severe);
        sessions.pending(id -> say(plugin.getServer().getPlayer(id), "recovery-pending"));
        runs = new RunManager(System::nanoTime, sessions, boards, id -> port(plugin.getServer().getPlayer(id)));
        runs.playerWorld(id -> plugin.getServer().getPlayer(id).getWorld().getName());
        runs.loadedWorld(world -> world != null && plugin.getServer().getWorld(world) != null);
        runs.logFailure((message, failure) -> plugin.getLogger().log(java.util.logging.Level.WARNING, message, failure));
        runs.resetHint((id, reason, checkpoint, penalty) -> {
            Player player = online(id);
            if (player != null) {
                bar(player, "reset-feedback", "reason", text(player, "reset-" + reason), "n", checkpoint, "time", Times.format(penalty));
                feedbackUntil.put(player, System.nanoTime() + 1_500_000_000L);
            }
        });
        runs.rearmHint(id -> say(online(id), "rearm-hint"));
        runs.walkRefusal((id, result) -> say(plugin.getServer().getPlayer(id), result == RunManager.StartResult.FEATURE_OFF
                ? "feature-off" : "start." + result.name().toLowerCase(Locale.ROOT).replace('_', '-')));
        runs.events(this::runEvent);
        runs.kits(at.esoren.vystormminigames.elytra.CourseItems::kit);
        runs.teleporter(this::teleport);
        runs.onRunner(this::forRunner);
        runs.names(id -> { OfflinePlayer p = plugin.getServer().getOfflinePlayer(id); return p.getName() == null ? id.toString().substring(0, 8) : p.getName(); });
        runs.admins(id -> { Player p = plugin.getServer().getPlayer(id); return p != null && p.hasPermission(ADMIN); });
        runs.enabled(mode -> Feature.of(mode).on());
        runs.leaderboards(Feature.LEADERBOARDS::on);
        runs.refusals(id -> {
            Player p = plugin.getServer().getPlayer(id);
            if (p == null) return null;
            if (spleef != null && spleef.busy(id)) return RunManager.StartResult.IN_ARENA;
            if (ice != null && ice.busy(id)) return RunManager.StartResult.IN_ARENA;
            if (p.isDead()) return RunManager.StartResult.DEAD;
            return p.isInsideVehicle() ? RunManager.StartResult.IN_VEHICLE : null;
        });
        courses = new CourseRegistry(new CourseStore(data, plugin.getLogger()::severe, files::write), runs, boards);
        courses.onStaged((id, count) -> {
            for (var entry : wand.editors().entrySet()) if (id.equals(entry.getValue()))
                say(online(entry.getKey()), "course-staged", "course", id, "n", count);
        });
        courses.onChange(this::coursesChanged);
        setUpSpleef(data, files);
        setUpIce(data, files);
        courses.load();
        loadFloors(false);
        runs.courses(courses::all);
        wand = new SetupWand();

        EventStages stages = core.priority().stages();
        new MoveAdapter(plugin, runs, sessions, this::port, (player, task) -> threads.playerLater(player, 1, task)).register(stages);
        ruleListeners = new RuleListeners(plugin, new RuleGuard(this::rulesOf, this::elytraRunner), runs, this::resolveCommand, this::say);
        ruleListeners.arenas(id -> {
            if (!spleef.playing(id)) return false;
            spleef.out(id, at.esoren.vystormminigames.spleef.SpleefRounds.Why.DEATH);
            return true;
        }, spleef::roundToken);
        ruleListeners.nextTick(task -> tasks.later(1, task));
        ruleListeners.nextTickFor((player, task) -> threads.playerLater(player, 1, task));
        ruleListeners.register(stages);
        elytraListeners = new ElytraListeners(plugin, new ElytraGuard(this::elytraOf, runs::rulesOf), runs, System::nanoTime);
        elytraListeners.told(p -> say(p, "elytra.item-refused"));
        elytraListeners.register(stages);
        runs.glider(new RunManager.Glider() {
            @Override public void launch(UUID id, Vec velocity) { glide(id, velocity, true); }
            @Override public void boost(UUID id, Vec velocity) { glide(id, velocity, false); }
        });
        runs.looks(id -> { Player p = plugin.getServer().getPlayer(id); return p == null ? null : MoveAdapter.vec(p.getLocation().getDirection().toLocation(p.getWorld())); });
        spleefListeners = new at.esoren.vystormminigames.spleef.SpleefListeners(plugin, spleef, roundPort, (player, task) -> threads.playerLater(player, 1, task));
        spleefListeners.register(stages);
        new at.esoren.vystormminigames.iceball.IceListeners(plugin, ice, icePort, (player, task) -> threads.playerLater(player, 1, task)).register(stages);
        joinSigns = new at.esoren.vystormminigames.spleef.JoinSigns(plugin, spleef, courses::all, () -> Feature.JOIN_SIGNS.on() && Feature.SPLEEF.on(),
                (key, args) -> lang.plain(plugin.getServer().getConsoleSender(), key, args), (p, c) -> GamesCommand.joinArena(this, p, c));
        joinSigns.onRemoved((course, sign) -> {
            try { courses.update(course.id(), c -> c.joinSigns(c.joinSigns().stream().filter(s -> !s.equals(sign)).toList())); }
            catch (IOException failure) { plugin.getLogger().warning("Could not remove join sign: " + failure); }
            joinSigns.refresh();
        });
        joinSigns.threads(threads);
        joinSigns.register(stages);
        new CourseProtection(plugin, this::courseAt, (p, id) -> p.hasPermission(ADMIN) && wand.editing(p.getUniqueId(), id), this::say)
                .namedHint((p, id) -> p.sendMessage(legacy(p, "protect.denied") + " (" + arenaName(id) + ")"))
                .playBreaks(spleefListeners::playBreak)
                .arenas(id -> courses.get(id).map(c -> c.mode().arena()).orElse(false))
                .register(stages);
        stages.handle(plugin, org.bukkit.event.block.BlockBreakEvent.class, EventStage.OBSERVE, event -> floorEdited(event.getPlayer(), event.getBlock()));
        stages.handle(plugin, org.bukkit.event.block.BlockPlaceEvent.class, EventStage.OBSERVE, event -> floorEdited(event.getPlayer(), event.getBlockPlaced()));
        wand.register(plugin, stages, ADMIN, (p, args) -> {
            say(p, "wand.corner", "n", args[0], "pos", args[1]);
            wand.corners(p.getUniqueId()).ifPresent(pair -> say(p, "region-preview", "a", blockPos(pair[0]), "b", blockPos(pair[1]),
                    "size", dimensions(pair[0], pair[1])));
        });
        if (!TaskGroup.supports(TaskGroup.ServerFeature.SCOREBOARDS))
            TaskGroup.unsupported(plugin, TaskGroup.ServerFeature.SCOREBOARDS, "The scoreboard team of the course rule \"pushing off\" and of the ice-ball team name colours");
        noPush = new NoPushTeam(this::mainScoreboard, line -> core.debug().low(line));
        noPush.cleanup(); // a crash leaves the team (with its entries) in the world's scoreboard file
        hidden = new HiddenPlayers(new HiddenPlayers.View() {
            @Override public void hide(UUID viewer, UUID target) { Player v = plugin.getServer().getPlayer(viewer), t = plugin.getServer().getPlayer(target); if (v != null && t != null) threads.player(v, () -> v.hidePlayer(plugin, t)); }
            @Override public void show(UUID viewer, UUID target) { Player v = plugin.getServer().getPlayer(viewer), t = plugin.getServer().getPlayer(target); if (v != null && t != null) threads.player(v, () -> v.showPlayer(plugin, t)); }
        });
        stages.handle(plugin, PlayerJoinEvent.class, EventStage.OBSERVE, event -> hidden.joined(event.getPlayer().getUniqueId(), onlineIds()));
        stages.handle(plugin, PlayerQuitEvent.class, EventStage.OBSERVE, event -> { prepared.remove(event.getPlayer().getUniqueId()); afterLanding.remove(event.getPlayer().getUniqueId()); hidden.quit(event.getPlayer().getUniqueId()); elytraListeners.forget(event.getPlayer().getUniqueId()); });

        core.command().register(plugin, lang, GamesCommand.spec(new GamesCommand(this)));
        panels = core.gui().panels().of(plugin);
        playerMenu = new PlayerMenu(this);
        forms = new AdminForms(this, core, plugin);
        panels.register(PlayerMenu.PANEL, playerMenu.spec(lang.ref("menu.title")));
        courseMenu = new CourseMenu(this);
        courseChest = new CourseChest(this);
        panels.register(CourseMenu.PANEL, courseMenu.spec(lang.ref("course.menu-title")));
        try {
            core.gui().registerMenu(plugin, "games", lang.ref("menu.title"), Material.SLIME_BALL,
                    p -> Feature.MENU_TILE.on() && Feature.anyMode() && p.hasPermission(PLAY), this::openPlayerMenu,
                    MenuCategory.COMMUNITY.group(), lang.ref("menu.desc"));
        } catch (RuntimeException failure) { plugin.getLogger().warning("Main menu tile not registered: " + failure); }
        try { MinigamesPlaceholders.register(core.placeholders(), plugin, boards, spleefStats, iceScores, Feature.LEADERBOARDS::on); }
        catch (RuntimeException failure) { plugin.getLogger().warning("Placeholders not registered: " + failure); }
        new LeaderboardProvider(boards, spleefStats, iceScores, Feature.LEADERBOARDS::on).register(plugin.getServer().getServicesManager(), plugin);

        GatePreview preview = new GatePreview(this, core.particle().visuals());
        // ring displays are not saved with the world: strays only come from a reload without onDisable, which Folia
        // does not have (and where it could not scan every region from here)
        int strays = TaskGroup.supports(TaskGroup.ServerFeature.MAIN_THREAD) ? at.esoren.vystormminigames.elytra.BukkitDisplayPort.removeStrays() : 0;
        if (strays > 0) plugin.getLogger().info(strays + " ring displays of an earlier start removed.");
        ringDisplays = new at.esoren.vystormminigames.elytra.RingDisplays(new at.esoren.vystormminigames.elytra.BukkitDisplayPort(plugin, threads), this::ringsShown);
        ringDisplays.draftViewers(course -> {
            Set<UUID> viewers = new java.util.HashSet<>();
            wand.editors().forEach((id, editing) -> {
                Player player = online(id);
                if (editing.equals(course.id()) && player != null && player.hasPermission(ADMIN)) viewers.add(id);
            });
            for (Run run : runs.runs()) if (run.courseId().equals(course.id())) viewers.add(run.player());
            return viewers;
        });
        ringDisplays.sync(courses.all());
        tasks.timer(20, 20, () -> ringDisplays.sync(courses.all()));
        checks = new at.esoren.vystormminigames.elytra.CourseCheck.Runner(task -> tasks.async(task), task -> tasks.now(task))
                .log((line, failure) -> plugin.getLogger().log(java.util.logging.Level.SEVERE, line, failure));
        tasks.timer(5, 5, runs::tick);
        // the clocks count here; each arena with a round ticks on its own region's thread (at once on Paper)
        tasks.timer(1, 1, () -> {
            spleefClock.advance();
            for (String arena : spleef.ticking()) inArena(arena, () -> spleef.tick(arena));
            iceClock.advance();
            for (String arena : ice.ticking()) inArena(arena, () -> ice.tick(arena));
        });
        tasks.timer(10, 10, this::iceMarkers);
        tasks.timer(5, 10, this::iceBars);
        tasks.timer(20, 20, joinSigns::update);
        tasks.asyncTimer(LeaderboardStore.DEBOUNCE_SECONDS * 20L, LeaderboardStore.DEBOUNCE_SECONDS * 20L, () -> { statsStore.flush(spleefStats); iceScoreStore.flush(iceScores); });
        tasks.timer(4, 4, this::actionBars);
        tasks.timer(1, 20, this::spleefBars);
        tasks.timer(GatePreview.PERIOD_TICKS, GatePreview.PERIOD_TICKS, preview::tick);
        tasks.asyncTimer(LeaderboardStore.DEBOUNCE_SECONDS * 20L, LeaderboardStore.DEBOUNCE_SECONDS * 20L, () -> boardStore.flush(boards));
        // a reload: players online now joined before this plugin could settle their saved state
        for (Player player : plugin.getServer().getOnlinePlayers()) threads.player(player, () -> {
            try { sessions.onJoin(player.getUniqueId(), port(player)); }
            catch (RuntimeException failure) { plugin.getLogger().severe("Could not settle the saved state of " + player.getName() + ": " + failure); }
            runs.joined(player.getUniqueId());
        });
        plugin.getLogger().info(courses.all().size() + " courses loaded.");
    }

    void disable() {
        if (spleef != null) spleef.stopAll();   // void rounds, everyone restored, floors restored at once
        if (ice != null) ice.stopAll();
        if (iceTeams != null) iceTeams.cleanup();
        if (runs != null) runs.abortAll(RunManager.AbortReason.DISABLE);
        if (statsStore != null && spleefStats != null) statsStore.flush(spleefStats);
        if (iceScoreStore != null && iceScores != null) iceScoreStore.flush(iceScores);
        if (ringDisplays != null) ringDisplays.removeAll();
        if (hidden != null) hidden.showAll(onlineIds());
        if (noPush != null) noPush.cleanup();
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
            if (!switches.on(Feature.of(run.course().mode()))) forRunner(run.player(), () -> runs.abort(run.player(), RunManager.AbortReason.DISABLE));
        if (hidden != null && !switches.on(Feature.HIDE_PLAYERS)) hidden.showAll(onlineIds());
        if (spleef != null) {
            spleef.restoreBudget(plugin.getConfig().getInt("spleef.restore-blocks-per-tick", 1000));
            if (courses != null) spleef.sync(courses.all());   // switched off: every round ends
        }
        if (ice != null && courses != null) ice.sync(courses.all());
        // help and tab completion ask the switches at every completion; when one changed, online players get their
        // command list again (the commands are not registered again)
        if (joinSigns != null) { joinSigns.refresh(); joinSigns.update(); }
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

    /** An action bar line, sent on the player's thread. */
    private void bar(Player player, String key, Object... args) {
        if (player == null) return;
        if (threads.owns(player)) lang.actionBar(player, key, args);
        else threads.player(player, () -> lang.actionBar(player, key, args));
    }

    /** Work about one runner on his thread (at once on Paper, Purpur and Spigot, and for a player who is offline). */
    private void forRunner(UUID id, Runnable work) {
        Player player = online(id);
        if (player == null) work.run();
        else threads.player(player, work);
    }

    /** The main scoreboard; null on Folia, which has none (the pushing rule and the team name colours are off there). */
    private org.bukkit.scoreboard.Scoreboard mainScoreboard() {
        if (!TaskGroup.supports(TaskGroup.ServerFeature.SCOREBOARDS)) return null;
        return plugin.getServer().getScoreboardManager().getMainScoreboard();
    }

    /** The place an arena's round ticks at: the middle of its top floor layer (spleef), else of its region. */
    private Location anchor(Course course) {
        World world = course == null || course.world() == null ? null : plugin.getServer().getWorld(course.world());
        if (world == null) return null;
        if (course.mode() == at.esoren.vystormminigames.course.Mode.SPLEEF && spleef != null) {
            var floor = spleef.floor(course.id());
            if (floor.isPresent() && !floor.get().layers().isEmpty()) {
                var top = floor.get().layers().get(0);
                return new Location(world, (top.minX() + top.maxX() + 1) / 2.0, top.minY(), (top.minZ() + top.maxZ() + 1) / 2.0);
            }
        }
        Vec middle = course.regionMin().plus(course.regionMax()).scale(0.5);
        return new Location(world, middle.x(), middle.y(), middle.z());
    }

    /** Runs an arena's work on its region's thread (at once on Paper, Purpur and Spigot). */
    private void inArena(String arena, Runnable work) {
        Location at = courses == null ? null : courses.get(arena).map(this::anchor).orElse(null);
        threads.place(at, work);
    }

    @Override public String text(CommandSender to, String key, Object... args) { return lang.plain(to, key, args); }

    @Override public String legacy(CommandSender to, String key, Object... args) { return lang.text(to, key, args); }

    @Override public RunManager.StartResult startRun(Player player, Course course, RunManager.StartCause cause) {
        RunManager.StartResult result = runs.start(player.getUniqueId(), course, cause);
        if (result.ok()) prepare(player, course);
        if (result == RunManager.StartResult.ARMED && ringDisplays != null) nextRing(player.getUniqueId());
        if (result == RunManager.StartResult.FEATURE_OFF) say(player, "feature-off");
        else say(player, "start." + result.name().toLowerCase(Locale.ROOT).replace('_', '-'), "course", course.name());
        return result;
    }

    @Override public void nextTick(Runnable task) { tasks.later(1, task); }

    @Override public void nextTick(Player player, Runnable task) { threads.playerLater(player, 1, task); }

    @Override public void onPlayer(Player player, Runnable work) { threads.player(player, work); }

    @Override public void openPlayerMenu(Player player) {
        if (player.getGameMode() == org.bukkit.GameMode.SPECTATOR) playerMenu.chat(player);
        else panels.open(player, PlayerMenu.PANEL);
    }

    @Override public void hub(Player p) { tasks.command(p, "vmenu"); }

    @Override public void showRanking(Player p, List<String> lines) {
        var body = lines.stream().map(line -> Vystorm.vystorm_core.compat.dialog.DialogBody.plainMessage(
                net.kyori.adventure.text.Component.text(line))).toList();
        Runnable back = () -> openPlayerMenu(p);
        core.dialogs().open(plugin, p, new Vystorm.vystorm_core.compat.dialog.DialogRequest(
                net.kyori.adventure.text.Component.text(text(p, "qol.boards")), body, List.of(), List.of(),
                viewer -> viewer.hasPermission(PLAY) && on(Feature.LEADERBOARDS), back, text(p, "qol.back"), 1));
    }

    @Override public void confirm(Player p, String title, String detail, Runnable accept, Runnable cancel) {
        core.dialogs().confirm(plugin, p, title, detail, accept, cancel, viewer -> viewer.hasPermission(ADMIN));
    }

    @Override public void createForm(Player p) { forms.create(p); }
    @Override public void openGateForm(Player p, Course course) { forms.gate(p, course); }
    @Override public void openEntries(Player p, Course course, String field) { forms.entries(p, course, field); }

    @Override public void openCourseMenu(Player player, Course course) {
        courseMenu.opening(player, course.id());
        panels.open(player, CourseMenu.PANEL, course.id());
    }

    /** The course menu for admins without screens: a chest in screen order, paged; each click refills it. */
    @Override public void openCourseChest(Player player, Course course) {
        int[] page = {0};
        List<CourseChest.Item> shown = new ArrayList<>();
        String courseId = course.id();
        Inventory[] inventory = new Inventory[1];
        Runnable fill = () -> {
            Optional<Course> current = courses.editable(courseId);
            inventory[0].clear();
            shown.clear();
            if (current.isEmpty()) { player.closeInventory(); say(player, "course.unknown"); return; }
            List<CourseChest.Item> all = courseChest.items(player, current.get());
            int pages = CourseChest.pages(all);
            page[0] = Math.max(0, Math.min(page[0], pages - 1));
            shown.addAll(CourseChest.page(all, page[0]));
            for (int slot = 0; slot < shown.size(); slot++) inventory[0].setItem(slot, chestItem(shown.get(slot)));
            if (page[0] > 0) inventory[0].setItem(45, menuItem(Material.ARROW, lang.plain(player, "course.chest.previous"), List.of()));
            if (pages > 1) inventory[0].setItem(49, menuItem(Material.PAPER, lang.plain(player, "course.chest.page", "page", page[0] + 1, "pages", pages), List.of()));
            if (page[0] + 1 < pages) inventory[0].setItem(53, menuItem(Material.ARROW, lang.plain(player, "course.chest.next"), List.of()));
        };
        inventory[0] = core.gui().createInventory(plugin, null, player.getUniqueId(), 54, course.mode() == at.esoren.vystormminigames.course.Mode.SPLEEF
                ? lang.plain(player, "spleef.menu.title", "arena", course.name()) : course.mode() == at.esoren.vystormminigames.course.Mode.ICEBALL
                ? lang.plain(player, "iceball.menu.title", "arena", course.name()) : lang.plain(player, "course.title", "course", course.name()),
                new GuiCallbacks() {
                    @Override public void click(InventoryClickEvent event) {
                        event.setCancelled(true);
                        int slot = event.getRawSlot(); // raw slots below the chest size are the chest's own
                        if (slot == 45 || slot == 53) { page[0] += slot == 45 ? -1 : 1; threads.playerLater(player, 1, fill); return; }
                        if (slot < 0 || slot >= shown.size()) return;
                        CourseChest.Item item = shown.get(slot);
                        if (item.handler() == null) return;
                        CourseChest.Click click = switch (event.getClick()) {
                            case RIGHT -> CourseChest.Click.RIGHT;
                            case SHIFT_LEFT -> CourseChest.Click.SHIFT_LEFT;
                            case SHIFT_RIGHT -> CourseChest.Click.SHIFT_RIGHT;
                            case LEFT -> CourseChest.Click.LEFT;
                            default -> null;   // number keys, drops, double clicks: nothing
                        };
                        if (click == null) return;
                        threads.playerLater(player, 1, () -> {
                            if (!player.isOnline() || !player.hasPermission(ADMIN) || courses.get(courseId).orElse(null) != course) return;
                            CourseChest.Outcome outcome = item.handler().click(player, click);
                            if (!outcome.close()) { fill.run(); return; }
                            player.closeInventory();
                            if (outcome.next() != null) outcome.next().accept(player);
                        });
                    }
                    @Override public void drag(InventoryDragEvent event) { event.setCancelled(true); }
                    @Override public void close(InventoryCloseEvent event) { courseChest.closed(player); }
                });
        fill.run();
        player.openInventory(inventory[0]);
    }

    private static ItemStack chestItem(CourseChest.Item item) {
        Material material = switch (item.icon()) {
            case SECTION -> Material.BOOK;
            case ON -> Material.LIME_DYE;
            case OFF -> Material.GRAY_DYE;
            case CHOICE -> Material.COMPARATOR;
            case NUMBER -> Material.CLOCK;
            case TEXT -> Material.WRITABLE_BOOK;
            case KIT -> Material.CHEST;
            case EFFECTS -> Material.POTION;
            case GATE -> Material.OAK_FENCE_GATE;
            case BOOST -> Material.FIREWORK_ROCKET;
            case CHECK -> Material.SPYGLASS;
            case TEST -> Material.SLIME_BALL;
            case OPEN -> Material.LIME_CONCRETE;
            case CLOSE -> Material.RED_CONCRETE;
            case DANGER -> Material.BARRIER;
            case NOTE -> Material.PAPER;
        };
        return menuItem(material, item.name(), item.lore());
    }

    /** The player menu for players without screens: a chest, one item per open course; a click plays it. */
    @Override public void openPlayerChest(Player player, List<PlayerMenu.Entry> entries) {
        playerChest(player, PlayerMenu.View.PLAY, entries, 0);
    }

    private void playerChest(Player p, PlayerMenu.View view, List<PlayerMenu.Entry> entries, int requestedPage) {
        int page = Math.clamp(requestedPage, 0, CourseChest.pages(entries) - 1);
        if (!playerMenu.accessible(p, view)) return;
        Map<Integer, Runnable> clicks = new HashMap<>();
        Inventory inventory = core.gui().createInventory(plugin, null, p.getUniqueId(), 54, text(p, "menu.title"), new GuiCallbacks() {
            @Override public void click(InventoryClickEvent event) {
                event.setCancelled(true);
                Runnable action = clicks.get(event.getRawSlot());
                if (action != null) nextTick(p, () -> {
                    if (p.isOnline() && InventoryCompat.top(p.getOpenInventory()) == event.getInventory()) {
                        p.closeInventory();
                        action.run();
                    }
                });
            }
            @Override public void drag(InventoryDragEvent event) { event.setCancelled(true); }
            @Override public void close(InventoryCloseEvent event) {}
        });
        int slot = 0;
        for (PlayerMenu.Entry entry : CourseChest.page(entries, page)) {
            Material icon = switch (entry.mode()) {
                case ELYTRA -> Material.ELYTRA;
                case SPLEEF -> Material.DIAMOND_SHOVEL;
                case ICEBALL -> Material.SNOWBALL;
                default -> Material.SLIME_BALL;
            };
            inventory.setItem(slot, menuItem(icon, entry.name(), entry.lore()));
            clicks.put(slot++, () -> playerMenu.select(p, view, entry.courseId()));
        }
        if (entries.isEmpty()) inventory.setItem(4, menuItem(Material.PAPER, text(p, "menu.empty"), List.of()));
        int pages = CourseChest.pages(entries);
        inventory.setItem(49, menuItem(Material.PAPER, text(p, "course.chest.page", "page", page + 1, "pages", pages), List.of()));
        java.util.function.BiConsumer<Integer, String> label = (index, key) ->
                inventory.setItem(index, menuItem(Material.BOOK, text(p, key), List.of()));
        if (page > 0) {
            label.accept(45, "course.chest.previous");
            clicks.put(45, () -> playerChest(p, view, playerMenu.entries(p, view), page - 1));
        }
        if (page + 1 < pages) {
            label.accept(53, "course.chest.next");
            clicks.put(53, () -> playerChest(p, view, playerMenu.entries(p, view), page + 1));
        }
        for (PlayerMenu.View tab : PlayerMenu.View.values()) {
            if (tab == view || !playerMenu.accessible(p, tab)) continue;
            int index = 46 + tab.ordinal();
            label.accept(index, "qol." + tab.name().toLowerCase(Locale.ROOT));
            clicks.put(index, () -> playerChest(p, tab, playerMenu.entries(p, tab), 0));
        }
        label.accept(52, "qol.back-hub");
        clicks.put(52, () -> hub(p));
        if (view == PlayerMenu.View.MANAGE) {
            label.accept(50, "qol.create");
            clicks.put(50, () -> createForm(p));
        }
        if (view == PlayerMenu.View.PLAY) {
            int index = 50;
            for (var action : playerMenu.actions(p)) {
                label.accept(index, "qol." + action.key());
                clicks.put(index++, () -> playerMenu.action(p, action));
            }
        }
        p.openInventory(inventory);
    }

    @SuppressWarnings("deprecation") // the String name and lore setters are the ones Spigot, Paper and Purpur share
    private static ItemStack menuItem(Material material, String name, List<String> lore) {
        ItemStack item = new ItemStack(material);
        org.bukkit.inventory.meta.ItemMeta meta = item.getItemMeta();
        if (meta != null) {
            meta.setDisplayName(org.bukkit.ChatColor.WHITE + name);
            List<String> lines = new ArrayList<>();
            for (String line : lore) lines.add(org.bukkit.ChatColor.GRAY + line);
            meta.setLore(lines);
            item.setItemMeta(meta);
        }
        return item;
    }

    @Override public void teleportTo(Player player, Course course, Gate gate) {
        World world = course.world() == null ? null : plugin.getServer().getWorld(course.world());
        if (world != null) Teleports.teleport(player, new Location(world, gate.respawn().x(), gate.respawn().y(), gate.respawn().z(), gate.yaw(), gate.pitch()), null);
    }

    @Override public CourseRegistry.ReloadResult reloadCourses() {
        boardStore.reload(boards);
        statsStore.reload(spleefStats);
        iceScoreStore.reload(iceScores);
        CourseRegistry.ReloadResult result = courses.reload();
        loadFloors(true);
        for (Player player : plugin.getServer().getOnlinePlayers()) threads.player(player, () -> {
            UUID id = player.getUniqueId();
            if (!sessions.active(id) && runs.run(id).isEmpty() && !spleef.busy(id) && !ice.busy(id) && sessions.store().exists(id))
                sessions.onJoin(id, port(player));
        });
        plugin.getLogger().info("Reloaded: " + result.courses() + " courses loaded, " + result.abortedRuns() + " runs ended"
                + (result.changed().isEmpty() ? "" : ", new layout for " + String.join(", ", result.changed()))
                + (result.broken() > 0 ? ", " + result.broken() + " files with errors" : "") + ".");
        return result;
    }

    private final Map<Player, List<String>> checkDetails = java.util.Collections.synchronizedMap(new java.util.WeakHashMap<>());
    private final Map<Player, Long> feedbackUntil = java.util.Collections.synchronizedMap(new java.util.WeakHashMap<>());
    private static final org.bukkit.NamespacedKey QUIET = org.bukkit.NamespacedKey.fromString("minigames:quiet-hud");
    private boolean quiet(Player player) {
        return player.getPersistentDataContainer().has(QUIET, org.bukkit.persistence.PersistentDataType.BYTE);
    }
    @Override public void quietHud(Player player, boolean enabled) {
        if (enabled) player.getPersistentDataContainer().set(QUIET, org.bukkit.persistence.PersistentDataType.BYTE, (byte) 1);
        else player.getPersistentDataContainer().remove(QUIET);
        say(player, enabled ? "hud-quiet" : "hud-normal");
    }
    @Override public void nextGate(Player player) {
        runs.run(player.getUniqueId()).ifPresent(run -> {
            int index = run.started() ? run.nextGateIndex() : run.course().start().index();
            Gate gate = run.course().gates().get(index);
            core.particle().visuals().particles(player, org.bukkit.Particle.END_ROD, GatePreview.outline(gate.shape()), null);
            say(player, "gate-location", "n", index, "pos", gate.centre().x() + ", " + gate.centre().y() + ", " + gate.centre().z());
        });
    }
    @Override public void checkPage(Player player, int page) {
        List<String> lines = checkDetails.getOrDefault(player, List.of());
        int from = Math.min(lines.size(), (page - 1) * 5);
        for (String line : lines.subList(from, Math.min(from + 5, lines.size()))) player.sendMessage(line);
        if (from + 5 < lines.size()) player.sendMessage("/games checkpage " + (page + 1));
    }

    @Override public void checkCourse(Player admin, Course course) {
        if (admin == null || checks == null || course.mode() != at.esoren.vystormminigames.course.Mode.ELYTRA) return;
        UUID id = admin.getUniqueId();
        String name = course.name();
        checkDetails.remove(admin);
        if (course.start() == null || course.finish() == null || course.gates().size() < 2) {
            say(admin, "state.cannot-open", "course", name);
            return;
        }
        boolean started = checks.submit(at.esoren.vystormminigames.elytra.CourseCheck.Input.of(course), warnings -> {
            Player admin2 = plugin.getServer().getPlayer(id);
            if (admin2 != null) threads.player(admin2, () -> checkResult(admin2, name, warnings));
        });
        say(admin, started ? "check.started" : "check.busy", "course", name);
    }

    private void checkResult(Player p, String name, List<at.esoren.vystormminigames.elytra.CourseCheck.Warning> warnings) {
        {
            if (warnings == null) { say(p, "check.failed", "course", name); return; }
            if (warnings.isEmpty()) { say(p, "check.ok", "course", name); return; }
            say(p, "check.header", "course", name, "n", warnings.size());
            List<String> lines = new ArrayList<>();
            for (var w : warnings) lines.add(legacy(p, "check." + w.kind().name().toLowerCase(Locale.ROOT).replace('_', '-'), "n", w.ring(),
                    "value", String.format(Locale.ROOT, "%.1f", w.kind() == at.esoren.vystormminigames.elytra.CourseCheck.Kind.SLOW ? w.value() * 20 : w.value())));
            checkDetails.put(p, lines);
            checkPage(p, 1);
        }
    }

    @Override public void afterRingEdit(Player admin, Course course) {
        if (at.esoren.vystormminigames.elytra.CourseCheck.autoRun(checkAfterEdit, course)) checkCourse(admin, course);
    }

    @Override public boolean pushingApplies(Player viewer) { return noPush == null || noPush.applies(viewer); }

    @Override public boolean giveWand(Player player) {
        var inv = player.getInventory();
        for (int i = 0; i < inv.getStorageContents().length; i++) {
            if (!SetupWand.isWand(inv.getItem(i))) continue;
            if (i < 9) inv.setHeldItemSlot(i);
            return true;
        }
        if (SetupWand.isWand(inv.getItemInOffHand())) return true;
        return inv.firstEmpty() >= 0 && inv.addItem(SetupWand.wand(lang.plain(player, "wand.name"))).isEmpty();
    }

    /** Staff edit copies and explicitly save against the kit they opened. */
    @Override public void openKitEditor(Player player, Course course) {
        List<Map<String, Object>> original = course.rules().kit();
        Inventory inventory = core.gui().createInventory(plugin, null, player.getUniqueId(), 45, lang.plain(player, "course.kit-title", "course", course.name()),
                new at.esoren.vystormminigames.ui.KitEditor(player,
                        () -> courses.editable(course.id()).orElse(null) == course && original.equals(course.rules().kit()),
                        editor -> saveKit(player, course.id(), editor), () -> say(player, "kit-conflict"), task -> nextTick(player, task)));
        int slot = 0;
        for (Map<String, Object> map : original) {
            if (slot >= 36) { say(player, "kit-too-large"); return; }
            try { inventory.setItem(slot, ItemStack.deserialize(map)); slot++; }
            catch (RuntimeException unreadable) {
                plugin.getLogger().warning("Unreadable kit item " + slot + " in " + course.id() + ": " + unreadable);
                say(player, "save-failed");
                return;
            }
        }
        inventory.setItem(36, menuItem(Material.LIME_DYE, text(player, "kit-save"), List.of()));
        inventory.setItem(44, menuItem(Material.BARRIER, text(player, "kit-discard"), List.of()));
        player.openInventory(inventory);
    }

    private void saveKit(Player player, String courseId, Inventory inventory) {
        List<Map<String, Object>> kit = new ArrayList<>();
        for (int i = 0; i < 36; i++) {
            ItemStack item = inventory.getItem(i);
            if (item != null && !item.getType().isAir()) kit.add(item.serialize());
        }
        try {
            boolean layout = courses.update(courseId, c -> c.rules(c.rules().with("kit", kit)));
            say(player, "course.kit-saved", "n", kit.size());
            if (layout) say(player, "course.layout-changed", "version", courses.get(courseId).map(Course::layoutVersion).orElse(0));
        } catch (IOException | RuntimeException failure) {
            say(player, "save-failed");
            plugin.getLogger().warning("Saving the kit of " + courseId + " failed: " + failure);
        }
    }

    // ------------------------------------------------------------------ runs

    PlayerPort port(Player player) {
        if (player == null) throw new IllegalStateException("player is not online");
        UUID id = player.getUniqueId();
        java.util.function.UnaryOperator<ItemStack> riptide = RuleListeners.kitFilter(() -> runs.courseFor(id).map(Course::rules).orElse(null));
        return new BukkitPlayerPort(player, item -> {
            ItemStack out = riptide.apply(item);
            // spears lunge: stripped on elytra courses without movement items
            boolean lunge = runs.courseFor(id).map(c -> c.mode() == at.esoren.vystormminigames.course.Mode.ELYTRA && !c.elytra().movementItems()).orElse(false);
            if (lunge && out != null) RuleListeners.stripEnchantment(out, "lunge");
            return out;
        });
    }

    /** Whether a player runs (or is being set up for) an elytra course. */
    private boolean elytraRunner(UUID id) { return runs.courseFor(id).map(c -> c.mode() == at.esoren.vystormminigames.course.Mode.ELYTRA).orElse(false); }

    /** The elytra settings of a runner on an elytra course. */
    private Optional<at.esoren.vystormminigames.course.ElytraSettings> elytraOf(UUID id) {
        return runs.run(id).map(Run::course).filter(c -> c.mode() == at.esoren.vystormminigames.course.Mode.ELYTRA).map(Course::elytra);
    }

    /**
     * Sets an elytra runner's velocity (blocks per tick); a launch also starts gliding and clears the fall distance,
     * now and once more on the next tick if the glide did not take (a teleport inside an event can undo it).
     */
    private void glide(UUID id, Vec velocity, boolean launch) {
        Player player = plugin.getServer().getPlayer(id);
        if (player == null) return;
        // the runner's own teleport has not landed yet (Folia): the glide follows the landing
        if (Teleports.landing(id)) { afterLanding.put(id, () -> glide(id, velocity, launch)); return; }
        org.bukkit.util.Vector v = new org.bukkit.util.Vector(velocity.x(), velocity.y(), velocity.z());
        elytraListeners.ownVelocity(id, velocity);
        if (launch) {
            player.setFallDistance(0f);
            player.setGliding(true);
        }
        player.setVelocity(v);
        if (!launch) return;
        Run run = runs.run(id).orElse(null);
        threads.playerLater(player, 1, () -> {
            if (!player.isOnline() || runs.run(id).orElse(null) != run || run == null || player.isGliding()) return;
            elytraListeners.ownVelocity(id, velocity);
            player.setFallDistance(0f);
            player.setGliding(true);
            player.setVelocity(v);
        });
    }

    private void teleport(UUID id, Vec feet, float yaw, float pitch) {
        Player player = plugin.getServer().getPlayer(id);
        if (player == null) return;
        World world = runs.courseFor(id).map(Course::world).map(plugin.getServer()::getWorld).orElse(null);
        if (world == null) return;
        MoveAdapter.teleportClean(player, new Location(world, feet.x(), feet.y(), feet.z(), yaw, pitch), () -> {
            Runnable next = afterLanding.remove(id);
            if (next != null) next.run();
        });
    }

    private void prepare(Player player, Course course) {
        if (!prepared.add(player.getUniqueId())) return;
        Rules rules = course.rules();
        ruleListeners.applyFixedEffects(player, rules);
        if (Feature.HIDE_PLAYERS.on() && rules.hidePlayers()) hidden.start(player.getUniqueId(), onlineIds());
        noPush.start(player, rules.pushing());
    }

    private void unprepare(UUID id) {
        hidden.end(id, onlineIds());
        noPush.end(plugin.getServer().getPlayer(id));
        prepared.remove(id);
    }

    private List<UUID> onlineIds() {
        List<UUID> ids = new ArrayList<>();
        for (Player player : plugin.getServer().getOnlinePlayers()) ids.add(player.getUniqueId());
        return ids;
    }

    /** Every run event goes to Bukkit first (other plugins may veto a start), then to the player. */
    private void runEvent(Event event) {
        plugin.getServer().getPluginManager().callEvent(event);
        if (!(event instanceof RunEvents.Base base)) return;
        Player player = plugin.getServer().getPlayer(base.playerId());
        String name = courses.get(base.courseId()).map(Course::name).orElse(base.courseId());
        switch (event) {
            case RunEvents.RunStartedEvent started -> {
                nextRing(base.playerId());
                if (player != null) courses.get(base.courseId()).ifPresent(c -> prepare(player, c));
                say(player, started.restarted() ? "run-restarted" : "run.started", "course", name);
            }
            case RunEvents.RingMissedEvent missed -> say(player, runs.run(base.playerId()).map(run -> run.course().mode() == at.esoren.vystormminigames.course.Mode.ELYTRA).orElse(false) ? "run.ring-missed" : "checkpoint-missed", "n", missed.expectedIndex());
            case RunEvents.CheckpointEvent checkpoint -> {
                nextRing(base.playerId());
                if (player != null) {
                    bar(player, "run.checkpoint", "n", checkpoint.gateIndex(), "time", Times.format(checkpoint.splitMillis()));
                    feedbackUntil.put(player, System.nanoTime() + 1_000_000_000L);
                }
            }
            case RunEvents.RunFinishedEvent finished -> {
                unprepare(base.playerId());
                ringDisplays.endRun(base.playerId());
                say(player, finished.practice() ? "practice-finish" : finished.rank() > 0 ? "run.finish" : "run.finish-unranked", "course", name, "time", Times.format(finished.millis()),
                        "resets", finished.resets(), "rank", finished.rank());
                if (finished.personalBest() && !finished.firstFinish()) say(player, "run.new-best");
                if (!finished.practice()) finishCommands(finished, player);
            }
            case RunEvents.RunAbortedEvent aborted -> {
                unprepare(base.playerId());
                ringDisplays.endRun(base.playerId());
                if (aborted.reason() != RunManager.AbortReason.QUIT)
                    say(player, "run.aborted", "reason", player == null ? "" : text(player, "reason." + aborted.reason().name().toLowerCase(Locale.ROOT).replace('_', '-'), "course", name));
            }
            default -> { }
        }
    }

    private void finishCommands(RunEvents.RunFinishedEvent finished, Player player) {
        Optional<Course> course = courses.get(finished.courseId());
        if (course.isEmpty() || player == null) return;
        Rules rules = course.get().rules();
        var previous = boards.best(finished.courseId(), finished.playerId());
        boolean known = finished.rank() > 0 ? !finished.firstFinish() : previous.isPresent();
        boolean improved = finished.rank() > 0 ? finished.personalBest() : previous.isEmpty() || finished.millis() < previous.get().millis();
        long reservation = System.currentTimeMillis();
        try {
            if (!finishRewards.record(finished.playerId(), finished.courseId(), course.get().layoutVersion(), finished.millis(),
                    reservation, known, improved, rules, Feature.FINISH_COMMANDS.on())) return;
        } catch (IOException failure) {
            plugin.getLogger().log(java.util.logging.Level.SEVERE, "Could not persist reward eligibility for " + finished.playerId(), failure);
            return;
        }
        // console commands run where the console may (main thread; Folia: the global region, a moment later)
        List<java.util.concurrent.CompletableFuture<Boolean>> sent = new ArrayList<>();
        for (String command : rules.finishCommands()) {
            String line = command.replace("{player}", player.getName()).replaceFirst("^/", "");
            java.util.function.Consumer<Throwable> failed = failure -> plugin.getLogger().warning("Finish command of " + finished.courseId() + " failed: " + line + " ("
                    + (failure instanceof java.util.concurrent.CompletionException && failure.getCause() != null ? failure.getCause() : failure) + ")");
            try { sent.add(tasks.console(line).exceptionally(failure -> { failed.accept(failure); return false; })); }
            catch (RuntimeException failure) { failed.accept(failure); }
        }
        if (rules.finishMode() == Rules.FinishCommands.EVERY)
            java.util.concurrent.CompletableFuture.allOf(sent.toArray(java.util.concurrent.CompletableFuture[]::new)).whenComplete((done, failure) -> {
                if (sent.stream().anyMatch(answer -> Boolean.TRUE.equals(answer.getNow(false)))) return;
                try { finishRewards.releaseFailedPayout(finished.playerId(), finished.courseId(), reservation); }
                catch (IOException failed) { plugin.getLogger().warning("Could not release failed payout: " + failed); }
            });
    }

    private void actionBars() {
        long now = runs.now();
        for (Run run : runs.runs()) {
            Player player = plugin.getServer().getPlayer(run.player());
            if (player != null) threads.player(player, () -> actionBar(run, player, now));
        }
    }

    /** One runner's action bar, on his thread. */
    private void actionBar(Run run, Player player, long now) {
        {
            java.util.OptionalLong split = run.splitDelta(now);
            int limit = run.course().rules().timeLimitSeconds();
            if (run.boundarySeconds(now) >= 0)
                bar(player, "boundary-warning", "course", run.course().name(), "s", run.boundarySeconds(now));
            else if (quiet(player) || feedbackUntil.getOrDefault(player, 0L) > now) return;
            else if (run.started() && limit > 0 && (split.isEmpty() || (now - run.startNanos()) / 1_000_000_000L >= limit - 5))
                bar(player, "limit-warning", "time", Times.format(run.elapsedMillis(now)), "limit", Times.format(limit * 1000L),
                        "s", Math.max(0, limit - (now - run.startNanos()) / 1_000_000_000L));
            else if (run.started() && split.isPresent())
                bar(player, split.getAsLong() < 0 ? "run.split-ahead" : "run.split-behind", "time", Times.format(run.elapsedMillis(now)),
                        "n", run.splitGate(), "split", Times.delta(split.getAsLong()));
            else if (run.started()) bar(player, "run.timer", "time", Times.format(run.elapsedMillis(now)), "course", run.course().name(), "resets", run.resets());
            else bar(player, "run.armed-bar", "course", run.course().name());
        }
    }

    /** The real label of a typed command: Core's own trees, then plugin commands, else as typed. */
    private String resolveCommand(String typed) {
        try {
            var found = core.command().find(typed);
            if (found.isPresent()) return found.get().label();
        } catch (RuntimeException | LinkageError ignored) { /* older or replaced command manager */ }
        PluginCommand command = plugin.getServer().getPluginCommand(typed);
        return command == null ? typed : command.getName();
    }

    // ------------------------------------------------------------------ spleef

    /** The rules a player plays under: a runner's course, or the arena of an alive spleef player. */
    private Optional<Rules> rulesOf(UUID id) {
        Optional<Rules> run = runs.rulesOf(id);
        return run.isPresent() || spleef == null ? run : spleef.rulesOf(id);
    }

    private void setUpSpleef(Path data, Vystorm.vystorm_core._coreMethods.dataStorage.AtomicFilesInterface files) {
        floorStore = new at.esoren.vystormminigames.spleef.FloorStore(data, plugin.getLogger()::severe, files::write);
        spleefStats = new at.esoren.vystormminigames.spleef.SpleefStats();
        statsStore = new at.esoren.vystormminigames.spleef.StatsStore(data, plugin.getLogger()::severe, files::write);
        statsStore.loadInto(spleefStats);
        roundPort = new at.esoren.vystormminigames.spleef.BukkitRoundPort(plugin, sessions, this::port, floorStore, id -> spleef.floor(id), Feature.SPLEEF_SPECTATORS::on);
        roundPort.prepare(this::prepare, (p, c) -> unprepare(p.getUniqueId()));
        roundPort.saveFailed(p -> say(p, "save-failed"));
        roundPort.threads(threads);
        roundPort.onBeginFailed(id -> spleef.beginFailed(id));
        // game time, not the wall clock: a slowed or lagging server plays the round at the speed its players see
        spleefClock = new at.esoren.vystormminigames.spleef.TickClock();
        spleef = new at.esoren.vystormminigames.spleef.SpleefRounds(spleefClock, roundPort);
        spleef.enabled(Feature.SPLEEF::on);
        spleef.admins(id -> { Player p = plugin.getServer().getPlayer(id); return p != null && p.hasPermission(ADMIN); });
        spleef.refusals(id -> {
            if (ice != null && ice.busy(id)) return at.esoren.vystormminigames.spleef.SpleefRounds.JoinResult.IN_OTHER_ARENA;
            if (runs.run(id).isPresent() || sessions.active(id)) return at.esoren.vystormminigames.spleef.SpleefRounds.JoinResult.IN_RUN;
            Player p = plugin.getServer().getPlayer(id);
            if (p == null) return at.esoren.vystormminigames.spleef.SpleefRounds.JoinResult.BUSY;
            if (p.isDead()) return at.esoren.vystormminigames.spleef.SpleefRounds.JoinResult.DEAD;
            return p.isInsideVehicle() ? at.esoren.vystormminigames.spleef.SpleefRounds.JoinResult.IN_VEHICLE : null;
        });
        spleef.restoreBudget(plugin.getConfig().getInt("spleef.restore-blocks-per-tick", 1000));
        spleef.rimHint((id, seconds) -> {
            Player player = online(id);
            if (player != null) bar(player, "off-floor-warning", "s", seconds);
        });
        spleef.scanning(scanning::contains);
        spleef.notices(this::spleefNotice);
        // a restored spleef player stands at the arena's exit point when it has one; everyone else as the run engine says
        sessions.placement((id, saved) -> {
            var placed = roundPort.place(id, saved);
            if (placed == saved && icePort != null) placed = icePort.place(id, saved);
            return placed != saved ? placed : runs.placeRestored(id, saved);
        });
    }

    /**
     * Reads the saved floors of every arena (start: also restores floors a crash left broken). On a reload the
     * floor of an arena whose round runs is kept as it is.
     */
    private void loadFloors(boolean reload) {
        for (Course course : courses.all()) {
            if (course.mode() != at.esoren.vystormminigames.course.Mode.SPLEEF) continue;
            if (reload && spleef.busyArena(course.id()) && spleef.floor(course.id()).isPresent()) continue;
            spleef.floor(course.id(), floorStore.load(course.id()).orElse(null));
            roundPort.world(course.id(), course.world());
        }
        spleef.sync(courses.all());
        for (Course course : courses.all())
            if (course.mode() == at.esoren.vystormminigames.course.Mode.SPLEEF && !spleef.busyArena(course.id()) && floorStore.marked(course.id())) {
                plugin.getLogger().warning("Spleef arena " + course.id() + ": a round did not end cleanly (server crash?); its floor is restored now.");
                spleef.recover(course.id());
            }
    }

    @Override public at.esoren.vystormminigames.spleef.SpleefRounds spleef() { return spleef; }

    @Override public at.esoren.vystormminigames.iceball.IceRounds ice() { return ice; }

    // ------------------------------------------------------------------ ice-ball arenas

    private void setUpIce(Path data, Vystorm.vystorm_core._coreMethods.dataStorage.AtomicFilesInterface files) {
        iceScores = new at.esoren.vystormminigames.iceball.IceHighscores();
        iceScoreStore = new at.esoren.vystormminigames.iceball.IceScoreStore(data, plugin.getLogger()::severe, files::write);
        iceScoreStore.loadInto(iceScores);
        iceTeams = new at.esoren.vystormminigames.iceball.IceTeams(this::mainScoreboard);
        iceTeams.cleanup();   // a crash leaves the coloured teams in the world's scoreboard file
        icePort = new at.esoren.vystormminigames.iceball.BukkitIcePort(plugin, sessions, this::port, iceTeams,
                () -> at.esoren.vystormminigames.iceball.Weapon.material(iceWeapon));
        icePort.saveFailed(p -> say(p, "save-failed"));
        icePort.threads(threads);
        iceClock = new at.esoren.vystormminigames.spleef.TickClock();
        ice = new at.esoren.vystormminigames.iceball.IceRounds(iceClock, icePort);
        ice.shareLock(spleef.monitor());   // one monitor for both arena engines: no lock order between them
        ice.enabled(Feature.ICEBALL::on);
        ice.admins(id -> { Player p = plugin.getServer().getPlayer(id); return p != null && p.hasPermission(ADMIN); });
        ice.refusals(id -> {
            if (spleef != null && spleef.busy(id)) return at.esoren.vystormminigames.iceball.IceRounds.JoinResult.IN_OTHER_ARENA;
            if (runs.run(id).isPresent() || sessions.active(id)) return at.esoren.vystormminigames.iceball.IceRounds.JoinResult.IN_RUN;
            Player p = plugin.getServer().getPlayer(id);
            if (p == null) return at.esoren.vystormminigames.iceball.IceRounds.JoinResult.BUSY;
            if (p.isDead()) return at.esoren.vystormminigames.iceball.IceRounds.JoinResult.DEAD;
            return p.isInsideVehicle() ? at.esoren.vystormminigames.iceball.IceRounds.JoinResult.IN_VEHICLE : null;
        });
        ice.notices(this::iceNotice);
    }

    /** Titles and sounds for what the ice-ball engine did: rounds explain themselves in the world, no chat lines. */
    private void iceNotice(at.esoren.vystormminigames.iceball.IceRounds.Notice notice) {
        String arena = arenaName(notice.arena());
        switch (notice) {
            case at.esoren.vystormminigames.iceball.IceRounds.Notice.CountdownStarted c -> {
                for (UUID p : c.players()) sound(online(p), "minecraft:block.note_block.chime", 1f);
            }
            case at.esoren.vystormminigames.iceball.IceRounds.Notice.Countdown c -> {
                if (c.secondsLeft() > 5) break;
                for (UUID p : c.players()) {
                    Player player = online(p);
                    if (player == null) continue;
                    title(player, legacy(player, "iceball.title.countdown", "s", c.secondsLeft()), legacy(player, "iceball.title.countdown-sub", "arena", arena), 0, 22, 0);
                    sound(player, "minecraft:block.note_block.hat", 1f);
                }
            }
            case at.esoren.vystormminigames.iceball.IceRounds.Notice.CountdownCancelled c -> {
                for (UUID p : c.players()) sound(online(p), "minecraft:block.note_block.bass", 0.7f);
            }
            case at.esoren.vystormminigames.iceball.IceRounds.Notice.RoundStarted r -> {
                for (UUID p : r.players()) {
                    Player player = online(p);
                    if (player == null) continue;
                    int team = r.teams().getOrDefault(p, 0);
                    String sub = r.test() ? legacy(player, "iceball.title.test") : team > 0
                            ? at.esoren.vystormminigames.iceball.IceTeams.chat(team) + legacy(player, "iceball.title.team", "team", text(player, "iceball.team." + team))
                            : legacy(player, "iceball.title.free-for-all");
                    title(player, legacy(player, "iceball.title.go"), sub, 0, 30, 10);
                }
            }
            case at.esoren.vystormminigames.iceball.IceRounds.Notice.PlayerOut o -> {
                Player player = online(o.player());
                if (player != null && o.why() != at.esoren.vystormminigames.iceball.IceRounds.Why.LEFT && o.why() != at.esoren.vystormminigames.iceball.IceRounds.Why.QUIT)
                    title(player, legacy(player, "iceball.title.out"), legacy(player, "iceball.why." + o.why().name().toLowerCase(Locale.ROOT),
                            "name", o.by() == null ? "" : names(List.of(o.by()))), 0, 40, 10);
                if (o.by() != null) sound(online(o.by()), "minecraft:entity.player.levelup", 1.4f);
            }
            case at.esoren.vystormminigames.iceball.IceRounds.Notice.FinalSeconds f -> {
                // the last ten seconds tick audibly, higher towards the end
                for (UUID p : f.players()) {
                    Player player = online(p);
                    float pitch = 0.9f + (at.esoren.vystormminigames.iceball.IceRounds.FINAL_SECONDS - f.secondsLeft()) * 0.08f;
                    if (player != null) threads.player(player, () -> player.playSound(player.getLocation(), "minecraft:block.note_block.hat", 0.8f, pitch));
                }
            }
            case at.esoren.vystormminigames.iceball.IceRounds.Notice.RoundEnded e -> {
                // highscores first: the end title shows whether the score is a new personal best
                Map<UUID, at.esoren.vystormminigames.iceball.IceHighscores.Result> best = Map.of();
                if (e.highscore() && e.counts() && Feature.LEADERBOARDS.on())
                    best = iceScores.record(e.arena(), e.scores(), p -> names(List.of(p)));
                for (UUID p : e.roster()) {
                    Player player = online(p);
                    if (player == null || !ice.arenaOf(p).filter(e.arena()::equals).isPresent()) continue;
                    String head = switch (e.outcome().kind()) {
                        case WINNER -> e.outcome().team() > 0
                                ? at.esoren.vystormminigames.iceball.IceTeams.chat(e.outcome().team()) + legacy(player, "iceball.title.team-wins", "team", text(player, "iceball.team." + e.outcome().team()))
                                : legacy(player, "iceball.title.wins", "name", names(e.outcome().winners()));
                        case DRAW -> legacy(player, "iceball.title.draw");
                        case VOID -> legacy(player, e.test() ? "iceball.title.test-over" : "iceball.title.void");
                    };
                    String sub = e.outcome().timeUp() ? legacy(player, "iceball.title.time-up") : "";
                    if (e.highscore() && e.scores().containsKey(p)) {
                        int score = e.scores().get(p);
                        var mine = best.get(p);
                        sub = mine == null ? legacy(player, "iceball.title.score", "score", score)
                                : mine.newBest() ? legacy(player, "iceball.title.score-new-best", "score", score)
                                : legacy(player, "iceball.title.score-best", "score", score, "best", mine.previousBest());
                    }
                    title(player, head, sub, 0, 60, 10);
                    sound(player, e.outcome().winners().contains(p) ? "minecraft:ui.toast.challenge_complete" : "minecraft:block.note_block.didgeridoo", 0.9f);
                }
                if (e.counts() && Feature.LEADERBOARDS.on()) {
                    var outcome = e.outcome().kind() == at.esoren.vystormminigames.iceball.IceRounds.Kind.WINNER
                            ? new at.esoren.vystormminigames.spleef.SpleefRounds.Outcome(at.esoren.vystormminigames.spleef.SpleefRounds.Kind.WINNER, e.outcome().winners())
                            : at.esoren.vystormminigames.spleef.SpleefRounds.Outcome.draw(e.outcome().winners());
                    spleefStats.record(e.arena(), e.roster(), outcome, p -> names(List.of(p)), System.currentTimeMillis());
                }
                core.debug().low("Ice-ball round of " + e.arena() + " ended: " + e.outcome());
            }
            default -> { }
        }
    }

    @SuppressWarnings("deprecation") // the String title setter is the one Spigot, Paper and Purpur share
    private void title(Player player, String title, String subtitle, int in, int stay, int out) {
        threads.player(player, () -> player.sendTitle(title, subtitle, in, stay, out));
    }

    private void sound(Player player, String sound, float pitch) {
        if (player != null) threads.player(player, () -> player.playSound(player.getLocation(), sound, 1f, pitch));
    }

    /** The action bar of everyone in an ice-ball arena: waiting count or countdown, hearts and time, the watchers' view. */
    private void iceBars() {
        for (Course course : courses.all()) {
            if (course.mode() != at.esoren.vystormminigames.course.Mode.ICEBALL) continue;
            String id = course.id();
            var state = ice.state(id).orElse(at.esoren.vystormminigames.iceball.IceRounds.State.WAITING);
            for (UUID p : ice.joined(id)) {
                Player player = online(p);
                if (player == null) continue;
                if (state == at.esoren.vystormminigames.iceball.IceRounds.State.COUNTDOWN)
                    bar(player, "iceball.bar-countdown", "arena", course.name(), "s", ice.countdownLeft(id));
                else bar(player, "iceball.bar-waiting", "arena", course.name(), "n", ice.joined(id).size(), "min", course.ice().minPlayers());
            }
            if (state != at.esoren.vystormminigames.iceball.IceRounds.State.RUNNING) continue;
            long secs = ice.secondsLeft(id);
            String time = String.format(Locale.ROOT, "%d:%02d", secs / 60, secs % 60);
            if (ice.highscore(id)) { highscoreBars(id, time, secs <= at.esoren.vystormminigames.iceball.IceRounds.FINAL_SECONDS); continue; }
            for (UUID p : ice.alive(id)) {
                Player player = online(p);
                if (player == null) continue;
                int team = ice.team(p);
                String hearts = String.format(Locale.ROOT, "%.1f", ice.halfHearts(p) / 2.0).replace(".0", "");
                if (team > 0) bar(player, "iceball.bar-team", "hearts", hearts, "hits", ice.hits(p), "time", time,
                        "team", text(player, "iceball.team." + team), "left", String.format(Locale.ROOT, "%.1f", ice.teamHalfHearts(id, team) / 2.0).replace(".0", ""));
                else bar(player, "iceball.bar", "hearts", hearts, "hits", ice.hits(p), "time", time, "left", ice.alive(id).size());
            }
            for (UUID p : ice.watching(id)) {
                Player player = online(p);
                if (player != null) bar(player, "iceball.bar-watching", "time", time, "left", ice.alive(id).size());
            }
        }
    }

    /**
     * The action bar of a highscore round: own score, the place and the leader's score (teams: the own team's score and
     * the best other team's), the timer; the last ten seconds in red.
     */
    private void highscoreBars(String id, String time, boolean last) {
        var ranking = ice.ranking(id);
        int leader = ranking.isEmpty() ? 0 : ranking.get(0).getValue();
        java.util.Map<Integer, Integer> teamScores = new java.util.TreeMap<>();
        for (var entry : ranking) {
            int team = ice.team(entry.getKey());
            if (team > 0) teamScores.merge(team, entry.getValue(), Integer::sum);
        }
        for (int i = 0; i < ranking.size(); i++) {
            UUID p = ranking.get(i).getKey();
            Player player = online(p);
            if (player == null) continue;
            Object clock = lang.component(player, last ? "iceball.time-last" : "iceball.time", "time", time);
            int team = ice.team(p);
            String key = ice.watchingNow(p) ? "iceball.bar-score-watching" : team > 0 ? "iceball.bar-score-team" : "iceball.bar-score";
            if (team > 0) {
                int own = teamScores.getOrDefault(team, 0), other = 0;
                for (var t : teamScores.entrySet()) if (t.getKey() != team) other = Math.max(other, t.getValue());
                bar(player, key, "score", ranking.get(i).getValue(), "team", text(player, "iceball.team." + team), "teamscore", own,
                        "other", other, "time", clock);
            } else {
                bar(player, key, "score", ranking.get(i).getValue(), "place", i + 1, "of", ranking.size(), "leader", leader, "time", clock);
            }
        }
    }

    /**
     * Refill points show themselves in the world: snowflakes (team points: dust in the team colour) while they hold
     * ice balls, nothing while they refill. Admins who edit the arena also see its spawn points.
     */
    private void iceMarkers() {
        for (Course course : courses.all()) {
            if (course.mode() != at.esoren.vystormminigames.course.Mode.ICEBALL || course.state() == Course.State.CLOSED || !Feature.ICEBALL.on()) continue;
            Location at = anchor(course);
            // only arenas someone is near (a loaded middle); the particles are made on the arena's region thread
            if (at == null || !at.getWorld().isChunkLoaded(at.getBlockX() >> 4, at.getBlockZ() >> 4)) continue;
            threads.place(at, () -> iceMarkers(course, at.getWorld()));
        }
    }

    private void iceMarkers(Course course, World world) {
        {
            List<Course.Spot> refills = course.refills();
            for (int i = 0; i < refills.size(); i++) {
                Course.Spot s = refills.get(i);
                if (!ice.refillReady(course.id(), i) || !world.isChunkLoaded((int) Math.floor(s.feet().x()) >> 4, (int) Math.floor(s.feet().z()) >> 4)) continue;
                if (!threads.owns(new Location(world, s.feet().x(), s.feet().y(), s.feet().z()))) continue;   // another region's point (Folia)
                Location spot = new Location(world, s.feet().x(), s.feet().y() + 0.6, s.feet().z());
                if (s.team() > 0 && course.ice().teamPlay())
                    world.spawnParticle(org.bukkit.Particle.DUST, spot, 8, 0.25, 0.35, 0.25, 0,
                            new org.bukkit.Particle.DustOptions(at.esoren.vystormminigames.iceball.IceTeams.color(s.team()), 1.4f));
                else world.spawnParticle(org.bukkit.Particle.SNOWFLAKE, spot, 6, 0.25, 0.35, 0.25, 0.01);
            }
            for (var entry : wand.editors().entrySet()) {
                if (!entry.getValue().equals(course.id())) continue;
                Player admin = online(entry.getKey());
                if (admin == null) continue;
                threads.player(admin, () -> {
                    if (!admin.getWorld().equals(world) || !admin.hasPermission(ADMIN)) return;
                    for (Course.Spot s : course.iceSpawns())
                        admin.spawnParticle(org.bukkit.Particle.END_ROD, new Location(world, s.feet().x(), s.feet().y() + 0.2, s.feet().z()), 3, 0.1, 0.1, 0.1, 0);
                });
            }
        }
    }

    /** {@code /games spleef sign}: the sign the admin looks at joins the arena (again: no longer). */
    @Override public void registerSign(Player admin, Course arena) {
        org.bukkit.block.Block target = admin.getTargetBlockExact(6);
        if (!at.esoren.vystormminigames.spleef.JoinSigns.isSign(target)) { say(admin, "spleef.sign.look"); return; }
        String world = target.getWorld().getName();
        Vec pos = new Vec(target.getX(), target.getY(), target.getZ());
        Optional<Course> owner = joinSigns.arenaAt(world, target.getX(), target.getY(), target.getZ());
        if (owner.isPresent() && !owner.get().id().equals(arena.id())) { say(admin, "edit.done", "course", owner.get().name()); return; }
        List<Course.JoinSign> signs = new ArrayList<>(arena.joinSigns());
        var previous = signs.stream().filter(s -> world.equals(s.world()) && pos.equals(s.pos())).findFirst();
        boolean removed = previous.isPresent();
        if (removed) signs.remove(previous.get());
        else {
            var sign = (org.bukkit.block.Sign) target.getState();
            signs.add(new Course.JoinSign(world, pos, List.of(sign.getSide(org.bukkit.block.sign.Side.FRONT).getLines()), sign.isWaxed()));
        }
        try { courses.update(arena.id(), c -> c.joinSigns(signs)); }
        catch (IOException failure) { say(admin, "save-failed"); return; }
        previous.ifPresent(sign -> at.esoren.vystormminigames.spleef.JoinSigns.write(target,
                sign.original().size() == 4 ? sign.original().toArray(String[]::new) : new String[]{"", "", "", ""}, sign.waxed()));
        joinSigns.refresh();
        joinSigns.update();
        say(admin, removed ? "spleef.sign.removed" : "spleef.sign.added", "arena", arena.name(), "pos", (int) pos.x() + " " + (int) pos.y() + " " + (int) pos.z());
    }
    @Override public at.esoren.vystormminigames.spleef.SpleefStats spleefStats() { return spleefStats; }

    @Override public boolean importStats(String id) throws IOException { return statsStore.importLatest(id, spleefStats); }
    @Override public void prepareNewArena(String id) throws IOException { statsStore.archive(id, spleefStats); iceScoreStore.archive(id, iceScores); }

    @Override public at.esoren.vystormminigames.iceball.IceHighscores iceScores() { return iceScores; }
    @Override public void arenaDeleted(String id) throws IOException {
        floorStore.delete(id);
        spleef.floor(id, null);
        statsStore.archive(id, spleefStats);
        iceScoreStore.archive(id, iceScores);
    }

    @Override public void teleportTo(Player player, Course course, Course.Exit point) {
        World world = course.world() == null ? null : plugin.getServer().getWorld(course.world());
        if (world != null) player.teleport(new Location(world, point.feet().x(), point.feet().y(), point.feet().z(), point.yaw(), point.pitch()));
    }

    /** {@code /games spleef floor}: searches the region for the floor, saves the copy and sets the lose height under it. */
    @Override public void previewFloor(Player admin, Course arena) {
        var floor = spleef.floor(arena.id());
        if (floor.isEmpty()) { say(admin, "spleef.no-floor", "arena", arena.name()); return; }
        if (!admin.getWorld().getName().equals(arena.world())) { say(admin, "exit.other-world", "course", arena.name()); return; }
        Vec feet = MoveAdapter.vec(admin.getLocation());
        List<Vystorm.vystorm_core.visual.Point3> points = new ArrayList<>();
        floor.get().layers().stream().sorted(java.util.Comparator.comparingDouble(box -> Math.abs(box.minY() - feet.y())))
                .limit(8).forEach(box -> {
                    double y = box.minY() + 1.05;
                    for (int step = 0; step <= 16; step++) {
                        double x = box.minX() + box.sizeX() * step / 16.0;
                        double z = box.minZ() + box.sizeZ() * step / 16.0;
                        points.add(new Vystorm.vystorm_core.visual.Point3(x, y, box.minZ()));
                        points.add(new Vystorm.vystorm_core.visual.Point3(x, y, box.maxZ() + 1));
                        points.add(new Vystorm.vystorm_core.visual.Point3(box.minX(), y, z));
                        points.add(new Vystorm.vystorm_core.visual.Point3(box.maxX() + 1, y, z));
                    }
                });
        core.particle().visuals().particles(admin, org.bukkit.Particle.END_ROD, points, null);
    }

    private final Set<String> scanning = ConcurrentHashMap.newKeySet();

    @Override public void saveFloor(Player admin, Course arena) {
        if (spleef.busyArena(arena.id()) || scanning.contains(arena.id()) || spleef.stoppable(arena.id())) { say(admin, "spleef.floor.busy", "arena", arena.name()); return; }
        World world = arena.world() == null ? null : plugin.getServer().getWorld(arena.world());
        if (world == null || !GamesCommand.playable(arena)) { say(admin, "spleef.floor.no-region", "arena", arena.name()); return; }
        Vec min = arena.regionMin(), max = arena.regionMax();
        var region = at.esoren.vystormminigames.spleef.FloorTemplate.Box.of((int) Math.floor(min.x()), (int) Math.floor(min.y()), (int) Math.floor(min.z()),
                (int) Math.floor(max.x()), (int) Math.floor(max.y()), (int) Math.floor(max.z()));
        var materials = arena.spleef().materialSet();
        at.esoren.vystormminigames.spleef.FloorTemplate.Scan scan;
        try {
            scan = new at.esoren.vystormminigames.spleef.FloorTemplate.Scan(region, materials, new at.esoren.vystormminigames.spleef.FloorTemplate.BlockReader() {
                @Override public String material(int x, int y, int z) { return world.getBlockAt(x, y, z).getType().name(); }
                @Override public String data(int x, int y, int z) { return world.getBlockAt(x, y, z).getBlockData().getAsString(); }
            });
        } catch (at.esoren.vystormminigames.spleef.FloorTemplate.FloorException refused) {
            say(admin, refused.key(), "arena", arena.name(), "n", refused.value(), "materials", String.join(", ", arena.spleef().floorMaterials()));
            return;
        }
        scanning.add(arena.id());
        // the floor is read on the arena's region thread (Folia; at once on Paper, Purpur and Spigot)
        Location place = new Location(world, (min.x() + max.x()) / 2, (min.y() + max.y()) / 2, (min.z() + max.z()) / 2);
        Runnable step = new Runnable() {
            int ticks;
            @Override public void run() {
                boolean again = false;
                try {
                    if (courses.get(arena.id()).orElse(null) != arena || plugin.getServer().getWorld(arena.world()) != world
                            || !min.equals(arena.regionMin()) || !max.equals(arena.regionMax()) || !materials.equals(arena.spleef().materialSet())) {
                        say(admin, "spleef.floor.no-region", "arena", arena.name());
                        return;
                    }
                    var floor = scan.step(1000);
                    if (floor != null) { finishFloor(admin, arena, floor); return; }
                    if (ticks++ % 20 == 0) bar(admin, "floor-progress", "arena", arena.name(), "n", scan.progress());
                    tasks.regionLater(place, 1, this);
                    again = true;
                } catch (at.esoren.vystormminigames.spleef.FloorTemplate.FloorException refused) {
                    say(admin, refused.key(), "arena", arena.name(), "n", refused.value(), "materials", String.join(", ", materials));
                } catch (RuntimeException outside) {
                    // a block of another region (Folia: an arena larger than one region): the scan cannot read it
                    plugin.getLogger().warning("Floor scan of " + arena.id() + " stopped: " + outside);
                    say(admin, "spleef.floor.no-region", "arena", arena.name());
                } finally {
                    if (!again) {
                        scanning.remove(arena.id());
                        spleef.scanEnded(arena.id());
                    }
                }
            }
        };
        threads.place(place, step);
    }

    private void finishFloor(Player admin, Course arena, at.esoren.vystormminigames.spleef.FloorTemplate floor) {
        try { floorStore.save(arena.id(), floor); }
        catch (IOException failure) { say(admin, "save-failed"); plugin.getLogger().warning("Saving the floor of " + arena.id() + " failed: " + failure); return; }
        var previousFloor = spleef.floor(arena.id());
        boolean manual = arena.manualFloor() || previousFloor.map(old -> arena.floorY() != old.layers().get(old.layers().size() - 1).minY() - 1).orElse(false);
        spleef.floor(arena.id(), floor);
        int lowest = floor.layers().get(floor.layers().size() - 1).minY();
        try { courses.update(arena.id(), c -> { c.floorStale(false); c.manualFloor(manual); if (!manual) c.floorY(lowest - 1); }); }
        catch (IOException failure) { say(admin, "save-failed"); return; }
        say(admin, "spleef.floor.saved", "arena", arena.name(), "n", floor.floorBlocks(), "layers", floor.layers().size(), "y", arena.floorY());

    }

    private Player online(UUID id) { return id == null ? null : plugin.getServer().getPlayer(id); }

    private String arenaName(String id) { return courses.get(id).map(Course::name).orElse(id); }

    private String names(List<UUID> players) {
        List<String> out = new ArrayList<>();
        for (UUID p : players) { OfflinePlayer o = plugin.getServer().getOfflinePlayer(p); out.add(o.getName() == null ? p.toString().substring(0, 8) : o.getName()); }
        return String.join(", ", out);
    }

    /** Messages and Bukkit events for what the round engine did. */
    private void spleefNotice(at.esoren.vystormminigames.spleef.SpleefRounds.Notice notice) {
        String arena = arenaName(notice.arena());
        switch (notice) {
            case at.esoren.vystormminigames.spleef.SpleefRounds.Notice.Queued q -> {
                say(online(q.player()), "waiting-place", "arena", arena, "n", spleef.queue(q.arena()).indexOf(q.player()) + 1, "left", spleef.alive(q.arena()).size());
                if (spleef.voteUseful(q.player())) say(online(q.player()), "vote-hint");
            }
            case at.esoren.vystormminigames.spleef.SpleefRounds.Notice.Unqueued u -> say(online(u.player()), "spleef.unqueued", "arena", arena);
            case at.esoren.vystormminigames.spleef.SpleefRounds.Notice.CountdownStarted c -> {
                for (UUID p : c.queue()) say(online(p), "spleef.countdown-started", "arena", arena, "s", c.seconds());
            }
            case at.esoren.vystormminigames.spleef.SpleefRounds.Notice.Countdown c -> {
                for (UUID p : c.queue()) { Player player = online(p); if (player != null) bar(player, "spleef.countdown-bar", "arena", arena, "s", c.secondsLeft()); }
            }
            case at.esoren.vystormminigames.spleef.SpleefRounds.Notice.CountdownCancelled c -> {
                for (UUID p : c.queue()) say(online(p), "spleef.countdown-cancelled", "arena", arena);
            }
            case at.esoren.vystormminigames.spleef.SpleefRounds.Notice.RoundStarted r -> {
                for (UUID p : r.players()) say(online(p), r.test() ? "spleef.test-started" : "spleef.round-started", "arena", arena, "n", r.players().size());
                boolean ranked = !r.test() && Feature.LEADERBOARDS.on() && courses.get(r.arena()).map(c -> r.players().size() >= c.spleef().statsMinPlayers()).orElse(false);
                for (UUID p : r.players()) say(online(p), ranked ? "counted" : "practice");
                plugin.getServer().getPluginManager().callEvent(new at.esoren.vystormminigames.spleef.RoundEvents.RoundStartedEvent(r.arena(), r.players(), r.test()));
            }
            case at.esoren.vystormminigames.spleef.SpleefRounds.Notice.PlayerOut o -> {
                String name = names(List.of(o.player()));
                say(online(o.player()), "spleef.you-out", "arena", arena, "reason", text(online(o.player()), "spleef.why." + o.why().name().toLowerCase(Locale.ROOT).replace('_', '-')));
                Player spectator = online(o.player());
                if (spectator != null && spleef.watchingNow(o.player())) threads.player(spectator, () -> playerMenu.chatActions(spectator));
                for (UUID p : o.roster()) if (!p.equals(o.player()) && inRound(p, o.arena())) say(online(p), "spleef.out", "name", name, "left", o.left());
            }
            case at.esoren.vystormminigames.spleef.SpleefRounds.Notice.RoundEnded e -> {
                String key = e.test() ? "spleef.test-ended" : switch (e.outcome().kind()) {
                    case WINNER -> "spleef.winner";
                    case DRAW -> "spleef.draw";
                    case VOID -> "spleef.void";
                };
                for (UUID p : e.roster()) if (inRound(p, e.arena())) {
                    say(online(p), key, "arena", arena, "name", names(e.outcome().winners()));
                    say(online(p), e.counts() && Feature.LEADERBOARDS.on() ? "counted" : "practice");
                }
                if (e.counts() && Feature.LEADERBOARDS.on())
                    spleefStats.record(e.arena(), e.roster(), e.outcome(), p -> names(List.of(p)), System.currentTimeMillis());
                plugin.getServer().getPluginManager().callEvent(new at.esoren.vystormminigames.spleef.RoundEvents.RoundEndedEvent(e.arena(), e.outcome().kind(), e.outcome().winners(), e.roster(), e.counts()));
            }
            case at.esoren.vystormminigames.spleef.SpleefRounds.Notice.FloorRestored f -> core.debug().low("Spleef floor of " + f.arena() + " restored.");
        }
    }

    /** The action bar of spleef players: players left and when the floor starts to vanish. */
    private boolean inRound(UUID player, String arena) {
        return spleef.arenaOf(player).filter(arena::equals).isPresent() && !spleef.queue(arena).contains(player);
    }

    private record ArenaBar(String arena, int left, long decay, long rim) {}
    private record SentBar(ArenaBar value, long at) {}
    private Map<UUID, SentBar> lastBars = Map.of();

    private void spleefBars() {
        long now = System.nanoTime();
        Map<UUID, SentBar> visible = new java.util.HashMap<>();
        for (Course course : courses.all()) {
            if (course.mode() != at.esoren.vystormminigames.course.Mode.SPLEEF) continue;
            if (spleef.state(course.id()).orElse(null) != at.esoren.vystormminigames.spleef.SpleefRounds.State.RUNNING) continue;
            int left = spleef.alive(course.id()).size();
            long decay = spleef.secondsToDecay(course.id());
            List<UUID> viewers = new ArrayList<>(spleef.alive(course.id()));
            viewers.addAll(spleef.watching(course.id()));
            for (UUID id : viewers) {
                Player p = online(id);
                long rim = spleef.rimSeconds(id);
                if (p == null || (rim < 0 && quiet(p))) continue;
                ArenaBar value = new ArenaBar(course.name(), left, decay, rim);
                SentBar previous = lastBars.get(id);
                if (previous != null && previous.value().equals(value) && now - previous.at() < 1_900_000_000L) {
                    visible.put(id, previous);
                    continue;
                }
                if (rim >= 0) bar(p, "off-floor-warning", "s", rim);
                else bar(p, decay > 0 ? "spleef.bar" : "spleef.bar-decay", "arena", course.name(), "left", left, "s", decay);
                visible.put(id, new SentBar(value, now));
            }
        }
        lastBars = visible;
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
        if (panels != null) { panels.refreshAll(PlayerMenu.PANEL); panels.refreshAll(CourseMenu.PANEL); }
        if (ringDisplays != null) ringDisplays.sync(all);
        if (spleef != null) {
            for (Course course : all) if (course.mode() == at.esoren.vystormminigames.course.Mode.SPLEEF) roundPort.world(course.id(), course.world());
            spleef.sync(all);
        }
        if (ice != null) ice.sync(all);
    }

    /** Rings players see: elytra courses that are open (switch on), and drafts while an admin edits them. */
    private boolean ringsShown(Course course) {
        if (!Feature.ELYTRA.on()) return false;
        if (course.state() == Course.State.OPEN) return true;
        return course.state() == Course.State.DRAFT;
    }

    /** The runner's next ring: highlighted for them only. */
    private void nextRing(UUID id) {
        runs.run(id).ifPresent(run -> ringDisplays.next(id, run.course(), RunManager.nextGates(run)));
    }

    private void floorEdited(Player player, org.bukkit.block.Block block) {
        if (!player.hasPermission(ADMIN)) return;
        wand.editing(player.getUniqueId()).flatMap(courses::get).ifPresent(course -> {
            if (course.mode() != at.esoren.vystormminigames.course.Mode.SPLEEF || course.floorStale() || spleef.busyArena(course.id())
                    || !block.getWorld().getName().equals(course.world()) || !course.inRegion(new Vec(block.getX(), block.getY(), block.getZ()))) return;
            var floor = spleef.floor(course.id());
            if (floor.isEmpty() || !(floor.get().layers().stream().anyMatch(box -> box.contains(block.getX(), block.getY(), block.getZ()))
                    || course.spleef().materialSet().contains(block.getType().name()))) return;
            try { courses.update(course.id(), c -> c.floorStale(true)); say(player, "floor-stale", "arena", course.name()); }
            catch (IOException failure) { plugin.getLogger().warning("Could not mark arena floor stale: " + failure); }
        });
    }

    private static String blockPos(Vec point) { return (int) point.x() + " " + (int) point.y() + " " + (int) point.z(); }
    private static String dimensions(Vec a, Vec b) {
        return (int) (1 + Math.abs(a.x() - b.x())) + " × " + (int) (1 + Math.abs(a.y() - b.y())) + " × " + (int) (1 + Math.abs(a.z() - b.z()));
    }

    private Optional<String> courseAt(Location location) {
        return core.area().regions().top(location, CourseProtection.REGION_KIND)
                .filter(region -> plugin.getName().equals(region.owner())).map(Region::id);
    }
}
