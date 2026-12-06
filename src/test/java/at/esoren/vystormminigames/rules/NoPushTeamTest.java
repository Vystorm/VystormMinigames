package at.esoren.vystormminigames.rules;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import org.bukkit.entity.Player;
import org.bukkit.scoreboard.Scoreboard;
import org.bukkit.scoreboard.Team;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

/** The pushing rule through an own team, only where no other plugin manages the player's scoreboard or team. */
class NoPushTeamTest {
    final Scoreboard main = mock(Scoreboard.class);
    final List<String> debug = new ArrayList<>();
    final Set<String> entries = new HashSet<>();
    Team ours;
    NoPushTeam teams;

    @BeforeEach void setUp() {
        ours = mock(Team.class);
        when(ours.getName()).thenReturn(NoPushTeam.TEAM);
        doAnswer(i -> entries.add(i.getArgument(0))).when(ours).addEntry(anyString());
        doAnswer(i -> entries.remove((String) i.getArgument(0))).when(ours).removeEntry(anyString());
        when(ours.hasEntry(anyString())).thenAnswer(i -> entries.contains((String) i.getArgument(0)));
        when(main.registerNewTeam(NoPushTeam.TEAM)).thenAnswer(i -> { when(main.getTeam(NoPushTeam.TEAM)).thenReturn(ours); return ours; });
        teams = new NoPushTeam(() -> main, debug::add);
    }

    Player player(String name, Scoreboard board) {
        Player player = mock(Player.class);
        when(player.getName()).thenReturn(name);
        when(player.getScoreboard()).thenReturn(board);
        return player;
    }

    @Test void runnerOnTheMainScoreboardWithoutATeam_getsTheNoCollisionTeam_andLeavesItAtTheEnd() {
        Player runner = player("Runner", main);
        assertEquals(NoPushTeam.Result.APPLIED, teams.start(runner, false));
        verify(ours).setOption(Team.Option.COLLISION_RULE, Team.OptionStatus.NEVER);
        assertTrue(entries.contains("Runner"));
        teams.end(runner);
        assertFalse(entries.contains("Runner"));
        assertEquals(List.of(), debug);
    }

    @Test void pushingAllowed_changesNothing() {
        assertEquals(NoPushTeam.Result.NOT_NEEDED, teams.start(player("Runner", main), true));
        verify(main, never()).registerNewTeam(anyString());
    }

    @Test void aPlayerInAnotherPluginsTeam_isLeftAlone_withOneDebugLine() {
        Team other = mock(Team.class);
        when(other.getName()).thenReturn("tab_sorting");
        when(main.getEntryTeam("Ranked")).thenReturn(other);
        Player ranked = player("Ranked", main);
        assertFalse(teams.applies(ranked));
        assertEquals(NoPushTeam.Result.OTHER_TEAMS, teams.start(ranked, false));
        verify(other, never()).removeEntry(anyString());
        verify(main, never()).registerNewTeam(anyString());
        assertEquals(1, debug.size());
        teams.end(ranked);
        verify(other, never()).removeEntry(anyString());
    }

    @Test void aPlayerOnAnotherPluginsScoreboard_isLeftAlone() {
        Player sidebar = player("Sidebar", mock(Scoreboard.class));
        assertFalse(teams.applies(sidebar));
        assertEquals(NoPushTeam.Result.OTHER_TEAMS, teams.start(sidebar, false));
        verify(main, never()).registerNewTeam(anyString());
    }

    @Test void anotherPluginMovedThePlayerMeanwhile_endDoesNotTakeThemOut() {
        Player runner = player("Runner", main);
        teams.start(runner, false);
        entries.remove("Runner"); // another plugin put the player into its own team (an entry has one team only)
        teams.end(runner);
        verify(ours, never()).removeEntry("Runner");
    }

    @Test void cleanup_unregistersTheTeam_alsoOneLeftByACrash() {
        when(main.getTeam(NoPushTeam.TEAM)).thenReturn(ours);
        teams.cleanup();
        verify(ours).unregister();
        when(main.getTeam(NoPushTeam.TEAM)).thenReturn(null);
        teams.cleanup(); // nothing left: no error
    }
}
