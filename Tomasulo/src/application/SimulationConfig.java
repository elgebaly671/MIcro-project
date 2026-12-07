package application;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.EnumMap;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Person 3: every value the user can enter before a run (project PDF, "List of Variables").
 *
 * Defaults follow the lecture examples: Lecture 11/12 Example 1 (FP add 2, multiply 10,
 * divide 40, 3 add stations, 2 multiply stations, 3 load buffers) and Lecture 13
 * (first load misses for 8 cycles, later loads hit in 1, so hit latency 1 + miss penalty 7).
 *
 * Loads and stores have no latency field of their own: their memory access takes the cache
 * hit latency, plus the miss penalty on a miss.
 */
public final class SimulationConfig {

	/** How the CDB picks one result when several want to write in the same cycle. */
	public enum CdbPolicy {
		/** Practice Assignment 7: publish the result that lets the most waiting instructions start. */
		UNBLOCK_FIRST("Wakes the most waiting instructions first (PA7)"),
		/** Plain first-come-first-served: the result that has been waiting longest. */
		OLDEST_FIRST("Oldest ready result first");

		public final String label;

		CdbPolicy(String label) {
			this.label = label;
		}

		@Override
		public String toString() {
			return label;
		}
	}

	// Execution latencies in cycles
	public int fpAddLatency = 2;
	public int fpMulLatency = 10;
	public int fpDivLatency = 40;
	public int intAluLatency = 1;
	public int branchLatency = 1;

	// Number of stations / buffers / queue slots
	public int fpAddStations = 3;
	public int fpMulStations = 2;
	public int intStations = 2;
	public int loadBuffers = 3;
	public int storeBuffers = 3;
	public int queueSize = 8;

	// Data cache (sizes in bytes)
	public int cacheSizeBytes = 256;
	public int blockSizeBytes = 16;
	public int cacheHitLatency = 1;
	public int cacheMissPenalty = 7;

	public CdbPolicy cdbPolicy = CdbPolicy.UNBLOCK_FIRST;

	/** Safety stop so a wrong loop cannot run forever. */
	public int maxCycles = 5000;

	/** Starting register values, e.g. R1 = 80, F2 = 1.33. Registers not listed start at 0. */
	private final Map<String, Double> initialRegisters = new TreeMap<>(REGISTER_ORDER);

	private static final Pattern REGISTER = Pattern.compile("^([RF])([0-9]|[12][0-9]|3[01])$");
	private static final Comparator<String> REGISTER_ORDER = Comparator
			.comparing((String name) -> name.charAt(0) == 'R' ? 0 : 1)
			.thenComparingInt(name -> Integer.parseInt(name.substring(1)));

	public static SimulationConfig defaults() {
		return new SimulationConfig();
	}

	public SimulationConfig copy() {
		SimulationConfig c = new SimulationConfig();
		c.fpAddLatency = fpAddLatency;
		c.fpMulLatency = fpMulLatency;
		c.fpDivLatency = fpDivLatency;
		c.intAluLatency = intAluLatency;
		c.branchLatency = branchLatency;
		c.fpAddStations = fpAddStations;
		c.fpMulStations = fpMulStations;
		c.intStations = intStations;
		c.loadBuffers = loadBuffers;
		c.storeBuffers = storeBuffers;
		c.queueSize = queueSize;
		c.cacheSizeBytes = cacheSizeBytes;
		c.blockSizeBytes = blockSizeBytes;
		c.cacheHitLatency = cacheHitLatency;
		c.cacheMissPenalty = cacheMissPenalty;
		c.cdbPolicy = cdbPolicy;
		c.maxCycles = maxCycles;
		c.initialRegisters.putAll(initialRegisters);
		return c;
	}

	// ------------------------------------------------------------------ Registers

	public Map<String, Double> initialRegisters() {
		return java.util.Collections.unmodifiableMap(initialRegisters);
	}

	/** Set a starting value. R0 is always 0 and integer registers only hold whole numbers. */
	public void setInitialRegister(String name, double value) {
		String reg = name.trim().toUpperCase();
		if (!REGISTER.matcher(reg).matches())
			throw new IllegalArgumentException("Unknown register '" + name + "' (use R0-R31 or F0-F31)");
		if (reg.equals("R0")) {
			if (value != 0)
				throw new IllegalArgumentException("R0 is always 0");
			return;
		}
		if (reg.charAt(0) == 'R' && value != Math.rint(value))
			throw new IllegalArgumentException(reg + " is an integer register, so " + value + " is not allowed");
		if (value == 0)
			initialRegisters.remove(reg);
		else
			initialRegisters.put(reg, value);
	}

