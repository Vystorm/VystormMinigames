package at.esoren.vystormminigames.ui;

import Vystorm.vystorm_core.compat.InventoryCompatInterface;
import Vystorm.vystorm_core._uiMethods.autoGui.GuiCallbacks;
import java.util.function.BooleanSupplier;
import java.util.function.Consumer;
import org.bukkit.entity.Player;
import org.bukkit.event.inventory.InventoryClickEvent;
import org.bukkit.event.inventory.InventoryCloseEvent;
import org.bukkit.event.inventory.InventoryDragEvent;
import org.bukkit.inventory.Inventory;

/** All transfers are cancelled. Only copies in the upper inventory can change. */
public final class KitEditor implements GuiCallbacks {
    public static final int CAPACITY = 36, SAVE = 36, DISCARD = 44;
    private final InventoryCompatInterface inventory;
    private final Player owner;
    private final BooleanSupplier current;
    private final Consumer<Inventory> save;
    private final Runnable conflict;
    private final Consumer<Runnable> nextTick;

    public KitEditor(InventoryCompatInterface inventory, Player owner,
            BooleanSupplier current, Consumer<Inventory> save, Runnable conflict, Consumer<Runnable> nextTick) {
        this.inventory = inventory;
        this.owner = owner;
        this.current = current;
        this.save = save;
        this.conflict = conflict;
        this.nextTick = nextTick;
    }

    @Override public void click(InventoryClickEvent event) {
        event.setCancelled(true);
        if (!event.getWhoClicked().equals(owner) || !owner.hasPermission(Host.ADMIN)) return;
        int slot = event.getRawSlot();
        Inventory editor = inventory.top(event.getView());
        if (slot == DISCARD || slot == SAVE) {
            nextTick.accept(() -> {
                if (inventory.top(owner.getOpenInventory()) != editor) return;
                if (slot == SAVE && owner.hasPermission(Host.ADMIN)) {
                    if (current.getAsBoolean()) save.accept(editor);
                    else conflict.run();
                }
                owner.closeInventory();
            });
        } else if (slot >= 0 && slot < CAPACITY) {
            editor.setItem(slot, null);
        } else if (event.getClickedInventory() == owner.getInventory() && event.getCurrentItem() != null) {
            for (int i = 0; i < CAPACITY; i++) if (editor.getItem(i) == null) {
                editor.setItem(i, event.getCurrentItem().clone());
                break;
            }
        }
    }

    @Override public void drag(InventoryDragEvent event) { event.setCancelled(true); }
    @Override public void close(InventoryCloseEvent event) {}
}
