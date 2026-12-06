package at.esoren.vystormminigames;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;
import java.nio.file.*;
import java.util.UUID;
import java.util.logging.Logger;
import org.bukkit.*;
import org.bukkit.entity.Player;
import org.bukkit.event.Listener;
import org.bukkit.event.player.*;
import org.bukkit.plugin.*;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.mockito.ArgumentCaptor;

class LiteModeTest {
    @TempDir Path data;
    final PluginManager manager = mock(PluginManager.class);
    final Logger log = mock(Logger.class);

    private LiteMode start() {
        var plugin = mock(MinigamesPlugin.class, CALLS_REAL_METHODS);
        var server = mock(Server.class);
        doReturn(server).when(plugin).getServer();
        doReturn(log).when(plugin).getLogger();
        doReturn(data.toFile()).when(plugin).getDataFolder();
        when(server.getPluginManager()).thenReturn(manager);
        plugin.onEnable();
        var listener = ArgumentCaptor.forClass(Listener.class);
        verify(manager).registerEvents(listener.capture(), same(plugin));
        verify(log).info(LiteMode.NOTICE);
        return assertInstanceOf(LiteMode.class, listener.getValue());
    }

    @Test void startsWithoutCoreAndOnlyNotifiesJoiningOperators() throws Exception {
        assertThrows(ClassNotFoundException.class, () -> Class.forName("Vystorm.vystorm_core.CoreApi"));
        var lite = start();
        var player = mock(Player.class);
        var join = mock(PlayerJoinEvent.class);
        when(join.getPlayer()).thenReturn(player);
        lite.join(join);
        verify(player, never()).sendMessage(anyString());
        when(player.isOp()).thenReturn(true);
        lite.join(join);
        verify(player).sendMessage(LiteMode.NOTICE);
    }

    @Test void oldCoreUsesLite() {
        Plugin old = mock(Plugin.class);
        when(manager.getPlugin("vystorm_core")).thenReturn(old);
        when(old.isEnabled()).thenReturn(true);
        when(old.getDescription()).thenReturn(new PluginDescriptionFile("vystorm_core", "0.65.9", "example.Plugin"));
        start();
    }

    @Test void checksPublishedVersions() {
        assertTrue(MinigamesPlugin.supportsCore("0.66.0"));
        assertTrue(MinigamesPlugin.supportsCore("0.79.0-Vystorm-Core-26.2"));
        assertTrue(MinigamesPlugin.supportsCore("1.0.0"));
        assertFalse(MinigamesPlugin.supportsCore("0.6.99"));
        assertFalse(MinigamesPlugin.supportsCore("unknown"));
    }

    @Test void walksSavedParkourInOrderAndResetsToCheckpoint() throws Exception {
        Path courses = Files.createDirectory(data.resolve("courses"));
        Files.writeString(courses.resolve("sky.yml"), """
                world: world
                state: OPEN
                mode: PARKOUR
                region: {min: [-2, 60, -2], max: [12, 72, 2]}
                floor-y: 63
                gates:
                  - {kind: START, shape: {type: plate, min: [0,64,0], max: [1,64.1,1]}, respawn: [0.5,64,0.5]}
                  - {kind: CHECKPOINT, shape: {type: plate, min: [4,64,0], max: [5,64.1,1]}, respawn: [4.5,64,0.5]}
                  - {kind: FINISH, shape: {type: plate, min: [8,64,0], max: [9,64.1,1]}, respawn: [8.5,64,0.5]}
                """);
        var lite = start();
        World world = mock(World.class);
        when(world.getName()).thenReturn("world");
        Player player = mock(Player.class);
        when(player.getUniqueId()).thenReturn(UUID.randomUUID());
        when(player.hasPermission("vystormminigames.play")).thenReturn(true);
        lite.move(step(player, world, -1, 0, 64));
        verify(player).sendMessage(contains("Started"));
        lite.move(step(player, world, 7, 8, 64));
        verify(player, never()).sendMessage(contains("Finished"));
        lite.move(step(player, world, 3, 4, 64));
        verify(player).sendMessage(contains("Checkpoint"));
        var fall = step(player, world, 5, 5, 62);
        lite.move(fall);
        assertEquals(new Location(world, 4.5, 64, 0.5), fall.getTo());
        lite.move(step(player, world, 7, 8, 64));
        verify(player).sendMessage(contains("Finished"));
    }

    private PlayerMoveEvent step(Player p, World w, double from, double to, double y) {
        return new PlayerMoveEvent(p, new Location(w, from, 64, 0.5), new Location(w, to, y, 0.5));
    }
}
