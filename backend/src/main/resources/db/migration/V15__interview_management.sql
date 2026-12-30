-- Rounds belong to the submission. Job, applicant and recruiter ownership stay on the parent chain.
CREATE TABLE app.interviews (
    id uuid PRIMARY KEY,
    application_id uuid NOT NULL REFERENCES app.job_applications(id) ON DELETE CASCADE,
    round_number integer NOT NULL CHECK (round_number >= 1),
    status varchar(16) NOT NULL CHECK (status IN
        ('SCHEDULED','ACCEPTED','DECLINED','CANCELLED','EXPIRED','COMPLETED','NO_SHOW')),
    revision bigint NOT NULL DEFAULT 0 CHECK (revision >= 0),
    starts_at timestamptz NOT NULL,
    ends_at timestamptz NOT NULL,
    zone_id varchar(64) NOT NULL CHECK (btrim(zone_id) <> ''),
    mode varchar(12) NOT NULL CHECK (mode IN ('ONLINE','PHONE','IN_PERSON')),
    round_label varchar(80),
    meeting_url varchar(1024),
    venue varchar(240),
    phone_instructions varchar(240),
    proposed_start timestamptz,
    proposed_zone varchar(64),
    created_at timestamptz NOT NULL,
    updated_at timestamptz NOT NULL,
    finished_at timestamptz,
    UNIQUE (application_id, round_number),
    CONSTRAINT interview_slot CHECK (
        isfinite(starts_at) AND isfinite(ends_at)
        AND date_trunc('minute', starts_at, 'UTC') = starts_at
        AND ends_at - starts_at BETWEEN interval '15 minutes' AND interval '180 minutes'
        AND mod(extract(epoch FROM ends_at - starts_at), 900) = 0
    ),
    CONSTRAINT interview_label CHECK (round_label IS NULL OR
        (round_label = btrim(round_label) AND round_label <> '')),
    CONSTRAINT interview_times CHECK (
        isfinite(created_at) AND isfinite(updated_at) AND updated_at >= created_at
        AND (finished_at IS NULL OR finished_at = updated_at)
        AND ((status IN ('SCHEDULED','ACCEPTED')) = (finished_at IS NULL))
        AND (revision > 0 OR (status = 'SCHEDULED' AND created_at = updated_at))
    ),
    CONSTRAINT interview_private_channel CHECK (
        CASE WHEN status IN ('SCHEDULED','ACCEPTED') THEN
            num_nonnulls(meeting_url,venue,phone_instructions) = 1 AND
            CASE mode
                WHEN 'ONLINE' THEN meeting_url IS NOT NULL AND btrim(meeting_url) <> ''
                WHEN 'PHONE' THEN phone_instructions IS NOT NULL AND btrim(phone_instructions) <> ''
                WHEN 'IN_PERSON' THEN venue IS NOT NULL AND btrim(venue) <> ''
                ELSE false
            END
        ELSE num_nonnulls(meeting_url,venue,phone_instructions) = 0 END
    ),
    CONSTRAINT interview_proposal CHECK (
        (proposed_start IS NULL AND proposed_zone IS NULL) OR
        (status IN ('SCHEDULED','ACCEPTED') AND revision > 0
            AND proposed_start IS NOT NULL AND proposed_zone IS NOT NULL
            AND isfinite(proposed_start) AND proposed_start <> starts_at
            AND date_trunc('minute', proposed_start, 'UTC') = proposed_start
            AND btrim(proposed_zone) <> '')
    )
);

-- The application/round unique key also serves application-scoped history.
-- Settle a past unanswered round under the application lock before scheduling another.
CREATE UNIQUE INDEX interview_one_open_round ON app.interviews(application_id)
    WHERE status IN ('SCHEDULED','ACCEPTED');
CREATE INDEX interview_agenda ON app.interviews(starts_at, id);

