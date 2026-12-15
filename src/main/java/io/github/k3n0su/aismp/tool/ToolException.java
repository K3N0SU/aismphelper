package io.github.k3n0su.aismp.tool;

public class ToolException extends RuntimeException {

    private static final long serialVersionUID = 1L;

    private final boolean recoverable;

    public ToolException(String message) {
        this(message, true);
    }

    public ToolException(String message, boolean recoverable) {
        super(message);
        this.recoverable = recoverable;
    }

    public ToolException(String message, Throwable cause) {
        super(message, cause);
        this.recoverable = false;
    }

    public boolean isRecoverable() {
        return recoverable;
    }

    public static ToolException missingParameter(String name, String expected) {
        return new ToolException("The parameter '" + name + "' is required and must be "
                + expected + ". Supply it and try again.");
    }

    public static ToolException playerNotFound(String name) {
        return new ToolException("No player named '" + name + "' is online. "
                + "Check the spelling, or use a tool that works on offline players.", false);
    }

    public static ToolException worldNotFound(String name) {
        return new ToolException("There is no world named '" + name + "' on this server.", false);
    }

    public static ToolException notPossible(String reason) {
        return new ToolException(reason, false);
    }
}
