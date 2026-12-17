package at.esoren.vystormminigames.arena;

import Vystorm.vystorm_core.API;
import at.esoren.vystormminigames.Feature;
import at.esoren.vystormminigames.course.Course;
import at.esoren.vystormminigames.course.Vec;
import at.esoren.vystormminigames.platform.GameServer;
import at.esoren.vystormminigames.ui.Host;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.UUID;
import org.bukkit.Location;
import org.bukkit.OfflinePlayer;
import org.bukkit.World;
import org.bukkit.entity.Player;

/** Delivers round events, titles, markers and action bars for both arena games. Server thread only.
 * Internal, not API.
 */
public final class ArenaFeedback {
    private final java.util.function.Consumer<Player> chatActions;
    private final GameServer server;
    private final Host host;

    public ArenaFeedback(GameServer server, java.util.function.Consumer<Player> chatActions) {
        this.server = server;
        this.host = server.host();
        this.chatActions = chatActions;
    }

    /** The place an arena's round ticks at: the middle of its top floor layer (spleef), else of its region. */
    private Location anchor(Course course) {
        World world = course == null || course.world() == null ? null : server.plugin().getServer().getWorld(course.world());
        if (world == null) return null;
        if (course.mode() == at.esoren.vystormminigames.course.Mode.SPLEEF && host.spleef() != null) {
            var floor = host.spleef().floor(course.id());
            if (floor.isPresent() && !floor.get().layers().isEmpty()) {
                var top = floor.get().layers().get(0);
                return new Location(world, (top.minX() + top.maxX() + 1) / 2.0, top.minY(), (top.minZ() + top.maxZ() + 1) / 2.0);
            }
        }
        Vec middle = course.regionMin().plus(course.regionMax()).scale(0.5);
        return new Location(world, middle.x(), middle.y(), middle.z());
    }

    /** Runs an arena's work on its region's thread (at once on Paper, Purpur and Spigot). */
    public void inArena(String arena, Runnable work) {
        Location at = host.courses() == null ? null : host.courses().get(arena).map(this::anchor).orElse(null);
        server.threads().place(at, work);
    }

