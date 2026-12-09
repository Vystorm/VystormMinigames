package at.esoren.vystormminigames.ui;

import Vystorm.vystorm_core.commands.Arg;
import Vystorm.vystorm_core.commands.CommandSpec;
import at.esoren.vystormminigames.Feature;
import at.esoren.vystormminigames.board.Leaderboards;
import at.esoren.vystormminigames.board.Times;
import at.esoren.vystormminigames.course.Course;
import at.esoren.vystormminigames.course.Gate;
import at.esoren.vystormminigames.course.Mode;
import at.esoren.vystormminigames.course.Vec;
import at.esoren.vystormminigames.run.MoveAdapter;
import at.esoren.vystormminigames.run.RunManager;
import java.io.IOException;
import java.util.List;
import java.util.Locale;
import java.util.Optional;
import org.bukkit.Location;
import org.bukkit.command.CommandSender;
import org.bukkit.entity.Player;

/**
 * {@code /games} through Core's command manager. Every subcommand is listed only while its own switch is on
 * ({@code visibleWhen}); when it is typed anyway its handler answers {@code feature-off}. Admin subcommands need
 * {@code vystormminigames.admin}. Server thread.
 */
public final class GamesCommand {
    private final Host host;
    private final java.util.Map<CommandSender, Course> pendingDeletes = new java.util.WeakHashMap<>();

    public GamesCommand(Host host) { this.host = host; }

    private boolean off(CommandSender sender, Feature feature) {
        if (host.on(feature)) return false;
        host.say(sender, "feature-off");
        return true;
    }

    /** The shared commands: off only when every playable mode is off. */
    private boolean allOff(CommandSender sender) {
        if (host.anyMode()) return false;
        host.say(sender, "feature-off");
        return true;
    }

    /** A course by id; unknown or of a mode whose switch is off: told and empty. */
    private Optional<Course> course(CommandSender sender, String id) {
        Optional<Course> course = host.courses().get(id == null ? null : id.toLowerCase(Locale.ROOT));
        if (course.isEmpty()) { host.say(sender, "unknown-course", "course", id); return course; }
        if (off(sender, Feature.of(course.get().mode()))) return Optional.empty();
        return course;
    }

    private void save(CommandSender sender, IOException failure) {
        host.say(sender, "save-failed");
        org.bukkit.Bukkit.getLogger().warning("[VystormMinigames] Saving a course failed: " + failure.getMessage());
    }

    // ------------------------------------------------------------------ players

    public void menu(Player player) {
        if (!player.hasPermission(Host.PLAY)) { host.say(player, "qol.denied"); return; }
        if (allOff(player)) return;
        host.openPlayerMenu(player);
    }

    public void play(Player player, String id) {
        if (allOff(player)) return;
        course(player, id).ifPresent(course -> {
            if (course.mode() == Mode.SPLEEF) join(player, course);
            else if (course.mode() == Mode.ICEBALL) joinIce(host, player, course);
            else host.startRun(player, course, RunManager.StartCause.COMMAND);
        });
    }

    public void leave(Player player) {
        at.esoren.vystormminigames.iceball.IceRounds ice = host.ice();
        if (ice != null && ice.busy(player.getUniqueId())) {
            String arena = ice.arenaOf(player.getUniqueId()).flatMap(id -> host.courses().editable(id)).map(Course::name).orElse("");
            ice.leave(player.getUniqueId());
            host.say(player, "spleef.left", "arena", arena);
            return;
        }
        at.esoren.vystormminigames.spleef.SpleefRounds spleef = host.spleef();
        if (spleef != null && spleef.busy(player.getUniqueId())) {
            String arena = spleef.arenaOf(player.getUniqueId()).flatMap(id -> host.courses().editable(id)).map(Course::name).orElse("");
            boolean queued = spleef.arenaOf(player.getUniqueId()).map(id -> spleef.queue(id).contains(player.getUniqueId())).orElse(false);
            spleef.leave(player.getUniqueId());
            if (!queued) host.say(player, "spleef.left", "arena", arena);   // the queue answers with its own line
            return;
        }
        if (host.runs().run(player.getUniqueId()).isEmpty()) { if (!allOff(player)) host.say(player, "leave.none"); return; }
        host.runs().abort(player.getUniqueId(), RunManager.AbortReason.LEFT);
    }

    // ------------------------------------------------------------------ spleef

    /** Language key of a join result: {@code spleef.join.<kebab>}. */
    static String joinKey(at.esoren.vystormminigames.spleef.SpleefRounds.JoinResult result) {
        return "spleef.join." + result.name().toLowerCase(Locale.ROOT).replace('_', '-');
    }

    /** Joins an arena's queue; refusals are told here, the queue line comes from the round engine. */
    public void join(Player player, Course arena) { joinArena(host, player, arena); }

    /** The same for menus and signs. */
    public static at.esoren.vystormminigames.spleef.SpleefRounds.JoinResult joinArena(Host host, Player player, Course arena) {
        at.esoren.vystormminigames.spleef.SpleefRounds spleef = host.spleef();
        if (spleef == null || !host.on(Feature.SPLEEF)) { host.say(player, "feature-off"); return at.esoren.vystormminigames.spleef.SpleefRounds.JoinResult.FEATURE_OFF; }
        at.esoren.vystormminigames.spleef.SpleefRounds.JoinResult result = spleef.join(player.getUniqueId(), arena);
        if (!result.ok()) host.say(player, joinKey(result), "arena", arena.name());
        return result;
    }

    public void join(Player player, String id) {
        course(player, id).ifPresent(course -> {
            if (course.mode() == Mode.ICEBALL) { joinIce(host, player, course); return; }
            if (off(player, Feature.SPLEEF)) return;
            if (course.mode() != Mode.SPLEEF) { host.say(player, "spleef.not-an-arena", "course", course.name()); return; }
            join(player, course);
        });
    }

    /** {@code /games start}: a vote to start the round of the arena the player waits for. */
    public void vote(Player player) {
        at.esoren.vystormminigames.spleef.SpleefRounds spleef = host.spleef();
        if (spleef == null || off(player, Feature.SPLEEF)) return;
        at.esoren.vystormminigames.spleef.SpleefRounds.VoteResult result = spleef.vote(player.getUniqueId());
        int needed = spleef.arenaOf(player.getUniqueId()).map(spleef::votesNeeded).orElse(0);
        if (result == at.esoren.vystormminigames.spleef.SpleefRounds.VoteResult.STARTING)
            host.say(player, "spleef.countdown-started", "arena", spleef.arenaOf(player.getUniqueId()).orElse(""),
                    "s", spleef.arenaOf(player.getUniqueId()).map(spleef::countdownLeft).orElse(0));
        else host.say(player, "spleef.vote." + result.name().toLowerCase(Locale.ROOT).replace('_', '-'), "n", needed);
    }