	/**
	 * Replace all starting values from text such as "R1 = 80" with one register per line
	 * (commas also separate). Lines starting with ; or // are comments.
	 */
	public void setInitialRegisters(String text) {
		Map<String, Double> backup = new TreeMap<>(initialRegisters);
		initialRegisters.clear();
		Pattern entry = Pattern.compile("^([A-Za-z]+\\d+)\\s*[=:]\\s*(-?[0-9]*\\.?[0-9]+(?:[eE]-?\\d+)?)$");
		String[] items = text.split("[\\n,]");
		try {
			for (int i = 0; i < items.length; i++) {
				String item = items[i].trim();
				if (item.isEmpty() || item.startsWith(";") || item.startsWith("//"))
					continue;
				Matcher m = entry.matcher(item);
				if (!m.matches())
					throw new IllegalArgumentException("Cannot read '" + item + "'. Write it like R1 = 80 or F2 = 1.5");
				setInitialRegister(m.group(1), Double.parseDouble(m.group(2)));
			}
		} catch (IllegalArgumentException e) {
			initialRegisters.clear();
			initialRegisters.putAll(backup);
			throw e;
		}
	}

	public String initialRegistersAsText() {
		StringBuilder sb = new StringBuilder();
		initialRegisters.forEach((reg, value) -> {
			String shown = reg.charAt(0) == 'R' ? String.valueOf(value.longValue()) : String.valueOf(value);
			sb.append(reg).append(" = ").append(shown).append('\n');
		});
		return sb.toString();
	}

	/** Load the starting values into a fresh register file. */
	public void applyTo(RegisterFiles registers) {
		initialRegisters.forEach((reg, value) -> {
			int index = Integer.parseInt(reg.substring(1));
			if (reg.charAt(0) == 'R')
				registers.setInitialInteger(index, value.longValue());
			else
				registers.setInitialFloat(index, value);
		});
	}

	// ------------------------------------------------------------------ Latencies

	/** Per-opcode latencies in the form ReservationStations (Part 2) expects. */
	public Map<Opcode, Integer> latencyMap() {
		Map<Opcode, Integer> map = new EnumMap<>(Opcode.class);
		for (Opcode op : Opcode.values()) {
			Integer latency = switch (op) {
			case ADD_D, SUB_D, ADD_S, SUB_S -> fpAddLatency;
			case MUL_D, MUL_S -> fpMulLatency;
			case DIV_D, DIV_S -> fpDivLatency;
			case ADD, SUB, ADDI, SUBI, DADD, DADDI, DSUB -> intAluLatency;
			case BNE, BEQ, BNEZ, BEQZ -> branchLatency;
			default -> null; // loads and stores: timed by the cache
			};
			if (latency != null)
				map.put(op, latency);
		}
		return map;
	}

	// ------------------------------------------------------------------ Validation

	/** Every problem with the current values, in plain words. Empty when the config can be used. */
	public List<String> validate() {
		List<String> errors = new ArrayList<>();
		atLeast(errors, "FP add/sub latency", fpAddLatency, 1);
		atLeast(errors, "FP multiply latency", fpMulLatency, 1);
		atLeast(errors, "FP divide latency", fpDivLatency, 1);
		atLeast(errors, "Integer ALU latency", intAluLatency, 1);
		atLeast(errors, "Branch latency", branchLatency, 1);
		atLeast(errors, "FP add/sub stations", fpAddStations, 1);
		atLeast(errors, "FP mul/div stations", fpMulStations, 1);
		atLeast(errors, "Integer stations", intStations, 1);
		atLeast(errors, "Load buffers", loadBuffers, 1);
		atLeast(errors, "Store buffers", storeBuffers, 1);
		atLeast(errors, "Instruction queue size", queueSize, 1);
		atLeast(errors, "Cache hit latency", cacheHitLatency, 1);
		atLeast(errors, "Cache miss penalty", cacheMissPenalty, 0);
		atLeast(errors, "Max cycles", maxCycles, 1);
		atLeast(errors, "Block size", blockSizeBytes, 1);
		atLeast(errors, "Cache size", cacheSizeBytes, 1);
		if (blockSizeBytes >= 1 && Integer.bitCount(blockSizeBytes) != 1)
			errors.add("Block size must be a power of 2 (e.g. 4, 8, 16, 32), got " + blockSizeBytes);
		if (blockSizeBytes >= 1 && cacheSizeBytes >= 1) {
			if (cacheSizeBytes < blockSizeBytes)
				errors.add("Cache size (" + cacheSizeBytes + ") must be at least one block (" + blockSizeBytes + ")");
			else if (cacheSizeBytes % blockSizeBytes != 0)
				errors.add("Cache size (" + cacheSizeBytes + ") must be a multiple of the block size ("
						+ blockSizeBytes + ")");
		}
		if (cdbPolicy == null)
			errors.add("Choose a CDB policy");
		return errors;
	}

	/** Number of blocks the fully associative cache can hold. */
	public int cacheBlocks() {
		return cacheSizeBytes / blockSizeBytes;
	}

	private static void atLeast(List<String> errors, String name, int value, int min) {
		if (value < min)
			errors.add(name + " must be at least " + min + ", got " + value);
	}
}
