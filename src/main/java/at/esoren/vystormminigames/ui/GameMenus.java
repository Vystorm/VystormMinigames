package at.esoren.vystormminigames.ui;

import Vystorm.vystorm_core.API;
import Vystorm.vystorm_core._uiMethods.autoGui.GuiCallbacks;
import Vystorm.vystorm_core._uiMethods.menu.MenuCategory;
import Vystorm.vystorm_core.panel.Panels;
import at.esoren.vystormminigames.Feature;
import at.esoren.vystormminigames.course.Course;
import at.esoren.vystormminigames.platform.GameServer;
import java.io.IOException;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import org.bukkit.Material;
import org.bukkit.entity.Player;
import org.bukkit.event.inventory.InventoryClickEvent;
import org.bukkit.event.inventory.InventoryCloseEvent;
import org.bukkit.event.inventory.InventoryDragEvent;
import org.bukkit.inventory.Inventory;
import org.bukkit.inventory.ItemStack;

/** Opens panels, chest fallbacks and kit editors. Server thread only.
 * Internal, not API.
 */
public final class GameMenus {
    private Panels panels;
    private PlayerMenu playerMenu;
    private AdminForms forms;
    private CourseMenu courseMenu;
    private CourseChest courseChest;
    private final GameServer server;
    private final Host host;

    public GameMenus(GameServer server) {
        this.server = server;
        this.host = server.host();
        panels = server.core().gui().panels().of(server.plugin());
        playerMenu = new PlayerMenu(host);
        forms = new AdminForms(host, server.core(), server.plugin());
        panels.register(PlayerMenu.PANEL, playerMenu.spec(server.lang().ref("menu.title")));
        courseMenu = new CourseMenu(host);
        courseChest = new CourseChest(host);
        panels.register(CourseMenu.PANEL, courseMenu.spec(server.lang().ref("course.menu-title")));
        try {
            server.core().gui().registerMenu(server.plugin(), "games", server.lang().ref("menu.title"), Material.SLIME_BALL,
                    p -> Feature.MENU_TILE.on() && Feature.anyMode() && p.hasPermission(Host.PLAY), this::openPlayerMenu,
                    MenuCategory.COMMUNITY.group(), server.lang().ref("menu.desc"));
        } catch (RuntimeException failure) { server.plugin().getLogger().warning("Main menu tile not registered: " + failure); }
    }

    public void refresh() {
        panels.refreshAll(PlayerMenu.PANEL);
        panels.refreshAll(CourseMenu.PANEL);
    }

    public void chatActions(Player player) { playerMenu.chatActions(player); }

    public void openPlayerMenu(Player player) {
        if (player.getGameMode() == org.bukkit.GameMode.SPECTATOR) playerMenu.chat(player);
        else panels.open(player, PlayerMenu.PANEL);
    }

    public void hub(Player p) { server.tasks().command(p, "vmenu"); }

    public void showRanking(Player p, List<String> lines) {
        var body = lines.stream().map(line -> Vystorm.vystorm_core.compat.dialog.DialogBody.plainMessage(
                net.kyori.adventure.text.Component.text(line))).toList();
        Runnable back = () -> openPlayerMenu(p);
        server.core().dialogs().open(server.plugin(), p, new Vystorm.vystorm_core.compat.dialog.DialogRequest(
                net.kyori.adventure.text.Component.text(host.text(p, "qol.boards")), body, List.of(), List.of(),
                viewer -> viewer.hasPermission(Host.PLAY) && host.on(Feature.LEADERBOARDS), back, host.text(p, "qol.back"), 1));
    }

    public void confirm(Player p, String title, String detail, Runnable accept, Runnable cancel) {
        server.core().dialogs().confirm(server.plugin(), p, title, detail, accept, cancel, viewer -> viewer.hasPermission(Host.ADMIN));
    }

    public void createForm(Player p) { forms.create(p); }
    public void openGateForm(Player p, Course course) { forms.gate(p, course); }
    public void openEntries(Player p, Course course, String field) { forms.entries(p, course, field); }

