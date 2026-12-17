package at.esoren.vystormminigames.ui;

import at.esoren.vystormminigames.course.Boost;
import at.esoren.vystormminigames.course.Course;
import at.esoren.vystormminigames.course.ElytraSettings;
import at.esoren.vystormminigames.course.Gate;
import at.esoren.vystormminigames.course.GateShape;
import at.esoren.vystormminigames.course.Mode;
import at.esoren.vystormminigames.course.Rules;
import at.esoren.vystormminigames.course.internal.CourseGeometry;
import at.esoren.vystormminigames.run.MoveAdapter;
import at.esoren.vystormminigames.run.RunManager;
import java.io.IOException;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.UUID;
import java.util.function.Consumer;
import org.bukkit.ChatColor;
import org.bukkit.Location;
import org.bukkit.entity.Player;

/**
 * The course menu as a chest, for admins without screens (no resource pack). Core's automatic Paper dialog cannot keep
 * the order of the screen: a vanilla dialog has one list of texts (every section title and gate line) above one list
 * of inputs (every toggle, number and choice) above the buttons, so the rules would all stand under "Actions". The
 * chest keeps the screen's order: a title item per section (rules, elytra, gates, actions), then one item per row in
 * the same order as on the screen. Name = the rule, lore = its value, description and what a click does.
 * Server thread.
 */
public final class CourseChest {
    /** Mouse buttons a chest click reports, without the inventory-only kinds. */
    public enum Click { LEFT, RIGHT, SHIFT_LEFT, SHIFT_RIGHT;
        boolean shift() { return this == SHIFT_LEFT || this == SHIFT_RIGHT; }
        boolean right() { return this == RIGHT || this == SHIFT_RIGHT; }
    }

    /** What an item looks like; the plugin maps it to a material. */
    public enum Icon { SECTION, ON, OFF, CHOICE, NUMBER, TEXT, KIT, EFFECTS, GATE, BOOST, CHECK, TEST, OPEN, CLOSE, DANGER, NOTE }

    /** After a click: refill the chest, or close it and then run {@code next} (may be null). */
    public record Outcome(boolean close, Consumer<Player> next) {
        public static final Outcome REFRESH = new Outcome(false, null);
        public static Outcome close(Consumer<Player> next) { return new Outcome(true, next); }
    }

    public interface Handler { Outcome click(Player player, Click click); }

    /** One item: name and lore are finished texts (with colour codes); {@code handler} null = nothing to click. */
    public record Item(String id, Icon icon, String name, List<String> lore, Handler handler) {}

    /** Items per page: five rows; the sixth row holds the page buttons. */
    public static final int PER_PAGE = 45;

    static final String ON = ChatColor.GREEN.toString(), OFF = ChatColor.RED.toString(), CHOICE = ChatColor.GOLD.toString(),
            TEXT = ChatColor.WHITE.toString(), DESC = ChatColor.GRAY.toString(), HINT = ChatColor.DARK_GRAY.toString(),
            TITLE = ChatColor.YELLOW.toString();

    final Host host;
    /** Item id a player clicked once on a delete or reset item: the second click does it. */
    final Map<UUID, String> armed = new java.util.concurrent.ConcurrentHashMap<>();

    final CourseArenaChest arenaPages = new CourseArenaChest(this);

    public CourseChest(Host host) { this.host = host; }

    /** Every item of the course in screen order. */
    public List<Item> items(Player viewer, Course course) {
        List<Item> out = new ArrayList<>();
        String armedId = viewer == null ? null : armed.get(viewer.getUniqueId());
        if (course.mode() == Mode.ICEBALL) {
            section(out, viewer, "course.iceball");
            ice(out, viewer, course);
            section(out, viewer, "course.arena");
            iceArena(out, viewer, course, armedId, false);
            iceArena(out, viewer, course, armedId, true);
            section(out, viewer, "course.actions");
            arenaActions(out, viewer, course, armedId);
            return out;
        }
        section(out, viewer, "course.rules");
        rules(out, viewer, course);
        if (course.mode() == Mode.ELYTRA) {
            section(out, viewer, "course.elytra");
            elytra(out, viewer, course);
        }
        if (course.mode() == Mode.SPLEEF) {
            section(out, viewer, "course.spleef");
            spleef(out, viewer, course);
            section(out, viewer, "course.arena");
            arena(out, viewer, course, armedId);
            section(out, viewer, "course.actions");
            arenaActions(out, viewer, course, armedId);
            return out;
        }
        section(out, viewer, "course.gates");
        gates(out, viewer, course, armedId);
        section(out, viewer, "course.actions");
        actions(out, viewer, course, armedId);
        return out;
    }

