package at.esoren.vystormminigames.iceball;

import static org.junit.jupiter.api.Assertions.*;

import at.esoren.vystormminigames.course.Course;
import at.esoren.vystormminigames.course.IceSettings;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Random;
import java.util.Set;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

/** The highscore kind of round: points on a timer, nobody out by hits, hit immunity, tie-breaks, team sums. */
class IceHighscoreRoundsTest {
    static final long S = IceRoundsTest.S;

    long now;
    IceRoundsTest.FakePort port;
    IceRounds rounds;
    final List<IceRounds.Notice> notices = new ArrayList<>();
    final UUID a = new UUID(0, 1), b = new UUID(0, 2), c = new UUID(0, 3), d = new UUID(0, 4);

    @BeforeEach void setUp() {
        now = 0;
        port = new IceRoundsTest.FakePort();
        rounds = new IceRounds(() -> now, port);
        rounds.notices(notices::add);
        rounds.random(new Random(7));
        rounds.admins(p -> p.equals(a));
    }

    static Course arena(String id) {
        Course c = IceRoundsTest.arena(id);
        c.ice(c.ice().with("mode", "highscore"));
        return c;
    }

    void tick(long seconds) { for (long t = 0; t < seconds * 20; t++) { now += S / 20; rounds.tick(); } }

    void tickTo(long nanos) { while (now < nanos) { now += S / 20; rounds.tick(); } }

    void start(Course arena, UUID... players) {
        rounds.sync(List.of(arena));
        for (UUID p : players) assertEquals(IceRounds.JoinResult.JOINED, rounds.join(p, arena));
        tick(4);
        assertEquals(IceRounds.State.RUNNING, rounds.state(arena.id()).orElseThrow());
        assertTrue(rounds.highscore(arena.id()));
    }

    IceRounds.Notice.RoundEnded ended() {
        for (int i = notices.size() - 1; i >= 0; i--) if (notices.get(i) instanceof IceRounds.Notice.RoundEnded e) return e;
        return fail("no round end");
    }

    @Test void aHit_scoresForTheShooter_andNobodyLosesHeartsOrIsOut() {
        Course arena = arena("ice");
        start(arena, a, b);
        assertEquals(IceRounds.FULL_HALF_HEARTS, port.hearts.get(a), "the health bar stays full");
        for (int i = 0; i < 20; i++) {
            assertEquals(IceRounds.Hit.SCORED, rounds.hit(a, b));
            tick(2);
        }
        assertEquals(20, rounds.points(a));
        assertEquals(20, rounds.timesHit(b));
        assertEquals(0, rounds.points(b));
        assertTrue(rounds.playing(b), "b is still in after 20 hits");
        assertEquals(IceRounds.FULL_HALF_HEARTS, rounds.halfHearts(b));
        assertEquals(20, port.shownHit.get(b));
        assertEquals(IceRounds.State.RUNNING, rounds.state("ice").orElseThrow());
        assertEquals(List.of(), port.errors);
    }

    @Test void pointsPerHit_areTheArenasSetting() {
        Course arena = arena("ice");
        arena.ice(arena.ice().with("hitPoints", 5));
        start(arena, a, b);
        rounds.hit(a, b);
        assertEquals(5, rounds.points(a));
        IceRounds.Notice.Scored scored = (IceRounds.Notice.Scored) notices.stream().filter(n -> n instanceof IceRounds.Notice.Scored).findFirst().orElseThrow();
        assertEquals(5, scored.points());
        assertEquals(5, scored.total());
    }

    @Test void hitImmunity_oneSecond_thenTheNextHitCounts() {
        Course arena = arena("ice");
        start(arena, a, b, c);
        long hitAt = now;
        assertEquals(IceRounds.Hit.SCORED, rounds.hit(a, b));
        assertTrue(rounds.immune(b));
        assertEquals(IceRounds.Hit.IMMUNE, rounds.hit(a, b), "a second ball right after: no points");
        assertEquals(IceRounds.Hit.IMMUNE, rounds.hit(c, b), "immunity is per target, whoever throws");
        assertEquals(IceRounds.Hit.SCORED, rounds.hit(a, c), "another target is not immune");
        tickTo(hitAt + IceRounds.HIT_IMMUNITY_NANOS - S / 20);
        assertEquals(IceRounds.Hit.IMMUNE, rounds.hit(a, b), "still inside the second");
        tickTo(hitAt + IceRounds.HIT_IMMUNITY_NANOS);
        assertFalse(rounds.immune(b));
        assertEquals(IceRounds.Hit.SCORED, rounds.hit(c, b));
        assertEquals(2, rounds.points(a));
        assertEquals(1, rounds.points(c));
        assertEquals(2, rounds.timesHit(b));
        assertEquals(2, port.shownHit.get(b), "an immune hit is not shown as a hit");
    }

