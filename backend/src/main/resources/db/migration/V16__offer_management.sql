-- Replace only the V12 checks affected by hiring. V12's unnamed checks have generated names.
DO $$
DECLARE
    check_name text;
    replaced integer := 0;
BEGIN
    FOR check_name IN
        SELECT conname FROM pg_constraint
        WHERE conrelid = 'app.job_applications'::regclass AND contype = 'c'
          AND pg_get_constraintdef(oid) LIKE '%REJECTED%'
          AND pg_get_constraintdef(oid) LIKE '%WITHDRAWN%'
    LOOP
        EXECUTE format('ALTER TABLE app.job_applications DROP CONSTRAINT %I', check_name);
        replaced := replaced + 1;
    END LOOP;
    IF replaced <> 2 THEN RAISE EXCEPTION 'Unexpected application status checks'; END IF;

    SELECT conname INTO STRICT check_name FROM pg_constraint
    WHERE conrelid = 'app.job_application_status_history'::regclass AND contype = 'c'
      AND pg_get_constraintdef(oid) LIKE '%from_status%' AND pg_get_constraintdef(oid) LIKE '%to_status%';
    EXECUTE format('ALTER TABLE app.job_application_status_history DROP CONSTRAINT %I', check_name);
END $$;

ALTER TABLE app.job_applications
    ADD CONSTRAINT application_status_values CHECK (status IN
        ('SUBMITTED','UNDER_REVIEW','SHORTLISTED','REJECTED','WITHDRAWN','HIRED')),
    ADD CONSTRAINT application_terminal_shape CHECK
        ((status IN ('REJECTED','WITHDRAWN','HIRED')) = (terminal_at IS NOT NULL));

ALTER TABLE app.job_application_status_history ADD CONSTRAINT application_history_transition CHECK (
    CASE WHEN sequence = 0 THEN
        from_status IS NULL AND to_status = 'SUBMITTED' AND actor_role = 'APPLICANT'
    ELSE from_status IS NOT NULL AND (
        (from_status IN ('SUBMITTED','UNDER_REVIEW','SHORTLISTED') AND
          ((actor_role = 'APPLICANT' AND to_status = 'WITHDRAWN') OR
           (actor_role = 'RECRUITER' AND to_status = 'REJECTED')))
        OR (actor_role = 'RECRUITER' AND (from_status, to_status) IN
            (('SUBMITTED','UNDER_REVIEW'),('UNDER_REVIEW','SHORTLISTED')))
        OR (actor_role = 'APPLICANT' AND from_status = 'SHORTLISTED' AND to_status = 'HIRED')
    ) END
);

CREATE OR REPLACE VIEW app.application_access AS
SELECT a.*, j.recruiter_id, f.state, f.object_key, f.original_filename, f.content_type,
       f.version_number, f.size_bytes, f.sha256,
       least(f.purge_after, a.submitted_at + a.max_days * interval '24 hours',
             least(CASE WHEN a.status IN ('REJECTED','WITHDRAWN') THEN a.terminal_at END,
                   j.closed_at) + a.event_days * interval '24 hours') AS cutoff
FROM app.job_applications a JOIN app.jobs j ON j.id = a.job_id
JOIN app.job_application_attachments f ON f.application_id = a.id;

CREATE FUNCTION app.valid_offer_benefits(items text[]) RETURNS boolean
LANGUAGE sql IMMUTABLE STRICT AS $$
    SELECT cardinality(items) <= 12 AND coalesce(array_ndims(items),1) = 1
       AND NOT EXISTS (SELECT FROM unnest(items) item WHERE item IS NULL OR length(btrim(item)) NOT BETWEEN 1 AND 200)
$$;

CREATE TABLE app.offers (
    id uuid PRIMARY KEY,
    application_id uuid NOT NULL REFERENCES app.job_applications(id) ON DELETE CASCADE,
    status varchar(16) NOT NULL CHECK (status IN ('PENDING','ACCEPTED','DECLINED','WITHDRAWN','EXPIRED')),
    revision bigint NOT NULL,
    issued_at timestamptz NOT NULL,
    expires_at timestamptz NOT NULL,
    resolved_at timestamptz,
    reason varchar(24),
    amount numeric NOT NULL CHECK (amount > 0 AND amount < 10000000000 AND scale(amount) <= 2),
    currency varchar(3) NOT NULL CHECK (currency ~ '^[A-Z]{3}$'),
    salary_period varchar(16) NOT NULL CHECK (salary_period IN ('HOURLY','MONTHLY','ANNUAL')),
    employment_type varchar(16) NOT NULL CHECK (employment_type IN ('FULL_TIME','PART_TIME','CONTRACT','INTERNSHIP','TEMPORARY')),
    joining_date date NOT NULL,
    location varchar(200) NOT NULL CHECK (length(btrim(location)) > 0),
    benefits text[] NOT NULL CHECK (app.valid_offer_benefits(benefits)),
    additional_terms varchar(4000),
    CHECK (expires_at > issued_at AND expires_at <= issued_at + interval '720 hours'),
    CHECK (resolved_at IS NULL OR resolved_at >= issued_at),
    CHECK (CASE status
        WHEN 'PENDING' THEN revision = 0 AND resolved_at IS NULL AND reason IS NULL
        WHEN 'WITHDRAWN' THEN revision = 1 AND resolved_at IS NOT NULL AND resolved_at < expires_at
            AND reason IS NOT NULL AND reason IN ('RECRUITER','REPLACED','APPLICATION_ENDED','LISTING_CLOSED')
        WHEN 'EXPIRED' THEN revision = 1 AND resolved_at IS NOT NULL AND resolved_at >= expires_at AND reason IS NULL
        ELSE revision = 1 AND resolved_at IS NOT NULL AND resolved_at < expires_at AND reason IS NULL
    END)
);

CREATE UNIQUE INDEX offer_live_slot ON app.offers(application_id) WHERE status IN ('PENDING','ACCEPTED');
CREATE INDEX offer_application_history ON app.offers(application_id, issued_at DESC, id DESC);

CREATE FUNCTION app.guard_offer_transition() RETURNS trigger LANGUAGE plpgsql AS $$
BEGIN
    IF (TG_OP = 'INSERT' AND NEW.status <> 'PENDING') OR
       (TG_OP = 'UPDATE' AND (OLD.status <> 'PENDING' OR NEW.status = 'PENDING' OR
        (to_jsonb(NEW) - ARRAY['status','revision','resolved_at','reason']) IS DISTINCT FROM
        (to_jsonb(OLD) - ARRAY['status','revision','resolved_at','reason']))) THEN
        RAISE EXCEPTION 'Invalid offer transition' USING ERRCODE = '23514';
    END IF;
    RETURN NEW;
END $$;

CREATE TRIGGER offer_transition BEFORE INSERT OR UPDATE ON app.offers
    FOR EACH ROW EXECUTE FUNCTION app.guard_offer_transition();
