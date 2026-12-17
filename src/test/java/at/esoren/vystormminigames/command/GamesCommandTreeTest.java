package at.esoren.vystormminigames.command;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;
import at.esoren.vystormminigames.Feature;
import at.esoren.vystormminigames.course.Course;
import at.esoren.vystormminigames.course.CourseRegistry;
import at.esoren.vystormminigames.course.Mode;
import at.esoren.vystormminigames.course.Vec;
import at.esoren.vystormminigames.ui.Host;
import java.util.List;
import org.bukkit.command.CommandSender;
import org.junit.jupiter.api.Test;

/** Checks arena suggestions against permissions and feature switches. Any thread. */
class GamesCommandTreeTest {
    @Test void givenDraftArena_whenCompletingJoin_thenOnlyEnabledAdminsSeeIt() {
        Host host = mock(Host.class);
        CourseRegistry courses = mock(CourseRegistry.class);
        CommandSender sender = mock(CommandSender.class);
        Course draft = new Course("pit", "Pit", Mode.SPLEEF, "world", Vec.ZERO, Vec.ZERO, 0);
        draft.state(Course.State.DRAFT);
        when(host.courses()).thenReturn(courses);
        when(courses.all()).thenReturn(List.of(draft));
        when(host.on(Feature.SPLEEF)).thenReturn(true);
        var tree = new GamesCommandTree(new GamesCommand(host));
        assertEquals(List.of(), tree.enterableIds(sender, "P", true));
        when(sender.hasPermission(Host.ADMIN)).thenReturn(true);
        assertEquals(List.of("pit"), tree.enterableIds(sender, "P", true));
        when(host.on(Feature.SPLEEF)).thenReturn(false);
        assertEquals(List.of(), tree.enterableIds(sender, "P", true));
    }
}