    // the arena pages (spleef, ice ball): CourseArenaChest
    void spleef(List<Item> out, Player viewer, Course course) { arenaPages.spleef(out, viewer, course); }
    void arena(List<Item> out, Player viewer, Course course, String armedId) { arenaPages.arena(out, viewer, course, armedId); }
    void ice(List<Item> out, Player viewer, Course course) { arenaPages.ice(out, viewer, course); }
    void iceArena(List<Item> out, Player viewer, Course course, String armedId, boolean refill) { arenaPages.iceArena(out, viewer, course, armedId, refill); }
    void arenaActions(List<Item> out, Player viewer, Course course, String armedId) { arenaPages.arenaActions(out, viewer, course, armedId); }

    /** The items of one page (0-based, clamped). */
    public static <T> List<T> page(List<T> items, int page) {
        int pages = pages(items);
        int p = Math.max(0, Math.min(page, pages - 1));
        return items.subList(p * PER_PAGE, Math.min(items.size(), (p + 1) * PER_PAGE));
    }

    public static int pages(List<?> items) { return Math.max(1, (items.size() + PER_PAGE - 1) / PER_PAGE); }

    /** The chest closed: a half-done delete or reset is forgotten. */
    public void closed(Player player) { if (player != null) armed.remove(player.getUniqueId()); }

    // ------------------------------------------------------------------ sections

    private void section(List<Item> out, Player viewer, String key) {
        out.add(new Item("section." + key, Icon.SECTION, TITLE + host.text(viewer, key), List.of(), null));
    }

    private void rules(List<Item> out, Player viewer, Course course) {
        Rules rules = course.rules();
        String id = course.id();
        for (String name : Rules.names()) {
            if (CourseMenu.hidden(course, name)) continue;
            String key = CourseMenu.ruleKey(name), element = "rule." + CourseMenu.kebab(name);
            String label = host.text(viewer, key + ".name"), desc = host.text(viewer, key + ".desc");
            if (name.equals("pushing") && !host.pushingApplies(viewer)) desc = desc + " " + host.text(viewer, key + ".not-active");
            Class<?> type = Rules.type(name);
            Object value = rules.value(name);
            if (type == boolean.class) {
                boolean on = (Boolean) value;
                out.add(new Item(element, on ? Icon.ON : Icon.OFF, TEXT + label, lore(onOff(viewer, on), desc, host.text(viewer, "course.chest.hint-toggle")),
                        (p, click) -> rule(p, id, name, !on)));
            } else if (type == int.class) {
                int[] range = CourseMenu.range(name);
                int v = (Integer) value;
                out.add(new Item(element, Icon.NUMBER, TEXT + label, lore(CHOICE + v, desc, host.text(viewer, "course.chest.hint-number", "step", range[1])),
                        (p, click) -> rule(p, id, name, (int) step(v, range[1], 0, range[0], click))));
            } else if (type.isEnum()) {
                Enum<?> current = (Enum<?>) value;
                out.add(new Item(element, Icon.CHOICE, TEXT + label, lore(choice(viewer, key, current), desc, host.text(viewer, "course.chest.hint-choice")),
                        (p, click) -> rule(p, id, name, cycle(type, current, click))));
            } else if (name.equals("kit")) {
                out.add(new Item(element, Icon.KIT, TEXT + label, lore(CHOICE + host.text(viewer, "course.kit-count", "n", rules.kit().size()), desc,
                        host.text(viewer, "course.chest.hint-kit")), (p, click) -> Outcome.close(next -> host.openKitEditor(next, course))));
            } else if (name.equals("fixedEffects")) {
                out.add(new Item(element, Icon.EFFECTS, TEXT + label, lore(CHOICE + host.text(viewer, "course.effects-count", "n", rules.fixedEffects().size()), desc,
                        host.text(viewer, "course.chest.hint-effects")), (p, click) -> rule(p, id, name, CourseMenu.effectsOf(p))));
            } else {
                @SuppressWarnings("unchecked") List<String> list = (List<String>) value;
                String shown = list.isEmpty() ? HINT + "–" : TEXT + String.join("; ", list);
                out.add(new Item(element, Icon.TEXT, TEXT + label, lore(shown, desc, host.text(viewer, "qol.edit")), (p, click) -> Outcome.close(next -> host.openEntries(next, course, name))));
            }
        }
    }

