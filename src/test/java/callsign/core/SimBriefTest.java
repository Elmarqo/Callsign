package callsign.core;

import static org.junit.jupiter.api.Assertions.assertEquals;

import java.time.Instant;
import org.junit.jupiter.api.Test;

class SimBriefTest {
    private static FlightRow row(String callsign, String reg) {
        return new FlightRow(callsign, "x", "KORD", "A21N", 3, null, Instant.EPOCH, reg);
    }

    @Test
    void airlineCallsignSplitsIntoAirlineAndFlightNumber() {
        assertEquals("https://dispatch.simbrief.com/options/custom?orig=KPHX&dest=KORD&type=A21N"
                        + "&airline=AAL&fltnum=1614&callsign=AAL1614&reg=N400ZZ",
                SimBrief.url("KPHX", "KORD", row("AAL1614", "N400ZZ"), "A21N"));
    }

    @Test
    void alphanumericCallsignKeepsSuffixAsFlightNumber() {
        assertEquals("https://dispatch.simbrief.com/options/custom?orig=ESSA&dest=KORD&type=A320"
                        + "&airline=DLH&fltnum=2AF&callsign=DLH2AF",
                SimBrief.url("ESSA", "KORD", row("DLH2AF", null), "A320"));
    }

    @Test
    void registrationCallsignHasNoAirline() {
        assertEquals("https://dispatch.simbrief.com/options/custom?orig=KPHX&dest=KORD&type=CL30"
                        + "&callsign=N300ZZ&reg=N300ZZ",
                SimBrief.url("KPHX", "KORD", row("N300ZZ", "N300ZZ"), "CL30"));
    }
}
