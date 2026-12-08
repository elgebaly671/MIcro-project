package application;

import java.util.ArrayList;
import java.util.List;
import java.util.function.Function;

import javafx.beans.property.ReadOnlyStringWrapper;
import javafx.scene.control.Label;
import javafx.scene.control.ListCell;
import javafx.scene.control.ListView;
import javafx.scene.control.TableCell;
import javafx.scene.control.TableColumn;
import javafx.scene.control.TableView;
import javafx.scene.control.Tooltip;
import javafx.scene.layout.Priority;
import javafx.scene.layout.VBox;

/**
 * Person 6: 2-bit branch predictor table and flushed-instruction log panel.
 */
final class BranchPredictorPanel extends VBox {

	private final TableView<TwoBitBranchPredictor.PredictorRow> predictorTable = new TableView<>();
	private final ListView<String> flushList = new ListView<>();
	private final Label statsLabel = new Label("Predictor: no branches resolved yet");

	BranchPredictorPanel() {
		getStyleClass().add("card");
		setSpacing(8);

		Label title = new Label("BRANCH PREDICTOR (2-BIT)");
		title.getStyleClass().add("card-title");

		predictorTable.setColumnResizePolicy(TableView.CONSTRAINED_RESIZE_POLICY);
		predictorTable.setPlaceholder(new Label("Branch PCs appear here once fetched"));
		predictorTable.getColumns().add(column("PC", 36, r -> String.valueOf(r.pc())));
		predictorTable.getColumns().add(column("Branch", 130, TwoBitBranchPredictor.PredictorRow::instruction));
		predictorTable.getColumns().add(column("Bits", 44, TwoBitBranchPredictor.PredictorRow::bits));
		predictorTable.getColumns().add(column("State", 120, TwoBitBranchPredictor.PredictorRow::stateLabel));
		predictorTable.getColumns().add(column("Predict", 78, TwoBitBranchPredictor.PredictorRow::prediction));
		predictorTable.getColumns().add(column("Hit/Total", 72,
				r -> r.hits() + "/" + r.predictions()));
		VBox.setVgrow(predictorTable, Priority.ALWAYS);

		statsLabel.setWrapText(true);
		statsLabel.setStyle("-fx-font-weight: bold;");

		Label flushTitle = new Label("FLUSHED INSTRUCTIONS");
		flushTitle.getStyleClass().add("card-title");

		flushList.setPrefHeight(115);
		flushList.setPlaceholder(new Label("No misprediction flushes"));
		flushList.setCellFactory(lv -> new ListCell<>() {
			@Override
			protected void updateItem(String item, boolean empty) {
				super.updateItem(item, empty);
				if (empty || item == null) {
					setText(null);
					setStyle("");
				} else {
					setText(item);
					setStyle("-fx-background-color: #FBEAE8; -fx-text-fill: #9E2A2B; -fx-font-weight: bold;");
				}
			}
		});

		getChildren().addAll(title, predictorTable, statsLabel, flushTitle, flushList);
	}

	void refresh(TomasuloSimulator sim) {
		TwoBitBranchPredictor predictor = sim.branchPredictor();
		predictorTable.getItems().setAll(predictor.rows());

		int total = predictor.totalPredictions();
		int hits = predictor.totalHits();
		int misses = predictor.totalMispredictions();
		if (total == 0) {
			statsLabel.setText("Predictor: no branches resolved yet");
		} else {
			double acc = (hits * 100.0) / total;
			statsLabel.setText(String.format("Accuracy: %.1f%% (%d hits, %d mispredictions out of %d)",
					acc, hits, misses, total));
		}

		List<String> flushedLines = new ArrayList<>();
		for (TomasuloSimulator.FlushedEvent ev : sim.flushedEvents()) {
			flushedLines.add("Cycle " + ev.cycle() + " [FLUSHED " + ev.stage() + " #" + ev.flushedId() + "]: "
					+ ev.flushedRaw() + "  (after " + ev.branchRaw() + ")");
		}
		flushList.getItems().setAll(flushedLines);
		if (!flushedLines.isEmpty()) {
			flushList.scrollTo(flushedLines.size() - 1);
		}
	}

	void clear() {
		predictorTable.getItems().clear();
		flushList.getItems().clear();
		statsLabel.setText("Predictor: no branches resolved yet");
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
