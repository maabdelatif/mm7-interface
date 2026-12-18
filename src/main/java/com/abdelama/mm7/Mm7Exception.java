package com.abdelama.mm7;

/** The MMSC could not be reached, or sent back something that is not a valid MM7 response. */
public class Mm7Exception extends Exception {

    private static final long serialVersionUID = 1L;

    public Mm7Exception(String message) {
        super(message);
    }

    public Mm7Exception(String message, Throwable cause) {
        super(message, cause);
    }
}
