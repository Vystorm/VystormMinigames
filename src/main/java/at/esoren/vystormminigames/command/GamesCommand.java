package at.esoren.vystormminigames.command;

import Vystorm.vystorm_core.commands.CommandSpec;
import at.esoren.vystormminigames.Feature;
import at.esoren.vystormminigames.course.Course;
import at.esoren.vystormminigames.course.CourseRegistry;
import at.esoren.vystormminigames.course.Gate;
import at.esoren.vystormminigames.course.Mode;
import at.esoren.vystormminigames.course.Vec;
import at.esoren.vystormminigames.course.internal.CourseGeometry;
import at.esoren.vystormminigames.run.MoveAdapter;
import at.esoren.vystormminigames.run.RunManager;
import at.esoren.vystormminigames.ui.Host;
import at.esoren.vystormminigames.ui.SetupWand;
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
 * {@code vystormminigames.admin}. Server thread only.
 * Internal, not API.
 */
public final class GamesCommand {
    final Host host;
    private final ArenaCommands arenas;
    private final java.util.Map<CommandSender, Course> pendingDeletes = new java.util.WeakHashMap<>();

    public GamesCommand(Host host) {
        this.host = host;
        this.arenas = new ArenaCommands(this);
    }

    public ArenaCommands arenas() { return arenas; }

    public static CommandSpec spec(GamesCommand command) { return new GamesCommandTree(command).spec(); }

    public List<String> modes(String prefix) { return new GamesCommandTree(this).modes(prefix); }

    boolean off(CommandSender sender, Feature feature) {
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
    Optional<Course> course(CommandSender sender, String id) {
        Optional<Course> course = host.courses().get(id == null ? null : id.toLowerCase(Locale.ROOT));
        if (course.isEmpty()) { host.say(sender, "unknown-course", "course", id); return course; }
        if (off(sender, Feature.of(course.get().mode()))) return Optional.empty();
        return course;
    }

    void save(CommandSender sender, IOException failure) {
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
            if (course.mode() == Mode.SPLEEF) arenas.join(player, course);
            else if (course.mode() == Mode.ICEBALL) ArenaCommands.joinIce(host, player, course);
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

    public void reset(Player player) {
        if (allOff(player)) return;
        if (host.runs().run(player.getUniqueId()).isEmpty()) { host.say(player, "leave.none"); return; }
        host.runs().reset(player.getUniqueId());
    }

    public void top(CommandSender sender, String id) {
        if (off(sender, Feature.LEADERBOARDS)) return;
        course(sender, id).ifPresent(course -> Rankings.ranking(host, course, (key, args) -> host.say(sender, key, args)));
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

    Optional<Course> edited(Player player) {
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

    void gateAdd(Player player, String kind, String shape, Double a, Double b, Integer before) {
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
            if (CourseGeometry.beforePlane(start, feet) > -SetupWand.START_SPAWN_BACK) { host.say(player, "launch.past-start", "min", SetupWand.START_SPAWN_BACK); return; }
            try {
                host.courses().update(course.id(), c -> {
                    List<Gate> gates = new java.util.ArrayList<>(c.gates());
                    gates.set(start.index(), start.withRespawn(feet, at.getYaw(), at.getPitch()));
                    c.gates(gates);
                });
            } catch (IOException failure) { save(player, failure); return; }
            host.say(player, "launch.done", "course", course.name(), "pos", CourseGeometry.pos(feet));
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
            host.say(player, "exit.done", "course", course.name(), "pos", CourseGeometry.pos(feet));
        });
    }

    /** After a change to the rings of an elytra course: the host may run the automatic check. */
    private void ringEdited(Player player, String courseId) {
        host.courses().get(courseId).filter(c -> c.mode() == Mode.ELYTRA).ifPresent(c -> host.afterRingEdit(player, c));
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
            host.say(player, "region.done", "course", course.name(), "min", CourseGeometry.pos(course.regionMin()), "max", CourseGeometry.pos(course.regionMax()));
        });
    }

    public void floor(Player player, double y) {
        if (allOff(player)) return;
        edited(player).ifPresent(course -> {
            try { host.courses().update(course.id(), c -> { c.floorY(y); c.manualFloor(true); }); }
            catch (IOException failure) { save(player, failure); return; }
            host.say(player, course.mode().arena() ? "spleef.lose-height" : "floor.done", "y", String.format(Locale.ROOT, "%.1f", y));
        });
    }

    /** Why an arena cannot open (a language key), or null: it needs a region and a saved floor. */
    public static String arenaRefusal(Host host, Course course) {
        if (course.mode() == Mode.ICEBALL) {
            if (!CourseGeometry.playable(course)) return "spleef.cannot-open";
            if (course.iceSpawns().isEmpty()) return "iceball.no-spawns";
            return null;
        }
        if (course.mode() != Mode.SPLEEF) return null;
        if (course.rules().kit().size() > (course.spleef().snowballs() > 0 ? 34 : 35)) return "kit-too-large";
        if (!CourseGeometry.playable(course)) return "spleef.cannot-open";
        if (course.floorStale() || host.spleef() == null || host.spleef().floor(course.id()).isEmpty()) return "spleef.no-floor";
        return null;
    }

    public void state(CommandSender sender, String id, Course.State state) {
        if (allOff(sender)) return;
        course(sender, id).ifPresent(course -> {
            String unsafe = state == Course.State.OPEN ? CourseGeometry.unsafePositions(course) : "";
            if (!unsafe.isEmpty()) { host.say(sender, "unsafe-gates", "positions", unsafe); return; }
            String arena = state == Course.State.OPEN ? arenaRefusal(host, course) : null;
            if (arena != null) { host.say(sender, arena, "arena", course.name()); return; }
            if (state == Course.State.OPEN && !CourseGeometry.playable(course)) { host.say(sender, "state.cannot-open", "course", course.name()); return; }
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
            if (course.mode() == Mode.SPLEEF) arenas.testRound(player, course);
            else if (course.mode() == Mode.ICEBALL) ArenaCommands.testIce(host, player, course);
            else host.startRun(player, course, RunManager.StartCause.TEST);
        });
    }

    /** Reads the course files and leaderboards again; works with every switch (it only reads files). */
    public void reload(CommandSender sender) {
        CourseRegistry.ReloadResult result = host.reloadCourses();
        host.say(sender, "reload.done", "courses", result.courses(), "aborted", result.abortedRuns());
        if (!result.changed().isEmpty()) host.say(sender, "reload.changed", "list", String.join(", ", result.changed()));
        if (result.broken() > 0) host.say(sender, "reload.broken", "n", result.broken());
    }

}
