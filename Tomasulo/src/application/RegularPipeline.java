package application;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;
import java.util.function.Supplier;

/**
 * Part 5: the regular (in-order, no out-of-order execution) pipeline, IF ID EX MEM WB, cycle by cycle.
 *
 * The rules reproduce Practice Assignment 7 (a): 26 cycles for its six instructions.
 *
 * 1. IF and ID hold one instruction each. An instruction moves forward only when the stage ahead
 *    is free in that cycle. If it cannot, it stalls where it is ("-" in the timing table).
 * 2. Fetch: a new instruction enters IF when IF is free. After a branch is fetched, fetching stops
 *    until the branch resolves at the end of its EX; the next instruction (target or fall-through)
 *    is fetched in the cycle after that. There is no speculation in this mode.
 * 3. ID -> EX: an instruction leaves ID once all its source registers are available. A value is
 *    available in cycle t if it was produced before t, so forwarding lets a consumer start EX in the
 *    cycle after the producer's last EX cycle (PA7: MUL ends EX in 8, the dependent ADD starts in 9).
 *    A load's value is available after its last MEM cycle (load-use stall).
 *    Stores need their base and their value register before EX.
 * 4. EX units are fully pipelined, DIV.D included (clarification sheet 1.2), so a new operation can
 *    start every cycle and there is no structural stall in EX. Latencies come from the config:
 *    FP add/sub, FP multiply, FP divide, integer ALU, branch. Loads and stores spend 1 EX cycle
 *    computing the address (base + offset).
 * 5. MEM is a single stage used in program order. Loads and stores spend the cache time there
 *    (hit latency, or hit latency + miss penalty on a miss); other instructions pass through in 1 cycle.
 *    An instruction that has finished EX waits ("-") if MEM is busy or an older instruction has not
 *    reached MEM yet. Finishing in order means a short ADD can never overwrite a register before an
 *    older DIV that writes the same register (no WAW), and only one instruction is in WB per cycle.
 *    This is the "special hardware for structural hazard detection" of the clarification sheet.
 * 6. WB writes the register file. Values read in ID come from the register file, or are forwarded
 *    from the youngest older instruction that writes that register.
 */
public final class RegularPipeline {

	/** Loads and stores compute their address in one EX cycle. */
	public static final int ADDRESS_CYCLES = 1;

	public enum Stage {
		IF, ID, EX, MEM, WB, DONE
	}

	/** One row of the timing table: what the instruction did in each cycle ("IF", "ID", "1".."n", "M", "W", "-"). */
	public record TimingRow(int id, int pc, String instruction, Map<Integer, String> cells,
			Map<Integer, String> notes, Stage stage) {
		public String cell(int cycle) {
			return cells.getOrDefault(cycle, "");
		}

		public String note(int cycle) {
			return notes.getOrDefault(cycle, "");
		}
	}

	private final ParsedProgram program;
	private final SimulationConfig config;
	private final Map<Opcode, Integer> latencies;
	private final Memory memory;
	private final LruDataCache cache;
	private final long[] intRegs = new long[32];
	private final double[] fpRegs = new double[32];

	private final List<Dyn> fetched = new ArrayList<>();
	private final List<String> events = new ArrayList<>();
	private final List<String> log = new ArrayList<>();
	private Dyn pendingBranch;
	private boolean fetchBlockedThisCycle; // a branch resolved this cycle: fetch from the new PC next cycle
	private int pc;
	private int cycle;
	private boolean finished;
	private String stopReason = "";

	public RegularPipeline(ParsedProgram program, SimulationConfig config, Supplier<Memory> memoryFactory) {
		List<String> errors = config.validate();
		if (!errors.isEmpty())
			throw new IllegalArgumentException(String.join("\n", errors));
		this.program = program;
		this.config = config.copy();
		this.latencies = this.config.latencyMap();
		this.memory = memoryFactory.get();
		this.cache = LruDataCache.fromConfig(this.config);
		this.config.initialRegisters().forEach((reg, value) -> {
			int index = Integer.parseInt(reg.substring(1));
			if (reg.charAt(0) == 'R')
				intRegs[index] = value.longValue();
			else
				fpRegs[index] = value;
		});
		intRegs[0] = 0;
		if (program.instructions.isEmpty()) {
			finished = true;
			stopReason = "The program has no instructions.";
		}
	}

