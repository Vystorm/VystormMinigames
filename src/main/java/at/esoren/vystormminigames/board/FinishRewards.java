package at.esoren.vystormminigames.board;

import at.esoren.vystormminigames.course.CourseStore;
import at.esoren.vystormminigames.course.Rules;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.UUID;
import org.bukkit.configuration.InvalidConfigurationException;
import org.bukkit.configuration.file.YamlConfiguration;

/** Durable finish history independent of the public leaderboard. Accessed on the server thread. */
public final class FinishRewards {
    private final Path folder;
    private final CourseStore.Writer writer;

    public FinishRewards(Path data, CourseStore.Writer writer) {
        this.folder = data.resolve("finish-rewards");
        this.writer = writer;
    }

    public void releaseFailedPayout(UUID player, String course, long reservation) throws IOException {
        Path file = folder.resolve(player + ".yml");
        YamlConfiguration y = load(file);
        String key = course + ".last-payout";
        if (!y.contains(key) || y.getLong(key) != reservation) return;
        y.set(key, null);
        writer.write(file, y);
    }

    private static YamlConfiguration load(Path file) throws IOException {
        YamlConfiguration y = new YamlConfiguration();
        if (Files.exists(file)) try { y.load(file.toFile()); }
        catch (InvalidConfigurationException broken) { throw new IOException("Invalid reward history: " + file.getFileName(), broken); }
        return y;
    }

    public boolean record(UUID player, String course, int layout, long millis, long now, boolean previouslyFinished,
                          boolean beatsExisting, Rules rules, boolean enabled) throws IOException {
        Path file = folder.resolve(player + ".yml");
        YamlConfiguration y = load(file);
        String best = course + ".layouts." + layout;
        String last = course + ".last-payout";
        boolean recorded = y.contains(best);
        boolean improved = !recorded || millis < y.getLong(best);
        boolean pay = enabled && !rules.finishCommands().isEmpty() && switch (rules.finishMode()) {
            case FIRST -> !previouslyFinished && !recorded;
            case BEST -> beatsExisting && improved;
            case EVERY -> !y.contains(last) || now - y.getLong(last) >= rules.finishCooldownSeconds() * 1000L;
        };
        if (improved) y.set(best, millis);
        if (pay) y.set(last, now);
        if (improved || pay) {
            Files.createDirectories(folder);
            writer.write(file, y);
        }
        return pay;
    }
}