    /** The arena the admin edits (told and empty when it is not a spleef arena). */
    private Optional<Course> editedArena(Player player) {
        if (off(player, Feature.SPLEEF)) return Optional.empty();
        Optional<Course> course = edited(player);
        if (course.isPresent() && course.get().mode() != Mode.SPLEEF) { host.say(player, "spleef.not-an-arena", "course", course.get().name()); return Optional.empty(); }
        return course;
    }

    /** {@code /games spleef floor}: the floor of the arena the admin edits is searched in its region and saved. */
    public void spleefFloor(Player player) { editedArena(player).ifPresent(course -> host.saveFloor(player, course)); }

    /** {@code /games spleef spawn add}: a spawn point where the admin stands, looking where the admin looks. */
    public void spawnAdd(Player player) {
        editedArena(player).ifPresent(course -> {
            Location here = player.getLocation();
            if (course.world() != null && here.getWorld() != null && !course.world().equals(here.getWorld().getName())) { host.say(player, "exit.other-world", "course", course.name()); return; }
            Vec feet = MoveAdapter.vec(here);
            if (!course.inRegion(feet)) { host.say(player, "spleef.spawn.outside", "arena", course.name()); return; }
            List<Course.Exit> spawns = new java.util.ArrayList<>(course.spawns());
            spawns.add(new Course.Exit(feet, here.getYaw(), here.getPitch()));
            try { host.courses().update(course.id(), c -> c.spawns(spawns)); }
            catch (IOException failure) { save(player, failure); return; }
            host.say(player, "spleef.spawn.added", "n", spawns.size(), "pos", pos(feet));
        });
    }

    /** {@code /games spleef spawn remove <n>} (1-based, as listed in the menu). */
    public void spawnRemove(Player player, int n) {
        editedArena(player).ifPresent(course -> {
            if (n < 1 || n > course.spawns().size()) { host.say(player, "spleef.spawn.no-such", "n", n); return; }
            List<Course.Exit> spawns = new java.util.ArrayList<>(course.spawns());
            spawns.remove(n - 1);
            try { host.courses().update(course.id(), c -> c.spawns(spawns)); }
            catch (IOException failure) { save(player, failure); return; }
            host.say(player, "spleef.spawn.removed", "n", n);
        });
    }

    public void spawnClear(Player player) {
        editedArena(player).ifPresent(course -> {
            try { host.courses().update(course.id(), c -> c.spawns(List.of())); }
            catch (IOException failure) { save(player, failure); return; }
            host.say(player, "spleef.spawn.cleared", "arena", course.name());
        });
    }

    /** {@code /games spleef sign}: the sign the admin looks at joins the arena the admin edits. */
    public void sign(Player player) {
        if (off(player, Feature.JOIN_SIGNS)) return;
        editedArena(player).ifPresent(course -> host.registerSign(player, course));
    }

    // ------------------------------------------------------------------ ice-ball arenas

    /** Language key of an ice-ball join result: {@code iceball.join.<kebab>}. */
    static String iceJoinKey(at.esoren.vystormminigames.iceball.IceRounds.JoinResult result) {
        return "iceball.join." + result.name().toLowerCase(Locale.ROOT).replace('_', '-');
    }

    /** Joins an ice-ball arena (the player is put into the arena at once); refusals are told here. */
    public static at.esoren.vystormminigames.iceball.IceRounds.JoinResult joinIce(Host host, Player player, Course arena) {
        at.esoren.vystormminigames.iceball.IceRounds ice = host.ice();
        if (ice == null || !host.on(Feature.ICEBALL)) { host.say(player, "feature-off"); return at.esoren.vystormminigames.iceball.IceRounds.JoinResult.FEATURE_OFF; }
        at.esoren.vystormminigames.iceball.IceRounds.JoinResult result = ice.join(player.getUniqueId(), arena);
        if (!result.ok()) host.say(player, iceJoinKey(result), "arena", arena.name(), "s", ice.secondsLeft(arena.id()));
        return result;
    }

    /** An admin's test round alone in an ice-ball arena (also a draft). */
    public static void testIce(Host host, Player player, Course arena) {
        at.esoren.vystormminigames.iceball.IceRounds ice = host.ice();
        if (ice == null || !host.on(Feature.ICEBALL)) { host.say(player, "feature-off"); return; }
        at.esoren.vystormminigames.iceball.IceRounds.JoinResult result = ice.testRound(player.getUniqueId(), arena);
        if (!result.ok()) host.say(player, iceJoinKey(result), "arena", arena.name(), "s", ice.secondsLeft(arena.id()));
    }

    /** The ice-ball arena the admin edits (told and empty when it is none). */
    private Optional<Course> editedIce(Player player) {
        if (off(player, Feature.ICEBALL)) return Optional.empty();
        Optional<Course> course = edited(player);
        if (course.isPresent() && course.get().mode() != Mode.ICEBALL) { host.say(player, "iceball.not-an-arena", "course", course.get().name()); return Optional.empty(); }
        return course;
    }

    /** A spot where the admin stands, inside the arena; null (told) when outside. */
    private Course.Spot spotHere(Player player, Course course, Integer team) {
        Location here = player.getLocation();
        if (course.world() != null && here.getWorld() != null && !course.world().equals(here.getWorld().getName())) { host.say(player, "exit.other-world", "course", course.name()); return null; }
        Vec feet = MoveAdapter.vec(here);
        if (!course.inRegion(feet)) { host.say(player, "spleef.spawn.outside", "arena", course.name()); return null; }
        return new Course.Spot(feet, here.getYaw(), here.getPitch(), team == null ? 0 : team);
    }

    /** {@code /games iceball spawn|refill add [team]}: a spawn or refill point where the admin stands. */
    public void iceAdd(Player player, boolean refill, Integer team) {
        editedIce(player).ifPresent(course -> {
            Course.Spot spot = spotHere(player, course, team);
            if (spot == null) return;
            List<Course.Spot> list = new java.util.ArrayList<>(refill ? course.refills() : course.iceSpawns());
            list.add(spot);
            try { host.courses().update(course.id(), c -> { if (refill) c.refills(list); else c.iceSpawns(list); }); }
            catch (IOException failure) { save(player, failure); return; }
            host.say(player, refill ? "iceball.refill.added" : "iceball.spawn.added", "n", list.size(), "pos", pos(spot.feet()), "team", spot.team());
        });
    }

