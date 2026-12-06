package at.esoren.vystormminigames.board;

import static org.junit.jupiter.api.Assertions.*;

import Vystorm.vystorm_core._advancedMethods.placeholderHandler.PlaceholderTesting;
import org.bukkit.OfflinePlayer;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

class PlaceholdersTest {
    final Leaderboards boards = new Leaderboards();
    final PlaceholderTesting testing = PlaceholderTesting.detached();
    final OfflinePlayer alex = PlaceholderTesting.viewer("Alex"), bea = PlaceholderTesting.viewer("Bea");
    boolean on = true;

    @BeforeEach void setUp() {
        MinigamesPlaceholders.register(testing.placeholders(), PlaceholderTesting.plugin("VystormMinigames"), boards, () -> on);
        boards.submit("sky_run-2", 1, bea.getUniqueId(), "Bea", 61_234, 1);
        boards.submit("sky_run-2", 1, alex.getUniqueId(), "Alex", 65_000, 2);
    }

    @Test void topNameAndTime_inBothForms_courseIdsWithUnderscores() {
        assertEquals("Bea", testing.resolve(null, "%vystorm_minigames_sky_run-2_top_1_name%"));
        assertEquals("1:01.234", testing.resolve(null, "%vystorm_minigames_sky_run-2_top_1_time%"));
        assertEquals("Alex 1:05.000", testing.resolve(null, "{minigames:sky_run-2_top_2_name} {minigames:sky_run-2_top_2_time}"));
        assertEquals("", testing.resolve(null, "%vystorm_minigames_sky_run-2_top_3_name%"), "free rank");
    }

    @Test void bestAndRankOfTheViewer() {
        assertEquals("1:05.000", testing.resolve(alex, "%vystorm_minigames_sky_run-2_best%"));
        assertEquals("2", testing.resolve(alex, "%vystorm_minigames_sky_run-2_rank%"));
        assertEquals("1", testing.resolve(bea, "{minigames:sky_run-2_rank}"));
        OfflinePlayer cem = PlaceholderTesting.viewer("Cem");
        assertEquals("", testing.resolve(cem, "%vystorm_minigames_sky_run-2_best%"), "no time yet");
        assertEquals("%vystorm_minigames_sky_run-2_best%", testing.resolve(null, "%vystorm_minigames_sky_run-2_best%"), "no viewer: stays");
    }

    @Test void unknownCourse_isEmpty() {
        assertEquals("", testing.resolve(alex, "%vystorm_minigames_nope_top_1_name%"));
        assertEquals("", testing.resolve(alex, "%vystorm_minigames_nope_top_1_time%"));
        assertEquals("", testing.resolve(alex, "%vystorm_minigames_nope_best%"));
        assertEquals("", testing.resolve(alex, "%vystorm_minigames_nope_rank%"));
    }

    @Test void switchedOff_isEmpty_andOffThreadWorks() {
        assertEquals("Bea", testing.resolveOffThread(null, "%vystorm_minigames_sky_run-2_top_1_name%"), "async-safe");
        on = false;
        assertEquals("", testing.resolve(alex, "%vystorm_minigames_sky_run-2_top_1_name%"));
        assertEquals("", testing.resolve(alex, "%vystorm_minigames_sky_run-2_best%"));
    }
}
