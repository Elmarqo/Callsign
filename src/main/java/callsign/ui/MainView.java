package callsign.ui;

import callsign.config.Config;
import callsign.core.FlightGrouper;
import callsign.core.FlightRow;
import callsign.core.SimBrief;
import callsign.data.AircraftDatabase;
import callsign.data.AircraftTypeList;
import callsign.data.AirlineDirectory;
import callsign.source.FlightRecord;
import callsign.source.OpenSkySource;
import java.nio.file.Files;
import java.text.NumberFormat;
import java.time.Instant;
import java.time.ZoneId;
import java.time.LocalDate;
import java.time.ZoneOffset;
import java.time.format.DateTimeFormatter;
import java.time.temporal.ChronoUnit;
import java.util.List;
import java.util.Objects;
import java.util.Locale;
import java.util.LinkedHashSet;
import java.util.Set;
import java.util.TreeSet;
import java.util.concurrent.atomic.AtomicReference;
import java.util.function.Function;
import java.util.stream.Collectors;
import java.util.stream.Stream;
import javafx.application.HostServices;
import javafx.beans.property.ReadOnlyObjectWrapper;
import javafx.beans.property.SimpleBooleanProperty;
import javafx.collections.FXCollections;
import javafx.collections.ObservableList;
import javafx.collections.transformation.FilteredList;
import javafx.collections.transformation.SortedList;
import javafx.concurrent.Task;
import javafx.geometry.Pos;
import javafx.scene.Node;
import javafx.scene.Parent;
import javafx.scene.control.Button;
import javafx.scene.control.CheckBox;
import javafx.scene.control.ComboBox;
import javafx.scene.control.CustomMenuItem;
import javafx.scene.control.MenuButton;
import javafx.scene.control.SeparatorMenuItem;
import javafx.scene.control.ContextMenu;
import javafx.scene.control.DatePicker;
import javafx.scene.control.Hyperlink;
import javafx.scene.control.Label;
import javafx.scene.control.MenuItem;
import javafx.scene.control.ProgressBar;
import javafx.scene.control.ProgressIndicator;
import javafx.scene.control.TableCell;
import javafx.scene.control.TableColumn;
import javafx.scene.control.TableRow;
import javafx.scene.control.TableView;
import javafx.scene.control.TextField;
import javafx.scene.control.TextFormatter;
import javafx.scene.control.ToggleButton;
import javafx.scene.control.ToggleGroup;
import javafx.scene.control.Tooltip;
import javafx.scene.input.Clipboard;
import javafx.scene.input.ClipboardContent;
import javafx.scene.input.KeyCode;
import javafx.scene.input.KeyCodeCombination;
import javafx.scene.input.KeyCombination;
import javafx.scene.input.MouseButton;
import javafx.scene.layout.BorderPane;
import javafx.scene.layout.HBox;
import javafx.scene.layout.Pane;
import javafx.scene.layout.Priority;
import javafx.scene.layout.Region;
import javafx.scene.layout.StackPane;
import javafx.scene.layout.VBox;
import javafx.stage.Window;

/** The single main window: search form, results table, status bar. */
public final class MainView {
    private static final int MAX_DAYS = 7;
    private static final int DAILY_CREDITS = 4000; // standard OpenSky account, flights bucket
    private static final String ALL_AIRLINES = "Wszystkie linie";
    private static final DateTimeFormatter DAY = DateTimeFormatter.ofPattern("yyyy-MM-dd").withZone(ZoneOffset.UTC);
    private static final DateTimeFormatter SHORT_DAY = DateTimeFormatter.ofPattern("d.MM").withZone(ZoneOffset.UTC);
    private static final NumberFormat NUM = NumberFormat.getIntegerInstance(Locale.forLanguageTag("pl-PL"));

    private final BorderPane root = new BorderPane();

    private final TextField airport = new TextField();
    private final MenuButton typeMenu = new MenuButton();
    private final Set<String> selectedTypes = new LinkedHashSet<>();
    private List<AircraftTypeList.Type> typeList = List.of();
    private Set<String> typeCodes = Set.of(); // codes of typeList
    private final ComboBox<String> airlineFilter = new ComboBox<>();
    private final TextField destination = new TextField();
    private final DatePicker fromDate = new DatePicker();
    private final DatePicker toDate = new DatePicker();
    private final ToggleGroup quickRange = new ToggleGroup();
    private final Button search = new Button("Szukaj");
    private final Button cancel = new Button("Anuluj");
    private final ProgressIndicator busy = new ProgressIndicator();
    private final Label formHint = new Label();

