package at.esoren.vystormminigames.storage;

import java.io.File;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.StandardCopyOption;
import java.util.function.Consumer;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import org.bukkit.configuration.InvalidConfigurationException;
import org.bukkit.configuration.file.YamlConfiguration;

/**
 * Strict YAML check of a config or data file. Bukkit's {@code reloadConfig()}/{@code loadConfiguration()} only log a
 * syntax error and hand back an empty configuration, so a later save would overwrite the file with almost nothing.
 * Callers ask {@link #problem(File)} first and never save over a file that failed to parse.
 * Any thread.
 */
public final class YamlCheck {
    private static final Pattern MARK = Pattern.compile("line (\\d+), column (\\d+)");

    private YamlCheck() {}

    /** Null when the file is missing or valid YAML, else {@code "line L, column C: <problem>"}. */
    public static String problem(File file) {
        if (file == null || !file.isFile()) return null;
        try {
            new YamlConfiguration().load(file);
            return null;
        } catch (InvalidConfigurationException invalid) {
            return describe(invalid.getMessage());
        } catch (IOException | RuntimeException unreadable) {
            return "unreadable: " + unreadable.getMessage();
        }
    }

    /** The last "line L, column C" mark of a SnakeYAML message (the problem position) and the problem text before it. */
    static String describe(String message) {
        if (message == null || message.isBlank()) return "invalid YAML";
        Matcher mark = MARK.matcher(message);
        String where = null;
        int at = -1;
        while (mark.find()) { where = "line " + mark.group(1) + ", column " + mark.group(2); at = mark.start(); }
        String problem = null;
        String[] lines = (at < 0 ? message : message.substring(0, at)).split("\\R");
        for (String line : lines) {
            String text = line.strip();
            if (text.isEmpty() || line.startsWith(" ") || text.equals("^") || text.startsWith("in '")) continue;
            problem = text;
        }
        if (problem == null) problem = lines.length > 0 && !lines[0].isBlank() ? lines[0].strip() : "invalid YAML";
        return where == null ? problem : where + ": " + problem;
    }

    /**
     * Copies a broken file to {@code <name>.broken-<n>} (the first free number; an existing copy with the same content
     * is reused, so restarts do not pile up copies) and leaves the original untouched; the log line names the copy.
     */
    public static File setAside(File file, String problem, Consumer<String> log) throws IOException {
        byte[] content = Files.readAllBytes(file.toPath());
        File copy = null;
        for (int n = 1; ; n++) {
            File candidate = new File(file.getParentFile(), file.getName() + ".broken-" + n);
            if (!candidate.exists()) { Files.copy(file.toPath(), candidate.toPath(), StandardCopyOption.COPY_ATTRIBUTES); copy = candidate; break; }
            if (java.util.Arrays.equals(content, Files.readAllBytes(candidate.toPath()))) { copy = candidate; break; }
        }
        if (log != null) log.accept(file.getName() + " has a YAML error (" + problem + "); it is not loaded and stays as it is. A copy is kept as "
                + copy.getName() + ". Fix the file, then run /games reload (or restart the server).");
        return copy;
    }
}
