package callsign.core;

import java.time.Instant;

/** One table row: all flights with the same callsign, destination and aircraft type. Nullable text fields. */
public record FlightRow(
        String callsign,
        String airline,
        String destination,
        String typeCode,
        int count,
        Instant lastSeen,
        String registration) {
}
