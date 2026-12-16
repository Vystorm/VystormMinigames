package at.esoren.vystormminigames.spleef;

import static org.junit.jupiter.api.Assertions.*;

import at.esoren.vystormminigames.course.Course;
import at.esoren.vystormminigames.course.Mode;
import at.esoren.vystormminigames.course.Rules;
import at.esoren.vystormminigames.course.Vec;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Random;
import java.util.Set;
import java.util.TreeSet;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

class SpleefRoundsTest {
    static final long S = 1_000_000_000L;

    /** Sessions, spectators, the floor and the round marker, as plain data. */
    static final class FakePort implements SpleefRounds.Port {
        final Set<UUID> saved = new HashSet<>();
        final Map<UUID, Integer> restores = new HashMap<>();
        final Set<UUID> failBegin = new HashSet<>();
        final Set<String> broken = new HashSet<>();
        final Map<String, Boolean> markers = new HashMap<>();
        final List<String> errors = new ArrayList<>();
        final Map<UUID, Course.Exit> spawnedAt = new HashMap<>();
        boolean spectators = true;
        boolean loaded = true;
        @Override public boolean worldLoaded(Course course) { return loaded; }

        @Override public boolean begin(UUID p, Course arena, Course.Exit spawn) {
            if (failBegin.contains(p)) return false;
            if (saved.contains(p)) errors.add("began twice without a restore: " + p);
            saved.add(p);
            restores.put(p, 0);
            spawnedAt.put(p, spawn);
            return true;
        }
        @Override public boolean eliminated(UUID p, Course arena) {
            if (spectators) return true;
            restore(p, arena);
            return false;
        }
        @Override public void restore(UUID p, Course arena) {
            if (!saved.remove(p)) { errors.add("restored without a saved state (twice?): " + p); return; }
            restores.merge(p, 1, Integer::sum);
        }
        @Override public void block(Course arena, int x, int y, int z, String data) {
            String key = x + "," + y + "," + z;
            if (SpleefRounds.AIR.equals(data) && FLOOR.floor(x, y, z)) broken.add(key); else broken.remove(key);
        }
        @Override public void marker(String arena, boolean round) { markers.put(arena, round); }
    }

    static final FloorTemplate FLOOR;
    static {
        FloorTemplateTest.FakeWorld w = new FloorTemplateTest.FakeWorld();
        w.fill(0, 64, 0, 4, 4, "minecraft:snow_block");
        try { FLOOR = FloorTemplate.scan(FloorTemplate.Box.of(-2, 60, -2, 6, 70, 6), Set.of("SNOW_BLOCK"), w); }
        catch (FloorTemplate.FloorException impossible) { throw new IllegalStateException(impossible); }
    }

    static Course arena() {
        Course c = new Course("pit", "Pit", Mode.SPLEEF, "world", new Vec(-2, 60, -2), new Vec(6, 70, 6), 63);
        c.rules(Rules.spleefArena());
        c.state(Course.State.OPEN);
        c.spleef(c.spleef().with("countdownSeconds", 3).with("decaySeconds", 10).with("ringSeconds", 1.0).with("maxPlayers", 8));
        return c;
    }

    long now;
    FakePort port;
    SpleefRounds rounds;
    Course arena;
    final List<SpleefRounds.Notice> notices = new ArrayList<>();
    final UUID a = UUID.randomUUID(), b = UUID.randomUUID(), c = UUID.randomUUID();

    @BeforeEach void setUp() {
        port = new FakePort();
        rounds = engine(port);
        arena = arena();
        rounds.sync(List.of(arena));
    }

