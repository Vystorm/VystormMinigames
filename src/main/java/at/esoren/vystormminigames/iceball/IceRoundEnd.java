package at.esoren.vystormminigames.iceball;

import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;
import java.util.UUID;
import at.esoren.vystormminigames.iceball.IceRounds.*;

/**
 * Ends the rounds of one {@link IceRounds}: eliminations, the end checks, time-up for team and highscore rounds,
 * the outcome and its notices, and clearing the round. No Bukkit types. Runs inside the engine's monitor (the
 * caller holds it).
 */
final class IceRoundEnd {
    private final IceRounds owner;

    IceRoundEnd(IceRounds owner) { this.owner = owner; }

    void eliminate(Round r, UUID p, Why why, UUID by) {
        r.alive.remove(p);
        r.hearts.put(p, 0);
        if (owner.port.eliminated(p, r.course)) r.out.add(p);
        else owner.where.remove(p);
        owner.notices.accept(new Notice.PlayerOut(r.id, p, why, by, List.copyOf(r.roster)));
    }

    /** One player (one team) left wins; nobody left = void. */
    void checkEnd(Round r) {
        if (r.state != State.RUNNING) return;
        if (r.test) { if (r.alive.isEmpty()) finish(r, Outcome.nobody(false)); return; }
        if (r.alive.isEmpty()) { finish(r, Outcome.nobody(false)); return; }
        if (r.teamCount >= 2) {
            Set<Integer> teamsLeft = new java.util.HashSet<>();
            for (UUID p : r.alive) teamsLeft.add(r.teams.getOrDefault(p, 0));
            if (teamsLeft.size() == 1) {
                int team = teamsLeft.iterator().next();
                finish(r, new Outcome(Kind.WINNER, members(r, team), team, false));
            }
        } else if (r.alive.size() == 1) finish(r, new Outcome(Kind.WINNER, List.copyOf(r.alive), 0, false));
    }

    List<UUID> members(Round r, int team) {
        List<UUID> out = new ArrayList<>();
        for (UUID p : r.roster) if (r.teams.getOrDefault(p, 0) == team && owner.where.containsKey(p) && r.id.equals(owner.where.get(p))) out.add(p);
        return out;
    }

    /** The timer ran out: most hearts left (teams: the sum of alive members), then most hits; else a draw. */
    void timeUp(Round r) {
        if (r.test) { finish(r, Outcome.nobody(true)); return; }
        if (r.highscore) { highscoreTimeUp(r); return; }
        if (r.teamCount >= 2) {
            Map<Integer, int[]> score = new TreeMap<>();   // team -> {hearts, hits}
            for (UUID p : r.roster) {
                int team = r.teams.getOrDefault(p, 0);
                int[] s = score.computeIfAbsent(team, t -> new int[2]);
                if (r.alive.contains(p)) s[0] += r.hearts.getOrDefault(p, 0);
                s[1] += r.hits.getOrDefault(p, 0);
            }
            score.entrySet().removeIf(e -> e.getValue()[0] == 0);
            List<Integer> best = best(score);
            if (best.isEmpty()) { finish(r, Outcome.nobody(true)); return; }
            if (best.size() == 1) { finish(r, new Outcome(Kind.WINNER, members(r, best.get(0)), best.get(0), true)); return; }
            List<UUID> tied = new ArrayList<>();
            for (int t : best) tied.addAll(members(r, t));
            finish(r, new Outcome(Kind.DRAW, tied, 0, true));
            return;
        }
        Map<UUID, int[]> score = new LinkedHashMap<>();
        for (UUID p : r.alive) score.put(p, new int[]{r.hearts.getOrDefault(p, 0), r.hits.getOrDefault(p, 0)});
        List<UUID> best = best(score);
        if (best.isEmpty()) finish(r, Outcome.nobody(true));
        else finish(r, new Outcome(best.size() == 1 ? Kind.WINNER : Kind.DRAW, best, 0, true));
    }

