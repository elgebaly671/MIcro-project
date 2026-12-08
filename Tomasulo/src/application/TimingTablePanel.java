package application;

import java.util.ArrayList;
import java.util.List;
import java.util.function.Function;

import javafx.beans.property.ReadOnlyStringWrapper;
import javafx.scene.control.Label;
import javafx.scene.control.ListView;
import javafx.scene.control.TableCell;
import javafx.scene.control.TableColumn;
import javafx.scene.control.TableRow;
import javafx.scene.control.TableView;
import javafx.scene.control.Tooltip;
import javafx.scene.layout.Priority;
import javafx.scene.layout.VBox;

/**
 * Person 3: the timing table in the lecture format (Issue / Execute / Write result) and the CDB log
 * that explains, cycle by cycle, who wrote on the bus and why the others had to wait.
 * Person 6: highlights wrong-path instructions flushed after a branch misprediction.
 */
final class TimingTablePanel extends VBox {

	private final TableView<TomasuloSimulator.TimingRow> table = new TableView<>();
	private final ListView<String> cdbLog = new ListView<>();
	private final Label cdbNow = new Label("CDB: idle");

	TimingTablePanel() {
		getStyleClass().add("card");
		setSpacing(8);

		Label title = new Label("TIMING TABLE & CDB");
		title.getStyleClass().add("card-title");

		table.setColumnResizePolicy(TableView.CONSTRAINED_RESIZE_POLICY);
		table.setPlaceholder(new Label("Issued instructions appear here"));
		table.getColumns().add(column("#", 36, r -> String.valueOf(r.id())));
		table.getColumns().add(column("Instruction", 150, TomasuloSimulator.TimingRow::instruction));
		table.getColumns().add(column("RS", 40, r -> r.unit() == null ? "" : r.unit()));
		table.getColumns().add(column("Issue", 48, r -> cycle(r.issue())));
		table.getColumns().add(column("Execute", 70, TimingTablePanel::execute));
		table.getColumns().add(column("Write", 48, r -> cycle(r.write())));
		table.getColumns().add(column("Status", 110, TomasuloSimulator.TimingRow::status));
		table.setRowFactory(tv -> new TableRow<>() {
			@Override
			protected void updateItem(TomasuloSimulator.TimingRow row, boolean empty) {
				super.updateItem(row, empty);
				if (empty || row == null) {
					setStyle("");
				} else if ("Flushed".equals(row.status())) {
					setStyle("-fx-background-color: #FBEAE8;");
				} else {
					setStyle("");
				}
			}
		});
		VBox.setVgrow(table, Priority.ALWAYS);

		cdbNow.setWrapText(true);
		cdbNow.setStyle("-fx-font-weight: bold;");
		Label logTitle = new Label("CDB LOG");
		logTitle.getStyleClass().add("card-title");
		cdbLog.setPrefHeight(120);
		cdbLog.setPlaceholder(new Label("No results written yet"));

		getChildren().addAll(title, table, cdbNow, logTitle, cdbLog);
	}

	void refresh(TomasuloSimulator sim) {
		table.getItems().setAll(sim.timingRows());

		TomasuloSimulator.CycleReport last = sim.lastReport();
		if (last == null || last.cdb().isIdle()) {
			cdbNow.setText(sim.cycle() == 0 ? "CDB: idle" : "CDB in cycle " + sim.cycle() + ": no result ready");
		} else {
			CommonDataBus.Decision d = last.cdb();
			cdbNow.setText("CDB in cycle " + d.cycle() + ": " + d.winner().tag() + " writes "
					+ TomasuloSimulator.formatValue(d.winner().value()) + ". " + d.reason());
		}

		List<String> lines = new ArrayList<>();
		for (TomasuloSimulator.CycleReport report : sim.reports()) {
			CommonDataBus.Decision d = report.cdb();
			if (d.isIdle())
				continue;
			String dest = d.winner().instruction().dest;
			String line = "Cycle " + d.cycle() + ": " + d.winner().tag() + " → "
					+ (dest == null ? "" : dest + " = ") + TomasuloSimulator.formatValue(d.winner().value());
			if (!d.losers().isEmpty())
				line += "  (waits: " + String.join(", ", d.losers().stream().map(CdbRequest::tag).toList()) + ")";
			lines.add(line);
		}
		cdbLog.getItems().setAll(lines);
		if (!lines.isEmpty())
			cdbLog.scrollTo(lines.size() - 1);
	}

	void clear() {
		table.getItems().clear();
		cdbLog.getItems().clear();
		cdbNow.setText("CDB: idle");
	}

	private static String cycle(int c) {
		return c == 0 ? "" : String.valueOf(c);
	}

	/** "2…7" when done, "2…" while running, like the lecture tables. */
	private static String execute(TomasuloSimulator.TimingRow r) {
		if (r.execStart() == 0)
			return "";
		if (r.execEnd() == 0)
			return r.execStart() + "…";
		return r.execStart() == r.execEnd() ? String.valueOf(r.execStart()) : r.execStart() + "…" + r.execEnd();
	}

	private static TableColumn<TomasuloSimulator.TimingRow, String> column(
			String title, double width, Function<TomasuloSimulator.TimingRow, String> content) {
		TableColumn<TomasuloSimulator.TimingRow, String> column = new TableColumn<>(title);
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
				TomasuloSimulator.TimingRow row = getTableRow() == null ? null : getTableRow().getItem();
				if (!empty && row != null && "Flushed".equals(row.status())) {
					setStyle("-fx-text-fill: #9E2A2B; -fx-font-weight: bold;");
				} else {
					setStyle("");
				}
			}
		});
		return column;
	}
}
