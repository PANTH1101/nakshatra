package com.nakshatra.interview.service;

import com.nakshatra.application.service.InterviewAccess.Owner;
import com.nakshatra.interview.dto.InterviewRequest.Decision;
import com.nakshatra.interview.dto.InterviewRequest.Invitation;
import com.nakshatra.interview.dto.InterviewResponse.Detail;
import java.util.UUID;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/** Project the flushed result before releasing locks. A projection failure rolls back the change. */
@Service
@Transactional
public class InterviewCommands {
    private final InterviewService service;
    private final InterviewQueries queries;

    public InterviewCommands(InterviewService service, InterviewQueries queries) {
        this.service = service;
        this.queries = queries;
    }

    public Detail create(UUID recruiter, UUID job, UUID application, Invitation request) {
        var id = service.schedule(recruiter,job,application,request.expectedApplicationRevision(),request.offer());
        return queries.afterWrite(new Owner(recruiter,true),id);
    }

    public Detail apply(Owner owner, UUID id, Decision decision) {
        service.change(owner,id,decision.expectedRevision(),decision.kind(),decision.replacement(),
                decision.proposedStart(),decision.proposedZone());
        return queries.afterWrite(owner,id);
    }
}
