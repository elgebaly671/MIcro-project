package application;

/**
 * Integration glue (Part 3 + Part 4): Person 4's LoadStoreUnit already has every method the clock's
 * MemoryUnit interface needs, so this class only declares that and builds the unit from the user's config.
 *
 * Cache: Person 4's MockDataCache (fully associative, never evicts) using the user's block size, hit
 * latency and miss penalty, until Person 5's real cache (with cache size and LRU) is integrated.
 * Replace the "new MockDataCache(...)" below with it then.
 */
public final class LoadStoreMemoryUnit extends LoadStoreUnit implements MemoryUnit {

	public LoadStoreMemoryUnit(SimulationConfig config, RegisterFiles registers) {
		super(config.loadBuffers, config.storeBuffers, new Memory(), registers,
				new MockDataCache(config.blockSizeBytes, config.cacheHitLatency, config.cacheMissPenalty));
	}
}
