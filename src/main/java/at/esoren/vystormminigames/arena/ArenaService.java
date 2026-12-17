package at.esoren.vystormminigames.arena;

import Vystorm.vystorm_core.API;
import Vystorm.vystorm_core._coreMethods.eventRegulator.EventStages;
import at.esoren.vystormminigames.Feature;
import at.esoren.vystormminigames.command.ArenaCommands;
import at.esoren.vystormminigames.course.Course;
import at.esoren.vystormminigames.course.Vec;
import at.esoren.vystormminigames.platform.GameServer;
import at.esoren.vystormminigames.run.RunService;
import at.esoren.vystormminigames.session.Sessions;
import at.esoren.vystormminigames.spleef.FloorService;
import at.esoren.vystormminigames.ui.Host;
import java.io.IOException;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Collection;
import java.util.List;
import java.util.Optional;
import org.bukkit.entity.Player;

/** Wires both arena engines and coordinates their clocks, signs and stores. Server thread only.
 * Internal, not API.
 */
public final class ArenaService {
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
    private FloorService floors;
    private final ArenaFeedback feedback;
    private final Sessions sessions;
    private final RunService runners;

    private final GameServer server;
    private final Host host;

    public ArenaService(GameServer server, ArenaFeedback feedback, Sessions sessions, RunService runners) {
        this.server = server;
        this.host = server.host();
        this.feedback = feedback;
        this.sessions = sessions;
        this.runners = runners;
    }

    public void start(Path data, Vystorm.vystorm_core._coreMethods.dataStorage.AtomicFilesInterface files,
                      java.util.function.Supplier<String> iceWeapon) {
        setUpSpleef(data, files);
        setUpIce(data, files, iceWeapon);
    }

    public void register(EventStages stages) {
        spleefListeners = new at.esoren.vystormminigames.spleef.SpleefListeners(server.plugin(), spleef, roundPort, (player, task) -> server.threads().playerLater(player, 1, task));
        spleefListeners.register(stages);
        new at.esoren.vystormminigames.iceball.IceListeners(server.plugin(), ice, icePort, (player, task) -> server.threads().playerLater(player, 1, task)).register(stages);
        joinSigns = new at.esoren.vystormminigames.spleef.JoinSigns(server.plugin(), spleef, host.courses()::all, () -> Feature.JOIN_SIGNS.on() && Feature.SPLEEF.on(),
                (key, args) -> server.lang().plain(server.plugin().getServer().getConsoleSender(), key, args), (p, c) -> ArenaCommands.joinArena(host, p, c));
        joinSigns.onRemoved((course, sign) -> {
            try { host.courses().update(course.id(), c -> c.joinSigns(c.joinSigns().stream().filter(s -> !s.equals(sign)).toList())); }
            catch (IOException failure) { server.plugin().getLogger().warning("Could not remove join sign: " + failure); }
            joinSigns.refresh();
        });
        joinSigns.threads(server.threads());
        joinSigns.register(stages);
    }

    public boolean playBreak(Player player, org.bukkit.block.Block block) {
        return spleefListeners.playBreak(player, block);
    }

    public FloorService floors() { return floors; }

    public void refreshSigns() {
        if (joinSigns != null) { joinSigns.refresh(); joinSigns.update(); }
    }

    public void updateSigns() { joinSigns.update(); }

    public void tick() {
        spleefClock.advance();
        for (String arena : spleef.ticking()) feedback.inArena(arena, () -> spleef.tick(arena));
        iceClock.advance();
        for (String arena : ice.ticking()) feedback.inArena(arena, () -> ice.tick(arena));
    }

    public void reloadStats() {
        statsStore.reload(spleefStats);
        iceScoreStore.reload(iceScores);
    }

    public void flushStats() {
        statsStore.flush(spleefStats);
        iceScoreStore.flush(iceScores);
    }

    public void stop() {
        if (spleef != null) spleef.stopAll();   // void rounds, everyone restored, floors restored at once
        if (ice != null) ice.stopAll();
        if (iceTeams != null) iceTeams.cleanup();
    }

    public void save() {
        if (statsStore != null && spleefStats != null) statsStore.flush(spleefStats);
        if (iceScoreStore != null && iceScores != null) iceScoreStore.flush(iceScores);
    }

    public void sync(Collection<Course> all) {
        if (spleef != null) {
            for (Course course : all) if (course.mode() == at.esoren.vystormminigames.course.Mode.SPLEEF) roundPort.world(course.id(), course.world());
            spleef.sync(all);
        }
        if (ice != null) ice.sync(all);
    }

