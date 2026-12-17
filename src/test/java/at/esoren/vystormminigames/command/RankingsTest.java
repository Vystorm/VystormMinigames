package at.esoren.vystormminigames.command;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;
import at.esoren.vystormminigames.course.Course;
import at.esoren.vystormminigames.course.Mode;
import at.esoren.vystormminigames.course.Vec;
import at.esoren.vystormminigames.ui.Host;
import java.util.ArrayList;
import java.util.List;
import org.junit.jupiter.api.Test;

/** Checks the message order shared by menus and commands. Any thread. */
class RankingsTest {
    @Test void givenNoArenaStats_whenRenderingRanking_thenShowHeaderBeforeEmptyMessage() {
        Host host = mock(Host.class);
        Course course = new Course("pit", "Pit", Mode.SPLEEF, "world", Vec.ZERO, Vec.ZERO, 0);
        List<String> keys = new ArrayList<>();
        Rankings.ranking(host, course, (key, args) -> keys.add(key));
        assertEquals(List.of("spleef.top.header", "spleef.top.empty"), keys);
    }
}
