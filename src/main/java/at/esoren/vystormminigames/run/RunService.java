package at.esoren.vystormminigames.run;

import Vystorm.vystorm_core.API;
import Vystorm.vystorm_core._coreMethods.eventRegulator.EventStage;
import Vystorm.vystorm_core._coreMethods.eventRegulator.EventStages;
import Vystorm.vystorm_core.schedule.TaskGroup;
import at.esoren.vystormminigames.Feature;
import at.esoren.vystormminigames.board.FinishRewards;
import at.esoren.vystormminigames.board.Times;
import at.esoren.vystormminigames.course.Course;
import at.esoren.vystormminigames.course.Gate;
import at.esoren.vystormminigames.course.Rules;
import at.esoren.vystormminigames.course.Vec;
import at.esoren.vystormminigames.elytra.RingDisplays;
import at.esoren.vystormminigames.platform.GameServer;
import at.esoren.vystormminigames.platform.Teleports;
import at.esoren.vystormminigames.rules.ElytraGuard;
import at.esoren.vystormminigames.rules.ElytraListeners;
import at.esoren.vystormminigames.rules.HiddenPlayers;
import at.esoren.vystormminigames.rules.NoPushTeam;
import at.esoren.vystormminigames.rules.RuleGuard;
import at.esoren.vystormminigames.rules.RuleListeners;
import at.esoren.vystormminigames.session.BukkitPlayerPort;
import at.esoren.vystormminigames.session.PlayerPort;
import at.esoren.vystormminigames.session.Sessions;
import at.esoren.vystormminigames.ui.GatePreview;
import at.esoren.vystormminigames.ui.Host;
import java.io.IOException;
import java.util.ArrayList;
import java.util.Collection;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import org.bukkit.Location;
import org.bukkit.OfflinePlayer;
import org.bukkit.World;
import org.bukkit.command.PluginCommand;
import org.bukkit.entity.Player;
import org.bukkit.event.Event;
import org.bukkit.event.player.PlayerJoinEvent;
import org.bukkit.event.player.PlayerQuitEvent;
import org.bukkit.inventory.ItemStack;

/** Connects the run engine to player state, movement, rewards and displays. Server thread only.
 * Internal, not API.
 */
public final class RunService {
    private RuleListeners ruleListeners;
    private ElytraListeners elytraListeners;
    private at.esoren.vystormminigames.elytra.RingDisplays ringDisplays;
    /** Glides that wait for the runner's own teleport to land (Folia teleports asynchronously). */
    private final Map<UUID, Runnable> afterLanding = new ConcurrentHashMap<>();
    private HiddenPlayers hidden;
    private NoPushTeam noPush;
    /** Runners whose course effects and hidden players were applied. */
    private final Set<UUID> prepared = ConcurrentHashMap.newKeySet();
    private final Map<Player, Long> feedbackUntil = java.util.Collections.synchronizedMap(new java.util.WeakHashMap<>());
    private final FinishRewards finishRewards;

    private final GameServer server;
    private final Host host;

    public RunService(GameServer server, FinishRewards finishRewards) {
        this.server = server;
        this.host = server.host();
        this.finishRewards = finishRewards;
    }

    public void configure() {
        host.runs().playerWorld(id -> server.plugin().getServer().getPlayer(id).getWorld().getName());
        host.runs().loadedWorld(world -> world != null && server.plugin().getServer().getWorld(world) != null);
        host.runs().logFailure((message, failure) -> server.plugin().getLogger().log(java.util.logging.Level.WARNING, message, failure));
        host.runs().resetHint((id, reason, checkpoint, penalty) -> {
            Player player = server.online(id);
            if (player != null) {
                server.bar(player, "reset-feedback", "reason", host.text(player, "reset-" + reason), "n", checkpoint, "time", Times.format(penalty));
                feedbackUntil.put(player, System.nanoTime() + 1_500_000_000L);
            }
        });
        host.runs().rearmHint(id -> host.say(server.online(id), "rearm-hint"));
        host.runs().walkRefusal((id, result) -> host.say(server.plugin().getServer().getPlayer(id), result == RunManager.StartResult.FEATURE_OFF
                ? "feature-off" : "start." + result.name().toLowerCase(Locale.ROOT).replace('_', '-')));
        host.runs().events(this::runEvent);
        host.runs().kits(at.esoren.vystormminigames.elytra.CourseItems::kit);
        host.runs().teleporter(this::teleport);
        host.runs().onRunner(server::forRunner);
        host.runs().names(id -> { OfflinePlayer p = server.plugin().getServer().getOfflinePlayer(id); return p.getName() == null ? id.toString().substring(0, 8) : p.getName(); });
        host.runs().admins(id -> { Player p = server.plugin().getServer().getPlayer(id); return p != null && p.hasPermission(Host.ADMIN); });
        host.runs().enabled(mode -> Feature.of(mode).on());
        host.runs().leaderboards(Feature.LEADERBOARDS::on);
        host.runs().refusals(id -> {
            Player p = server.plugin().getServer().getPlayer(id);
            if (p == null) return null;
            if (host.spleef() != null && host.spleef().busy(id)) return RunManager.StartResult.IN_ARENA;
            if (host.ice() != null && host.ice().busy(id)) return RunManager.StartResult.IN_ARENA;
            if (p.isDead()) return RunManager.StartResult.DEAD;
            return p.isInsideVehicle() ? RunManager.StartResult.IN_VEHICLE : null;
        });
    }