    /** Titles and sounds for what the ice-ball engine did: rounds explain themselves in the world, no chat lines. */
    public void iceNotice(at.esoren.vystormminigames.iceball.IceRounds.Notice notice) {
        String arena = arenaName(notice.arena());
        switch (notice) {
            case at.esoren.vystormminigames.iceball.IceRounds.Notice.CountdownStarted c -> {
                for (UUID p : c.players()) sound(server.online(p), "minecraft:block.note_block.chime", 1f);
            }
            case at.esoren.vystormminigames.iceball.IceRounds.Notice.Countdown c -> {
                if (c.secondsLeft() > 5) break;
                for (UUID p : c.players()) {
                    Player player = server.online(p);
                    if (player == null) continue;
                    title(player, host.legacy(player, "iceball.title.countdown", "s", c.secondsLeft()), host.legacy(player, "iceball.title.countdown-sub", "arena", arena), 0, 22, 0);
                    sound(player, "minecraft:block.note_block.hat", 1f);
                }
            }
            case at.esoren.vystormminigames.iceball.IceRounds.Notice.CountdownCancelled c -> {
                for (UUID p : c.players()) sound(server.online(p), "minecraft:block.note_block.bass", 0.7f);
            }
            case at.esoren.vystormminigames.iceball.IceRounds.Notice.RoundStarted r -> {
                for (UUID p : r.players()) {
                    Player player = server.online(p);
                    if (player == null) continue;
                    int team = r.teams().getOrDefault(p, 0);
                    String sub = r.test() ? host.legacy(player, "iceball.title.test") : team > 0
                            ? at.esoren.vystormminigames.iceball.IceTeams.chat(team) + host.legacy(player, "iceball.title.team", "team", host.text(player, "iceball.team." + team))
                            : host.legacy(player, "iceball.title.free-for-all");
                    title(player, host.legacy(player, "iceball.title.go"), sub, 0, 30, 10);
                }
            }
            case at.esoren.vystormminigames.iceball.IceRounds.Notice.PlayerOut o -> {
                Player player = server.online(o.player());
                if (player != null && o.why() != at.esoren.vystormminigames.iceball.IceRounds.Why.LEFT && o.why() != at.esoren.vystormminigames.iceball.IceRounds.Why.QUIT)
                    title(player, host.legacy(player, "iceball.title.out"), host.legacy(player, "iceball.why." + o.why().name().toLowerCase(Locale.ROOT),
                            "name", o.by() == null ? "" : names(List.of(o.by()))), 0, 40, 10);
                if (o.by() != null) sound(server.online(o.by()), "minecraft:entity.player.levelup", 1.4f);
            }
            case at.esoren.vystormminigames.iceball.IceRounds.Notice.FinalSeconds f -> {
                // the last ten seconds tick audibly, higher towards the end
                for (UUID p : f.players()) {
                    Player player = server.online(p);
                    float pitch = 0.9f + (at.esoren.vystormminigames.iceball.IceRounds.FINAL_SECONDS - f.secondsLeft()) * 0.08f;
                    if (player != null) server.threads().player(player, () -> player.playSound(player.getLocation(), "minecraft:block.note_block.hat", 0.8f, pitch));
                }
            }
            case at.esoren.vystormminigames.iceball.IceRounds.Notice.RoundEnded e -> {
                // highscores first: the end title shows whether the score is a new personal best
                Map<UUID, at.esoren.vystormminigames.iceball.IceHighscores.Result> best = Map.of();
                if (e.highscore() && e.counts() && Feature.LEADERBOARDS.on())
                    best = host.iceScores().record(e.arena(), e.scores(), p -> names(List.of(p)));
                for (UUID p : e.roster()) {
                    Player player = server.online(p);
                    if (player == null || !host.ice().arenaOf(p).filter(e.arena()::equals).isPresent()) continue;
                    String head = switch (e.outcome().kind()) {
                        case WINNER -> e.outcome().team() > 0
                                ? at.esoren.vystormminigames.iceball.IceTeams.chat(e.outcome().team()) + host.legacy(player, "iceball.title.team-wins", "team", host.text(player, "iceball.team." + e.outcome().team()))
                                : host.legacy(player, "iceball.title.wins", "name", names(e.outcome().winners()));
                        case DRAW -> host.legacy(player, "iceball.title.draw");
                        case VOID -> host.legacy(player, e.test() ? "iceball.title.test-over" : "iceball.title.void");
                    };
                    String sub = e.outcome().timeUp() ? host.legacy(player, "iceball.title.time-up") : "";
                    if (e.highscore() && e.scores().containsKey(p)) {
                        int score = e.scores().get(p);
                        var mine = best.get(p);
                        sub = mine == null ? host.legacy(player, "iceball.title.score", "score", score)
                                : mine.newBest() ? host.legacy(player, "iceball.title.score-new-best", "score", score)
                                : host.legacy(player, "iceball.title.score-best", "score", score, "best", mine.previousBest());
                    }
                    title(player, head, sub, 0, 60, 10);
                    sound(player, e.outcome().winners().contains(p) ? "minecraft:ui.toast.challenge_complete" : "minecraft:block.note_block.didgeridoo", 0.9f);
                }
                if (e.counts() && Feature.LEADERBOARDS.on()) {
                    var outcome = e.outcome().kind() == at.esoren.vystormminigames.iceball.IceRounds.Kind.WINNER
                            ? new at.esoren.vystormminigames.spleef.SpleefRounds.Outcome(at.esoren.vystormminigames.spleef.SpleefRounds.Kind.WINNER, e.outcome().winners())
                            : at.esoren.vystormminigames.spleef.SpleefRounds.Outcome.draw(e.outcome().winners());
                    host.spleefStats().record(e.arena(), e.roster(), outcome, p -> names(List.of(p)), System.currentTimeMillis());
                }
                server.core().debug().low("Ice-ball round of " + e.arena() + " ended: " + e.outcome());
            }
            default -> { }
        }
    }

    @SuppressWarnings("deprecation") // the String title setter is the one Spigot, Paper and Purpur share
    private void title(Player player, String title, String subtitle, int in, int stay, int out) {
        server.threads().player(player, () -> player.sendTitle(title, subtitle, in, stay, out));
    }

    private void sound(Player player, String sound, float pitch) {
        if (player != null) server.threads().player(player, () -> player.playSound(player.getLocation(), sound, 1f, pitch));
    }

