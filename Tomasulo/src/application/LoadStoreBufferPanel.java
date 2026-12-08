package application;

import java.util.ArrayList;
import java.util.List;
import java.util.function.Function;

import javafx.beans.property.SimpleStringProperty;
import javafx.collections.FXCollections;
import javafx.geometry.Pos;
import javafx.scene.control.Label;
import javafx.scene.control.Tab;
import javafx.scene.control.TabPane;
import javafx.scene.control.TableColumn;
import javafx.scene.control.TableRow;
import javafx.scene.control.TableView;
import javafx.scene.layout.HBox;
import javafx.scene.layout.Priority;
import javafx.scene.layout.Region;
import javafx.scene.layout.VBox;

/**
 * Person 4 panel: load buffers, store buffers and the byte-addressed memory.
 * Call refresh(unit) after every cycle (and after Step Back / Reset).
 *
 * Row colours: executing = highlighted, waiting for one of the 2 memory ports = stalled colour.
 * (Address clashes stall at issue, so they show in the instruction queue and the status bar.)
 * In the Memory and Bytes views the bytes written by the most recent store are highlighted.
 */
public class LoadStoreBufferPanel extends VBox {
	private final TableView<LoadStoreEntry> loadTable = new TableView<>();
	private final TableView<LoadStoreEntry> storeTable = new TableView<>();
	private final TableView<Integer> memoryTable = new TableView<>();
	private final TableView<Integer> byteTable = new TableView<>();
	private final Label badge = new Label("IDLE");

	private Memory memory;

	public LoadStoreBufferPanel() {
		getStyleClass().add("card");
		setSpacing(10);

		Label title = new Label("LOAD / STORE BUFFERS & MEMORY");
		title.getStyleClass().add("card-title");
		Region spacer = new Region();
		HBox.setHgrow(spacer, Priority.ALWAYS);
		badge.setStyle(badgeStyle("#64748B"));
		HBox header = new HBox(8, title, spacer, badge);
		header.setAlignment(Pos.CENTER_LEFT);

		buildBufferTable(loadTable, false);
		buildBufferTable(storeTable, true);
		buildMemoryTable();
		buildByteTable();

		VBox buffers = new VBox(8, smallLabel("LOAD BUFFERS"), loadTable, smallLabel("STORE BUFFERS"), storeTable);
		VBox.setVgrow(loadTable, Priority.ALWAYS);
		VBox.setVgrow(storeTable, Priority.ALWAYS);

		Label memNote = smallLabel("ONE DOUBLE PER ROW · 8 BYTES, BIG-ENDIAN (FIRST BYTE = MOST SIGNIFICANT)");
		VBox memBox = new VBox(8, memNote, memoryTable);
		VBox.setVgrow(memoryTable, Priority.ALWAYS);

		Label byteNote = smallLabel("ONE BYTE PER ADDRESS · THE BINARY STORED IN MEMORY");
		VBox byteBox = new VBox(8, byteNote, byteTable);
		VBox.setVgrow(byteTable, Priority.ALWAYS);

		TabPane tabs = new TabPane(new Tab("Buffers", buffers), new Tab("Memory", memBox), new Tab("Bytes", byteBox));
		tabs.setTabClosingPolicy(TabPane.TabClosingPolicy.UNAVAILABLE);
		VBox.setVgrow(tabs, Priority.ALWAYS);

		getChildren().addAll(header, tabs);
	}

