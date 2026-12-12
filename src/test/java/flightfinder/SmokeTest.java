package flightfinder;

import static org.junit.jupiter.api.Assertions.assertEquals;

import org.junit.jupiter.api.Test;

class SmokeTest {
    @Test
    void appClassIsOnClasspath() {
        assertEquals("FlightFinderApp", FlightFinderApp.class.getSimpleName());
    }
}
