package application;

/**
 * Person 3: one run the user is stepping through, with Step Back.
 *
 * Step Back works by REPLAY instead of saving copies of every unit: the simulator is
 * deterministic (same program + same config = same cycles), so going back to cycle c means
 * building a fresh simulator and running it c cycles. This is always exact, and it does not
 * depend on every unit (stations, buffers, cache, predictor) having a correct deep copy.
 * Programs in this course run for at most a few hundred cycles, so replaying is instant.
 */
public final class SimulationSession {

	private final ParsedProgram program;
	private final SimulationConfig config;
	private final MemoryUnit.Factory memoryFactory;
	private TomasuloSimulator current;

	public SimulationSession(ParsedProgram program, SimulationConfig config, MemoryUnit.Factory memoryFactory) {
		this.program = program;
		this.config = config.copy();
		this.memoryFactory = memoryFactory;
		this.current = fresh();
	}

	private TomasuloSimulator fresh() {
		return new TomasuloSimulator(program, config, memoryFactory);
	}

	public TomasuloSimulator current() {
		return current;
	}

	public TomasuloSimulator.CycleReport stepForward() {
		return current.step();
	}

	/** Go back one cycle. Returns false at cycle 0. */
	public boolean stepBack() {
		if (current.cycle() == 0)
			return false;
		goTo(current.cycle() - 1);
		return true;
	}

	/** Rebuild the run and stop at the given cycle (or earlier if the program ends first). */
	public void goTo(int targetCycle) {
		TomasuloSimulator replay = fresh();
		while (replay.cycle() < targetCycle && !replay.isFinished())
			replay.step();
		current = replay;
	}

	public void reset() {
		current = fresh();
	}

	public void runToEnd() {
		while (!current.isFinished())
			current.step();
	}
}
