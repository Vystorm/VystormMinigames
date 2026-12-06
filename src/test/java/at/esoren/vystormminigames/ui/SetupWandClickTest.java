package at.esoren.vystormminigames.ui;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

import Vystorm.vystorm_core._coreMethods.eventRegulator.EventStage;
import Vystorm.vystorm_core._coreMethods.eventRegulator.EventStageTesting;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import org.bukkit.Location;
import org.bukkit.Material;
import org.bukkit.World;
import org.bukkit.block.Block;
import org.bukkit.block.BlockFace;
import org.bukkit.entity.Player;
import org.bukkit.event.block.Action;
import org.bukkit.event.player.PlayerInteractEvent;
import org.bukkit.inventory.EquipmentSlot;
import org.bukkit.inventory.ItemStack;
import org.bukkit.inventory.meta.ItemMeta;
import org.bukkit.persistence.PersistentDataContainer;
import org.bukkit.persistence.PersistentDataType;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

/**
 * Wand clicks and Core screens: a click that presses a screen button and closes the screen reaches the wand as a
 * cancelled interact (Core's screen guard stops it at PROTECT). Seen in the client: "Apply" in the course menu also set
 * corner 1. Air clicks arrive cancelled from the start and must still set a corner.
 */
class SetupWandClickTest {
    final SetupWand wand = new SetupWand();
    @Test void switchingCoursesRequiresTwoNewCorners() {
        SetupWand tool = new SetupWand();
        java.util.UUID editor = java.util.UUID.randomUUID();
        tool.edit(editor, "a");
        tool.corner(editor, 1, "world", at.esoren.vystormminigames.course.Vec.ZERO);
        tool.corner(editor, 2, "world", new at.esoren.vystormminigames.course.Vec(5, 5, 5));
        assertTrue(tool.corners(editor).isPresent());
        tool.edit(editor, "b");
        tool.corner(editor, 2, "world", new at.esoren.vystormminigames.course.Vec(9, 9, 9));
        assertTrue(tool.corners(editor).isEmpty());
    }

    final EventStageTesting stages = EventStageTesting.detached();
    final List<String> told = new ArrayList<>();
    final UUID id = UUID.randomUUID();
    Player player;
    ItemStack wandItem;
    boolean screenGuard;

    @BeforeEach void setUp() {
        player = mock(Player.class);
        when(player.getUniqueId()).thenReturn(id);
        when(player.hasPermission(anyString())).thenReturn(true);
        World world = mock(World.class);
        when(world.getName()).thenReturn("world");
        Block feet = mock(Block.class);
        when(feet.getLocation()).thenReturn(new Location(world, 1, 64, 2));
        Location at = mock(Location.class);
        when(at.getBlock()).thenReturn(feet);
        when(player.getLocation()).thenReturn(at);
        wandItem = mock(ItemStack.class);
        when(wandItem.getType()).thenReturn(Material.BLAZE_ROD);
        when(wandItem.hasItemMeta()).thenReturn(true);
        ItemMeta meta = mock(ItemMeta.class);
        PersistentDataContainer pdc = mock(PersistentDataContainer.class);
        when(pdc.has(SetupWand.WAND, PersistentDataType.BYTE)).thenReturn(true);
        when(meta.getPersistentDataContainer()).thenReturn(pdc);
        when(wandItem.getItemMeta()).thenReturn(meta);
        // Core's ScreenWorldGuard: a click while a screen is open or just closed is cancelled at PROTECT
        stages.handle(EventStageTesting.plugin("vystorm_core"), PlayerInteractEvent.class, EventStage.PROTECT, true, e -> {
            if (screenGuard) e.setCancelled(true);
        });
        wand.register(EventStageTesting.plugin("VystormMinigames"), stages.stages(), Host.ADMIN, (p, args) -> told.add("corner " + args[0] + ": " + args[1]));
    }

    PlayerInteractEvent click(Action action) {
        return stages.fire(new PlayerInteractEvent(player, action, wandItem, null, BlockFace.SELF, EquipmentSlot.HAND));
    }

    @Test void anAirClick_setsTheCornerAtTheFeet_althoughItArrivesCancelled() {
        click(Action.LEFT_CLICK_AIR);
        assertEquals(List.of("corner 1: 1 64 2"), told);
        click(Action.RIGHT_CLICK_AIR);
        assertEquals(List.of("corner 1: 1 64 2", "corner 2: 1 64 2"), told);
        assertTrue(wand.corners(id).isPresent());
    }

    @Test void aClickThatCoreStoppedForAScreen_setsNoCorner() {
        screenGuard = true;
        click(Action.LEFT_CLICK_AIR);
        click(Action.RIGHT_CLICK_AIR);
        assertEquals(List.of(), told, "the click pressed a screen button; the wand must not see it");
        assertTrue(wand.corners(id).isEmpty());
    }
}
