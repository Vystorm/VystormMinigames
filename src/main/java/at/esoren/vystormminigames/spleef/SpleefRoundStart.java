package at.esoren.vystormminigames.spleef;

import at.esoren.vystormminigames.course.Course;
import at.esoren.vystormminigames.course.SpleefSettings;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import at.esoren.vystormminigames.spleef.SpleefRounds.*;

/**
 * Starts the rounds of one {@link SpleefRounds}: the countdown and its minimum, the round set up on its floor and
 * the joins and quits that waited for it. No Bukkit types. Runs inside the engine's monitor (the caller holds it).
 */
final class SpleefRoundStart {
    private final SpleefRounds owner;

    SpleefRoundStart(SpleefRounds owner) { this.owner = owner; }

    void maybeCountdown(Round r) {
        if (r.state != State.WAITING || owner.floors.get(r.id) == null || r.course.floorStale() || owner.scanning.test(r.id)) return;
        int min = r.course.spleef().minPlayers();
        boolean voted = r.queue.size() >= 2 && r.votes.size() >= Math.max(2, (int) Math.ceil(r.queue.size() * SpleefRounds.VOTE_SHARE));
        if (r.queue.size() < min && !voted) return;
        r.effectiveMin = r.queue.size() >= min ? min : 2;
        r.state = State.COUNTDOWN;
        int seconds = r.course.spleef().countdownSeconds();
        r.countdownEnd = owner.clock.getAsLong() + seconds * 1_000_000_000L;
        r.lastSecond = seconds;
        owner.notices.accept(new Notice.CountdownStarted(r.id, seconds, List.copyOf(r.queue)));
    }

    void checkCountdownMin(Round r) {
        if (r.state != State.COUNTDOWN || r.queue.size() >= r.effectiveMin) return;
        r.state = State.WAITING;
        owner.notices.accept(new Notice.CountdownCancelled(r.id, List.copyOf(r.queue)));
    }

    void startRound(Round r) {
        FloorTemplate floor = owner.floors.get(r.id);
        if (floor == null || r.course.floorStale()) { r.state = State.WAITING; return; }
        int n = Math.min(r.queue.size(), r.course.spleef().maxPlayers());
        List<Course.Exit> spawns = Spawns.place(n, r.course.spawns(), floor, feet -> owner.port.spawnClear(r.course, feet));
        n = Math.min(n, spawns.size());
        if (n < (r.test ? 1 : 2)) {
            r.test = false;
            r.state = State.WAITING;
            owner.notices.accept(new Notice.CountdownCancelled(r.id, List.copyOf(r.queue)));
            return;
        }
        List<UUID> players = new ArrayList<>(r.queue.subList(0, n));
        r.queue.removeAll(players);
        r.votes.removeAll(players);
        r.roster.clear(); r.alive.clear(); r.out.clear(); r.done.clear(); r.pending.clear(); r.offFloorSince.clear();
        owner.port.marker(r.id, true);   // before anything breaks: a crash from here on restores the floor at the next start
        r.state = State.RUNNING;
        r.startedAt = owner.clock.getAsLong();
        for (int i = 0; i < players.size(); i++) {
            UUID p = players.get(i);
            boolean began;
            try { began = owner.port.begin(p, r.course, spawns.get(i)); } catch (RuntimeException failed) { began = false; }
            if (began) { r.roster.add(p); r.alive.add(p); }
            else owner.where.remove(p);
        }
        SpleefSettings s = r.course.spleef();
        r.plan = DecayPlan.of(floor, s.decaySeconds() * 1000L, Math.round(s.ringSeconds() * 1000), owner.random);
        owner.notices.accept(new Notice.RoundStarted(r.id, List.copyOf(r.roster), r.test));
        if (r.test ? r.alive.isEmpty() : r.alive.size() < 2) owner.finish(r, Outcome.nobody());
        else if (!r.queue.isEmpty()) for (UUID waiting : r.queue) owner.notices.accept(new Notice.Queued(r.id, waiting, r.queue.size(), s.minPlayers()));
    }

    void processPending(Round r) {
        if (r.pending.isEmpty()) return;
        Map<UUID, Why> batch = new LinkedHashMap<>();
        for (Map.Entry<UUID, Why> e : r.pending.entrySet()) if (r.alive.contains(e.getKey())) batch.put(e.getKey(), e.getValue());
        r.pending.clear();
        if (batch.isEmpty()) return;
        for (Map.Entry<UUID, Why> e : batch.entrySet()) {
            UUID p = e.getKey();
            r.alive.remove(p);
            r.offFloorSince.remove(p);
            if (e.getValue() == Why.QUIT) owner.where.remove(p);   // restored in the quit event
            else if (e.getValue() == Why.LEFT) { owner.port.restore(p, r.course); owner.where.remove(p); }   // leaving means leaving, not watching
            else if (r.state == State.RUNNING && owner.port.eliminated(p, r.course)) r.out.add(p);
            else owner.where.remove(p);
            owner.notices.accept(new Notice.PlayerOut(r.id, p, e.getValue(), r.alive.size(), List.copyOf(r.roster)));
        }
        if (r.state != State.RUNNING) return;
        if (r.test) { if (r.alive.isEmpty()) owner.finish(r, Outcome.nobody()); return; }
        if (r.alive.size() == 1) { owner.finish(r, Outcome.winner(r.alive.iterator().next())); return; }
        if (!r.alive.isEmpty()) return;
        List<UUID> fell = new ArrayList<>();
        for (Map.Entry<UUID, Why> e : batch.entrySet()) if (e.getValue().fell()) fell.add(e.getKey());
        owner.finish(r, fell.size() >= 2 ? Outcome.draw(fell) : fell.size() == 1 ? Outcome.winner(fell.get(0)) : Outcome.nobody());
    }

}
