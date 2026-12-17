package at.esoren.vystormminigames.arena;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;
import at.esoren.vystormminigames.course.CourseRegistry;
import at.esoren.vystormminigames.platform.GameServer;
import at.esoren.vystormminigames.platform.Threads;
import at.esoren.vystormminigames.ui.Host;
import java.util.Optional;
import org.junit.jupiter.api.Test;

/** Checks the fallback for an arena removed during a round. Any thread. */
class ArenaFeedbackTest {
    @Test void givenMissingArena_whenDispatchingWork_thenUseIdAndNoAnchor() {
        Host host = mock(Host.class);
        CourseRegistry courses = mock(CourseRegistry.class);
        when(host.courses()).thenReturn(courses);
        when(courses.get("gone")).thenReturn(Optional.empty());
        Threads threads = mock(Threads.class);
        GameServer server = new GameServer(null, null, null, host, null, threads, null);
        ArenaFeedback feedback = new ArenaFeedback(server, player -> fail());
        assertEquals("gone", feedback.arenaName("gone"));
        Runnable work = mock(Runnable.class);
        feedback.inArena("gone", work);
        verify(threads).place(null, work);
    }
}