    private void elytra(List<Item> out, Player viewer, Course course) {
        ElytraSettings settings = course.elytra();
        String id = course.id();
        for (String name : ElytraSettings.names()) {
            String key = CourseMenu.elytraKey(name), element = "elytra." + CourseMenu.kebab(name);
            String label = host.text(viewer, key + ".name"), desc = host.text(viewer, key + ".desc");
            Class<?> type = ElytraSettings.type(name);
            Object value = settings.value(name);
            if (type == boolean.class) {
                boolean on = (Boolean) value;
                out.add(new Item(element, on ? Icon.ON : Icon.OFF, TEXT + label, lore(onOff(viewer, on), desc, host.text(viewer, "course.chest.hint-toggle")),
                        (p, click) -> elytraSetting(p, id, name, !on)));
            } else if (type == int.class || type == double.class) {
                double[] r = CourseMenu.elytraRange(name);
                double v = ((Number) value).doubleValue();
                String shown = type == int.class ? Long.toString(Math.round(v)) : String.format(Locale.ROOT, "%.2f", v);
                String stepText = type == int.class ? Long.toString(Math.round(r[2])) : String.format(Locale.ROOT, "%.1f", r[2]);
                out.add(new Item(element, Icon.NUMBER, TEXT + label, lore(CHOICE + shown, desc, host.text(viewer, "course.chest.hint-number", "step", stepText)),
                        (p, click) -> {
                            double next = step(v, r[2], r[0], r[1], click);
                            return elytraSetting(p, id, name, type == int.class ? (Object) (int) Math.round(next) : (Object) (Math.round(next * 100) / 100.0));
                        }));
            } else {
                Enum<?> current = (Enum<?>) value;
                out.add(new Item(element, Icon.CHOICE, TEXT + label, lore(choice(viewer, key, current), desc, host.text(viewer, "course.chest.hint-choice")),
                        (p, click) -> elytraSetting(p, id, name, cycle(type, current, click))));
            }
        }
    }

    private void gates(List<Item> out, Player viewer, Course course, String armedId) {
        out.add(new Item("gate.add", Icon.GATE, host.text(viewer, "qol.gate"), List.of(),
                (p, click) -> Outcome.close(next -> host.openGateForm(next, course))));
        if (course.gates().isEmpty()) out.add(new Item("gates.none", Icon.NOTE, DESC + host.text(viewer, "course.no-gates"), List.of(), null));
        String id = course.id();
        for (Gate gate : course.gates()) {
            int i = gate.index();
            String element = "gate." + i;
            String kind = host.text(viewer, "kind." + gate.kind().name().toLowerCase(Locale.ROOT));
            boolean confirm = element.equals(armedId);
            List<String> lore = new ArrayList<>();
            lore.add(DESC + host.text(viewer, "course.chest.hint-gate"));
            if (confirm) lore.add(OFF + host.text(viewer, "course.chest.confirm-delete"));
            Item gateItem = new Item(element, Icon.GATE, TEXT + host.text(viewer, "course.gate-line", "n", i, "kind", kind), lore, (p, click) -> {
                if (click == Click.SHIFT_RIGHT) {
                    if (!element.equals(armed.get(p.getUniqueId()))) { armed.put(p.getUniqueId(), element); return Outcome.REFRESH; }
                    armed.remove(p.getUniqueId());
                    return change(p, id, c -> c.gates(SetupWand.removeGate(c.gates(), i)));
                }
                armed.remove(p.getUniqueId());
                if (click.right()) {
                    Location at = p.getLocation();
                    if (at.getWorld() == null || !at.getWorld().getName().equals(course.world())) {
                        host.say(p, "exit.other-world", "course", course.name()); return Outcome.REFRESH;
                    }
                    return change(p, id, c -> {
                        List<Gate> gates = new ArrayList<>(c.gates());
                        if (i < gates.size()) gates.set(i, SetupWand.moved(c, gates.get(i), MoveAdapter.vec(at), at.getYaw(), at.getPitch()));
                        c.gates(gates);
                    });
                }
                return Outcome.close(next -> host.teleportTo(next, course, gate));
            });
            // as on the screen: a ring's boost row stands above its gate row
            if (course.mode() == Mode.ELYTRA && gate.shape() instanceof GateShape.Ring) {
                Boost boost = gate.boost();
                double strength = boost.none() ? Boost.DEFAULT.strength() : boost.strength();
                String shown = CHOICE + host.text(viewer, "boost." + boost.kind().name().toLowerCase(Locale.ROOT))
                        + (boost.none() ? "" : DESC + " · " + CHOICE + String.format(Locale.ROOT, "%.2f", strength));
                out.add(new Item(element + ".boost", Icon.BOOST, TEXT + host.text(viewer, "course.boost") + " " + i,
                        lore(shown, host.text(viewer, "course.strength"), host.text(viewer, "course.chest.hint-boost")), (p, click) -> {
                            if (click.shift()) {
                                double s = Math.max(Boost.MIN, Math.min(Boost.MAX, Math.round((strength + (click.right() ? -0.05 : 0.05)) * 100) / 100.0));
                                return boost(p, id, i, null, s);
                            }
                            Boost.Kind[] kinds = Boost.Kind.values();
                            Boost.Kind k = kinds[Math.floorMod(boost.kind().ordinal() + (click.right() ? -1 : 1), kinds.length)];
                            return boost(p, id, i, k, null);
                        }));
            }
            out.add(gateItem);
        }
    }

