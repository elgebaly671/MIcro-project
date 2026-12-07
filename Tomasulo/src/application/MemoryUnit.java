package application;

/**
 * Person 3: what the clock needs from the load/store buffers (Person 4).
 *
 * The method names match LoadStoreUnit on the member4-load-store branch, so on integration day
 * it only needs "implements MemoryUnit" and a factory passed to SimulationSession.
 *
 * Per cycle the clock calls, in this order: dispatch (issue), executeStep, then the bus calls
 * getCdbRequests / onCdbGranted / receiveBroadcast.
 */
public interface MemoryUnit extends ExecutionUnitDispatcher, CommonDataBus.Producer, CommonDataBus.Listener {

	void executeStep(int cycle);

	/** True when no load or store is in flight. */
	boolean isIdle();

	/** Builds a fresh unit for a run (also used when Step Back replays a run). */
	@FunctionalInterface
	interface Factory {
		MemoryUnit create(SimulationConfig config, RegisterFiles registers);
	}
}
