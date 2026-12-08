package application;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

/**
 * Person 3: the clock. One call to {@link #step()} is one clock cycle.
 *
 * Order inside a cycle (matches the lecture tables and Practice Assignment 7):
 *   1. ISSUE   - the head of the instruction queue goes to a free station/buffer (Person 1 + 2/4).
 *                No free one = structural stall, the head stays in the queue.
 *   2. EXECUTE - every station/buffer whose operands are ready runs one more cycle. An instruction
 *                issued in cycle t starts in t+1 at the earliest; a value received on the CDB in
 *                cycle w is usable in w+1 (the 1-cycle CDB latency, Lecture 11/12 slide 26).
 *   3. WRITE   - the CDB writes ONE finished result (see CommonDataBus for who wins). An instruction
 *                that finished executing in cycle e writes in e+1 at the earliest. The station it
 *                frees can only be used by an issue in the next cycle (PA7: A2 writes in 9, the
 *                stalled ADD issues in 10).
 *   4. FETCH   - one instruction enters the queue if there is room.
 *
 * Branches (until Person 6 adds the 2-bit predictor and flush): after a branch is fetched, fetching
 * stops until the branch resolves in its station, then continues at the target (taken) or the next
 * instruction (not taken). Nothing is fetched down a wrong path, so nothing has to be flushed.
 */
public final class TomasuloSimulator {

	/** One line of the timing table (Issue / Execute / Write result). 0 = not reached yet. */
	public record TimingRow(int id, int pc, String instruction, String unit, int issue, int execStart,
			int execEnd, int write, String status) {
	}

	/** What happened in one cycle, for the status bar and the log. */
	public record CycleReport(int cycle, String issue, CommonDataBus.Decision cdb, List<String> events) {

		public String summary() {
			StringBuilder sb = new StringBuilder("Cycle ").append(cycle).append(" — ").append(issue);
			if (!cdb.isIdle()) {
				sb.append(" | CDB: ").append(cdb.winner().tag()).append(" writes ")
						.append(formatValue(cdb.winner().value()));
				if (!cdb.losers().isEmpty())
					sb.append(" (").append(String.join(", ", cdb.losers().stream().map(CdbRequest::tag).toList()))
							.append(" wait)");
			}
			for (String e : events)
				sb.append(" | ").append(e);
			return sb.toString();
		}
	}

	private final ParsedProgram program;
	private final SimulationConfig config;
	private final RegisterFiles registers;
	private final ReservationStations stations;
	private final MemoryUnit memoryUnit; // null until Person 4 is integrated
	private final InstructionQueueManager queue;
	private final CommonDataBus bus;

	private final List<Instruction> issued = new ArrayList<>();
	private final Map<Instruction, String> unitTags = new HashMap<>();
	private final Map<Instruction, String> notes = new HashMap<>();
	private final List<CycleReport> reports = new ArrayList<>();

	private int cycle;
	private Instruction unresolvedBranch;
	private String stopReason;

	public TomasuloSimulator(ParsedProgram program, SimulationConfig config, MemoryUnit.Factory memoryFactory) {
		List<String> errors = config.validate();
		if (!errors.isEmpty())
			throw new IllegalArgumentException(String.join("\n", errors));
		this.program = program;
		this.config = config.copy();

		registers = new RegisterFiles();
		this.config.applyTo(registers);
		stations = new ReservationStations(registers, config.fpAddStations, config.fpMulStations,
				config.intStations, config.latencyMap());
		memoryUnit = memoryFactory == null ? null : memoryFactory.create(this.config, registers);
		queue = new InstructionQueueManager(program, config.queueSize);

		List<CommonDataBus.Producer> producers = new ArrayList<>();
		List<CommonDataBus.Listener> listeners = new ArrayList<>();
		producers.add(stationsAsProducer());
		listeners.add(stationsAsListener());
		listeners.add((tag, value, c) -> registers.receiveBroadcast(tag, value));
		if (memoryUnit != null) {
			producers.add(memoryUnit);
			listeners.add(memoryUnit);
		}
		bus = new CommonDataBus(producers, listeners, config.cdbPolicy);

		fetch(); // cycle 0: the first instruction is already waiting in the queue
		if (program.instructions.isEmpty())
			stopReason = "The program is empty.";
	}

	// ------------------------------------------------------------------ The cycle

	public CycleReport step() {
		if (isFinished())
			throw new IllegalStateException(stopReason);
		cycle++;
		List<String> events = new ArrayList<>();

		// 1. Issue
		String issueText;
		Instruction head = queue.getQueuedInstructions().isEmpty() ? null : queue.getQueuedInstructions().get(0);
		boolean blockedOnMissingUnit = head != null && unitFor(head.opcode.getStationType()) == null;
		if (blockedOnMissingUnit) {
			issueText = "'" + head.rawText + "' needs the load/store buffers, which are not connected yet (Part 4)";
		} else {
			IssueResult issue = queue.issueStep(cycle, dispatcher);
			issueText = issue.message;
			if (issue.status == IssueResult.Status.ISSUED) {
				issued.add(issue.instruction);
				unitTags.put(issue.instruction, issue.assignedTag);
				issueText = "Issued '" + issue.instruction.rawText + "' to " + issue.assignedTag;
			} else if (issue.status == IssueResult.Status.STALLED) {
				issueText = issue.message + " for '" + head.rawText + "'";
			} else {
				issueText = "Nothing to issue";
			}
		}

		// 2. Execute
		for (ReservationStations.BranchResult branch : stations.executeStep(cycle))
			resolveBranch(branch, events);
		if (memoryUnit != null)
			memoryUnit.executeStep(cycle);

		// 3. Write result (one per cycle)
		CommonDataBus.Decision decision = bus.writeResult(cycle);

		// 4. Fetch
		fetch();

		if (stopReason == null && isDrained())
			stopReason = "Finished in " + cycle + " cycles.";
		else if (stopReason == null && blockedOnMissingUnit && stations.isIdle())
			stopReason = "Stopped: " + issueText + ".";
		else if (stopReason == null && cycle >= config.maxCycles)
			stopReason = "Stopped after " + cycle + " cycles (the max-cycles limit). Check the loop exit condition.";

		CycleReport report = new CycleReport(cycle, issueText, decision, List.copyOf(events));
		reports.add(report);
		return report;
	}