	// ------------------------------------------------------------------ one clock cycle

	/** Run one cycle. Returns false if the run had already finished. */
	public boolean step() {
		if (finished)
			return false;
		cycle++;
		events.clear();
		try {
			advanceInstructions();
			fetch();
		} catch (IllegalArgumentException e) {
			finished = true;
			stopReason = "Stopped in cycle " + cycle + ": " + e.getMessage();
			event(stopReason);
			return true;
		}
		if (pc >= program.instructions.size() && pendingBranch == null
				&& fetched.stream().allMatch(d -> d.stage == Stage.DONE || d.stage == Stage.WB)) {
			finished = true;
			stopReason = "Finished in " + cycle + " cycles.";
		} else if (cycle >= config.maxCycles) {
			finished = true;
			stopReason = "Stopped at the " + config.maxCycles + "-cycle limit (check the loop's exit condition).";
		}
		return true;
	}

	/** Move every instruction already in the pipeline, oldest first, so older ones free their stage first. */
	private void advanceInstructions() {
		int t = cycle;
		boolean memTaken = false;     // someone uses MEM in this cycle
		boolean olderNotInMem = false; // an older instruction has not reached MEM yet (MEM is in order)
		boolean idTaken = false;      // ID holds an instruction in this cycle
		boolean branchResolved = false;

		for (Dyn d : fetched) {
			switch (d.stage) {
			case DONE:
				break;
			case WB:
				d.stage = Stage.DONE;
				break;
			case MEM:
				if (d.memLeft > 0) {
					memoryCycle(d, t);
					memTaken = true;
				} else {
					writeBack(d, t);
				}
				break;
			case EX:
				if (d.exLeft > 0) {
					branchResolved |= executeCycle(d, t);
					olderNotInMem = true;
				} else if (!memTaken && !olderNotInMem) {
					enterMemory(d, t);
					memTaken = true;
				} else {
					stall(d, t, memTaken ? "finished EX, MEM is busy" : "finished EX, waits for an older instruction to reach MEM");
					olderNotInMem = true;
				}
				break;
			case ID:
				String missing = missingOperand(d, t);
				if (missing == null) {
					branchResolved |= enterExecute(d, t);
				} else {
					stall(d, t, "RAW: waits for " + missing);
					idTaken = true;
				}
				olderNotInMem = true;
				break;
			case IF:
				if (!idTaken) {
					d.stage = Stage.ID;
					d.cells.put(t, "ID");
					idTaken = true;
				} else {
					stall(d, t, "ID is busy");
				}
				olderNotInMem = true;
				break;
			}
		}
		if (branchResolved)
			fetchBlockedThisCycle = true;
	}

	private void fetch() {
		boolean blocked = fetchBlockedThisCycle;
		fetchBlockedThisCycle = false;
		boolean ifTaken = fetched.stream().anyMatch(d -> d.stage == Stage.IF);
		if (ifTaken || pc >= program.instructions.size())
			return;
		if (pendingBranch != null) {
			event("Fetch stalls: waiting for " + pendingBranch.inst.rawText + " to resolve");
			return;
		}
		if (blocked) {
			event("Fetch restarts next cycle at instruction " + pc + " (branch resolved this cycle)");
			return;
		}
		Instruction template = program.instructions.get(pc);
		Dyn d = new Dyn(fetched.size() + 1, template);
		d.stage = Stage.IF;
		d.cells.put(cycle, "IF");
		fetched.add(d);
		pc++;
		if (template.opcode.getStationType() == StationType.BRANCH)
			pendingBranch = d;
	}

	// ------------------------------------------------------------------ stages

	/** ID -> EX with the operands read now. Returns true if a 1-cycle branch resolved immediately. */
	private boolean enterExecute(Dyn d, int t) {
		Instruction inst = d.inst;
		d.src1 = read(d, inst.src1, t);
		d.src2 = read(d, inst.src2, t);
		StationType type = inst.opcode.getStationType();
		d.exTotal = (type == StationType.LOAD || type == StationType.STORE) ? ADDRESS_CYCLES
				: latencies.get(inst.opcode);
		d.exLeft = d.exTotal;
		d.stage = Stage.EX;
		return executeCycle(d, t);
	}

