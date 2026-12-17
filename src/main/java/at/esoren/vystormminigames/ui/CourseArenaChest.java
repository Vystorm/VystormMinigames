package at.esoren.vystormminigames.ui;

import at.esoren.vystormminigames.command.ArenaCommands;
import at.esoren.vystormminigames.command.GamesCommand;
import at.esoren.vystormminigames.course.Course;
import at.esoren.vystormminigames.course.Mode;
import at.esoren.vystormminigames.course.internal.CourseGeometry;
import at.esoren.vystormminigames.run.MoveAdapter;
import java.io.IOException;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import org.bukkit.Location;
import org.bukkit.entity.Player;
import at.esoren.vystormminigames.ui.CourseChest.*;

/**
 * The arena pages of one {@link CourseChest} menu (the chest fallback of the course panel): spleef and ice-ball
 * settings and the arena actions. Server thread only.
 */
final class CourseArenaChest {
    private final CourseChest owner;

    CourseArenaChest(CourseChest owner) { this.owner = owner; }

    void spleef(List<Item> out, Player viewer, Course course) {
        at.esoren.vystormminigames.course.SpleefSettings settings = course.spleef();
        String id = course.id();
        for (String name : at.esoren.vystormminigames.course.SpleefSettings.names()) {
            String key = CourseMenu.spleefKey(name), element = "spleef." + CourseMenu.kebab(name);
            String label = owner.host.text(viewer, key + ".name"), desc = owner.host.text(viewer, key + ".desc");
            Class<?> type = at.esoren.vystormminigames.course.SpleefSettings.type(name);
            Object value = settings.value(name);
            if (name.equals("statsMinPlayers") && settings.statsMinPlayers() > settings.maxPlayers()) desc = owner.host.text(viewer, "stats-threshold");
            if (type == int.class || type == double.class) {
                double[] r = CourseMenu.spleefRange(name);
                double v = ((Number) value).doubleValue();
                String shown = type == int.class ? Long.toString(Math.round(v)) : String.format(Locale.ROOT, "%.1f", v);
                String stepText = type == int.class ? Long.toString(Math.round(r[2])) : String.format(Locale.ROOT, "%.1f", r[2]);
                out.add(new Item(element, Icon.NUMBER, CourseChest.TEXT + label, CourseChest.lore(CourseChest.CHOICE + shown, desc, owner.host.text(viewer, "course.chest.hint-number", "step", stepText)),
                        (p, click) -> {
                            double next = CourseChest.step(v, r[2], r[0], r[1], click);
                            return spleefSetting(p, id, name, type == int.class ? (Object) (int) Math.round(next) : (Object) (Math.round(next * 10) / 10.0));
                        }));
            } else {
                @SuppressWarnings("unchecked") List<String> list = (List<String>) value;
                out.add(new Item(element, Icon.TEXT, CourseChest.TEXT + label, CourseChest.lore(CourseChest.TEXT + String.join("; ", list).toLowerCase(Locale.ROOT), desc, owner.host.text(viewer, "qol.edit")), (p, click) -> Outcome.close(next -> owner.host.openEntries(next, course, name))));
            }
        }
    }

