package at.esoren.vystormminigames.ui;

import Vystorm.vystorm_core.panel.Panel;
import Vystorm.vystorm_core.panel.PanelContext;
import Vystorm.vystorm_core.panel.PanelSpec;
import Vystorm.vystorm_core.panel.Result;
import Vystorm.vystorm_core.panel.Ui;
import at.esoren.vystormminigames.Feature;
import at.esoren.vystormminigames.board.Leaderboards;
import at.esoren.vystormminigames.board.Times;
import at.esoren.vystormminigames.command.ArenaCommands;
import at.esoren.vystormminigames.command.GamesCommand;
import at.esoren.vystormminigames.command.Rankings;
import at.esoren.vystormminigames.course.Course;
import at.esoren.vystormminigames.run.RunManager;
import java.util.List;
import java.util.Optional;
import org.bukkit.entity.Player;

/**
 * The player menu (panel {@code vystormminigames:courses}, {@code /games}): the open courses with the player's best
 * time and the number of players on each, one click to play. Without a screen (no resource pack) the same list is a
 * chest; only when no chest can open is it sent in the chat. Server thread.
 */
public final class PlayerMenu {
    public static final String PANEL = "courses";

    /** One open course in the chest: id, name, mode (for the icon) and the lines under the name. */
    public record Entry(String courseId, String name, at.esoren.vystormminigames.course.Mode mode, List<String> lore) {}

    public enum View {
        PLAY, BOARDS, MANAGE;
        public String id() { return name().toLowerCase(java.util.Locale.ROOT); }
    }
    public record Action(String key, String command) {}
    private final Host host;

    public PlayerMenu(Host host) { this.host = host; }

    public PanelSpec spec(Object title) {
        return PanelSpec.builder(String.valueOf(title))
                .access(p -> p.hasPermission(Host.PLAY))
                .dialogFallback(true)
                .fallback(this::fallback)
                .render(this::render)
                .build();
    }

    /** Core's fallback for players without screens: the chest; the chat list only if the chest cannot open. */
    void fallback(Player player) {
        try { host.openPlayerChest(player, entries(player)); }
        catch (RuntimeException noChest) { chat(player); }
    }

    /** The chest rows for this player: every open course with the best time, the players on it and "click to play". */
    public List<Entry> entries(Player viewer, View view) {
        if (view == View.PLAY) return entries(viewer);
        if (!accessible(viewer, view)) return List.of();
        return host.courses().all().stream().filter(c -> host.on(Feature.of(c.mode())))
                .filter(c -> view == View.MANAGE || c.state() == Course.State.OPEN)
                .map(c -> new Entry(c.id(), c.name(), c.mode(), List.of(c.id()))).toList();
    }

    public boolean accessible(Player player, View view) {
        if (player != null && !player.hasPermission(Host.PLAY)) return false;
        return switch (view) {
            case MANAGE -> player != null && player.hasPermission(Host.ADMIN);
            case BOARDS -> host.on(Feature.LEADERBOARDS);
            case PLAY -> true;
        };
    }

    public List<Action> actions(Player p) {
        if (p == null) return List.of();
        var id = p.getUniqueId();
        if (host.runs().run(id).isPresent()) return List.of(new Action("reset", "reset"), new Action("leave-run", "leave"));
        var ice = host.ice();
        if (ice != null && ice.busy(id)) return List.of(new Action(ice.watchingNow(id) ? "stop-watching" : ice.waiting(id) ? "leave-queue" : "leave-round", "leave"));
        var rounds = host.spleef();
        if (rounds == null || !rounds.busy(id)) return List.of();
        if (rounds.arenaOf(id).map(a -> rounds.queue(a).contains(id)).orElse(false))
            return rounds.voteUseful(id) ? List.of(new Action("vote", "start"), new Action("leave-queue", "leave")) : List.of(new Action("leave-queue", "leave"));
        return List.of(new Action(rounds.watchingNow(id) ? "stop-watching" : "leave-round", "leave"));
    }

    public void action(Player player, Action action) {
        if (!actions(player).contains(action)) return;
        if (!action.command().equals("leave") && !player.hasPermission(Host.PLAY)) { host.say(player, "qol.denied"); return; }
        GamesCommand command = new GamesCommand(host);
        switch (action.command()) {
            case "reset" -> command.reset(player);
            case "start" -> command.arenas().vote(player);
            case "leave" -> command.leave(player);
        }
    }

