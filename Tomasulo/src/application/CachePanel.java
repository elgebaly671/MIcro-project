package application;

import java.util.function.Function;

import javafx.beans.property.ReadOnlyStringWrapper;
import javafx.collections.FXCollections;
import javafx.geometry.Pos;
import javafx.scene.control.Label;
import javafx.scene.control.TableColumn;
import javafx.scene.control.TableRow;
import javafx.scene.control.TableView;
import javafx.scene.control.Tooltip;
import javafx.scene.layout.HBox;
import javafx.scene.layout.Priority;
import javafx.scene.layout.Region;
import javafx.scene.layout.VBox;

/**
 * Part 5 panel: the data cache, used in both Tomasulo and regular-pipeline mode.
 * Shows every line (valid, tag = block number, the bytes it covers, LRU rank, the block's data),
 * the hit/miss counts and what the most recent access did.
 */
final class CachePanel extends VBox {

	private final TableView<LruDataCache.LineView> table = new TableView<>();
	private final Label setup = new Label();
	private final Label stats = new Label();
	private final Label lastAccess = new Label();
	private final Label badge = new Label("EMPTY");
	private Memory memory;

	CachePanel() {
		getStyleClass().add("card");
		setSpacing(8);

		Label title = new Label("DATA CACHE");
		title.getStyleClass().add("card-title");
		Region spacer = new Region();
		HBox.setHgrow(spacer, Priority.ALWAYS);
		badge.setStyle("-fx-font-size: 11px; -fx-font-weight: bold;");
		HBox header = new HBox(8, title, spacer, badge);
		header.setAlignment(Pos.CENTER_LEFT);

		setup.setWrapText(true);
		setup.setStyle("-fx-font-size: 11px;");
		stats.setStyle("-fx-font-weight: bold;");
		lastAccess.setWrapText(true);
		lastAccess.setStyle("-fx-font-size: 11px;");

		table.setColumnResizePolicy(TableView.CONSTRAINED_RESIZE_POLICY_FLEX_LAST_COLUMN);
		table.setPlaceholder(new Label("Load a program to see the cache"));
		table.getColumns().add(column("LINE", 44, l -> String.valueOf(l.line())));
		table.getColumns().add(column("VALID", 50, l -> l.valid() ? "1" : "0"));
		table.getColumns().add(column("TAG (BLOCK #)", 90, l -> l.valid() ? String.valueOf(l.tag()) : ""));
		table.getColumns().add(column("BYTES", 70, l -> l.valid() ? l.firstByte() + "–" + l.lastByte() : ""));
		table.getColumns().add(column("LRU", 40, l -> l.valid() ? String.valueOf(l.lruRank()) : ""));
		table.getColumns().add(column("DATA (DOUBLES)", 140, this::data));
		table.setRowFactory(tv -> new TableRow<>() {
			@Override
			protected void updateItem(LruDataCache.LineView line, boolean empty) {
				super.updateItem(line, empty);
				getStyleClass().remove("row-head");
				if (!empty && line != null && line.valid() && line.lruRank() == 1)
					getStyleClass().add("row-head");
			}
		});
		VBox.setVgrow(table, Priority.ALWAYS);

		getChildren().addAll(header, setup, stats, lastAccess, table);
		clear();
	}

	void refresh(LruDataCache cache, Memory memory) {
		if (cache == null) {
			clear();
			return;
		}
		this.memory = memory;
		setup.setText(cache.cacheSizeBytes() + " B · " + cache.blockSizeBytes() + " B blocks · " + cache.lineCount()
				+ " lines · fully associative · LRU · write-through + write-allocate · hit " + cache.hitLatency()
				+ " cycle(s), miss " + cache.hitLatency() + " + " + cache.missPenalty());
		int total = cache.hits() + cache.misses();
		String rate = total == 0 ? "–" : Math.round(100.0 * cache.hits() / total) + "%";
		stats.setText("Hits " + cache.hits() + " · Misses " + cache.misses() + " · Hit rate " + rate + " · Evictions "
				+ cache.evictions());

		LruDataCache.AccessRecord a = cache.lastAccess();
		if (a == null) {
			lastAccess.setText("Last access: none yet (the cache starts empty).");
		} else {
			String text = "Last access: " + (a.write() ? "store" : "load") + " of " + a.sizeBytes() + " bytes at "
					+ a.address() + " → block " + cache.tagOf(a.address()) + ", offset " + cache.offsetOf(a.address())
					+ " · " + (a.hit() ? "HIT" : "MISS") + ", " + a.latency() + " cycle(s)";
			if (!a.evictedTags().isEmpty())
				text += " · evicted block " + a.evictedTags();
			lastAccess.setText(text);
		}
		long used = cache.lines().stream().filter(LruDataCache.LineView::valid).count();
		badge.setText(used == 0 ? "EMPTY" : used + "/" + cache.lineCount() + " LINES USED");

		table.setItems(FXCollections.observableArrayList(cache.lines()));
		table.refresh();
	}

	void clear() {
		memory = null;
		setup.setText("Fully associative · LRU replacement · write-through + write-allocate");
		stats.setText("Hits 0 · Misses 0");
		lastAccess.setText("The cache starts empty for every run.");
		badge.setText("EMPTY");
		table.getItems().clear();
	}

	/** Write-through keeps every cached block equal to memory, so the block's bytes are read from memory. */
	private String data(LruDataCache.LineView line) {
		if (!line.valid() || memory == null)
			return "";
		StringBuilder sb = new StringBuilder();
		for (int addr = line.firstByte(); addr + 8 <= line.lastByte() + 1 && addr + 8 <= memory.size(); addr += 8) {
			if (sb.length() > 0)
				sb.append(" | ");
			sb.append(LoadStoreBufferPanel.number(memory.readDouble(addr)));
		}
		if (sb.length() == 0) { // block smaller than a double: show the bytes
			for (int addr = line.firstByte(); addr <= line.lastByte() && addr < memory.size(); addr++)
				sb.append(String.format("%02X ", memory.getByte(addr)));
		}
		return sb.toString().trim();
	}

	private static TableColumn<LruDataCache.LineView, String> column(String name, double minWidth,
			Function<LruDataCache.LineView, String> value) {
		TableColumn<LruDataCache.LineView, String> col = new TableColumn<>(name);
		col.setCellValueFactory(c -> new ReadOnlyStringWrapper(value.apply(c.getValue())));
		col.setMinWidth(minWidth);
		col.setSortable(false);
		col.setReorderable(false);
		col.setCellFactory(ignored -> new javafx.scene.control.TableCell<>() {
			@Override
			protected void updateItem(String v, boolean empty) {
				super.updateItem(v, empty);
				setText(empty ? null : v);
				setTooltip(empty || v == null || v.isBlank() ? null : new Tooltip(v));
			}
		});
		return col;
	}
}
