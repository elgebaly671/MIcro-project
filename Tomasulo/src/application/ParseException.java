package application;

public class ParseException extends Exception{
	
	public ParseException(int lineNumber, String message) {
		super("Line "+lineNumber+": "+ message);
	}

}
