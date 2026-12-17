package at.esoren.vystormminigames.storage;

import static org.junit.jupiter.api.Assertions.*;
import org.junit.jupiter.api.Test;

/** Checks how YAML failures are described. Any thread. */
class YamlCheckTest {
    @Test void givenMultipleMarks_whenDescribingFailure_thenUseFinalPosition() {
        String error = "while parsing\nin 'file', line 1, column 2\nexpected key\nin 'file', line 4, column 8";
        assertEquals("line 4, column 8: expected key", YamlCheck.describe(error));
    }

    @Test void givenMissingDetails_whenDescribingFailure_thenUseFallback() {
        assertEquals("invalid YAML", YamlCheck.describe(null));
    }
}