    @Test void ticking_listsOnlyArenasThatNeedTheClock_andTickOfOneArenaAdvancesOnlyIt() {
        assertEquals(List.of(), rounds.ticking(), "an idle arena costs nothing");
        rounds.join(a, arena);
        assertEquals(List.of(), rounds.ticking(), "one player waits: no countdown yet");
        rounds.join(b, arena);
        assertEquals(List.of("pit"), rounds.ticking());
        now += 3 * S + 100_000_000L;
        rounds.tick("elsewhere");
        assertEquals(SpleefRounds.State.COUNTDOWN, rounds.state("pit").orElseThrow(), "another arena's tick leaves this one alone");
        rounds.tick("pit");
        assertEquals(SpleefRounds.State.RUNNING, rounds.state("pit").orElseThrow());
    }

    @Test void beginFailedOnThePlayersThread_removesHimWithoutARestore_andTooFewLeftEndsTheRoundVoid() {
        startTwo();
        rounds.beginFailed(a);
        assertFalse(rounds.busy(a), "he never played");
        assertEquals(0, port.restores.get(a), "nothing to give back from the round itself");
        SpleefRounds.Notice.RoundEnded ended = notices(SpleefRounds.Notice.RoundEnded.class).get(0);
        assertEquals(SpleefRounds.Kind.VOID, ended.outcome().kind());
        rounds.beginFailed(a);
        assertEquals(1, notices(SpleefRounds.Notice.RoundEnded.class).size(), "a second report changes nothing");
    }

    @Test void beginFailedWithEnoughLeft_theRoundGoesOn() {
        rounds.join(c, arena);
        startTwo();
        rounds.beginFailed(c);
        assertEquals(Set.of(a, b), rounds.alive("pit"));
        assertEquals(SpleefRounds.State.RUNNING, rounds.state("pit").orElseThrow());
    }

    SpleefRounds engine(FakePort p) {
        SpleefRounds r = new SpleefRounds(() -> now, p);
        r.floor("pit", FLOOR);
        r.random(new Random(3));
        r.notices(notices::add);
        return r;
    }

    void advance(long nanos) {
        long end = now + nanos;
        while (now < end) { now += 50_000_000L; rounds.tick(); }
    }

    <T extends SpleefRounds.Notice> List<T> notices(Class<T> type) {
        List<T> out = new ArrayList<>();
        for (SpleefRounds.Notice n : notices) if (type.isInstance(n)) out.add(type.cast(n));
        return out;
    }

    void startTwo() {
        boolean first = rounds.queue("pit").isEmpty();
        assertEquals(SpleefRounds.JoinResult.QUEUED, rounds.join(a, arena));
        if (first) assertEquals(SpleefRounds.State.WAITING, rounds.state("pit").orElseThrow());
        assertEquals(SpleefRounds.JoinResult.QUEUED, rounds.join(b, arena));
        assertEquals(SpleefRounds.State.COUNTDOWN, rounds.state("pit").orElseThrow());
        advance(3 * S + 100_000_000L);
        assertEquals(SpleefRounds.State.RUNNING, rounds.state("pit").orElseThrow());
    }

    @Test void twoPlayers_oneFalls_theOtherWins_bothRestoredOnce_floorRestoredBeforeWaiting() {
        startTwo();
        assertEquals(Set.of(a, b), rounds.alive("pit"));
        assertTrue(port.markers.get("pit"), "marker before the round breaks anything");
        assertTrue(rounds.mayBreak(a, 1, 64, 1));
        assertFalse(rounds.mayBreak(a, 1, 63, 1), "not a floor block");
        assertFalse(rounds.mayBreak(c, 1, 64, 1), "not in the round");
        port.block(arena, 1, 64, 1, SpleefRounds.AIR);
        rounds.out(a, SpleefRounds.Why.FALL);
        assertEquals(Set.of(a, b), rounds.alive("pit"), "applied at the next tick");
        advance(50_000_000L);
        SpleefRounds.Notice.RoundEnded ended = notices(SpleefRounds.Notice.RoundEnded.class).get(0);
        assertEquals(SpleefRounds.Outcome.winner(b), ended.outcome());
        assertFalse(ended.counts(), "two players: wins count from three");
        assertEquals(SpleefRounds.State.ENDED, rounds.state("pit").orElseThrow());
        assertTrue(rounds.watchingNow(a));
        assertEquals(0, port.restores.get(a), "a spectator keeps the round's state until it ends");
        advance(SpleefRounds.ENDED_NANOS + 100_000_000L);
        assertEquals(1, port.restores.get(a));
        assertEquals(1, port.restores.get(b));
        assertEquals(SpleefRounds.State.WAITING, rounds.state("pit").orElseThrow());
        assertEquals(Set.of(), port.broken);
        assertFalse(port.markers.get("pit"));
        assertFalse(rounds.busy(a));
        assertFalse(rounds.busy(b));
    }

