package com.nakshatra.interview.entity;

import java.time.Instant;

public enum InterviewStatus {
    SCHEDULED, ACCEPTED, DECLINED, CANCELLED, EXPIRED, COMPLETED, NO_SHOW;

    public boolean open() {
        return this == SCHEDULED || this == ACCEPTED;
    }

    /** A read can reflect expiry without releasing the stored open-round constraint. */
    public InterviewStatus effectiveAt(Instant start, Instant asOf) {
        return this == SCHEDULED && !asOf.isBefore(start) ? EXPIRED : this;
    }
}
