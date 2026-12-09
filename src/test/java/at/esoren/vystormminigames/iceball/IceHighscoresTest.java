package at.esoren.vystormminigames.iceball;

import static org.junit.jupiter.api.Assertions.*;

import Vystorm.vystorm_core._advancedMethods.placeholderHandler.PlaceholderTesting;
import at.esoren.vystormminigames.board.LeaderboardProvider;
import at.esoren.vystormminigames.board.Leaderboards;
import at.esoren.vystormminigames.board.MinigamesPlaceholders;
import at.esoren.vystormminigames.spleef.SpleefStats;
import java.lang.reflect.Method;
import java.nio.file.Path;
import java.time.LocalDateTime;
import java.time.ZoneId;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.logging.Logger;
import org.bukkit.Bukkit;
import org.bukkit.OfflinePlayer;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.mockito.MockedStatic;
import org.mockito.Mockito;

class IceHighscoresTest {
    static final ZoneId ZONE = ZoneOffset.UTC;
    /** Monday 2026-12-07 10:00 UTC (ISO week 50) and the next Monday (week 51). */
    static final long WEEK_50 = LocalDateTime.of(2026, 12, 7, 10, 0).toInstant(ZoneOffset.UTC).toEpochMilli();
    static final long WEEK_51 = WEEK_50 + 7L * 24 * 3600 * 1000;

    @TempDir Path dir;
    private MockedStatic<Bukkit> bukkit;
    long now = WEEK_50;
    final IceHighscores scores = new IceHighscores(() -> now, ZONE);
    final OfflinePlayer alex = PlaceholderTesting.viewer("Alex"), bea = PlaceholderTesting.viewer("Bea"), cem = PlaceholderTesting.viewer("Cem");
    final UUID a = alex.getUniqueId(), b = bea.getUniqueId(), c = cem.getUniqueId();
    final Map<UUID, String> names = Map.of(a, "Alex", b, "Bea", c, "Cem");

    @BeforeEach void bukkitLogger() {
        bukkit = Mockito.mockStatic(Bukkit.class);
        bukkit.when(Bukkit::getLogger).thenReturn(Logger.getLogger("Bukkit"));
    }

    @AfterEach void closeBukkit() { bukkit.close(); }

    Map<UUID, IceHighscores.Result> round(Object... playerScore) {
        Map<UUID, Integer> m = new LinkedHashMap<>();
        for (int i = 0; i < playerScore.length; i += 2) m.put((UUID) playerScore[i], (Integer) playerScore[i + 1]);
        now += 60_000;
        return scores.record("frost", m, names::get);
    }

    @Test void week_isTheIsoWeek() {
        assertEquals(202650, IceHighscores.week(WEEK_50, ZONE));
        assertEquals(202651, IceHighscores.week(WEEK_51, ZONE));
        assertEquals(202653, IceHighscores.week(LocalDateTime.of(2027, 1, 1, 12, 0).toInstant(ZoneOffset.UTC).toEpochMilli(), ZONE), "1 Jan 2027 is in week 53 of 2026");
    }

    @Test void personalBest_onlyGoesUp_andTheResultSaysWhatTheRoundMeant() {
        Map<UUID, IceHighscores.Result> first = round(a, 7, b, 3);
        assertEquals(new IceHighscores.Result(7, 0, true), first.get(a));
        Map<UUID, IceHighscores.Result> second = round(a, 5, b, 9);
        assertEquals(new IceHighscores.Result(5, 7, false), second.get(a));
        assertEquals(new IceHighscores.Result(9, 3, true), second.get(b));
        assertEquals(7, scores.best("frost", a, false));
        assertEquals(9, scores.best("frost", b, false));
    }

    @Test void zeroScores_areNotListed() {
        Map<UUID, IceHighscores.Result> r = round(a, 0, b, 2);
        assertEquals(new IceHighscores.Result(0, 0, false), r.get(a));
        assertEquals(List.of(b), scores.top("frost", 10, false).stream().map(IceHighscores.Entry::player).toList());
        assertTrue(scores.of("frost", a).isEmpty());
    }

    @Test void order_byScore_thenWhoReachedItFirst() {
        round(b, 6);
        round(a, 6, c, 8);
        assertEquals(List.of(c, b, a), scores.top("frost", 10, false).stream().map(IceHighscores.Entry::player).toList());
        assertEquals(2, scores.rank("frost", b, false));
        assertEquals(List.of(c), scores.top("frost", 1, false).stream().map(IceHighscores.Entry::player).toList());
    }

    @Test void theWeekList_startsEmptyEachWeek_theAllTimeListStays() {
        round(a, 10, b, 4);
        assertEquals(List.of(a, b), scores.top("frost", 10, true).stream().map(IceHighscores.Entry::player).toList());
        now = WEEK_51;
        assertEquals(List.of(), scores.top("frost", 10, true), "a new week");
        assertEquals(0, scores.best("frost", a, true));
        round(b, 3);
        assertEquals(List.of(b), scores.top("frost", 10, true).stream().map(IceHighscores.Entry::player).toList());
        assertEquals(3, scores.best("frost", b, true), "this week's best can be below the all-time best");
        assertEquals(4, scores.best("frost", b, false));
        assertEquals(List.of(a, b), scores.top("frost", 10, false).stream().map(IceHighscores.Entry::player).toList());
        round(b, 2);
        assertEquals(3, scores.best("frost", b, true));
    }

