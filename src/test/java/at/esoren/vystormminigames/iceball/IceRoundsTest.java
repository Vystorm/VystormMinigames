package at.esoren.vystormminigames.iceball;

import static org.junit.jupiter.api.Assertions.*;

import at.esoren.vystormminigames.course.Course;
import at.esoren.vystormminigames.course.Mode;
import at.esoren.vystormminigames.course.Vec;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Random;
import java.util.Set;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

class IceRoundsTest {
    static final long S = 1_000_000_000L;

    static final class FakePort implements IceRounds.Port {
        final Set<UUID> saved = new HashSet<>();
        final Map<UUID, Integer> restores = new HashMap<>(), hearts = new HashMap<>(), teams = new HashMap<>(), balls = new HashMap<>();
        final Map<UUID, Course.Spot> at = new HashMap<>();
        final List<String> errors = new ArrayList<>();
        boolean spectators = true;

        @Override public boolean enter(UUID p, Course arena, Course.Spot spawn) {
            if (!saved.add(p)) errors.add("entered twice: " + p);
            at.put(p, spawn);
            return true;
        }
        @Override public void begin(UUID p, Course arena, Course.Spot spawn, int team, int halfHearts) {
            if (!saved.contains(p)) errors.add("began without enter: " + p);
            at.put(p, spawn);
            teams.put(p, team);
            hearts.put(p, halfHearts);
            balls.put(p, arena.ice().projectiles());
        }
        @Override public void hearts(UUID p, int halfHearts, UUID shooter) {
            if (halfHearts <= 0) errors.add("hearts shown as 0 for " + p);
            hearts.put(p, halfHearts);
        }
        @Override public boolean eliminated(UUID p, Course arena) {
            hearts.put(p, 0);
            if (spectators) return true;
            restore(p, arena);
            return false;
        }
        @Override public void restore(UUID p, Course arena) {
            if (!saved.remove(p)) { errors.add("restored twice or without enter: " + p); return; }
            restores.merge(p, 1, Integer::sum);
        }
        @Override public void refill(UUID p, Course arena, int amount) { balls.merge(p, amount, Integer::sum); }
        final Map<UUID, Integer> shownHit = new HashMap<>();
        @Override public void scored(UUID target, UUID shooter, int points) {
            if (!saved.contains(target)) errors.add("scored on a player not in the arena: " + target);
            shownHit.merge(target, 1, Integer::sum);
        }
        @Override public void topUp(UUID p, Course arena, int upTo) { if (balls.getOrDefault(p, 0) < upTo) balls.merge(p, 1, Integer::sum); }
    }

    long now;
    FakePort port;
    IceRounds rounds;
    final List<IceRounds.Notice> notices = new ArrayList<>();
    final UUID a = new UUID(0, 1), b = new UUID(0, 2), c = new UUID(0, 3), d = new UUID(0, 4);

    @BeforeEach void setUp() {
        now = 0;
        port = new FakePort();
        rounds = new IceRounds(() -> now, port);
        rounds.notices(notices::add);
        rounds.random(new Random(7));
        rounds.admins(p -> p.equals(a));
    }

    static Course arena(String id) {
        Course c = new Course(id, id, Mode.ICEBALL, "world", new Vec(0, 60, 0), new Vec(30, 70, 30), 59);
        c.state(Course.State.OPEN);
        c.iceSpawns(List.of(new Course.Spot(new Vec(5, 61, 5), 0, 0, 0), new Course.Spot(new Vec(25, 61, 25), 180, 0, 0)));
        c.refills(List.of(new Course.Spot(new Vec(15, 61, 15), 0, 0, 0)));
        c.ice(c.ice().with("countdownSeconds", 3).with("roundSeconds", 60));
        return c;
    }

    void tick(long seconds) {
        for (long t = 0; t < seconds * 20; t++) { now += S / 20; rounds.tick(); }
    }

    void startTwo(Course arena) {
        rounds.sync(List.of(arena));
        assertEquals(IceRounds.JoinResult.JOINED, rounds.join(a, arena));
        assertEquals(IceRounds.State.WAITING, rounds.state(arena.id()).orElseThrow());
        assertEquals(IceRounds.JoinResult.JOINED, rounds.join(b, arena));
        assertEquals(IceRounds.State.COUNTDOWN, rounds.state(arena.id()).orElseThrow());
        tick(4);
        assertEquals(IceRounds.State.RUNNING, rounds.state(arena.id()).orElseThrow());
    }