	private void fetch() {
		if (unresolvedBranch != null || queue.getQueuedInstructions().size() >= config.queueSize)
			return;
		Instruction fetched = queue.fetchNext(null);
		if (fetched != null && fetched.opcode.getStationType() == StationType.BRANCH)
			unresolvedBranch = fetched;
	}

	private void resolveBranch(ReservationStations.BranchResult branch, List<String> events) {
		Instruction inst = branch.instruction();
		unresolvedBranch = null;
		notes.put(inst, branch.taken() ? "Taken" : "Not taken");
		if (branch.taken()) {
			queue.flushAndRedirect(program.labelTable.get(inst.targetLabel));
			events.add("'" + inst.rawText + "' taken, fetching from " + inst.targetLabel);
		} else {
			events.add("'" + inst.rawText + "' not taken");
		}
	}

	private boolean isDrained() {
		return queue.isProgramFinished() && unresolvedBranch == null && stations.isIdle()
				&& (memoryUnit == null || memoryUnit.isIdle());
	}

	// ------------------------------------------------------------------ Wiring

	private ExecutionUnitDispatcher unitFor(StationType type) {
		return switch (type) {
		case FP_ADD, FP_MUL, INT_ALU, BRANCH -> stations;
		case LOAD, STORE -> memoryUnit;
		};
	}

	/** Sends each instruction to the unit that owns its station type. */
	private final ExecutionUnitDispatcher dispatcher = new ExecutionUnitDispatcher() {
		@Override
		public boolean hasFreeSlot(StationType type) {
			ExecutionUnitDispatcher unit = unitFor(type);
			return unit != null && unit.hasFreeSlot(type);
		}

		@Override
		public String issueStallReason(Instruction inst) {
			// Ask the owning unit, so the load/store buffers can also stall on an address clash.
			return unitFor(inst.opcode.getStationType()).issueStallReason(inst);
		}

		@Override
		public String dispatch(Instruction inst, int currentCycle) {
			return unitFor(inst.opcode.getStationType()).dispatch(inst, currentCycle);
		}
	};

	private CommonDataBus.Producer stationsAsProducer() {
		return new CommonDataBus.Producer() {
			@Override
			public List<CdbRequest> getCdbRequests(int c) {
				return stations.getCdbRequests(c);
			}

			@Override
			public void onCdbGranted(String tag, int c) {
				stations.onCdbGranted(tag, c);
			}
		};
	}

	private CommonDataBus.Listener stationsAsListener() {
		return new CommonDataBus.Listener() {
			@Override
			public void receiveBroadcast(String tag, double value, int c) {
				stations.receiveBroadcast(tag, value, c);
			}

			@Override
			public int countReadyAfter(String tag) {
				int ready = 0;
				for (ReservationStations.StationView s : stations.rows()) {
					boolean waitsOnTag = tag.equals(s.qj()) || tag.equals(s.qk());
					boolean jOk = s.qj() == null || tag.equals(s.qj());
					boolean kOk = s.qk() == null || tag.equals(s.qk());
					if (waitsOnTag && jOk && kOk)
						ready++;
				}
				return ready;
			}
		};
	}

	// ------------------------------------------------------------------ Queries for the GUI

	public int cycle() {
		return cycle;
	}

	public boolean isFinished() {
		return stopReason != null;
	}

	/** Why the run stopped (finished, needs Part 4, max cycles), or null while running. */
	public String stopReason() {
		return stopReason;
	}

	public RegisterFiles registers() {
		return registers;
	}

	public ReservationStations stations() {
		return stations;
	}

	public MemoryUnit memoryUnit() {
		return memoryUnit;
	}

	public InstructionQueueManager queue() {
		return queue;
	}

	public SimulationConfig config() {
		return config.copy();
	}

	public List<CycleReport> reports() {
		return List.copyOf(reports);
	}

	public CycleReport lastReport() {
		return reports.isEmpty() ? null : reports.get(reports.size() - 1);
	}

	/** Every issued instruction in program (issue) order with its cycles. */
	public List<TimingRow> timingRows() {
		List<TimingRow> rows = new ArrayList<>();
		for (Instruction inst : issued) {
			rows.add(new TimingRow(inst.id, inst.pcIndex, inst.rawText, unitTags.get(inst), inst.issueCycle,
					inst.execStartCycle, inst.execEndCycle, inst.writeBackCycle, status(inst)));
		}
		return rows;
	}

	private String status(Instruction inst) {
		if (notes.containsKey(inst))
			return notes.get(inst);
		if (inst.writeBackCycle > 0)
			return "Written";
		if (inst.execEndCycle > 0)
			return "Waiting for CDB";
		if (inst.execStartCycle > 0)
			return "Executing";
		return "Waiting for operands";
	}

	static String formatValue(double v) {
		if (v == Math.rint(v) && Math.abs(v) < 1e15)
			return String.valueOf((long) v);
		return String.format("%.4f", v).replaceAll("0+$", "").replaceAll("\\.$", "");
	}
}
