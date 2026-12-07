package application;

/**
 * What the load/store buffers need from the data cache (Person 5).
 *
 * The cache models timing and which blocks are present; the actual data
 * bytes always live in {@link Memory}, so values never go stale.
 */
public interface DataCache {

	/** Result of one access: how many execute cycles it takes and whether it hit. */
	record Access(int latency, boolean hit) {
	}

	/**
	 * Called once when a load/store starts its memory access. The cache updates its
	 * contents (brings the block in on a miss, updates LRU) and returns the latency:
	 * hit latency on a hit, hit latency + miss penalty on a miss.
	 *
	 * @param address   first byte accessed
	 * @param sizeBytes 4 (word / single) or 8 (double)
	 * @param isWrite   true for stores
	 */
	Access access(int address, int sizeBytes, boolean isWrite);
}
