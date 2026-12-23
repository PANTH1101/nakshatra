-- One private draft per user. The primary keys also index all owner lookups.
CREATE TABLE app.applicant_profiles (
    user_id UUID PRIMARY KEY REFERENCES app.users(id) ON DELETE CASCADE,
    full_name VARCHAR(150),
    phone_number VARCHAR(16),
    headline VARCHAR(200),
    summary VARCHAR(4000),
    location VARCHAR(200),
    city VARCHAR(100),
    state VARCHAR(100),
    country VARCHAR(100),
    linkedin_url VARCHAR(2048),
    github_url VARCHAR(2048),
    portfolio_url VARCHAR(2048),
    CHECK (phone_number ~ '^[+]?[0-9]{7,15}$')
);

CREATE TABLE app.applicant_skills (
    user_id UUID REFERENCES app.applicant_profiles(user_id) ON DELETE CASCADE,
    position INTEGER CHECK (position >= 0),
    skill VARCHAR(80) NOT NULL CHECK (btrim(skill) <> ''),
    PRIMARY KEY (user_id, position)
);

CREATE TABLE app.applicant_education (
    user_id UUID REFERENCES app.applicant_profiles(user_id) ON DELETE CASCADE,
    position INTEGER CHECK (position >= 0),
    institution VARCHAR(200) NOT NULL CHECK (btrim(institution) <> ''),
    degree VARCHAR(150),
    field_of_study VARCHAR(150),
    start_date DATE,
    end_date DATE,
    PRIMARY KEY (user_id, position),
    CHECK (end_date >= start_date)
);

CREATE TABLE app.applicant_work_experience (
    user_id UUID REFERENCES app.applicant_profiles(user_id) ON DELETE CASCADE,
    position INTEGER CHECK (position >= 0),
    employer VARCHAR(200) NOT NULL CHECK (btrim(employer) <> ''),
    title VARCHAR(150),
    start_date DATE,
    end_date DATE,
    description VARCHAR(2000),
    PRIMARY KEY (user_id, position),
    CHECK (end_date >= start_date)
);

CREATE TABLE app.applicant_projects (
    user_id UUID REFERENCES app.applicant_profiles(user_id) ON DELETE CASCADE,
    position INTEGER CHECK (position >= 0),
    name VARCHAR(200) NOT NULL CHECK (btrim(name) <> ''),
    description VARCHAR(2000),
    url VARCHAR(2048),
    PRIMARY KEY (user_id, position)
);
