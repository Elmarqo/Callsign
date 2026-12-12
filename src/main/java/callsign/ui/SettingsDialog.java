package callsign.ui;

import callsign.config.Config;
import java.util.HashMap;
import java.util.Map;
import java.util.Optional;
import javafx.scene.control.Alert;
import javafx.scene.control.ButtonBar;
import javafx.scene.control.ButtonType;
import javafx.scene.control.Dialog;
import javafx.scene.control.Label;
import javafx.scene.control.PasswordField;
import javafx.scene.control.TextField;
import javafx.scene.layout.GridPane;
import javafx.scene.layout.VBox;
import javafx.stage.Window;

/** OpenSky API keys, stored in ~/.callsign/config.properties (never in the repository). */
final class SettingsDialog {
    private SettingsDialog() {
    }

    /** Returns true when new settings were saved. */
    static boolean show(Window owner) {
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

        Dialog<ButtonType> dialog = new Dialog<>();
        dialog.initOwner(owner);
        dialog.setTitle("Ustawienia");
        dialog.setHeaderText("Dostęp do OpenSky Network");
        ButtonType save = new ButtonType("Zapisz", ButtonBar.ButtonData.OK_DONE);
        dialog.getDialogPane().getButtonTypes().addAll(save, new ButtonType("Anuluj", ButtonBar.ButtonData.CANCEL_CLOSE));
        dialog.getDialogPane().setContent(new VBox(16, grid, info));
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
}