    private final TextField filter = new TextField();
    private final Label kpiCredits = new Label("—");
    private final Label kpiCreditsNote = new Label("pojawi się po pierwszym wyszukiwaniu");
    private final ProgressBar kpiCreditsBar = new ProgressBar(0);
    private final Label kpiRoutes = new Label("—");
    private final Label kpiFlights = new Label("—");
    private final Label kpiFlightsNote = new Label(" ");
    private final Label kpiAirlines = new Label("—");
    private final TableView<FlightRow> table = new TableView<>();
    private final Label placeholder = new Label("Wpisz lotnisko (ICAO) i naciśnij Szukaj");
    private final ObservableList<FlightRow> rows = FXCollections.observableArrayList();
    private final FilteredList<FlightRow> filtered = new FilteredList<>(rows);

    private final Label status = new Label("Gotowe");
    private final Label dbInfo = new Label();
    private final Hyperlink refreshDb = new Hyperlink("Odśwież");

    private final SimpleBooleanProperty running = new SimpleBooleanProperty(false);
    private final SimpleBooleanProperty dbReady = new SimpleBooleanProperty(false);
    private volatile AircraftDatabase aircraft;
    private final AirlineDirectory airlines = AirlineDirectory.bundled();
    private Task<?> currentTask;
    private List<FlightRecord> flights = List.of();
    private String lastQuery = "";
    private String lastAirport;
    private final HostServices browser;

    public MainView(HostServices browser) {
        this.browser = browser;
        root.setTop(new VBox(header(), searchBar(), kpis()));
        root.setCenter(results());
        root.setBottom(statusBar());
        wireBehaviour();
        setRange(MAX_DAYS);
        loadAircraft(false);
        showSavedCredits();
    }

    public Parent root() {
        return root;
    }

    public Node initialFocus() {
        return airport;
    }

    // ---------------------------------------------------------------- layout

    private Node header() {
        Label title = new Label("Callsign");
        title.getStyleClass().add("app-title");
        Label subtitle = new Label("Realne rejsy z lotniska — do planowania lotów VATSIM / MSFS");
        subtitle.getStyleClass().add("app-subtitle");
        Button settings = new Button("Ustawienia");
        settings.setOnAction(e -> openSettings());
        HBox box = new HBox(title, subtitle, spacer(), settings);
        box.setAlignment(Pos.BASELINE_LEFT);
        box.getStyleClass().add("header");
        return box;
    }

    private Node searchBar() {
        airport.setPromptText("KPHX");
        airport.setPrefColumnCount(5);
        airport.setTextFormatter(icaoFormatter());
        airport.setTooltip(new Tooltip("Kod ICAO lotniska wylotu, 4 znaki"));

        buildTypeMenu();

        HBox segmented = new HBox();
        segmented.getStyleClass().add("segmented");
        for (int days : new int[] {1, 3, 7}) {
            ToggleButton b = new ToggleButton(days == 1 ? "1 dzień" : days + " dni");
            b.setUserData(days);
            b.setToggleGroup(quickRange);
            b.setOnAction(e -> {
                setRange(days);
                b.setSelected(true); // clicking the active segment must not leave none selected
            });
            segmented.getChildren().add(b);
        }
        segmented.getChildren().get(0).getStyleClass().add("first");
        segmented.getChildren().get(2).getStyleClass().add("last");

        Label dash = new Label("–");
        HBox dates = new HBox(8, fromDate, dash, toDate);
        dates.setAlignment(Pos.CENTER_LEFT);
        HBox period = new HBox(12, segmented, dates);
        period.setAlignment(Pos.CENTER_LEFT);

        search.getStyleClass().add("primary");
        search.setDefaultButton(true);
        cancel.setCancelButton(true);
        busy.setPrefSize(20, 20);
        busy.setMinSize(20, 20);
        busy.setMaxSize(20, 20);
        // Search and Cancel share one slot, so starting a search does not move anything in the bar
        search.setPrefWidth(112);
        cancel.setPrefWidth(112);
        HBox actions = new HBox(10, new StackPane(search, cancel), busy);
        actions.setAlignment(Pos.CENTER_LEFT);
        formHint.getStyleClass().add("hint");
        // a Pane does not grow with its child: a long hint overflows to the empty right side instead of
        // widening the column
        Pane hintSlot = new Pane(formHint);
        hintSlot.setPrefSize(0, 16);

        destination.setPromptText("np. KORD");
        destination.setPrefColumnCount(7);
        destination.setTextFormatter(icaoFormatter());
        destination.setTooltip(new Tooltip("Opcjonalnie: tylko loty do tego lotniska (wystarczy początek kodu, np. KL). Działa od razu."));

        HBox bar = new HBox(
                field("LOTNISKO WYLOTU", airport),
                field("DESTYNACJA (OPCJA)", destination),
                field("TYP SAMOLOTU", typeMenu),
                field("OKRES (UTC)", period),
                new VBox(6, hintSlot, actions));
        bar.getStyleClass().add("search-bar");
        bar.setAlignment(Pos.BOTTOM_LEFT);
        bar.getChildren().forEach(n -> ((Region) n).setMinWidth(Region.USE_PREF_SIZE)); // never squeeze fields
        return bar;
    }

