package com.nakshatra.application.entity;

import com.nakshatra.common.exception.ConflictException;

public enum ApplicationStatus {
    SUBMITTED, UNDER_REVIEW, SHORTLISTED, REJECTED, WITHDRAWN, HIRED;

    public boolean terminal() {
        return this == REJECTED || this == WITHDRAWN || this == HIRED;
    }

    public void requireTransition(ApplicationStatus target, boolean recruiter) {
        boolean allowed = !terminal() && (recruiter
                ? target == REJECTED || (this == SUBMITTED && target == UNDER_REVIEW)
                    || (this == UNDER_REVIEW && target == SHORTLISTED)
                : target == WITHDRAWN);
        if (!allowed) throw new ConflictException("Application status change is not allowed");
    }
}
