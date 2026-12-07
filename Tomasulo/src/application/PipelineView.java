package application;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.function.Function;

import javafx.beans.property.ReadOnlyStringWrapper;
import javafx.collections.FXCollections;
import javafx.scene.control.Label;
import javafx.scene.control.ListView;
import javafx.scene.control.Tab;
import javafx.scene.control.TabPane;
import javafx.scene.control.TableCell;
import javafx.scene.control.TableColumn;
import javafx.scene.control.TableRow;
import javafx.scene.control.TableView;
import javafx.scene.control.Tooltip;
import javafx.scene.layout.ColumnConstraints;
import javafx.scene.layout.GridPane;
import javafx.scene.layout.HBox;
import javafx.scene.layout.Priority;
import javafx.scene.layout.RowConstraints;
import javafx.scene.layout.VBox;

/**
 * Part 5: everything shown in regular-pipeline (In-Order) mode.
 * Left: the timing table in the Tutorial 2 / PA7 (a) format and the current stages.
 * Right: integer and FP register files, memory, the data cache and the event log.
 */
final class PipelineView extends GridPane {

	private final TableView<RegularPipeline.TimingRow> timing = new TableView<>();
	private final Label stages = new Label();
	private final Label summary = new Label();
	private final TableView<Integer> intRegs = new TableView<>();
	private final TableView<Integer> fpRegs = new TableView<>();
	private final TableView<Integer> memoryTable = new TableView<>();
	private final CachePanel cachePanel = new CachePanel();
	private final ListView<String> log = new ListView<>();
	private RegularPipeline pipeline;
	private int shownCycles = -1;

	PipelineView() {
		setHgap(12);
		setVgap(12);
		ColumnConstraints left = new ColumnConstraints();
		left.setPercentWidth(60);
		ColumnConstraints right = new ColumnConstraints();
		right.setPercentWidth(40);
		getColumnConstraints().addAll(left, right);
		RowConstraints row = new RowConstraints();
		row.setPercentHeight(100);
		getRowConstraints().add(row);

		add(buildTimingCard(), 0, 0);
		add(buildSideCard(), 1, 0);
		clear();
	}

	// ------------------------------------------------------------------ layout

	private VBox buildTimingCard() {
		Label title = new Label("REGULAR PIPELINE · TIMING TABLE");
		title.getStyleClass().add("card-title");
		Label legend = new Label("IF · ID · 1..n = EX cycle · M = MEM (M1..Mn on a multi-cycle cache access) · W = WB · "
				+ "- = stall (hover for the reason)");
		legend.setWrapText(true);
		legend.setStyle("-fx-font-size: 11px;");
		stages.setWrapText(true);
		stages.setStyle("-fx-font-weight: bold;");
		summary.setWrapText(true);

		timing.setColumnResizePolicy(TableView.UNCONSTRAINED_RESIZE_POLICY);
		timing.setPlaceholder(new Label("Load a program and press Next Cycle"));
		timing.setFixedCellSize(26);
		VBox.setVgrow(timing, Priority.ALWAYS);

		VBox card = new VBox(8, title, legend, stages, timing, summary);
		card.getStyleClass().add("card");
		return card;
	}

	private VBox buildSideCard() {
		buildRegisterTable(intRegs, "R", i -> String.valueOf(pipeline.intRegister(i)));
		buildRegisterTable(fpRegs, "F", i -> LoadStoreBufferPanel.number(pipeline.fpRegister(i)));
		HBox registers = new HBox(8, intRegs, fpRegs);
		HBox.setHgrow(intRegs, Priority.ALWAYS);
		HBox.setHgrow(fpRegs, Priority.ALWAYS);
		VBox.setVgrow(registers, Priority.ALWAYS);
		VBox regBox = new VBox(registers);
		VBox.setVgrow(intRegs, Priority.ALWAYS);

		buildMemoryTable();
		log.setPlaceholder(new Label("Stalls, cache hits/misses and branch outcomes appear here"));

		TabPane tabs = new TabPane(new Tab("Registers", regBox), new Tab("Memory", memoryTable),
				new Tab("Cache", cachePanel), new Tab("Log", log));
		tabs.setTabClosingPolicy(TabPane.TabClosingPolicy.UNAVAILABLE);
		VBox.setVgrow(tabs, Priority.ALWAYS);

		Label title = new Label("REGISTERS · MEMORY · CACHE");
		title.getStyleClass().add("card-title");
		VBox card = new VBox(8, title, tabs);
		card.getStyleClass().add("card");
		return card;
	}

	private void buildRegisterTable(TableView<Integer> table, String prefix, Function<Integer, String> value) {
		table.setColumnResizePolicy(TableView.CONSTRAINED_RESIZE_POLICY_FLEX_LAST_COLUMN);
		table.setPlaceholder(new Label(""));
		table.getColumns().add(textColumn(prefix.equals("R") ? "INT REG" : "FP REG", 60, i -> prefix + i));
		table.getColumns().add(textColumn("VALUE", 80, i -> pipeline == null ? "" : value.apply(i)));
		List<Integer> rows = new ArrayList<>();
		for (int i = 0; i < 32; i++)
			rows.add(i);
		table.setItems(FXCollections.observableArrayList(rows));
	}