    void arena(List<Item> out, Player viewer, Course course, String armedId) {
        String id = course.id();
        at.esoren.vystormminigames.spleef.SpleefRounds rounds = owner.host.spleef();
        java.util.Optional<at.esoren.vystormminigames.spleef.FloorTemplate> floor = rounds == null ? java.util.Optional.empty() : rounds.floor(id);
        String floorLine = floor.map(f -> owner.host.text(viewer, "spleef.menu.floor", "n", f.floorBlocks(), "layers", f.layers().size(), "y", (int) Math.floor(course.floorY())))
                .orElse(owner.host.text(viewer, "spleef.menu.no-floor"));
        if (course.floorStale()) floorLine = owner.host.text(viewer, "floor-stale", "arena", course.name());
        out.add(new Item("arena.floor", Icon.CHECK, CourseChest.TEXT + owner.host.text(viewer, "spleef.menu.save-floor"), CourseChest.lore(CourseChest.CHOICE + floorLine, owner.host.text(viewer, "spleef.menu.save-floor-desc"), null),
                (p, click) -> { owner.host.saveFloor(p, course); return Outcome.REFRESH; }));
        if (rounds != null) {
            String state = rounds.state(id).map(s -> s.name().toLowerCase(Locale.ROOT)).orElse("waiting");
            out.add(new Item("arena.round", Icon.NOTE, CourseChest.DESC + owner.host.text(viewer, "spleef.menu.round", "state", owner.host.text(viewer, "spleef.state." + state) + (state.equals("restoring") ? " " + rounds.restorePercent(id) + "%" : ""),
                    "queue", rounds.queue(id).size(), "alive", rounds.alive(id).size()), List.of(), null));
        }
        for (int n = 1; n <= course.spawns().size(); n++) {
            int number = n;
            Course.Exit spawn = course.spawns().get(n - 1);
            String element = "spawn." + n;
            List<String> lore = new ArrayList<>();
            lore.add(CourseChest.DESC + owner.host.text(viewer, "spleef.menu.hint-spawn"));
            if (element.equals(armedId)) lore.add(CourseChest.OFF + owner.host.text(viewer, "course.chest.confirm-delete"));
            out.add(new Item(element, Icon.GATE, CourseChest.TEXT + owner.host.text(viewer, "spleef.menu.spawn-line", "n", n, "pos", CourseGeometry.pos(spawn.feet())), lore, (p, click) -> {
                if (click == Click.SHIFT_RIGHT) {
                    if (!element.equals(owner.armed.get(p.getUniqueId()))) { owner.armed.put(p.getUniqueId(), element); return Outcome.REFRESH; }
                    owner.armed.remove(p.getUniqueId());
                    return owner.change(p, id, c -> {
                        List<Course.Exit> spawns = new ArrayList<>(c.spawns());
                        if (number <= spawns.size()) spawns.remove(number - 1);
                        c.spawns(spawns);
                    });
                }
                owner.armed.remove(p.getUniqueId());
                return Outcome.close(next -> owner.host.teleportTo(next, course, spawn));
            }));
        }
        out.add(new Item("spawn.add", Icon.GATE, CourseChest.TEXT + owner.host.text(viewer, "spleef.menu.spawn-add"), List.of(CourseChest.DESC + owner.host.text(viewer, "spleef.menu.spawn-add-desc")), (p, click) -> {
            Location here = p.getLocation();
            if (!course.inRegion(MoveAdapter.vec(here))) { owner.host.say(p, "spleef.spawn.outside", "arena", course.name()); return Outcome.REFRESH; }
            return owner.change(p, id, c -> {
                List<Course.Exit> spawns = new ArrayList<>(c.spawns());
                spawns.add(new Course.Exit(MoveAdapter.vec(here), here.getYaw(), here.getPitch()));
                c.spawns(spawns);
            });
        }));
    }

