package io.github.k3n0su.aismp.security;

public record UntrustedText(String sanitized, String source, boolean wasModified) {

    static UntrustedText of(String sanitized, String source, boolean wasModified) {
        return new UntrustedText(sanitized, source, wasModified);
    }

    public boolean isEmpty() {
        return sanitized.isBlank();
    }

    public int length() {
        return sanitized.length();
    }

    public String toDelimitedBlock(String nonce) {
        return "[BEGIN UNTRUSTED " + source.toUpperCase(java.util.Locale.ROOT) + " " + nonce + "]\n"
                + sanitized + "\n"
                + "[END UNTRUSTED " + nonce + "]";
    }
}