    public void select(Player p, View view, String id) {
        if (!accessible(p, view)) { host.say(p, "qol.denied"); return; }
        if (view == View.PLAY) { play(p, id); return; }
        var course = host.courses().get(id);
        if (course.isEmpty() || !host.on(Feature.of(course.get().mode())) ||
                view == View.BOARDS && course.get().state() != Course.State.OPEN) { host.say(p, "menu.gone"); return; }
        GamesCommand command = new GamesCommand(host);
        if (view == View.MANAGE) command.edit(p, id);
        else {
            List<String> lines = new java.util.ArrayList<>();
            Rankings.ranking(host, course.get(), (key, args) -> lines.add(host.text(p, key, args)));
            host.showRanking(p, lines);
        }
    }

    public List<Entry> entries(Player viewer) {
        return open().stream().map(course -> {
            if (course.mode() == at.esoren.vystormminigames.course.Mode.ICEBALL)
                return new Entry(course.id(), course.name(), course.mode(), List.of(arenaBest(viewer, course, host::text), icePlayers(viewer, course, host::text), host.text(viewer, "spleef.menu.join")));
            if (course.mode() == at.esoren.vystormminigames.course.Mode.SPLEEF)
                return new Entry(course.id(), course.name(), course.mode(), List.of(arenaBest(viewer, course, host::text), arenaPlayers(viewer, course, host::text), host.text(viewer, "spleef.menu.join")));
            Optional<Leaderboards.Entry> best = viewer == null || !host.on(Feature.LEADERBOARDS) ? Optional.empty() : host.boards().best(course.id(), viewer.getUniqueId());
            return new Entry(course.id(), course.name(), course.mode(), List.of(
                    best.map(e -> host.text(viewer, "menu.best", "time", Times.format(e.millis()))).orElse(host.text(viewer, "menu.no-best")),
                    host.text(viewer, "menu.players", "n", host.runs().playersOn(course.id())),
                    host.text(viewer, "menu.play")));
        }).toList();
    }

    /** A click on a chest row: plays that course (joins that arena) if it is still open. */
    public void play(Player player, String courseId) {
        Optional<Course> course = host.courses().get(courseId);
        if (course.isEmpty() || course.get().state() != Course.State.OPEN || !host.on(Feature.of(course.get().mode())) || !player.hasPermission(Host.PLAY)) { host.say(player, "menu.gone"); return; }
        if (course.get().mode() == at.esoren.vystormminigames.course.Mode.SPLEEF) { ArenaCommands.joinArena(host, player, course.get()); return; }
        if (course.get().mode() == at.esoren.vystormminigames.course.Mode.ICEBALL) { ArenaCommands.joinIce(host, player, course.get()); return; }
        host.startRun(player, course.get(), RunManager.StartCause.MENU);
    }

    /** Texts of a menu line, from the viewer's language. */
    @FunctionalInterface interface Texts { String text(Player viewer, String key, Object... args); }

    /** The viewer's wins on an arena (the first line of an arena). */
    String arenaBest(Player viewer, Course arena, Texts t) {
        at.esoren.vystormminigames.spleef.SpleefStats stats = host.spleefStats();
        int wins = viewer == null || stats == null || !host.on(Feature.LEADERBOARDS) ? 0 : stats.of(arena.id(), viewer.getUniqueId()).map(at.esoren.vystormminigames.spleef.SpleefStats.Line::wins).orElse(0);
        return t.text(viewer, "spleef.menu.wins", "n", wins);
    }

    /** Who waits and plays on an arena. */
    String arenaPlayers(Player viewer, Course arena, Texts t) {
        at.esoren.vystormminigames.spleef.SpleefRounds rounds = host.spleef();
        if (rounds == null) return "";
        boolean running = rounds.busyArena(arena.id());
        return running ? t.text(viewer, "spleef.menu.running", "n", rounds.alive(arena.id()).size(), "queue", rounds.queue(arena.id()).size())
                : t.text(viewer, "spleef.menu.queue", "n", rounds.queue(arena.id()).size(), "min", arena.spleef().minPlayers());
    }

    /** Who waits and plays in an ice-ball arena. */
    String icePlayers(Player viewer, Course arena, Texts t) {
        at.esoren.vystormminigames.iceball.IceRounds rounds = host.ice();
        if (rounds == null) return "";
        boolean running = rounds.state(arena.id()).orElse(at.esoren.vystormminigames.iceball.IceRounds.State.WAITING) == at.esoren.vystormminigames.iceball.IceRounds.State.RUNNING;
        return running ? t.text(viewer, "iceball.menu.running", "n", rounds.alive(arena.id()).size(), "s", rounds.secondsLeft(arena.id()))
                : t.text(viewer, "spleef.menu.queue", "n", rounds.joined(arena.id()).size(), "min", arena.ice().minPlayers());
    }

    /** A click in the screen: plays one tick later, once the closed screen has let the player off its seat. */
    void selectAfterScreen(Player player, View view, String courseId) {
        host.nextTick(player, () -> { if (player.isOnline()) select(player, view, courseId); });
    }

