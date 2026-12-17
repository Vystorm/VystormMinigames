package at.esoren.vystormminigames.ui;

import Vystorm.vystorm_core.API;
import Vystorm.vystorm_core.compat.dialog.DialogButton;
import Vystorm.vystorm_core.compat.dialog.DialogInput;
import Vystorm.vystorm_core.compat.dialog.DialogRequest;
import Vystorm.vystorm_core.compat.dialog.DialogResponseView;
import Vystorm.vystorm_core.compat.dialog.SingleOptionDialogInput.OptionEntry;
import Vystorm.vystorm_core.panel.Result;
import Vystorm.vystorm_core.picker.EntryPick;
import Vystorm.vystorm_core.picker.PickReturn;
import at.esoren.vystormminigames.Feature;
import at.esoren.vystormminigames.command.GamesCommand;
import at.esoren.vystormminigames.course.Course;
import at.esoren.vystormminigames.course.Mode;
import at.esoren.vystormminigames.course.SpleefSettings;
import java.io.IOException;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.function.Consumer;
import java.util.function.Function;
import net.kyori.adventure.text.Component;
import org.bukkit.Material;
import org.bukkit.entity.Player;
import org.bukkit.plugin.Plugin;

/** Core dialogs shared by the course screen and inventory. */
public final class AdminForms {
    private final Host host;
    private final API core;
    private final Plugin plugin;
    private final GamesCommand command;

    public AdminForms(Host host, API core, Plugin plugin) {
        this.host = host;
        this.core = core;
        this.plugin = plugin;
        this.command = new GamesCommand(host);
    }

    private Component label(Player p, String key) { return Component.text(host.text(p, key)); }

    private boolean valid(Player p, Course course) {
        return p.hasPermission(Host.ADMIN) && (course == null ||
                host.courses().editable(course.id()).orElse(null) == course && host.on(Feature.of(course.mode())));
    }

    private void form(Player p, Course course, String title, List<DialogInput> inputs, List<DialogButton> buttons, Runnable back) {
        if (!valid(p, course)) return;
        core.dialogs().open(plugin, p, new DialogRequest(label(p, title), List.of(), inputs, buttons,
                viewer -> valid(viewer, course), back, host.text(p, "qol.back"), 1));
    }

    private DialogButton button(Player p, String key, Consumer<DialogResponseView> submit) {
        return new DialogButton(label(p, key), (viewer, response) -> submit.accept(response));
    }

    private DialogInput choice(Player p, String id, String label, List<String> options, Function<String, String> display) {
        var entries = options.stream().map(s -> OptionEntry.create(s, Component.text(display.apply(s)), s.equals(options.getFirst()))).toList();
        return DialogInput.singleOption(id, label(p, label), entries).build();
    }

    public void create(Player p) {
        var modes = command.modes("");
        if (modes.isEmpty()) return;
        var mode = choice(p, "mode", "commands.games.sub.create.args.mode", modes, s -> host.text(p, "commands.games.values." + s));
        var id = DialogInput.text("id", label(p, "commands.games.sub.create.args.id")).maxLength(32).build();
        form(p, null, "qol.create", List.of(id, mode), List.of(button(p, "qol.create", r -> {
            String name = r.getText("id");
            boolean existed = Course.validId(name) && host.courses().exists(name);
            command.create(p, name, r.getText("mode"), p.getWorld().getName());
            if (!existed && host.courses().get(name).isPresent()) command.edit(p, name);
        })), () -> host.openPlayerMenu(p));
    }

    public void gate(Player p, Course c) {
        var kind = choice(p, "kind", "commands.games.sub.gate.sub.add.args.kind",
                List.of("start", "checkpoint", "finish"), s -> host.text(p, "kind." + s));
        List<String> shapes = c.mode() == Mode.ELYTRA ? List.of("ring", "wall", "plate") : List.of("plate", "wall", "ring");
        var shape = choice(p, "shape", "commands.games.sub.gate.sub.add.args.shape", shapes, s -> host.text(p, "commands.games.values." + s));
        form(p, c, "qol.gate", List.of(kind, shape), List.of(button(p, "qol.next", r -> {
            String k = r.getText("kind"), s = r.getText("shape");
            if ("plate".equals(s)) addGate(p, c, k, s, null, null);
            else dimensions(p, c, k, s);
        })), () -> host.openCourseMenu(p, c));
    }

