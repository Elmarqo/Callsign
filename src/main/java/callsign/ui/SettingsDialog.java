package callsign.ui;

import static callsign.config.I18n.t;

import callsign.cache.FlightCache;
import callsign.config.Config;
import callsign.config.I18n;
import callsign.data.AircraftTypeList;
import callsign.update.Updater;
import java.io.File;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.HashMap;
import java.util.Map;
import java.util.Optional;
import javafx.application.HostServices;
import javafx.geometry.Orientation;
import javafx.geometry.Pos;
import javafx.scene.control.Alert;
import javafx.scene.control.Button;
import javafx.scene.control.ButtonBar;
import javafx.scene.control.ButtonType;
import javafx.scene.control.ComboBox;
import javafx.scene.control.Dialog;
import javafx.scene.control.Label;
import javafx.scene.control.PasswordField;
import javafx.scene.control.RadioButton;
import javafx.scene.control.Separator;
import javafx.scene.control.TextField;
import javafx.scene.control.ToggleGroup;
import javafx.scene.layout.GridPane;
import javafx.scene.layout.HBox;
import javafx.scene.layout.Region;
import javafx.scene.layout.VBox;
import javafx.stage.DirectoryChooser;
import javafx.stage.Window;
import javafx.util.StringConverter;

/**
 * Settings: appearance (theme, language), OpenSky API keys stored in ~/.callsign/config.properties (never in
 * the repository), and quick access to the editable aircraft type list.
 */
final class SettingsDialog {
    private SettingsDialog() {
    }

