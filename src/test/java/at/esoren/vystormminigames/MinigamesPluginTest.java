package at.esoren.vystormminigames;

import static org.junit.jupiter.api.Assertions.*;

import java.nio.file.Files;
import java.nio.file.Path;
import org.junit.jupiter.api.Test;

class MinigamesPluginTest {
    @Test void coreVersionGate() {
        assertTrue(MinigamesPlugin.supportsCore("0.88.0"));
        assertTrue(MinigamesPlugin.supportsCore("0.88.0-Vystorm-Core-26.2"));
        assertFalse(MinigamesPlugin.supportsCore("0.87.1"));
        assertFalse(MinigamesPlugin.supportsCore("0.84.0"));
        assertFalse(MinigamesPlugin.supportsCore("0.79.0-Vystorm-Core-26.2"));
        assertTrue(MinigamesPlugin.supportsCore("1.0.0"));
        assertFalse(MinigamesPlugin.supportsCore("0.6.99"));
        assertFalse(MinigamesPlugin.supportsCore("unknown"));
        assertFalse(MinigamesPlugin.supportsCore(null));
    }

    @Test void coreIsAHardDependency() throws Exception {
        String yml = Files.readString(Path.of("src/main/resources/plugin.yml"));
        assertTrue(yml.contains("depend: [vystorm_core]"));
        assertFalse(yml.contains("softdepend"));
    }
}