    private Node results() {
        filter.setPromptText("Filtruj: callsign, destynacja, typ, rejestracja…");
        filter.getStyleClass().add("filter-field");
        Label hidden = new Label("Pomijane są loty bez typu, bez destynacji lub spoza listy typów");
        hidden.getStyleClass().add("hint");
        airlineFilter.getItems().setAll(ALL_AIRLINES);
        airlineFilter.setValue(ALL_AIRLINES);
        airlineFilter.setPrefWidth(260);
        airlineFilter.setVisibleRowCount(16);
        airlineFilter.setTooltip(new Tooltip("Pokaż tylko jedną linię lotniczą. Lista linii pojawi się po wyszukaniu."));
        airlineFilter.setDisable(true); // only "all airlines" until there are results
        HBox toolbar = new HBox(filter, airlineFilter, spacer(), hidden);
        toolbar.getStyleClass().add("results-toolbar");
        toolbar.setAlignment(Pos.CENTER_LEFT);

        buildTable();
        VBox box = new VBox(toolbar, table);
        VBox.setVgrow(table, Priority.ALWAYS);
        box.getStyleClass().add("results");
        return box;
    }

    private void buildTable() {
        table.getColumns().addAll(List.of(
                column("CALLSIGN", FlightRow::callsign, s -> s, 110, "strong", "mono", "c-callsign"),
                column("LINIA", FlightRow::airline, s -> s, 200),
                column("DESTYNACJA", FlightRow::destination, s -> s, 110, "mono"),
                column("TYP", FlightRow::typeCodes, s -> s, 120, "mono", "c-type"),
                column("WIDZIANY", FlightRow::count, n -> n + "×", 90, "strong"),
                column("OSTATNIO", FlightRow::lastSeen, DAY::format, 110, "mono"),
                column("REJESTRACJA", FlightRow::registration, s -> s, 120, "mono"),
                simBriefColumn()));
        table.setColumnResizePolicy(TableView.CONSTRAINED_RESIZE_POLICY_FLEX_LAST_COLUMN);

        SortedList<FlightRow> sorted = new SortedList<>(filtered); // unsorted = grouper order (most seen first)
        sorted.comparatorProperty().bind(table.comparatorProperty());
        table.setItems(sorted);
        placeholder.getStyleClass().add("placeholder");
        placeholder.setWrapText(true);
        table.setPlaceholder(placeholder);

        MenuItem copy = new MenuItem("Kopiuj callsign");
        copy.setAccelerator(new KeyCodeCombination(KeyCode.C, KeyCombination.SHORTCUT_DOWN));
        copy.setOnAction(e -> copySelectedCallsign());
        table.setContextMenu(new ContextMenu(copy));
        table.setRowFactory(tv -> {
            TableRow<FlightRow> row = new TableRow<>();
            row.setOnMouseClicked(e -> {
                if (e.getButton() == MouseButton.PRIMARY && e.getClickCount() == 2 && !row.isEmpty()) {
                    copySelectedCallsign();
                }
            });
            return row;
        });
        table.setOnKeyPressed(e -> {
            if (copy.getAccelerator().match(e)) {
                copySelectedCallsign();
            }
        });
    }

