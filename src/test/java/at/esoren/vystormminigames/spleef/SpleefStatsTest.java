package at.esoren.vystormminigames.spleef;

import static org.junit.jupiter.api.Assertions.*;

import Vystorm.vystorm_core._advancedMethods.placeholderHandler.PlaceholderTesting;
import at.esoren.vystormminigames.board.LeaderboardProvider;
import at.esoren.vystormminigames.board.Leaderboards;
import at.esoren.vystormminigames.board.MinigamesPlaceholders;
import java.lang.reflect.Method;
import java.nio.file.Path;
import java.util.ArrayList;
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

class SpleefStatsTest {
    @TempDir Path dir;
    private MockedStatic<Bukkit> bukkit;
    final SpleefStats stats = new SpleefStats();
    final OfflinePlayer alex = PlaceholderTesting.viewer("Alex"), bea = PlaceholderTesting.viewer("Bea"), cem = PlaceholderTesting.viewer("Cem");
    final UUID a = alex.getUniqueId(), b = bea.getUniqueId(), c = cem.getUniqueId();
    final Map<UUID, String> names = Map.of(a, "Alex", b, "Bea", c, "Cem");

    @BeforeEach void bukkitLogger() {
        bukkit = Mockito.mockStatic(Bukkit.class);
        bukkit.when(Bukkit::getLogger).thenReturn(Logger.getLogger("Bukkit"));
    }

    @AfterEach void closeBukkit() { bukkit.close(); }

    void round(UUID winner, long at) { stats.record("pit", List.of(a, b, c), SpleefRounds.Outcome.winner(winner), names::get, at); }

    @Test void winsAndRounds_orderByWinsThenTheEarlierLastWin() {
        round(b, 100);
        round(a, 200);
        round(a, 300);
        round(c, 400);
        stats.record("pit", List.of(a, b, c), SpleefRounds.Outcome.draw(List.of(a, b)), names::get, 500);
        assertEquals(new SpleefStats.Line(a, "Alex", 2, 5, 300), stats.of("pit", a).orElseThrow());
        assertEquals(5, stats.of("pit", c).orElseThrow().rounds(), "a draw counts as a round played");
        assertEquals(List.of(a, b, c), stats.top("pit", 10).stream().map(SpleefStats.Line::player).toList(), "Bea won before Cem");
        assertEquals(1, stats.rank("pit", a));
        assertEquals(3, stats.rank("pit", c));
        assertEquals(List.of(a), stats.top("pit", 1).stream().map(SpleefStats.Line::player).toList());
        UUID nobody = UUID.randomUUID();
        stats.record("pit", List.of(nobody), SpleefRounds.Outcome.nobody(), id -> "Dan", 600);
        assertEquals(3, stats.top("pit", 10).size(), "players without a win are not in the top list");
        assertEquals(0, stats.rank("pit", nobody));
    }

    @Test void archivedArenaStartsEmptyAndImportsOnlyOnRequest() throws Exception {
        StatsStore store = new StatsStore(dir, line -> {}, Vystorm.vystorm_core._coreMethods.dataStorage.AtomicFilesInterface.DEFAULT::write);
        store.loadInto(stats);
        round(b, 100);
        store.archive("pit", stats);
        store.reload(stats);
        assertTrue(stats.lines("pit").isEmpty());
        assertTrue(store.importLatest("pit", stats));
        assertEquals(1, stats.of("pit", b).orElseThrow().wins());
        assertFalse(store.importLatest("pit", stats));
    }

    @Test void failedSavesRetryQuietlyAndReportRecovery() {
        var log = new ArrayList<String>();
        boolean[] fail = {true};
        StatsStore store = new StatsStore(dir, log::add, (path, yaml) -> {
            if (fail[0]) throw new java.io.IOException("disk full");
            yaml.save(path.toFile());
        });
        store.loadInto(stats);
        round(b, 100);
        assertEquals(0, store.flush(stats));
        assertEquals(0, store.flush(stats));
        assertEquals(1, log.size());
        fail[0] = false;
        assertEquals(1, store.flush(stats));
        assertEquals(2, log.size());
    }

    @Test void store_roundTrip() {
        List<String> log = new ArrayList<>();
        StatsStore store = new StatsStore(dir, log::add, Vystorm.vystorm_core._coreMethods.dataStorage.AtomicFilesInterface.DEFAULT::write);
        store.loadInto(stats);
        round(b, 100);
        round(a, 200);
        assertEquals(1, store.flush(stats));
        assertEquals(0, store.flush(stats), "nothing changed since");
        SpleefStats again = new SpleefStats();
        new StatsStore(dir, log::add, Vystorm.vystorm_core._coreMethods.dataStorage.AtomicFilesInterface.DEFAULT::write).loadInto(again);
        assertEquals(stats.lines("pit"), again.lines("pit"));
        assertEquals(List.of(), log);
    }

    @Test void provider_givesWinsHighestFirst_byReflection_andNothingWhenOff() throws Exception {
        round(b, 100);
        round(a, 200);
        round(a, 300);
        boolean[] on = {true};
        Object service = new LeaderboardProvider(new Leaderboards(), stats, () -> on[0]);
        Class<?> type = Class.forName("at.esoren.vystormminigames.api.LeaderboardSource");
        Method top = type.getMethod("top", String.class, int.class);
        List<?> rows = (List<?>) top.invoke(service, "minigames:pit:wins", 10);
        assertEquals(2, rows.size());
        Object first = rows.get(0);
        assertEquals(a, first.getClass().getMethod("player").invoke(first));
        assertEquals("Alex", first.getClass().getMethod("name").invoke(first));
        assertEquals(2L, first.getClass().getMethod("value").invoke(first));
        assertEquals(List.of(), top.invoke(service, "minigames:pit", 10), "the times key of the arena has no times");
        assertEquals(List.of(), top.invoke(new LeaderboardProvider(new Leaderboards(), () -> true), "minigames:pit:wins", 10), "without statistics");
        on[0] = false;
        assertEquals(List.of(), top.invoke(service, "minigames:pit:wins", 10));
    }

    @Test void placeholders_winsTopAndOwnWins() {
        round(b, 100);
        round(b, 200);
        PlaceholderTesting testing = PlaceholderTesting.detached();
        MinigamesPlaceholders.register(testing.placeholders(), PlaceholderTesting.plugin("VystormMinigames"), new Leaderboards(), stats, () -> true);
        assertEquals("Bea 2", testing.resolve(null, "%vystorm_minigames_pit_wins_top_1_name% %vystorm_minigames_pit_wins_top_1_wins%"));
        assertEquals("", testing.resolve(null, "%vystorm_minigames_pit_wins_top_2_name%"), "free rank");
        assertEquals("2", testing.resolve(bea, "{minigames:pit_wins}"));
        assertEquals("0", testing.resolve(alex, "%vystorm_minigames_pit_wins%"));
    }
}
