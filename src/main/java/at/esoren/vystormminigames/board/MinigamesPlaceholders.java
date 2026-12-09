package at.esoren.vystormminigames.board;

import Vystorm.vystorm_core._advancedMethods.placeholderHandler.PlaceholderContext;
import Vystorm.vystorm_core._advancedMethods.placeholderHandler.PlaceholderInterface;
import Vystorm.vystorm_core._advancedMethods.placeholderHandler.PlaceholderNamespace;
import java.util.List;
import java.util.Optional;
import java.util.function.BooleanSupplier;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import org.bukkit.plugin.Plugin;

/**
 * The leaderboards in Core's placeholder registry, namespace {@code minigames}; course ids may contain {@code _} and
 * {@code -}, so the course is everything before the known ending:
 * <pre>
 * %vystorm_minigames_&lt;course&gt;_top_&lt;n&gt;_name%   {minigames:&lt;course&gt;_top_&lt;n&gt;_name}   name on rank n
 * %vystorm_minigames_&lt;course&gt;_top_&lt;n&gt;_time%   {minigames:&lt;course&gt;_top_&lt;n&gt;_time}   time on rank n (m:ss.SSS)
 * %vystorm_minigames_&lt;course&gt;_best%            {minigames:&lt;course&gt;_best}            the viewer's best time
 * %vystorm_minigames_&lt;course&gt;_rank%            {minigames:&lt;course&gt;_rank}            the viewer's rank
 * %vystorm_minigames_&lt;arena&gt;_score_top_&lt;n&gt;_name|score%        best ice-ball score on rank n (all time)
 * %vystorm_minigames_&lt;arena&gt;_score_week_top_&lt;n&gt;_name|score%   the same for this week
 * %vystorm_minigames_&lt;arena&gt;_score%  %vystorm_minigames_&lt;arena&gt;_score_week%   the viewer's best score
 * </pre>
 * Empty for an unknown course, a free rank, a viewer without a time, or while leaderboards are switched off. Async-safe
 * (the leaderboards are synchronized).
 */
public final class MinigamesPlaceholders {
    public static final String NAMESPACE = "minigames";
    static final Pattern TOP = Pattern.compile("(.+)_top_(\\d{1,3})_(name|time)");
    static final Pattern BEST = Pattern.compile("(.+)_best");
    static final Pattern RANK = Pattern.compile("(.+)_rank");
    /** Spleef: {@code <arena>_wins_top_<n>_name|wins} and the viewer's own {@code <arena>_wins}. */
    static final Pattern WINS_TOP = Pattern.compile("(.+)_wins_top_(\\d{1,3})_(name|wins)");
    static final Pattern WINS = Pattern.compile("(.+)_wins");
    /** Ice-ball highscores: {@code <arena>_score[_week]_top_<n>_name|score} and the viewer's own {@code <arena>_score[_week]}. */
    static final Pattern SCORE_TOP = Pattern.compile("(.+?)_score(_week)?_top_(\\d{1,3})_(name|score)");
    static final Pattern SCORE = Pattern.compile("(.+?)_score(_week)?");

    private MinigamesPlaceholders() {}

    public static PlaceholderNamespace register(PlaceholderInterface registry, Plugin owner, Leaderboards boards, BooleanSupplier on) {
        return register(registry, owner, boards, null, on);
    }

    /** With the spleef statistics (null: no wins keys). */
    public static PlaceholderNamespace register(PlaceholderInterface registry, Plugin owner, Leaderboards boards,
                                                at.esoren.vystormminigames.spleef.SpleefStats stats, BooleanSupplier on) {
        return register(registry, owner, boards, stats, null, on);
    }

    /** With the ice-ball highscores (null: no score keys). */
    public static PlaceholderNamespace register(PlaceholderInterface registry, Plugin owner, Leaderboards boards,
                                                at.esoren.vystormminigames.spleef.SpleefStats stats,
                                                at.esoren.vystormminigames.iceball.IceHighscores scores, BooleanSupplier on) {
        PlaceholderNamespace ns = registry.register(owner, NAMESPACE);
        ns.fallback(context -> resolve(context, boards, stats, scores, on), true);
        return ns;
    }

