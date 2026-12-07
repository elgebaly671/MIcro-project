package application;

/**
 * What the load/store buffers need from the register files and register status (Person 2).
 *
 * All register values travel as double: integer registers hold whole numbers
 * (exact up to 2^53), FP registers hold the floating-point value.
 * Register names are the parser's upper-case names, e.g. "R1", "F4".
 */
public interface RegisterFileAccess {

	/** Tag of the station/buffer that will produce this register (Qi), or null if the value is ready. R0 is always ready. */
	String getProducerTag(String reg);

	/** Current value of the register. Only meaningful when getProducerTag(reg) is null. */
	double getValue(String reg);

	/** Rename: mark the register as waiting for the given tag (called when a load issues). */
	void setProducerTag(String reg, String tag);
}