    public void openCourseMenu(Player player, Course course) {
        courseMenu.opening(player, course.id());
        panels.open(player, CourseMenu.PANEL, course.id());
    }

    /** The course menu for admins without screens: a chest in screen order, paged; each click refills it. */
    public void openCourseChest(Player player, Course course) {
        int[] page = {0};
        List<CourseChest.Item> shown = new ArrayList<>();
        String courseId = course.id();
        Inventory[] inventory = new Inventory[1];
        Runnable fill = () -> {
            Optional<Course> current = host.courses().editable(courseId);
            inventory[0].clear();
            shown.clear();
            if (current.isEmpty()) { player.closeInventory(); host.say(player, "course.unknown"); return; }
            List<CourseChest.Item> all = courseChest.items(player, current.get());
            int pages = CourseChest.pages(all);
            page[0] = Math.max(0, Math.min(page[0], pages - 1));
            shown.addAll(CourseChest.page(all, page[0]));
            for (int slot = 0; slot < shown.size(); slot++) inventory[0].setItem(slot, chestItem(shown.get(slot)));
            if (page[0] > 0) inventory[0].setItem(45, menuItem(Material.ARROW, server.lang().plain(player, "course.chest.previous"), List.of()));
            if (pages > 1) inventory[0].setItem(49, menuItem(Material.PAPER, server.lang().plain(player, "course.chest.page", "page", page[0] + 1, "pages", pages), List.of()));
            if (page[0] + 1 < pages) inventory[0].setItem(53, menuItem(Material.ARROW, server.lang().plain(player, "course.chest.next"), List.of()));
        };
        inventory[0] = server.core().gui().createInventory(server.plugin(), null, player.getUniqueId(), 54, course.mode() == at.esoren.vystormminigames.course.Mode.SPLEEF
                ? server.lang().plain(player, "spleef.menu.title", "arena", course.name()) : course.mode() == at.esoren.vystormminigames.course.Mode.ICEBALL
                ? server.lang().plain(player, "iceball.menu.title", "arena", course.name()) : server.lang().plain(player, "course.title", "course", course.name()),
                new GuiCallbacks() {
                    @Override public void click(InventoryClickEvent event) {
                        event.setCancelled(true);
                        int slot = event.getRawSlot(); // raw slots below the chest size are the chest's own
                        if (slot == 45 || slot == 53) { page[0] += slot == 45 ? -1 : 1; server.threads().playerLater(player, 1, fill); return; }
                        if (slot < 0 || slot >= shown.size()) return;
                        CourseChest.Item item = shown.get(slot);
                        if (item.handler() == null) return;
                        CourseChest.Click click = switch (event.getClick()) {
                            case RIGHT -> CourseChest.Click.RIGHT;
                            case SHIFT_LEFT -> CourseChest.Click.SHIFT_LEFT;
                            case SHIFT_RIGHT -> CourseChest.Click.SHIFT_RIGHT;
                            case LEFT -> CourseChest.Click.LEFT;
                            default -> null;   // number keys, drops, double clicks: nothing
                        };
                        if (click == null) return;
                        server.threads().playerLater(player, 1, () -> {
                            if (!player.isOnline() || !player.hasPermission(Host.ADMIN) || host.courses().get(courseId).orElse(null) != course) return;
                            CourseChest.Outcome outcome = item.handler().click(player, click);
                            if (!outcome.close()) { fill.run(); return; }
                            player.closeInventory();
                            if (outcome.next() != null) outcome.next().accept(player);
                        });
                    }
                    @Override public void drag(InventoryDragEvent event) { event.setCancelled(true); }
                    @Override public void close(InventoryCloseEvent event) { courseChest.closed(player); }
                });
        fill.run();
        player.openInventory(inventory[0]);
    }

