package application;

/**
 * Integration glue (Part 3 + Part 4 + Part 5): Person 4's LoadStoreUnit already has every method the clock's
 * MemoryUnit interface needs, so this class only declares that and builds the unit from the user's config.
 *
 * Cache (Part 5): the real fully associative LRU cache, sized from the user's config (cache size, block size,
 * hit latency, miss penalty). It starts empty for every run, and Step Back replays the run, so the cache
 * contents and hit/miss counts are always exact for the cycle shown.
 */
public final class LoadStoreMemoryUnit extends LoadStoreUnit implements MemoryUnit {

	private final LruDataCache cache;

	public LoadStoreMemoryUnit(SimulationConfig config, RegisterFiles registers) {
		this(config, registers, LruDataCache.fromConfig(config));
	}

	private LoadStoreMemoryUnit(SimulationConfig config, RegisterFiles registers, LruDataCache cache) {
		super(config.loadBuffers, config.storeBuffers, new Memory(), registers, cache);
		this.cache = cache;
	}

	/** The data cache, for the cache panel. */
	public LruDataCache getCache() {
		return cache;
	}
}