    /** {@code /games iceball spawn|refill remove <n>} (1-based). */
    public void iceRemove(Player player, boolean refill, int n) {
        editedIce(player).ifPresent(course -> {
            List<Course.Spot> list = new java.util.ArrayList<>(refill ? course.refills() : course.iceSpawns());
            if (n < 1 || n > list.size()) { host.say(player, "spleef.spawn.no-such", "n", n); return; }
            list.remove(n - 1);
            try { host.courses().update(course.id(), c -> { if (refill) c.refills(list); else c.iceSpawns(list); }); }
            catch (IOException failure) { save(player, failure); return; }
            host.say(player, refill ? "iceball.refill.removed" : "spleef.spawn.removed", "n", n);
        });
    }

    public void iceClear(Player player, boolean refill) {
        editedIce(player).ifPresent(course -> {
            try { host.courses().update(course.id(), c -> { if (refill) c.refills(List.of()); else c.iceSpawns(List.of()); }); }
            catch (IOException failure) { save(player, failure); return; }
            host.say(player, refill ? "iceball.refill.cleared" : "spleef.spawn.cleared", "arena", course.name());
        });
    }

    /** {@code /games iceball mode <elimination|highscore>}: the kind of round of the arena the admin edits (from the next round on). */
    public void iceMode(Player player, String mode) {
        editedIce(player).ifPresent(course -> {
            at.esoren.vystormminigames.course.IceSettings.Play play;
            try { play = at.esoren.vystormminigames.course.IceSettings.Play.of(mode); }
            catch (IllegalArgumentException unknown) { host.say(player, "iceball.mode.unknown", "mode", mode); return; }
            try { host.courses().update(course.id(), c -> c.ice(c.ice().with("mode", play))); }
            catch (IOException failure) { save(player, failure); return; }
            host.say(player, "iceball.mode.set", "arena", course.name(), "mode", host.text(player, "iceball-rules.mode.values." + play.key()));
        });
    }

    /** {@code /games iceball stop <arena>}: ends the round now (void; everyone gets their things back). */
    public void stopIce(CommandSender sender, String id) {
        at.esoren.vystormminigames.iceball.IceRounds ice = host.ice();
        if (ice == null || off(sender, Feature.ICEBALL)) return;
        course(sender, id).ifPresent(course -> {
            if (course.mode() != Mode.ICEBALL) { host.say(sender, "iceball.not-an-arena", "course", course.name()); return; }
            ice.stop(course.id());
            host.say(sender, "spleef.stopped", "arena", course.name());
        });
    }

    /** {@code /games spleef stop <arena>}: ends the arena's round now (void; everyone gets their things back). */
    public void stopRound(CommandSender sender, String id) {
        at.esoren.vystormminigames.spleef.SpleefRounds spleef = host.spleef();
        if (spleef == null || off(sender, Feature.SPLEEF)) return;
        course(sender, id).ifPresent(course -> {
            if (course.mode() != Mode.SPLEEF) { host.say(sender, "spleef.not-an-arena", "course", course.name()); return; }
            spleef.stop(course.id());
            host.say(sender, "spleef.stopped", "arena", course.name());
        });
    }

    public void stopActiveRound(Player player, Course arena) {
        if (!player.hasPermission(Host.ADMIN)) { host.say(player, "qol.denied"); return; }
        if (arena.mode() == Mode.ICEBALL) {
            if (host.courses().get(arena.id()).orElse(null) != arena || host.ice() == null || !host.ice().stoppable(arena.id())) { host.say(player, "qol.idle"); return; }
            stopIce(player, arena.id());
            return;
        }
        if (host.courses().get(arena.id()).orElse(null) != arena || host.spleef() == null || !host.spleef().stoppable(arena.id())) {
            host.say(player, "qol.idle");
            return;
        }
        stopRound(player, arena.id());
    }

    public void reset(Player player) {
        if (allOff(player)) return;
        if (host.runs().run(player.getUniqueId()).isEmpty()) { host.say(player, "leave.none"); return; }
        host.runs().reset(player.getUniqueId());
    }

    public void top(CommandSender sender, String id) {
        if (off(sender, Feature.LEADERBOARDS)) return;
        course(sender, id).ifPresent(course -> ranking(course, (key, args) -> host.say(sender, key, args)));
    }

    @FunctionalInterface interface RankingLine { void add(String key, Object... args); }

    /** The same top ten and localized messages for the command and both menu presentations. */
    void ranking(Course course, RankingLine out) {
        var scores = host.iceScores();
        if (course.mode() == Mode.ICEBALL && course.ice().highscore() && scores != null) {
            // highscore arenas: the best scores of all time, then this week
            var all = scores.top(course.id(), 10, false);
            out.add("iceball.top.header", "arena", course.name());
            if (all.isEmpty()) out.add("iceball.top.empty");
            for (int i = 0; i < all.size(); i++) out.add("iceball.top.line", "rank", i + 1, "name", all.get(i).name(), "score", all.get(i).score());
            var week = scores.top(course.id(), 5, true);
            out.add("iceball.top.week-header");
            if (week.isEmpty()) out.add("iceball.top.empty");
            for (int i = 0; i < week.size(); i++) out.add("iceball.top.line", "rank", i + 1, "name", week.get(i).name(), "score", week.get(i).score());
            return;
        }
        if (course.mode().arena()) {
            var stats = host.spleefStats();
            List<at.esoren.vystormminigames.spleef.SpleefStats.Line> top = stats == null ? List.of() : stats.top(course.id(), 10);
            out.add("spleef.top.header", "arena", course.name());
            if (top.isEmpty()) out.add("spleef.top.empty");
            for (int i = 0; i < top.size(); i++)
                out.add("spleef.top.line", "rank", i + 1, "name", top.get(i).name(), "wins", top.get(i).wins(), "rounds", top.get(i).rounds());
        } else {
            List<Leaderboards.Entry> top = host.boards().top(course.id(), 10);
            out.add("top.header", "course", course.name());
            if (top.isEmpty()) out.add("top.empty");
            for (int i = 0; i < top.size(); i++)
                out.add("top.line", "rank", i + 1, "name", top.get(i).name(), "time", Times.format(top.get(i).millis()));
        }
    }

    // ------------------------------------------------------------------ admins

    public void create(CommandSender sender, String id, String mode, String world) { create(sender, id, mode, world, null); }