    private Node statusBar() {
        HBox bar = new HBox(status, spacer(), new Label("Źródło: OpenSky Network"), separator(), dbInfo, refreshDb);
        bar.getStyleClass().add("status-bar");
        bar.setAlignment(Pos.CENTER_LEFT);
        refreshDb.setTooltip(new Tooltip("Pobierz najnowszą bazę samolotów OpenSky (~100 MB)"));
        refreshDb.setOnAction(e -> loadAircraft(true));
        return bar;
    }

    // ---------------------------------------------------------------- behaviour

    private void wireBehaviour() {
        search.setOnAction(e -> search());
        cancel.setOnAction(e -> {
            if (currentTask != null) {
                currentTask.cancel();
            }
        });
        cancel.visibleProperty().bind(running);
        search.visibleProperty().bind(running.not());
        busy.visibleProperty().bind(running);
        refreshDb.disableProperty().bind(running.or(dbReady.not()));

        airport.textProperty().addListener((o, a, b) -> validate());
        fromDate.valueProperty().addListener((o, a, b) -> onDatesChanged());
        toDate.valueProperty().addListener((o, a, b) -> onDatesChanged());
        running.addListener((o, a, b) -> validate());
        dbReady.addListener((o, a, b) -> validate());

        airlineFilter.valueProperty().addListener((o, a, b) -> applyFilters());
        filter.textProperty().addListener((o, a, b) -> applyFilters());
        destination.textProperty().addListener((o, a, b) -> applyFilters());
        filtered.addListener((javafx.collections.ListChangeListener<FlightRow>) c -> updateKpis());
        updateKpis();
    }

    private void setRange(int days) {
        LocalDate today = LocalDate.now(ZoneOffset.UTC);
        toDate.setValue(today);
        fromDate.setValue(today.minusDays(days - 1));
    }

    private void onDatesChanged() {
        LocalDate from = fromDate.getValue();
        LocalDate to = toDate.getValue();
        int days = from == null || to == null ? -1 : (int) ChronoUnit.DAYS.between(from, to) + 1;
        boolean endsToday = LocalDate.now(ZoneOffset.UTC).equals(to);
        quickRange.getToggles().forEach(t -> t.setSelected(endsToday && t.getUserData().equals(days)));
        validate();
    }

    /** Enables Search only for a complete, valid query and says why not otherwise. */
    private void validate() {
        String problem = null;
        LocalDate from = fromDate.getValue();
        LocalDate to = toDate.getValue();
        if (airport.getText().length() != 4) {
            problem = ""; // the disabled button says enough while the code is being typed
        } else if (from == null || to == null) {
            problem = "Wybierz okres";
        } else if (from.isAfter(to)) {
            problem = "Data „od” jest po dacie „do”";
        } else if (to.isAfter(LocalDate.now(ZoneOffset.UTC))) {
            problem = "Okres nie może kończyć się w przyszłości";
        } else if (ChronoUnit.DAYS.between(from, to) + 1 > MAX_DAYS) {
            problem = "Maksymalnie " + MAX_DAYS + " dni";
        } else if (!dbReady.get()) {
            problem = "Czekam na bazę samolotów…";
        }
        search.setDisable(problem != null || running.get());
        formHint.setText(running.get() || problem == null ? "" : problem);
        formHint.getStyleClass().remove("error");
        if (problem != null && !problem.isEmpty() && dbReady.get()) {
            formHint.getStyleClass().add("error");
        }
    }