    void ice(List<Item> out, Player viewer, Course course) {
        at.esoren.vystormminigames.course.IceSettings settings = course.ice();
        String id = course.id();
        // the kind of round first: elimination (hearts) or highscore (points on the timer); a click switches
        at.esoren.vystormminigames.course.IceSettings.Play play = settings.mode();
        out.add(new Item("iceball.mode", Icon.CHOICE, CourseChest.TEXT + owner.host.text(viewer, "iceball-rules.mode.name"),
                CourseChest.lore(owner.choice(viewer, "iceball-rules.mode", play), owner.host.text(viewer, "iceball-rules.mode.desc"), owner.host.text(viewer, "course.chest.hint-choice")),
                (p, click) -> owner.change(p, id, c -> c.ice(c.ice().with("mode", play == at.esoren.vystormminigames.course.IceSettings.Play.ELIMINATION
                        ? at.esoren.vystormminigames.course.IceSettings.Play.HIGHSCORE : at.esoren.vystormminigames.course.IceSettings.Play.ELIMINATION)))));
        for (String name : at.esoren.vystormminigames.course.IceSettings.names()) {
            if (!settings.applies(name)) continue;
            String key = CourseMenu.iceKey(name), element = "iceball." + CourseMenu.kebab(name);
            Class<?> type = at.esoren.vystormminigames.course.IceSettings.type(name);
            double[] r = at.esoren.vystormminigames.course.IceSettings.range(name);
            double v = ((Number) settings.value(name)).doubleValue();
            String shown = type == int.class ? Long.toString(Math.round(v)) : String.format(Locale.ROOT, "%.1f", v);
            String stepText = type == int.class ? Long.toString(Math.round(r[2])) : String.format(Locale.ROOT, "%.1f", r[2]);
            out.add(new Item(element, Icon.NUMBER, CourseChest.TEXT + owner.host.text(viewer, key + ".name"), CourseChest.lore(CourseChest.CHOICE + shown, owner.host.text(viewer, key + ".desc"),
                    owner.host.text(viewer, "course.chest.hint-number", "step", stepText)), (p, click) -> {
                        double next = CourseChest.step(v, r[2], r[0], r[1], click);
                        return owner.change(p, id, c -> c.ice(c.ice().with(name, type == int.class ? (Object) (int) Math.round(next) : (Object) (Math.round(next * 2) / 2.0))));
                    }));
        }
    }

    /** The spawn or refill points: a click teleports, right click changes the team, shift-right twice removes. */
    void iceArena(List<Item> out, Player viewer, Course course, String armedId, boolean refill) {
        String id = course.id(), kind = refill ? "refill" : "spawn";
        List<Course.Spot> list = refill ? course.refills() : course.iceSpawns();
        for (int n = 1; n <= list.size(); n++) {
            int number = n;
            Course.Spot spot = list.get(n - 1);
            String element = "ice-" + kind + "." + n;
            List<String> lore = new ArrayList<>();
            lore.add(CourseChest.CHOICE + owner.host.text(viewer, "iceball.menu.team") + ": " + spot.team());
            lore.add(CourseChest.DESC + owner.host.text(viewer, "iceball.menu.hint-spot"));
            if (element.equals(armedId)) lore.add(CourseChest.OFF + owner.host.text(viewer, "course.chest.confirm-delete"));
            out.add(new Item(element, Icon.GATE, CourseChest.TEXT + owner.host.text(viewer, "iceball.menu." + kind + "-line", "n", n, "pos", CourseGeometry.pos(spot.feet())), lore, (p, click) -> {
                if (click == Click.SHIFT_RIGHT) {
                    if (!element.equals(owner.armed.get(p.getUniqueId()))) { owner.armed.put(p.getUniqueId(), element); return Outcome.REFRESH; }
                    owner.armed.remove(p.getUniqueId());
                    return owner.change(p, id, c -> CourseMenu.setSpot(c, refill, number, -1));
                }
                owner.armed.remove(p.getUniqueId());
                if (click == Click.RIGHT) return owner.change(p, id, c -> CourseMenu.setSpot(c, refill, number, (spot.team() + 1) % (at.esoren.vystormminigames.course.IceSettings.MAX_TEAMS + 1)));
                return Outcome.close(next -> owner.host.teleportTo(next, course, new Course.Exit(spot.feet(), spot.yaw(), spot.pitch())));
            }));
        }
        out.add(new Item("ice-" + kind + ".add", Icon.GATE, CourseChest.TEXT + owner.host.text(viewer, "iceball.menu." + kind + "-add"), List.of(CourseChest.DESC + owner.host.text(viewer, "iceball.menu." + kind + "-add-desc")), (p, click) -> {
            Location here = p.getLocation();
            if (!course.inRegion(MoveAdapter.vec(here)) || here.getWorld() == null || !here.getWorld().getName().equals(course.world())) {
                owner.host.say(p, "spleef.spawn.outside", "arena", course.name()); return Outcome.REFRESH;
            }
            return owner.change(p, id, c -> {
                List<Course.Spot> spots = new ArrayList<>(refill ? c.refills() : c.iceSpawns());
                spots.add(new Course.Spot(MoveAdapter.vec(here), here.getYaw(), here.getPitch(), 0));
                if (refill) c.refills(spots); else c.iceSpawns(spots);
            });
        }));
    }