    /** Returns true when new keys were saved. Theme and language are saved as soon as they are picked. */
    static boolean show(Window owner, HostServices browser) {
        Config config;
        try {
            config = Config.load();
        } catch (Exception e) {
            new Alert(Alert.AlertType.ERROR, t("settings.readFailed", e.getMessage())).showAndWait();
            return false;
        }
        boolean hasSecret = config.get("opensky.clientSecret", "OPENSKY_CLIENT_SECRET").isPresent();

        TextField clientId = new TextField(config.get("opensky.clientId", "OPENSKY_CLIENT_ID").orElse(""));
        clientId.setPrefColumnCount(28);
        PasswordField secret = new PasswordField();
        secret.setPromptText(hasSecret ? t("keys.secretSaved") : t("keys.secretPrompt"));

        GridPane grid = new GridPane();
        grid.setHgap(12);
        grid.setVgap(10);
        grid.addRow(0, new Label("Client ID"), clientId);
        grid.addRow(1, new Label("Client secret"), secret);

        Label info = new Label(t("keys.info", Config.SETTINGS));
        info.getStyleClass().add("hint");
        info.setWrapText(true);

        Label typesTitle = new Label(t("types.title"));
        typesTitle.getStyleClass().add("section-title");
        TextField typesPath = new TextField(AircraftTypeList.FILE.toString());
        typesPath.setEditable(false);
        typesPath.setPrefColumnCount(34);
        Button editTypes = new Button(t("types.editFile"));
        editTypes.getStyleClass().add("primary");
        Button openFolder = new Button(t("types.openFolder"));
        Label typesInfo = new Label(t("types.info"));
        typesInfo.getStyleClass().add("hint");
        typesInfo.setWrapText(true);
        editTypes.setOnAction(e -> openTypes(browser, AircraftTypeList.FILE.toUri().toString(), typesInfo));
        openFolder.setOnAction(e -> openTypes(browser, AircraftTypeList.FILE.getParent().toUri().toString(), typesInfo));
        VBox typesSection = new VBox(10, typesTitle, typesPath, new HBox(10, editTypes, openFolder), typesInfo);

        VBox historySection = historySection(owner);

        Label lookTitle = new Label(t("look.title"));
        lookTitle.getStyleClass().add("section-title");
        ToggleGroup theme = new ToggleGroup();
        RadioButton day = new RadioButton(t("look.day"));
        RadioButton night = new RadioButton(t("look.night"));
        day.setToggleGroup(theme);
        night.setToggleGroup(theme);
        (Theme.isNight(config) ? night : day).setSelected(true);
        ComboBox<String> language = new ComboBox<>();
        language.getItems().setAll(I18n.LANGUAGES);
        language.setValue(I18n.code());
        language.setConverter(new StringConverter<>() {
            @Override
            public String toString(String code) {
                return code == null ? "" : I18n.label(code);
            }

            @Override
            public String fromString(String s) {
                return s;
            }
        });
        Label languageNote = new Label(t("look.languageNote"));
        languageNote.getStyleClass().add("hint");
        languageNote.setVisible(false);
        HBox languageBox = new HBox(10, new Label(t("look.language")), language);
        languageBox.setAlignment(Pos.CENTER_LEFT);
        HBox lookRow = new HBox(24, day, night, new Separator(Orientation.VERTICAL), languageBox);
        lookRow.setAlignment(Pos.CENTER_LEFT);
        VBox lookSection = new VBox(10, lookTitle, lookRow, languageNote);

        Label keysTitle = new Label(t("keys.title"));
        keysTitle.getStyleClass().add("section-title");
        VBox keysSection = new VBox(10, keysTitle, grid, info);

        Dialog<ButtonType> dialog = new Dialog<>();
        dialog.initOwner(owner);
        dialog.setTitle(t("settings"));
        dialog.setHeaderText(null);
        ButtonType save = new ButtonType(t("save"), ButtonBar.ButtonData.OK_DONE);
        dialog.getDialogPane().getButtonTypes().addAll(save, new ButtonType(t("cancel"), ButtonBar.ButtonData.CANCEL_CLOSE));
        dialog.getDialogPane().setContent(
                new VBox(18, lookSection, new Separator(), keysSection, new Separator(), typesSection,
                        new Separator(), historySection));
        // bottom left, level with Save/Cancel; added after the button types, which rebuild the bar
        Label credit = credit();
        ButtonBar.setButtonData(credit, ButtonBar.ButtonData.LEFT);
        ((ButtonBar) dialog.getDialogPane().lookup(".button-bar")).getButtons().add(credit);
        dialog.getDialogPane().getStylesheets().addAll(owner.getScene().getStylesheets());
        // applied and saved at once: no need to press Save, which is about the keys
        theme.selectedToggleProperty().addListener((o, was, now) -> {
            if (now == null) {
                was.setSelected(true); // a radio group must keep one choice
                return;
            }
            boolean isNight = now == night;
            Theme.apply(owner.getScene().getStylesheets(), isNight);
            Theme.apply(dialog.getDialogPane().getStylesheets(), isNight);
            saveLook(Theme.KEY, Theme.value(isNight));
        });
        language.valueProperty().addListener((o, was, now) -> {
            I18n.use(now); // the main window is rebuilt in the new language when this dialog closes
            languageNote.setVisible(true);
            saveLook(I18n.KEY, now);
        });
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
            new Alert(Alert.AlertType.ERROR, t("settings.saveFailed", e.getMessage())).showAndWait();
            return false;
        }
    }

    /**
     * Folder for the saved search results, e.g. in OneDrive/Dropbox so that several computers share them.
     * Saved as soon as it is picked (like the appearance); the main window uses it when this dialog closes.
     */
    private static VBox historySection(Window owner) {
        Label title = new Label(t("history.title"));
        title.getStyleClass().add("section-title");
        TextField path = new TextField(FlightCache.chosen().orElse(""));
        path.setEditable(false);
        path.setPrefColumnCount(34);
        path.setPromptText(t("history.prompt", FlightCache.DEFAULT_DIR));
        Button choose = new Button(t("history.choose"));
        choose.getStyleClass().add("primary");
        Button reset = new Button(t("history.default"));
        reset.disableProperty().bind(path.textProperty().isEmpty());
        Label missing = new Label();
        missing.getStyleClass().addAll("hint", "error");
        missing.setWrapText(true);
        Label info = new Label(t("history.info"));
        info.getStyleClass().add("hint");
        info.setWrapText(true);
        Runnable showMissing = () -> {
            boolean gone = FlightCache.chosenMissing(Optional.of(path.getText()).filter(p -> !p.isBlank()));
            missing.setText(gone ? t("history.missing", FlightCache.DEFAULT_DIR) : "");
            missing.setVisible(gone);
            missing.setManaged(gone);
        };
        showMissing.run();
        choose.setOnAction(e -> {
            DirectoryChooser chooser = new DirectoryChooser();
            chooser.setTitle(t("history.title"));
            Path current = FlightCache.dirFor(Optional.of(path.getText()).filter(p -> !p.isBlank()));
            if (Files.isDirectory(current)) {
                chooser.setInitialDirectory(current.toFile());
            }
            File picked = chooser.showDialog(owner);
            if (picked != null && saveHistory(picked.getAbsolutePath())) {
                path.setText(picked.getAbsolutePath());
                showMissing.run();
            }
        });
        reset.setOnAction(e -> {
            if (saveHistory("")) {
                path.setText("");
                showMissing.run();
            }
        });
        return new VBox(10, title, path, new HBox(10, choose, reset), missing, info);
    }

    private static boolean saveHistory(String folder) {
        try {
            Config.save(Map.of(FlightCache.KEY, folder));
            return true;
        } catch (Exception e) {
            new Alert(Alert.AlertType.ERROR, t("history.saveFailed", e.getMessage())).showAndWait();
            return false;
        }
    }

    private static Label credit() {
        Label credit = new Label("Marek Śliwiński · v" + Updater.current());
        credit.getStyleClass().add("hint");
        credit.setMinWidth(Region.USE_PREF_SIZE); // the button bar would otherwise shrink it to "…"
        return credit;
    }

    private static void saveLook(String key, String value) {
        try {
            Config.save(Map.of(key, value));
        } catch (Exception e) {
            new Alert(Alert.AlertType.ERROR, t("look.saveFailed", e.getMessage())).showAndWait();
        }
    }

    private static void openTypes(HostServices browser, String uri, Label feedback) {
        try {
            AircraftTypeList.ensureExists(AircraftTypeList.FILE);
            browser.showDocument(uri);
        } catch (Exception e) {
            feedback.setText(t("types.openFailed", e.getMessage()));
        }
    }
}
