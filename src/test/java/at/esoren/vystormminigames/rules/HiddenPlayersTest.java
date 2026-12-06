package at.esoren.vystormminigames.rules;

import static org.junit.jupiter.api.Assertions.*;

import java.util.HashSet;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

/**
 * "Hide other players": a fake client view per viewer (what Bukkit's plugin-scoped hide state would be) checked after
 * joins, quits, other players' runs, run ends and disable.
 */
class HiddenPlayersTest {
    final UUID runner = UUID.randomUUID(), other = UUID.randomUUID(), late = UUID.randomUUID(), second = UUID.randomUUID();
    /** "viewer>target" pairs currently hidden by this plugin. */
    final Set<String> hidden = new HashSet<>();
    final Set<UUID> online = new LinkedHashSet<>();
    HiddenPlayers players;

    @BeforeEach void setUp() {
        players = new HiddenPlayers(new HiddenPlayers.View() {
            @Override public void hide(UUID viewer, UUID target) { if (online.contains(viewer) && online.contains(target)) hidden.add(viewer + ">" + target); }
            @Override public void show(UUID viewer, UUID target) { if (online.contains(viewer) && online.contains(target)) hidden.remove(viewer + ">" + target); }
        });
        online.addAll(List.of(runner, other));
    }

    boolean sees(UUID viewer, UUID target) { return !hidden.contains(viewer + ">" + target); }

    @Test void start_hidesEveryOtherOnlinePlayerFromTheRunner_onlyThatWay() {
        players.start(runner, online);
        assertFalse(sees(runner, other));
        assertTrue(sees(other, runner), "the others still see the runner");
        assertFalse(hidden.contains(runner + ">" + runner), "never hidden from oneself");
    }

    @Test void aPlayerWhoJoinsDuringTheRun_isHiddenFromTheRunner_andShownAgainAtTheEnd() {
        players.start(runner, online);
        online.add(late);
        players.joined(late, online);
        assertFalse(sees(runner, late));
        assertTrue(sees(late, runner));
        players.end(runner, online);
        assertTrue(sees(runner, late));
        assertTrue(sees(runner, other));
        assertTrue(hidden.isEmpty());
    }

    @Test void aPlayerOfflineWhenTheRunEnds_isVisibleAfterRejoining() {
        players.start(runner, online);
        online.remove(other);
        players.quit(other);
        // Bukkit keeps the runner's hide entry for the offline player
        hidden.add(runner + ">" + other);
        players.end(runner, online);
        online.add(other);
        players.joined(other, online);
        assertTrue(sees(runner, other), "a hide left from the run is lifted on join");
    }

    @Test void anotherPlayerStartingOrEndingARun_changesNothingForTheFirstRunner() {
        players.start(runner, online);
        online.add(second);
        players.joined(second, online);
        players.start(second, online);
        assertFalse(sees(second, runner));
        assertFalse(sees(runner, second));
        players.end(second, online);
        assertTrue(sees(second, runner));
        assertFalse(sees(runner, second), "still hidden for the first runner");
        assertFalse(sees(runner, other));
        assertTrue(players.hiding(runner));
        assertFalse(players.hiding(second));
    }

    @Test void aRunnerWhoQuitsAndRejoins_seesEveryoneAgain() {
        players.start(runner, online);
        players.end(runner, online); // abort on quit ends the run inside the quit event
        players.quit(runner);
        online.remove(runner);
        online.add(runner);
        players.joined(runner, online);
        assertTrue(sees(runner, other));
        assertFalse(players.hiding(runner));
    }

    @Test void disable_showsEverythingAgain() {
        players.start(runner, online);
        online.add(late);
        players.joined(late, online);
        players.start(late, online);
        players.showAll(online);
        assertTrue(hidden.isEmpty());
        assertFalse(players.hiding(runner));
        assertFalse(players.hiding(late));
    }
}
