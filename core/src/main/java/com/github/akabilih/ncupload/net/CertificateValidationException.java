package com.github.akabilih.ncupload.net;

/** The server's certificate chain was rejected. The message is meant to be shown on the camera screen. */
public class CertificateValidationException extends Exception {
    public CertificateValidationException(String message) {
        super(message);
    }

    public CertificateValidationException(String message, Throwable cause) {
        super(message, cause);
    }
}