    @Test void sameTickFalls_draw() {
        rounds.join(c, arena);
        startTwo();
        rounds.out(a, SpleefRounds.Why.FALL);
        rounds.out(b, SpleefRounds.Why.FALL);
        rounds.out(c, SpleefRounds.Why.REGION);
        advance(50_000_000L);
        SpleefRounds.Notice.RoundEnded ended = notices(SpleefRounds.Notice.RoundEnded.class).get(0);
        assertEquals(SpleefRounds.Kind.DRAW, ended.outcome().kind());
        assertEquals(Set.of(a, b, c), new HashSet<>(ended.outcome().winners()));
        assertTrue(ended.counts(), "three players: the round counts for rounds played; a draw gives nobody a win");
    }

    @Test void quitterNeverWins_andIsRestoredInTheQuitEvent() {
        startTwo();
        rounds.out(a, SpleefRounds.Why.FALL);
        rounds.quit(b);
        assertEquals(1, port.restores.get(b), "the quitting player gets the state back at once");
        advance(50_000_000L);
        assertEquals(SpleefRounds.Outcome.winner(a), notices(SpleefRounds.Notice.RoundEnded.class).get(0).outcome(),
                "a fell, b quit in the same tick: the one who fell wins");
        rounds.leave(a);
        advance(SpleefRounds.ENDED_NANOS + S);
        assertEquals(1, port.restores.get(b), "never twice");
        assertEquals(1, port.restores.get(a));
        assertEquals(List.of(), port.errors);
    }

    @Test void everyoneLeaves_isAVoidRound() {
        startTwo();
        rounds.leave(a);
        rounds.leave(b);
        advance(50_000_000L);
        assertEquals(SpleefRounds.Kind.VOID, notices(SpleefRounds.Notice.RoundEnded.class).get(0).outcome().kind());
    }

    @Test void joinDuringARound_queuesForTheNext() {
        startTwo();
        assertEquals(SpleefRounds.JoinResult.QUEUED, rounds.join(c, arena));
        assertFalse(rounds.alive("pit").contains(c));
        assertEquals(List.of(c), rounds.queue("pit"));
        assertEquals(SpleefRounds.JoinResult.ALREADY_QUEUED, rounds.join(c, arena));
        assertEquals(SpleefRounds.JoinResult.ALREADY_QUEUED, rounds.join(a, arena), "a player in the round cannot queue again");
    }

    @Test void votesNeeded_alone_isOneMore() {
        rounds.join(a, arena);
        rounds.vote(a);
        assertEquals(1, rounds.votesNeeded("pit"), "alone with one vote: one more player who votes (seen in the client as 2)");
    }

    @Test void countdownCancels_belowTheEffectiveMinimum_andVotesStartWithTwo() {
        arena.spleef(arena.spleef().with("minPlayers", 4));
        rounds.sync(List.of(arena));
        rounds.join(a, arena);
        rounds.join(b, arena);
        rounds.join(c, arena);
        assertEquals(SpleefRounds.State.WAITING, rounds.state("pit").orElseThrow());
        assertEquals(SpleefRounds.VoteResult.VOTED, rounds.vote(a));
        assertEquals(1, rounds.votesNeeded("pit"), "60 % of three = 2 votes");
        assertEquals(SpleefRounds.VoteResult.STARTING, rounds.vote(b));
        assertEquals(SpleefRounds.State.COUNTDOWN, rounds.state("pit").orElseThrow());
        rounds.leave(c);
        assertEquals(SpleefRounds.State.COUNTDOWN, rounds.state("pit").orElseThrow(), "a vote start needs only 2");
        rounds.leave(b);
        assertEquals(SpleefRounds.State.WAITING, rounds.state("pit").orElseThrow());
        assertEquals(1, notices(SpleefRounds.Notice.CountdownCancelled.class).size());
        assertEquals(SpleefRounds.VoteResult.NOT_QUEUED, rounds.vote(c));
    }

