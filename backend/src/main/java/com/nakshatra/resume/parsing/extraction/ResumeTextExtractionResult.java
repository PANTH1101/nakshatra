package com.nakshatra.resume.parsing.extraction;

/** Character count is measured in Unicode code points. Page count is null when unknown. */
public record ResumeTextExtractionResult(String text, Integer pageCount, int characterCount) {
    @Override
    public String toString() {
        return "ResumeTextExtractionResult[pageCount=" + pageCount + ", characterCount=" + characterCount + "]";
    }
}
