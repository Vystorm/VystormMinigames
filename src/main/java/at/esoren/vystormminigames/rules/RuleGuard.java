package at.esoren.vystormminigames.rules;

import at.esoren.vystormminigames.course.Rules;
import java.util.Locale;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import java.util.function.Function;

/**
 * Pure rule decisions for players in a run; everyone else is always allowed. Causes and materials are passed by name
 * (Bukkit enum names), so this class has no Bukkit types and is tested without a server.
 */
public final class RuleGuard {
    /** Our own command: leaving and resetting must always work. */
    static final Set<String> ALWAYS_ALLOWED_COMMANDS = Set.of("games");
    /** Effect causes that come from the course kit (a potion or food the admin put in it). */
    static final Set<String> KIT_EFFECT_CAUSES = Set.of("POTION_DRINK", "FOOD");
    /** Teleports that are part of play only when pearls are allowed. */
    static final Set<String> PEARL_TELEPORTS = Set.of("ENDER_PEARL", "CHORUS_FRUIT", "CONSUMABLE_EFFECT");

    private final Function<UUID, Optional<Rules>> rulesOfRunner;

    private final java.util.function.Predicate<UUID> elytraRunner;

    public RuleGuard(Function<UUID, Optional<Rules>> rulesOfRunner) { this(rulesOfRunner, player -> false); }

    /** @param elytraRunner runners on elytra courses: their rockets are judged by {@link ElytraGuard} instead */
    public RuleGuard(Function<UUID, Optional<Rules>> rulesOfRunner, java.util.function.Predicate<UUID> elytraRunner) {
        this.rulesOfRunner = rulesOfRunner;
        this.elytraRunner = elytraRunner;
    }

    private Optional<Rules> rules(UUID player) { return player == null ? Optional.empty() : rulesOfRunner.apply(player); }

    public boolean runner(UUID player) { return rules(player).isPresent(); }

    /** The rules the player runs under; empty for everyone not in a run. */
    public Optional<Rules> rulesOf(UUID player) { return rules(player); }

    /** Starting to glide (the glide toggle, whatever item makes it possible). */
    public boolean glide(UUID player) { return rules(player).map(Rules::elytra).orElse(true); }

    /** Using a firework rocket (either hand) or a rocket attached to the player. */
    public boolean firework(UUID player) { return player != null && elytraRunner.test(player) || rules(player).map(Rules::fireworks).orElse(true); }

    /**
     * An effect being added or changed, or effects being cleared by milk. Our own (fixed course effects) are always
     * allowed; milk is refused; potions and food from the kit are allowed; everything else (beacons, conduits, splash
     * and lingering potions, tipped arrows, totems, mobs, commands, other plugins) is refused.
     */
    public boolean effect(UUID player, String cause, boolean ours) {
        Optional<Rules> rules = rules(player);
        if (rules.isEmpty() || ours) return true;
        String c = cause == null ? "" : cause.toUpperCase(Locale.ROOT);
        if (c.equals("MILK")) return false;
        return KIT_EFFECT_CAUSES.contains(c);
    }

    /**
     * A course effect that was just removed (expired, cleared by a command or another plugin) is given again: only on a
     * course with fixed effects, only effects of its set, never when we removed it ourselves.
     */
    public boolean reapply(UUID player, String effectKey, boolean ours) {
        Optional<Rules> rules = rules(player);
        return !ours && rules.isPresent() && fixedEffect(rules.get(), effectKey).isPresent();
    }

    /** The course's fixed effect of this type ({@code minecraft:speed} or {@code speed}), if the course gives one. */
    public static Optional<java.util.Map<String, Object>> fixedEffect(Rules rules, String effectKey) {
        if (rules == null || rules.effects() != Rules.Effects.FIXED || effectKey == null) return Optional.empty();
        String wanted = bareKey(effectKey);
        for (java.util.Map<String, Object> map : rules.fixedEffects())
            if (bareKey(String.valueOf(map.get("effect"))).equals(wanted)) return Optional.of(map);
        return Optional.empty();
    }