    public void register(EventStages stages, Sessions sessions) {
        new MoveAdapter(server.plugin(), host.runs(), sessions, this::port, (player, task) -> server.threads().playerLater(player, 1, task)).register(stages);
        ruleListeners = new RuleListeners(server.core().compat().inventory(), server.plugin(),
                new RuleGuard(this::rulesOf, this::elytraRunner), host.runs(), this::resolveCommand, host::say);
        ruleListeners.arenas(id -> {
            if (!host.spleef().playing(id)) return false;
            host.spleef().out(id, at.esoren.vystormminigames.spleef.SpleefRounds.Why.DEATH);
            return true;
        }, host.spleef()::roundToken);
        ruleListeners.nextTick(task -> server.tasks().later(1, task));
        ruleListeners.nextTickFor((player, task) -> server.threads().playerLater(player, 1, task));
        ruleListeners.register(stages);
        elytraListeners = new ElytraListeners(server.plugin(), new ElytraGuard(this::elytraOf, host.runs()::rulesOf), host.runs(), System::nanoTime);
        elytraListeners.told(p -> host.say(p, "elytra.item-refused"));
        elytraListeners.register(stages);
        host.runs().glider(new RunManager.Glider() {
            @Override public void launch(UUID id, Vec velocity) { glide(id, velocity, true); }
            @Override public void boost(UUID id, Vec velocity) { glide(id, velocity, false); }
        });
        host.runs().looks(id -> { Player p = server.plugin().getServer().getPlayer(id); return p == null ? null : MoveAdapter.vec(p.getLocation().getDirection().toLocation(p.getWorld())); });
    }

    public void registerVisibility(EventStages stages) {
        if (!server.core().tasks().supports(TaskGroup.ServerFeature.SCOREBOARDS))
            server.core().tasks().unsupported(server.plugin(), TaskGroup.ServerFeature.SCOREBOARDS, "The scoreboard team of the course rule \"pushing off\" and of the ice-ball team name colours");
        noPush = new NoPushTeam(server::mainScoreboard, line -> server.core().debug().low(line));
        noPush.cleanup(); // a crash leaves the team (with its entries) in the world's scoreboard file
        hidden = new HiddenPlayers(new HiddenPlayers.View() {
            @Override public void hide(UUID viewer, UUID target) { Player v = server.plugin().getServer().getPlayer(viewer), t = server.plugin().getServer().getPlayer(target); if (v != null && t != null) server.threads().player(v, () -> v.hidePlayer(server.plugin(), t)); }
            @Override public void show(UUID viewer, UUID target) { Player v = server.plugin().getServer().getPlayer(viewer), t = server.plugin().getServer().getPlayer(target); if (v != null && t != null) server.threads().player(v, () -> v.showPlayer(server.plugin(), t)); }
        });
        stages.handle(server.plugin(), PlayerJoinEvent.class, EventStage.OBSERVE, event -> hidden.joined(event.getPlayer().getUniqueId(), onlineIds()));
        stages.handle(server.plugin(), PlayerQuitEvent.class, EventStage.OBSERVE, event -> { prepared.remove(event.getPlayer().getUniqueId()); afterLanding.remove(event.getPlayer().getUniqueId()); hidden.quit(event.getPlayer().getUniqueId()); elytraListeners.forget(event.getPlayer().getUniqueId()); });
    }