    @Test void noCountdownWhileRestoring_andAMarkerFromACrashRestoresFirst() {
        startTwo();
        port.block(arena, 0, 64, 0, SpleefRounds.AIR);
        // crash: a new engine, the marker and the broken block are still there
        FakePort after = port;
        now += 60 * S;
        rounds = engine(after);
        rounds.sync(List.of(arena));
        assertTrue(after.markers.get("pit"));
        rounds.recover("pit");
        assertEquals(SpleefRounds.State.RESTORING, rounds.state("pit").orElseThrow());
        rounds.join(a, arena);
        rounds.join(c, arena);
        assertEquals(SpleefRounds.State.RESTORING, rounds.state("pit").orElseThrow(), "no countdown on a broken floor");
        advance(50_000_000L);
        assertEquals(Set.of(), after.broken);
        assertEquals(SpleefRounds.State.COUNTDOWN, rounds.state("pit").orElseThrow(), "the queue starts once the floor is whole");
    }

    @Test void decay_startsAfterItsTime_layerFromTheEdge() {
        startTwo();
        advance(9 * S);
        assertEquals(Set.of(), port.broken);
        advance(1_100_000_000L);
        assertFalse(port.broken.isEmpty());
        for (String key : port.broken) {
            String[] p = key.split(",");
            int x = Integer.parseInt(p[0]), z = Integer.parseInt(p[2]);
            assertTrue(x == 0 || x == 4 || z == 0 || z == 4, "the edge goes first: " + key);
        }
        advance(3 * S);
        assertEquals(25, port.broken.size(), "three rings of one second: all gone");
    }

    @Test void standingOffTheFloor_putsOutAfterItsTime() {
        startTwo();
        rounds.offFloor(a, true);
        advance(S);
        rounds.offFloor(a, false);
        advance(2 * S);
        assertEquals(Set.of(a, b), rounds.alive("pit"), "back on the floor in time");
        rounds.offFloor(a, true);
        advance(2 * S + 100_000_000L);
        assertEquals(SpleefRounds.Why.OFF_FLOOR, notices(SpleefRounds.Notice.PlayerOut.class).get(0).why());
    }

    @Test void extraPlayersWaitAndOptedInPlayersRequeueAfterRestore() {
        arena.spleef(arena.spleef().with("maxPlayers", 2));
        rounds.join(a, arena);
        rounds.join(b, arena);
        assertEquals(SpleefRounds.JoinResult.QUEUED, rounds.join(c, arena));
        advance(3_100_000_000L);
        assertEquals(List.of(c), rounds.queue("pit"));
        assertTrue(rounds.rematch(a, true));
        rounds.out(b, SpleefRounds.Why.FALL);
        advance(6_000_000_000L);
        assertTrue(rounds.queue("pit").contains(a) || rounds.playing(a));
        assertFalse(rounds.busy(b));
    }

    @Test void recoveryWaitsForWorldAndFinishesWithTickBudget() {
        port.loaded = false;
        port.markers.put("pit", true);
        rounds.restoreBudget(1);
        rounds.recover("pit");
        advance(3_000_000_000L);
        assertTrue(port.markers.get("pit"));
        assertEquals(SpleefRounds.State.RESTORING, rounds.state("pit").orElseThrow());
        port.loaded = true;
        rounds.tick();
        assertTrue(port.markers.get("pit"));
        advance(3_000_000_000L);
        assertFalse(port.markers.get("pit"));
    }

