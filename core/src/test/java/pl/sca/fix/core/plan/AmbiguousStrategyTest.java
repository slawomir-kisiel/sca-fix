package pl.sca.fix.core.plan;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;

import org.junit.jupiter.api.Test;

class AmbiguousStrategyTest {
    @Test
    void defaultsToAll() {
        assertEquals(AmbiguousStrategy.ALL, AmbiguousStrategy.parse(null));
        assertEquals(AmbiguousStrategy.ALL, AmbiguousStrategy.parse(""));
    }

    @Test
    void acceptsOnlySupportedStrategies() {
        assertEquals(AmbiguousStrategy.ALL, AmbiguousStrategy.parse("ALL"));
        assertEquals(AmbiguousStrategy.SKIP, AmbiguousStrategy.parse("skip"));
        assertEquals(AmbiguousStrategy.COMMON_SOURCE, AmbiguousStrategy.parse("COMMON_SOURCE"));
        assertThrows(IllegalArgumentException.class, () -> AmbiguousStrategy.parse("SHALLOWEST"));
        assertThrows(IllegalArgumentException.class, () -> AmbiguousStrategy.parse("SHALLOWLESS"));
        assertThrows(IllegalArgumentException.class, () -> AmbiguousStrategy.parse("PREFER_ROOT"));
        assertThrows(IllegalArgumentException.class, () -> AmbiguousStrategy.parse("PREFER_DIRECT"));
    }
}