    @Test void reset_emptiesTheArena() {
        round(a, 3);
        scores.reset("frost");
        assertEquals(List.of(), scores.top("frost", 10, false));
    }

    @Test void store_roundTrip_andWritesOnlyChanges() {
        List<String> log = new ArrayList<>();
        IceScoreStore store = new IceScoreStore(dir, log::add, Vystorm.vystorm_core._coreMethods.dataStorage.AtomicFilesInterface.DEFAULT::write);
        store.loadInto(scores);
        round(a, 10, b, 4);
        now = WEEK_51;
        round(b, 3);
        assertEquals(1, store.flush(scores));
        assertEquals(0, store.flush(scores), "nothing changed since");
        IceHighscores again = new IceHighscores(() -> now, ZONE);
        new IceScoreStore(dir, log::add, Vystorm.vystorm_core._coreMethods.dataStorage.AtomicFilesInterface.DEFAULT::write).loadInto(again);
        assertEquals(scores.lines("frost"), again.lines("frost"));
        assertEquals(scores.top("frost", 10, true), again.top("frost", 10, true));
        assertEquals(List.of(), log);
    }

    @Test void store_archive_movesTheFileAside() throws Exception {
        IceScoreStore store = new IceScoreStore(dir, line -> fail(line), Vystorm.vystorm_core._coreMethods.dataStorage.AtomicFilesInterface.DEFAULT::write);
        store.loadInto(scores);
        round(a, 5);
        store.archive("frost", scores);
        assertEquals(List.of(), scores.top("frost", 10, false));
        assertFalse(java.nio.file.Files.exists(dir.resolve("iceball/highscores/frost.yml")));
        assertTrue(java.nio.file.Files.isDirectory(dir.resolve("iceball/highscores/deleted/frost")));
    }

    @Test void provider_allTimeAndWeek_highestFirst_byReflection() throws Exception {
        round(b, 4, a, 9);
        boolean[] on = {true};
        Object service = new LeaderboardProvider(new Leaderboards(), new SpleefStats(), scores, () -> on[0]);
        Method top = Class.forName("at.esoren.vystormminigames.api.LeaderboardSource").getMethod("top", String.class, int.class);
        List<?> rows = (List<?>) top.invoke(service, "minigames:frost:score", 10);
        assertEquals(2, rows.size());
        Object first = rows.get(0);
        assertEquals(a, first.getClass().getMethod("player").invoke(first));
        assertEquals(9L, first.getClass().getMethod("value").invoke(first));
        assertEquals(2, ((List<?>) top.invoke(service, "minigames:frost:score-week", 10)).size());
        now = WEEK_51;
        assertEquals(List.of(), top.invoke(service, "minigames:frost:score-week", 10));
        assertEquals(List.of(), top.invoke(new LeaderboardProvider(new Leaderboards(), () -> true), "minigames:frost:score", 10), "without highscores");
        on[0] = false;
        assertEquals(List.of(), top.invoke(service, "minigames:frost:score", 10));
    }

    @Test void placeholders_topAndOwnBest_allTimeAndWeek() {
        round(b, 4, a, 9);
        PlaceholderTesting testing = PlaceholderTesting.detached();
        Leaderboards boards = new Leaderboards();
        boards.submit("frost_score", 1, a, "Alex", 61_234, 1);   // a course whose id ends in _score keeps its own keys
        MinigamesPlaceholders.register(testing.placeholders(), PlaceholderTesting.plugin("VystormMinigames"), boards, new SpleefStats(), scores, () -> true);
        assertEquals("Alex 9", testing.resolve(null, "%vystorm_minigames_frost_score_top_1_name% %vystorm_minigames_frost_score_top_1_score%"));
        assertEquals("Bea 4", testing.resolve(null, "{minigames:frost_score_week_top_2_name} {minigames:frost_score_week_top_2_score}"));
        assertEquals("", testing.resolve(null, "%vystorm_minigames_frost_score_top_3_name%"), "free rank");
        assertEquals("9", testing.resolve(alex, "%vystorm_minigames_frost_score%"));
        assertEquals("4", testing.resolve(bea, "{minigames:frost_score_week}"));
        assertEquals("", testing.resolve(cem, "%vystorm_minigames_frost_score%"), "no score yet");
        now = WEEK_51;
        assertEquals("", testing.resolve(alex, "%vystorm_minigames_frost_score_week%"), "a new week");
        assertEquals("9", testing.resolve(alex, "%vystorm_minigames_frost_score%"));
        assertEquals("1:01.234", testing.resolve(null, "%vystorm_minigames_frost_score_top_1_time%"), "time keys of other courses still work");
    }
}