	/** One EX cycle. Returns true if a branch resolved in this cycle. */
	private boolean executeCycle(Dyn d, int t) {
		int done = d.exTotal - d.exLeft + 1;
		d.cells.put(t, String.valueOf(done));
		d.exLeft--;
		if (d.exLeft > 0)
			return false;
		return finishExecute(d, t);
	}

	private boolean finishExecute(Dyn d, int t) {
		Instruction inst = d.inst;
		switch (inst.opcode.getStationType()) {
		case FP_ADD, FP_MUL -> {
			double a = d.src1.doubleValue(), b = d.src2.doubleValue();
			d.result = switch (inst.opcode) {
			case ADD_D, ADD_S -> a + b;
			case SUB_D, SUB_S -> a - b;
			case MUL_D, MUL_S -> a * b;
			case DIV_D, DIV_S -> a / b;
			default -> throw new IllegalStateException(inst.opcode.toString());
			};
			d.readyCycle = t;
		}
		case INT_ALU -> {
			long a = d.src1.longValue();
			long b = inst.immediate != null ? inst.immediate : d.src2.longValue();
			d.result = switch (inst.opcode) {
			case ADD, ADDI, DADD, DADDI -> a + b;
			case SUB, SUBI, DSUB -> a - b;
			default -> throw new IllegalStateException(inst.opcode.toString());
			};
			d.readyCycle = t;
		}
		case LOAD, STORE -> d.address = (int) (d.src1.longValue() + inst.immediate);
		case BRANCH -> {
			boolean equal = d.src1.longValue() == d.src2.longValue();
			boolean taken = (inst.opcode == Opcode.BEQ || inst.opcode == Opcode.BEQZ) == equal;
			pc = taken ? program.labelTable.get(inst.targetLabel) : inst.pcIndex + 1;
			pendingBranch = null;
			d.notes.put(t, taken ? "taken" : "not taken");
			event(inst.rawText + " resolves: " + (taken ? "taken to " + inst.targetLabel : "not taken"));
			return true;
		}
		}
		return false;
	}

	private void enterMemory(Dyn d, int t) {
		d.stage = Stage.MEM;
		StationType type = d.inst.opcode.getStationType();
		if (type == StationType.LOAD || type == StationType.STORE) {
			int size = Memory.accessSize(d.inst.opcode);
			if (d.address < 0 || d.address + size > memory.size())
				throw new IllegalArgumentException(d.inst.rawText + " accesses address " + d.address
						+ ", outside memory 0.." + (memory.size() - 1));
			DataCache.Access access = cache.access(d.address, size, type == StationType.STORE);
			d.memTotal = access.latency();
			d.cacheHit = access.hit();
			String what = access.hit() ? "cache hit" : "cache miss";
			event(d.inst.rawText + ": " + what + " at address " + d.address + " (block " + cache.tagOf(d.address)
					+ "), " + d.memTotal + " cycle" + (d.memTotal == 1 ? "" : "s"));
		} else {
			d.memTotal = 1;
		}
		d.memLeft = d.memTotal;
		memoryCycle(d, t);
	}

	private void memoryCycle(Dyn d, int t) {
		int done = d.memTotal - d.memLeft + 1;
		d.cells.put(t, d.memTotal == 1 ? "M" : "M" + done);
		if (d.cacheHit != null && done == 1)
			d.notes.put(t, d.cacheHit ? "cache hit" : "cache miss");
		d.memLeft--;
		if (d.memLeft > 0)
			return;
		Opcode op = d.inst.opcode;
		if (op.getStationType() == StationType.LOAD) {
			double raw = memory.load(op, d.address);
			d.result = (op == Opcode.L_D || op == Opcode.L_S) ? (Number) raw : (Number) (long) raw;
			d.readyCycle = t;
		} else if (op.getStationType() == StationType.STORE) {
			memory.store(op, d.address, d.src2.doubleValue()); // write-through: memory is updated now
			event(d.inst.rawText + " writes memory bytes " + d.address + ".." + (d.address + Memory.accessSize(op) - 1));
		}
	}