    private static ItemStack chestItem(CourseChest.Item item) {
        Material material = switch (item.icon()) {
            case SECTION -> Material.BOOK;
            case ON -> Material.LIME_DYE;
            case OFF -> Material.GRAY_DYE;
            case CHOICE -> Material.COMPARATOR;
            case NUMBER -> Material.CLOCK;
            case TEXT -> Material.WRITABLE_BOOK;
            case KIT -> Material.CHEST;
            case EFFECTS -> Material.POTION;
            case GATE -> Material.OAK_FENCE_GATE;
            case BOOST -> Material.FIREWORK_ROCKET;
            case CHECK -> Material.SPYGLASS;
            case TEST -> Material.SLIME_BALL;
            case OPEN -> Material.LIME_CONCRETE;
            case CLOSE -> Material.RED_CONCRETE;
            case DANGER -> Material.BARRIER;
            case NOTE -> Material.PAPER;
        };
        return menuItem(material, item.name(), item.lore());
    }

    /** The player menu for players without screens: a chest, one item per open course; a click plays it. */
    public void openPlayerChest(Player player, List<PlayerMenu.Entry> entries) {
        playerChest(player, PlayerMenu.View.PLAY, entries, 0);
    }

    private void playerChest(Player p, PlayerMenu.View view, List<PlayerMenu.Entry> entries, int requestedPage) {
        int page = Math.clamp(requestedPage, 0, CourseChest.pages(entries) - 1);
        if (!playerMenu.accessible(p, view)) return;
        Map<Integer, Runnable> clicks = new HashMap<>();
        Inventory inventory = server.core().gui().createInventory(server.plugin(), null, p.getUniqueId(), 54, host.text(p, "menu.title"), new GuiCallbacks() {
            @Override public void click(InventoryClickEvent event) {
                event.setCancelled(true);
                Runnable action = clicks.get(event.getRawSlot());
                if (action != null) host.nextTick(p, () -> {
                    if (p.isOnline() && server.core().compat().inventory().top(p.getOpenInventory()) == event.getInventory()) {
                        p.closeInventory();
                        action.run();
                    }
                });
            }
            @Override public void drag(InventoryDragEvent event) { event.setCancelled(true); }
            @Override public void close(InventoryCloseEvent event) {}
        });
        int slot = 0;
        for (PlayerMenu.Entry entry : CourseChest.page(entries, page)) {
            Material icon = switch (entry.mode()) {
                case ELYTRA -> Material.ELYTRA;
                case SPLEEF -> Material.DIAMOND_SHOVEL;
                case ICEBALL -> Material.SNOWBALL;
                case MINECART -> Material.MINECART;
                default -> Material.SLIME_BALL;
            };
            inventory.setItem(slot, menuItem(icon, entry.name(), entry.lore()));
            clicks.put(slot++, () -> playerMenu.select(p, view, entry.courseId()));
        }
        if (entries.isEmpty()) inventory.setItem(4, menuItem(Material.PAPER, host.text(p, "menu.empty"), List.of()));
        int pages = CourseChest.pages(entries);
        inventory.setItem(49, menuItem(Material.PAPER, host.text(p, "course.chest.page", "page", page + 1, "pages", pages), List.of()));
        java.util.function.BiConsumer<Integer, String> label = (index, key) ->
                inventory.setItem(index, menuItem(Material.BOOK, host.text(p, key), List.of()));
        if (page > 0) {
            label.accept(45, "course.chest.previous");
            clicks.put(45, () -> playerChest(p, view, playerMenu.entries(p, view), page - 1));
        }
        if (page + 1 < pages) {
            label.accept(53, "course.chest.next");
            clicks.put(53, () -> playerChest(p, view, playerMenu.entries(p, view), page + 1));
        }
        for (PlayerMenu.View tab : PlayerMenu.View.values()) {
            if (tab == view || !playerMenu.accessible(p, tab)) continue;
            int index = 46 + tab.ordinal();
            label.accept(index, "qol." + tab.name().toLowerCase(Locale.ROOT));
            clicks.put(index, () -> playerChest(p, tab, playerMenu.entries(p, tab), 0));
        }
        label.accept(52, "qol.back-hub");
        clicks.put(52, () -> hub(p));
        if (view == PlayerMenu.View.MANAGE) {
            label.accept(50, "qol.create");
            clicks.put(50, () -> createForm(p));
        }
        if (view == PlayerMenu.View.PLAY) {
            int index = 50;
            for (var action : playerMenu.actions(p)) {
                label.accept(index, "qol." + action.key());
                clicks.put(index++, () -> playerMenu.action(p, action));
            }
        }
        p.openInventory(inventory);
    }