    public void create(CommandSender sender, String id, String mode, String world, String preset) {
        if (allOff(sender)) return;
        if (!Course.validId(id)) { host.say(sender, "create.bad-id"); return; }
        Mode m;
        try { m = Mode.valueOf(mode.toUpperCase(Locale.ROOT)); } catch (IllegalArgumentException | NullPointerException bad) { host.say(sender, "create.mode-unavailable"); return; }
        if (!RunManager.playable(m) && !m.arena()) { host.say(sender, "create.mode-unavailable"); return; }
        if (off(sender, Feature.of(m))) return;
        if (host.courses().exists(id)) { host.say(sender, "create.exists", "course", id); return; }
        Course course = new Course(id, id, m, world, Vec.ZERO, Vec.ZERO, -64);
        course.rules(course.rules().with("restartOnStart", false));
        if (m == Mode.ELYTRA) course.rules(at.esoren.vystormminigames.course.Rules.elytraCourse().with("restartOnStart", false));
        if (m == Mode.SPLEEF) course.rules(at.esoren.vystormminigames.course.Rules.spleefArena());
        if (preset != null) {
            Course source = host.courses().get(preset).orElse(null);
            if (source == null || source.mode() != m) { host.say(sender, "preset-invalid"); return; }
            course.rules(source.rules());
            course.elytra(source.elytra());
            course.spleef(source.spleef());
            course.ice(source.ice());
        }
        try { if (m.arena()) host.prepareNewArena(id); host.courses().add(course); }
        catch (IOException failure) { save(sender, failure); return; }
        if (sender instanceof Player player) host.wand().edit(player.getUniqueId(), id);
        host.say(sender, m == Mode.SPLEEF ? "spleef.created" : m == Mode.ICEBALL ? "iceball.created" : "create.done", "course", id);
    }

    public void edit(Player player, String id) {
        if (allOff(player)) return;
        course(player, id).ifPresent(course -> {
            host.wand().edit(player.getUniqueId(), course.id());
            host.say(player, "edit.done", "course", course.name());
            host.openCourseMenu(player, course);
        });
    }

    public void wand(Player player) {
        if (allOff(player)) return;
        host.say(player, host.giveWand(player) ? "wand.given" : "wand-full");
    }

    private Optional<Course> edited(Player player) {
        Optional<Course> course = host.wand().editing(player.getUniqueId()).flatMap(id -> host.courses().editable(id));
        if (course.isEmpty()) { host.say(player, "edit.none"); return course; }
        if (off(player, Feature.of(course.get().mode()))) return Optional.empty();
        return course;
    }

    private boolean inCourseWorld(Player player, Course course, Location location) {
        if (location.getWorld() != null && course.world().equals(location.getWorld().getName())) return true;
        host.say(player, "exit.other-world", "course", course.name());
        return false;
    }

    public void gateAdd(Player player, String kind, String shape, Double a, Double b) {
        gateAdd(player, kind, shape, a, b, null);
    }

    private void gateAdd(Player player, String kind, String shape, Double a, Double b, Integer before) {
        if (allOff(player)) return;
        edited(player).ifPresent(course -> {
            Gate.Kind k = Gate.Kind.valueOf(kind.toUpperCase(Locale.ROOT));
            SetupWand.ShapeSpec spec = shape == null ? null
                    : new SetupWand.ShapeSpec(SetupWand.ShapeKind.valueOf(shape.toUpperCase(Locale.ROOT)), a == null ? 0 : a, b == null ? 0 : b);
            Location at = player.getLocation();
            if (!inCourseWorld(player, course, at)) return;
            SetupWand.AddResult result = SetupWand.addGate(course, k, spec, MoveAdapter.vec(at), at.getYaw(), at.getPitch(), before);
            if (!result.ok()) { host.say(player, result.refusal(), result.args()); return; }
            try { host.courses().update(course.id(), c -> c.gates(result.gates())); }
            catch (IOException failure) { save(player, failure); return; }
            host.say(player, "gate.added", "kind", host.text(player, "kind." + kind.toLowerCase(Locale.ROOT)), "n", before != null ? before : k == Gate.Kind.CHECKPOINT && course.finish() != null ? result.gates().size() - 2 : result.gates().size() - 1);
            ringEdited(player, course.id());
        });
    }

    public void gateRemove(Player player, int n) {
        if (allOff(player)) return;
        edited(player).ifPresent(course -> {
            if (n < 0 || n >= course.gates().size()) { host.say(player, "gate.no-such", "n", n); return; }
            try { host.courses().update(course.id(), c -> c.gates(SetupWand.removeGate(c.gates(), n))); }
            catch (IOException failure) { save(player, failure); return; }
            host.say(player, "gate.removed", "n", n);
            ringEdited(player, course.id());
        });
    }

    /** {@code /games ring boost <n> <kind> [strength]} on the elytra course the admin edits. */
    public void ringBoost(Player player, int n, String kind, Double strength) {
        if (allOff(player)) return;
        edited(player).ifPresent(course -> {
            if (course.mode() != Mode.ELYTRA) { host.say(player, "ring.not-elytra"); return; }
            if (n < 0 || n >= course.gates().size()) { host.say(player, "gate.no-such", "n", n); return; }
            if (!(course.gates().get(n).shape() instanceof at.esoren.vystormminigames.course.GateShape.Ring)) { host.say(player, "ring.not-a-ring", "n", n); return; }
            at.esoren.vystormminigames.course.Boost boost = new at.esoren.vystormminigames.course.Boost(
                    at.esoren.vystormminigames.course.Boost.Kind.valueOf(kind.toUpperCase(Locale.ROOT)), strength == null ? at.esoren.vystormminigames.course.Boost.DEFAULT.strength() : strength);
            try {
                host.courses().update(course.id(), c -> {
                    List<Gate> gates = new java.util.ArrayList<>(c.gates());
                    gates.set(n, gates.get(n).withBoost(boost));
                    c.gates(gates);
                });
            } catch (IOException failure) { save(player, failure); return; }
            host.say(player, "ring.boost-set", "n", n, "kind", host.text(player, "boost." + boost.kind().name().toLowerCase(Locale.ROOT)),
                    "strength", String.format(Locale.ROOT, "%.2f", boost.strength()));
            ringEdited(player, course.id());
        });
    }

    /** {@code /games launch}: the launch point and view of the elytra course the admin edits = where the admin is. */
    public void launch(Player player) {
        if (allOff(player)) return;
        edited(player).ifPresent(course -> {
            if (course.mode() != Mode.ELYTRA) { host.say(player, "ring.not-elytra"); return; }
            Gate start = course.start();
            if (start == null) { host.say(player, "launch.no-start"); return; }
            Location at = player.getLocation();
            Vec feet = MoveAdapter.vec(at);
            if (!inCourseWorld(player, course, at)) return;
            if (beforePlane(start, feet) > -SetupWand.START_SPAWN_BACK) { host.say(player, "launch.past-start", "min", SetupWand.START_SPAWN_BACK); return; }
            try {
                host.courses().update(course.id(), c -> {
                    List<Gate> gates = new java.util.ArrayList<>(c.gates());
                    gates.set(start.index(), start.withRespawn(feet, at.getYaw(), at.getPitch()));
                    c.gates(gates);
                });
            } catch (IOException failure) { save(player, failure); return; }
            host.say(player, "launch.done", "course", course.name(), "pos", pos(feet));
            ringEdited(player, course.id());
        });
    }

