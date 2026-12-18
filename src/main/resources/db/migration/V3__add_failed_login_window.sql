-- V3: Add failed_login_window_started_at to app.users for rolling 15-minute lockout window
ALTER TABLE app.users
    ADD COLUMN failed_login_window_started_at TIMESTAMPTZ NULL;
