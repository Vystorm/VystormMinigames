package at.esoren.vystormminigames.spleef;

import java.util.List;
import java.util.Map;
import java.util.UUID;
import at.esoren.vystormminigames.spleef.SpleefRounds.*;

/**
 * Ends the rounds of one {@link SpleefRounds}: the winner and the outcome, each player's finish, stopping a round
 * and the quits that waited for it. No Bukkit types. Runs inside the engine's monitor (the caller holds it).
 */
final class SpleefRoundEnd {
    private final SpleefRounds owner;

    SpleefRoundEnd(SpleefRounds owner) { this.owner = owner; }

    void finish(Round r, Outcome outcome) {
        r.done.addAll(r.alive);
        r.alive.clear();
        r.offFloorSince.clear();
        r.state = State.ENDED;
        r.endedAt = owner.clock.getAsLong();
        boolean counts = !r.test && outcome.kind() != Kind.VOID && r.roster.size() >= r.course.spleef().statsMinPlayers();
        owner.notices.accept(new Notice.RoundEnded(r.id, outcome, List.copyOf(r.roster), counts, r.test));
    }

    /** ENDED is over: everybody still in the round gets their things back; the floor is restored next. */
    void endRound(Round r) {
        List<UUID> again = r.roster.stream().filter(p -> !owner.where.containsKey(p) || r.id.equals(owner.where.get(p))).filter(owner.rematches::remove).toList();
        for (UUID p : List.copyOf(r.out)) finishPlayer(r, p);
        for (UUID p : List.copyOf(r.done)) finishPlayer(r, p);
        r.out.clear();
        r.done.clear();
        r.roster.clear();
        r.plan = null;
        r.state = State.RESTORING;
        for (UUID p : again) owner.join(p, r.course);
        r.cursor = new FloorTemplate.Cursor();
    }

    /** One player's part in a round is over: the state comes back (once). */
    void finishPlayer(Round r, UUID p) {
        r.out.remove(p);
        r.done.remove(p);
        if (r.id.equals(owner.where.get(p))) owner.where.remove(p);
        owner.port.restore(p, r.course);
    }

    /** Ends the round of an arena now (closed, deleted, switched off, plugin disabled): void, all restored, floor whole. */
    void stop(Round r) {
        owner.rematches.removeAll(r.roster);
        if (r.state == State.RUNNING) {
            processPendingQuitsOnly(r);
            finish(r, Outcome.nobody());
        }
        if (r.state == State.ENDED) endRound(r);
        for (UUID p : List.copyOf(r.queue)) { owner.where.remove(p); owner.notices.accept(new Notice.Unqueued(r.id, p)); }
        r.queue.clear();
        r.votes.clear();
        if (r.state == State.COUNTDOWN) r.state = State.WAITING;
        if (r.state == State.RESTORING) {
            FloorTemplate floor = owner.floors.get(r.id);
            if (floor == null || !owner.port.worldLoaded(r.course)) return;
            if (!floor.restore((x, y, z, data) -> owner.port.block(r.course, x, y, z, data), r.cursor, owner.restoreBudget)) return;
            owner.port.marker(r.id, false);
            r.state = State.WAITING;
            r.cursor = null;
            r.test = false;
        }
    }

    /** Before a forced end: quitters already got their things back and must not be restored again. */
    void processPendingQuitsOnly(Round r) {
        for (Map.Entry<UUID, Why> e : List.copyOf(r.pending.entrySet()))
            if (e.getValue() == Why.QUIT && r.alive.remove(e.getKey())) owner.where.remove(e.getKey());
        r.pending.clear();
    }

}
