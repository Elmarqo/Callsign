package callsign.core;

import java.time.Instant;

/** One table row: all flights with the same callsign and destination. Nullable text fields. */
public record FlightRow(
        String callsign,
        String flightNumber,
        String airline,
        String destination,
        String typeCodes,
        int count,
        Instant lastSeen,
        String registration) {
}
