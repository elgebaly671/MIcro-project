package application;

import java.util.HashMap;
import java.util.Map;

/**
 * Stand-in for Person 2's register files + register status, so the load/store unit
 * can be tested on its own. Replace with the real register file on integration day.
 */
public class MockRegisterFile implements RegisterFileAccess {
	private final Map<String, Double> values = new HashMap<>();
	private final Map<String, String> tags = new HashMap<>();

	public MockRegisterFile() {
	}

	/** Copy for Step Back snapshots. */
	public MockRegisterFile(MockRegisterFile other) {
		values.putAll(other.values);
		tags.putAll(other.tags);
	}

	@Override
	public String getProducerTag(String reg) {
		if (reg.equals("R0"))
			return null;
		return tags.get(reg);
	}

	@Override
	public double getValue(String reg) {
		if (reg.equals("R0"))
			return 0;
		return values.getOrDefault(reg, 0.0);
	}

	@Override
	public void setProducerTag(String reg, String tag) {
		if (!reg.equals("R0"))
			tags.put(reg, tag);
	}

	public void setValue(String reg, double value) {
		values.put(reg, value);
	}

	/** A CDB broadcast: every register waiting on this tag takes the value. */
	public void broadcast(String tag, double value) {
		tags.entrySet().removeIf(entry -> {
			if (entry.getValue().equals(tag)) {
				values.put(entry.getKey(), value);
				return true;
			}
			return false;
		});
	}
}