    /**
     * {@code /games exit [clear]}: where players of the course the admin edits stand after a run when they would
     * otherwise be put back right in front of its START gate (a walking or falling start); default the START spawn.
     */
    public void exit(Player player, String action) {
        if (allOff(player)) return;
        edited(player).ifPresent(course -> {
            if ("clear".equalsIgnoreCase(action)) {
                try { host.courses().update(course.id(), c -> c.exit(null)); }
                catch (IOException failure) { save(player, failure); return; }
                host.say(player, "exit.cleared", "course", course.name());
                return;
            }
            Location here = player.getLocation();
            Vec feet = MoveAdapter.vec(here);
            if (course.world() != null && here.getWorld() != null && !course.world().equals(here.getWorld().getName())) { host.say(player, "exit.other-world", "course", course.name()); return; }
            Gate start = course.start();
            if (start != null && at.esoren.vystormminigames.course.Crossing.near(start.shape(), feet, RunManager.START_ZONE)) {
                host.say(player, "exit.at-start", "min", (int) RunManager.START_ZONE);
                return;
            }
            try { host.courses().update(course.id(), c -> c.exit(new Course.Exit(feet, here.getYaw(), here.getPitch()))); }
            catch (IOException failure) { save(player, failure); return; }
            host.say(player, "exit.done", "course", course.name(), "pos", pos(feet));
        });
    }

    /** After a change to the rings of an elytra course: the host may run the automatic check. */
    private void ringEdited(Player player, String courseId) {
        host.courses().get(courseId).filter(c -> c.mode() == Mode.ELYTRA).ifPresent(c -> host.afterRingEdit(player, c));
    }

    /** Signed distance of the body point (feet + 0.9) from a plane gate's plane (negative = before it). */
    static double beforePlane(Gate gate, Vec feet) {
        Vec centre = gate.centre(), normal = gate.facing();
        return at.esoren.vystormminigames.course.Crossing.body(feet).minus(centre).dot(normal);
    }

    public void region(Player player) { region(player, false); }

    public void region(Player player, boolean relocating) {
        if (allOff(player)) return;
        edited(player).ifPresent(course -> {
            Optional<Vec[]> corners = host.wand().corners(player.getUniqueId());
            if (corners.isEmpty()) { host.say(player, "region.need-corners"); return; }
            String world = host.wand().cornerWorld(player.getUniqueId()).orElse(null);
            boolean emptyDraft = course.state() == Course.State.DRAFT && course.gates().isEmpty() && course.exit().isEmpty()
                    && course.spawns().isEmpty() && course.joinSigns().isEmpty() && course.iceSpawns().isEmpty() && course.refills().isEmpty() && (course.mode() != Mode.SPLEEF || host.spleef().floor(course.id()).isEmpty());
            if (!java.util.Objects.equals(world, course.world()) && !(relocating && emptyDraft)) { host.say(player, "exit.other-world", "course", course.name()); return; }
            Vec[] c = corners.get();
            try { host.courses().update(course.id(), k -> { k.world(world); k.region(c[0], c[1]); if (k.floorY() < k.regionMin().y()) k.floorY(k.regionMin().y()); }); }
            catch (IOException failure) { save(player, failure); return; }
            host.say(player, "region.done", "course", course.name(), "min", pos(course.regionMin()), "max", pos(course.regionMax()));
        });
    }

    static String pos(Vec v) { return (int) v.x() + " " + (int) v.y() + " " + (int) v.z(); }

    public void floor(Player player, double y) {
        if (allOff(player)) return;
        edited(player).ifPresent(course -> {
            try { host.courses().update(course.id(), c -> { c.floorY(y); c.manualFloor(true); }); }
            catch (IOException failure) { save(player, failure); return; }
            host.say(player, course.mode().arena() ? "spleef.lose-height" : "floor.done", "y", String.format(Locale.ROOT, "%.1f", y));
        });
    }

    /** Whether a course has what it needs to be played: a region, a start and a finish (an arena: a region). */
    public static boolean playable(Course course) {
        Vec size = course.regionMax().minus(course.regionMin());
        boolean region = course.world() != null && size.x() > 0 && size.z() > 0;
        if (course.mode().arena()) return region;
        return region && course.start() != null && course.finish() != null;
    }

    static String unsafePositions(Course course) {
        List<String> problems = new java.util.ArrayList<>();
        for (Gate gate : course.gates()) {
            if (!course.inRegion(gate.centre()) || !course.inRegion(gate.respawn()) || gate.respawn().y() < course.floorY())
                problems.add("#" + gate.index() + " (" + pos(gate.respawn()) + ")");
        }
        for (Course.Exit spawn : course.spawns())
            if (!course.inRegion(spawn.feet()) || spawn.feet().y() < course.floorY()) problems.add(pos(spawn.feet()));
        for (Course.Spot spot : course.iceSpawns()) if (!course.inRegion(spot.feet())) problems.add(pos(spot.feet()));
        for (Course.Spot spot : course.refills()) if (!course.inRegion(spot.feet())) problems.add(pos(spot.feet()));
        return String.join(", ", problems);
    }

    /** Why an arena cannot open (a language key), or null: it needs a region and a saved floor. */
    static String arenaRefusal(Host host, Course course) {
        if (course.mode() == Mode.ICEBALL) {
            if (!playable(course)) return "spleef.cannot-open";
            if (course.iceSpawns().isEmpty()) return "iceball.no-spawns";
            return null;
        }
        if (course.mode() != Mode.SPLEEF) return null;
        if (course.rules().kit().size() > (course.spleef().snowballs() > 0 ? 34 : 35)) return "kit-too-large";
        if (!playable(course)) return "spleef.cannot-open";
        if (course.floorStale() || host.spleef() == null || host.spleef().floor(course.id()).isEmpty()) return "spleef.no-floor";
        return null;
    }

    public void state(CommandSender sender, String id, Course.State state) {
        if (allOff(sender)) return;
        course(sender, id).ifPresent(course -> {
            String unsafe = state == Course.State.OPEN ? unsafePositions(course) : "";
            if (!unsafe.isEmpty()) { host.say(sender, "unsafe-gates", "positions", unsafe); return; }
            String arena = state == Course.State.OPEN ? arenaRefusal(host, course) : null;
            if (arena != null) { host.say(sender, arena, "arena", course.name()); return; }
            if (state == Course.State.OPEN && !playable(course)) { host.say(sender, "state.cannot-open", "course", course.name()); return; }
            if (state == Course.State.OPEN && !at.esoren.vystormminigames.elytra.CourseItems.canGlide(course)) { host.say(sender, "state.no-glider", "course", course.name()); return; }
            try { host.courses().update(course.id(), c -> c.state(state)); }
            catch (IOException failure) { save(sender, failure); return; }
            host.say(sender, state == Course.State.OPEN ? "state.open" : "state.closed", "course", course.name());
        });
    }

