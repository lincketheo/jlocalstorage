package com.theolincke.jlocalstorage.bytesdb;

public class BytesDBException extends Exception {
    private final boolean mRecoverable;

    public BytesDBException(String message, Throwable cause) {
        this(message, true, cause);
    }

    public BytesDBException(String message, Boolean recoverable, Throwable cause) {
        super(message, cause);
        mRecoverable = recoverable;
    }

    public BytesDBException(String message) {
        this(message, true);
    }

    public BytesDBException(String message, Boolean recoverable) {
        super(message);
        mRecoverable = recoverable;
    }


    public boolean isRecoverable() {
        return mRecoverable;
    }
}
