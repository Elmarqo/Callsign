package callsign.data;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import callsign.data.AircraftTypeList.Type;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

class AircraftTypeListTest {
    @Test
    void parsesCodesNamesCommentsAndBadLines() {
        AircraftTypeList.Loaded l = AircraftTypeList.parse(List.of(
                "# comment",
                "",
                "  a21n   Airbus A321neo  ",
                "B738",
                "A21N duplicate",
                "TOOLONG Something",
                "A-1 bad"));
        assertEquals(List.of(new Type("A21N", "Airbus A321neo"), new Type("B738", "")), l.types());
        assertEquals(2, l.skipped());
    }

    @Test
    void createsFileFromDefaultsOnlyWhenMissing(@TempDir Path dir) throws Exception {
        Path file = dir.resolve("sub").resolve("aircraft-types.txt");
        AircraftTypeList.ensureExists(file);
        assertEquals(AircraftTypeList.defaults(), AircraftTypeList.load(file).types());
        assertTrue(AircraftTypeList.defaults().contains(new Type("B38M", "Boeing 737 MAX 8")));

        Files.writeString(file, "MD11\n");
        AircraftTypeList.ensureExists(file); // existing user file is left alone
        assertEquals(List.of(new Type("MD11", "")), AircraftTypeList.load(file).types());
    }
}
