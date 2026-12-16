package at.esoren.vystormminigames.ui;

import Vystorm.vystorm_core.panel.Panel;
import Vystorm.vystorm_core.panel.PanelAction;
import Vystorm.vystorm_core.panel.PanelContext;
import Vystorm.vystorm_core.panel.PanelSpec;
import Vystorm.vystorm_core.panel.Result;
import Vystorm.vystorm_core.panel.Ui;
import at.esoren.vystormminigames.course.Course;
import at.esoren.vystormminigames.course.Gate;
import at.esoren.vystormminigames.course.Rules;
import at.esoren.vystormminigames.run.MoveAdapter;
import at.esoren.vystormminigames.run.RunManager;
import java.io.IOException;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import org.bukkit.Location;
import org.bukkit.entity.Player;
import org.bukkit.potion.PotionEffect;

/**
 * The course menu of an admin (panel {@code vystormminigames:course}, argument = course id): every rule as one row of
 * a list section (name and one-line description in the viewer's language), the gates with teleport, move here and
 * delete, and the actions test run, open or close, edit kit, reset the leaderboard (with a confirmation). A change to
 * a rule that affects times starts a new leaderboard; the admin is told. Without a screen (no resource pack) the menu
 * is a chest ({@link CourseChest}), not Core's automatic dialog: a dialog puts every heading above every input, so the
 * rules would stand under "Actions". Server thread.
 */
public final class CourseMenu {
    public static final String PANEL = "course";

    private final Host host;
    /** The course each admin asked for last: Core's fallback only gets the player, not the panel argument. */
    private final java.util.Map<java.util.UUID, String> requested = new java.util.HashMap<>();

    public CourseMenu(Host host) { this.host = host; }

    /** Call before opening the panel for {@code courseId}, so the fallback chest knows the course. */
    public void opening(Player player, String courseId) { requested.put(player.getUniqueId(), courseId); }

    /** Core's fallback for admins without screens: the chest of the course asked for last. */
    void fallback(Player player) {
        String id = requested.remove(player.getUniqueId());
        Optional<Course> course = id == null ? Optional.empty() : host.courses().get(id);
        if (course.isEmpty()) { host.say(player, "course.unknown"); return; }
        host.openCourseChest(player, course.get());
    }

    /** Language key prefix of a rule: {@code rules.<kebab name>}. */
    public static String ruleKey(String component) { return "rules." + kebab(component); }

    /** Language key prefix of an elytra setting: {@code elytra-rules.<kebab name>}. */
    public static String elytraKey(String component) { return "elytra-rules." + kebab(component); }

    /** Rules rows an elytra course does not show: gliding is the point, rockets follow the elytra fireworks row. */
    static final java.util.Set<String> ELYTRA_HIDDEN = java.util.Set.of("elytra", "fireworks");

    /**
     * Rules rows a spleef arena does not show: there are no gates, times or finishes, gliding and rockets have no
     * place on a floor that breaks, and hiding the other players would hide the opponents.
     */
    static final java.util.Set<String> SPLEEF_HIDDEN = java.util.Set.of("elytra", "fireworks", "anyOrder", "resetPenaltyMillis", "timeLimitSeconds",
            "startByWalking", "restartOnStart", "finishMode", "finishCooldownSeconds", "finishCommands", "hidePlayers");

    /** Whether a rules row is hidden for this course's mode. */
    static boolean hidden(Course course, String rule) {
        return switch (course.mode()) {
            case ELYTRA -> ELYTRA_HIDDEN.contains(rule);
            case SPLEEF -> SPLEEF_HIDDEN.contains(rule);
            case ICEBALL -> true;   // the arena's own settings decide everything; the kit is the ice balls
            default -> false;
        };
    }

    /** Language key prefix of a spleef setting: {@code spleef-rules.<kebab name>}. */
    public static String spleefKey(String component) { return "spleef-rules." + kebab(component); }

    /** Language key prefix of an ice-ball setting: {@code iceball-rules.<kebab name>}. */
    public static String iceKey(String component) { return "iceball-rules." + kebab(component); }