    @SuppressWarnings("deprecation") // the String name and lore setters are the ones Spigot, Paper and Purpur share
    private static ItemStack menuItem(Material material, String name, List<String> lore) {
        ItemStack item = new ItemStack(material);
        org.bukkit.inventory.meta.ItemMeta meta = item.getItemMeta();
        if (meta != null) {
            meta.setDisplayName(org.bukkit.ChatColor.WHITE + name);
            List<String> lines = new ArrayList<>();
            for (String line : lore) lines.add(org.bukkit.ChatColor.GRAY + line);
            meta.setLore(lines);
            item.setItemMeta(meta);
        }
        return item;
    }

    public boolean giveWand(Player player) {
        var inv = player.getInventory();
        for (int i = 0; i < inv.getStorageContents().length; i++) {
            if (!SetupWand.isWand(inv.getItem(i))) continue;
            if (i < 9) inv.setHeldItemSlot(i);
            return true;
        }
        if (SetupWand.isWand(inv.getItemInOffHand())) return true;
        return inv.firstEmpty() >= 0 && inv.addItem(SetupWand.wand(server.lang().plain(player, "wand.name"))).isEmpty();
    }

    /** Staff edit copies and explicitly save against the kit they opened. */
    public void openKitEditor(Player player, Course course) {
        List<Map<String, Object>> original = course.rules().kit();
        Inventory inventory = server.core().gui().createInventory(server.plugin(), null, player.getUniqueId(), 45, server.lang().plain(player, "course.kit-title", "course", course.name()),
                new at.esoren.vystormminigames.ui.KitEditor(server.core().compat().inventory(), player,
                        () -> host.courses().editable(course.id()).orElse(null) == course && original.equals(course.rules().kit()),
                        editor -> saveKit(player, course.id(), editor), () -> host.say(player, "kit-conflict"), task -> host.nextTick(player, task)));
        int slot = 0;
        for (Map<String, Object> map : original) {
            if (slot >= 36) { host.say(player, "kit-too-large"); return; }
            try { inventory.setItem(slot, ItemStack.deserialize(map)); slot++; }
            catch (RuntimeException unreadable) {
                server.plugin().getLogger().warning("Unreadable kit item " + slot + " in " + course.id() + ": " + unreadable);
                host.say(player, "save-failed");
                return;
            }
        }
        inventory.setItem(36, menuItem(Material.LIME_DYE, host.text(player, "kit-save"), List.of()));
        inventory.setItem(44, menuItem(Material.BARRIER, host.text(player, "kit-discard"), List.of()));
        player.openInventory(inventory);
    }

    private void saveKit(Player player, String courseId, Inventory inventory) {
        List<Map<String, Object>> kit = new ArrayList<>();
        for (int i = 0; i < 36; i++) {
            ItemStack item = inventory.getItem(i);
            if (item != null && !item.getType().isAir()) kit.add(item.serialize());
        }
        try {
            boolean layout = host.courses().update(courseId, c -> c.rules(c.rules().with("kit", kit)));
            host.say(player, "course.kit-saved", "n", kit.size());
            if (layout) host.say(player, "course.layout-changed", "version", host.courses().get(courseId).map(Course::layoutVersion).orElse(0));
        } catch (IOException | RuntimeException failure) {
            host.say(player, "save-failed");
            server.plugin().getLogger().warning("Saving the kit of " + courseId + " failed: " + failure);
        }
    }
}
