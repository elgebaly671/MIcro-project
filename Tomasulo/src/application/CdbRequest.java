package application;

/**
 * A finished instruction asking to put its result on the Common Data Bus (Person 3 arbitrates).
 *
 * @param tag         producer tag, e.g. "L1"
 * @param value       result value
 * @param instruction the instruction (its id gives program order for arbitration)
 * @param readyCycle  first cycle in which it could write (useful for "oldest waiting first" policies)
 */
public record CdbRequest(String tag, double value, Instruction instruction, int readyCycle) {
}
