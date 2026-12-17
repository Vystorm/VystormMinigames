package at.esoren.vystormminigames.ui;

import Vystorm.vystorm_core.panel.PanelAction;
import Vystorm.vystorm_core.panel.PanelContext;
import Vystorm.vystorm_core.panel.Result;
import Vystorm.vystorm_core.panel.Ui;
import at.esoren.vystormminigames.command.ArenaCommands;
import at.esoren.vystormminigames.command.GamesCommand;
import at.esoren.vystormminigames.course.Course;
import at.esoren.vystormminigames.course.internal.CourseGeometry;
import at.esoren.vystormminigames.run.MoveAdapter;
import java.io.IOException;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Optional;
import org.bukkit.Location;

/**
 * The arena pages of one {@link CourseMenu} panel: spleef and ice-ball settings, team spots, the floor range and
 * the arena actions. Server thread only.
 */
final class CourseArenaMenu {
    private final CourseMenu owner;

    CourseArenaMenu(CourseMenu owner) { this.owner = owner; }

    /** One row per spleef setting (spleef arenas). */
    Ui.Section spleef(PanelContext ctx, Course course) {
        Ui.Section section = Ui.section(ctx.text("course.spleef")).list();
        at.esoren.vystormminigames.course.SpleefSettings settings = course.spleef();
        String id = course.id();
        for (String name : at.esoren.vystormminigames.course.SpleefSettings.names()) {
            String key = CourseMenu.spleefKey(name), element = "spleef." + CourseMenu.kebab(name);
            String label = ctx.text(key + ".name"), desc = ctx.text(key + ".desc");
            Class<?> type = at.esoren.vystormminigames.course.SpleefSettings.type(name);
            Object value = settings.value(name);
            if (name.equals("statsMinPlayers") && settings.statsMinPlayers() > settings.maxPlayers()) desc = ctx.text("stats-threshold");
            if (type == int.class || type == double.class) {
                double[] r = spleefRange(name);
                Ui.NumberField field = Ui.number(element, label).range(r[0], r[1], r[2]).value(((Number) value).doubleValue()).tooltip(desc);
                if (type == double.class) field.decimals(1);
                section.child(field.onChange((a, v) -> setSpleef(a, id, name, type == int.class ? (Object) (int) Math.round(v) : (Object) v)));
            } else {
                @SuppressWarnings("unchecked") List<String> list = (List<String>) value;
                section.child(Ui.input(element, label).value(String.join("; ", list).toLowerCase(Locale.ROOT)).maxLength(256).tooltip(desc)
                        .onChange((a, v) -> setSpleef(a, id, name, CourseMenu.split(v))));
            }
        }
        return section;
    }

    /** One row per ice-ball setting. */
    Ui.Section iceSettings(PanelContext ctx, Course course) {
        Ui.Section section = Ui.section(ctx.text("course.iceball")).list();
        at.esoren.vystormminigames.course.IceSettings settings = course.ice();
        String id = course.id();
        // the kind of round first; the rows below show only what applies to it
        Ui.Select mode = Ui.select("iceball.mode", ctx.text("iceball-rules.mode.name")).tooltip(ctx.text("iceball-rules.mode.desc"));
        for (at.esoren.vystormminigames.course.IceSettings.Play play : at.esoren.vystormminigames.course.IceSettings.Play.values())
            mode.option(play.key(), ctx.component("iceball-rules.mode.values." + play.key()));
        mode.value(settings.mode().key());
        section.child(mode.onChange((a, v) -> owner.change(a, id, c -> c.ice(c.ice().with("mode", v)))));
        for (String name : at.esoren.vystormminigames.course.IceSettings.names()) {
            if (!settings.applies(name)) continue;
            String key = CourseMenu.iceKey(name), element = "iceball." + CourseMenu.kebab(name);
            Class<?> type = at.esoren.vystormminigames.course.IceSettings.type(name);
            double[] r = at.esoren.vystormminigames.course.IceSettings.range(name);
            Ui.NumberField field = Ui.number(element, ctx.text(key + ".name")).range(r[0], r[1], r[2])
                    .value(((Number) settings.value(name)).doubleValue()).tooltip(ctx.text(key + ".desc"));
            if (type == double.class) field.decimals(1);
            section.child(field.onChange((a, v) -> owner.change(a, id, c -> c.ice(c.ice().with(name, type == int.class ? (Object) (int) Math.round(v) : (Object) v)))));
        }
        return section;
    }