    /** The action bar of everyone in an ice-ball arena: waiting count or countdown, hearts and time, the watchers' view. */
    public void iceBars() {
        for (Course course : host.courses().all()) {
            if (course.mode() != at.esoren.vystormminigames.course.Mode.ICEBALL) continue;
            String id = course.id();
            var state = host.ice().state(id).orElse(at.esoren.vystormminigames.iceball.IceRounds.State.WAITING);
            for (UUID p : host.ice().joined(id)) {
                Player player = server.online(p);
                if (player == null) continue;
                if (state == at.esoren.vystormminigames.iceball.IceRounds.State.COUNTDOWN)
                    server.bar(player, "iceball.bar-countdown", "arena", course.name(), "s", host.ice().countdownLeft(id));
                else server.bar(player, "iceball.bar-waiting", "arena", course.name(), "n", host.ice().joined(id).size(), "min", course.ice().minPlayers());
            }
            if (state != at.esoren.vystormminigames.iceball.IceRounds.State.RUNNING) continue;
            long secs = host.ice().secondsLeft(id);
            String time = String.format(Locale.ROOT, "%d:%02d", secs / 60, secs % 60);
            if (host.ice().highscore(id)) { highscoreBars(id, time, secs <= at.esoren.vystormminigames.iceball.IceRounds.FINAL_SECONDS); continue; }
            for (UUID p : host.ice().alive(id)) {
                Player player = server.online(p);
                if (player == null) continue;
                int team = host.ice().team(p);
                String hearts = String.format(Locale.ROOT, "%.1f", host.ice().halfHearts(p) / 2.0).replace(".0", "");
                if (team > 0) server.bar(player, "iceball.bar-team", "hearts", hearts, "hits", host.ice().hits(p), "time", time,
                        "team", host.text(player, "iceball.team." + team), "left", String.format(Locale.ROOT, "%.1f", host.ice().teamHalfHearts(id, team) / 2.0).replace(".0", ""));
                else server.bar(player, "iceball.bar", "hearts", hearts, "hits", host.ice().hits(p), "time", time, "left", host.ice().alive(id).size());
            }
            for (UUID p : host.ice().watching(id)) {
                Player player = server.online(p);
                if (player != null) server.bar(player, "iceball.bar-watching", "time", time, "left", host.ice().alive(id).size());
            }
        }
    }

    /**
     * The action bar of a highscore round: own score, the place and the leader's score (teams: the own team's score and
     * the best other team's), the timer; the last ten seconds in red.
     */
    private void highscoreBars(String id, String time, boolean last) {
        var ranking = host.ice().ranking(id);
        int leader = ranking.isEmpty() ? 0 : ranking.get(0).getValue();
        java.util.Map<Integer, Integer> teamScores = new java.util.TreeMap<>();
        for (var entry : ranking) {
            int team = host.ice().team(entry.getKey());
            if (team > 0) teamScores.merge(team, entry.getValue(), Integer::sum);
        }
        for (int i = 0; i < ranking.size(); i++) {
            UUID p = ranking.get(i).getKey();
            Player player = server.online(p);
            if (player == null) continue;
            Object clock = server.lang().component(player, last ? "iceball.time-last" : "iceball.time", "time", time);
            int team = host.ice().team(p);
            String key = host.ice().watchingNow(p) ? "iceball.bar-score-watching" : team > 0 ? "iceball.bar-score-team" : "iceball.bar-score";
            if (team > 0) {
                int own = teamScores.getOrDefault(team, 0), other = 0;
                for (var t : teamScores.entrySet()) if (t.getKey() != team) other = Math.max(other, t.getValue());
                server.bar(player, key, "score", ranking.get(i).getValue(), "team", host.text(player, "iceball.team." + team), "teamscore", own,
                        "other", other, "time", clock);
            } else {
                server.bar(player, key, "score", ranking.get(i).getValue(), "place", i + 1, "of", ranking.size(), "leader", leader, "time", clock);
            }
        }
    }

    /**
     * Refill points show themselves in the world: snowflakes (team points: dust in the team colour) while they hold
     * ice balls, nothing while they refill. Admins who edit the arena also see its spawn points.
     */
    public void iceMarkers() {
        for (Course course : host.courses().all()) {
            if (course.mode() != at.esoren.vystormminigames.course.Mode.ICEBALL || course.state() == Course.State.CLOSED || !Feature.ICEBALL.on()) continue;
            Location at = anchor(course);
            // only arenas someone is near (a loaded middle); the particles are made on the arena's region thread
            if (at == null || !at.getWorld().isChunkLoaded(at.getBlockX() >> 4, at.getBlockZ() >> 4)) continue;
            server.threads().place(at, () -> iceMarkers(course, at.getWorld()));
        }
    }

