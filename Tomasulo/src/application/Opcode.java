package application;

public enum Opcode {
	// Floating-Point Arithmetic
	ADD_D(StationType.FP_ADD), SUB_D(StationType.FP_ADD), ADD_S(StationType.FP_ADD), SUB_S(StationType.FP_ADD),
	MUL_D(StationType.FP_MUL), DIV_D(StationType.FP_MUL), MUL_S(StationType.FP_MUL), DIV_S(StationType.FP_MUL),

	// Integer Arithmetic
	ADD(StationType.INT_ALU), SUB(StationType.INT_ALU), ADDI(StationType.INT_ALU), SUBI(StationType.INT_ALU),
	DADD(StationType.INT_ALU), DADDI(StationType.INT_ALU), DSUB(StationType.INT_ALU),

	// Loads & Stores
	LW(StationType.LOAD), LD(StationType.LOAD), L_S(StationType.LOAD), L_D(StationType.LOAD), SW(StationType.STORE),
	SD(StationType.STORE), S_S(StationType.STORE), S_D(StationType.STORE),

	// Branches
	BNE(StationType.BRANCH), BEQ(StationType.BRANCH), BNEZ(StationType.BRANCH), BEQZ(StationType.BRANCH);

	StationType stationType;

	Opcode(StationType stationType) {
		this.stationType = stationType;
	}

	public StationType getStationType() {
		return stationType;
	}
}