	private void buildMemoryTable() {
		memoryTable.setColumnResizePolicy(TableView.CONSTRAINED_RESIZE_POLICY_FLEX_LAST_COLUMN);
		memoryTable.setPlaceholder(new Label("Load a program to see memory"));
		memoryTable.getColumns().add(textColumn("ADDR", 50, a -> String.valueOf(a)));
		memoryTable.getColumns().add(textColumn("BYTES (+0 … +7, little-endian)", 190, this::hexBytes));
		memoryTable.getColumns().add(textColumn("DOUBLE", 70,
				a -> pipeline == null ? "" : LoadStoreBufferPanel.number(pipeline.memory().readDouble(a))));
		memoryTable.setRowFactory(tv -> new TableRow<>() {
			@Override
			protected void updateItem(Integer addr, boolean empty) {
				super.updateItem(addr, empty);
				getStyleClass().remove("row-head");
				if (empty || addr == null || pipeline == null)
					return;
				Memory m = pipeline.memory();
				int w = m.getLastWriteAddress();
				if (w >= 0 && w < addr + 8 && addr < w + m.getLastWriteSize())
					getStyleClass().add("row-head");
			}
		});
	}

	// ------------------------------------------------------------------ refresh

	void refresh(RegularPipeline p) {
		pipeline = p;
		if (p.cycle() != shownCycles || timing.getColumns().isEmpty())
			rebuildTimingColumns(p.cycle());
		timing.setItems(FXCollections.observableArrayList(p.timingRows()));
		timing.refresh();

		StringBuilder sb = new StringBuilder("Cycle " + p.cycle() + " → ");
		for (Map.Entry<RegularPipeline.Stage, List<String>> e : p.stageContents().entrySet())
			sb.append(e.getKey()).append(": ").append(e.getValue().isEmpty() ? "—" : String.join(", ", e.getValue()))
					.append("   ");
		stages.setText(sb.toString().trim());
		summary.setText(p.isFinished() ? p.stopReason()
				: p.events().isEmpty() ? "" : String.join(" · ", p.events()));

		intRegs.refresh();
		fpRegs.refresh();
		Memory m = p.memory();
		if (memoryTable.getItems().size() != m.size() / 8) {
			List<Integer> rows = new ArrayList<>();
			for (int a = 0; a + 8 <= m.size(); a += 8)
				rows.add(a);
			memoryTable.setItems(FXCollections.observableArrayList(rows));
		}
		memoryTable.refresh();
		cachePanel.refresh(p.cache(), m);
		log.getItems().setAll(p.log());
		if (!log.getItems().isEmpty())
			log.scrollTo(log.getItems().size() - 1);
		if (p.cycle() > 0)
			timing.scrollToColumnIndex(Math.max(0, p.cycle() + 1));
	}

	void clear() {
		pipeline = null;
		shownCycles = -1;
		rebuildTimingColumns(0);
		timing.getItems().clear();
		stages.setText("IF: —   ID: —   EX: —   MEM: —   WB: —");
		summary.setText("In-Order mode: IF, ID, EX, MEM, WB with forwarding. Load a program to start.");
		intRegs.refresh();
		fpRegs.refresh();
		memoryTable.getItems().clear();
		cachePanel.clear();
		log.getItems().clear();
	}

	private void rebuildTimingColumns(int cycles) {
		shownCycles = cycles;
		timing.getColumns().clear();
		TableColumn<RegularPipeline.TimingRow, String> id = timingColumn("#", 34, r -> String.valueOf(r.id()), null);
		TableColumn<RegularPipeline.TimingRow, String> inst = timingColumn("INSTRUCTION", 150,
				RegularPipeline.TimingRow::instruction, null);
		timing.getColumns().add(id);
		timing.getColumns().add(inst);
		for (int c = 1; c <= cycles; c++) {
			int cycle = c;
			timing.getColumns().add(timingColumn(String.valueOf(c), 42, r -> r.cell(cycle), r -> r.note(cycle)));
		}
	}

	private static TableColumn<RegularPipeline.TimingRow, String> timingColumn(String title, double width,
			Function<RegularPipeline.TimingRow, String> content, Function<RegularPipeline.TimingRow, String> note) {
		TableColumn<RegularPipeline.TimingRow, String> col = new TableColumn<>(title);
		col.setPrefWidth(width);
		col.setMinWidth(width);
		col.setSortable(false);
		col.setReorderable(false);
		col.setCellValueFactory(c -> new ReadOnlyStringWrapper(content.apply(c.getValue())));
		col.setCellFactory(ignored -> new TableCell<>() {
			@Override
			protected void updateItem(String value, boolean empty) {
				super.updateItem(value, empty);
				setText(empty ? null : value);
				setStyle("");
				setTooltip(null);
				if (empty || value == null || value.isEmpty())
					return;
				RegularPipeline.TimingRow row = getTableRow() == null ? null : getTableRow().getItem();
				String why = (note == null || row == null) ? "" : note.apply(row);
				if (!why.isEmpty())
					setTooltip(new Tooltip(why));
				if (note != null) {
					if (value.equals("-"))
						setStyle("-fx-background-color: #F3D6D6; -fx-alignment: center;");
					else if (value.startsWith("M") && why.contains("miss"))
						setStyle("-fx-background-color: #F6E7C8; -fx-alignment: center;");
					else
						setStyle("-fx-alignment: center;");
				}
			}
		});
		return col;
	}

	private String hexBytes(int addr) {
		if (pipeline == null)
			return "";
		StringBuilder sb = new StringBuilder();
		for (int i = 0; i < 8; i++)
			sb.append(String.format("%02X ", pipeline.memory().getByte(addr + i)));
		return sb.toString().trim();
	}

	private static <T> TableColumn<T, String> textColumn(String name, double minWidth, Function<T, String> value) {
		TableColumn<T, String> col = new TableColumn<>(name);
		col.setCellValueFactory(c -> new ReadOnlyStringWrapper(value.apply(c.getValue())));
		col.setMinWidth(minWidth);
		col.setSortable(false);
		col.setReorderable(false);
		return col;
	}
}