    public void startDisplays() {
        // ring displays are not saved with the world: strays only come from a reload without onDisable, which Folia
        // does not have (and where it could not scan every region from here)
        int strays = server.core().tasks().supports(TaskGroup.ServerFeature.MAIN_THREAD) ? at.esoren.vystormminigames.elytra.BukkitDisplayPort.removeStrays() : 0;
        if (strays > 0) server.plugin().getLogger().info(strays + " ring displays of an earlier start removed.");
        ringDisplays = new at.esoren.vystormminigames.elytra.RingDisplays(new at.esoren.vystormminigames.elytra.BukkitDisplayPort(server.plugin(), server.threads()), this::ringsShown);
        ringDisplays.draftViewers(course -> {
            Set<UUID> viewers = new java.util.HashSet<>();
            host.wand().editors().forEach((id, editing) -> {
                Player player = server.online(id);
                if (editing.equals(course.id()) && player != null && player.hasPermission(Host.ADMIN)) viewers.add(id);
            });
            for (Run run : host.runs().runs()) if (run.courseId().equals(course.id())) viewers.add(run.player());
            return viewers;
        });
        ringDisplays.sync(host.courses().all());
        server.tasks().timer(20, 20, () -> ringDisplays.sync(host.courses().all()));
    }

    public void syncDisplays(Collection<Course> all) {
        if (ringDisplays != null) ringDisplays.sync(all);
    }

    public void removeDisplays() {
        if (ringDisplays != null) ringDisplays.removeAll();
    }

    public void showAll() {
        if (hidden != null) hidden.showAll(onlineIds());
    }

    public void cleanupTeam() {
        if (noPush != null) noPush.cleanup();
    }

    public RunManager.StartResult startRun(Player player, Course course, RunManager.StartCause cause) {
        RunManager.StartResult result = host.runs().start(player.getUniqueId(), course, cause);
        if (result.ok()) prepare(player, course);
        if (result == RunManager.StartResult.ARMED && ringDisplays != null) nextRing(player.getUniqueId());
        if (result == RunManager.StartResult.FEATURE_OFF) host.say(player, "feature-off");
        else host.say(player, "start." + result.name().toLowerCase(Locale.ROOT).replace('_', '-'), "course", course.name());
        return result;
    }

    public void nextGate(Player player) {
        host.runs().run(player.getUniqueId()).ifPresent(run -> {
            int index = run.started() ? run.nextGateIndex() : run.course().start().index();
            Gate gate = run.course().gates().get(index);
            server.core().particle().visuals().particles(player, org.bukkit.Particle.END_ROD, GatePreview.outline(gate.shape()), null);
            host.say(player, "gate-location", "n", index, "pos", gate.centre().x() + ", " + gate.centre().y() + ", " + gate.centre().z());
        });
    }
    public boolean pushingApplies(Player viewer) { return noPush == null || noPush.applies(viewer); }
    public PlayerPort port(Player player) {
        if (player == null) throw new IllegalStateException("player is not online");
        UUID id = player.getUniqueId();
        java.util.function.UnaryOperator<ItemStack> riptide = RuleListeners.kitFilter(() -> host.runs().courseFor(id).map(Course::rules).orElse(null));
        return new BukkitPlayerPort(server.teleports(), player, item -> {
            ItemStack out = riptide.apply(item);
            // spears lunge: stripped on elytra courses without movement items
            boolean lunge = host.runs().courseFor(id).map(c -> c.mode() == at.esoren.vystormminigames.course.Mode.ELYTRA && !c.elytra().movementItems()).orElse(false);
            if (lunge && out != null) RuleListeners.stripEnchantment(out, "lunge");
            return out;
        });
    }

    /** Whether a player runs (or is being set up for) an elytra course. */
    private boolean elytraRunner(UUID id) { return host.runs().courseFor(id).map(c -> c.mode() == at.esoren.vystormminigames.course.Mode.ELYTRA).orElse(false); }

    /** The elytra settings of a runner on an elytra course. */
    private Optional<at.esoren.vystormminigames.course.ElytraSettings> elytraOf(UUID id) {
        return host.runs().run(id).map(Run::course).filter(c -> c.mode() == at.esoren.vystormminigames.course.Mode.ELYTRA).map(Course::elytra);
    }

    /**
     * Sets an elytra runner's velocity (blocks per tick); a launch also starts gliding and clears the fall distance,
     * now and once more on the next tick if the glide did not take (a teleport inside an event can undo it).
     */
    private void glide(UUID id, Vec velocity, boolean launch) {
        Player player = server.plugin().getServer().getPlayer(id);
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
        Run run = host.runs().run(id).orElse(null);
        server.threads().playerLater(player, 1, () -> {
            if (!player.isOnline() || host.runs().run(id).orElse(null) != run || run == null || player.isGliding()) return;
            elytraListeners.ownVelocity(id, velocity);
            player.setFallDistance(0f);
            player.setGliding(true);
            player.setVelocity(v);
        });
    }