    public void delete(CommandSender sender, String id, boolean confirmed) {
        if (allOff(sender)) return;
        course(sender, id).ifPresent(course -> {
            if (!confirmed) {
                pendingDeletes.put(sender, course);
                String message = host.text(sender, "qol.delete", "course", course.id());
                host.say(sender, "qol.delete", "course", course.id());
                if (sender instanceof Player p) host.confirm(p, course.id(), message,
                        () -> delete(p, course.id(), true), () -> pendingDeletes.remove(sender, course));
                return;
            }
            if (!sender.hasPermission(Host.ADMIN) || !pendingDeletes.remove(sender, course)) {
                host.say(sender, "qol.request-delete", "course", course.id());
                return;
            }
            if (course.mode() == Mode.ICEBALL && host.ice() != null) host.ice().stop(course.id());
            if (course.mode() == Mode.SPLEEF && host.spleef() != null) {
                host.spleef().stop(course.id());
                if (host.spleef().busyArena(course.id())) { host.say(sender, "spleef.floor.busy", "arena", course.name()); return; }
            }
            try {
                host.courses().delete(course.id());
                if (course.mode().arena()) host.arenaDeleted(course.id());
            }
            catch (IOException failure) { save(sender, failure); return; }
            host.say(sender, "delete.done", "course", course.name());
        });
    }

    public void test(Player player, String id) {
        if (allOff(player)) return;
        course(player, id).ifPresent(course -> {
            if (course.mode() == Mode.SPLEEF) testRound(player, course);
            else if (course.mode() == Mode.ICEBALL) testIce(host, player, course);
            else host.startRun(player, course, RunManager.StartCause.TEST);
        });
    }

    /** A test round alone on an arena (admins, also on a draft). */
    public void testRound(Player player, Course arena) { testRound(host, player, arena); }

    public static void testRound(Host host, Player player, Course arena) {
        at.esoren.vystormminigames.spleef.SpleefRounds spleef = host.spleef();
        if (spleef == null || !host.on(Feature.SPLEEF)) { host.say(player, "feature-off"); return; }
        at.esoren.vystormminigames.spleef.SpleefRounds.JoinResult result = spleef.testRound(player.getUniqueId(), arena);
        if (!result.ok()) host.say(player, joinKey(result), "arena", arena.name());
    }

    /** Reads the course files and leaderboards again; works with every switch (it only reads files). */
    public void reload(CommandSender sender) {
        at.esoren.vystormminigames.CourseRegistry.ReloadResult result = host.reloadCourses();
        host.say(sender, "reload.done", "courses", result.courses(), "aborted", result.abortedRuns());
        if (!result.changed().isEmpty()) host.say(sender, "reload.changed", "list", String.join(", ", result.changed()));
        if (result.broken() > 0) host.say(sender, "reload.broken", "n", result.broken());
    }

    // ------------------------------------------------------------------ the tree

    private static CommandSpec.Builder gate(CommandSpec.Builder node, Feature feature) { return node.visibleWhen(feature::on); }

    /** Commands every mode shares: listed while any playable mode is on. */
    private static CommandSpec.Builder shared(CommandSpec.Builder node) { return node.visibleWhen(Feature::anyMode); }

    List<String> enterableIds(CommandSender sender, String prefix, boolean arenasOnly) {
        return host.courses().all().stream().filter(c -> host.on(Feature.of(c.mode())))
                .filter(c -> !arenasOnly || c.mode().arena())
                .filter(c -> c.state() == Course.State.OPEN || c.state() == Course.State.DRAFT && sender.hasPermission(Host.ADMIN))
                .map(Course::id).filter(id -> id.startsWith(prefix.toLowerCase(Locale.ROOT))).toList();
    }

    List<String> modes(String prefix) {
        return java.util.Arrays.stream(Mode.values()).filter(m -> host.on(Feature.of(m)))
                .filter(m -> RunManager.playable(m) || m.arena())
                .map(m -> m.name().toLowerCase(Locale.ROOT)).filter(m -> m.startsWith(prefix.toLowerCase(Locale.ROOT))).toList();
    }

    private List<String> indices(Player p, String kind) {
        var course = host.wand().editing(p.getUniqueId()).flatMap(host.courses()::get);
        if (course.isEmpty()) return List.of();
        Course c = course.get();
        if (kind.equals("spawn")) return java.util.stream.IntStream.rangeClosed(1, c.spawns().size()).mapToObj(Integer::toString).toList();
        if (kind.equals("ice-spawn")) return java.util.stream.IntStream.rangeClosed(1, c.iceSpawns().size()).mapToObj(Integer::toString).toList();
        if (kind.equals("refill")) return java.util.stream.IntStream.rangeClosed(1, c.refills().size()).mapToObj(Integer::toString).toList();
        return c.gates().stream().filter(g -> !kind.equals("ring") || g.shape() instanceof at.esoren.vystormminigames.course.GateShape.Ring)
                .map(g -> Integer.toString(g.index())).toList();
    }

    private List<String> iceIds(String prefix) {
        String p = prefix == null ? "" : prefix.toLowerCase(Locale.ROOT);
        return host.courses().all().stream().filter(c -> c.mode() == Mode.ICEBALL).map(Course::id).filter(id -> id.startsWith(p)).toList();
    }

    private List<String> arenaIds(String prefix) {
        String p = prefix == null ? "" : prefix.toLowerCase(Locale.ROOT);
        return host.courses().all().stream().filter(c -> c.mode() == Mode.SPLEEF).map(Course::id).filter(id -> id.startsWith(p)).toList();
    }

    private void history(CommandSender sender, String id, Integer layout) {
        course(sender, id).ifPresent(course -> {
            var archives = host.boards().archives(id);
            if (archives.isEmpty()) { host.say(sender, "top.empty"); return; }
            for (var archive : archives) {
                if (layout != null && layout != archive.layout()) continue;
                String date = archive.archivedAt() == 0 ? "" : java.time.Instant.ofEpochMilli(archive.archivedAt()).toString();
                host.say(sender, "top.header", "course", course.name() + " #" + archive.layout() + " " + date);
                if (layout == null) continue;
                int rank = 0;
                for (var entry : archive.entries()) {
                    host.say(sender, "top.line", "rank", ++rank, "name", entry.name(), "time", Times.format(entry.millis()));
                    if (rank == 10) break;
                }
            }
        });
    }

    private List<String> courseIds(String prefix) {
        String p = prefix == null ? "" : prefix.toLowerCase(Locale.ROOT);
        return host.courses().all().stream().filter(c -> host.on(Feature.of(c.mode()))).map(Course::id).filter(id -> id.startsWith(p)).toList();
    }

