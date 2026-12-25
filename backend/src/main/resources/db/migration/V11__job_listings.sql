CREATE FUNCTION app.job_skill_keys(tags text[])
RETURNS text[] LANGUAGE sql IMMUTABLE STRICT PARALLEL SAFE AS $$
    SELECT ARRAY(
        SELECT DISTINCT lower(btrim(tag))
        FROM unnest(tags) AS raw(tag)
        WHERE char_length(btrim(tag)) BETWEEN 1 AND 80
    );
$$;

CREATE FUNCTION app.job_search_document(
    title text, company text, description text, skills text[]
)
RETURNS tsvector LANGUAGE sql IMMUTABLE PARALLEL SAFE AS $$
    SELECT to_tsvector(
        'pg_catalog.simple'::regconfig,
        coalesce(title, '') || ' ' || coalesce(company, '') || ' ' ||
        coalesce(description, '') || ' ' || coalesce(array_to_string(skills, ' '), '')
    );
$$;

CREATE TABLE app.jobs (
    id uuid PRIMARY KEY DEFAULT gen_random_uuid(),
    recruiter_id uuid REFERENCES app.users(id) ON DELETE SET NULL,
    status varchar(16) NOT NULL DEFAULT 'DRAFT',
    revision bigint NOT NULL DEFAULT 0,
    title varchar(150) NOT NULL,
    company_display_name varchar(120),
    description text,
    responsibilities text,
    qualifications text,
    required_skills text[] NOT NULL DEFAULT '{}',
    employment_type varchar(16),
    workplace_type varchar(16),
    location varchar(160),
    min_experience_months integer,
    max_experience_months integer,
    salary_min numeric(12,2),
    salary_max numeric(12,2),
    salary_currency varchar(3),
    salary_period varchar(8),
    vacancies integer,
    application_deadline timestamptz,
    created_at timestamptz NOT NULL DEFAULT clock_timestamp(),
    updated_at timestamptz NOT NULL DEFAULT clock_timestamp(),
    published_at timestamptz,
    closed_at timestamptz,
    skill_keys text[] GENERATED ALWAYS AS (app.job_skill_keys(required_skills)) STORED,
    search_document tsvector GENERATED ALWAYS AS (
        app.job_search_document(title, company_display_name, description, required_skills)
    ) STORED,
    CONSTRAINT jobs_status CHECK (status IN ('DRAFT', 'PUBLISHED', 'CLOSED')),
    CONSTRAINT jobs_revision CHECK (revision >= 0),
    CONSTRAINT jobs_owner CHECK (recruiter_id IS NOT NULL OR status = 'CLOSED'),
    CONSTRAINT jobs_title CHECK (char_length(btrim(title)) > 0),
    CONSTRAINT jobs_text CHECK (
        (company_display_name IS NULL OR char_length(btrim(company_display_name)) > 0)
        AND (description IS NULL OR char_length(btrim(description)) BETWEEN 1 AND 6000)
        AND (responsibilities IS NULL OR char_length(btrim(responsibilities)) BETWEEN 1 AND 4000)
        AND (qualifications IS NULL OR char_length(btrim(qualifications)) BETWEEN 1 AND 4000)
        AND (location IS NULL OR char_length(btrim(location)) > 0)
    ),
    CONSTRAINT jobs_skills CHECK (
        coalesce(array_ndims(required_skills), 1) = 1
        AND coalesce(array_lower(required_skills, 1), 1) = 1
        AND cardinality(required_skills) <= 20
        AND cardinality(required_skills) = cardinality(app.job_skill_keys(required_skills))
    ),
    CONSTRAINT jobs_employment CHECK (
        employment_type IN ('FULL_TIME','PART_TIME','CONTRACT','INTERNSHIP','TEMPORARY')
    ),
    CONSTRAINT jobs_workplace CHECK (workplace_type IN ('ON_SITE','HYBRID','REMOTE')),
    CONSTRAINT jobs_experience CHECK (
        (min_experience_months IS NULL OR min_experience_months BETWEEN 0 AND 600)
        AND (max_experience_months IS NULL OR max_experience_months BETWEEN 0 AND 600)
        AND (min_experience_months IS NULL OR max_experience_months IS NULL
             OR min_experience_months <= max_experience_months)
    ),
    CONSTRAINT jobs_salary CHECK (
        (salary_min IS NULL AND salary_max IS NULL AND salary_currency IS NULL AND salary_period IS NULL)
        OR (salary_min IS NOT NULL AND salary_max IS NOT NULL
            AND salary_currency IS NOT NULL AND salary_period IS NOT NULL
            AND salary_min > 0 AND salary_max >= salary_min
            AND salary_currency ~ '^[A-Z]{3}$' AND salary_period IN ('HOURLY','MONTHLY','ANNUAL'))
    ),
    CONSTRAINT jobs_vacancies CHECK (vacancies BETWEEN 1 AND 1000),
    CONSTRAINT jobs_public_fields CHECK (
        status = 'DRAFT' OR (
            company_display_name IS NOT NULL AND description IS NOT NULL
            AND employment_type IS NOT NULL AND workplace_type IS NOT NULL
            AND (workplace_type = 'REMOTE' OR location IS NOT NULL)
        )
    ),
    CONSTRAINT jobs_state_times CHECK (
        updated_at >= created_at
        AND (
            (status = 'DRAFT' AND published_at IS NULL AND closed_at IS NULL)
            OR (status = 'PUBLISHED' AND published_at IS NOT NULL AND closed_at IS NULL)
            OR (status = 'CLOSED' AND published_at IS NOT NULL AND closed_at IS NOT NULL)
        )
        AND (published_at IS NULL OR published_at BETWEEN created_at AND updated_at)
        AND (closed_at IS NULL OR closed_at BETWEEN published_at AND updated_at)
        AND (published_at IS NULL OR application_deadline IS NULL OR application_deadline > published_at)
    )
);

CREATE INDEX jobs_recruiter_updated_idx
    ON app.jobs (recruiter_id, updated_at DESC, id DESC);
CREATE INDEX jobs_published_order_idx
    ON app.jobs (published_at DESC, id DESC) WHERE status = 'PUBLISHED';
CREATE INDEX jobs_published_deadline_idx
    ON app.jobs (application_deadline) WHERE status = 'PUBLISHED';
CREATE INDEX jobs_published_employment_idx
    ON app.jobs (employment_type) WHERE status = 'PUBLISHED';
CREATE INDEX jobs_published_workplace_idx
    ON app.jobs (workplace_type) WHERE status = 'PUBLISHED';
CREATE INDEX jobs_published_location_idx
    ON app.jobs (lower(location)) WHERE status = 'PUBLISHED';
CREATE INDEX jobs_published_skill_idx
    ON app.jobs USING gin (skill_keys) WHERE status = 'PUBLISHED';
CREATE INDEX jobs_published_search_idx
    ON app.jobs USING gin (search_document) WHERE status = 'PUBLISHED';