    static String kebab(String camel) { return camel.replaceAll("([a-z])([A-Z])", "$1-$2").toLowerCase(Locale.ROOT); }

    public PanelSpec spec(Object title) {
        return PanelSpec.builder(String.valueOf(title))
                .access(p -> p.hasPermission(Host.ADMIN))
                .dialogFallback(true)
                .fallback(this::fallback)
                .render(ctx -> render(ctx, host.courses().editable(ctx.arg()).orElse(null)))
                .build();
    }

    public Panel render(PanelContext ctx, Course course) {
        if (course == null) return Panel.page(ctx.text("course.unknown")).children(Ui.text(ctx.text("course.unknown")));
        String state = ctx.text("state-name." + course.state().name().toLowerCase(Locale.ROOT));
        if (course.mode() == at.esoren.vystormminigames.course.Mode.ICEBALL) {
            Panel ice = Panel.page(ctx.text("iceball.menu.title", "arena", course.name())).size(Panel.Size.LARGE)
                    .subtitle(ctx.text("iceball.menu.subtitle", "state", state, "spawns", course.iceSpawns().size(), "refills", course.refills().size()));
            ice.child(iceSettings(ctx, course));
            ice.child(iceArena(ctx, course));
            ice.child(actions(ctx, course));
            return ice;
        }
        Panel page = course.mode() == at.esoren.vystormminigames.course.Mode.SPLEEF
                ? Panel.page(ctx.text("spleef.menu.title", "arena", course.name())).size(Panel.Size.LARGE)
                        .subtitle(ctx.text("spleef.menu.subtitle", "state", state, "spawns", course.spawns().size()))
                : Panel.page(ctx.text("course.title", "course", course.name())).size(Panel.Size.LARGE)
                        .subtitle(ctx.text("course.subtitle", "state", state, "gates", course.gates().size(), "version", course.layoutVersion()));
        page.child(rules(ctx, course));
        if (course.mode() == at.esoren.vystormminigames.course.Mode.ELYTRA) page.child(elytra(ctx, course));
        if (course.mode() == at.esoren.vystormminigames.course.Mode.SPLEEF) {
            page.child(spleef(ctx, course));
            page.child(arena(ctx, course));
        } else page.child(gates(ctx, course));
        page.child(actions(ctx, course));
        return page;
    }

    /** One row per spleef setting (spleef arenas). */
    Ui.Section spleef(PanelContext ctx, Course course) {
        Ui.Section section = Ui.section(ctx.text("course.spleef")).list();
        at.esoren.vystormminigames.course.SpleefSettings settings = course.spleef();
        String id = course.id();
        for (String name : at.esoren.vystormminigames.course.SpleefSettings.names()) {
            String key = spleefKey(name), element = "spleef." + kebab(name);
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
                        .onChange((a, v) -> setSpleef(a, id, name, split(v))));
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
        section.child(mode.onChange((a, v) -> change(a, id, c -> c.ice(c.ice().with("mode", v)))));
        for (String name : at.esoren.vystormminigames.course.IceSettings.names()) {
            if (!settings.applies(name)) continue;
            String key = iceKey(name), element = "iceball." + kebab(name);
            Class<?> type = at.esoren.vystormminigames.course.IceSettings.type(name);
            double[] r = at.esoren.vystormminigames.course.IceSettings.range(name);
            Ui.NumberField field = Ui.number(element, ctx.text(key + ".name")).range(r[0], r[1], r[2])
                    .value(((Number) settings.value(name)).doubleValue()).tooltip(ctx.text(key + ".desc"));
            if (type == double.class) field.decimals(1);
            section.child(field.onChange((a, v) -> change(a, id, c -> c.ice(c.ice().with(name, type == int.class ? (Object) (int) Math.round(v) : (Object) v)))));
        }
        return section;
    }

