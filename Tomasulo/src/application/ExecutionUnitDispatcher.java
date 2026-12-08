package application;

public interface ExecutionUnitDispatcher {
	boolean hasFreeSlot(StationType type);
	String dispatch(Instruction inst, int currentCycle);

	/**
	 * Why this instruction cannot issue this cycle, or null if it can.
	 * Default: only the structural check (a free station/buffer of its type).
	 * The load/store buffers (Person 4) add the address-clash check from Lecture 13 part 2:
	 * a load/store whose address clashes with an uncompleted one in the buffers is not issued.
	 */
	default String issueStallReason(Instruction inst) {
		StationType type = inst.opcode.getStationType();
		return hasFreeSlot(type) ? null : "no free " + type + " station";
	}
}
