package at.esoren.vystormminigames.rules;

import at.esoren.vystormminigames.course.ElytraSettings;
import at.esoren.vystormminigames.course.Rules;
import java.util.Locale;
import java.util.Optional;
import java.util.UUID;
import java.util.function.Function;

/**
 * Pure decisions for runners on elytra courses; everyone else (and parkour runners, except for rockets) is allowed.
 * Materials by Bukkit name, so 26.x items (wind charges, spears) need no 26.x classes.
 */
public final class ElytraGuard {
    private final Function<UUID, Optional<ElytraSettings>> elytraOf;
    private final Function<UUID, Optional<Rules>> rulesOf;

    /**
     * @param elytraOf the elytra settings of a runner on an elytra course (empty for everyone else)
     * @param rulesOf  the rules of any runner (empty for non-runners)
     */
    public ElytraGuard(Function<UUID, Optional<ElytraSettings>> elytraOf, Function<UUID, Optional<Rules>> rulesOf) {
        this.elytraOf = elytraOf;
        this.rulesOf = rulesOf;
    }

    private Optional<ElytraSettings> elytra(UUID player) { return player == null ? Optional.empty() : elytraOf.apply(player); }

    public boolean elytraRunner(UUID player) { return elytra(player).isPresent(); }

    /** A rocket used by or attached to a runner: elytra courses by their fireworks mode, parkour by its rule. */
    public boolean firework(UUID player, boolean courseRocket) {
        Optional<ElytraSettings> e = elytra(player);
        if (e.isPresent()) return switch (e.get().fireworks()) {
            case FORBIDDEN -> false;
            case ALLOWED -> true;
            case COURSE -> courseRocket;
        };
        return player == null || rulesOf.apply(player).map(Rules::fireworks).orElse(true);
    }

    /**
     * Using an item that moves its user: wind charges, maces, spears (26.x lunge) need "movement items", a Riptide
     * trident needs the riptide rule. Anything else is allowed here.
     */
    public boolean movementItem(UUID player, String material, boolean riptideTrident) {
        Optional<ElytraSettings> e = elytra(player);
        if (e.isEmpty()) return true;
        if (riptideTrident) return rulesOf.apply(player).map(Rules::riptide).orElse(false);
        return !movesItsUser(material) || e.get().movementItems();
    }

    static boolean movesItsUser(String material) {
        String m = material == null ? "" : material.toUpperCase(Locale.ROOT);
        return m.equals("WIND_CHARGE") || m.equals("MACE") || m.endsWith("_SPEAR");
    }

    /** A wind charge shot by a runner. */
    public boolean windCharge(UUID shooter) { return elytra(shooter).map(ElytraSettings::movementItems).orElse(true); }

    /** A hit on an entity by a runner (the mace's wind burst comes from hits). */
    public boolean entityHit(UUID attacker) { return elytra(attacker).map(ElytraSettings::movementItems).orElse(true); }

    /** Knockback on a runner from anything else. */
    public boolean knockback(UUID victim) { return elytra(victim).map(ElytraSettings::foreignPushes).orElse(true); }

    /** A velocity change of a runner: our own boosts and launches always, anything else only with "foreign pushes". */
    public boolean velocity(UUID player, boolean ours) { return ours || elytra(player).map(ElytraSettings::foreignPushes).orElse(true); }

    /** Whether a glide that is about to end is kept: only for elytra runners, only in the air. */
    public boolean keepGliding(UUID player, boolean inAir) { return inAir && elytraRunner(player); }
}