    @Test void joining_putsThePlayerIntoTheArena_andTheRoundStartsAfterTheCountdownWithFullHearts() {
        Course arena = arena("ice");
        startTwo(arena);
        assertEquals(6, rounds.halfHearts(a));
        assertEquals(6, port.hearts.get(b));
        assertEquals(16, port.balls.get(a));
        assertEquals(0, rounds.team(a));
        assertEquals(List.of(), port.errors);
    }

    @Test void hits_costHearts_andAtZeroThePlayerIsOut_andTheLastOneWins() {
        Course arena = arena("ice");
        startTwo(arena);
        assertEquals(IceRounds.Hit.HIT, rounds.hit(a, b));
        assertEquals(4, port.hearts.get(b));
        assertEquals(1, rounds.hits(a));
        assertEquals(IceRounds.Hit.HIT, rounds.hit(a, b));
        assertEquals(IceRounds.Hit.OUT, rounds.hit(a, b));
        assertTrue(rounds.watchingNow(b));
        assertEquals(IceRounds.State.ENDED, rounds.state("ice").orElseThrow());
        IceRounds.Notice.RoundEnded end = ended();
        assertEquals(IceRounds.Kind.WINNER, end.outcome().kind());
        assertEquals(List.of(a), end.outcome().winners());
        assertTrue(end.counts());
        tick(4);
        assertEquals(IceRounds.State.WAITING, rounds.state("ice").orElseThrow());
        assertEquals(1, port.restores.get(a));
        assertEquals(1, port.restores.get(b));
        assertFalse(rounds.busy(a) || rounds.busy(b));
        assertEquals(List.of(), port.errors);
    }

    @Test void selfHits_andHitsOutsideARound_doNothing() {
        Course arena = arena("ice");
        rounds.sync(List.of(arena));
        rounds.join(a, arena);
        assertEquals(IceRounds.Hit.NONE, rounds.hit(b, a), "waiting: no round runs");
        rounds.join(b, arena);
        tick(4);
        assertEquals(IceRounds.Hit.NONE, rounds.hit(a, a));
        assertEquals(IceRounds.Hit.NONE, rounds.hit(c, a), "c is not in the round");
        assertEquals(6, rounds.halfHearts(a));
    }

    @Test void halfHeartHits_areKept() {
        Course arena = arena("ice");
        arena.ice(arena.ice().with("hitHearts", 0.5).with("hearts", 1));
        startTwo(arena);
        assertEquals(IceRounds.Hit.HIT, rounds.hit(a, b));
        assertEquals(1, rounds.halfHearts(b));
        assertEquals(IceRounds.Hit.OUT, rounds.hit(a, b));
    }

    @Test void atTheTimer_mostHeartsWin_thenMostHits_elseADraw() {
        Course arena = arena("ice");
        rounds.sync(List.of(arena));
        for (UUID p : List.of(a, b, c)) rounds.join(p, arena);
        tick(4);
        rounds.hit(a, c);
        rounds.hit(b, c);   // c: 2 half hearts left
        rounds.hit(c, b);   // b: 4
        tick(61);
        IceRounds.Notice.RoundEnded end = ended();
        assertEquals(List.of(a), end.outcome().winners());
        assertTrue(end.outcome().timeUp());

        notices.clear();
        tick(4);
        for (UUID p : List.of(a, b)) rounds.join(p, arena);
        tick(4);
        rounds.hit(a, b);
        rounds.hit(b, a);
        rounds.hit(b, a);
        rounds.hit(a, b);   // both 2 half hearts, both 2 hits
        tick(61);
        assertEquals(IceRounds.Kind.DRAW, ended().outcome().kind());
        assertEquals(Set.of(a, b), Set.copyOf(ended().outcome().winners()));
    }

    @Test void tieOnHearts_goesToMostHits() {
        Course arena = arena("ice");
        rounds.sync(List.of(arena));
        for (UUID p : List.of(a, b, c)) rounds.join(p, arena);
        tick(4);
        rounds.hit(a, c);
        rounds.hit(a, c);   // a has 2 hits
        rounds.hit(b, c);   // b has 1 hit; a and b keep 6 half hearts
        tick(61);
        assertEquals(List.of(a), ended().outcome().winners());
    }

