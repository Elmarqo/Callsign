package callsign.source;

import java.time.Instant;

/**
 * Common flight model every source maps to. Nullable: typeCode and registration
 * (OpenSky does not provide them), destination (estimated, may be unknown), arrivalTime (last seen).
 */
public record FlightRecord(
        String callsign,
        String icao24,
        String typeCode,
        String registration,
        String origin,
        String destination,
        Instant departureTime,
        Instant arrivalTime) {
}
