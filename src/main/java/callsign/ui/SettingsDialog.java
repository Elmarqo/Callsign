package callsign.ui;

import callsign.config.Config;
import callsign.data.AircraftTypeList;
import java.util.HashMap;
import java.util.Map;
import java.util.Optional;
import javafx.application.HostServices;
import javafx.scene.control.Alert;
import javafx.scene.control.Button;
import javafx.scene.control.ButtonBar;
import javafx.scene.control.ButtonType;
import javafx.scene.control.Dialog;
import javafx.scene.control.Label;
import javafx.scene.control.PasswordField;
import javafx.scene.control.Separator;
import javafx.scene.control.TextField;
import javafx.scene.layout.GridPane;
import javafx.scene.layout.HBox;
import javafx.scene.layout.VBox;
import javafx.stage.Window;

/**
 * Settings: OpenSky API keys, stored in ~/.callsign/config.properties (never in the repository), and
 * quick access to the editable aircraft type list.
 */
final class SettingsDialog {
    private SettingsDialog() {
    }

    /** Returns true when new settings were saved. */
    static boolean show(Window owner, HostServices browser) {
        Config config;
        try {
            config = Config.load();
        } catch (Exception e) {
            new Alert(Alert.AlertType.ERROR, "Nie można odczytać ustawień: " + e.getMessage()).showAndWait();
            return false;
        }
        boolean hasSecret = config.get("opensky.clientSecret", "OPENSKY_CLIENT_SECRET").isPresent();

        TextField clientId = new TextField(config.get("opensky.clientId", "OPENSKY_CLIENT_ID").orElse(""));
        clientId.setPrefColumnCount(28);
        PasswordField secret = new PasswordField();
        secret.setPromptText(hasSecret ? "zapisany — zostaw puste, aby nie zmieniać" : "wklej client secret");

        GridPane grid = new GridPane();
        grid.setHgap(12);
        grid.setVgap(10);
        grid.addRow(0, new Label("Client ID"), clientId);
        grid.addRow(1, new Label("Client secret"), secret);

        Label info = new Label("Klucze tworzysz na opensky-network.org → Account → API Client.\n"
                + "Zapisywane lokalnie w " + Config.DIR.resolve("config.properties") + ".\n"
                + "Zmienne środowiskowe OPENSKY_CLIENT_ID / OPENSKY_CLIENT_SECRET mają pierwszeństwo.");
        info.getStyleClass().add("hint");
        info.setWrapText(true);

        Label typesTitle = new Label("Lista typów samolotów");
        typesTitle.getStyleClass().add("section-title");
        TextField typesPath = new TextField(AircraftTypeList.FILE.toString());
        typesPath.setEditable(false);
        typesPath.setPrefColumnCount(34);
        Button editTypes = new Button("Edytuj plik");
        editTypes.getStyleClass().add("primary");
        Button openFolder = new Button("Otwórz folder");
        Label typesInfo = new Label("Jedna linia = jeden typ: kod ICAO i opcjonalnie nazwa, np. „A21N  Airbus A321neo”.\n"
                + "Pokazywane są tylko typy z tej listy. Zmiany zostaną wczytane po zamknięciu tego okna.");
        typesInfo.getStyleClass().add("hint");
        typesInfo.setWrapText(true);
        editTypes.setOnAction(e -> openTypes(browser, AircraftTypeList.FILE.toUri().toString(), typesInfo));
        openFolder.setOnAction(e -> openTypes(browser, AircraftTypeList.FILE.getParent().toUri().toString(), typesInfo));
        VBox typesSection = new VBox(10, typesTitle, typesPath, new HBox(10, editTypes, openFolder), typesInfo);

        Label keysTitle = new Label("Dostęp do OpenSky Network");
        keysTitle.getStyleClass().add("section-title");
        VBox keysSection = new VBox(10, keysTitle, grid, info);

        Dialog<ButtonType> dialog = new Dialog<>();
        dialog.initOwner(owner);
        dialog.setTitle("Ustawienia");
        dialog.setHeaderText(null);
        ButtonType save = new ButtonType("Zapisz", ButtonBar.ButtonData.OK_DONE);
        dialog.getDialogPane().getButtonTypes().addAll(save, new ButtonType("Anuluj", ButtonBar.ButtonData.CANCEL_CLOSE));
        dialog.getDialogPane().setContent(new VBox(18, keysSection, new Separator(), typesSection));
        dialog.getDialogPane().getStylesheets().addAll(owner.getScene().getStylesheets());
        dialog.getDialogPane().lookupButton(save).getStyleClass().add("primary");
        dialog.getDialogPane().lookupButton(save).disableProperty().bind(clientId.textProperty().isEmpty()
                .or(secret.textProperty().isEmpty().and(javafx.beans.binding.Bindings.createBooleanBinding(() -> !hasSecret))));

        Optional<ButtonType> result = dialog.showAndWait();
        if (result.isEmpty() || result.get() != save) {
            return false;
        }
        Map<String, String> values = new HashMap<>();
        values.put("opensky.clientId", clientId.getText().trim());
        if (!secret.getText().isBlank()) {
            values.put("opensky.clientSecret", secret.getText().trim());
        }
        try {
            Config.save(values);
            return true;
        } catch (Exception e) {
            new Alert(Alert.AlertType.ERROR, "Nie można zapisać ustawień: " + e.getMessage()).showAndWait();
            return false;
        }
    }

    private static void openTypes(HostServices browser, String uri, Label feedback) {
        try {
            AircraftTypeList.ensureExists(AircraftTypeList.FILE);
            browser.showDocument(uri);
        } catch (Exception e) {
            feedback.setText("Nie można otworzyć listy typów: " + e.getMessage());
        }
    }
}
