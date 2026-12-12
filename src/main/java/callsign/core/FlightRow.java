package callsign.core;

import java.time.Instant;

/**
 * One table row: all flights with the same callsign and destination. Nullable text fields;
 * typeCodes lists the types most frequent first ("A21N, A321").
 */
public record FlightRow(
        String callsign,
        String airline,
        String destination,
        String typeCodes,
        int count,
        Instant lastSeen,
        String registration) {
}