CREATE TABLE app.interview_events (
    interview_id uuid NOT NULL REFERENCES app.interviews(id) ON DELETE CASCADE,
    sequence bigint NOT NULL CHECK (sequence >= 0),
    kind varchar(24) NOT NULL,
    actor_role varchar(12) NOT NULL CHECK (actor_role IN ('RECRUITER','APPLICANT','SYSTEM')),
    from_status varchar(16),
    to_status varchar(16) NOT NULL,
    occurred_at timestamptz NOT NULL CHECK (isfinite(occurred_at)),
    starts_at timestamptz,
    ends_at timestamptz,
    zone_id varchar(64),
    PRIMARY KEY (interview_id, sequence),
    CONSTRAINT interview_event_slot CHECK (
        CASE WHEN kind IN ('SCHEDULED','RESCHEDULED') THEN
            starts_at IS NOT NULL AND ends_at IS NOT NULL AND zone_id IS NOT NULL
            AND btrim(zone_id) <> '' AND isfinite(starts_at) AND isfinite(ends_at)
            AND date_trunc('minute', starts_at, 'UTC') = starts_at
            AND ends_at - starts_at BETWEEN interval '15 minutes' AND interval '180 minutes'
            AND mod(extract(epoch FROM ends_at - starts_at), 900) = 0
        ELSE num_nonnulls(starts_at,ends_at,zone_id) = 0 END
    ),
    CONSTRAINT interview_event_transition CHECK (
        CASE WHEN sequence = 0 THEN
            kind = 'SCHEDULED' AND actor_role = 'RECRUITER' AND from_status IS NULL AND to_status = 'SCHEDULED'
        ELSE from_status IN ('SCHEDULED','ACCEPTED') AND from_status IS NOT NULL AND
            CASE kind
                WHEN 'ACCEPTED' THEN actor_role = 'APPLICANT' AND from_status = 'SCHEDULED' AND to_status = 'ACCEPTED'
                WHEN 'DECLINED' THEN actor_role = 'APPLICANT' AND from_status = 'SCHEDULED' AND to_status = 'DECLINED'
                WHEN 'RESCHEDULE_REQUESTED' THEN actor_role = 'APPLICANT' AND to_status = from_status
                WHEN 'RESCHEDULE_DECLINED' THEN actor_role = 'RECRUITER' AND to_status = from_status
                WHEN 'RESCHEDULED' THEN actor_role = 'RECRUITER' AND to_status = 'SCHEDULED'
                WHEN 'CANCELLED' THEN to_status = 'CANCELLED' AND (actor_role IN ('RECRUITER','SYSTEM')
                    OR (actor_role = 'APPLICANT' AND from_status = 'ACCEPTED'))
                WHEN 'EXPIRED' THEN actor_role = 'SYSTEM' AND from_status = 'SCHEDULED' AND to_status = 'EXPIRED'
                WHEN 'COMPLETED' THEN actor_role = 'RECRUITER' AND from_status = 'ACCEPTED' AND to_status = 'COMPLETED'
                WHEN 'NO_SHOW' THEN actor_role = 'RECRUITER' AND from_status = 'ACCEPTED' AND to_status = 'NO_SHOW'
                ELSE false
            END
        END
    )
);

-- History is write-once while its parent exists. A retention/erasure cascade must still succeed.
CREATE FUNCTION app.guard_interview_history() RETURNS trigger LANGUAGE plpgsql AS $$
BEGIN
    IF TG_OP = 'DELETE' AND NOT EXISTS (SELECT 1 FROM app.interviews WHERE id = OLD.interview_id) THEN
        RETURN OLD;
    END IF;
    RAISE EXCEPTION 'Interview history is append-only' USING ERRCODE = '23514';
END $$;
CREATE TRIGGER interview_history_append_only BEFORE UPDATE OR DELETE ON app.interview_events
    FOR EACH ROW EXECUTE FUNCTION app.guard_interview_history();
