package at.esoren.vystormminigames.run;

import static org.mockito.Mockito.*;

import org.bukkit.Location;
import org.bukkit.entity.Player;
import org.junit.jupiter.api.Test;
import org.mockito.InOrder;

/** Every teleport to a checkpoint clears the fall distance after the teleport too: no fall damage after a reset. */
class TeleportCleanTest {
    @Test void walkingEntryRequiresPermissionButExistingRunsStillReceiveMovement() {
        RunManager runs = mock(RunManager.class);
        MoveAdapter adapter = new MoveAdapter(null, runs, null, null, Runnable::run);
        Player p = mock(Player.class);
        var id = java.util.UUID.randomUUID();
        when(p.getUniqueId()).thenReturn(id);
        var event = new org.bukkit.event.player.PlayerMoveEvent(p, new Location(null, 0, 64, 0), new Location(null, 1, 64, 0));
        adapter.move(event);
        verify(runs, never()).move(any(), any(), any());
        when(p.hasPermission("vystormminigames.play")).thenReturn(true);
        adapter.move(event);
        when(p.hasPermission("vystormminigames.play")).thenReturn(false);
        when(runs.run(id)).thenReturn(java.util.Optional.of(mock(Run.class)));
        adapter.move(event);
        verify(runs, times(2)).move(eq(id), any(), any());
    }

    @Test void fallDistanceIsZeroAfterTheTeleport() {
        Player player = mock(Player.class);
        Location to = new Location(null, 1, 64, 1);
        MoveAdapter.teleportClean(at.esoren.vystormminigames.platform.TeleportsTest.inline(), player, to);
        InOrder order = inOrder(player);
        order.verify(player).setFallDistance(0f);
        order.verify(player).teleport(to);
        order.verify(player).setFallDistance(0f);
    }
}