    @Test void noRegenerationPath_heartsOnlyGoDown() {
        Course arena = arena("ice");
        startTwo(arena);
        rounds.hit(a, b);
        tick(30);
        assertEquals(4, rounds.halfHearts(b));
    }

    @Test void refillPoints_giveIceBalls_thenWaitTheirTime() {
        Course arena = arena("ice");
        arena.ice(arena.ice().with("refillAmount", 4).with("refillSeconds", 10));
        startTwo(arena);
        assertFalse(rounds.touch(a, new Vec(10, 61, 10)), "not on the point");
        assertTrue(rounds.touch(a, new Vec(15.5, 61, 15.3)));
        assertEquals(20, port.balls.get(a));
        assertFalse(rounds.refillReady("ice", 0));
        assertFalse(rounds.touch(b, new Vec(15, 61, 15)), "empty for 10 s");
        tick(10);
        assertTrue(rounds.refillReady("ice", 0));
        assertTrue(rounds.touch(b, new Vec(15, 61, 15)));
        assertEquals(20, port.balls.get(b));
    }

    @Test void teams_areDealtEvenly_friendlyHitsDoNothing_andATeamIsOutWhenAllMembersAre() {
        Course arena = arena("ice");
        arena.ice(arena.ice().with("teams", 2));
        arena.iceSpawns(List.of(new Course.Spot(new Vec(5, 61, 5), 0, 0, 1), new Course.Spot(new Vec(25, 61, 25), 0, 0, 2)));
        rounds.sync(List.of(arena));
        for (UUID p : List.of(a, b, c, d)) rounds.join(p, arena);
        tick(4);
        Map<Integer, List<UUID>> byTeam = new HashMap<>();
        for (UUID p : List.of(a, b, c, d)) byTeam.computeIfAbsent(rounds.team(p), t -> new ArrayList<>()).add(p);
        assertEquals(Set.of(1, 2), byTeam.keySet());
        assertEquals(2, byTeam.get(1).size());
        assertEquals(2, byTeam.get(2).size());
        for (UUID p : byTeam.get(1)) assertEquals(1, port.at.get(p).team(), "team spawn");
        UUID red1 = byTeam.get(1).get(0), red2 = byTeam.get(1).get(1), blue1 = byTeam.get(2).get(0), blue2 = byTeam.get(2).get(1);
        assertEquals(IceRounds.Hit.FRIENDLY, rounds.hit(red1, red2));
        assertEquals(6, rounds.halfHearts(red2));
        for (int i = 0; i < 3; i++) rounds.hit(red1, blue1);
        assertTrue(rounds.watchingNow(blue1));
        assertEquals(IceRounds.State.RUNNING, rounds.state("ice").orElseThrow(), "blue still has a member");
        for (int i = 0; i < 3; i++) rounds.hit(red2, blue2);
        IceRounds.Notice.RoundEnded end = ended();
        assertEquals(IceRounds.Kind.WINNER, end.outcome().kind());
        assertEquals(1, end.outcome().team());
        assertEquals(Set.of(red1, red2), Set.copyOf(end.outcome().winners()));
    }

    @Test void teamTimer_sumOfHeartsWins() {
        Course arena = arena("ice");
        arena.ice(arena.ice().with("teams", 2));
        rounds.sync(List.of(arena));
        for (UUID p : List.of(a, b, c, d)) rounds.join(p, arena);
        tick(4);
        UUID one = a, other = null;
        for (UUID p : List.of(b, c, d)) if (rounds.team(p) != rounds.team(a)) { other = p; break; }
        rounds.hit(one, other);
        tick(61);
        assertEquals(rounds.team(one), ended().outcome().team());
        assertTrue(ended().outcome().winners().contains(one));
        assertFalse(ended().outcome().winners().contains(other));
    }

    @Test void teamRefillPoints_serveOnlyTheirTeam() {
        Course arena = arena("ice");
        arena.ice(arena.ice().with("teams", 2));
        arena.refills(List.of(new Course.Spot(new Vec(15, 61, 15), 0, 0, 1)));
        startTwo(arena);
        UUID red = rounds.team(a) == 1 ? a : b, blue = red == a ? b : a;
        assertFalse(rounds.touch(blue, new Vec(15, 61, 15)));
        assertTrue(rounds.touch(red, new Vec(15, 61, 15)));
    }