    private void dimensions(Player p, Course c, String kind, String shape) {
        boolean ring = "ring".equals(shape);
        double initial = ring ? (c.mode() == Mode.ELYTRA ? SetupWand.DEFAULT_ELYTRA_RING : SetupWand.DEFAULT_RING) : SetupWand.DEFAULT_WALL;
        var a = number(p, "a", ring ? "radius" : "width", initial);
        var inputs = ring ? List.of(a) : List.of(a, number(p, "b", "height", initial));
        form(p, c, "qol.gate", inputs, List.of(button(p, "qol.add", r ->
                addGate(p, c, kind, shape, r.getFloat("a").doubleValue(), ring ? null : r.getFloat("b").doubleValue()))), () -> gate(p, c));
    }

    private DialogInput number(Player p, String id, String key, double initial) {
        return DialogInput.numberRange(id, label(p, "qol." + key), 0.5f, 32f).step(0.5f).initial((float) initial).build();
    }

    private void addGate(Player p, Course c, String kind, String shape, Double a, Double b) {
        if (!valid(p, c)) return;
        if (!p.getWorld().getName().equals(c.world())) { host.say(p, "exit.other-world", "course", c.name()); return; }
        host.wand().edit(p.getUniqueId(), c.id());
        command.gateAdd(p, kind, shape, a, b);
        host.openCourseMenu(p, c);
    }

    static List<String> values(Course c, String field) {
        return switch (field) {
            case "floorMaterials" -> c.spleef().floorMaterials();
            case "allowedCommands" -> c.rules().allowedCommands();
            case "finishCommands" -> c.rules().finishCommands();
            default -> throw new IllegalArgumentException(field);
        };
    }

    public void entries(Player p, Course c, String field) {
        boolean floor = field.equals("floorMaterials");
        String title = (floor ? CourseMenu.spleefKey(field) : CourseMenu.ruleKey(field)) + ".name";
        List<String> current = values(c, field);
        List<DialogInput> inputs = new ArrayList<>();
        List<DialogButton> buttons = new ArrayList<>();
        buttons.add(button(p, "qol.add", response -> {
            if (floor) {
                var pick = EntryPick.items(label(p, title)).filter(entry -> {
                    Material m = Material.matchMaterial(entry.id());
                    return m != null && m.isBlock() && !m.isAir() && !m.hasGravity() && !SpleefSettings.isGravity(m.name());
                }).onPick((viewer, item) -> {
                    change(viewer, c, field, item.entry().shortId().toUpperCase(Locale.ROOT), -1);
                    return Result.ok();
                }).build();
                core.gui().pickers().items(plugin, p, pick, PickReturn.to(viewer -> entries(viewer, c, field)));
            } else {
                core.dialogs().prompt(plugin, p, host.text(p, title), host.text(p, "qol.entry"), "", value -> {
                    change(p, c, field, value, -1);
                    entries(p, c, field);
                }, () -> entries(p, c, field), viewer -> valid(viewer, c));
            }
        }));
        if (!current.isEmpty()) {
            List<String> indexes = java.util.stream.IntStream.range(0, current.size()).mapToObj(Integer::toString).toList();
            inputs.add(choice(p, "entry", "qol.entry", indexes, index -> current.get(Integer.parseInt(index))));
            buttons.add(button(p, "qol.remove", r -> {
                int index = Integer.parseInt(r.getText("entry"));
                change(p, c, field, current.get(index), index);
                entries(p, c, field);
            }));
        }
        form(p, c, title, inputs, buttons, () -> host.openCourseChest(p, c));
    }

    void change(Player p, Course c, String field, String value, int removeIndex) {
        if (!valid(p, c) || value == null || value.isBlank()) return;
        try {
            host.courses().update(c.id(), live -> {
                List<String> list = new ArrayList<>(values(live, field));
                if (removeIndex < 0) list.add(value.strip());
                else if (removeIndex < list.size() && value.equals(list.get(removeIndex))) list.remove(removeIndex);
                else return;
                if (field.equals("floorMaterials")) {
                    if (list.isEmpty()) throw new IllegalArgumentException("∅");
                    live.spleef(live.spleef().with(field, list));
                }
                else live.rules(live.rules().with(field, list));
            });
        } catch (IllegalArgumentException invalid) { host.say(p, "invalid-materials", "names", invalid.getMessage()); }
        catch (IOException failure) { host.say(p, "save-failed"); }
    }
}
