package application;

import java.util.function.Supplier;

/**
 * Part 5: one regular-pipeline run the user steps through, with Step Back.
 *
 * Same idea as the Tomasulo SimulationSession (Part 3): the pipeline is deterministic, so going
 * back to cycle c rebuilds the run from the program and config and replays c cycles. Registers,
 * memory, cache contents, LRU order and hit/miss counts are therefore exact for every cycle shown.
 */
public final class PipelineSession {

	private final ParsedProgram program;
	private final SimulationConfig config;
	private final Supplier<Memory> memoryFactory;
	private RegularPipeline current;

	public PipelineSession(ParsedProgram program, SimulationConfig config, Supplier<Memory> memoryFactory) {
		this.program = program;
		this.config = config.copy();
		this.memoryFactory = memoryFactory;
		this.current = fresh();
	}

	private RegularPipeline fresh() {
		return new RegularPipeline(program, config, memoryFactory);
	}

	public RegularPipeline current() {
		return current;
	}

	public void stepForward() {
		current.step();
	}

	/** Go back one cycle. Returns false at cycle 0. */
	public boolean stepBack() {
		if (current.cycle() == 0)
			return false;
		int target = current.cycle() - 1;
		RegularPipeline replay = fresh();
		while (replay.cycle() < target && !replay.isFinished())
			replay.step();
		current = replay;
		return true;
	}

	public void reset() {
		current = fresh();
	}

	public void runToEnd() {
		while (!current.isFinished())
			current.step();
	}
}
