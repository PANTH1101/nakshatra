package com.nakshatra.resume.parsing.service;

import com.nakshatra.resume.parsing.dto.ResumeCandidateDraft;
import com.nakshatra.resume.parsing.extraction.ResumeTextExtractionResult;

@FunctionalInterface
public interface ResumeCandidateGenerator {
    ResumeCandidateDraft generate(ResumeTextExtractionResult extraction);
}