    /** The ice-ball arena: the round now, the spawn points and the refill points (each with its team, 0 = all). */
    Ui.Section iceArena(PanelContext ctx, Course course) {
        Ui.Section section = Ui.section(ctx.text("course.arena"));
        at.esoren.vystormminigames.iceball.IceRounds rounds = owner.host.ice();
        if (rounds != null) {
            String state = rounds.state(course.id()).map(s -> s.name().toLowerCase(Locale.ROOT)).orElse("waiting");
            section.child(Ui.text(ctx.text("iceball.menu.round", "state", ctx.text("iceball.state." + state),
                    "joined", rounds.joined(course.id()).size(), "alive", rounds.alive(course.id()).size())));
        }
        spots(ctx, section, course, false);
        spots(ctx, section, course, true);
        return section;
    }

    void spots(PanelContext ctx, Ui.Section section, Course course, boolean refill) {
        String kind = refill ? "refill" : "spawn";
        List<Course.Spot> list = refill ? course.refills() : course.iceSpawns();
        if (list.isEmpty()) section.child(Ui.text(ctx.text("iceball.menu.no-" + kind + "s")));
        for (int n = 1; n <= list.size(); n++) {
            int number = n;
            Course.Spot spot = list.get(n - 1);
            section.child(Ui.row().children(
                    Ui.text(ctx.text("iceball.menu." + kind + "-line", "n", n, "pos", CourseGeometry.pos(spot.feet()))).grow(1),
                    Ui.number("ice-" + kind + "." + n + ".team", ctx.text("iceball.menu.team")).range(0, at.esoren.vystormminigames.course.IceSettings.MAX_TEAMS, 1)
                            .value(spot.team()).tooltip(ctx.text("iceball.menu.team-desc"))
                            .onChange((a, v) -> owner.change(a, course.id(), c -> setSpot(c, refill, number, (int) Math.round(v)))),
                    Ui.button("ice-" + kind + "." + n + ".tp").label(ctx.text("course.gate-tp"))
                            .onClick(a -> { owner.host.teleportTo(a.player(), course, new Course.Exit(spot.feet(), spot.yaw(), spot.pitch())); return Result.ok(); }),
                    Ui.button("ice-" + kind + "." + n + ".del").label(ctx.text("course.gate-delete")).danger()
                            .onClick(a -> owner.change(a, course.id(), c -> setSpot(c, refill, number, -1)))));
        }
        section.child(Ui.row().children(Ui.button("ice-" + kind + ".add").label(ctx.text("iceball.menu." + kind + "-add")).tooltip(ctx.text("iceball.menu." + kind + "-add-desc"))
                .onClick(a -> {
                    Location here = a.player().getLocation();
                    if (!course.inRegion(MoveAdapter.vec(here)) || here.getWorld() == null || !here.getWorld().getName().equals(course.world()))
                        return Result.error(ctx.text("spleef.spawn.outside", "arena", course.name()));
                    return owner.change(a, course.id(), c -> {
                        List<Course.Spot> spots = new ArrayList<>(refill ? c.refills() : c.iceSpawns());
                        spots.add(new Course.Spot(MoveAdapter.vec(here), here.getYaw(), here.getPitch(), 0));
                        if (refill) c.refills(spots); else c.iceSpawns(spots);
                    });
                })));
    }

    /** Changes the team of spot {@code number} (1-based) or removes it (team -1). */
    static void setSpot(Course c, boolean refill, int number, int team) {
        List<Course.Spot> spots = new ArrayList<>(refill ? c.refills() : c.iceSpawns());
        if (number < 1 || number > spots.size()) return;
        Course.Spot old = spots.get(number - 1);
        if (team < 0) spots.remove(number - 1);
        else spots.set(number - 1, new Course.Spot(old.feet(), old.yaw(), old.pitch(), team));
        if (refill) c.refills(spots); else c.iceSpawns(spots);
    }