    @Test void friendlyHits_andSelfHits_scoreNothing() {
        Course arena = arena("ice");
        arena.ice(arena.ice().with("teams", 2));
        start(arena, a, b, c, d);
        UUID mate = null;
        for (UUID p : List.of(b, c, d)) if (rounds.team(p) == rounds.team(a)) mate = p;
        assertEquals(IceRounds.Hit.FRIENDLY, rounds.hit(a, mate));
        assertEquals(IceRounds.Hit.NONE, rounds.hit(a, a));
        assertEquals(0, rounds.points(a));
        assertFalse(rounds.immune(mate));
    }

    @Test void theTimerEndsTheRound_highestScoreWins() {
        Course arena = arena("ice");
        start(arena, a, b, c);
        rounds.hit(a, b); tick(2);
        rounds.hit(a, c); tick(2);
        rounds.hit(b, c);
        tick(30);
        assertEquals(IceRounds.State.RUNNING, rounds.state("ice").orElseThrow(), "nobody is out: only the timer ends it");
        tick(31);
        IceRounds.Notice.RoundEnded end = ended();
        assertTrue(end.highscore());
        assertTrue(end.outcome().timeUp());
        assertEquals(IceRounds.Kind.WINNER, end.outcome().kind());
        assertEquals(List.of(a), end.outcome().winners());
        assertEquals(Map.of(a, 2, b, 1, c, 0), end.scores());
        assertTrue(end.counts());
    }

    @Test void tieOnScore_goesToFewerTimesHit() {
        Course arena = arena("ice");
        start(arena, a, b, c);
        rounds.hit(a, c); tick(2);   // a 1 point; c hit once
        rounds.hit(b, c); tick(2);   // b 1 point; c hit twice
        rounds.hit(c, b); tick(2);   // c 1 point; b hit once, a never
        tick(61);
        assertEquals(List.of(a), ended().outcome().winners(), "a, b and c have 1 point; a was hit least");
    }

    @Test void tieOnScoreAndTimesHit_isADraw() {
        Course arena = arena("ice");
        start(arena, a, b);
        rounds.hit(a, b); tick(2);
        rounds.hit(b, a); tick(2);
        tick(61);
        IceRounds.Notice.RoundEnded end = ended();
        assertEquals(IceRounds.Kind.DRAW, end.outcome().kind());
        assertEquals(Set.of(a, b), Set.copyOf(end.outcome().winners()));

        notices.clear();
        tick(4);
        start(arena, a, b);
        tick(61);
        assertEquals(IceRounds.Kind.DRAW, ended().outcome().kind(), "no hits at all: a draw, not a winner");
    }

    @Test void teams_scoreTheSumOfTheirMembers() {
        Course arena = arena("ice");
        arena.ice(arena.ice().with("teams", 2));
        start(arena, a, b, c, d);
        int teamA = rounds.team(a);
        UUID mate = null, x = null, y = null;
        for (UUID p : List.of(b, c, d)) {
            if (rounds.team(p) == teamA) mate = p;
            else if (x == null) x = p; else y = p;
        }
        // team of a: a 1 + mate 1 = 2; other team: x 1 hit... y none; x scores once, then the other team only 1
        rounds.hit(a, x); tick(2);
        rounds.hit(mate, y); tick(2);
        rounds.hit(x, a); tick(2);
        assertEquals(2, rounds.teamPoints("ice", teamA));
        assertEquals(1, rounds.teamPoints("ice", rounds.team(x)));
        tick(61);
        IceRounds.Notice.RoundEnded end = ended();
        assertEquals(IceRounds.Kind.WINNER, end.outcome().kind());
        assertEquals(teamA, end.outcome().team());
        assertEquals(Set.of(a, mate), Set.copyOf(end.outcome().winners()));
    }

    /** The players of the other team than a: {mate, x, y}. */
    UUID[] sides() {
        int teamA = rounds.team(a);
        UUID mate = null, x = null, y = null;
        for (UUID p : List.of(b, c, d)) {
            if (rounds.team(p) == teamA) mate = p;
            else if (x == null) x = p; else y = p;
        }
        return new UUID[]{mate, x, y};
    }

    @Test void teamTie_onPointsAndTimesHit_isADraw() {
        Course arena = arena("ice");
        arena.ice(arena.ice().with("teams", 2));
        start(arena, a, b, c, d);
        UUID[] s = sides();
        UUID mate = s[0], x = s[1], y = s[2];
        rounds.hit(a, x); tick(2);      // team A 1, other team hit once
        rounds.hit(x, a); tick(2);      // other 1, team A hit once
        rounds.hit(y, mate); tick(2);   // other 2, team A hit twice
        rounds.hit(mate, y); tick(2);   // team A 2, other team hit twice
        tick(61);
        IceRounds.Notice.RoundEnded end = ended();
        assertEquals(IceRounds.Kind.DRAW, end.outcome().kind());
        assertEquals(Set.of(a, b, c, d), Set.copyOf(end.outcome().winners()));
    }