    private void setUpSpleef(Path data, Vystorm.vystorm_core._coreMethods.dataStorage.AtomicFilesInterface files) {
        floorStore = new at.esoren.vystormminigames.spleef.FloorStore(data, server.plugin().getLogger()::severe, files::write);
        floors = new FloorService(server, floorStore);
        spleefStats = new at.esoren.vystormminigames.spleef.SpleefStats();
        statsStore = new at.esoren.vystormminigames.spleef.StatsStore(data, server.plugin().getLogger()::severe, files::write);
        statsStore.loadInto(spleefStats);
        roundPort = new at.esoren.vystormminigames.spleef.BukkitRoundPort(server.teleports(), server.plugin(), sessions, runners::port, floorStore, id -> spleef.floor(id), Feature.SPLEEF_SPECTATORS::on);
        roundPort.prepare(runners::prepare, (p, c) -> runners.unprepare(p.getUniqueId()));
        roundPort.saveFailed(p -> host.say(p, "save-failed"));
        roundPort.threads(server.threads());
        roundPort.onBeginFailed(id -> spleef.beginFailed(id));
        // game time, not the wall clock: a slowed or lagging server plays the round at the speed its players see
        spleefClock = new at.esoren.vystormminigames.spleef.TickClock();
        spleef = new at.esoren.vystormminigames.spleef.SpleefRounds(spleefClock, roundPort);
        spleef.enabled(Feature.SPLEEF::on);
        spleef.admins(id -> { Player p = server.plugin().getServer().getPlayer(id); return p != null && p.hasPermission(Host.ADMIN); });
        spleef.refusals(id -> {
            if (ice != null && ice.busy(id)) return at.esoren.vystormminigames.spleef.SpleefRounds.JoinResult.IN_OTHER_ARENA;
            if (host.runs().run(id).isPresent() || sessions.active(id)) return at.esoren.vystormminigames.spleef.SpleefRounds.JoinResult.IN_RUN;
            Player p = server.plugin().getServer().getPlayer(id);
            if (p == null) return at.esoren.vystormminigames.spleef.SpleefRounds.JoinResult.BUSY;
            if (p.isDead()) return at.esoren.vystormminigames.spleef.SpleefRounds.JoinResult.DEAD;
            return p.isInsideVehicle() ? at.esoren.vystormminigames.spleef.SpleefRounds.JoinResult.IN_VEHICLE : null;
        });
        spleef.restoreBudget(server.plugin().getConfig().getInt("spleef.restore-blocks-per-tick", 1000));
        spleef.rimHint((id, seconds) -> {
            Player player = server.online(id);
            if (player != null) server.bar(player, "off-floor-warning", "s", seconds);
        });
        spleef.scanning(floors::scanning);
        spleef.notices(feedback::spleefNotice);
        // a restored spleef player stands at the arena's exit point when it has one; everyone else as the run engine says
        sessions.placement((id, saved) -> {
            var placed = roundPort.place(id, saved);
            if (placed == saved && icePort != null) placed = icePort.place(id, saved);
            return placed != saved ? placed : host.runs().placeRestored(id, saved);
        });
    }

    /**
     * Reads the saved floors of every arena (start: also restores floors a crash left broken). On a reload the
     * floor of an arena whose round runs is kept as it is.
     */
    public void loadFloors(boolean reload) {
        for (Course course : host.courses().all()) {
            if (course.mode() != at.esoren.vystormminigames.course.Mode.SPLEEF) continue;
            if (reload && spleef.busyArena(course.id()) && spleef.floor(course.id()).isPresent()) continue;
            spleef.floor(course.id(), floorStore.load(course.id()).orElse(null));
            roundPort.world(course.id(), course.world());
        }
        spleef.sync(host.courses().all());
        for (Course course : host.courses().all())
            if (course.mode() == at.esoren.vystormminigames.course.Mode.SPLEEF && !spleef.busyArena(course.id()) && floorStore.marked(course.id())) {
                server.plugin().getLogger().warning("Spleef arena " + course.id() + ": a round did not end cleanly (server crash?); its floor is restored now.");
                spleef.recover(course.id());
            }
    }

    public at.esoren.vystormminigames.spleef.SpleefRounds spleef() { return spleef; }

    public at.esoren.vystormminigames.iceball.IceRounds ice() { return ice; }

