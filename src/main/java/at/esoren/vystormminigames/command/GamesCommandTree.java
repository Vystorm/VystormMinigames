package at.esoren.vystormminigames.command;

import Vystorm.vystorm_core.commands.Arg;
import Vystorm.vystorm_core.commands.CommandSpec;
import at.esoren.vystormminigames.Feature;
import at.esoren.vystormminigames.course.Course;
import at.esoren.vystormminigames.course.Mode;
import at.esoren.vystormminigames.course.internal.CourseGeometry;
import at.esoren.vystormminigames.run.RunManager;
import at.esoren.vystormminigames.ui.Host;
import java.io.IOException;
import java.util.List;
import java.util.Locale;
import org.bukkit.command.CommandSender;
import org.bukkit.entity.Player;

/** Builds the games tree and its context-sensitive suggestions. Server thread only. */
final class GamesCommandTree {
    private final GamesCommand c;
    private final Host host;

    GamesCommandTree(GamesCommand command) {
        this.c = command;
        this.host = command.host;
    }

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

    private List<String> courseIds(String prefix) {
        String p = prefix == null ? "" : prefix.toLowerCase(Locale.ROOT);
        return host.courses().all().stream().filter(c -> host.on(Feature.of(c.mode()))).map(Course::id).filter(id -> id.startsWith(p)).toList();
    }