	public void refresh(LoadStoreUnit unit) {
		if (unit == null) {
			loadTable.getItems().clear();
			storeTable.getItems().clear();
			memoryTable.getItems().clear();
			byteTable.getItems().clear();
			memory = null;
			badge.setText("IDLE");
			badge.setStyle(badgeStyle("#64748B"));
			return;
		}

		loadTable.setItems(FXCollections.observableArrayList(unit.getLoadBuffers()));
		storeTable.setItems(FXCollections.observableArrayList(unit.getStoreBuffers()));
		loadTable.refresh();
		storeTable.refresh();

		Memory newMemory = unit.getMemory();
		if (newMemory != memory || memoryTable.getItems().size() != newMemory.size() / 8) {
			List<Integer> rows = new ArrayList<>();
			for (int addr = 0; addr + 8 <= newMemory.size(); addr += 8)
				rows.add(addr);
			memoryTable.setItems(FXCollections.observableArrayList(rows));
			List<Integer> addresses = new ArrayList<>();
			for (int addr = 0; addr < newMemory.size(); addr++)
				addresses.add(addr);
			byteTable.setItems(FXCollections.observableArrayList(addresses));
		}
		memory = newMemory;
		memoryTable.refresh();
		byteTable.refresh();
		if (memory.getLastWriteAddress() >= 0) {
			memoryTable.scrollTo(Math.max(0, memory.getLastWriteAddress() / 8 - 2));
			byteTable.scrollTo(Math.max(0, memory.getLastWriteAddress() - 2));
		}

		long busy = unit.getLoadBuffers().stream().filter(LoadStoreEntry::isBusy).count()
				+ unit.getStoreBuffers().stream().filter(LoadStoreEntry::isBusy).count();
		boolean portsFull = waitsForPort(unit.getLoadBuffers()) || waitsForPort(unit.getStoreBuffers());
		if (busy == 0) {
			badge.setText("EMPTY");
			badge.setStyle(badgeStyle("#9E7676"));
		} else if (portsFull) {
			badge.setText("MEMORY PORTS FULL");
			badge.setStyle(badgeStyle("#9E3A3A"));
		} else {
			badge.setText(busy + " BUSY");
			badge.setStyle(badgeStyle("#594545"));
		}
	}

	// ------------------------------------------------------------------ tables

	private void buildBufferTable(TableView<LoadStoreEntry> table, boolean stores) {
		table.setColumnResizePolicy(TableView.CONSTRAINED_RESIZE_POLICY_FLEX_LAST_COLUMN);
		table.setPlaceholder(new Label("Load a program to see the buffers"));
		table.setFixedCellSize(30);

		table.getColumns().add(column("TAG", 48, e -> e.tag));
		table.getColumns().add(column("BUSY", 52, e -> e.isBusy() ? "yes" : "no"));
		table.getColumns().add(column("INSTRUCTION", 130, e -> e.isBusy() ? e.inst.rawText : ""));
		table.getColumns().add(column("BASE", 70, e -> e.isBusy() ? number(e.vBase) : ""));
		if (stores)
			table.getColumns().add(column("VALUE", 70, e -> operand(e, e.qValue, e.vValue)));
		table.getColumns().add(column("ADDR", 56, e -> e.address == null ? "" : String.valueOf(e.address)));
		table.getColumns().add(column("STATUS", 150, LoadStoreBufferPanel::status));

		table.setRowFactory(tv -> new TableRow<>() {
			@Override
			protected void updateItem(LoadStoreEntry e, boolean empty) {
				super.updateItem(e, empty);
				getStyleClass().removeAll("row-head", "row-stalled");
				if (empty || e == null || !e.isBusy())
					return;
				if (e.waitReason != null && e.waitReason.startsWith("waiting for a memory port"))
					getStyleClass().add("row-stalled");
				else if (e.state == LoadStoreEntry.State.EXECUTING)
					getStyleClass().add("row-head");
			}
		});
	}

	private void buildMemoryTable() {
		memoryTable.setColumnResizePolicy(TableView.CONSTRAINED_RESIZE_POLICY_FLEX_LAST_COLUMN);
		memoryTable.setPlaceholder(new Label("Load a program to see memory"));

		TableColumn<Integer, String> addr = new TableColumn<>("ADDR");
		addr.setCellValueFactory(c -> new SimpleStringProperty(c.getValue() + "–" + (c.getValue() + 7)));
		addr.setMinWidth(60);
		addr.setMaxWidth(80);

		TableColumn<Integer, String> bytes = new TableColumn<>("BYTES (+0 … +7)");
		bytes.setCellValueFactory(c -> new SimpleStringProperty(hexBytes(c.getValue())));
		bytes.setMinWidth(190);

		TableColumn<Integer, String> words = new TableColumn<>("WORDS (+0, +4)");
		words.setCellValueFactory(c -> new SimpleStringProperty(memory == null ? ""
				: memory.readInt(c.getValue()) + ", " + memory.readInt(c.getValue() + 4)));
		words.setMinWidth(90);

		TableColumn<Integer, String> asDouble = new TableColumn<>("DOUBLE");
		asDouble.setCellValueFactory(
				c -> new SimpleStringProperty(memory == null ? "" : number(memory.readDouble(c.getValue()))));
		asDouble.setMinWidth(80);

		memoryTable.getColumns().add(addr);
		memoryTable.getColumns().add(bytes);
		memoryTable.getColumns().add(words);
		memoryTable.getColumns().add(asDouble);

		memoryTable.setRowFactory(tv -> new TableRow<>() {
			@Override
			protected void updateItem(Integer rowAddr, boolean empty) {
				super.updateItem(rowAddr, empty);
				getStyleClass().remove("row-head");
				if (empty || rowAddr == null || memory == null)
					return;
				int w = memory.getLastWriteAddress();
				if (w >= 0 && w < rowAddr + 8 && rowAddr < w + memory.getLastWriteSize())
					getStyleClass().add("row-head");
			}
		});
	}

