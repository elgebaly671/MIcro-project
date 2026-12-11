package application;

import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;

/**
 * Person 6: 2-bit saturating counter branch predictor implementing {@link BranchController}.
 *
 * Each branch PC maintains a 2-bit state machine:
 *   00 (STRONGLY_NOT_TAKEN) -> predicts Not Taken
 *   01 (WEAKLY_NOT_TAKEN)   -> predicts Not Taken
 *   10 (WEAKLY_TAKEN)       -> predicts Taken
 *   11 (STRONGLY_TAKEN)     -> predicts Taken (initial state per CMS clarification notes & Lec 10)
 */
public final class TwoBitBranchPredictor implements BranchController {

	public enum State {
		STRONGLY_NOT_TAKEN("00", "Strongly Not Taken", false),
		WEAKLY_NOT_TAKEN("01", "Weakly Not Taken", false),
		WEAKLY_TAKEN("10", "Weakly Taken", true),
		STRONGLY_TAKEN("11", "Strongly Taken", true);

		private final String bits;
		private final String label;
		private final boolean taken;

		State(String bits, String label, boolean taken) {
			this.bits = bits;
			this.label = label;
			this.taken = taken;
		}

		public String bits() {
			return bits;
		}

		public String label() {
			return label;
		}

		public boolean predictsTaken() {
			return taken;
		}

		public State next(boolean actualTaken) {
			return switch (this) {
			case STRONGLY_NOT_TAKEN -> actualTaken ? WEAKLY_NOT_TAKEN : STRONGLY_NOT_TAKEN;
			case WEAKLY_NOT_TAKEN -> actualTaken ? WEAKLY_TAKEN : STRONGLY_NOT_TAKEN;
			case WEAKLY_TAKEN -> actualTaken ? STRONGLY_TAKEN : WEAKLY_NOT_TAKEN;
			case STRONGLY_TAKEN -> actualTaken ? STRONGLY_TAKEN : WEAKLY_TAKEN;
			};
		}
	}

	public record PredictorRow(int pc, String instruction, String bits, String stateLabel,
			String prediction, int predictions, int hits, int mispredictions) {
	}

	public record Resolution(boolean predictedTaken, boolean actualTaken, boolean mispredicted,
			int correctPC, State previousState, State newState) {
	}

	private record PendingPrediction(int pc, String rawText, boolean predictedTaken,
			int fallThroughPC, int targetPC) {
	}

	private static final class Entry {
		private final int pc;
		private final String instruction;
		private State state = State.STRONGLY_TAKEN;
		private int predictions;
		private int hits;
		private int mispredictions;

		private Entry(int pc, String instruction) {
			this.pc = pc;
			this.instruction = instruction;
		}

		private PredictorRow view() {
			return new PredictorRow(pc, instruction, state.bits(), state.label(),
					state.predictsTaken() ? "Taken" : "Not Taken",
					predictions, hits, mispredictions);
		}
	}

	private final Map<String, Integer> labelTable;
	private final Map<Integer, Entry> entries = new LinkedHashMap<>();
	private final Map<Integer, PendingPrediction> pendingPredictions = new HashMap<>();

	public TwoBitBranchPredictor(Map<String, Integer> labelTable) {
		this.labelTable = Map.copyOf(Objects.requireNonNull(labelTable));
	}

	@Override
	public int getNextPC(int currentPC, Instruction fetchedInst) {
		if (fetchedInst == null || fetchedInst.opcode.getStationType() != StationType.BRANCH) {
			return currentPC + 1;
		}

		Integer targetPC = labelTable.get(fetchedInst.targetLabel);
		if (targetPC == null) {
			throw new IllegalStateException("Unknown branch target label: " + fetchedInst.targetLabel);
		}

		Entry entry = entries.computeIfAbsent(fetchedInst.pcIndex,
				pc -> new Entry(pc, fetchedInst.rawText));
		boolean predictTaken = entry.state.predictsTaken();

		pendingPredictions.put(fetchedInst.id, new PendingPrediction(
				fetchedInst.pcIndex, fetchedInst.rawText, predictTaken, currentPC + 1, targetPC));

		return predictTaken ? targetPC : currentPC + 1;
	}

	public boolean isPredictedTaken(int instructionId) {
		PendingPrediction pending = pendingPredictions.get(instructionId);
		return pending != null && pending.predictedTaken();
	}

	public Resolution resolve(Instruction branchInst, boolean actualTaken) {
		PendingPrediction pending = pendingPredictions.remove(branchInst.id);
		Integer resolvedTarget = labelTable.get(branchInst.targetLabel);
		int fallThroughPC = pending != null ? pending.fallThroughPC() : branchInst.pcIndex + 1;
		int targetPC = pending != null ? pending.targetPC()
				: (resolvedTarget != null ? resolvedTarget : branchInst.pcIndex + 1);
		boolean predictedTaken = pending != null ? pending.predictedTaken()
				: State.STRONGLY_TAKEN.predictsTaken();

		Entry entry = entries.computeIfAbsent(branchInst.pcIndex,
				pc -> new Entry(pc, branchInst.rawText));
		State oldState = entry.state;
		boolean mispredicted = actualTaken != predictedTaken;

		entry.predictions++;
		if (mispredicted) {
			entry.mispredictions++;
		} else {
			entry.hits++;
		}
		entry.state = oldState.next(actualTaken);

		int correctPC = actualTaken ? targetPC : fallThroughPC;
		return new Resolution(predictedTaken, actualTaken, mispredicted, correctPC, oldState, entry.state);
	}

	public void discardPending(int branchInstructionId) {
		pendingPredictions.remove(branchInstructionId);
	}

	public List<PredictorRow> rows() {
		List<PredictorRow> result = new ArrayList<>(entries.size());
		for (Entry entry : entries.values()) {
			result.add(entry.view());
		}
		return Collections.unmodifiableList(result);
	}

	public int totalPredictions() {
		int total = 0;
		for (Entry entry : entries.values()) total += entry.predictions;
		return total;
	}

	public int totalHits() {
		int total = 0;
		for (Entry entry : entries.values()) total += entry.hits;
		return total;
	}

	public int totalMispredictions() {
		int total = 0;
		for (Entry entry : entries.values()) total += entry.mispredictions;
		return total;
	}

	public State stateForPC(int pc) {
		Entry entry = entries.get(pc);
		return entry == null ? State.STRONGLY_TAKEN : entry.state;
	}
}