    private void search() {
        String apt = airport.getText();
        LocalDate fromDay = fromDate.getValue();
        LocalDate toDay = toDate.getValue();
        Instant from = fromDay.atStartOfDay(ZoneOffset.UTC).toInstant();
        Instant dayAfter = toDay.plusDays(1).atStartOfDay(ZoneOffset.UTC).toInstant();
        Instant to = dayAfter.isAfter(Instant.now()) ? Instant.now() : dayAfter;
        AircraftDatabase db = aircraft;

        AtomicReference<OpenSkySource> source = new AtomicReference<>();
        Task<List<FlightRecord>> task = new Task<>() {
            @Override
            protected List<FlightRecord> call() throws Exception {
                source.set(OpenSkySource.fromConfig(Config.load(), db));
                return source.get().departures(apt, from, to);
            }
        };
        task.setOnSucceeded(e -> {
            flights = task.getValue();
            lastAirport = apt;
            lastQuery = apt + " · " + SHORT_DAY.format(from) + "–" + SHORT_DAY.format(toDay.atStartOfDay(ZoneOffset.UTC));
            regroup();
            placeholder.setText("Brak lotów dla tych kryteriów");
            setStatus(summary(), false);
            showCredits(source.get());
            finish();
        });
        task.setOnFailed(e -> {
            String msg = task.getException().getMessage();
            setStatus(msg == null ? task.getException().toString() : msg, true);
            showCredits(source.get());
            if (rows.isEmpty()) {
                placeholder.setText(status.getText());
                placeholder.getStyleClass().add("error");
            }
            finish();
        });
        task.setOnCancelled(e -> {
            setStatus("Anulowano", false);
            if (rows.isEmpty()) {
                placeholder.setText("Wyszukiwanie anulowane");
            }
            finish();
        });

        placeholder.getStyleClass().remove("error");
        placeholder.setText("Pobieranie odlotów z " + apt + "…");
        setStatus("Pobieranie odlotów z OpenSky…", false);
        start(task, "opensky-search");
    }

    private void regroup() {
        // only types from the list file are ever shown; no ticks = every type on the list
        Set<String> allowed = selectedTypes.isEmpty() ? typeCodes : selectedTypes;
        List<FlightRecord> selected = flights.stream()
                .filter(this::listable)
                .filter(f -> allowed.contains(f.typeCode()))
                .toList();
        rows.setAll(FlightGrouper.group(selected, airlines));
        updateAirlineChoices();
        if (!flights.isEmpty()) {
            setStatus(summary(), false);
        }
    }

    /** Airline choices = airlines present in the current rows; keeps the choice while still present. */
    private void updateAirlineChoices() {
        String current = airlineFilter.getValue();
        TreeSet<String> names = rows.stream().map(FlightRow::airline).filter(Objects::nonNull)
                .collect(Collectors.toCollection(TreeSet::new));
        airlineFilter.getItems().setAll(ALL_AIRLINES);
        airlineFilter.getItems().addAll(names);
        airlineFilter.setValue(current != null && names.contains(current) ? current : ALL_AIRLINES);
        airlineFilter.setDisable(names.isEmpty());
    }

    private void buildTypeMenu() {
        typeMenu.setPrefWidth(220);
        typeMenu.getStyleClass().add("type-menu");
        typeMenu.setTooltip(new Tooltip("Zaznacz jeden lub więcej typów. Nic nie zaznaczone = wszystkie z listy.\n"
                + "Listę edytujesz w pliku " + AircraftTypeList.FILE));
        loadTypeList();
    }

    /** (Re)reads ~/.callsign/aircraft-types.txt, creating it from the default list on first run. */
    private void loadTypeList() {
        String problem = null;
        List<AircraftTypeList.Type> types;
        try {
            AircraftTypeList.ensureExists(AircraftTypeList.FILE);
            AircraftTypeList.Loaded loaded = AircraftTypeList.load(AircraftTypeList.FILE);
            types = loaded.types();
            if (loaded.skipped() > 0) {
                problem = "Lista typów: pominięto " + loaded.skipped() + " błędnych linii w " + AircraftTypeList.FILE;
            }
        } catch (Exception e) {
            types = List.of();
            problem = "Nie można wczytać listy typów (" + e.getMessage() + ")";
        }
        if (types.isEmpty()) { // an empty list would hide every flight
            types = AircraftTypeList.defaults();
            problem = (problem == null ? "Lista typów jest pusta" : problem) + " — użyto domyślnej listy";
        }
        typeList = types;
        typeCodes = types.stream().map(AircraftTypeList.Type::code).collect(Collectors.toSet());
        selectedTypes.retainAll(typeCodes);
        rebuildTypeMenu();
        regroup();
        if (problem != null) {
            setStatus(problem, true);
        }
    }

