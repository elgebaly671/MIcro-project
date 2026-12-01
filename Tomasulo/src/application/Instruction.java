package application;

public class Instruction {
	public final int id;
	public final int pcIndex;
	public final String rawText;
	public final Opcode opcode;

	public final String dest;
	public final String src1;
	public final String src2;
	public final Integer immediate;
	public final String targetLabel;

	public int issueCycle;
	public int execStartCycle;
	public int execEndCycle;
	public int writeBackCycle;

	public Instruction(int id, int pcIndex, String rawText, Opcode opcode, String dest, String src1, String src2,
			Integer immediate, String targetLabel) {
		this.id = id;
		this.pcIndex = pcIndex;
		this.rawText = rawText;
		this.opcode = opcode;
		this.dest = dest;
		this.src1 = src1;
		this.src2 = src2;
		this.immediate = immediate;
		this.targetLabel = targetLabel;
	}
	
	public Instruction(Instruction other) {
        this(other.id, other.pcIndex, other.rawText, other.opcode,
             other.dest, other.src1, other.src2, other.immediate, other.targetLabel);
        this.issueCycle = other.issueCycle;
        this.execStartCycle = other.execStartCycle;
        this.execEndCycle = other.execEndCycle;
        this.writeBackCycle = other.writeBackCycle;
    }
	
	// Helper to create a fresh dynamic instance when fetching inside a loop
    public Instruction copyWithNewId(int newDynamicId) {
        return new Instruction(newDynamicId, this.pcIndex, this.rawText, this.opcode,
                               this.dest, this.src1, this.src2, this.immediate, this.targetLabel);
    }

    @Override
    public String toString() {
        return rawText;
    }
}