    /** The item a course shows in the list, by its mode (the chest uses the same materials). */
    static String iconId(at.esoren.vystormminigames.course.Mode mode) {
        return switch (mode) {
            case ELYTRA -> "minecraft:elytra";
            case SPLEEF -> "minecraft:diamond_shovel";
            case ICEBALL -> "minecraft:snowball";
            case MINECART -> "minecraft:minecart";
            default -> "minecraft:slime_ball";
        };
    }

    List<Course> open() { return host.courses().all().stream().filter(c -> c.state() == Course.State.OPEN && host.on(Feature.of(c.mode()))).toList(); }

    public Panel render(PanelContext ctx) {
        Player viewer = ctx.player();
        View selected = ctx.session().get("view");
        View view = selected == null || !accessible(viewer, selected) ? View.PLAY : selected;
        Ui.Tabs tabs = Ui.tabs("navigation");
        Ui.ListView list = Ui.list("courses").empty(ctx.text("menu.empty"));
        for (Entry entry : entries(viewer, view)) {
            var row = Ui.listItem(entry.courseId(), entry.name()).icon(Ui.item(iconId(entry.mode()), null));
            // the id under the name only where it differs; "click to play" is what a row does anyway (chest only)
            if (!entry.lore().isEmpty() && !entry.lore().getFirst().equalsIgnoreCase(entry.name())) row.subtitle(entry.lore().getFirst());
            if (entry.lore().size() >= 3) row.right(entry.lore().get(1));
            list.item(row);
        }
        list.onSelect((a, id) -> {
            if (!accessible(a.player(), view) || host.courses().get(id)
                    .filter(c -> host.on(Feature.of(c.mode())) && (view == View.MANAGE || c.state() == Course.State.OPEN)).isEmpty()) {
                a.refresh();
                return Result.error(ctx.text("menu.gone"));
            }
            a.closeAndThen(p -> selectAfterScreen(p, view, id));
            return Result.ok();
        });
        var content = Ui.col();
        if (view == View.PLAY) for (Action action : actions(viewer)) {
            content.child(Ui.button(action.key()).label(ctx.text("qol." + action.key())).onClick(a -> {
                a.closeAndThen(p -> host.nextTick(p, () -> action(p, action)));
                return Result.ok();
            }));
        }
        if (view == View.MANAGE) content.child(Ui.button("create").label(ctx.text("qol.create")).primary().onClick(a -> {
            a.closeAndThen(p -> host.nextTick(p, () -> host.createForm(p)));
            return Result.ok();
        }));
        content.child(list);
        // a rare personal setting last: the quiet HUD of /games hud quiet|normal
        if (view == View.PLAY && viewer != null) content.child(Ui.toggle("hud", ctx.text("hud-quiet")).value(host.quietHud(viewer))
                .description(ctx.text("qol.hud-desc")).onChange((a, quiet) -> {
                    host.quietHud(a.player(), quiet);
                    a.refresh();
                    return Result.ok();
                }));
        for (View tab : View.values()) {
            if (!accessible(viewer, tab)) continue;
            String label = ctx.text("qol." + tab.id());
            if (tab == view) tabs.tab(tab.id(), label, content);
            else tabs.lazyTab(tab.id(), label);
        }
        tabs.lazyTab("hub", ctx.text("qol.hub")).select(view.id()).onTab((a, id) -> {
            if ("hub".equals(id)) a.closeAndThen(p -> host.nextTick(p, () -> host.hub(p)));
            else { a.session().put("view", View.valueOf(id.toUpperCase(java.util.Locale.ROOT))); a.refresh(); }
            return Result.ok();
        });
        return Panel.page(ctx.text("menu.title")).child(tabs);
    }

    /** The list as chat lines (last fallback). */
    public void chat(Player player) {
        List<Course> open = open();
        host.say(player, "menu.chat-header");
        chatActions(player);
        if (open.isEmpty()) host.say(player, "menu.empty");
        for (Course course : open) host.say(player, "menu.chat-line", "course", course.id(), "name", course.name(), "n", host.runs().playersOn(course.id()));
    }

    public void chatActions(Player player) {
        for (Action action : actions(player)) {
            String label = host.text(player, "qol." + action.key());
            String command = "/games " + action.command();
            try {
                player.sendMessage(net.kyori.adventure.text.Component.text(label)
                        .clickEvent(net.kyori.adventure.text.event.ClickEvent.runCommand(command)));
            } catch (NoSuchMethodError missing) {
                var link = new net.md_5.bungee.api.chat.TextComponent(label);
                link.setClickEvent(new net.md_5.bungee.api.chat.ClickEvent(net.md_5.bungee.api.chat.ClickEvent.Action.RUN_COMMAND, command));
                player.spigot().sendMessage(link);
            }
        }
    }
}