    @Test void stopAll_voidsTheRound_restoresEveryone_andTheFloorAtOnce() {
        rounds.join(c, arena);
        startTwo();
        rounds.join(UUID.randomUUID(), arena);
        port.block(arena, 2, 64, 2, SpleefRounds.AIR);
        rounds.out(a, SpleefRounds.Why.FALL);
        advance(50_000_000L);
        rounds.stopAll();
        assertEquals(1, port.restores.get(a));
        assertEquals(1, port.restores.get(b));
        assertEquals(1, port.restores.get(c));
        assertEquals(Set.of(), port.broken);
        assertFalse(port.markers.get("pit"));
        assertEquals(Map.of(), rounds.roles());
        assertEquals(SpleefRounds.State.WAITING, rounds.state("pit").orElseThrow());
    }

    @Test void removingArenaDuringRecoveryFinishesWhenWorldReturns() {
        startTwo();
        port.loaded = false;
        rounds.sync(List.of());
        assertTrue(port.markers.get("pit"));
        assertTrue(rounds.roles().isEmpty());
        port.loaded = true;
        advance(3_000_000_000L);
        assertFalse(port.markers.get("pit"));
        assertTrue(rounds.state("pit").isEmpty());
    }

    @Test void closingTheArena_endsItsRound() {
        startTwo();
        arena.state(Course.State.CLOSED);
        rounds.sync(List.of(arena));
        assertEquals(Map.of(), rounds.roles());
        assertEquals(SpleefRounds.JoinResult.CLOSED, rounds.join(a, arena));
        rounds.sync(List.of());
        assertTrue(rounds.state("pit").isEmpty(), "a deleted arena is forgotten");
    }

    @Test void joinRefusals() {
        rounds.refusals(p -> p.equals(c) ? SpleefRounds.JoinResult.IN_RUN : null);
        assertEquals(SpleefRounds.JoinResult.IN_RUN, rounds.join(c, arena));
        rounds.floor("pit", null);
        assertEquals(SpleefRounds.JoinResult.NO_FLOOR, rounds.join(a, arena));
        rounds.floor("pit", FLOOR);
        arena.state(Course.State.DRAFT);
        assertEquals(SpleefRounds.JoinResult.DRAFT_NOT_ADMIN, rounds.join(a, arena));
        rounds.admins(p -> p.equals(a));
        assertEquals(SpleefRounds.JoinResult.QUEUED, rounds.join(a, arena));
        rounds.enabled(() -> false);
        assertEquals(SpleefRounds.JoinResult.FEATURE_OFF, rounds.join(b, arena));
        Course parkour = new Course("run", "Run", Mode.PARKOUR, "world", Vec.ZERO, Vec.ZERO, 0);
        assertEquals(SpleefRounds.JoinResult.NOT_AN_ARENA, rounds.join(b, parkour));
    }

    @Test void testRound_aloneUntilTheAdminIsOut_noWinner() {
        assertEquals(SpleefRounds.JoinResult.QUEUED, rounds.testRound(a, arena));
        assertEquals(SpleefRounds.State.RUNNING, rounds.state("pit").orElseThrow());
        assertTrue(rounds.playing(a));
        assertTrue(rounds.rulesOf(a).isPresent());
        advance(5 * S);
        assertTrue(rounds.playing(a), "alone, the round goes on");
        rounds.out(a, SpleefRounds.Why.FALL);
        advance(50_000_000L);
        SpleefRounds.Notice.RoundEnded ended = notices(SpleefRounds.Notice.RoundEnded.class).get(0);
        assertEquals(SpleefRounds.Kind.VOID, ended.outcome().kind());
        assertTrue(ended.test());
        assertFalse(ended.counts());
        advance(SpleefRounds.ENDED_NANOS + S);
        assertEquals(1, port.restores.get(a));
        assertEquals(SpleefRounds.JoinResult.BUSY, busyTest());
    }