    private void teleport(UUID id, Vec feet, float yaw, float pitch) {
        Player player = server.plugin().getServer().getPlayer(id);
        if (player == null) return;
        World world = host.runs().courseFor(id).map(Course::world).map(server.plugin().getServer()::getWorld).orElse(null);
        if (world == null) return;
        MoveAdapter.teleportClean(server.teleports(), player, new Location(world, feet.x(), feet.y(), feet.z(), yaw, pitch), () -> {
            Runnable next = afterLanding.remove(id);
            if (next != null) next.run();
        });
    }

    public void prepare(Player player, Course course) {
        if (!prepared.add(player.getUniqueId())) return;
        Rules rules = course.rules();
        ruleListeners.applyFixedEffects(player, rules);
        if (Feature.HIDE_PLAYERS.on() && rules.hidePlayers()) hidden.start(player.getUniqueId(), onlineIds());
        noPush.start(player, rules.pushing());
    }

    public void unprepare(UUID id) {
        hidden.end(id, onlineIds());
        noPush.end(server.plugin().getServer().getPlayer(id));
        prepared.remove(id);
    }

    private List<UUID> onlineIds() {
        List<UUID> ids = new ArrayList<>();
        for (Player player : server.plugin().getServer().getOnlinePlayers()) ids.add(player.getUniqueId());
        return ids;
    }

    /** Every run event goes to Bukkit first (other plugins may veto a start), then to the player. */
    private void runEvent(Event event) {
        server.plugin().getServer().getPluginManager().callEvent(event);
        if (!(event instanceof RunEvents.Base base)) return;
        Player player = server.plugin().getServer().getPlayer(base.playerId());
        String name = host.courses().get(base.courseId()).map(Course::name).orElse(base.courseId());
        switch (event) {
            case RunEvents.RunStartedEvent started -> {
                nextRing(base.playerId());
                if (player != null) host.courses().get(base.courseId()).ifPresent(c -> prepare(player, c));
                host.say(player, started.restarted() ? "run-restarted" : "run.started", "course", name);
            }
            case RunEvents.RingMissedEvent missed -> host.say(player, host.runs().run(base.playerId()).map(run -> run.course().mode() == at.esoren.vystormminigames.course.Mode.ELYTRA).orElse(false) ? "run.ring-missed" : "checkpoint-missed", "n", missed.expectedIndex());
            case RunEvents.CheckpointEvent checkpoint -> {
                nextRing(base.playerId());
                if (player != null) {
                    server.bar(player, "run.checkpoint", "n", checkpoint.gateIndex(), "time", Times.format(checkpoint.splitMillis()));
                    feedbackUntil.put(player, System.nanoTime() + 1_000_000_000L);
                }
            }
            case RunEvents.RunFinishedEvent finished -> {
                unprepare(base.playerId());
                ringDisplays.endRun(base.playerId());
                host.say(player, finished.practice() ? "practice-finish" : finished.rank() > 0 ? "run.finish" : "run.finish-unranked", "course", name, "time", Times.format(finished.millis()),
                        "resets", finished.resets(), "rank", finished.rank());
                if (finished.personalBest() && !finished.firstFinish()) host.say(player, "run.new-best");
                if (!finished.practice()) finishCommands(finished, player);
            }
            case RunEvents.RunAbortedEvent aborted -> {
                unprepare(base.playerId());
                ringDisplays.endRun(base.playerId());
                if (aborted.reason() != RunManager.AbortReason.QUIT)
                    host.say(player, "run.aborted", "reason", player == null ? "" : host.text(player, "reason." + aborted.reason().name().toLowerCase(Locale.ROOT).replace('_', '-'), "course", name));
            }
            default -> { }
        }
    }