    private void setUpIce(Path data, Vystorm.vystorm_core._coreMethods.dataStorage.AtomicFilesInterface files, java.util.function.Supplier<String> iceWeapon) {
        iceScores = new at.esoren.vystormminigames.iceball.IceHighscores();
        iceScoreStore = new at.esoren.vystormminigames.iceball.IceScoreStore(data, server.plugin().getLogger()::severe, files::write);
        iceScoreStore.loadInto(iceScores);
        iceTeams = new at.esoren.vystormminigames.iceball.IceTeams(server::mainScoreboard);
        iceTeams.cleanup();   // a crash leaves the coloured teams in the world's scoreboard file
        icePort = new at.esoren.vystormminigames.iceball.BukkitIcePort(server.teleports(), server.plugin(), sessions, runners::port, iceTeams,
                () -> at.esoren.vystormminigames.iceball.Weapon.material(iceWeapon.get()));
        icePort.saveFailed(p -> host.say(p, "save-failed"));
        icePort.threads(server.threads());
        iceClock = new at.esoren.vystormminigames.spleef.TickClock();
        ice = new at.esoren.vystormminigames.iceball.IceRounds(iceClock, icePort);
        ice.shareLock(spleef.monitor());   // one monitor for both arena engines: no lock order between them
        ice.enabled(Feature.ICEBALL::on);
        ice.admins(id -> { Player p = server.plugin().getServer().getPlayer(id); return p != null && p.hasPermission(Host.ADMIN); });
        ice.refusals(id -> {
            if (spleef != null && spleef.busy(id)) return at.esoren.vystormminigames.iceball.IceRounds.JoinResult.IN_OTHER_ARENA;
            if (host.runs().run(id).isPresent() || sessions.active(id)) return at.esoren.vystormminigames.iceball.IceRounds.JoinResult.IN_RUN;
            Player p = server.plugin().getServer().getPlayer(id);
            if (p == null) return at.esoren.vystormminigames.iceball.IceRounds.JoinResult.BUSY;
            if (p.isDead()) return at.esoren.vystormminigames.iceball.IceRounds.JoinResult.DEAD;
            return p.isInsideVehicle() ? at.esoren.vystormminigames.iceball.IceRounds.JoinResult.IN_VEHICLE : null;
        });
        ice.notices(feedback::iceNotice);
    }
    /** {@code /games spleef sign}: the sign the admin looks at joins the arena (again: no longer). */
    public void registerSign(Player admin, Course arena) {
        org.bukkit.block.Block target = admin.getTargetBlockExact(6);
        if (!at.esoren.vystormminigames.spleef.JoinSigns.isSign(target)) { host.say(admin, "spleef.sign.look"); return; }
        String world = target.getWorld().getName();
        Vec pos = new Vec(target.getX(), target.getY(), target.getZ());
        Optional<Course> owner = joinSigns.arenaAt(world, target.getX(), target.getY(), target.getZ());
        if (owner.isPresent() && !owner.get().id().equals(arena.id())) { host.say(admin, "edit.done", "course", owner.get().name()); return; }
        List<Course.JoinSign> signs = new ArrayList<>(arena.joinSigns());
        var previous = signs.stream().filter(s -> world.equals(s.world()) && pos.equals(s.pos())).findFirst();
        boolean removed = previous.isPresent();
        if (removed) signs.remove(previous.get());
        else {
            var sign = (org.bukkit.block.Sign) target.getState();
            signs.add(new Course.JoinSign(world, pos, List.of(sign.getSide(org.bukkit.block.sign.Side.FRONT).getLines()), sign.isWaxed()));
        }
        try { host.courses().update(arena.id(), c -> c.joinSigns(signs)); }
        catch (IOException failure) { host.say(admin, "save-failed"); return; }
        previous.ifPresent(sign -> at.esoren.vystormminigames.spleef.JoinSigns.write(target,
                sign.original().size() == 4 ? sign.original().toArray(String[]::new) : new String[]{"", "", "", ""}, sign.waxed()));
        joinSigns.refresh();
        joinSigns.update();
        host.say(admin, removed ? "spleef.sign.removed" : "spleef.sign.added", "arena", arena.name(), "pos", (int) pos.x() + " " + (int) pos.y() + " " + (int) pos.z());
    }
    public at.esoren.vystormminigames.spleef.SpleefStats spleefStats() { return spleefStats; }

    public boolean importStats(String id) throws IOException { return statsStore.importLatest(id, spleefStats); }
    public void prepareNewArena(String id) throws IOException { statsStore.archive(id, spleefStats); iceScoreStore.archive(id, iceScores); }

    public at.esoren.vystormminigames.iceball.IceHighscores iceScores() { return iceScores; }
    public void arenaDeleted(String id) throws IOException {
        floorStore.delete(id);
        spleef.floor(id, null);
        statsStore.archive(id, spleefStats);
        iceScoreStore.archive(id, iceScores);
    }
}
