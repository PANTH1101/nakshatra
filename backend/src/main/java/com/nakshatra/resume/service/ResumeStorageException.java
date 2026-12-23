package com.nakshatra.resume.service;

public class ResumeStorageException extends RuntimeException {
    public ResumeStorageException(Throwable cause) {
        super("Resume storage is unavailable. Please try again.", cause);
    }
}