    private void rebuildTypeMenu() {
        typeMenu.getItems().clear();
        List<CheckBox> boxes = new java.util.ArrayList<>();
        for (AircraftTypeList.Type t : typeList) {
            CheckBox box = new CheckBox(t.name().isEmpty() ? t.code() : t.code() + "   " + t.name());
            box.getStyleClass().add("type-check");
            box.setSelected(selectedTypes.contains(t.code()));
            box.selectedProperty().addListener((o, was, on) -> {
                if (on) {
                    selectedTypes.add(t.code());
                } else {
                    selectedTypes.remove(t.code());
                }
                updateTypeMenuText();
                regroup();
            });
            boxes.add(box);
            CustomMenuItem item = new CustomMenuItem(box);
            item.setHideOnClick(false); // tick several types without reopening the menu
            typeMenu.getItems().add(item);
        }
        Button clear = new Button("Wyczyść — wszystkie z listy");
        clear.getStyleClass().add("link-button");
        clear.setOnAction(e -> boxes.forEach(b -> b.setSelected(false)));
        CustomMenuItem clearItem = new CustomMenuItem(clear);
        clearItem.setHideOnClick(false);
        MenuItem edit = new MenuItem("Edytuj listę…");
        edit.setOnAction(e -> openTypeFile());
        MenuItem reload = new MenuItem("Wczytaj ponownie");
        reload.setOnAction(e -> {
            loadTypeList();
            if (!status.getStyleClass().contains("error")) {
                setStatus("Wczytano listę typów: " + typeList.size(), false);
            }
        });
        typeMenu.getItems().addAll(new SeparatorMenuItem(), clearItem, new SeparatorMenuItem(), edit, reload);
        updateTypeMenuText();
    }

    private void openTypeFile() {
        try {
            AircraftTypeList.ensureExists(AircraftTypeList.FILE);
            browser.showDocument(AircraftTypeList.FILE.toUri().toString()); // opens in the system text editor
            setStatus("Po zapisaniu pliku wybierz „Wczytaj ponownie” na liście typów", false);
        } catch (Exception e) {
            setStatus("Nie można otworzyć listy typów: " + e.getMessage(), true);
        }
    }

    private void updateTypeMenuText() {
        typeMenu.setText(selectedTypes.isEmpty() ? "Wszystkie z listy" : String.join(", ", selectedTypes));
    }

    private void applyFilters() {
        String q = filter.getText().trim().toLowerCase(Locale.ROOT);
        String dest = destination.getText();
        String airline = airlineFilter.getValue();
        boolean anyAirline = airline == null || ALL_AIRLINES.equals(airline);
        filtered.setPredicate(r -> (dest.isEmpty() || (r.destination() != null && r.destination().startsWith(dest)))
                && (anyAirline || airline.equals(r.airline()))
                && (q.isEmpty() || Stream.of(
                        r.callsign(), r.airline(), r.destination(), r.typeCodes(), r.registration())
                .anyMatch(v -> v != null && v.toLowerCase(Locale.ROOT).contains(q))));
    }

    private void updateKpis() {
        boolean any = !flights.isEmpty();
        kpiRoutes.setText(any ? NUM.format(filtered.size()) : "—");
        kpiFlights.setText(any ? NUM.format(filtered.stream().mapToInt(FlightRow::count).sum()) : "—");
        kpiAirlines.setText(any ? NUM.format(filtered.stream().map(FlightRow::airline).filter(Objects::nonNull)
                .distinct().count()) : "—");
        long hidden = flights.stream().filter(f -> !listable(f)).count();
        kpiFlightsNote.setText(any ? "pominięto " + NUM.format(hidden) + " (bez typu/destynacji, spoza listy)" : " ");
    }

    /** Shown at all: known type from the list file and a known destination. */
    private boolean listable(FlightRecord f) {
        return f.typeCode() != null && f.destination() != null && typeCodes.contains(f.typeCode());
    }

    private String summary() {
        long noType = flights.stream().filter(f -> f.typeCode() == null).count();
        long noDest = flights.stream().filter(f -> f.destination() == null).count();
        long offList = flights.stream()
                .filter(f -> f.typeCode() != null && f.destination() != null && !typeCodes.contains(f.typeCode()))
                .count();
        return lastQuery + " — pobrano " + NUM.format(flights.size()) + " lotów; pominięte: bez typu "
                + NUM.format(noType) + ", bez destynacji " + NUM.format(noDest) + ", spoza listy " + NUM.format(offList);
    }

    private void copySelectedCallsign() {
        FlightRow row = table.getSelectionModel().getSelectedItem();
        if (row == null || row.callsign() == null) {
            return;
        }
        ClipboardContent content = new ClipboardContent();
        content.putString(row.callsign());
        Clipboard.getSystemClipboard().setContent(content);
        setStatus("Skopiowano " + row.callsign() + " do schowka", false);
    }