    private static String bareKey(String key) {
        String k = key.toLowerCase(Locale.ROOT);
        return k.startsWith("minecraft:") ? k.substring("minecraft:".length()) : k;
    }

    /** Pearl and chorus teleports only when the course allows pearls; other teleports are judged by the run engine. */
    public boolean teleport(UUID player, String cause) {
        Optional<Rules> rules = rules(player);
        if (rules.isEmpty()) return true;
        return !PEARL_TELEPORTS.contains(cause == null ? "" : cause.toUpperCase(Locale.ROOT)) || rules.get().pearls();
    }

    /** Damage by cause: off, fall only, or all. */
    public boolean damage(UUID player, String cause) {
        Optional<Rules> rules = rules(player);
        if (rules.isEmpty()) return true;
        return switch (rules.get().damage()) {
            case OFF -> false;
            case FALL_ONLY -> "FALL".equalsIgnoreCase(cause);
            case ON -> true;
        };
    }

    /** A hit between two players: every runner involved must be on a course that allows PvP. */
    public boolean pvp(UUID attacker, UUID victim) {
        return rules(attacker).map(Rules::pvp).orElse(true) && rules(victim).map(Rules::pvp).orElse(true);
    }

    /** Getting into a vehicle or onto a mount: never during a run. */
    public boolean mount(UUID player) { return !runner(player); }

    /** A command (label without slash, namespace and alias already resolved): our own command and the allow list. */
    public boolean command(UUID player, String resolvedLabel) {
        Optional<Rules> rules = rules(player);
        if (rules.isEmpty()) return true;
        String label = resolvedLabel == null ? "" : resolvedLabel.toLowerCase(Locale.ROOT);
        if (ALWAYS_ALLOWED_COMMANDS.contains(label)) return true;
        for (String allowed : rules.get().allowedCommands()) if (allowed.toLowerCase(Locale.ROOT).replaceFirst("^/", "").equals(label)) return true;
        return false;
    }

    /**
     * Using a block: buttons and levers only with "players may use buttons and levers"; pressure plates, doors and the
     * like always; containers, crafting and other item stations never (items must not leave or enter a run).
     */
    public boolean interact(UUID player, String material) {
        Optional<Rules> rules = rules(player);
        if (rules.isEmpty()) return true;
        String m = material == null ? "" : material.toUpperCase(Locale.ROOT);
        if (m.endsWith("_PRESSURE_PLATE")) return true;
        if (m.endsWith("_BUTTON") || m.equals("LEVER")) return rules.get().interactRedstone();
        return !itemStation(m);
    }

    static boolean itemStation(String m) {
        return m.endsWith("CHEST") || m.endsWith("SHULKER_BOX") || m.equals("BARREL") || m.endsWith("FURNACE") || m.equals("SMOKER")
                || m.equals("HOPPER") || m.equals("DISPENSER") || m.equals("DROPPER") || m.equals("CRAFTER") || m.equals("CRAFTING_TABLE")
                || m.endsWith("ANVIL") || m.equals("ENCHANTING_TABLE") || m.equals("BREWING_STAND") || m.equals("GRINDSTONE")
                || m.equals("STONECUTTER") || m.equals("LOOM") || m.equals("CARTOGRAPHY_TABLE") || m.equals("SMITHING_TABLE")
                || m.equals("BEACON") || m.equals("LECTERN") || m.equals("CHISELED_BOOKSHELF") || m.equals("DECORATED_POT")
                || m.equals("JUKEBOX") || m.endsWith("CAMPFIRE") || m.equals("COMPOSTER") || m.equals("FLOWER_POT") || m.startsWith("POTTED_")
                || m.equals("RESPAWN_ANCHOR") || m.endsWith("_BED") || m.equals("VAULT") || m.equals("CAULDRON") || m.endsWith("_CAULDRON");
    }

    /** Dropping, picking up or moving items into anything else: never during a run. */
    public boolean dropOrMove(UUID player) { return !runner(player); }

    /** Flying: never during a run. */
    public boolean flight(UUID player) { return !runner(player); }

    /** A game mode change by someone else: refused during a run (our own happen before and after it). */
    public boolean gameMode(UUID player) { return !runner(player); }
}