    /**
     * Highscore at the timer: the highest score (teams: the sum of the members still in the arena, a team needs one
     * member still playing), then the fewest times hit; else a draw. Players out by the region or a death keep their
     * points for their team but cannot win alone.
     */
    void highscoreTimeUp(Round r) {
        if (r.teamCount >= 2) {
            Map<Integer, int[]> score = new TreeMap<>();   // team -> {points, -times hit}
            Set<Integer> playing = new java.util.HashSet<>();
            for (UUID p : r.alive) playing.add(r.teams.getOrDefault(p, 0));
            for (UUID p : r.roster) {
                if (!r.id.equals(owner.where.get(p))) continue;
                int team = r.teams.getOrDefault(p, 0);
                int[] s = score.computeIfAbsent(team, t -> new int[2]);
                s[0] += r.points.getOrDefault(p, 0);
                s[1] -= r.taken.getOrDefault(p, 0);
            }
            score.keySet().retainAll(playing);
            finish(r, teamOutcome(r, best(score)));
            return;
        }
        Map<UUID, int[]> score = new LinkedHashMap<>();
        for (UUID p : r.alive) score.put(p, new int[]{r.points.getOrDefault(p, 0), -r.taken.getOrDefault(p, 0)});
        List<UUID> best = best(score);
        if (best.isEmpty()) finish(r, Outcome.nobody(true));
        else finish(r, new Outcome(best.size() == 1 ? Kind.WINNER : Kind.DRAW, best, 0, true));
    }

    Outcome teamOutcome(Round r, List<Integer> best) {
        if (best.isEmpty()) return Outcome.nobody(true);
        if (best.size() == 1) return new Outcome(Kind.WINNER, members(r, best.get(0)), best.get(0), true);
        List<UUID> tied = new ArrayList<>();
        for (int t : best) tied.addAll(members(r, t));
        return new Outcome(Kind.DRAW, tied, 0, true);
    }

    /** The keys with the highest {hearts, hits} (highscore: {points, minus times hit}). */
    static <K> List<K> best(Map<K, int[]> score) {
        int hearts = -1, hits = -1;
        List<K> out = new ArrayList<>();
        for (Map.Entry<K, int[]> e : score.entrySet()) {
            int h = e.getValue()[0], k = e.getValue()[1];
            if (h > hearts || h == hearts && k > hits) { hearts = h; hits = k; out.clear(); out.add(e.getKey()); }
            else if (h == hearts && k == hits) out.add(e.getKey());
        }
        return out;
    }

    void finish(Round r, Outcome outcome) {
        r.state = State.ENDED;
        r.endedAt = owner.clock.getAsLong();
        boolean counts = !r.test && outcome.kind() != Kind.VOID && r.roster.size() >= r.course.ice().statsMinPlayers();
        Map<UUID, Integer> scores = new LinkedHashMap<>();
        if (r.highscore) for (UUID p : owner.inArena(r)) scores.put(p, r.points.getOrDefault(p, 0));
        owner.notices.accept(new Notice.RoundEnded(r.id, outcome, List.copyOf(r.roster), counts, r.test, r.highscore, Collections.unmodifiableMap(scores)));
    }

    /** ENDED is over: everybody still in the round gets their things back. */
    void endRound(Round r) {
        for (UUID p : List.copyOf(r.roster)) {
            if (!r.id.equals(owner.where.get(p)) || r.joined.contains(p)) continue;
            owner.where.remove(p);
            owner.port.restore(p, r.course);
        }
        clearRound(r);
        r.teamCount = 0;
        r.test = false;
        r.highscore = false;
        r.state = State.WAITING;
        owner.maybeCountdown(r);
    }

    static void clearRound(Round r) {
        r.roster.clear(); r.alive.clear(); r.out.clear(); r.hearts.clear(); r.hits.clear(); r.teams.clear(); r.refillReady.clear();
        r.points.clear(); r.taken.clear(); r.immuneUntil.clear(); r.nextBall.clear();
    }

}