    private void iceMarkers(Course course, World world) {
        {
            List<Course.Spot> refills = course.refills();
            for (int i = 0; i < refills.size(); i++) {
                Course.Spot s = refills.get(i);
                if (!host.ice().refillReady(course.id(), i) || !world.isChunkLoaded((int) Math.floor(s.feet().x()) >> 4, (int) Math.floor(s.feet().z()) >> 4)) continue;
                if (!server.threads().owns(new Location(world, s.feet().x(), s.feet().y(), s.feet().z()))) continue;   // another region's point (Folia)
                Location spot = new Location(world, s.feet().x(), s.feet().y() + 0.6, s.feet().z());
                if (s.team() > 0 && course.ice().teamPlay())
                    world.spawnParticle(org.bukkit.Particle.DUST, spot, 8, 0.25, 0.35, 0.25, 0,
                            new org.bukkit.Particle.DustOptions(at.esoren.vystormminigames.iceball.IceTeams.color(s.team()), 1.4f));
                else world.spawnParticle(org.bukkit.Particle.SNOWFLAKE, spot, 6, 0.25, 0.35, 0.25, 0.01);
            }
            for (var entry : host.wand().editors().entrySet()) {
                if (!entry.getValue().equals(course.id())) continue;
                Player admin = server.online(entry.getKey());
                if (admin == null) continue;
                server.threads().player(admin, () -> {
                    if (!admin.getWorld().equals(world) || !admin.hasPermission(Host.ADMIN)) return;
                    for (Course.Spot s : course.iceSpawns())
                        admin.spawnParticle(org.bukkit.Particle.END_ROD, new Location(world, s.feet().x(), s.feet().y() + 0.2, s.feet().z()), 3, 0.1, 0.1, 0.1, 0);
                });
            }
        }
    }

    public String arenaName(String id) { return host.courses().get(id).map(Course::name).orElse(id); }

    private String names(List<UUID> players) {
        List<String> out = new ArrayList<>();
        for (UUID p : players) { OfflinePlayer o = server.plugin().getServer().getOfflinePlayer(p); out.add(o.getName() == null ? p.toString().substring(0, 8) : o.getName()); }
        return String.join(", ", out);
    }