    @Test void teamTie_onPoints_fewerTimesHitWins() {
        Course arena = arena("ice");
        arena.ice(arena.ice().with("teams", 2));
        start(arena, a, b, c, d);
        UUID[] s = sides();
        UUID mate = s[0], x = s[1];
        arena.ice(arena.ice().with("hitPoints", 2));
        rounds.hit(a, x); tick(2);      // team A 2 points, other team hit once
        arena.ice(arena.ice().with("hitPoints", 1));
        rounds.hit(x, a); tick(2);      // other 1, team A hit once
        rounds.hit(x, mate); tick(2);   // other 2, team A hit twice
        assertEquals(rounds.teamPoints("ice", rounds.team(a)), rounds.teamPoints("ice", rounds.team(x)));
        int teamX = rounds.team(x);
        tick(61);
        IceRounds.Notice.RoundEnded end = ended();
        assertEquals(IceRounds.Kind.WINNER, end.outcome().kind());
        assertEquals(teamX, end.outcome().team());
        assertTrue(end.outcome().winners().contains(x), "2 : 2, the other team was hit only once");
        assertFalse(end.outcome().winners().contains(a));
    }

    @Test void aPlayerWhoLeaves_neverWins_andIsNotInTheScores() {
        Course arena = arena("ice");
        start(arena, a, b, c);
        rounds.hit(a, b); tick(2);
        rounds.hit(a, c); tick(2);
        rounds.leave(a);
        tick(61);
        IceRounds.Notice.RoundEnded end = ended();
        assertFalse(end.outcome().winners().contains(a));
        assertFalse(end.scores().containsKey(a));
    }

    @Test void everyoneElseLeaves_theLastOneWinsAtOnce() {
        Course arena = arena("ice");
        start(arena, a, b);
        rounds.hit(b, a);
        rounds.leave(b);
        assertEquals(IceRounds.State.ENDED, rounds.state("ice").orElseThrow());
        assertEquals(List.of(a), ended().outcome().winners());
        assertFalse(ended().outcome().timeUp());
    }

    @Test void theModeIsTakenAtTheRoundStart() {
        Course arena = arena("ice");
        start(arena, a, b);
        arena.ice(arena.ice().with("mode", IceSettings.Play.ELIMINATION));
        rounds.sync(List.of(arena));
        for (int i = 0; i < 5; i++) { assertEquals(IceRounds.Hit.SCORED, rounds.hit(a, b)); tick(2); }
        assertTrue(rounds.playing(b), "a switch in the menu applies from the next round on");
        tick(61);
        notices.clear();
        tick(4);
        rounds.join(a, arena);
        rounds.join(b, arena);
        tick(4);
        assertFalse(rounds.highscore("ice"));
        assertEquals(IceRounds.Hit.HIT, rounds.hit(a, b));
    }

    @Test void theLastTenSeconds_areCountedDown_once_perSecond() {
        Course arena = arena("ice");
        start(arena, a, b);
        tick(48);
        assertTrue(notices.stream().noneMatch(n -> n instanceof IceRounds.Notice.FinalSeconds));
        tick(13);
        List<Integer> seconds = notices.stream().filter(n -> n instanceof IceRounds.Notice.FinalSeconds)
                .map(n -> ((IceRounds.Notice.FinalSeconds) n).secondsLeft()).toList();
        assertEquals(List.of(10, 9, 8, 7, 6, 5, 4, 3, 2, 1), seconds);
    }

    @Test void automaticRefill_oneBallAtATime_neverAboveTheKit() {
        Course arena = arena("ice");
        arena.ice(arena.ice().with("autoRefillSeconds", 5).with("projectiles", 3));
        start(arena, a, b);
        port.balls.put(a, 0);
        tick(6);
        assertEquals(1, port.balls.get(a));
        tick(5);
        assertEquals(2, port.balls.get(a));
        tick(20);
        assertEquals(3, port.balls.get(a), "capped at the starting kit");
        assertEquals(3, port.balls.get(b));
    }

    @Test void automaticRefill_offByDefault() {
        Course arena = arena("ice");
        start(arena, a, b);
        port.balls.put(a, 0);
        tick(30);
        assertEquals(0, port.balls.get(a));
    }

    @Test void ranking_highestFirst_tiesByFewerHits() {
        Course arena = arena("ice");
        start(arena, a, b, c);
        rounds.hit(b, a); tick(2);
        rounds.hit(c, a); tick(2);
        rounds.hit(c, b); tick(2);
        var ranking = rounds.ranking("ice");
        assertEquals(c, ranking.get(0).getKey());
        assertEquals(2, ranking.get(0).getValue());
        assertEquals(b, ranking.get(1).getKey(), "b and a: 1 and 0 points");
        assertEquals(a, ranking.get(2).getKey());
    }

    @Test void testRound_aloneInAHighscoreArena_countsNothing() {
        Course arena = arena("ice");
        rounds.sync(List.of(arena));
        assertEquals(IceRounds.JoinResult.JOINED, rounds.testRound(a, arena));
        tick(61);
        IceRounds.Notice.RoundEnded end = ended();
        assertFalse(end.counts());
        assertTrue(end.test());
    }
}