    private void actions(List<Item> out, Player viewer, Course course, String armedId) {
        boolean open = course.state() == Course.State.OPEN;
        String id = course.id();
        if (course.mode() == Mode.ELYTRA)
            out.add(new Item("action.check", Icon.CHECK, TEXT + host.text(viewer, "course.check"), List.of(DESC + host.text(viewer, "course.check-desc")),
                    (p, click) -> { host.checkCourse(p, course); return Outcome.REFRESH; }));
        out.add(new Item("action.test", Icon.TEST, TEXT + host.text(viewer, "course.test"), List.of(),
                (p, click) -> Outcome.close(next -> host.startRun(next, course, RunManager.StartCause.TEST))));
        out.add(new Item(open ? "action.close" : "action.open", open ? Icon.CLOSE : Icon.OPEN, TEXT + host.text(viewer, open ? "course.close" : "course.open"), List.of(),
                (p, click) -> {
                    if (!open && !CourseGeometry.unsafePositions(course).isEmpty()) {
                        host.say(p, "unsafe-gates", "positions", CourseGeometry.unsafePositions(course)); return Outcome.REFRESH;
                    }
                    String refused = open ? null : CourseMenu.openRefusal(course);
                    if (refused != null) { host.say(p, refused); return Outcome.REFRESH; }
                    return change(p, id, c -> c.state(open ? Course.State.CLOSED : Course.State.OPEN));
                }));
        boolean confirm = "action.reset-board".equals(armedId);
        List<String> lore = new ArrayList<>(List.of(DESC + host.text(viewer, "course.reset-confirm", "course", course.name())));
        lore.add(confirm ? OFF + host.text(viewer, "course.chest.confirm") : HINT + host.text(viewer, "course.chest.hint-twice"));
        out.add(new Item("action.reset-board", Icon.DANGER, OFF + host.text(viewer, "course.reset-board"), lore, (p, click) -> {
            if (!"action.reset-board".equals(armed.get(p.getUniqueId()))) { armed.put(p.getUniqueId(), "action.reset-board"); return Outcome.REFRESH; }
            armed.remove(p.getUniqueId());
            host.boards().reset(course.id());
            host.say(p, "course.reset-done", "course", course.name());
            return Outcome.REFRESH;
        }));
        int rank = 0;
        for (var entry : host.boards().top(id, CourseMenu.REMOVABLE_TIMES)) {
            rank++;
            String itemId = "action.remove-time." + entry.player();
            boolean armedHere = itemId.equals(armedId);
            List<String> entryLore = new ArrayList<>(List.of(DESC + host.text(viewer, "course.remove-time-confirm", "player", entry.name(), "course", course.name())));
            entryLore.add(armedHere ? OFF + host.text(viewer, "course.chest.confirm") : HINT + host.text(viewer, "course.chest.hint-twice"));
            out.add(new Item(itemId, Icon.DANGER, OFF + host.text(viewer, "course.remove-time-entry", "rank", rank, "player", entry.name(),
                    "time", at.esoren.vystormminigames.board.Times.format(entry.millis())), entryLore, (p, click) -> {
                if (!itemId.equals(armed.get(p.getUniqueId()))) { armed.put(p.getUniqueId(), itemId); return Outcome.REFRESH; }
                armed.remove(p.getUniqueId());
                if (host.boards().removePlayer(id, entry.player())) host.say(p, "course.remove-time-done", "player", entry.name(), "course", course.name());
                else host.say(p, "course.remove-time-gone");
                return Outcome.REFRESH;
            }));
        }
    }