    /** Messages and Bukkit events for what the round engine did. */
    public void spleefNotice(at.esoren.vystormminigames.spleef.SpleefRounds.Notice notice) {
        String arena = arenaName(notice.arena());
        switch (notice) {
            case at.esoren.vystormminigames.spleef.SpleefRounds.Notice.Queued q -> {
                host.say(server.online(q.player()), "waiting-place", "arena", arena, "n", host.spleef().queue(q.arena()).indexOf(q.player()) + 1, "left", host.spleef().alive(q.arena()).size());
                if (host.spleef().voteUseful(q.player())) host.say(server.online(q.player()), "vote-hint");
            }
            case at.esoren.vystormminigames.spleef.SpleefRounds.Notice.Unqueued u -> host.say(server.online(u.player()), "spleef.unqueued", "arena", arena);
            case at.esoren.vystormminigames.spleef.SpleefRounds.Notice.CountdownStarted c -> {
                for (UUID p : c.queue()) host.say(server.online(p), "spleef.countdown-started", "arena", arena, "s", c.seconds());
            }
            case at.esoren.vystormminigames.spleef.SpleefRounds.Notice.Countdown c -> {
                for (UUID p : c.queue()) { Player player = server.online(p); if (player != null) server.bar(player, "spleef.countdown-bar", "arena", arena, "s", c.secondsLeft()); }
            }
            case at.esoren.vystormminigames.spleef.SpleefRounds.Notice.CountdownCancelled c -> {
                for (UUID p : c.queue()) host.say(server.online(p), "spleef.countdown-cancelled", "arena", arena);
            }
            case at.esoren.vystormminigames.spleef.SpleefRounds.Notice.RoundStarted r -> {
                for (UUID p : r.players()) host.say(server.online(p), r.test() ? "spleef.test-started" : "spleef.round-started", "arena", arena, "n", r.players().size());
                boolean ranked = !r.test() && Feature.LEADERBOARDS.on() && host.courses().get(r.arena()).map(c -> r.players().size() >= c.spleef().statsMinPlayers()).orElse(false);
                for (UUID p : r.players()) host.say(server.online(p), ranked ? "counted" : "practice");
                server.plugin().getServer().getPluginManager().callEvent(new at.esoren.vystormminigames.spleef.RoundEvents.RoundStartedEvent(r.arena(), r.players(), r.test()));
            }
            case at.esoren.vystormminigames.spleef.SpleefRounds.Notice.PlayerOut o -> {
                String name = names(List.of(o.player()));
                host.say(server.online(o.player()), "spleef.you-out", "arena", arena, "reason", host.text(server.online(o.player()), "spleef.why." + o.why().name().toLowerCase(Locale.ROOT).replace('_', '-')));
                Player spectator = server.online(o.player());
                if (spectator != null && host.spleef().watchingNow(o.player())) server.threads().player(spectator, () -> chatActions.accept(spectator));
                for (UUID p : o.roster()) if (!p.equals(o.player()) && inRound(p, o.arena())) host.say(server.online(p), "spleef.out", "name", name, "left", o.left());
            }
            case at.esoren.vystormminigames.spleef.SpleefRounds.Notice.RoundEnded e -> {
                String key = e.test() ? "spleef.test-ended" : switch (e.outcome().kind()) {
                    case WINNER -> "spleef.winner";
                    case DRAW -> "spleef.draw";
                    case VOID -> "spleef.void";
                };
                for (UUID p : e.roster()) if (inRound(p, e.arena())) {
                    host.say(server.online(p), key, "arena", arena, "name", names(e.outcome().winners()));
                    host.say(server.online(p), e.counts() && Feature.LEADERBOARDS.on() ? "counted" : "practice");
                }
                if (e.counts() && Feature.LEADERBOARDS.on())
                    host.spleefStats().record(e.arena(), e.roster(), e.outcome(), p -> names(List.of(p)), System.currentTimeMillis());
                server.plugin().getServer().getPluginManager().callEvent(new at.esoren.vystormminigames.spleef.RoundEvents.RoundEndedEvent(e.arena(), e.outcome().kind(), e.outcome().winners(), e.roster(), e.counts()));
            }
            case at.esoren.vystormminigames.spleef.SpleefRounds.Notice.FloorRestored f -> server.core().debug().low("Spleef floor of " + f.arena() + " restored.");
        }
    }

    /** The action bar of spleef players: players left and when the floor starts to vanish. */
    private boolean inRound(UUID player, String arena) {
        return host.spleef().arenaOf(player).filter(arena::equals).isPresent() && !host.spleef().queue(arena).contains(player);
    }

    /** Captures the visible round counters. Any thread. */
    private record ArenaBar(String arena, int left, long decay, long rim) {}
    /** Tracks the last bar and its send time. Any thread. */
    private record SentBar(ArenaBar value, long at) {}
    private Map<UUID, SentBar> lastBars = Map.of();

    public void spleefBars() {
        long now = System.nanoTime();
        Map<UUID, SentBar> visible = new java.util.HashMap<>();
        for (Course course : host.courses().all()) {
            if (course.mode() != at.esoren.vystormminigames.course.Mode.SPLEEF) continue;
            if (host.spleef().state(course.id()).orElse(null) != at.esoren.vystormminigames.spleef.SpleefRounds.State.RUNNING) continue;
            int left = host.spleef().alive(course.id()).size();
            long decay = host.spleef().secondsToDecay(course.id());
            List<UUID> viewers = new ArrayList<>(host.spleef().alive(course.id()));
            viewers.addAll(host.spleef().watching(course.id()));
            for (UUID id : viewers) {
                Player p = server.online(id);
                long rim = host.spleef().rimSeconds(id);
                if (p == null || (rim < 0 && server.quiet(p))) continue;
                ArenaBar value = new ArenaBar(course.name(), left, decay, rim);
                SentBar previous = lastBars.get(id);
                if (previous != null && previous.value().equals(value) && now - previous.at() < 1_900_000_000L) {
                    visible.put(id, previous);
                    continue;
                }
                if (rim >= 0) server.bar(p, "off-floor-warning", "s", rim);
                else server.bar(p, decay > 0 ? "spleef.bar" : "spleef.bar-decay", "arena", course.name(), "left", left, "s", decay);
                visible.put(id, new SentBar(value, now));
            }
        }
        lastBars = visible;
    }
}