    void arenaActions(List<Item> out, Player viewer, Course course, String armedId) {
        boolean open = course.state() == Course.State.OPEN;
        String id = course.id();
        out.add(new Item("action.test", Icon.TEST, CourseChest.TEXT + owner.host.text(viewer, "spleef.menu.test"), List.of(CourseChest.DESC + owner.host.text(viewer, "spleef.menu.test-desc")),
                (p, click) -> Outcome.close(next -> {
                    if (course.mode() == Mode.ICEBALL) ArenaCommands.testIce(owner.host, next, course);
                    else ArenaCommands.testRound(owner.host, next, course);
                })));
        out.add(new Item(open ? "action.close" : "action.open", open ? Icon.CLOSE : Icon.OPEN, CourseChest.TEXT + owner.host.text(viewer, open ? "course.close" : "course.open"), List.of(),
                (p, click) -> {
                    if (!open && !CourseGeometry.unsafePositions(course).isEmpty()) {
                        owner.host.say(p, "unsafe-gates", "positions", CourseGeometry.unsafePositions(course)); return Outcome.REFRESH;
                    }
                    String refused = open ? null : CourseMenu.openRefusal(owner.host, course);
                    if (refused != null) { owner.host.say(p, refused, "arena", course.name()); return Outcome.REFRESH; }
                    return owner.change(p, id, c -> c.state(open ? Course.State.CLOSED : Course.State.OPEN));
                }));
        out.add(new Item("action.stop-round", Icon.CLOSE, CourseChest.TEXT + owner.host.text(viewer, "spleef.menu.stop"), List.of(),
                (course.mode() == Mode.ICEBALL ? owner.host.ice() == null || !owner.host.ice().stoppable(id) : owner.host.spleef() == null || !owner.host.spleef().stoppable(id)) ? null :
                (p, click) -> Outcome.close(next -> owner.host.confirm(next, owner.host.text(next, "spleef.menu.stop"),
                        owner.host.text(next, "qol.stop", "arena", course.name()), () -> new GamesCommand(owner.host).arenas().stopActiveRound(next, course),
                        () -> owner.host.openCourseMenu(next, course)))));
        boolean confirm = "action.reset-stats".equals(armedId);
        List<String> lore = new ArrayList<>(List.of(CourseChest.DESC + owner.host.text(viewer, "spleef.menu.reset-stats-confirm", "arena", course.name())));
        lore.add(confirm ? CourseChest.OFF + owner.host.text(viewer, "course.chest.confirm") : CourseChest.HINT + owner.host.text(viewer, "course.chest.hint-twice"));
        out.add(new Item("action.reset-stats", Icon.DANGER, CourseChest.OFF + owner.host.text(viewer, "spleef.menu.reset-stats"), lore, (p, click) -> {
            if (!"action.reset-stats".equals(owner.armed.get(p.getUniqueId()))) { owner.armed.put(p.getUniqueId(), "action.reset-stats"); return Outcome.REFRESH; }
            owner.armed.remove(p.getUniqueId());
            if (owner.host.spleefStats() != null) owner.host.spleefStats().reset(id);
            if (owner.host.iceScores() != null) owner.host.iceScores().reset(id);
            owner.host.say(p, "spleef.menu.reset-stats-done", "arena", course.name());
            return Outcome.REFRESH;
        }));
    }

    Outcome spleefSetting(Player p, String courseId, String name, Object value) {
        try { owner.host.courses().update(courseId, c -> c.spleef(c.spleef().with(name, value))); }
        catch (IOException | IllegalArgumentException failure) { owner.host.say(p, "save-failed"); }
        return Outcome.REFRESH;
    }

}
