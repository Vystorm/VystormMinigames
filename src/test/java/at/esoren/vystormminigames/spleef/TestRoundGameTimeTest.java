package at.esoren.vystormminigames.spleef;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import at.esoren.vystormminigames.course.Course;
import java.util.ArrayList;
import java.util.List;
import java.util.Random;
import java.util.UUID;
import org.junit.jupiter.api.Test;

/**
 * T-387: an admin's test round alone, on the engine's game-time clock (as the plugin wires it). In a video recording
 * the server ran at /tick rate 4 while the round ran on the wall clock: the floor went five times too fast and the
 * round was over after about three seconds of game time. The round must count server ticks, decay the floor ring by
 * ring after the arena's decay time and last until the admin falls.
 */
class TestRoundGameTimeTest {
    final TickClock clock = new TickClock();
    final SpleefRoundsTest.FakePort port = new SpleefRoundsTest.FakePort();
    final SpleefRounds rounds = new SpleefRounds(clock, port);
    final Course arena = SpleefRoundsTest.arena();   // decay 10 s, rings of 1 s, 5x5 floor (3 rings)
    final List<SpleefRounds.Notice> notices = new ArrayList<>();
    final UUID admin = UUID.randomUUID();

    TestRoundGameTimeTest() {
        rounds.sync(List.of(arena));
        rounds.floor("pit", SpleefRoundsTest.FLOOR);
        rounds.random(new Random(3));
        rounds.notices(notices::add);
    }

    /** One server tick as the plugin runs it: the clock first, then the engine. */
    void tick(int n) { for (int i = 0; i < n; i++) { clock.advance(); rounds.tick(); } }

    long ended() { return notices.stream().filter(SpleefRounds.Notice.RoundEnded.class::isInstance).count(); }

    @Test void clock_countsTicksOf50ms() {
        assertEquals(0, clock.getAsLong());
        clock.advance();
        clock.advance();
        assertEquals(2, clock.ticks());
        assertEquals(100_000_000L, clock.getAsLong());
    }

    @Test void aloneTestRound_floorStaysUntilTheDecayTimeInTicks_thenVanishesRingByRing_roundRunsOn() {
        assertEquals(SpleefRounds.JoinResult.QUEUED, rounds.testRound(admin, arena));
        assertEquals(SpleefRounds.State.RUNNING, rounds.state("pit").orElseThrow());
        assertTrue(rounds.test("pit"));
        // 10 s of game time are 200 ticks, however long they take on the wall clock (a server at 4 ticks per second)
        tick(199);
        assertEquals(0, port.broken.size(), "no floor block before the decay time");
        assertEquals(1, rounds.secondsToDecay("pit"));
        assertTrue(rounds.playing(admin), "alone, standing on the floor: the round goes on");
        tick(2);
        assertTrue(port.broken.size() > 0, "the outer ring starts to go after 200 ticks");
        int afterFirst = port.broken.size();
        assertTrue(afterFirst < SpleefRoundsTest.FLOOR.size(), "not the whole floor at once");
        tick(20);
        assertTrue(port.broken.size() > afterFirst, "the next blocks follow over the ring time");
        tick(60);   // 3 rings of 1 s: everything is gone
        assertEquals(SpleefRoundsTest.FLOOR.size(), port.broken.size(), "the whole floor decayed");
        assertEquals(0, ended(), "the round lasts until the admin is out");
        assertTrue(rounds.playing(admin));
        rounds.out(admin, SpleefRounds.Why.FALL);
        tick(1);
        assertEquals(1, ended());
        SpleefRounds.Notice.RoundEnded end = notices.stream().filter(SpleefRounds.Notice.RoundEnded.class::isInstance)
                .map(SpleefRounds.Notice.RoundEnded.class::cast).findFirst().orElseThrow();
        assertTrue(end.test());
        assertEquals(SpleefRounds.Kind.VOID, end.outcome().kind());
    }

    @Test void offFloorTimeAndEndPause_areGameTimeToo() {
        rounds.testRound(admin, arena);
        rounds.offFloor(admin, true);
        int limit = arena.spleef().offFloorSeconds() * 20;
        tick(limit - 1);
        assertTrue(rounds.playing(admin), "on the rim for less than the arena's time in ticks");
        tick(2);
        assertEquals(1, ended(), "out after the rim time, counted in ticks");
        tick((int) (SpleefRounds.ENDED_NANOS / TickClock.TICK_NANOS) - 2);
        assertEquals(SpleefRounds.State.ENDED, rounds.state("pit").orElseThrow(), "the end pause counts ticks as well");
        tick(3);
        assertEquals(1, port.restores.get(admin));
    }
}