    private SpleefRounds.JoinResult busyTest() {
        rounds.join(b, arena);
        return rounds.testRound(c, arena);
    }

    @Test void aPlayerWhoseStateCannotBeSaved_doesNotPlay() {
        port.failBegin.add(b);
        rounds.join(a, arena);
        rounds.join(b, arena);
        advance(3 * S + 100_000_000L);
        assertFalse(rounds.busy(b));
        assertEquals(SpleefRounds.Kind.VOID, notices(SpleefRounds.Notice.RoundEnded.class).get(0).outcome().kind(), "one player left: void");
        advance(SpleefRounds.ENDED_NANOS + S);
        assertEquals(1, port.restores.get(a));
    }

    @Test void spectatorsOff_restoresAtOnce() {
        port.spectators = false;
        rounds.join(c, arena);
        startTwo();
        rounds.out(a, SpleefRounds.Why.FALL);
        advance(50_000_000L);
        assertEquals(1, port.restores.get(a));
        assertFalse(rounds.busy(a));
        assertTrue(rounds.playing(b));
    }

    // ------------------------------------------------------------------ fuzzer (port of sims/mg-spleef/sm.js)

    @Test void fuzz_invariantsHoldForTwoThousandSeeds() {
        Map<String, Integer> failures = new HashMap<>();
        for (int seed = 1; seed <= 2000; seed++) {
            String failed = fuzz(seed, 300);
            if (failed != null) failures.merge(failed, 1, Integer::sum);
        }
        assertEquals(Map.of(), failures);
    }

    private String fuzz(int seed, int steps) {
        Random r = new Random(seed * 2654435761L);
        now = 0;
        notices.clear();
        port = new FakePort();
        arena = arena();
        arena.spleef(arena.spleef().with("statsMinPlayers", 3).with("maxPlayers", 6).with("decaySeconds", 5));
        rounds = engine(port);
        rounds.sync(List.of(arena));
        int count = 2 + r.nextInt(8);
        List<UUID> players = new ArrayList<>();
        for (int i = 0; i < count; i++) players.add(new UUID(seed, i));
        Set<UUID> online = new LinkedHashSet<>(players), inRun = new HashSet<>();
        rounds.refusals(p -> inRun.contains(p) ? SpleefRounds.JoinResult.IN_RUN : null);
        boolean down = false;
        for (int i = 0; i < steps; i++) {
            if (down) {
                if (r.nextDouble() < 0.3) {
                    rounds = engine(port);
                    rounds.refusals(p -> inRun.contains(p) ? SpleefRounds.JoinResult.IN_RUN : null);
                    rounds.sync(List.of(arena));
                    if (Boolean.TRUE.equals(port.markers.get("pit"))) rounds.recover("pit");
                    down = false;
                }
                now += 50_000_000L;
                continue;
            }
            double k = r.nextDouble();
            UUID p = players.get(r.nextInt(players.size()));
            int noticesBefore = notices.size();
            if (k < 0.18) { if (online.contains(p)) rounds.join(p, arena); }
            else if (k < 0.22) rounds.leave(p);
            else if (k < 0.27) { if (online.remove(p)) { rounds.quit(p); inRun.remove(p); } }
            else if (k < 0.33) { if (online.add(p) && port.saved.contains(p) && !rounds.busy(p)) port.restore(p, arena); } // Sessions.onJoin after a crash
            else if (k < 0.43) rounds.out(p, SpleefRounds.Why.FALL);
            else if (k < 0.46) { for (UUID q : rounds.alive("pit")) if (r.nextDouble() < 0.7) rounds.out(q, SpleefRounds.Why.FALL); }
            else if (k < 0.48) { rounds.out(p, SpleefRounds.Why.FALL); if (online.remove(p)) rounds.quit(p); }
            else if (k < 0.50) rounds.vote(p);
            else if (k < 0.52) { if (online.contains(p) && !rounds.busy(p)) inRun.add(p); }
            else if (k < 0.53) inRun.remove(p);
            else if (k < 0.535) { rounds.stopAll(); online.clear(); inRun.clear(); down = true; }
            else if (k < 0.54) { online.clear(); inRun.clear(); down = true; } // crash: nothing is ended, the disk keeps saves and the floor
            else if (k < 0.55) rounds.stop("pit");
            else if (k < 0.70) { int x = r.nextInt(5), z = r.nextInt(5); if (rounds.mayBreak(p, x, 64, z)) port.block(arena, x, 64, z, SpleefRounds.AIR); }
            else if (k < 0.71) { if (online.contains(p)) rounds.testRound(p, arena); }
            if (down) continue;
            now += 50_000_000L + r.nextInt(3) * 1_000_000_000L;
            rounds.tick();
            String bad = invariants(online, noticesBefore);
            if (bad != null) return bad;
            if (!port.errors.isEmpty()) return port.errors.get(0).replaceAll("[0-9a-f-]{36}", "P");
        }
        return null;
    }

