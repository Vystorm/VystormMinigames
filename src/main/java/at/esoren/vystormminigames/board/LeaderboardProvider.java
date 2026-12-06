package at.esoren.vystormminigames.board;

import at.esoren.vystormminigames.api.LeaderboardSource;
import java.util.ArrayList;
import java.util.List;
import java.util.function.BooleanSupplier;
import org.bukkit.plugin.Plugin;
import org.bukkit.plugin.ServicePriority;
import org.bukkit.plugin.ServicesManager;

/**
 * Publishes the leaderboards as the Bukkit service {@link LeaderboardSource} (keys {@code minigames:<course>}, and
 * {@code minigames:<arena>:wins} for the wins of spleef arenas, highest first).
 * Core's published data (API.md 14.6) is for browser pages over HTTP and is off unless the web platform runs, so it
 * does not fit a plugin-to-plugin read; the Bukkit service is the plan's fallback. Bukkit removes the service when
 * this plugin is disabled.
 */
public final class LeaderboardProvider implements LeaderboardSource {
    public static final String PREFIX = "minigames:";
    public static final int MAX_ROWS = 100;

    public static final String WINS = ":wins";

    private final Leaderboards boards;
    private final at.esoren.vystormminigames.spleef.SpleefStats stats;
    private final BooleanSupplier on;

    public LeaderboardProvider(Leaderboards boards, BooleanSupplier on) { this(boards, null, on); }

    /** @param stats the spleef statistics (null: no wins keys) */
    public LeaderboardProvider(Leaderboards boards, at.esoren.vystormminigames.spleef.SpleefStats stats, BooleanSupplier on) {
        this.boards = boards;
        this.stats = stats;
        this.on = on;
    }

    public void register(ServicesManager services, Plugin owner) {
        services.register(LeaderboardSource.class, this, owner, ServicePriority.Normal);
    }

    @Override public List<Row> top(String key, int n) {
        try {
            if (key == null || !key.startsWith(PREFIX) || n <= 0 || !on.getAsBoolean()) return List.of();
            List<Row> rows = new ArrayList<>();
            if (key.endsWith(WINS)) {
                if (stats == null) return List.of();
                String arena = key.substring(PREFIX.length(), key.length() - WINS.length());
                for (at.esoren.vystormminigames.spleef.SpleefStats.Line l : stats.top(arena, Math.min(n, MAX_ROWS)))
                    rows.add(new Row(l.player(), l.name(), l.wins()));
                return List.copyOf(rows);
            }
            for (Leaderboards.Entry e : boards.top(key.substring(PREFIX.length()), Math.min(n, MAX_ROWS)))
                rows.add(new Row(e.player(), e.name() == null ? "" : e.name(), e.millis()));
            return List.copyOf(rows);
        } catch (RuntimeException failure) { return List.of(); }
    }
}
