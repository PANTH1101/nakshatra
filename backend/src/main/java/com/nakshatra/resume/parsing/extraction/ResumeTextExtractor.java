package com.nakshatra.resume.parsing.extraction;

import java.util.UUID;

public interface ResumeTextExtractor {
    /**
     * Extracts text from one verified version owned by the caller. The owner must come from trusted
     * authentication or an authorized internal workflow.
     */
    ResumeTextExtractionResult extract(UUID owner, UUID resumeId, UUID versionId);
}
