package com.nakshatra.resume.parsing.extraction;

/** Fixed messages are safe to propagate. Parser errors can contain private document data. */
public final class ResumeTextExtractionException extends RuntimeException {
    public enum Reason {
        UNSUPPORTED_FORMAT("Only PDF and DOCX resume versions support text extraction"),
        UNREADABLE_DOCUMENT("The resume could not be read"),
        NO_TEXT("The resume has no extractable text"),
        LIMIT_EXCEEDED("The resume exceeds an extraction limit"),
        BUSY("Resume text extraction is temporarily at capacity");

        private final String message;

        Reason(String message) {
            this.message = message;
        }
    }

    private final Reason reason;

    public ResumeTextExtractionException(Reason reason) {
        super(reason.message);
        this.reason = reason;
    }

    public Reason reason() {
        return reason;
    }
}
