package callsign.core;

import java.time.Duration;
import java.time.Instant;

/**
 * One table row: all flights with the same callsign, other airport and aircraft type. {@code airport} is
 * the other end of the flight: the destination when searching departures, the origin when searching
 * arrivals. Nullable text fields;
 * flightTime is the median first-to-last-seen time of the row's flights (null if none known).
 */
public record FlightRow(
        String callsign,
        String airline,
        String airport,
        String typeCode,
        int count,
        Duration flightTime,
        Instant lastSeen,
        String registration) {
}