    /** The ice-ball arena: the round now, the spawn points and the refill points (each with its team, 0 = all). */
    Ui.Section iceArena(PanelContext ctx, Course course) {
        Ui.Section section = Ui.section(ctx.text("course.arena"));
        at.esoren.vystormminigames.iceball.IceRounds rounds = host.ice();
        if (rounds != null) {
            String state = rounds.state(course.id()).map(s -> s.name().toLowerCase(Locale.ROOT)).orElse("waiting");
            section.child(Ui.text(ctx.text("iceball.menu.round", "state", ctx.text("iceball.state." + state),
                    "joined", rounds.joined(course.id()).size(), "alive", rounds.alive(course.id()).size())));
        }
        spots(ctx, section, course, false);
        spots(ctx, section, course, true);
        return section;
    }

    private void spots(PanelContext ctx, Ui.Section section, Course course, boolean refill) {
        String kind = refill ? "refill" : "spawn";
        List<Course.Spot> list = refill ? course.refills() : course.iceSpawns();
        if (list.isEmpty()) section.child(Ui.text(ctx.text("iceball.menu.no-" + kind + "s")));
        for (int n = 1; n <= list.size(); n++) {
            int number = n;
            Course.Spot spot = list.get(n - 1);
            section.child(Ui.row().children(
                    Ui.text(ctx.text("iceball.menu." + kind + "-line", "n", n, "pos", GamesCommand.pos(spot.feet()))).grow(1),
                    Ui.number("ice-" + kind + "." + n + ".team", ctx.text("iceball.menu.team")).range(0, at.esoren.vystormminigames.course.IceSettings.MAX_TEAMS, 1)
                            .value(spot.team()).tooltip(ctx.text("iceball.menu.team-desc"))
                            .onChange((a, v) -> change(a, course.id(), c -> setSpot(c, refill, number, (int) Math.round(v)))),
                    Ui.button("ice-" + kind + "." + n + ".tp").label(ctx.text("course.gate-tp"))
                            .onClick(a -> { host.teleportTo(a.player(), course, new Course.Exit(spot.feet(), spot.yaw(), spot.pitch())); return Result.ok(); }),
                    Ui.button("ice-" + kind + "." + n + ".del").label(ctx.text("course.gate-delete")).danger()
                            .onClick(a -> change(a, course.id(), c -> setSpot(c, refill, number, -1)))));
        }
        section.child(Ui.row().children(Ui.button("ice-" + kind + ".add").label(ctx.text("iceball.menu." + kind + "-add")).tooltip(ctx.text("iceball.menu." + kind + "-add-desc"))
                .onClick(a -> {
                    Location here = a.player().getLocation();
                    if (!course.inRegion(MoveAdapter.vec(here)) || here.getWorld() == null || !here.getWorld().getName().equals(course.world()))
                        return Result.error(ctx.text("spleef.spawn.outside", "arena", course.name()));
                    return change(a, course.id(), c -> {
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

    private Result setSpleef(PanelAction a, String courseId, String name, Object value) {
        if (name.equals("floorMaterials") && value instanceof List<?> entries) {
            var invalid = invalidMaterials(entries);
            if (!invalid.isEmpty()) return Result.error(host.text(a.player(), "invalid-materials", "names", String.join(", ", invalid)));
        }
        try {
            host.courses().update(courseId, c -> c.spleef(c.spleef().with(name, value)));
            a.refresh();
            return Result.ok();
        } catch (IOException | IllegalArgumentException failure) { return Result.error(failure.getMessage()); }
    }

    /** The arena: its saved floor, the round now, the spawn points. */
    Ui.Section arena(PanelContext ctx, Course course) {
        Ui.Section section = Ui.section(ctx.text("course.arena"));
        at.esoren.vystormminigames.spleef.SpleefRounds rounds = host.spleef();
        java.util.Optional<at.esoren.vystormminigames.spleef.FloorTemplate> floor = rounds == null ? java.util.Optional.empty() : rounds.floor(course.id());
        String floorLine = floor.map(f -> ctx.text("spleef.menu.floor", "n", f.floorBlocks(), "layers", f.layers().size(), "y", (int) Math.floor(course.floorY())))
                .orElse(ctx.text("spleef.menu.no-floor"));
        if (course.floorStale()) floorLine = ctx.text("floor-stale", "arena", course.name());
        section.child(Ui.row().children(Ui.text(floorLine).grow(1),
                Ui.button("arena.floor").label(ctx.text("spleef.menu.save-floor")).tooltip(ctx.text("spleef.menu.save-floor-desc"))
                        .onClick(a -> { host.saveFloor(a.player(), course); a.refresh(); return Result.ok(); })));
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
                    Ui.text(ctx.text("spleef.menu.spawn-line", "n", n, "pos", GamesCommand.pos(spawn.feet()))).grow(1),
                    Ui.button("spawn." + n + ".tp").label(ctx.text("course.gate-tp")).onClick(a -> { host.teleportTo(a.player(), course, spawn); return Result.ok(); }),
                    Ui.button("spawn." + n + ".del").label(ctx.text("course.gate-delete")).danger()
                            .onClick(a -> change(a, course.id(), c -> {
                                List<Course.Exit> spawns = new ArrayList<>(c.spawns());
                                if (number <= spawns.size()) spawns.remove(number - 1);
                                c.spawns(spawns);
                            }))));
        }
        section.child(Ui.row().children(Ui.button("spawn.add").label(ctx.text("spleef.menu.spawn-add")).tooltip(ctx.text("spleef.menu.spawn-add-desc"))
                .onClick(a -> {
                    Location here = a.player().getLocation();
                    if (!course.inRegion(MoveAdapter.vec(here))) return Result.error(ctx.text("spleef.spawn.outside", "arena", course.name()));
                    return change(a, course.id(), c -> {
                        List<Course.Exit> spawns = new ArrayList<>(c.spawns());
                        spawns.add(new Course.Exit(MoveAdapter.vec(here), here.getYaw(), here.getPitch()));
                        c.spawns(spawns);
                    });
                })));
        return section;
    }

    /** One row per {@link Rules} component, in declaration order. */
    Ui.Section rules(PanelContext ctx, Course course) {
        Ui.Section section = Ui.section(ctx.text("course.rules")).list();
        Rules rules = course.rules();
        String id = course.id();
        for (String name : Rules.names()) {
            if (hidden(course, name)) continue;
            String key = ruleKey(name), element = "rule." + kebab(name);
            String label = ctx.text(key + ".name"), desc = ctx.text(key + ".desc");
            if (name.equals("pushing") && !host.pushingApplies(ctx.player())) desc = desc + " " + ctx.text(key + ".not-active");
            Class<?> type = Rules.type(name);
            Object value = rules.value(name);
            if (type == boolean.class) {
                section.child(Ui.toggle(element, label).description(desc).value((Boolean) value)
                        .onChange((a, v) -> set(a, id, name, v)));
            } else if (type == int.class) {
                int[] range = range(name);
                section.child(Ui.number(element, label).range(0, range[0], range[1]).value((Integer) value).tooltip(desc)
                        .onChange((a, v) -> set(a, id, name, (int) Math.round(v))));
            } else if (type.isEnum()) {
                Ui.Select select = Ui.select(element, label).tooltip(desc);
                for (Object constant : type.getEnumConstants()) {
                    String option = ((Enum<?>) constant).name().toLowerCase(Locale.ROOT);
                    select.option(option, ctx.component(key + ".values." + option));   // a component: on/off values carry the toggle colours
                }
                select.value(((Enum<?>) value).name().toLowerCase(Locale.ROOT));
                section.child(select.onChange((a, v) -> set(a, id, name, enumValue(type, v))));
            } else if (name.equals("kit")) {
                section.child(Ui.button(element).label(label).tooltip(desc, ctx.text("course.kit-count", "n", rules.kit().size()))
                        .onClick(a -> { a.closeAndThen(p -> host.openKitEditor(p, course)); return Result.ok(); }));
            } else if (name.equals("fixedEffects")) {
                section.child(Ui.button(element).label(label).tooltip(desc, ctx.text("course.effects-count", "n", rules.fixedEffects().size()))
                        .onClick(a -> set(a, id, name, effectsOf(a.player()))));
            } else {
                @SuppressWarnings("unchecked") List<String> list = (List<String>) value;
                section.child(Ui.input(element, label).value(String.join("; ", list)).maxLength(256).tooltip(desc)
                        .onChange((a, v) -> set(a, id, name, split(v))));
            }
        }
        return section;
    }

    /** One row per elytra setting (elytra courses). */
    Ui.Section elytra(PanelContext ctx, Course course) {
        Ui.Section section = Ui.section(ctx.text("course.elytra")).list();
        at.esoren.vystormminigames.course.ElytraSettings settings = course.elytra();
        String id = course.id();
        for (String name : at.esoren.vystormminigames.course.ElytraSettings.names()) {
            String key = elytraKey(name), element = "elytra." + kebab(name);
            String label = ctx.text(key + ".name"), desc = ctx.text(key + ".desc");
            Class<?> type = at.esoren.vystormminigames.course.ElytraSettings.type(name);
            Object value = settings.value(name);
            if (type == boolean.class) {
                section.child(Ui.toggle(element, label).description(desc).value((Boolean) value).onChange((a, v) -> setElytra(a, id, name, v)));
            } else if (type == int.class || type == double.class) {
                double[] r = elytraRange(name);
                Ui.NumberField field = Ui.number(element, label).range(r[0], r[1], r[2]).value(((Number) value).doubleValue()).tooltip(desc);
                if (type == double.class) field.decimals(2);
                section.child(field.onChange((a, v) -> setElytra(a, id, name, type == int.class ? (Object) (int) Math.round(v) : (Object) v)));
            } else {
                Ui.Select select = Ui.select(element, label).tooltip(desc);
                for (Object constant : type.getEnumConstants()) {
                    String option = ((Enum<?>) constant).name().toLowerCase(Locale.ROOT);
                    select.option(option, ctx.component(key + ".values." + option));   // a component: on/off values carry the toggle colours
                }
                select.value(((Enum<?>) value).name().toLowerCase(Locale.ROOT));
                section.child(select.onChange((a, v) -> setElytra(a, id, name, enumValue(type, v))));
            }
        }
        return section;
    }

    /** min, max, step of a number setting of elytra courses. */
    static double[] elytraRange(String name) {
        return switch (name) {
            case "boostCap" -> new double[]{at.esoren.vystormminigames.course.ElytraSettings.MIN_CAP, at.esoren.vystormminigames.course.ElytraSettings.MAX_CAP, 0.1};
            case "startSpeed" -> new double[]{0, at.esoren.vystormminigames.course.ElytraSettings.MAX_START, 0.1};
            case "rockets" -> new double[]{0, 64, 1};
            case "rocketPower" -> new double[]{1, 3, 1};
            default -> new double[]{0, 600_000, 500};
        };
    }

    private Result setElytra(PanelAction a, String courseId, String name, Object value) {
        try {
            boolean layout = host.courses().update(courseId, c -> c.elytra(c.elytra().with(name, value)));
            a.refresh();
            if (layout && a.player() != null) host.say(a.player(), "course.layout-changed", "version", host.courses().get(courseId).map(Course::layoutVersion).orElse(0));
            return Result.ok();
        } catch (IOException | IllegalArgumentException failure) { return Result.error(failure.getMessage()); }
    }

    /** The boost kind and strength of one ring (elytra courses). */
    private Result setBoost(PanelAction a, String courseId, int index, at.esoren.vystormminigames.course.Boost.Kind kind, Double strength) {
        return change(a, courseId, c -> {
            List<Gate> gates = new ArrayList<>(c.gates());
            if (index >= gates.size()) return;
            at.esoren.vystormminigames.course.Boost old = gates.get(index).boost();
            at.esoren.vystormminigames.course.Boost.Kind k = kind != null ? kind : old.none() ? at.esoren.vystormminigames.course.Boost.Kind.FACING : old.kind();
            double st = strength != null ? strength : old.none() ? at.esoren.vystormminigames.course.Boost.DEFAULT.strength() : old.strength();
            gates.set(index, gates.get(index).withBoost(new at.esoren.vystormminigames.course.Boost(k, st)));
            c.gates(gates);
        });
    }

    Ui.Section gates(PanelContext ctx, Course course) {
        Ui.Section section = Ui.section(ctx.text("course.gates"));
        section.child(Ui.button("gate.add").label(ctx.text("qol.gate")).onClick(a -> {
            a.closeAndThen(p -> host.nextTick(p, () -> host.openGateForm(p, course)));
            return Result.ok();
        }));
        if (course.gates().isEmpty()) section.child(Ui.text(ctx.text("course.no-gates")));
        for (Gate gate : course.gates()) {
            int i = gate.index();
            String kind = ctx.text("kind." + gate.kind().name().toLowerCase(Locale.ROOT));
            if (course.mode() == at.esoren.vystormminigames.course.Mode.ELYTRA && gate.shape() instanceof at.esoren.vystormminigames.course.GateShape.Ring) {
                Ui.Select boost = Ui.select("gate." + i + ".boost", ctx.text("course.boost"));
                for (at.esoren.vystormminigames.course.Boost.Kind k : at.esoren.vystormminigames.course.Boost.Kind.values())
                    boost.option(k.name().toLowerCase(Locale.ROOT), ctx.text("boost." + k.name().toLowerCase(Locale.ROOT)));
                boost.value(gate.boost().kind().name().toLowerCase(Locale.ROOT));
                double strength = gate.boost().none() ? at.esoren.vystormminigames.course.Boost.DEFAULT.strength() : gate.boost().strength();
                section.child(Ui.row().children(
                        boost.onChange((a, v) -> setBoost(a, course.id(), i, at.esoren.vystormminigames.course.Boost.Kind.valueOf(v.toUpperCase(Locale.ROOT)), null)),
                        Ui.number("gate." + i + ".strength", ctx.text("course.strength")).range(at.esoren.vystormminigames.course.Boost.MIN, at.esoren.vystormminigames.course.Boost.MAX, 0.05)
                                .decimals(2).value(strength).onChange((a, v) -> setBoost(a, course.id(), i, null, v))));
            }
            section.child(Ui.row().children(
                    Ui.text(ctx.text("course.gate-line", "n", i, "kind", kind)).grow(1),
                    Ui.button("gate." + i + ".tp").label(ctx.text("course.gate-tp")).onClick(a -> { host.teleportTo(a.player(), course, gate); return Result.ok(); }),
                    Ui.button("gate." + i + ".move").label(ctx.text("course.gate-move")).onClick(a -> move(a, course.id(), i)),
                    Ui.button("gate." + i + ".del").label(ctx.text("course.gate-delete")).danger()
                            .confirm(ctx.text("course.gate-delete"), ctx.text("course.gate-line", "n", i, "kind", kind))
                            .onClick(a -> change(a, course.id(), c -> c.gates(SetupWand.removeGate(c.gates(), i))))));
        }
        return section;
    }

    /** "Test run" in the screen: starts one tick later, once the closed screen has let the admin off its seat. */
    void testRunAfterScreen(Player player, String courseId) {
        host.nextTick(player, () -> {
            if (player.isOnline()) host.courses().editable(courseId).ifPresent(c -> host.startRun(player, c, RunManager.StartCause.TEST));
        });
    }

    Ui.Section actions(PanelContext ctx, Course course) {
        boolean open = course.state() == Course.State.OPEN;
        Ui.Section section = Ui.section(ctx.text("course.actions"));
        if (course.mode().arena()) return arenaActions(ctx, course, section, open);
        if (course.mode() == at.esoren.vystormminigames.course.Mode.ELYTRA)
            section.child(Ui.row().children(Ui.button("action.check").label(ctx.text("course.check")).tooltip(ctx.text("course.check-desc"))
                    .onClick(a -> { host.checkCourse(a.player(), course); return Result.ok(); })));
        return section.children(Ui.row().children(
                Ui.button("action.test").label(ctx.text("course.test")).primary()
                        .onClick(a -> { a.closeAndThen(p -> testRunAfterScreen(p, course.id())); return Result.ok(); }),
                Ui.button(open ? "action.close" : "action.open").label(ctx.text(open ? "course.close" : "course.open"))
                        .onClick(a -> {
                            if (!open && !GamesCommand.unsafePositions(course).isEmpty())
                                return Result.error(ctx.text("unsafe-gates", "positions", GamesCommand.unsafePositions(course)));
                            String refused = open ? null : openRefusal(course);
                            if (refused != null) return Result.error(ctx.text(refused));
                            return change(a, course.id(), c -> c.state(open ? Course.State.CLOSED : Course.State.OPEN));
                        }),
                Ui.button("action.reset-board").label(ctx.text("course.reset-board")).danger()
                        .confirm(ctx.text("course.reset-confirm-title"), ctx.text("course.reset-confirm", "course", course.name()))
                        .onClick(a -> { host.boards().reset(course.id()); a.refresh(); return Result.ok(ctx.text("course.reset-done", "course", course.name())); })),
                removeTimes(ctx, course));
    }

    /** Shown times an admin may remove one by one (a cheated or bugged run), each with a confirmation. */
    static final int REMOVABLE_TIMES = 5;

    Ui.Box removeTimes(PanelContext ctx, Course course) {
        List<at.esoren.vystormminigames.board.Leaderboards.Entry> top = host.boards().top(course.id(), REMOVABLE_TIMES);
        Ui.Box row = Ui.row().wrap();
        if (top.isEmpty()) return row;
        row.child(Ui.text(ctx.text("course.remove-time")));
        int rank = 0;
        for (var entry : top) {
            rank++;
            String shown = ctx.text("course.remove-time-entry", "rank", rank, "player", entry.name(), "time", at.esoren.vystormminigames.board.Times.format(entry.millis()));
            row.child(Ui.button("action.remove-time." + entry.player()).label(shown).danger()
                    .confirm(ctx.text("course.remove-time-title"), ctx.text("course.remove-time-confirm", "player", entry.name(), "course", course.name()))
                    .onClick(a -> {
                        boolean removed = host.boards().removePlayer(course.id(), entry.player());
                        a.refresh();
                        return removed ? Result.ok(ctx.text("course.remove-time-done", "player", entry.name(), "course", course.name())) : Result.error(ctx.text("course.remove-time-gone"));
                    }));
        }
        return row;
    }

    /** The actions of an arena: test round, open or close, end the round now, reset the statistics. */
    private Ui.Section arenaActions(PanelContext ctx, Course course, Ui.Section section, boolean open) {
        return section.children(Ui.row().children(
                Ui.button("action.test").label(ctx.text("spleef.menu.test")).primary().tooltip(ctx.text("spleef.menu.test-desc"))
                        .onClick(a -> { a.closeAndThen(p -> host.nextTick(p, () -> { if (p.isOnline()) {
                            if (course.mode() == at.esoren.vystormminigames.course.Mode.ICEBALL) GamesCommand.testIce(host, p, course);
                            else GamesCommand.testRound(host, p, course);
                        } })); return Result.ok(); }),
                Ui.button(open ? "action.close" : "action.open").label(ctx.text(open ? "course.close" : "course.open"))
                        .onClick(a -> {
                            if (!open && !GamesCommand.unsafePositions(course).isEmpty())
                                return Result.error(ctx.text("unsafe-gates", "positions", GamesCommand.unsafePositions(course)));
                            String refused = open ? null : openRefusal(host, course);
                            if (refused != null) return Result.error(ctx.text(refused, "arena", course.name()));
                            return change(a, course.id(), c -> c.state(open ? Course.State.CLOSED : Course.State.OPEN));
                        }),
                Ui.button("action.stop-round").label(ctx.text("spleef.menu.stop"))
                        .disabled(course.mode() == at.esoren.vystormminigames.course.Mode.ICEBALL ? host.ice() == null || !host.ice().stoppable(course.id())
                                : host.spleef() == null || !host.spleef().stoppable(course.id()))
                        .confirm(ctx.text("spleef.menu.stop"), ctx.text("qol.stop", "arena", course.name()))
                        .onClick(a -> { new GamesCommand(host).stopActiveRound(a.player(), course); a.refresh(); return Result.ok(); }),
                Ui.button("action.reset-stats").label(ctx.text("spleef.menu.reset-stats")).danger()
                        .confirm(ctx.text("course.reset-confirm-title"), ctx.text("spleef.menu.reset-stats-confirm", "arena", course.name()))
                        .onClick(a -> { if (host.spleefStats() != null) host.spleefStats().reset(course.id()); if (host.iceScores() != null) host.iceScores().reset(course.id()); a.refresh(); return Result.ok(ctx.text("spleef.menu.reset-stats-done", "arena", course.name())); })));
    }

    /** Why "Open" refuses, also for arenas (a region and a saved floor); null when the course can open. */
    static String openRefusal(Host host, Course course) {
        String arena = GamesCommand.arenaRefusal(host, course);
        return arena != null ? arena : course.mode().arena() ? null : openRefusal(course);
    }

    /**
     * Why the "Open" button refuses (a language key of the menu), or null when the course can open: it needs a region,
     * a start and a finish, and an elytra course needs the course elytra or a glider in the kit.
     */
    static String openRefusal(Course course) {
        if (!GamesCommand.playable(course)) return "course.cannot-open";
        if (!at.esoren.vystormminigames.elytra.CourseItems.canGlide(course)) return "course.no-glider";
        return null;
    }

    // ------------------------------------------------------------------ changes

    /** Sets one rule; returns whether the change started a new leaderboard (a timing rule). */
    public static boolean setRule(Host host, String courseId, String name, Object value) throws IOException {
        return host.courses().update(courseId, c -> c.rules(c.rules().with(name, value)));
    }

    private Result set(PanelAction a, String courseId, String name, Object value) {
        try {
            boolean layout = setRule(host, courseId, name, value);
            a.refresh();
            if (layout && a.player() != null) host.say(a.player(), "course.layout-changed", "version", host.courses().get(courseId).map(Course::layoutVersion).orElse(0));
            return Result.ok();
        } catch (IOException | IllegalArgumentException failure) {
            return Result.error(failure.getMessage());
        }
    }

    private Result change(PanelAction a, String courseId, java.util.function.Consumer<Course> change) {
        try {
            host.courses().update(courseId, change);
            a.refresh();
            return Result.ok();
        } catch (IOException | IllegalArgumentException failure) { return Result.error(failure.getMessage()); }
    }

    private Result move(PanelAction a, String courseId, int index) {
        Player player = a.player();
        Location at = player.getLocation();
        Course course = host.courses().editable(courseId).orElse(null);
        if (course == null || at.getWorld() == null || !at.getWorld().getName().equals(course.world()))
            return Result.error(host.text(player, "exit.other-world", "course", courseId));
        return change(a, courseId, c -> {
            List<Gate> gates = new ArrayList<>(c.gates());
            if (index < gates.size()) gates.set(index, SetupWand.moved(c, gates.get(index), MoveAdapter.vec(at), at.getYaw(), at.getPitch()));
            c.gates(gates);
        });
    }

    static int[] range(String name) {
        return switch (name) {
            case "resetPenaltyMillis" -> new int[]{600_000, 500};
            default -> new int[]{86_400, 10};
        };
    }

    @SuppressWarnings({"unchecked", "rawtypes"})
    static Object enumValue(Class<?> type, String option) { return Enum.valueOf((Class) type, option.toUpperCase(Locale.ROOT)); }

    static List<String> split(String text) {
        if (text == null || text.isBlank()) return List.of();
        return Arrays.stream(text.split(";")).map(String::strip).filter(s -> !s.isEmpty()).toList();
    }

    static List<Map<String, Object>> effectsOf(Player player) {
        List<Map<String, Object>> out = new ArrayList<>();
        if (player == null) return out;
        for (PotionEffect effect : player.getActivePotionEffects()) out.add(effect.serialize());
        return out;
    }

    /** The course an admin edits, if any (for the wand and the preview). */
    public static Optional<Course> edited(Host host, Player player) {
        return host.wand().editing(player.getUniqueId()).flatMap(id -> host.courses().editable(id));
    }
}
