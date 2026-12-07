package application;

import java.util.List;
import java.util.function.Function;

import javafx.beans.property.ReadOnlyStringWrapper;
import javafx.scene.control.Label;
import javafx.scene.control.Tab;
import javafx.scene.control.TabPane;
import javafx.scene.control.TableCell;
import javafx.scene.control.TableColumn;
import javafx.scene.control.TableView;
import javafx.scene.control.Tooltip;
import javafx.scene.layout.Priority;
import javafx.scene.layout.VBox;

/** Part 2 tables for the app's existing station and register cards. */
final class RenamingView {
    private final TableView<ReservationStations.StationView> stations = new TableView<>();
    private final TableView<RegisterFiles.RegisterView> integers = registerTable();
    private final TableView<RegisterFiles.RegisterView> floating = registerTable();
    private final VBox stationsCard;
    private final VBox registersCard;

    RenamingView() {
        stations.setId("reservation-stations");
        stations.setFixedCellSize(28);
        stations.getColumns().add(column("Tag", 36, ReservationStations.StationView::tag));
        stations.getColumns().add(column("Op", 62, row -> row.instruction().split("\\s+", 2)[0]));
        stations.getColumns().add(column("State", 72,
                row -> row.state().equals("Executing") ? "Exec" : row.state()));
        stations.getColumns().add(column("Vj", 48, row -> display(row.vj())));
        stations.getColumns().add(column("Vk", 48, row -> display(row.vk())));
        stations.getColumns().add(column("Qj", 35, ReservationStations.StationView::qj));
        stations.getColumns().add(column("Qk", 35, ReservationStations.StationView::qk));
        stations.getColumns().add(column("Left", 44, row -> row.instruction().isEmpty()
                ? "" : Integer.toString(row.cyclesLeft())));
        stationsCard = card("RESERVATION STATIONS", stations);

        integers.setId("integer-registers");
        floating.setId("fp-registers");
        TabPane registers = new TabPane(new Tab("Integer", integers), new Tab("Floating point", floating));
        registers.setTabClosingPolicy(TabPane.TabClosingPolicy.UNAVAILABLE);
        registersCard = card("REGISTER FILE (INT & FP)", registers);
    }

    VBox stationsCard() {
        return stationsCard;
    }

    VBox registersCard() {
        return registersCard;
    }

    void refresh(ReservationStations engine, RegisterFiles files) {
        stations.getItems().setAll(engine.rows());
        List<RegisterFiles.RegisterView> rows = files.rows();
        integers.getItems().setAll(rows.subList(0, 32));
        floating.getItems().setAll(rows.subList(32, 64));
    }

    void clear() {
        stations.getItems().clear();
        integers.getItems().clear();
        floating.getItems().clear();
    }

    private static TableView<RegisterFiles.RegisterView> registerTable() {
        TableView<RegisterFiles.RegisterView> table = new TableView<>();
        table.setColumnResizePolicy(TableView.CONSTRAINED_RESIZE_POLICY_FLEX_LAST_COLUMN);
        table.getColumns().add(column("Register", 82, RegisterFiles.RegisterView::name));
        table.getColumns().add(column("Value", 142, row -> display(row.value())));
        table.getColumns().add(column("Qi", 54, RegisterFiles.RegisterView::qi));
        return table;
    }

    private static String display(Number value) {
        return value == null ? "" : value.toString();
    }

    private static VBox card(String title, javafx.scene.Node content) {
        Label label = new Label(title);
        label.getStyleClass().add("card-title");
        VBox card = new VBox(8, label, content);
        card.getStyleClass().add("card");
        VBox.setVgrow(content, Priority.ALWAYS);
        return card;
    }

    private static <T> TableColumn<T, String> column(String title, double width, Function<T, String> content) {
        TableColumn<T, String> column = new TableColumn<>(title);
        column.setPrefWidth(width);
        column.setSortable(false);
        column.setReorderable(false);
        column.setCellValueFactory(cell -> new ReadOnlyStringWrapper(content.apply(cell.getValue())));
        column.setCellFactory(ignored -> new TableCell<>() {
            @Override
            protected void updateItem(String value, boolean empty) {
                super.updateItem(value, empty);
                setText(empty ? null : value);
                setTooltip(empty || value == null || value.isBlank() ? null : new Tooltip(value));
            }
        });
        return column;
    }
}
