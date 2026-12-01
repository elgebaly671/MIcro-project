package application;

public interface ExecutionUnitDispatcher {
	boolean hasFreeSlot(StationType type);
	String dispatch(Instruction inst, int currentCycle);
}
