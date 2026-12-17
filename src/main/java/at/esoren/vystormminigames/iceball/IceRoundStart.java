package at.esoren.vystormminigames.iceball;

import at.esoren.vystormminigames.course.Course;
import at.esoren.vystormminigames.course.IceSettings;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Random;
import java.util.UUID;
import at.esoren.vystormminigames.iceball.IceRounds.*;

/**
 * Starts the rounds of one {@link IceRounds}: the countdown once enough players joined, the teams dealt and their
 * spawns, and the round set up. No Bukkit types. Runs inside the engine's monitor (the caller holds it).
 */
final class IceRoundStart {
    private final IceRounds owner;

    IceRoundStart(IceRounds owner) { this.owner = owner; }

    void maybeCountdown(Round r) {
        if (r.state != State.WAITING || r.joined.size() < r.course.ice().minPlayers()) return;
        r.state = State.COUNTDOWN;
        int seconds = r.course.ice().countdownSeconds();
        r.countdownEnd = owner.clock.getAsLong() + seconds * 1_000_000_000L;
        r.lastSecond = seconds;
        owner.notices.accept(new Notice.CountdownStarted(r.id, seconds, List.copyOf(r.joined)));
    }

    /** Teams for a round: the players in random order, dealt out in turn (sizes differ by at most one). */
    static Map<UUID, Integer> deal(List<UUID> players, int teams, Random random) {
        Map<UUID, Integer> out = new LinkedHashMap<>();
        if (teams < 2) return out;
        List<UUID> order = new ArrayList<>(players);
        Collections.shuffle(order, random);
        for (int i = 0; i < order.size(); i++) out.put(order.get(i), i % teams + 1);
        return out;
    }

    /** The spawns of a team: its own points, else the shared ones (team 0), else all. */
    static List<Course.Spot> spawnsFor(List<Course.Spot> spawns, int team) {
        List<Course.Spot> own = spawns.stream().filter(s -> team > 0 && s.team() == team).toList();
        if (!own.isEmpty()) return own;
        List<Course.Spot> shared = spawns.stream().filter(s -> s.team() == 0).toList();
        return shared.isEmpty() ? spawns : shared;
    }

    void startRound(Round r) {
        List<UUID> players = new ArrayList<>(r.joined);
        IceSettings s = r.course.ice();
        if (players.size() < (r.test ? 1 : 2) || r.course.iceSpawns().isEmpty()) {
            r.state = State.WAITING;
            r.test = false;
            owner.notices.accept(new Notice.CountdownCancelled(r.id, List.copyOf(r.joined)));
            return;
        }
        r.joined.clear();
        IceRounds.clearRound(r);
        r.highscore = s.highscore();
        r.lastFinal = 0;
        r.teamCount = s.teamPlay() && !r.test ? Math.min(s.teams(), players.size()) : 0;
        if (r.teamCount < 2) r.teamCount = 0;
        r.teams.putAll(deal(players, r.teamCount, owner.random));
        r.state = State.RUNNING;
        r.startedAt = owner.clock.getAsLong();
        Map<Integer, Integer> used = new HashMap<>();
        int startHearts = r.highscore ? IceRounds.FULL_HALF_HEARTS : s.halfHearts();
        for (UUID p : players) {
            int team = r.teams.getOrDefault(p, 0);
            List<Course.Spot> spawns = spawnsFor(r.course.iceSpawns(), team);
            int n = used.merge(team, 1, Integer::sum) - 1;
            try { owner.port.begin(p, r.course, spawns.get(n % spawns.size()), team, startHearts); }
            catch (RuntimeException failed) { owner.where.remove(p); owner.port.restore(p, r.course); continue; }
            r.roster.add(p);
            r.alive.add(p);
            r.hearts.put(p, startHearts);
        }
        owner.notices.accept(new Notice.RoundStarted(r.id, List.copyOf(r.roster), Map.copyOf(r.teams), r.test));
        if (r.test ? r.alive.isEmpty() : r.alive.size() < 2) owner.finish(r, Outcome.nobody(false));
        else owner.checkEnd(r);
    }

}