	private void buildByteTable() {
		byteTable.setColumnResizePolicy(TableView.CONSTRAINED_RESIZE_POLICY_FLEX_LAST_COLUMN);
		byteTable.setPlaceholder(new Label("Load a program to see memory"));

		TableColumn<Integer, String> addr = new TableColumn<>("ADDR");
		addr.setCellValueFactory(c -> new SimpleStringProperty(String.valueOf(c.getValue())));
		addr.setMinWidth(50);
		addr.setMaxWidth(70);

		TableColumn<Integer, String> binary = new TableColumn<>("BINARY");
		binary.setCellValueFactory(c -> new SimpleStringProperty(memory == null ? ""
				: String.format("%8s", Integer.toBinaryString(memory.getByte(c.getValue()) & 0xFF)).replace(' ', '0')));
		binary.setMinWidth(100);

		TableColumn<Integer, String> hex = new TableColumn<>("HEX");
		hex.setCellValueFactory(c -> new SimpleStringProperty(
				memory == null ? "" : String.format("%02X", memory.getByte(c.getValue()))));
		hex.setMinWidth(50);

		byteTable.getColumns().add(addr);
		byteTable.getColumns().add(binary);
		byteTable.getColumns().add(hex);

		byteTable.setRowFactory(tv -> new TableRow<>() {
			@Override
			protected void updateItem(Integer a, boolean empty) {
				super.updateItem(a, empty);
				getStyleClass().remove("row-head");
				if (empty || a == null || memory == null)
					return;
				int w = memory.getLastWriteAddress();
				if (w >= 0 && a >= w && a < w + memory.getLastWriteSize())
					getStyleClass().add("row-head");
			}
		});
	}

	// ------------------------------------------------------------------ formatting

	private static TableColumn<LoadStoreEntry, String> column(String name, double minWidth,
			Function<LoadStoreEntry, String> value) {
		TableColumn<LoadStoreEntry, String> col = new TableColumn<>(name);
		col.setCellValueFactory(c -> new SimpleStringProperty(value.apply(c.getValue())));
		col.setMinWidth(minWidth);
		col.setSortable(false);
		return col;
	}

	/** Shows the producer tag while waiting, else the value (store VALUE column). */
	private static String operand(LoadStoreEntry e, String tag, double value) {
		if (!e.isBusy())
			return "";
		return tag != null ? tag : number(value);
	}

	private static String status(LoadStoreEntry e) {
		switch (e.state) {
		case EMPTY:
			return "";
		case EXECUTING:
			String cache = e.cacheHit == null ? "" : (e.cacheHit ? " · HIT" : " · MISS");
			return "accessing, " + e.cyclesLeft + " left" + cache;
		case WAITING_CDB:
			return "waiting for CDB";
		case WAITING_COMMIT:
			return "writes memory next cycle";
		default:
			return e.waitReason != null ? e.waitReason : "ready";
		}
	}

	private String hexBytes(int rowAddr) {
		if (memory == null)
			return "";
		StringBuilder sb = new StringBuilder();
		for (int i = 0; i < 8; i++) {
			if (i > 0)
				sb.append(' ');
			sb.append(String.format("%02X", memory.getByte(rowAddr + i)));
		}
		return sb.toString();
	}

	static String number(double v) {
		if (v == Math.rint(v) && Math.abs(v) < 1e15)
			return String.valueOf((long) v);
		return String.valueOf(v);
	}

	private static boolean waitsForPort(List<LoadStoreEntry> entries) {
		for (LoadStoreEntry e : entries)
			if (e.isBusy() && e.waitReason != null && e.waitReason.startsWith("waiting for a memory port"))
				return true;
		return false;
	}

	private static Label smallLabel(String text) {
		Label l = new Label(text);
		l.setStyle("-fx-font-size: 10px; -fx-font-weight: bold; -fx-text-fill: #815B5B;");
		return l;
	}

	private static String badgeStyle(String colour) {
		return "-fx-font-size: 11px; -fx-font-weight: bold; -fx-text-fill: " + colour + ";";
	}
}
