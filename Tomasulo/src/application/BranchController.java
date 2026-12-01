package application;

public interface BranchController {
	int getNextPC(int currentPC, Instruction fetchedInst);
}