    /** min, max, step of a spleef setting. */
    static double[] spleefRange(String name) {
        return switch (name) {
            case "minPlayers", "maxPlayers", "statsMinPlayers" -> new double[]{2, at.esoren.vystormminigames.course.SpleefSettings.MAX_PLAYERS, 1};
            case "countdownSeconds" -> new double[]{3, 120, 1};
            case "decaySeconds" -> new double[]{0, 1800, 10};
            case "ringSeconds" -> new double[]{0.5, 30, 0.5};
            case "snowballs" -> new double[]{0, 64, 1};
            case "offFloorSeconds" -> new double[]{1, 30, 1};
            default -> new double[]{0, 1000, 1};
        };
    }

    static List<String> invalidMaterials(List<?> entries) {
        if (entries.isEmpty()) return List.of("∅");
        List<String> invalid = new ArrayList<>();
        for (Object entry : entries) {
            String name = String.valueOf(entry);
            org.bukkit.Material material = org.bukkit.Material.matchMaterial(name);
            if (material == null || !material.isBlock() || material.isAir() || material.hasGravity()
                    || at.esoren.vystormminigames.course.SpleefSettings.isGravity(material.name())) invalid.add(name);
        }
        return invalid;
    }

    Result setSpleef(PanelAction a, String courseId, String name, Object value) {
        if (name.equals("floorMaterials") && value instanceof List<?> entries) {
            var invalid = invalidMaterials(entries);
            if (!invalid.isEmpty()) return Result.error(owner.host.text(a.player(), "invalid-materials", "names", String.join(", ", invalid)));
        }
        try {
            owner.host.courses().update(courseId, c -> c.spleef(c.spleef().with(name, value)));
            a.refresh();
            return Result.ok();
        } catch (IOException | IllegalArgumentException failure) { return Result.error(failure.getMessage()); }
    }

    /** The arena: its saved floor, the round now, the spawn points. */
    Ui.Section arena(PanelContext ctx, Course course) {
        Ui.Section section = Ui.section(ctx.text("course.arena"));
        at.esoren.vystormminigames.spleef.SpleefRounds rounds = owner.host.spleef();
        java.util.Optional<at.esoren.vystormminigames.spleef.FloorTemplate> floor = rounds == null ? java.util.Optional.empty() : rounds.floor(course.id());
        String floorLine = floor.map(f -> ctx.text("spleef.menu.floor", "n", f.floorBlocks(), "layers", f.layers().size(), "y", (int) Math.floor(course.floorY())))
                .orElse(ctx.text("spleef.menu.no-floor"));
        if (course.floorStale()) floorLine = ctx.text("floor-stale", "arena", course.name());
        section.child(Ui.row().children(Ui.text(floorLine).grow(1),
                Ui.button("arena.floor").label(ctx.text("spleef.menu.save-floor")).tooltip(ctx.text("spleef.menu.save-floor-desc"))
                        .onClick(a -> { owner.host.saveFloor(a.player(), course); a.refresh(); return Result.ok(); })));
        if (rounds != null) {
            String state = rounds.state(course.id()).map(s -> s.name().toLowerCase(Locale.ROOT)).orElse("waiting");
            section.child(Ui.text(ctx.text("spleef.menu.round", "state", ctx.text("spleef.state." + state) + (state.equals("restoring") ? " " + rounds.restorePercent(course.id()) + "%" : ""),
                    "queue", rounds.queue(course.id()).size(), "alive", rounds.alive(course.id()).size())));
        }
        if (course.spawns().isEmpty()) section.child(Ui.text(ctx.text("spleef.menu.no-spawns")));
        for (int n = 1; n <= course.spawns().size(); n++) {
            int number = n;
            Course.Exit spawn = course.spawns().get(n - 1);
            section.child(Ui.row().children(
                    Ui.text(ctx.text("spleef.menu.spawn-line", "n", n, "pos", CourseGeometry.pos(spawn.feet()))).grow(1),
                    Ui.button("spawn." + n + ".tp").label(ctx.text("course.gate-tp")).onClick(a -> { owner.host.teleportTo(a.player(), course, spawn); return Result.ok(); }),
                    Ui.button("spawn." + n + ".del").label(ctx.text("course.gate-delete")).danger()
                            .onClick(a -> owner.change(a, course.id(), c -> {
                                List<Course.Exit> spawns = new ArrayList<>(c.spawns());
                                if (number <= spawns.size()) spawns.remove(number - 1);
                                c.spawns(spawns);
                            }))));
        }
        section.child(Ui.row().children(Ui.button("spawn.add").label(ctx.text("spleef.menu.spawn-add")).tooltip(ctx.text("spleef.menu.spawn-add-desc"))
                .onClick(a -> {
                    Location here = a.player().getLocation();
                    if (!course.inRegion(MoveAdapter.vec(here))) return Result.error(ctx.text("spleef.spawn.outside", "arena", course.name()));
                    return owner.change(a, course.id(), c -> {
                        List<Course.Exit> spawns = new ArrayList<>(c.spawns());
                        spawns.add(new Course.Exit(MoveAdapter.vec(here), here.getYaw(), here.getPitch()));
                        c.spawns(spawns);
                    });
                })));
        return section;
    }

