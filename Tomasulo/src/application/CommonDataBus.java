package application;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * Person 3: the Common Data Bus. One result is written per cycle (Lecture 11/12, slide 26).
 *
 * Each cycle the clock calls {@link #writeResult(int)}:
 *   1. every producer (reservation stations, load buffers) lists the finished results that want the bus;
 *   2. one winner is chosen by the configured policy;
 *   3. the winner's unit is told it was granted (it records the write cycle and frees its station/buffer);
 *   4. the value and tag are broadcast to EVERY listener (stations, load/store buffers, register file).
 *      Only entries waiting for that tag take it; the rest ignore it. Capturing is idempotent, so a unit
 *      that already captured its own result on grant is not affected by hearing it again.
 * Losers keep their result and ask again next cycle.
 *
 * Arbitration (SimulationConfig.CdbPolicy):
 *   UNBLOCK_FIRST (Practice Assignment 7, cycles 8 and 9):
 *     a) prefer the result after which the most waiting instructions have ALL their operands
 *        (they can start executing next cycle);
 *     b) on a tie, the result that has been ready the longest ("it was meant to publish earlier");
 *     c) still tied, the older instruction in program order (smaller dynamic id).
 *   OLDEST_FIRST: only rules b) and c).
 */
public final class CommonDataBus {

	/** A unit whose finished instructions write their result on the bus. */
	public interface Producer {
		List<CdbRequest> getCdbRequests(int cycle);

		void onCdbGranted(String tag, int cycle);
	}

	/** A unit that watches the bus for tags it is waiting on. */
	@FunctionalInterface
	public interface Listener {
		void receiveBroadcast(String tag, double value, int cycle);

		/**
		 * How many of this unit's waiting entries would have all their operands once this tag is
		 * broadcast. Used only for arbitration; units that cannot tell return 0.
		 */
		default int countReadyAfter(String tag) {
			return 0;
		}
	}

	/** What happened on the bus in one cycle, kept for the GUI and the step-by-step log. */
	public record Decision(int cycle, List<CdbRequest> candidates, CdbRequest winner, Map<String, Integer> wakes,
			String reason) {

		public boolean isIdle() {
			return winner == null;
		}

		/** Requests that wanted the bus but must wait for a later cycle. */
		public List<CdbRequest> losers() {
			return candidates.stream().filter(r -> r != winner).toList();
		}
	}

	private final List<Producer> producers;
	private final List<Listener> listeners;
	private final SimulationConfig.CdbPolicy policy;

	public CommonDataBus(List<Producer> producers, List<Listener> listeners, SimulationConfig.CdbPolicy policy) {
		this.producers = List.copyOf(producers);
		this.listeners = List.copyOf(listeners);
		this.policy = policy;
	}

	public Decision writeResult(int cycle) {
		List<CdbRequest> candidates = new ArrayList<>();
		Map<CdbRequest, Producer> owner = new LinkedHashMap<>();
		for (Producer producer : producers) {
			for (CdbRequest request : producer.getCdbRequests(cycle)) {
				candidates.add(request);
				owner.put(request, producer);
			}
		}
		if (candidates.isEmpty())
			return new Decision(cycle, List.of(), null, Map.of(), "");

		Map<String, Integer> wakes = new LinkedHashMap<>();
		for (CdbRequest request : candidates)
			wakes.put(request.tag(), countReadyAfter(request.tag()));

		CdbRequest winner = choose(candidates, wakes);
		String reason = explain(candidates, wakes, winner);

		owner.get(winner).onCdbGranted(winner.tag(), cycle);
		winner.instruction().writeBackCycle = cycle;
		for (Listener listener : listeners)
			listener.receiveBroadcast(winner.tag(), winner.value(), cycle);

		return new Decision(cycle, List.copyOf(candidates), winner, Map.copyOf(wakes), reason);
	}

	private int countReadyAfter(String tag) {
		int total = 0;
		for (Listener listener : listeners)
			total += listener.countReadyAfter(tag);
		return total;
	}

	private static final Comparator<CdbRequest> OLDEST = Comparator.comparingInt(CdbRequest::readyCycle)
			.thenComparingInt(r -> r.instruction().id);

	private CdbRequest choose(List<CdbRequest> candidates, Map<String, Integer> wakes) {
		Comparator<CdbRequest> order = OLDEST;
		if (policy == SimulationConfig.CdbPolicy.UNBLOCK_FIRST)
			order = Comparator.comparingInt((CdbRequest r) -> -wakes.get(r.tag())).thenComparing(OLDEST);
		return candidates.stream().min(order).orElseThrow();
	}

	private String explain(List<CdbRequest> candidates, Map<String, Integer> wakes, CdbRequest winner) {
		if (candidates.size() == 1)
			return winner.tag() + " is the only result ready, so it writes.";

		StringBuilder sb = new StringBuilder();
		List<String> names = candidates.stream().map(CdbRequest::tag).toList();
		sb.append(String.join(" and ", names)).append(names.size() == 2 ? " both" : " all").append(" want the bus. ");

		boolean unblock = policy == SimulationConfig.CdbPolicy.UNBLOCK_FIRST;
		int best = wakes.get(winner.tag());
		List<CdbRequest> tiedOnWakes = candidates.stream().filter(r -> wakes.get(r.tag()) == best).toList();
		if (unblock) {
			for (CdbRequest r : candidates)
				sb.append(r.tag()).append(" lets ").append(wakes.get(r.tag())).append(" instruction(s) start. ");
			if (tiedOnWakes.size() == 1)
				return sb.append(winner.tag()).append(" wins because it lets the most waiting instructions start.")
						.toString();
			sb.append("Tie. ");
		}

		List<CdbRequest> pool = unblock ? tiedOnWakes : candidates;
		long sameReady = pool.stream().filter(r -> r.readyCycle() == winner.readyCycle()).count();
		if (sameReady == 1)
			return sb.append(winner.tag()).append(" wins because it has been ready since cycle ")
					.append(winner.readyCycle()).append(" (earliest).").toString();
		return sb.append(winner.tag()).append(" wins because it is the oldest instruction in program order.")
				.toString();
	}
}