    /** The ice-ball score keys, or null when the key is none of them. */
    static Object scores(PlaceholderContext context, String key, at.esoren.vystormminigames.iceball.IceHighscores scores, BooleanSupplier on) {
        Matcher top = SCORE_TOP.matcher(key);
        if (top.matches()) {
            if (!on.getAsBoolean()) return "";
            int n = Integer.parseInt(top.group(3));
            var list = scores.top(top.group(1), n, top.group(2) != null);
            if (n < 1 || list.size() < n) return "";
            var entry = list.get(n - 1);
            return top.group(4).equals("name") ? entry.name() : String.valueOf(entry.score());
        }
        Matcher own = SCORE.matcher(key);
        if (!own.matches()) return null;
        if (context.viewer() == null) return null;
        if (!on.getAsBoolean()) return "";
        int best = scores.best(own.group(1), context.viewer().getUniqueId(), own.group(2) != null);
        return best == 0 ? "" : String.valueOf(best);
    }

    static Object resolve(PlaceholderContext context, Leaderboards boards, BooleanSupplier on) { return resolve(context, boards, null, on); }

    /** The spleef keys, or null when the key is none of them. */
    static Object wins(PlaceholderContext context, String key, at.esoren.vystormminigames.spleef.SpleefStats stats, BooleanSupplier on) {
        Matcher winsTop = WINS_TOP.matcher(key);
        if (winsTop.matches()) {
            if (!on.getAsBoolean()) return "";
            int n = Integer.parseInt(winsTop.group(2));
            List<at.esoren.vystormminigames.spleef.SpleefStats.Line> list = stats.top(winsTop.group(1), n);
            if (n < 1 || list.size() < n) return "";
            at.esoren.vystormminigames.spleef.SpleefStats.Line line = list.get(n - 1);
            return winsTop.group(3).equals("name") ? line.name() : String.valueOf(line.wins());
        }
        Matcher wins = WINS.matcher(key);
        if (!wins.matches()) return null;
        if (context.viewer() == null) return null;
        if (!on.getAsBoolean()) return "";
        return String.valueOf(stats.of(wins.group(1), context.viewer().getUniqueId()).map(at.esoren.vystormminigames.spleef.SpleefStats.Line::wins).orElse(0));
    }

    /** The whole key: in the percent form the underscores also separate arguments, in the brace form the colons. */
    static String fullKey(PlaceholderContext context) {
        List<String> args = context.arguments();
        return args.isEmpty() ? context.key() : context.key() + "_" + String.join("_", args);
    }

    static Object resolve(PlaceholderContext context, Leaderboards boards, at.esoren.vystormminigames.spleef.SpleefStats stats, BooleanSupplier on) {
        return resolve(context, boards, stats, null, on);
    }

    static Object resolve(PlaceholderContext context, Leaderboards boards, at.esoren.vystormminigames.spleef.SpleefStats stats,
                          at.esoren.vystormminigames.iceball.IceHighscores scores, BooleanSupplier on) {
        String key = fullKey(context).toLowerCase(java.util.Locale.ROOT);
        // before the course keys: "<arena>_score_top_1_name" would otherwise read as course "<arena>_score"
        if (scores != null && (SCORE_TOP.matcher(key).matches() || SCORE.matcher(key).matches())) return scores(context, key, scores, on);
        if (stats != null && (WINS_TOP.matcher(key).matches() || WINS.matcher(key).matches())) return wins(context, key, stats, on);
        Matcher top = TOP.matcher(key);
        if (top.matches()) {
            if (!on.getAsBoolean()) return "";
            int n = Integer.parseInt(top.group(2));
            List<Leaderboards.Entry> list = boards.top(top.group(1), n);
            if (n < 1 || list.size() < n) return "";
            Leaderboards.Entry entry = list.get(n - 1);
            return top.group(3).equals("name") ? (entry.name() == null ? "" : entry.name()) : Times.format(entry.millis());
        }
        Matcher best = BEST.matcher(key);
        if (best.matches()) {
            if (context.viewer() == null) return null;
            if (!on.getAsBoolean()) return "";
            Optional<Leaderboards.Entry> entry = boards.best(best.group(1), context.viewer().getUniqueId());
            return entry.map(e -> Times.format(e.millis())).orElse("");
        }
        Matcher rank = RANK.matcher(key);
        if (rank.matches()) {
            if (context.viewer() == null) return null;
            if (!on.getAsBoolean()) return "";
            int r = boards.rank(rank.group(1), context.viewer().getUniqueId());
            return r == 0 ? "" : String.valueOf(r);
        }
        return null;
    }
}