    private void finishCommands(RunEvents.RunFinishedEvent finished, Player player) {
        Optional<Course> course = host.courses().get(finished.courseId());
        if (course.isEmpty() || player == null) return;
        Rules rules = course.get().rules();
        var previous = host.boards().best(finished.courseId(), finished.playerId());
        boolean known = finished.rank() > 0 ? !finished.firstFinish() : previous.isPresent();
        boolean improved = finished.rank() > 0 ? finished.personalBest() : previous.isEmpty() || finished.millis() < previous.get().millis();
        long reservation = System.currentTimeMillis();
        try {
            if (!finishRewards.record(finished.playerId(), finished.courseId(), course.get().layoutVersion(), finished.millis(),
                    reservation, known, improved, rules, Feature.FINISH_COMMANDS.on())) return;
        } catch (IOException failure) {
            server.plugin().getLogger().log(java.util.logging.Level.SEVERE, "Could not persist reward eligibility for " + finished.playerId(), failure);
            return;
        }
        // console commands run where the console may (main thread; Folia: the global region, a moment later)
        List<java.util.concurrent.CompletableFuture<Boolean>> sent = new ArrayList<>();
        for (String command : rules.finishCommands()) {
            String line = command.replace("{player}", player.getName()).replaceFirst("^/", "");
            java.util.function.Consumer<Throwable> failed = failure -> server.plugin().getLogger().warning("Finish command of " + finished.courseId() + " failed: " + line + " ("
                    + (failure instanceof java.util.concurrent.CompletionException && failure.getCause() != null ? failure.getCause() : failure) + ")");
            try { sent.add(server.tasks().console(line).exceptionally(failure -> { failed.accept(failure); return false; })); }
            catch (RuntimeException failure) { failed.accept(failure); }
        }
        if (rules.finishMode() == Rules.FinishCommands.EVERY)
            java.util.concurrent.CompletableFuture.allOf(sent.toArray(java.util.concurrent.CompletableFuture[]::new)).whenComplete((done, failure) -> {
                if (sent.stream().anyMatch(answer -> Boolean.TRUE.equals(answer.getNow(false)))) return;
                try { finishRewards.releaseFailedPayout(finished.playerId(), finished.courseId(), reservation); }
                catch (IOException failed) { server.plugin().getLogger().warning("Could not release failed payout: " + failed); }
            });
    }

    public void actionBars() {
        long now = host.runs().now();
        for (Run run : host.runs().runs()) {
            Player player = server.plugin().getServer().getPlayer(run.player());
            if (player != null) server.threads().player(player, () -> actionBar(run, player, now));
        }
    }

    /** One runner's action bar, on his thread. */
    private void actionBar(Run run, Player player, long now) {
        {
            java.util.OptionalLong split = run.splitDelta(now);
            int limit = run.course().rules().timeLimitSeconds();
            if (run.boundarySeconds(now) >= 0)
                server.bar(player, "boundary-warning", "course", run.course().name(), "s", run.boundarySeconds(now));
            else if (server.quiet(player) || feedbackUntil.getOrDefault(player, 0L) > now) return;
            else if (run.started() && limit > 0 && (split.isEmpty() || (now - run.startNanos()) / 1_000_000_000L >= limit - 5))
                server.bar(player, "limit-warning", "time", Times.format(run.elapsedMillis(now)), "limit", Times.format(limit * 1000L),
                        "s", Math.max(0, limit - (now - run.startNanos()) / 1_000_000_000L));
            else if (run.started() && split.isPresent())
                server.bar(player, split.getAsLong() < 0 ? "run.split-ahead" : "run.split-behind", "time", Times.format(run.elapsedMillis(now)),
                        "n", run.splitGate(), "split", Times.delta(split.getAsLong()));
            else if (run.started()) server.bar(player, "run.timer", "time", Times.format(run.elapsedMillis(now)), "course", run.course().name(), "resets", run.resets());
            else server.bar(player, "run.armed-bar", "course", run.course().name());
        }
    }

    /** The real label of a typed command: Core's own trees, then plugin commands, else as typed. */
    private String resolveCommand(String typed) {
        try {
            var found = server.core().command().find(typed);
            if (found.isPresent()) return found.get().label();
        } catch (RuntimeException | LinkageError ignored) { /* older or replaced command manager */ }
        PluginCommand command = server.plugin().getServer().getPluginCommand(typed);
        return command == null ? typed : command.getName();
    }

    /** The rules a player plays under: a runner's course, or the arena of an alive spleef player. */
    private Optional<Rules> rulesOf(UUID id) {
        Optional<Rules> run = host.runs().rulesOf(id);
        return run.isPresent() || host.spleef() == null ? run : host.spleef().rulesOf(id);
    }

    /** Rings players see: elytra courses that are open (switch on), and drafts while an admin edits them. */
    private boolean ringsShown(Course course) {
        if (!Feature.ELYTRA.on()) return false;
        if (course.state() == Course.State.OPEN) return true;
        return course.state() == Course.State.DRAFT;
    }

    /** The runner's next ring: highlighted for them only. */
    private void nextRing(UUID id) {
        host.runs().run(id).ifPresent(run -> ringDisplays.next(id, run.course(), RunManager.nextGates(run)));
    }
}
