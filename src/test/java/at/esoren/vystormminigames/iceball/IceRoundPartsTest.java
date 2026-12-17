package at.esoren.vystormminigames.iceball;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import at.esoren.vystormminigames.course.Course;
import at.esoren.vystormminigames.course.Vec;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Random;
import java.util.UUID;
import org.junit.jupiter.api.Test;

/** The plain rules of {@link IceRoundStart} and {@link IceRoundEnd}: dealing teams, team spawns and the best score. */
class IceRoundPartsTest {
    private static List<UUID> players(int n) {
        List<UUID> out = new ArrayList<>();
        for (int i = 0; i < n; i++) out.add(new UUID(0, i));
        return out;
    }

    private static Course.Spot spot(int x, int team) { return new Course.Spot(new Vec(x, 64, 0), 0, 0, team); }

    @Test
    void givenThreeTeams_whenDealingSevenPlayers_thenEveryoneHasATeamAndSizesDifferByAtMostOne() {
        Map<UUID, Integer> teams = IceRoundStart.deal(players(7), 3, new Random(5));
        assertEquals(7, teams.size());
        int[] size = new int[4];
        teams.values().forEach(t -> size[t]++);
        assertEquals(0, size[0]);
        assertTrue(Math.max(size[1], Math.max(size[2], size[3])) - Math.min(size[1], Math.min(size[2], size[3])) <= 1);
    }

    @Test
    void givenOneTeam_whenDealing_thenNobodyGetsATeam() {
        assertTrue(IceRoundStart.deal(players(4), 1, new Random(1)).isEmpty());
    }

    @Test
    void givenOwnAndSharedSpots_whenAskingForATeam_thenItsOwnSpotsComeElseTheShared() {
        List<Course.Spot> spots = List.of(spot(1, 0), spot(2, 1), spot(3, 2));
        assertEquals(List.of(spot(2, 1)), IceRoundStart.spawnsFor(spots, 1));
        assertEquals(List.of(spot(1, 0)), IceRoundStart.spawnsFor(spots, 3));
        assertEquals(List.of(spot(1, 0)), IceRoundStart.spawnsFor(spots, 0));
    }

    @Test
    void givenOnlyTeamSpots_whenAskingForATeamWithoutSpots_thenAllSpotsCome() {
        List<Course.Spot> spots = List.of(spot(2, 1), spot(3, 2));
        assertEquals(spots, IceRoundStart.spawnsFor(spots, 3));
    }

    @Test
    void givenEqualHeartsAndHits_whenPickingTheBest_thenBothComeInOrder() {
        Map<String, int[]> score = new LinkedHashMap<>();
        score.put("a", new int[]{4, 2});
        score.put("b", new int[]{6, 1});
        score.put("c", new int[]{6, 1});
        score.put("d", new int[]{6, 0});
        assertEquals(List.of("b", "c"), IceRoundEnd.best(score));
    }
}