    /** The command tree; {@code c} handles it. */
    public static CommandSpec spec(GamesCommand c) {
        return CommandSpec.command("games").aliases("minigames", "vminigames")
                .executes(ctx -> { if (ctx.isPlayer()) c.menu(ctx.player()); else ctx.reply("console-menu"); })
                .sub("play", s -> shared(s).permission(Host.PLAY).playerOnly().arg(Arg.word("course").suggests((ctx, prefix) -> c.enterableIds(ctx.sender(), prefix, false)))
                        .executes(ctx -> c.play(ctx.player(), ctx.get("course"))))
                .sub("leave", s -> s.playerOnly().executes(ctx -> c.leave(ctx.player())))
                .sub("join", s -> s.visibleWhen(() -> Feature.SPLEEF.on() || Feature.ICEBALL.on()).permission(Host.PLAY).playerOnly().arg(Arg.word("arena").suggests((ctx, prefix) -> c.enterableIds(ctx.sender(), prefix, true)))
                        .executes(ctx -> c.join(ctx.player(), ctx.<String>get("arena"))))
                .sub("next", s -> shared(s).permission(Host.PLAY).playerOnly().executes(ctx -> c.host.nextGate(ctx.player())))
                .sub("hud", s -> shared(s).permission(Host.PLAY).playerOnly().arg(Arg.choice("mode", "quiet", "normal"))
                        .executes(ctx -> c.host.quietHud(ctx.player(), "quiet".equals(ctx.get("mode")))))
                .sub("checkpage", s -> gate(s, Feature.ELYTRA).permission(Host.ADMIN).playerOnly().arg(Arg.integer("page", 1, 9999))
                        .executes(ctx -> c.host.checkPage(ctx.player(), ctx.<Integer>get("page"))))
                .sub("rematch", s -> gate(s, Feature.SPLEEF).permission(Host.PLAY).playerOnly()
                        .arg(Arg.choice("choice", "on", "off")).executes(ctx -> {
                            boolean enabled = "on".equals(ctx.get("choice"));
                            boolean changed = c.host.spleef().rematch(ctx.player().getUniqueId(), enabled);
                            ctx.reply(changed ? (enabled ? "rematch-on" : "rematch-off") : "spleef.vote.not-queued");
                        }))
                .sub("start", s -> gate(s, Feature.SPLEEF).permission(Host.PLAY).playerOnly().executes(ctx -> c.vote(ctx.player())))
                .sub("reset", s -> shared(s).permission(Host.PLAY).playerOnly().executes(ctx -> c.reset(ctx.player())))
                .sub("history", s -> gate(s, Feature.LEADERBOARDS).permission(Host.PLAY)
                        .arg(Arg.word("course").suggests((ctx, prefix) -> c.courseIds(prefix)))
                        .arg(Arg.integer("layout", 1, Integer.MAX_VALUE).optional())
                        .executes(ctx -> c.history(ctx.sender(), ctx.get("course"), ctx.get("layout"))))
                .sub("top", s -> gate(s, Feature.LEADERBOARDS).permission(Host.PLAY).arg(Arg.word("course").suggests((ctx, prefix) -> c.courseIds(prefix)))
                        .executes(ctx -> c.top(ctx.sender(), ctx.get("course"))))
                .sub("create", s -> shared(s).permission(Host.ADMIN).playerOnly()
                        .arg(Arg.word("id").suggests((ctx, prefix) -> {
                            String id = prefix.isEmpty() ? "course" : prefix.toLowerCase(Locale.ROOT);
                            if (!Course.validId(id)) return List.of();
                            String candidate = id;
                            for (int n = 2; c.host.courses().exists(candidate); n++) candidate = id.substring(0, Math.min(24, id.length())) + n;
                            return List.of(candidate);
                        })).arg(Arg.choice("mode", "parkour", "elytra", "spleef", "iceball").suggests((ctx, prefix) -> c.modes("").stream().map(ctx::valueName).toList()))
                        .arg(Arg.word("preset").suggests((ctx, prefix) -> c.courseIds(prefix)).optional())
                        .executes(ctx -> c.create(ctx.sender(), ctx.get("id"), ctx.get("mode"), ctx.player().getWorld().getName(), ctx.get("preset"))))
                .sub("edit", s -> shared(s).permission(Host.ADMIN).playerOnly().arg(Arg.word("course").suggests((ctx, prefix) -> c.courseIds(prefix)))
                        .executes(ctx -> c.edit(ctx.player(), ctx.get("course"))))
                .sub("wand", s -> shared(s).permission(Host.ADMIN).playerOnly().executes(ctx -> c.wand(ctx.player())))
                .sub("gate", s -> shared(s).permission(Host.ADMIN).playerOnly()
                        .sub("insert", i -> i.playerOnly().arg(Arg.integer("before", 1, 999).suggests((ctx, prefix) -> c.indices(ctx.player(), "gate")))
                                .executes(ctx -> c.gateAdd(ctx.player(), "checkpoint", null, null, null, ctx.get("before"))))
                        .sub("add", a -> a.playerOnly().arg(Arg.choice("kind", "start", "checkpoint", "finish"))
                                .arg(Arg.choice("shape", "plate", "wall", "ring").optional())
                                .arg(Arg.decimal("a", 0.5, 32).suggests(List.of("2.5", "3", "4")).optional()).arg(Arg.decimal("b", 0.5, 32).suggests(List.of("3", "4")).optional())
                                .executes(ctx -> c.gateAdd(ctx.player(), ctx.get("kind"), ctx.get("shape"), ctx.get("a"), ctx.get("b"))))
                        .sub("remove", r -> r.playerOnly().arg(Arg.integer("n", 0, 999).suggests((ctx, prefix) -> c.indices(ctx.player(), "gate"))).executes(ctx -> c.gateRemove(ctx.player(), ctx.<Integer>get("n")))))
                .sub("ring", s -> gate(s, Feature.ELYTRA).permission(Host.ADMIN).playerOnly()
                        .sub("boost", b -> b.playerOnly().arg(Arg.integer("n", 0, 999).suggests((ctx, prefix) -> c.indices(ctx.player(), "ring"))).arg(Arg.choice("kind", "none", "facing", "look", "restore"))
                                .arg(Arg.decimal("strength", at.esoren.vystormminigames.course.Boost.MIN, at.esoren.vystormminigames.course.Boost.MAX).suggests(List.of("0.3")).optional())
                                .executes(ctx -> c.ringBoost(ctx.player(), ctx.<Integer>get("n"), ctx.get("kind"), ctx.get("strength")))))
                .sub("spleef", s -> gate(s, Feature.SPLEEF).permission(Host.ADMIN)
                        .sub("preview", x -> x.playerOnly().executes(ctx -> c.editedArena(ctx.player()).ifPresent(arena -> c.host.previewFloor(ctx.player(), arena))))
                        .sub("importstats", x -> x.arg(Arg.word("arena").suggests((ctx, prefix) -> c.arenaIds(prefix)))
                                .executes(ctx -> c.course(ctx.sender(), ctx.get("arena")).filter(a -> a.mode() == Mode.SPLEEF).ifPresent(a -> {
                                    try { if (c.host.importStats(a.id())) c.top(ctx.sender(), a.id()); else ctx.reply("import-unavailable"); }
                                    catch (IOException failure) { c.save(ctx.sender(), failure); }
                                })))
                        .sub("floor", f -> f.playerOnly().executes(ctx -> c.spleefFloor(ctx.player())))
                        .sub("spawn", sp -> sp.playerOnly()
                                .sub("add", a -> a.playerOnly().executes(ctx -> c.spawnAdd(ctx.player())))
                                .sub("remove", r -> r.playerOnly().arg(Arg.integer("n", 1, 999).suggests((ctx, prefix) -> c.indices(ctx.player(), "spawn"))).executes(ctx -> c.spawnRemove(ctx.player(), ctx.<Integer>get("n"))))
                                .sub("clear", x -> x.playerOnly().executes(ctx -> c.spawnClear(ctx.player()))))
                        .sub("sign", g -> g.playerOnly().visibleWhen(Feature.JOIN_SIGNS::on).executes(ctx -> c.sign(ctx.player())))
                        .sub("stop", t -> t.arg(Arg.word("arena").suggests((ctx, prefix) -> c.arenaIds(prefix))).executes(ctx -> c.stopRound(ctx.sender(), ctx.get("arena")))))
                .sub("iceball", s -> gate(s, Feature.ICEBALL).permission(Host.ADMIN)
                        .sub("spawn", sp -> sp.playerOnly()
                                .sub("add", a -> a.playerOnly().arg(Arg.integer("team", 0, at.esoren.vystormminigames.course.IceSettings.MAX_TEAMS).optional())
                                        .executes(ctx -> c.iceAdd(ctx.player(), false, ctx.get("team"))))
                                .sub("remove", r -> r.playerOnly().arg(Arg.integer("n", 1, 999).suggests((ctx, prefix) -> c.indices(ctx.player(), "ice-spawn")))
                                        .executes(ctx -> c.iceRemove(ctx.player(), false, ctx.<Integer>get("n"))))
                                .sub("clear", x -> x.playerOnly().executes(ctx -> c.iceClear(ctx.player(), false))))
                        .sub("refill", rf -> rf.playerOnly()
                                .sub("add", a -> a.playerOnly().arg(Arg.integer("team", 0, at.esoren.vystormminigames.course.IceSettings.MAX_TEAMS).optional())
                                        .executes(ctx -> c.iceAdd(ctx.player(), true, ctx.get("team"))))
                                .sub("remove", r -> r.playerOnly().arg(Arg.integer("n", 1, 999).suggests((ctx, prefix) -> c.indices(ctx.player(), "refill")))
                                        .executes(ctx -> c.iceRemove(ctx.player(), true, ctx.<Integer>get("n"))))
                                .sub("clear", x -> x.playerOnly().executes(ctx -> c.iceClear(ctx.player(), true))))
                        .sub("mode", m -> m.playerOnly().arg(Arg.choice("mode", "elimination", "highscore")).executes(ctx -> c.iceMode(ctx.player(), ctx.get("mode"))))
                        .sub("stop", t -> t.arg(Arg.word("arena").suggests((ctx, prefix) -> c.iceIds(prefix))).executes(ctx -> c.stopIce(ctx.sender(), ctx.get("arena")))))
                .sub("launch", s -> gate(s, Feature.ELYTRA).permission(Host.ADMIN).playerOnly().executes(ctx -> c.launch(ctx.player())))
                .sub("exit", s -> shared(s).permission(Host.ADMIN).playerOnly().arg(Arg.choice("action", "clear").optional())
                        .executes(ctx -> c.exit(ctx.player(), ctx.get("action"))))
                .sub("relocate", s -> shared(s).permission(Host.ADMIN).playerOnly().executes(ctx -> c.region(ctx.player(), true)))
                .sub("region", s -> shared(s).permission(Host.ADMIN).playerOnly().executes(ctx -> c.region(ctx.player())))
                .sub("floor", s -> shared(s).permission(Host.ADMIN).playerOnly().arg(Arg.decimal("y", -2048, 2048).suggests((ctx, prefix) -> List.of(Integer.toString(ctx.player().getLocation().getBlockY()))))
                        .executes(ctx -> c.floor(ctx.player(), ctx.<Double>get("y"))))
                .sub("open", s -> shared(s).permission(Host.ADMIN).arg(Arg.word("course").suggests((ctx, prefix) -> c.courseIds(prefix)))
                        .executes(ctx -> c.state(ctx.sender(), ctx.get("course"), Course.State.OPEN)))
                .sub("close", s -> shared(s).permission(Host.ADMIN).arg(Arg.word("course").suggests((ctx, prefix) -> c.courseIds(prefix)))
                        .executes(ctx -> c.state(ctx.sender(), ctx.get("course"), Course.State.CLOSED)))
                .sub("delete", s -> shared(s).permission(Host.ADMIN).arg(Arg.word("course").suggests((ctx, prefix) -> c.courseIds(prefix)))
                        .arg(Arg.choice("confirmation", "confirm").optional())
                        .executes(ctx -> c.delete(ctx.sender(), ctx.get("course"), ctx.get("confirmation") != null)))
                .sub("test", s -> shared(s).permission(Host.ADMIN).playerOnly().arg(Arg.word("course").suggests((ctx, prefix) -> c.courseIds(prefix)))
                        .executes(ctx -> c.test(ctx.player(), ctx.get("course"))))
                .sub("publish", s -> shared(s).permission(Host.ADMIN).arg(Arg.word("course").suggests((ctx, prefix) -> c.courseIds(prefix)))
                        .executes(ctx -> {
                            String id = ctx.get("course");
                            Course draft = c.host.courses().editable(id).orElse(null);
                            if (draft != null && draft.state() == Course.State.OPEN && !unsafePositions(draft).isEmpty()) {
                                c.host.say(ctx.sender(), "unsafe-gates", "positions", unsafePositions(draft)); return;
                            }
                            try {
                                if (c.host.courses().publish(id)) c.host.say(ctx.sender(), "course-published", "course", id);
                                else c.host.say(ctx.sender(), "publish-pending", "course", id, "n", c.host.runs().playersOn(id));
                            } catch (IOException failure) { c.save(ctx.sender(), failure); }
                        }))
                .sub("reload", s -> s.permission(Host.ADMIN).executes(ctx -> c.reload(ctx.sender())))
                .build();
    }
}
