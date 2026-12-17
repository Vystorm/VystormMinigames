package at.esoren.vystormminigames.platform;

import static org.mockito.Mockito.*;
import java.util.UUID;
import org.bukkit.Server;
import org.bukkit.entity.Player;
import org.bukkit.plugin.java.JavaPlugin;
import org.junit.jupiter.api.Test;

/** Checks dispatch to the runner’s owning thread. Any thread. */
class GameServerTest {
    @Test void givenOnlineAndOfflineRunners_whenDispatching_thenOnlyOnlineWorkIsScheduled() {
        JavaPlugin plugin = mock(JavaPlugin.class);
        Server server = mock(Server.class);
        Threads threads = mock(Threads.class);
        Player player = mock(Player.class);
        UUID id = UUID.randomUUID();
        when(plugin.getServer()).thenReturn(server);
        when(server.getPlayer(id)).thenReturn(player, null);
        GameServer game = new GameServer(plugin, null, null, null, null, threads, null);
        Runnable work = mock(Runnable.class);
        game.forRunner(id, work);
        verify(threads).player(player, work);
        verifyNoInteractions(work);
        game.forRunner(id, work);
        verify(work).run();
        verifyNoMoreInteractions(threads);
    }
}
