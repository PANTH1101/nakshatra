---
inclusion: always
---

# Nakshatra – AI-Powered Job Recruitment Platform

## Purpose

Nakshatra is a full-stack job recruitment platform that connects applicants, recruiters, and administrators. It is being built as a modular monolith backend (Java/Spring Boot) with a planned React frontend, and will incorporate AI features (resume parsing, job matching, interview preparation) in later phases.

## Target Users

- **Applicants** – search and apply for jobs, upload resumes, track application status, prepare for interviews.
- **Recruiters** – post job listings, review applications, manage interview pipelines, make offers.
- **Administrators** – manage platform users, roles, and configuration; access reporting and audit tools.

## Core Platform Features (by phase)

**Phase 1 – Implemented:** Backend foundation only. No business features, authentication, or AI. Provides: Spring Boot application skeleton, Flyway-managed PostgreSQL schema (`app` schema baseline), global exception handling with standard `ApiResponse<T>` envelope, Bean Validation integration, pagination utilities, Spring Boot Actuator health endpoint, SpringDoc/Swagger UI.

**Phases 2–15 – Planned:**
- Authentication and user management (JWT, Spring Security, RBAC, email verification, password reset, optional OAuth2)
- File storage and resume management (MinIO, Phase 3)
- Job listings and applications (Phase 4)
- Interview management (Phase 5)
- Offer management (Phase 6)
- AI resume parsing, job matching, interview preparation (Phases 7–9, Gemini/Spring AI, pgvector)
- Recruiter analytics, notifications, admin panel (Phases 10–12)
- React + Vite + JavaScript + Custom CSS frontend (Phases 13–14)
- Production hardening and deployment (Phase 15)

## AI Capabilities

AI features are **planned for later phases only**. Current implementation has no AI. Planned capabilities:
- Gemini / Spring AI integration for resume parsing and job matching
- pgvector extension for embedding storage and similarity search
- RAG-based interview preparation assistant

No AI libraries or dependencies are present in Phase 1.
