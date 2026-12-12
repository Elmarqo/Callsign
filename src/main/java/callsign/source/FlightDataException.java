package callsign.source;

import java.io.IOException;

/** A data-source failure with a message ready to show to the user (Polish). */
public class FlightDataException extends IOException {
    public FlightDataException(String message) {
        super(message);
    }
}