    private String invariants(Set<UUID> online, int noticesBefore) {
        SpleefRounds.Round round = rounds.round("pit");
        if (round == null) return "arena state missing";
        Map<UUID, Integer> roleCount = new HashMap<>();
        for (UUID p : round.queue) roleCount.merge(p, 1, Integer::sum);
        for (UUID p : round.alive) roleCount.merge(p, 1, Integer::sum);
        for (UUID p : round.out) roleCount.merge(p, 1, Integer::sum);
        for (UUID p : round.done) roleCount.merge(p, 1, Integer::sum);
        for (Map.Entry<UUID, Integer> e : roleCount.entrySet()) {
            if (e.getValue() > 1) return "a player in two roles";
            if (!online.contains(e.getKey())) return "an offline player has a role";
            if (!rounds.roles().containsKey(e.getKey())) return "a role without the player's arena entry";
        }
        if (!new TreeSet<>(roleCount.keySet()).equals(new TreeSet<>(rounds.roles().keySet()))) return "arena entries without a role";
        for (UUID p : port.saved) if (online.contains(p) && !round.alive.contains(p) && !round.out.contains(p) && !round.done.contains(p)) return "an online player's state was never given back";
        if ((round.state == SpleefRounds.State.WAITING || round.state == SpleefRounds.State.COUNTDOWN) && !port.broken.isEmpty()) return "broken floor in " + round.state;
        if (round.state == SpleefRounds.State.COUNTDOWN && round.queue.size() < round.effectiveMin) return "countdown below its minimum";
        if (round.state == SpleefRounds.State.RUNNING && round.alive.size() < (round.test ? 1 : 2)) return "running with too few alive";
        if (round.state != SpleefRounds.State.RUNNING && !round.alive.isEmpty()) return "alive players outside a running round";
        if (round.queue.size() > arena.spleef().maxPlayers()) return "queue over its maximum";
        for (UUID p : round.alive) if (!round.roster.contains(p)) return "alive without being in the round's roster";
        for (int i = noticesBefore; i < notices.size(); i++) {
            if (!(notices.get(i) instanceof SpleefRounds.Notice.RoundEnded ended)) continue;
            for (UUID w : ended.outcome().winners()) if (!ended.roster().contains(w)) return "winner not in the roster";
            if (ended.outcome().kind() == SpleefRounds.Kind.DRAW && ended.outcome().winners().size() < 2) return "draw with fewer than two";
            if (ended.outcome().kind() == SpleefRounds.Kind.WINNER) {
                UUID w = ended.outcome().winners().get(0);
                // the winner did not fall in the same batch as the last opponent unless everyone fell then and only it fell
                for (int j = noticesBefore; j < i; j++)
                    if (notices.get(j) instanceof SpleefRounds.Notice.PlayerOut out && out.player().equals(w) && !out.why().fell()) return "a quitter or leaver won";
            }
        }
        return null;
    }
}
