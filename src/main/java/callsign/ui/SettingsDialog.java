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
import javafx.application.Platform;
import javafx.geometry.Insets;
import javafx.geometry.Pos;
import javafx.scene.Node;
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
import javafx.scene.control.TextInputControl;
import javafx.scene.control.ToggleGroup;
import javafx.scene.control.Tooltip;
import javafx.scene.layout.ColumnConstraints;
import javafx.scene.layout.GridPane;
import javafx.scene.layout.HBox;
import javafx.scene.layout.Priority;
import javafx.scene.layout.Region;
import javafx.scene.layout.VBox;
import javafx.stage.DirectoryChooser;
import javafx.stage.Window;
import javafx.util.StringConverter;

/**
 * Settings: OpenSky API keys stored in ~/.callsign/config.properties (never in the repository), the aircraft
 * type list and the history folder, and the appearance (theme, language). One grid: labels left, fields of one
 * width, buttons beside them. Everything is saved with Save; Cancel undoes the theme preview.
 */
final class SettingsDialog {
    private SettingsDialog() {
    }

    /** Returns true when the settings were saved. */
    static boolean show(Window owner, HostServices browser) {
        Config config;
        try {
            config = Config.load();
        } catch (Exception e) {
            new Alert(Alert.AlertType.ERROR, t("settings.readFailed", e.getMessage())).showAndWait();
            return false;
        }
        boolean hasSecret = config.get("opensky.clientSecret", "OPENSKY_CLIENT_SECRET").isPresent();
        boolean wasNight = Theme.isNight(config);
        Form form = new Form();

        // Appearance
        ToggleGroup theme = new ToggleGroup();
        RadioButton day = new RadioButton(t("look.day"));
        RadioButton night = new RadioButton(t("look.night"));
        day.setToggleGroup(theme);
        night.setToggleGroup(theme);
        (wasNight ? night : day).setSelected(true);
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
        Label languageNote = hint(t("look.languageNote"));
        languageNote.managedProperty().bind(languageNote.visibleProperty());
        languageNote.visibleProperty().bind(language.valueProperty().isNotEqualTo(I18n.code()));
        Region gap = new Region();
        HBox.setHgrow(gap, Priority.ALWAYS);
        HBox languageBox = new HBox(10, new Label(t("look.language")), language);
        languageBox.setAlignment(Pos.CENTER_LEFT);
        HBox lookLine = new HBox(24, day, night, gap, languageBox);
        lookLine.setAlignment(Pos.CENTER_LEFT);
        form.title(t("look.title"), false);
        form.wideRow(t("look.theme"), new VBox(4, lookLine, languageNote)); // language at the right edge

        // OpenSky
        TextField clientId = new TextField(config.get("opensky.clientId", "OPENSKY_CLIENT_ID").orElse(""));
        PasswordField secret = new PasswordField();
        secret.setPromptText(hasSecret ? t("keys.secretSaved") : t("keys.secretPrompt"));
        for (TextInputControl key : new TextInputControl[] {clientId, secret}) {
            key.setTooltip(new Tooltip(t("keys.tooltip", Config.SETTINGS)));
        }
        markMissing(clientId, false);
        markMissing(secret, hasSecret);
        form.title(t("keys.title"), true);
        form.row("Client ID", clientId);
        form.row("Client secret", secret);
        form.hint(hint(t("keys.info")));

        // Files
        TextField typesPath = pathField(AircraftTypeList.FILE.toString());
        Button editTypes = new Button(t("types.editFile"));
        Button openFolder = new Button(t("types.openFolder"));
        Label typesInfo = hint(""); // only shows an error if the file cannot be opened
        typesInfo.getStyleClass().add("error");
        typesInfo.managedProperty().bind(typesInfo.textProperty().isNotEmpty());
        typesInfo.visibleProperty().bind(typesInfo.managedProperty());
        editTypes.setOnAction(e -> openTypes(browser, AircraftTypeList.FILE.toUri().toString(), typesInfo));
        openFolder.setOnAction(e -> openTypes(browser, AircraftTypeList.FILE.getParent().toUri().toString(), typesInfo));

        TextField historyPath = pathField(FlightCache.chosen().orElse(""));
        historyPath.setPromptText(t("history.prompt", FlightCache.DEFAULT_DIR));
        Button choose = new Button(t("history.choose"));
        Button reset = new Button(t("history.default"));
        reset.disableProperty().bind(historyPath.textProperty().isEmpty());
        Label missing = hint("");
        missing.getStyleClass().add("error");
        Runnable showMissing = () -> {
            boolean gone = FlightCache.chosenMissing(chosen(historyPath));
            missing.setText(gone ? t("history.missing", FlightCache.DEFAULT_DIR) : "");
            missing.setVisible(gone);
            missing.setManaged(gone);
        };
        showMissing.run();
        choose.setOnAction(e -> {
            DirectoryChooser chooser = new DirectoryChooser();
            chooser.setTitle(t("history.title"));
            Path current = FlightCache.dirFor(chosen(historyPath));
            if (Files.isDirectory(current)) {
                chooser.setInitialDirectory(current.toFile());
            }
            File picked = chooser.showDialog(owner);
            if (picked != null) {
                setPath(historyPath, picked.getAbsolutePath());
                showMissing.run();
            }
        });
        reset.setOnAction(e -> {
            setPath(historyPath, "");
            showMissing.run();
        });

        form.title(t("files.title"), true);
        form.row(t("types.title"), typesPath, editTypes, openFolder);
        form.row(t("history.title"), historyPath, choose, reset);
        form.hint(new VBox(4, typesInfo, missing)); // one cell: a hidden row would still leave a gap

        Dialog<ButtonType> dialog = new Dialog<>();
        dialog.initOwner(owner);
        dialog.setTitle(t("settings"));
        dialog.setHeaderText(null);
        ButtonType save = new ButtonType(t("save"), ButtonBar.ButtonData.OK_DONE);
        dialog.getDialogPane().getButtonTypes().addAll(save, new ButtonType(t("cancel"), ButtonBar.ButtonData.CANCEL_CLOSE));
        dialog.getDialogPane().setContent(form.grid);
        // bottom left, level with Save/Cancel; added after the button types, which rebuild the bar
        Label credit = credit();
        ButtonBar.setButtonData(credit, ButtonBar.ButtonData.LEFT);
        ((ButtonBar) dialog.getDialogPane().lookup(".button-bar")).getButtons().add(credit);
        dialog.getDialogPane().getStylesheets().addAll(owner.getScene().getStylesheets());
        dialog.getDialogPane().lookupButton(save).getStyleClass().add("primary");
        // the theme is previewed at once; Cancel puts the old one back
        theme.selectedToggleProperty().addListener((o, was, now) -> {
            if (now == null) {
                was.setSelected(true); // a radio group must keep one choice
                return;
            }
            Theme.apply(owner.getScene().getStylesheets(), now == night);
            Theme.apply(dialog.getDialogPane().getStylesheets(), now == night);
            Platform.runLater(historyPath::end); // restyling scrolls the path back to its start
        });

        Optional<ButtonType> result = dialog.showAndWait();
        if (result.isPresent() && result.get() == save) {
            Map<String, String> values = new HashMap<>();
            values.put(Theme.KEY, Theme.value(night.isSelected()));
            values.put(I18n.KEY, language.getValue());
            values.put(FlightCache.KEY, historyPath.getText());
            if (!clientId.getText().isBlank()) {
                values.put("opensky.clientId", clientId.getText().trim());
            }
            if (!secret.getText().isBlank()) {
                values.put("opensky.clientSecret", secret.getText().trim());
            }
            try {
                Config.save(values);
                I18n.use(language.getValue()); // the main window is rebuilt in the new language
                return true;
            } catch (Exception e) {
                new Alert(Alert.AlertType.ERROR, t("settings.saveFailed", e.getMessage())).showAndWait();
            }
        }
        Theme.apply(owner.getScene().getStylesheets(), wasNight);
        return false;
    }

