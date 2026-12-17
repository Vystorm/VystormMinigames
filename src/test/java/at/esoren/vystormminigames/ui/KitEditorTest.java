package at.esoren.vystormminigames.ui;

import static org.mockito.Mockito.*;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.function.Consumer;
import org.bukkit.entity.Player;
import org.bukkit.event.inventory.InventoryClickEvent;
import org.bukkit.event.inventory.InventoryDragEvent;
import org.bukkit.inventory.Inventory;
import org.bukkit.inventory.InventoryView;
import org.bukkit.inventory.ItemStack;
import org.bukkit.inventory.PlayerInventory;
import org.junit.jupiter.api.Test;

class KitEditorTest {
    @Test void copiesItemsAndRequiresAnExplicitConflictFreeSave() {
        Player player = mock(Player.class);
        Inventory top = mock(Inventory.class);
        PlayerInventory bag = mock(PlayerInventory.class);
        InventoryView view = mock(InventoryView.class);
        InventoryClickEvent click = mock(InventoryClickEvent.class);
        ItemStack original = mock(ItemStack.class), copy = mock(ItemStack.class);
        when(original.clone()).thenReturn(copy);
        when(player.hasPermission(Host.ADMIN)).thenReturn(true);
        when(player.getOpenInventory()).thenReturn(view);
        when(player.getInventory()).thenReturn(bag);
        when(view.getTopInventory()).thenReturn(top);
        when(click.getView()).thenReturn(view);
        when(click.getWhoClicked()).thenReturn(player);
        when(click.getClickedInventory()).thenReturn(bag);
        when(click.getCurrentItem()).thenReturn(original);
        when(click.getRawSlot()).thenReturn(46, KitEditor.DISCARD, KitEditor.SAVE, KitEditor.SAVE);
        AtomicBoolean current = new AtomicBoolean(false);
        @SuppressWarnings("unchecked") Consumer<Inventory> save = mock(Consumer.class);
        Runnable conflict = mock(Runnable.class);
        KitEditor editor = new KitEditor(Vystorm.vystorm_core.compat.InventoryCompatInterface.DEFAULT,
                player, current::get, save, conflict, Runnable::run);
        editor.click(click);
        verify(click).setCancelled(true);
        verify(top).setItem(0, copy);
        verifyNoInteractions(bag);
        editor.click(click);
        verifyNoInteractions(save, conflict);
        editor.click(click);
        verify(conflict).run();
        verifyNoInteractions(save);
        current.set(true);
        editor.click(click);
        verify(save).accept(top);
        InventoryDragEvent drag = mock(InventoryDragEvent.class);
        editor.drag(drag);
        verify(drag).setCancelled(true);
    }
}