    private void loadAircraft(boolean download) {
        dbReady.set(false);
        Task<AircraftDatabase> task = new Task<>() {
            @Override
            protected AircraftDatabase call() throws Exception {
                if (download || !Files.exists(AircraftDatabase.FILE)) {
                    updateMessage("Pobieranie bazy samolotów (~100 MB)…");
                    AircraftDatabase.download(AircraftDatabase.FILE);
                }
                updateMessage("Wczytywanie bazy samolotów…");
                return AircraftDatabase.load(AircraftDatabase.FILE);
            }
        };
        dbInfo.textProperty().bind(task.messageProperty());
        task.setOnSucceeded(e -> {
            aircraft = task.getValue();
            dbInfo.textProperty().unbind();
            dbInfo.setText("Baza samolotów: " + NUM.format(aircraft.size()));
            dbReady.set(true);
            finish();
        });
        task.setOnFailed(e -> {
            if (aircraft == null) {
                aircraft = AircraftDatabase.empty(); // still usable, just without types
            }
            dbInfo.textProperty().unbind();
            dbInfo.setText("Baza samolotów niedostępna");
            setStatus("Baza samolotów: " + task.getException().getMessage(), true);
            dbReady.set(true);
            finish();
        });
        task.setOnCancelled(e -> {
            if (aircraft == null) {
                aircraft = AircraftDatabase.empty();
            }
            dbInfo.textProperty().unbind();
            dbInfo.setText(aircraft.size() > 0 ? "Baza samolotów: " + NUM.format(aircraft.size())
                    : "Baza samolotów niedostępna");
            setStatus("Przerwano pobieranie bazy samolotów", false);
            dbReady.set(true);
            finish();
        });
        start(task, "aircraft-db");
    }

    private void start(Task<?> task, String name) {
        currentTask = task;
        running.set(true);
        Thread t = new Thread(task, name);
        t.setDaemon(true);
        t.start();
    }

    private void finish() {
        currentTask = null;
        running.set(false);
    }

    /**
     * OpenSky reports credits only in the response to a paid request (min. 30 credits), so on start we
     * show the last value seen, with its time.
     */
    private void showSavedCredits() {
        try {
            var state = Config.read(Config.STATE);
            String credits = state.getProperty("opensky.credits");
            String at = state.getProperty("opensky.creditsAt");
            if (credits != null && at != null) {
                setCredits(Long.parseLong(credits), Instant.parse(at));
            }
        } catch (Exception e) {
            // no or unreadable state: the tile keeps its placeholder
        }
    }

    private void showCredits(OpenSkySource source) {
        if (source != null) {
            source.remainingCredits().ifPresent(c -> {
                Instant now = Instant.now();
                setCredits(c, now);
                try {
                    Config.write(Config.STATE, java.util.Map.of(
                            "opensky.credits", Long.toString(c), "opensky.creditsAt", now.toString()));
                } catch (Exception e) {
                    // not critical: only the start-up value is lost
                }
            });
        }
    }

    private void setCredits(long c, Instant at) {
        var local = at.atZone(ZoneId.systemDefault());
        boolean today = local.toLocalDate().equals(LocalDate.now());
        String when = today ? DateTimeFormatter.ofPattern("HH:mm").format(local)
                : DateTimeFormatter.ofPattern("d.MM HH:mm").format(local);
        kpiCredits.setText(NUM.format(c));
        kpiCreditsNote.setText("z " + NUM.format(DAILY_CREDITS) + " dziennie · stan z " + when);
        kpiCreditsBar.setProgress(Math.min(1, c / (double) DAILY_CREDITS));
        kpiCreditsBar.getStyleClass().remove("low");
        if (c < 500) {
            kpiCreditsBar.getStyleClass().add("low");
        }
    }

    private void setStatus(String text, boolean error) {
        status.setText(text);
        status.getStyleClass().remove("error");
        if (error) {
            status.getStyleClass().add("error");
        }
    }

    private void openSettings() {
        Window owner = root.getScene().getWindow();
        boolean saved = SettingsDialog.show(owner, browser);
        loadTypeList(); // the list file may have been edited from the settings
        if (saved) {
            setStatus("Zapisano ustawienia", false);
        }
    }

    // ---------------------------------------------------------------- helpers

