package at.esoren.vystormminigames.board;

import static org.junit.jupiter.api.Assertions.*;

import at.esoren.vystormminigames.api.LeaderboardSource;
import java.io.File;
import java.lang.reflect.Method;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import java.util.logging.Logger;
import org.bukkit.Bukkit;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.mockito.MockedStatic;
import org.mockito.Mockito;

class LeaderboardsTest {
    @TempDir Path dir;
    final UUID a = new UUID(0, 1), b = new UUID(0, 2), c = new UUID(0, 3);
    final Leaderboards boards = new Leaderboards();
    private MockedStatic<Bukkit> bukkit;

    @BeforeEach void bukkitLogger() {
        bukkit = Mockito.mockStatic(Bukkit.class);
        bukkit.when(Bukkit::getLogger).thenReturn(Logger.getLogger("Bukkit"));
    }

    @AfterEach void closeBukkit() { bukkit.close(); }

    @Test void consecutivePopulatedLayoutsRemainReadableAfterReload() {
        var store = new LeaderboardStore(dir, line -> {});
        store.loadInto(boards);
        for (int version = 1; version <= 3; version++) {
            boards.submit("x", version, a, "Alex", 100 * version, 0);
            boards.newLayout("x", version + 1);
        }
        store.reload(boards);
        assertEquals(List.of(1, 2, 3), boards.archives("x").stream().map(Leaderboards.Archive::layout).toList());
        assertEquals(100, boards.archives("x").getFirst().entries().getFirst().millis());
    }

    @Test void rewardHistorySurvivesRestartWithoutPublicScores() throws Exception {
        var rules = at.esoren.vystormminigames.course.Rules.classic().with("finishCommands", List.of("reward"));
        var writer = Vystorm.vystorm_core._coreMethods.dataStorage.AtomicFilesInterface.DEFAULT;
        var rewards = new FinishRewards(dir, writer::write);
        assertTrue(rewards.record(a, "track", 1, 200, 1000, false, true, rules, true));
        rewards = new FinishRewards(dir, writer::write);
        assertFalse(rewards.record(a, "track", 1, 150, 2000, false, true, rules, true));
        rules = rules.with("finishMode", at.esoren.vystormminigames.course.Rules.FinishCommands.BEST);
        assertFalse(rewards.record(a, "track", 1, 170, 3000, false, true, rules, true));
        assertTrue(rewards.record(a, "track", 1, 140, 4000, false, true, rules, true));
        rules = rules.with("finishMode", at.esoren.vystormminigames.course.Rules.FinishCommands.EVERY).with("finishCooldownSeconds", 10);
        assertFalse(new FinishRewards(dir, writer::write).record(a, "track", 1, 170, 5000, false, true, rules, true));
        assertTrue(rewards.record(a, "track", 1, 170, 14000, false, true, rules, true));
    }

    @Test void betterTimeReplaces_worseDoesNot() {
        assertEquals(1, boards.submit("x", 1, a, "Alex", 30_000, 100));
        assertEquals(1, boards.submit("x", 1, a, "Alex", 31_000, 200));
        assertEquals(30_000, boards.best("x", a).orElseThrow().millis());
        assertEquals(100, boards.best("x", a).orElseThrow().achievedAt());
        boards.submit("x", 1, a, "Alex", 29_500, 300);
        assertEquals(29_500, boards.best("x", a).orElseThrow().millis());
        assertEquals(1, boards.size("x"));
    }

    @Test void ties_theEarlierAchievedTimeRanksFirst() {
        boards.submit("x", 1, b, "Bea", 30_000, 500);
        boards.submit("x", 1, a, "Alex", 30_000, 900);
        boards.submit("x", 1, c, "Cem", 30_000, 100);
        assertEquals(List.of(c, b, a), boards.top("x", 10).stream().map(Leaderboards.Entry::player).toList());
        assertEquals(3, boards.rank("x", a));
        boards.submit("x", 1, a, "Alex", 30_000, 50);
        assertEquals(3, boards.rank("x", a), "an equal time later does not replace the earlier achievement");
    }