    // ------------------------------------------------------------------ values

    /** Core's toggle words in the viewer's language: green ON, red OFF. */
    private String onOff(Player viewer, boolean on) {
        return on ? ON + host.text(viewer, "course.chest.on") : OFF + host.text(viewer, "course.chest.off");
    }

    /** A choice value: its own colour when the language gives one (the off/on of damage), else Core's choice colour. */
    String choice(Player viewer, String key, Enum<?> value) {
        String option = value.name().toLowerCase(Locale.ROOT);
        String shown = host.legacy(viewer, key + ".values." + option);
        return shown.startsWith("§") ? shown : CHOICE + shown;
    }

    static List<String> lore(String value, String desc, String hint) {
        List<String> lines = new ArrayList<>();
        lines.add(value);
        if (desc != null && !desc.isBlank()) lines.add(DESC + desc);
        if (hint != null && !hint.isBlank()) lines.add(HINT + hint);
        return lines;
    }

    /** Left click one step up, right click one step down, with shift ten steps; clamped. */
    static double step(double value, double step, double min, double max, Click click) {
        double by = step * (click.shift() ? 10 : 1) * (click.right() ? -1 : 1);
        return Math.max(min, Math.min(max, value + by));
    }

    /** Left click the next constant, right click the previous one (wrapping). */
    static Object cycle(Class<?> type, Enum<?> current, Click click) {
        Object[] constants = type.getEnumConstants();
        return constants[Math.floorMod(current.ordinal() + (click.right() ? -1 : 1), constants.length)];
    }

    // ------------------------------------------------------------------ changes (same as the screen's)

    private Outcome rule(Player p, String courseId, String name, Object value) {
        try {
            boolean layout = CourseMenu.setRule(host, courseId, name, value);
            if (layout) host.say(p, "course.layout-changed", "version", host.courses().get(courseId).map(Course::layoutVersion).orElse(0));
        } catch (IOException | IllegalArgumentException failure) { host.say(p, "save-failed"); }
        return Outcome.REFRESH;
    }

    private Outcome elytraSetting(Player p, String courseId, String name, Object value) {
        try {
            boolean layout = host.courses().update(courseId, c -> c.elytra(c.elytra().with(name, value)));
            if (layout) host.say(p, "course.layout-changed", "version", host.courses().get(courseId).map(Course::layoutVersion).orElse(0));
        } catch (IOException | IllegalArgumentException failure) { host.say(p, "save-failed"); }
        return Outcome.REFRESH;
    }

    private Outcome boost(Player p, String courseId, int index, Boost.Kind kind, Double strength) {
        return change(p, courseId, c -> {
            List<Gate> gates = new ArrayList<>(c.gates());
            if (index >= gates.size()) return;
            Boost old = gates.get(index).boost();
            Boost.Kind k = kind != null ? kind : old.none() ? Boost.Kind.FACING : old.kind();
            double st = strength != null ? strength : old.none() ? Boost.DEFAULT.strength() : old.strength();
            gates.set(index, gates.get(index).withBoost(new Boost(k, st)));
            c.gates(gates);
        });
    }

    Outcome change(Player p, String courseId, Consumer<Course> change) {
        try { host.courses().update(courseId, change); }
        catch (IOException | IllegalArgumentException failure) { host.say(p, "save-failed"); }
        return Outcome.REFRESH;
    }
}