    private TableColumn<FlightRow, FlightRow> simBriefColumn() {
        TableColumn<FlightRow, FlightRow> col = new TableColumn<>("PLAN");
        col.setSortable(false);
        col.setPrefWidth(120);
        col.setCellValueFactory(cd -> new ReadOnlyObjectWrapper<>(cd.getValue()));
        col.setCellFactory(c -> new TableCell<>() {
            private final Button open = new Button("SimBrief");

            {
                open.getStyleClass().add("simbrief");
                open.setTooltip(new Tooltip("Otwórz planowanie lotu w SimBrief z danymi tego rejsu"));
                open.setOnAction(e -> openSimBrief(getItem()));
            }

            @Override
            protected void updateItem(FlightRow row, boolean empty) {
                super.updateItem(row, empty);
                setGraphic(empty || row == null ? null : open);
            }
        });
        return col;
    }

    private void openSimBrief(FlightRow row) {
        if (row == null || lastAirport == null || row.typeCodes() == null) {
            return;
        }
        List<String> rowTypes = List.of(row.typeCodes().split(", "));
        // the ticked type if the route flew it, else the route's most frequent type
        String type = rowTypes.stream().filter(selectedTypes::contains).findFirst().orElse(rowTypes.get(0));
        browser.showDocument(SimBrief.url(lastAirport, row, type));
        setStatus("Otwieram SimBrief: " + row.callsign() + " " + lastAirport + " → " + row.destination(), false);
    }

    private static <T> TableColumn<FlightRow, T> column(String title, Function<FlightRow, T> value,
            Function<T, String> format, double width, String... cellClasses) {
        TableColumn<FlightRow, T> col = new TableColumn<>(title);
        col.setCellValueFactory(cd -> new ReadOnlyObjectWrapper<>(value.apply(cd.getValue())));
        col.setCellFactory(c -> new TableCell<>() {
            {
                getStyleClass().addAll(cellClasses);
            }

            @Override
            protected void updateItem(T item, boolean empty) {
                super.updateItem(item, empty);
                getStyleClass().remove("missing");
                if (empty) {
                    setText(null);
                } else if (item == null) {
                    setText("—");
                    getStyleClass().add("missing");
                } else {
                    setText(format.apply(item));
                }
            }
        });
        col.setPrefWidth(width);
        return col;
    }

    private Node kpis() {
        kpiCreditsBar.setMaxWidth(Double.MAX_VALUE);
        HBox box = new HBox(
                kpi("kpi-purple", "KREDYTY OPENSKY", kpiCredits, new VBox(6, kpiCreditsBar, kpiCreditsNote)),
                kpi("kpi-blue", "REJSY", kpiRoutes, new Label("callsign + destynacja")),
                kpi("kpi-green", "LOTY", kpiFlights, kpiFlightsNote),
                kpi("kpi-violet", "LINIE LOTNICZE", kpiAirlines, new Label("rozpoznane po callsignie")));
        box.getStyleClass().add("kpi-strip");
        box.getChildren().forEach(n -> HBox.setHgrow(n, Priority.ALWAYS));
        return box;
    }

    private static Node kpi(String colorClass, String caption, Label value, Node note) {
        Label c = new Label(caption);
        c.getStyleClass().add("kpi-caption");
        value.getStyleClass().add("kpi-value");
        note.getStyleClass().add("kpi-note");
        if (note instanceof VBox v) {
            v.getChildren().get(1).getStyleClass().add("kpi-note");
        }
        VBox tile = new VBox(2, c, value, note);
        tile.getStyleClass().addAll("kpi", colorClass);
        tile.setMaxWidth(Double.MAX_VALUE);
        tile.setPrefWidth(0); // equal pref widths → HBox shares space equally, whatever the content
        return tile;
    }

    private static TextFormatter<String> icaoFormatter() {
        return new TextFormatter<>(c -> {
            c.setText(c.getText().toUpperCase(Locale.ROOT).replaceAll("[^A-Z0-9]", ""));
            return c.getControlNewText().length() <= 4 ? c : null;
        });
    }

    private static Node field(String label, Node control) {
        Label l = new Label(label);
        l.getStyleClass().add("field-label");
        return new VBox(6, l, control);
    }

    private static Region spacer() {
        Region r = new Region();
        HBox.setHgrow(r, Priority.ALWAYS);
        return r;
    }

    private static Region separator() {
        Region r = new Region();
        r.getStyleClass().add("status-sep");
        return r;
    }
}