    @Test void topSize_andRank() {
        for (int i = 0; i < 15; i++) boards.submit("x", 1, new UUID(1, i), "P" + i, 10_000 + i * 100, i);
        assertEquals(10, boards.top("x", 10).size());
        assertEquals(15, boards.top("x", 50).size());
        assertEquals(List.of(), boards.top("x", 0));
        assertEquals(List.of(), boards.top("unknown", 5));
        assertEquals(1, boards.rank("x", new UUID(1, 0)));
        assertEquals(15, boards.rank("x", new UUID(1, 14)));
        assertEquals(0, boards.rank("x", a), "no time");
        assertEquals(7, boards.submit("x", 1, a, "Alex", 10_550, 99));
    }

    @Test void newLayout_emptiesTheCurrentListAndKeepsThePrevious() {
        boards.submit("x", 1, a, "Alex", 30_000, 1);
        boards.submit("x", 1, b, "Bea", 25_000, 2);
        boards.newLayout("x", 2);
        assertEquals(List.of(), boards.top("x", 10));
        assertEquals(List.of(b, a), boards.previous("x").stream().map(Leaderboards.Entry::player).toList());
        assertEquals(2, boards.layoutVersion("x"));
        assertEquals(0, boards.submit("x", 1, c, "Cem", 1_000, 3), "a run under the old layout is ignored");
        assertEquals(1, boards.submit("x", 2, c, "Cem", 40_000, 4));
        boards.reset("x");
        assertEquals(List.of(), boards.top("x", 10));
        assertEquals(2, boards.previous("x").size(), "reset keeps the previous list");
    }

    @Test void timesFormat() {
        assertEquals("1:01.234", Times.format(61234));
        assertEquals("0:00.999", Times.format(999));
        assertEquals("0:05.040", Times.format(5040));
        assertEquals("12:00.000", Times.format(720_000));
    }

    @Test void splitDeltaFormat() {
        assertEquals("+0.412", Times.delta(412));
        assertEquals("−1.203", Times.delta(-1203));
        assertEquals("+0.000", Times.delta(0));
        assertEquals("+1:01.234", Times.delta(61234));
        assertEquals("−0.005", Times.delta(-5));
    }

    @Test void splits_areKeptWithTheBestRun_andSurviveTheFile() {
        LeaderboardStore store = new LeaderboardStore(dir, line -> {});
        store.loadInto(boards);
        boards.submit("c", 1, a, "A", 5000, 1, java.util.Map.of(1, 2000L, 2, 3500L));
        boards.submit("c", 1, a, "A", 6000, 2, java.util.Map.of(1, 1000L));
        assertEquals(java.util.Map.of(1, 2000L, 2, 3500L), boards.best("c", a).orElseThrow().splits(), "a worse run keeps the best run's splits");
        assertEquals(java.util.Map.of(1, 2000L, 2, 3500L), boards.bestSplits("c", 1, a));
        assertEquals(java.util.Map.of(), boards.bestSplits("c", 2, a), "other layout version: none");
        boards.submit("c", 1, b, "B", 7000, 3);
        assertEquals(java.util.Map.of(), boards.best("c", b).orElseThrow().splits());
        boards.submit("c", 1, a, "A", 4000, 4, java.util.Map.of(1, 1500L, 2, 3000L));
        store.flush(boards);
        Leaderboards back = new Leaderboards();
        new LeaderboardStore(dir, line -> {}).loadInto(back);
        assertEquals(java.util.Map.of(1, 1500L, 2, 3000L), back.best("c", a).orElseThrow().splits());
        assertEquals(java.util.Map.of(), back.best("c", b).orElseThrow().splits());
    }

    @Test void storeRoundTrip_andDebouncedFlush() {
        LeaderboardStore store = new LeaderboardStore(dir, line -> {});
        store.loadInto(boards);
        boards.submit("sky", 1, a, "Alex", 30_000, 10);
        boards.submit("sky", 1, b, "Bea", 25_000, 20);
        boards.newLayout("sky", 2);
        boards.submit("sky", 2, c, "Cem", 40_000, 30);
        assertTrue(store.pending());
        assertFalse(Files.exists(dir.resolve("leaderboards/sky.yml")), "nothing is written before the flush");
        assertEquals(1, store.flush(boards), "one write for all changes");
        assertEquals(0, store.flush(boards));

        Leaderboards loaded = new Leaderboards();
        new LeaderboardStore(dir, line -> {}).loadInto(loaded);
        assertEquals(boards.top("sky", 10), loaded.top("sky", 10));
        assertEquals(boards.previous("sky"), loaded.previous("sky"));
        assertEquals(2, loaded.layoutVersion("sky"));
    }

