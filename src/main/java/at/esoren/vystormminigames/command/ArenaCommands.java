package at.esoren.vystormminigames.command;

import at.esoren.vystormminigames.Feature;
import at.esoren.vystormminigames.course.Course;
import at.esoren.vystormminigames.course.Mode;
import at.esoren.vystormminigames.course.Vec;
import at.esoren.vystormminigames.course.internal.CourseGeometry;
import at.esoren.vystormminigames.run.MoveAdapter;
import at.esoren.vystormminigames.ui.Host;
import java.io.IOException;
import java.util.List;
import java.util.Locale;
import java.util.Optional;
import org.bukkit.Location;
import org.bukkit.command.CommandSender;
import org.bukkit.entity.Player;

/** Handles arena queues, rounds and setup for commands, menus and signs. Server thread only.
 * Internal, not API.
 */
public final class ArenaCommands {
    private final GamesCommand command;
    private final Host host;

    ArenaCommands(GamesCommand command) {
        this.command = command;
        this.host = command.host;
    }

    // ------------------------------------------------------------------ spleef

    /** Language key of a join result: {@code spleef.join.<kebab>}. */
    public static String joinKey(at.esoren.vystormminigames.spleef.SpleefRounds.JoinResult result) {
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
        command.course(player, id).ifPresent(course -> {
            if (course.mode() == Mode.ICEBALL) { joinIce(host, player, course); return; }
            if (command.off(player, Feature.SPLEEF)) return;
            if (course.mode() != Mode.SPLEEF) { host.say(player, "spleef.not-an-arena", "course", course.name()); return; }
            join(player, course);
        });
    }

    /** {@code /games start}: a vote to start the round of the arena the player waits for. */
    public void vote(Player player) {
        at.esoren.vystormminigames.spleef.SpleefRounds spleef = host.spleef();
        if (spleef == null || command.off(player, Feature.SPLEEF)) return;
        at.esoren.vystormminigames.spleef.SpleefRounds.VoteResult result = spleef.vote(player.getUniqueId());
        int needed = spleef.arenaOf(player.getUniqueId()).map(spleef::votesNeeded).orElse(0);
        if (result == at.esoren.vystormminigames.spleef.SpleefRounds.VoteResult.STARTING)
            host.say(player, "spleef.countdown-started", "arena", spleef.arenaOf(player.getUniqueId()).orElse(""),
                    "s", spleef.arenaOf(player.getUniqueId()).map(spleef::countdownLeft).orElse(0));
        else host.say(player, "spleef.vote." + result.name().toLowerCase(Locale.ROOT).replace('_', '-'), "n", needed);
    }

    /** The arena the admin edits (told and empty when it is not a spleef arena). */
    Optional<Course> editedArena(Player player) {
        if (command.off(player, Feature.SPLEEF)) return Optional.empty();
        Optional<Course> course = command.edited(player);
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
            catch (IOException failure) { command.save(player, failure); return; }
            host.say(player, "spleef.spawn.added", "n", spawns.size(), "pos", CourseGeometry.pos(feet));
        });
    }

    /** {@code /games spleef spawn remove <n>} (1-based, as listed in the menu). */
    public void spawnRemove(Player player, int n) {
        editedArena(player).ifPresent(course -> {
            if (n < 1 || n > course.spawns().size()) { host.say(player, "spleef.spawn.no-such", "n", n); return; }
            List<Course.Exit> spawns = new java.util.ArrayList<>(course.spawns());
            spawns.remove(n - 1);
            try { host.courses().update(course.id(), c -> c.spawns(spawns)); }
            catch (IOException failure) { command.save(player, failure); return; }
            host.say(player, "spleef.spawn.removed", "n", n);
        });
    }

    public void spawnClear(Player player) {
        editedArena(player).ifPresent(course -> {
            try { host.courses().update(course.id(), c -> c.spawns(List.of())); }
            catch (IOException failure) { command.save(player, failure); return; }
            host.say(player, "spleef.spawn.cleared", "arena", course.name());
        });
    }

    /** {@code /games spleef sign}: the sign the admin looks at joins the arena the admin edits. */
    public void sign(Player player) {
        if (command.off(player, Feature.JOIN_SIGNS)) return;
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
        if (command.off(player, Feature.ICEBALL)) return Optional.empty();
        Optional<Course> course = command.edited(player);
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
            catch (IOException failure) { command.save(player, failure); return; }
            host.say(player, refill ? "iceball.refill.added" : "iceball.spawn.added", "n", list.size(), "pos", CourseGeometry.pos(spot.feet()), "team", spot.team());
        });
    }

    /** {@code /games iceball spawn|refill remove <n>} (1-based). */
    public void iceRemove(Player player, boolean refill, int n) {
        editedIce(player).ifPresent(course -> {
            List<Course.Spot> list = new java.util.ArrayList<>(refill ? course.refills() : course.iceSpawns());
            if (n < 1 || n > list.size()) { host.say(player, "spleef.spawn.no-such", "n", n); return; }
            list.remove(n - 1);
            try { host.courses().update(course.id(), c -> { if (refill) c.refills(list); else c.iceSpawns(list); }); }
            catch (IOException failure) { command.save(player, failure); return; }
            host.say(player, refill ? "iceball.refill.removed" : "spleef.spawn.removed", "n", n);
        });
    }

    public void iceClear(Player player, boolean refill) {
        editedIce(player).ifPresent(course -> {
            try { host.courses().update(course.id(), c -> { if (refill) c.refills(List.of()); else c.iceSpawns(List.of()); }); }
            catch (IOException failure) { command.save(player, failure); return; }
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
            catch (IOException failure) { command.save(player, failure); return; }
            host.say(player, "iceball.mode.set", "arena", course.name(), "mode", host.text(player, "iceball-rules.mode.values." + play.key()));
        });
    }

    /** {@code /games iceball stop <arena>}: ends the round now (void; everyone gets their things back). */
    public void stopIce(CommandSender sender, String id) {
        at.esoren.vystormminigames.iceball.IceRounds ice = host.ice();
        if (ice == null || command.off(sender, Feature.ICEBALL)) return;
        command.course(sender, id).ifPresent(course -> {
            if (course.mode() != Mode.ICEBALL) { host.say(sender, "iceball.not-an-arena", "course", course.name()); return; }
            ice.stop(course.id());
            host.say(sender, "spleef.stopped", "arena", course.name());
        });
    }

    /** {@code /games spleef stop <arena>}: ends the arena's round now (void; everyone gets their things back). */
    public void stopRound(CommandSender sender, String id) {
        at.esoren.vystormminigames.spleef.SpleefRounds spleef = host.spleef();
        if (spleef == null || command.off(sender, Feature.SPLEEF)) return;
        command.course(sender, id).ifPresent(course -> {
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

    /** A test round alone on an arena (admins, also on a draft). */
    public void testRound(Player player, Course arena) { testRound(host, player, arena); }

    public static void testRound(Host host, Player player, Course arena) {
        at.esoren.vystormminigames.spleef.SpleefRounds spleef = host.spleef();
        if (spleef == null || !host.on(Feature.SPLEEF)) { host.say(player, "feature-off"); return; }
        at.esoren.vystormminigames.spleef.SpleefRounds.JoinResult result = spleef.testRound(player.getUniqueId(), arena);
        if (!result.ok()) host.say(player, joinKey(result), "arena", arena.name());
    }

}
