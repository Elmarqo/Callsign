package callsign.core;

import java.time.Duration;
import java.time.Instant;

/**
 * One table row: all flights with the same callsign, destination and aircraft type. Nullable text fields;
 * flightTime is the median first-to-last-seen time of the row's flights (null if none known).
 */
public record FlightRow(
        String callsign,
        String airline,
        String destination,
        String typeCode,
        int count,
        Duration flightTime,
        Instant lastSeen,
        String registration) {
}