    @Test void brokenLeaderboardFile_isSetAsideAndNotWrittenOver() throws Exception {
        Files.createDirectories(dir.resolve("leaderboards"));
        String broken = "course: sky\nentries: [\n";
        Path file = Files.writeString(dir.resolve("leaderboards/sky.yml"), broken);
        List<String> log = new ArrayList<>();
        LeaderboardStore store = new LeaderboardStore(dir, log::add);
        store.loadInto(boards);
        File[] copies = dir.resolve("leaderboards").toFile().listFiles((d, n) -> n.matches("sky\\.yml\\.broken-\\d+"));
        assertEquals(1, copies.length);
        assertTrue(log.stream().anyMatch(l -> l.contains(copies[0].getName())));
        assertTrue(store.broken("sky"));
        boards.submit("sky", 1, a, "Alex", 30_000, 1);
        store.flush(boards);
        assertArrayEquals(broken.getBytes(), Files.readAllBytes(file));
    }

    @Test void provider_givesRowsBestFirst_andNothingForUnknownKeysOrWhenOff() {
        boards.submit("sky", 1, b, "Bea", 25_000, 2);
        boards.submit("sky", 1, a, "Alex", 30_000, 1);
        boolean[] on = {true};
        LeaderboardSource source = new LeaderboardProvider(boards, () -> on[0]);
        assertEquals(List.of(new LeaderboardSource.Row(b, "Bea", 25_000), new LeaderboardSource.Row(a, "Alex", 30_000)), source.top("minigames:sky", 5));
        assertEquals(1, source.top("minigames:sky", 1).size());
        assertEquals(List.of(), source.top("minigames:nope", 5));
        assertEquals(List.of(), source.top("sky", 5));
        assertEquals(List.of(), source.top(null, 5));
        assertEquals(List.of(), source.top("minigames:sky", 0));
        on[0] = false;
        assertEquals(List.of(), source.top("minigames:sky", 5));
    }

    /** What the Boards side does without the class at build time: find the method by name and read the rows reflectively. */
    @Test void provider_isUsableByReflectionOnly() throws Exception {
        boards.submit("sky", 1, a, "Alex", 30_000, 1);
        Object service = new LeaderboardProvider(boards, () -> true);
        Class<?> type = Class.forName("at.esoren.vystormminigames.api.LeaderboardSource");
        Method top = type.getMethod("top", String.class, int.class);
        List<?> rows = (List<?>) top.invoke(service, "minigames:sky", 10);
        Object row = rows.get(0);
        assertEquals(a, row.getClass().getMethod("player").invoke(row));
        assertEquals("Alex", row.getClass().getMethod("name").invoke(row));
        assertEquals(30_000L, row.getClass().getMethod("value").invoke(row));
    }

    @Test void adminRemovesOnePlayersTimeAndItStaysGoneAfterReload() {
        var store = new LeaderboardStore(dir, line -> {});
        store.loadInto(boards);
        boards.submit("x", 1, a, "Alex", 1000, 0);
        boards.submit("x", 1, b, "Bea", 2000, 0);
        boards.submit("x", 1, c, "Cy", 3000, 0);
        assertTrue(boards.removePlayer("x", a));
        assertFalse(boards.removePlayer("x", a), "only once");
        assertFalse(boards.removePlayer("nope", b));
        assertEquals(List.of(b, c), boards.top("x", 5).stream().map(Leaderboards.Entry::player).toList());
        assertEquals(1, boards.rank("x", b));
        store.flush(boards);
        Leaderboards reloaded = new Leaderboards();
        new LeaderboardStore(dir, line -> {}).loadInto(reloaded);
        assertEquals(2, reloaded.size("x"));
        assertEquals(0, reloaded.rank("x", a));
        boards.submit("x", 1, a, "Alex", 1500, 0);
        assertEquals(1, boards.rank("x", a), "a new run counts again");
    }
}
