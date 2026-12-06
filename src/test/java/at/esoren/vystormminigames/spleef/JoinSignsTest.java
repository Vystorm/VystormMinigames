package at.esoren.vystormminigames.spleef;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

import Vystorm.vystorm_core._coreMethods.eventRegulator.EventStageTesting;
import at.esoren.vystormminigames.course.Course;
import at.esoren.vystormminigames.course.Vec;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.UUID;
import org.bukkit.Material;
import org.bukkit.World;
import org.bukkit.block.Block;
import org.bukkit.block.BlockFace;
import org.bukkit.entity.Player;
import org.bukkit.event.block.Action;
import org.bukkit.event.player.PlayerInteractEvent;
import org.junit.jupiter.api.Test;

class JoinSignsTest {
    static final JoinSigns.Texts KEYS = (key, args) -> key + (args.length == 0 ? "" : Arrays.toString(args));

    @Test void lines_perState() {
        Course arena = SpleefRoundsTest.arena();
        assertArrayEquals(new String[]{"spleef.sign.title", "Pit", "spleef.sign.queue[n, 1, min, 2]", "spleef.sign.join"},
                JoinSigns.lines(arena, SpleefRounds.State.WAITING, 1, 0, KEYS));
        assertEquals("spleef.sign.running[n, 3, queue, 2]", JoinSigns.lines(arena, SpleefRounds.State.RUNNING, 2, 3, KEYS)[2]);
        arena.state(Course.State.CLOSED);
        assertEquals("spleef.sign.closed", JoinSigns.lines(arena, SpleefRounds.State.WAITING, 0, 0, KEYS)[3]);
    }

    @Test void aRightClickOnARegisteredSign_joins_andOpensNoEditor_otherBlocksAndTheSwitchOffDoNothing() {
        Course arena = SpleefRoundsTest.arena();
        arena.signs(List.of(new Vec(-3, 64, 2)));
        boolean[] on = {true};
        List<String> joined = new ArrayList<>();
        JoinSigns signs = new JoinSigns(EventStageTesting.plugin("VystormMinigames"), null, () -> List.of(arena), () -> on[0], KEYS,
                (p, c) -> joined.add(c.id()));
        EventStageTesting stages = EventStageTesting.detached();
        signs.register(stages.stages());
        World world = mock(World.class);
        when(world.getName()).thenReturn("world");
        Player player = mock(Player.class);
        when(player.getUniqueId()).thenReturn(UUID.randomUUID());
        stages.fire(new PlayerInteractEvent(player, Action.RIGHT_CLICK_BLOCK, null, block(world, -3, 64, 2), BlockFace.NORTH));
        assertTrue(joined.isEmpty());
        when(player.hasPermission("vystormminigames.play")).thenReturn(true);
        PlayerInteractEvent click = stages.fire(new PlayerInteractEvent(player, Action.RIGHT_CLICK_BLOCK, null, block(world, -3, 64, 2), BlockFace.NORTH));
        assertEquals(List.of("pit"), joined);
        assertTrue(click.isCancelled(), "no sign editor");
        stages.fire(new PlayerInteractEvent(player, Action.RIGHT_CLICK_BLOCK, null, block(world, -3, 64, 3), BlockFace.NORTH));
        assertEquals(List.of("pit"), joined, "another block");
        on[0] = false;
        stages.fire(new PlayerInteractEvent(player, Action.RIGHT_CLICK_BLOCK, null, block(world, -3, 64, 2), BlockFace.NORTH));
        assertEquals(List.of("pit"), joined, "switched off");
    }

    static Block block(World world, int x, int y, int z) {
        Block b = mock(Block.class);
        when(b.getWorld()).thenReturn(world);
        when(b.getX()).thenReturn(x);
        when(b.getY()).thenReturn(y);
        when(b.getZ()).thenReturn(z);
        when(b.getType()).thenReturn(Material.OAK_SIGN);
        org.bukkit.block.Sign sign = mock(org.bukkit.block.Sign.class);
        when(b.getState()).thenReturn(sign);
        return b;
    }

    @Test void arenaTool_takesTheFloorMaterialsThatExist() {
        assertEquals(List.of(Material.SNOW_BLOCK, Material.WHITE_WOOL), ArenaTool.materials(List.of("SNOW_BLOCK", "white_wool", "NO_SUCH_BLOCK", "SNOW_BLOCK")));
        org.bukkit.inventory.meta.ItemMeta meta = mock(org.bukkit.inventory.meta.ItemMeta.class);
        org.bukkit.inventory.meta.components.ToolComponent tool = mock(org.bukkit.inventory.meta.components.ToolComponent.class);
        when(meta.getTool()).thenReturn(tool);
        assertTrue(ArenaTool.applyRule(meta, List.of(Material.SNOW_BLOCK)));
        verify(tool).addRule(List.of(Material.SNOW_BLOCK), ArenaTool.SPEED, Boolean.TRUE);
        verify(meta).setTool(tool);
        assertFalse(ArenaTool.applyRule(meta, List.of()), "nothing to break fast");
        when(meta.getTool()).thenThrow(new UnsupportedOperationException("old server"));
        assertFalse(ArenaTool.applyRule(meta, List.of(Material.SNOW_BLOCK)), "a server without the rule API: the plain shovel");
    }
}
