package com.github.akabilih.ncupload.config;

import java.io.IOException;

/** The settings could not be saved: the camera's internal memory (/data) is full. The old ones are kept. */
public final class InternalFullException extends IOException {
    public InternalFullException(String message) {
        super(message);
    }
}