	private void writeBack(Dyn d, int t) {
		d.stage = Stage.WB;
		d.cells.put(t, "W");
		String dest = d.inst.dest;
		if (dest == null || dest.equals("R0"))
			return;
		int index = Integer.parseInt(dest.substring(1));
		if (dest.charAt(0) == 'F')
			fpRegs[index] = d.result.doubleValue();
		else
			intRegs[index] = d.result.longValue();
	}

	private void stall(Dyn d, int t, String reason) {
		d.cells.put(t, "-");
		d.notes.put(t, reason);
		event(d.inst.rawText + " stalls in " + d.stage + ": " + reason);
	}

	// ------------------------------------------------------------------ operands and forwarding

	/** The first source register that is not available in cycle t, or null if all are. */
	private String missingOperand(Dyn d, int t) {
		for (String reg : new String[] { d.inst.src1, d.inst.src2 })
			if (reg != null && read(d, reg, t) == null)
				return reg;
		return null;
	}

	/**
	 * Value of a register for an instruction that wants to start EX in cycle t: forwarded from the
	 * youngest older instruction that writes it, or read from the register file. Null if not ready.
	 */
	private Number read(Dyn reader, String reg, int t) {
		if (reg == null || reg.equals("R0"))
			return 0L;
		Dyn producer = null;
		for (Dyn d : fetched) {
			if (d.id >= reader.id)
				break;
			if (reg.equals(d.inst.dest))
				producer = d;
		}
		if (producer != null && producer.stage != Stage.DONE) {
			if (producer.readyCycle == 0 || producer.readyCycle >= t)
				return null;
			return producer.result;
		}
		int index = Integer.parseInt(reg.substring(1));
		return reg.charAt(0) == 'F' ? (Number) fpRegs[index] : (Number) intRegs[index];
	}

	private void event(String text) {
		events.add(text);
		log.add("Cycle " + cycle + ": " + text);
	}

	// ------------------------------------------------------------------ for the GUI and the tests

	public int cycle() {
		return cycle;
	}

	public int pc() {
		return pc;
	}

	public boolean isFinished() {
		return finished;
	}

	public String stopReason() {
		return stopReason;
	}

	public LruDataCache cache() {
		return cache;
	}

	public Memory memory() {
		return memory;
	}

	public SimulationConfig config() {
		return config;
	}

	public long intRegister(int index) {
		return intRegs[index];
	}

	public double fpRegister(int index) {
		return fpRegs[index];
	}

	/** What happened in the last cycle (stalls, cache hits and misses, branch outcomes). */
	public List<String> events() {
		return List.copyOf(events);
	}

	/** Every event since cycle 1. */
	public List<String> log() {
		return Collections.unmodifiableList(log);
	}

	public List<TimingRow> timingRows() {
		List<TimingRow> rows = new ArrayList<>();
		for (Dyn d : fetched)
			rows.add(new TimingRow(d.id, d.inst.pcIndex, d.inst.rawText, Collections.unmodifiableMap(d.cells),
					Collections.unmodifiableMap(d.notes), d.stage));
		return rows;
	}

	/** The instruction in each stage right now, e.g. "EX" -> ["MUL.D F2, F0, F4"]. */
	public Map<Stage, List<String>> stageContents() {
		Map<Stage, List<String>> map = new TreeMap<>();
		for (Stage s : Stage.values())
			if (s != Stage.DONE)
				map.put(s, new ArrayList<>());
		for (Dyn d : fetched)
			if (d.stage != Stage.DONE)
				map.get(d.stage).add(d.inst.rawText + ("-".equals(d.cells.get(cycle)) ? " (stalled)" : ""));
		return map;
	}

	/** One instruction instance in flight (a loop body fetched twice gives two of these). */
	private static final class Dyn {
		final int id;
		final Instruction inst;
		Stage stage;
		final Map<Integer, String> cells = new TreeMap<>();
		final Map<Integer, String> notes = new TreeMap<>();
		Number src1, src2, result;
		int exTotal, exLeft, memTotal, memLeft, address;
		int readyCycle; // cycle in which the result was produced (0 = not yet)
		Boolean cacheHit;

		Dyn(int id, Instruction inst) {
			this.id = id;
			this.inst = inst;
		}
	}
}
