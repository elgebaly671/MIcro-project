package application;

import java.util.List;
import java.util.Map;

public class ParsedProgram {
	public final List<Instruction> instructions;
	public final Map<String, Integer> labelTable; // maps the branching labels to their pcIndex
	
	public ParsedProgram(List<Instruction> instructions, Map<String, Integer> labelTable) {
        this.instructions = instructions;
        this.labelTable = labelTable;
        }
}
