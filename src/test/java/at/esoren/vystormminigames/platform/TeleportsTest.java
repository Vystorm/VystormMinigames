package at.esoren.vystormminigames.platform;

import at.esoren.vystormminigames.platform.Threads;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

import Vystorm.vystorm_core.compat.PlatformCompatInterface;
import Vystorm.vystorm_core.schedule.TaskGroup;
import Vystorm.vystorm_core.schedule.TaskGroupInterface;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import org.bukkit.Location;
import org.bukkit.entity.Player;
import org.bukkit.event.player.PlayerTeleportEvent.TeleportCause;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;

/** Checks teleport completion and the hand-off to the player's thread without a server. */
public /** Exercises Teleports without a live server. Any thread. */
class TeleportsTest {
    public static Teleports inline() {
        return new Teleports(TaskGroupInterface.DEFAULT, PlatformCompatInterface.DEFAULT, Threads.INLINE);
    }

    @Test void givenAsyncTeleport_whenItCompletes_thenReleaseAndCallbackWaitForThePlayerThread() {
        var scheduler = mock(TaskGroupInterface.class);
        var platform = mock(PlatformCompatInterface.class);
        var threads = mock(Threads.class);
        Player player = mock(Player.class);
        UUID id = UUID.randomUUID();
        when(player.getUniqueId()).thenReturn(id);
        Location to = new Location(null, 1, 64, 1);
        var flight = new CompletableFuture<Boolean>();
        when(platform.teleportAsync(player, to, TeleportCause.PLUGIN)).thenReturn(flight);
        var result = new CompletableFuture<Boolean>();
        var teleports = new Teleports(scheduler, platform, threads);

        teleports.teleport(player, to, result::complete);
        verify(scheduler).supports(TaskGroup.ServerFeature.SYNC_TELEPORT);
        assertTrue(Teleports.landing(id));
        flight.complete(true);
        var task = ArgumentCaptor.forClass(Runnable.class);
        verify(threads).player(eq(player), task.capture());
        assertTrue(Teleports.landing(id));
        assertFalse(result.isDone());
        task.getValue().run();
        assertFalse(Teleports.landing(id));
        assertEquals(Boolean.TRUE, result.getNow(null));
    }
}