    /** Grid rows: section titles across, "label | field | buttons", hints under the field. */
    private static final class Form {
        final GridPane grid = new GridPane();
        private int row;

        Form() {
            grid.setHgap(12);
            grid.setVgap(10);
            ColumnConstraints fields = new ColumnConstraints();
            fields.setHgrow(Priority.ALWAYS);
            grid.getColumnConstraints().addAll(new ColumnConstraints(), fields, new ColumnConstraints());
        }

        void title(String text, boolean separated) {
            if (separated) {
                Separator line = new Separator();
                GridPane.setMargin(line, new Insets(8, 0, 0, 0));
                grid.add(line, 0, row++, 3, 1);
            }
            Label title = new Label(text);
            title.getStyleClass().add("section-title");
            grid.add(title, 0, row++, 3, 1);
        }

        void row(String label, Node field, Node... buttons) {
            grid.add(new Label(label), 0, row);
            grid.add(field, 1, row);
            if (buttons.length > 0) {
                grid.add(new HBox(10, buttons), 2, row);
            }
            row++;
        }

        /** A field across the field and button columns. */
        void wideRow(String label, Node field) {
            grid.add(new Label(label), 0, row);
            grid.add(field, 1, row++, 2, 1);
        }

        void hint(Region hint) {
            grid.add(hint, 1, row++, 2, 1);
        }
    }

    /** A wrapping hint that never makes the dialog wider: it takes the width the fields and buttons give. */
    private static Label hint(String text) {
        Label hint = new Label(text);
        hint.getStyleClass().add("hint");
        hint.setWrapText(true);
        hint.setMinWidth(0);
        hint.setPrefWidth(0);
        hint.setMaxWidth(Double.MAX_VALUE);
        hint.setMinHeight(Region.USE_PREF_SIZE);
        return hint;
    }

    private static TextField pathField(String path) {
        TextField field = new TextField();
        field.setEditable(false);
        field.setPrefColumnCount(28);
        setPath(field, path);
        return field;
    }

    /** Long paths show their end (the folder's own name); the whole path is in the tooltip. */
    private static void setPath(TextField field, String path) {
        field.setText(path);
        field.setTooltip(path.isEmpty() ? null : new Tooltip(path));
        Platform.runLater(field::end);
    }

    private static Optional<String> chosen(TextField historyPath) {
        return Optional.of(historyPath.getText()).filter(p -> !p.isBlank());
    }

    /** Red frame while a required key is empty. */
    private static void markMissing(TextInputControl key, boolean saved) {
        Runnable mark = () -> {
            key.getStyleClass().remove("missing");
            if (!saved && key.getText().isBlank()) {
                key.getStyleClass().add("missing");
            }
        };
        mark.run();
        key.textProperty().addListener((o, was, now) -> mark.run());
    }

    private static Label credit() {
        Label credit = new Label("Marek Śliwiński · v" + Updater.current());
        credit.getStyleClass().add("hint");
        credit.setMinWidth(Region.USE_PREF_SIZE); // the button bar would otherwise shrink it to "…"
        return credit;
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