    /** The command tree; {@code c} handles it. */
    CommandSpec spec() {
        return CommandSpec.command("games").aliases("minigames", "vminigames")
                .executes(ctx -> { if (ctx.isPlayer()) c.menu(ctx.player()); else ctx.reply("console-menu"); })
                .sub("play", s -> shared(s).permission(Host.PLAY).playerOnly().arg(Arg.word("course").suggests((ctx, prefix) -> enterableIds(ctx.sender(), prefix, false)))
                        .executes(ctx -> c.play(ctx.player(), ctx.get("course"))))
                .sub("leave", s -> s.playerOnly().executes(ctx -> c.leave(ctx.player())))
                .sub("join", s -> s.visibleWhen(() -> Feature.SPLEEF.on() || Feature.ICEBALL.on()).permission(Host.PLAY).playerOnly().arg(Arg.word("arena").suggests((ctx, prefix) -> enterableIds(ctx.sender(), prefix, true)))
                        .executes(ctx -> c.arenas().join(ctx.player(), ctx.<String>get("arena"))))
                .sub("next", s -> shared(s).permission(Host.PLAY).playerOnly().executes(ctx -> host.nextGate(ctx.player())))
                .sub("hud", s -> shared(s).permission(Host.PLAY).playerOnly().arg(Arg.choice("mode", "quiet", "normal"))
                        .executes(ctx -> host.quietHud(ctx.player(), "quiet".equals(ctx.get("mode")))))
                .sub("checkpage", s -> gate(s, Feature.ELYTRA).permission(Host.ADMIN).playerOnly().arg(Arg.integer("page", 1, 9999))
                        .executes(ctx -> host.checkPage(ctx.player(), ctx.<Integer>get("page"))))
                .sub("rematch", s -> gate(s, Feature.SPLEEF).permission(Host.PLAY).playerOnly()
                        .arg(Arg.choice("choice", "on", "off")).executes(ctx -> {
                            boolean enabled = "on".equals(ctx.get("choice"));
                            boolean changed = host.spleef().rematch(ctx.player().getUniqueId(), enabled);
                            ctx.reply(changed ? (enabled ? "rematch-on" : "rematch-off") : "spleef.vote.not-queued");
                        }))
                .sub("start", s -> gate(s, Feature.SPLEEF).permission(Host.PLAY).playerOnly().executes(ctx -> c.arenas().vote(ctx.player())))
                .sub("reset", s -> shared(s).permission(Host.PLAY).playerOnly().executes(ctx -> c.reset(ctx.player())))
                .sub("history", s -> gate(s, Feature.LEADERBOARDS).permission(Host.PLAY)
                        .arg(Arg.word("course").suggests((ctx, prefix) -> courseIds(prefix)))
                        .arg(Arg.integer("layout", 1, Integer.MAX_VALUE).optional())
                        .executes(ctx -> Rankings.history(c, ctx.sender(), ctx.get("course"), ctx.get("layout"))))
                .sub("top", s -> gate(s, Feature.LEADERBOARDS).permission(Host.PLAY).arg(Arg.word("course").suggests((ctx, prefix) -> courseIds(prefix)))
                        .executes(ctx -> c.top(ctx.sender(), ctx.get("course"))))
                .sub("create", s -> shared(s).permission(Host.ADMIN).playerOnly()
                        .arg(Arg.word("id").suggests((ctx, prefix) -> {
                            String id = prefix.isEmpty() ? "course" : prefix.toLowerCase(Locale.ROOT);
                            if (!Course.validId(id)) return List.of();
                            String candidate = id;
                            for (int n = 2; host.courses().exists(candidate); n++) candidate = id.substring(0, Math.min(24, id.length())) + n;
                            return List.of(candidate);
                        })).arg(Arg.choice("mode", "parkour", "elytra", "spleef", "iceball").suggests((ctx, prefix) -> modes("").stream().map(ctx::valueName).toList()))
                        .arg(Arg.word("preset").suggests((ctx, prefix) -> courseIds(prefix)).optional())
                        .executes(ctx -> c.create(ctx.sender(), ctx.get("id"), ctx.get("mode"), ctx.player().getWorld().getName(), ctx.get("preset"))))
                .sub("edit", s -> shared(s).permission(Host.ADMIN).playerOnly().arg(Arg.word("course").suggests((ctx, prefix) -> courseIds(prefix)))
                        .executes(ctx -> c.edit(ctx.player(), ctx.get("course"))))
                .sub("wand", s -> shared(s).permission(Host.ADMIN).playerOnly().executes(ctx -> c.wand(ctx.player())))
                .sub("gate", s -> shared(s).permission(Host.ADMIN).playerOnly()
                        .sub("insert", i -> i.playerOnly().arg(Arg.integer("before", 1, 999).suggests((ctx, prefix) -> indices(ctx.player(), "gate")))
                                .executes(ctx -> c.gateAdd(ctx.player(), "checkpoint", null, null, null, ctx.get("before"))))
                        .sub("add", a -> a.playerOnly().arg(Arg.choice("kind", "start", "checkpoint", "finish"))
                                .arg(Arg.choice("shape", "plate", "wall", "ring").optional())
                                .arg(Arg.decimal("a", 0.5, 32).suggests(List.of("2.5", "3", "4")).optional()).arg(Arg.decimal("b", 0.5, 32).suggests(List.of("3", "4")).optional())
                                .executes(ctx -> c.gateAdd(ctx.player(), ctx.get("kind"), ctx.get("shape"), ctx.get("a"), ctx.get("b"))))
                        .sub("remove", r -> r.playerOnly().arg(Arg.integer("n", 0, 999).suggests((ctx, prefix) -> indices(ctx.player(), "gate"))).executes(ctx -> c.gateRemove(ctx.player(), ctx.<Integer>get("n")))))
                .sub("ring", s -> gate(s, Feature.ELYTRA).permission(Host.ADMIN).playerOnly()
                        .sub("boost", b -> b.playerOnly().arg(Arg.integer("n", 0, 999).suggests((ctx, prefix) -> indices(ctx.player(), "ring"))).arg(Arg.choice("kind", "none", "facing", "look", "restore"))
                                .arg(Arg.decimal("strength", at.esoren.vystormminigames.course.Boost.MIN, at.esoren.vystormminigames.course.Boost.MAX).suggests(List.of("0.3")).optional())
                                .executes(ctx -> c.ringBoost(ctx.player(), ctx.<Integer>get("n"), ctx.get("kind"), ctx.get("strength")))))
                .sub("spleef", s -> gate(s, Feature.SPLEEF).permission(Host.ADMIN)
                        .sub("preview", x -> x.playerOnly().executes(ctx -> c.arenas().editedArena(ctx.player()).ifPresent(arena -> host.previewFloor(ctx.player(), arena))))
                        .sub("importstats", x -> x.arg(Arg.word("arena").suggests((ctx, prefix) -> arenaIds(prefix)))
                                .executes(ctx -> c.course(ctx.sender(), ctx.get("arena")).filter(a -> a.mode() == Mode.SPLEEF).ifPresent(a -> {
                                    try { if (host.importStats(a.id())) c.top(ctx.sender(), a.id()); else ctx.reply("import-unavailable"); }
                                    catch (IOException failure) { c.save(ctx.sender(), failure); }
                                })))
                        .sub("floor", f -> f.playerOnly().executes(ctx -> c.arenas().spleefFloor(ctx.player())))
                        .sub("spawn", sp -> sp.playerOnly()
                                .sub("add", a -> a.playerOnly().executes(ctx -> c.arenas().spawnAdd(ctx.player())))
                                .sub("remove", r -> r.playerOnly().arg(Arg.integer("n", 1, 999).suggests((ctx, prefix) -> indices(ctx.player(), "spawn"))).executes(ctx -> c.arenas().spawnRemove(ctx.player(), ctx.<Integer>get("n"))))
                                .sub("clear", x -> x.playerOnly().executes(ctx -> c.arenas().spawnClear(ctx.player()))))
                        .sub("sign", g -> g.playerOnly().visibleWhen(Feature.JOIN_SIGNS::on).executes(ctx -> c.arenas().sign(ctx.player())))
                        .sub("stop", t -> t.arg(Arg.word("arena").suggests((ctx, prefix) -> arenaIds(prefix))).executes(ctx -> c.arenas().stopRound(ctx.sender(), ctx.get("arena")))))
                .sub("iceball", s -> gate(s, Feature.ICEBALL).permission(Host.ADMIN)
                        .sub("spawn", sp -> sp.playerOnly()
                                .sub("add", a -> a.playerOnly().arg(Arg.integer("team", 0, at.esoren.vystormminigames.course.IceSettings.MAX_TEAMS).optional())
                                        .executes(ctx -> c.arenas().iceAdd(ctx.player(), false, ctx.get("team"))))
                                .sub("remove", r -> r.playerOnly().arg(Arg.integer("n", 1, 999).suggests((ctx, prefix) -> indices(ctx.player(), "ice-spawn")))
                                        .executes(ctx -> c.arenas().iceRemove(ctx.player(), false, ctx.<Integer>get("n"))))
                                .sub("clear", x -> x.playerOnly().executes(ctx -> c.arenas().iceClear(ctx.player(), false))))
                        .sub("refill", rf -> rf.playerOnly()
                                .sub("add", a -> a.playerOnly().arg(Arg.integer("team", 0, at.esoren.vystormminigames.course.IceSettings.MAX_TEAMS).optional())
                                        .executes(ctx -> c.arenas().iceAdd(ctx.player(), true, ctx.get("team"))))
                                .sub("remove", r -> r.playerOnly().arg(Arg.integer("n", 1, 999).suggests((ctx, prefix) -> indices(ctx.player(), "refill")))
                                        .executes(ctx -> c.arenas().iceRemove(ctx.player(), true, ctx.<Integer>get("n"))))
                                .sub("clear", x -> x.playerOnly().executes(ctx -> c.arenas().iceClear(ctx.player(), true))))
                        .sub("mode", m -> m.playerOnly().arg(Arg.choice("mode", "elimination", "highscore")).executes(ctx -> c.arenas().iceMode(ctx.player(), ctx.get("mode"))))
                        .sub("stop", t -> t.arg(Arg.word("arena").suggests((ctx, prefix) -> iceIds(prefix))).executes(ctx -> c.arenas().stopIce(ctx.sender(), ctx.get("arena")))))
                .sub("launch", s -> gate(s, Feature.ELYTRA).permission(Host.ADMIN).playerOnly().executes(ctx -> c.launch(ctx.player())))
                .sub("exit", s -> shared(s).permission(Host.ADMIN).playerOnly().arg(Arg.choice("action", "clear").optional())
                        .executes(ctx -> c.exit(ctx.player(), ctx.get("action"))))
                .sub("relocate", s -> shared(s).permission(Host.ADMIN).playerOnly().executes(ctx -> c.region(ctx.player(), true)))
                .sub("region", s -> shared(s).permission(Host.ADMIN).playerOnly().executes(ctx -> c.region(ctx.player())))
                .sub("floor", s -> shared(s).permission(Host.ADMIN).playerOnly().arg(Arg.decimal("y", -2048, 2048).suggests((ctx, prefix) -> List.of(Integer.toString(ctx.player().getLocation().getBlockY()))))
                        .executes(ctx -> c.floor(ctx.player(), ctx.<Double>get("y"))))
                .sub("open", s -> shared(s).permission(Host.ADMIN).arg(Arg.word("course").suggests((ctx, prefix) -> courseIds(prefix)))
                        .executes(ctx -> c.state(ctx.sender(), ctx.get("course"), Course.State.OPEN)))
                .sub("close", s -> shared(s).permission(Host.ADMIN).arg(Arg.word("course").suggests((ctx, prefix) -> courseIds(prefix)))
                        .executes(ctx -> c.state(ctx.sender(), ctx.get("course"), Course.State.CLOSED)))
                .sub("delete", s -> shared(s).permission(Host.ADMIN).arg(Arg.word("course").suggests((ctx, prefix) -> courseIds(prefix)))
                        .arg(Arg.choice("confirmation", "confirm").optional())
                        .executes(ctx -> c.delete(ctx.sender(), ctx.get("course"), ctx.get("confirmation") != null)))
                .sub("test", s -> shared(s).permission(Host.ADMIN).playerOnly().arg(Arg.word("course").suggests((ctx, prefix) -> courseIds(prefix)))
                        .executes(ctx -> c.test(ctx.player(), ctx.get("course"))))
                .sub("publish", s -> shared(s).permission(Host.ADMIN).arg(Arg.word("course").suggests((ctx, prefix) -> courseIds(prefix)))
                        .executes(ctx -> {
                            String id = ctx.get("course");
                            Course draft = host.courses().editable(id).orElse(null);
                            if (draft != null && draft.state() == Course.State.OPEN && !CourseGeometry.unsafePositions(draft).isEmpty()) {
                                host.say(ctx.sender(), "unsafe-gates", "positions", CourseGeometry.unsafePositions(draft)); return;
                            }
                            try {
                                if (host.courses().publish(id)) host.say(ctx.sender(), "course-published", "course", id);
                                else host.say(ctx.sender(), "publish-pending", "course", id, "n", host.runs().playersOn(id));
                            } catch (IOException failure) { c.save(ctx.sender(), failure); }
                        }))
                .sub("reload", s -> s.permission(Host.ADMIN).executes(ctx -> c.reload(ctx.sender())))
                .build();
    }
}
