package callsign;

import static org.junit.jupiter.api.Assertions.assertEquals;

import org.junit.jupiter.api.Test;

class SmokeTest {
    @Test
    void appClassIsOnClasspath() {
        assertEquals("CallsignApp", CallsignApp.class.getSimpleName());
    }
}