    /** The actions of an arena: test round, open or close, end the round now, reset the statistics. */
    Ui.Section arenaActions(PanelContext ctx, Course course, Ui.Section section, boolean open) {
        return section.children(Ui.row().children(
                Ui.button("action.test").label(ctx.text("spleef.menu.test")).primary().tooltip(ctx.text("spleef.menu.test-desc"))
                        .onClick(a -> { a.closeAndThen(p -> owner.host.nextTick(p, () -> { if (p.isOnline()) {
                            if (course.mode() == at.esoren.vystormminigames.course.Mode.ICEBALL) ArenaCommands.testIce(owner.host, p, course);
                            else ArenaCommands.testRound(owner.host, p, course);
                        } })); return Result.ok(); }),
                Ui.button(open ? "action.close" : "action.open").label(ctx.text(open ? "course.close" : "course.open"))
                        .onClick(a -> {
                            if (!open && !CourseGeometry.unsafePositions(course).isEmpty())
                                return Result.error(ctx.text("unsafe-gates", "positions", CourseGeometry.unsafePositions(course)));
                            String refused = open ? null : CourseMenu.openRefusal(owner.host, course);
                            if (refused != null) return Result.error(ctx.text(refused, "arena", course.name()));
                            return owner.change(a, course.id(), c -> c.state(open ? Course.State.CLOSED : Course.State.OPEN));
                        }),
                Ui.button("action.stop-round").label(ctx.text("spleef.menu.stop"))
                        .disabled(course.mode() == at.esoren.vystormminigames.course.Mode.ICEBALL ? owner.host.ice() == null || !owner.host.ice().stoppable(course.id())
                                : owner.host.spleef() == null || !owner.host.spleef().stoppable(course.id()))
                        .confirm(ctx.text("spleef.menu.stop"), ctx.text("qol.stop", "arena", course.name()))
                        .onClick(a -> { new GamesCommand(owner.host).arenas().stopActiveRound(a.player(), course); a.refresh(); return Result.ok(); }),
                Ui.button("action.reset-stats").label(ctx.text("spleef.menu.reset-stats")).danger()
                        .confirm(ctx.text("course.reset-confirm-title"), ctx.text("spleef.menu.reset-stats-confirm", "arena", course.name()))
                        .onClick(a -> { if (owner.host.spleefStats() != null) owner.host.spleefStats().reset(course.id()); if (owner.host.iceScores() != null) owner.host.iceScores().reset(course.id()); a.refresh(); return Result.ok(ctx.text("spleef.menu.reset-stats-done", "arena", course.name())); })));
    }

}