    @Test void leavingWhileWaiting_restores_andStopsTheCountdown() {
        Course arena = arena("ice");
        rounds.sync(List.of(arena));
        rounds.join(a, arena);
        rounds.join(b, arena);
        assertEquals(IceRounds.State.COUNTDOWN, rounds.state("ice").orElseThrow());
        assertTrue(rounds.leave(b));
        assertEquals(IceRounds.State.WAITING, rounds.state("ice").orElseThrow());
        assertEquals(1, port.restores.get(b));
        tick(5);
        assertEquals(IceRounds.State.WAITING, rounds.state("ice").orElseThrow());
    }

    @Test void quittingDuringTheRound_neverWins_andTheOtherWins() {
        Course arena = arena("ice");
        startTwo(arena);
        rounds.quit(b);
        assertEquals(List.of(a), ended().outcome().winners());
        tick(4);
        assertEquals(List.of(), port.errors);
        assertEquals(1, port.restores.get(b));
    }

    @Test void joinRefusals() {
        Course arena = arena("ice");
        rounds.sync(List.of(arena));
        Course draft = arena("draft");
        draft.state(Course.State.DRAFT);
        assertEquals(IceRounds.JoinResult.DRAFT_NOT_ADMIN, rounds.join(b, draft));
        Course empty = arena("empty");
        empty.iceSpawns(List.of());
        assertEquals(IceRounds.JoinResult.NO_SPAWNS, rounds.join(b, empty));
        startTwo(arena);
        assertEquals(IceRounds.JoinResult.RUNNING, rounds.join(c, arena));
        assertEquals(IceRounds.JoinResult.ALREADY_JOINED, rounds.join(a, arena));
        rounds.enabled(() -> false);
        assertEquals(IceRounds.JoinResult.FEATURE_OFF, rounds.join(d, arena));
    }

    @Test void switchedOffOrClosed_endsTheRound_andRestoresEveryone() {
        Course arena = arena("ice");
        startTwo(arena);
        rounds.join(c, arena);
        rounds.enabled(() -> false);
        rounds.sync(List.of(arena));
        assertFalse(rounds.busy(a) || rounds.busy(b));
        assertEquals(1, port.restores.get(a));
        assertEquals(1, port.restores.get(b));
        assertEquals(IceRounds.Kind.VOID, ended().outcome().kind());
        assertEquals(List.of(), port.errors);
    }

    @Test void testRound_aloneForAnAdmin_endsAtTheTimer_andCountsNothing() {
        Course arena = arena("ice");
        rounds.sync(List.of(arena));
        assertEquals(IceRounds.JoinResult.DRAFT_NOT_ADMIN, rounds.testRound(b, arena));
        assertEquals(IceRounds.JoinResult.JOINED, rounds.testRound(a, arena));
        assertEquals(IceRounds.State.RUNNING, rounds.state("ice").orElseThrow());
        assertTrue(rounds.touch(a, new Vec(15, 61, 15)));
        tick(61);
        IceRounds.Notice.RoundEnded end = ended();
        assertTrue(end.test());
        assertFalse(end.counts());
        tick(4);
        assertFalse(rounds.busy(a));
    }

    @Test void deal_isEven() {
        List<UUID> players = new ArrayList<>();
        for (int i = 0; i < 7; i++) players.add(new UUID(1, i));
        Map<UUID, Integer> teams = IceRounds.deal(players, 3, new Random(1));
        Map<Integer, Integer> sizes = new HashMap<>();
        teams.values().forEach(t -> sizes.merge(t, 1, Integer::sum));
        assertEquals(Set.of(1, 2, 3), sizes.keySet());
        assertTrue(sizes.values().stream().allMatch(n -> n == 2 || n == 3));
    }

    @Test void fewerPlayersThanTeams_playWithFewerTeams() {
        Course arena = arena("ice");
        arena.ice(arena.ice().with("teams", 4));
        startTwo(arena);
        assertEquals(2, rounds.teamCount("ice"));
        assertNotEquals(rounds.team(a), rounds.team(b));
    }

    private IceRounds.Notice.RoundEnded ended() {
        for (int i = notices.size() - 1; i >= 0; i--) if (notices.get(i) instanceof IceRounds.Notice.RoundEnded e) return e;
        throw new AssertionError("no round ended");
    }
}
