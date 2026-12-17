# ADR-001: BookTix Technology Stack and Architecture

- **Project:** BookTix
- **ADR ID:** ADR-001
- **Date:** 17 December 2026
- **Status:** Accepted
- **Requirements Baseline:** SRS v1.3
- **Design Reference:** SDD v1.0

## 1. Context

BookTix is a multi-branch cinema booking and ticket admission
application.

The system requires a reliable architecture supporting customer
booking, branch administration, seat reservations, payments,
ticket generation, QR admission and platform operations.

The approved SRS v1.3 defines the functional and non-functional
requirements.

The SDD v1.0 provides the proposed architecture. The project
owner has confirmed the technology stack recorded in this ADR.

## 2. Architecture Decision

BookTix will use a Modular Monolith architecture.

The application will consist of a React web frontend, a Spring
Boot backend and a PostgreSQL relational database.

## 3. Approved Technology Stack

| Layer | Technology | Version / Configuration |
|---|---|---|
| Frontend | React | 19.3.1 |
| Frontend runtime | Node.js | 24 (CI baseline) |
| Frontend build | npm | Lockfile-managed |
| Backend | Spring Boot | 4.2.0 |
| Programming language | Java | 21 |
| Backend build | Apache Maven | Maven project |
| ORM | Spring Data JPA / Hibernate | Compatible stable version |
| Database | PostgreSQL | 17 |
| API | REST | HTTP / JSON |
| Authentication | Server-managed sessions | Secure session handling |

## 4. Communication Flow

Customer / Branch Admin / Super Admin
                 |
                 v
          React Frontend
                 |
                 v
          REST API / JSON
                 |
                 v
         Spring Boot Backend
                 |
                 v
       Spring Data JPA / Hibernate
                 |
                 v
          PostgreSQL Database

The frontend communicates with the backend through REST APIs.

The backend handles business logic, authorization,
validation and transaction management.

The ORM manages database persistence.

PostgreSQL stores authoritative application data.

## 5. Architectural Principles

1. Use a Modular Monolith rather than microservices.
2. Keep business logic inside appropriate backend modules.
3. Maintain clear separation between frontend and backend.
4. Use REST APIs for client-server communication.
5. Enforce database constraints and transactional integrity.
6. Keep database credentials outside source code.
7. Use environment-based configuration.
8. Protect authenticated sessions.
9. Maintain audit records for sensitive operations.
10. Keep payment processing simulated as defined in the SDD.

## 6. Security Decisions

- Customers use standard account authentication.
- Super Admin and Branch Admin require two-factor authentication.
- Authenticated sessions must support revocation.
- Sensitive configuration must use environment variables
  or secure GitHub configuration.
- Database access must remain outside the browser.
- HTTPS must be used in deployed environments.

## 7. Alternatives Considered

### Flask and SQLite

Not selected for BookTix.

The uploaded Flask and SQLite architecture diagram was used
as a communication-flow reference, not as the project's
technology specification.

### Microservices

Not selected.

A Modular Monolith provides simpler transactional consistency
for booking, seat reservation and city transfer operations.

### JWT Authentication

Not selected.

Server-managed sessions are preferred for immediate session
revocation and branch reassignment checks.

## 8. Consequences

### Positive

- Clear separation of frontend and backend.
- Centralized business logic.
- Transactional consistency.
- Relational data integrity.
- Easier initial development and deployment.
- Independent frontend and backend CI workflows.

### Trade-offs

- The backend remains a single deployable application.
- Module boundaries must be maintained carefully.
- Database performance and transaction contention
  must be monitored as usage grows.

## 9. Outstanding Decisions

The following business policy decisions remain pending:

| ID | Decision Area | Status |
|---|---|---|
| D1 | Cancellation and refund policy | Pending |
| D2 | City transfer policy | Pending |
| D3 | Reviews and moderation policy | Pending |
| D4 | Maintenance and live transaction policy | Pending |

These policies must not be invented during implementation.

Their approved outcomes must be reflected in the relevant
requirements, design and acceptance tests.

## 10. Implementation Dependencies

The following activities will follow this ADR:

- B05: Frontend and backend project initialization.
- B05: Maven and npm configuration.
- B05: GitHub Actions CI workflows.
- B06: PostgreSQL database foundation.
- B07: Initial application build and QA smoke verification.

## 11. Approval Record

**Decision:** Technology stack and architectural direction accepted.

**Project Owner:** BookTix Project Owner

**Approval Date:** 17 December 2026

**Reference:** SRS v1.3 and SDD v1.0

---

End of ADR-001

## Architecture Review Addendum â€” B04

### Additional Technology Decisions

| Area | Technology | Responsibility |
|---|---|---|
| Frontend Language | TypeScript | Type-safe frontend development |
| Database Migration | Flyway | Version-controlled database migrations |
| Application Security | Spring Security | Authentication and authorization |
| Deployment | Docker | Reproducible application packaging |
| CI/CD | GitHub Actions | Automated build and verification |

These decisions complement the approved architecture baseline.
The B05 implementation baseline uses the versions recorded above.
Future version changes require an implementation and compatibility review.

## 12. B05 Implementation Baseline

The following versions have been established by the B05 project setup:

| Component | Configuration |
|---|---|
| React | 19.3.1 |
| Node.js | 24 |
| Spring Boot | 4.2.0 |
| Java | 21 |
| Apache Maven | 3.10.2 |
| PostgreSQL | 17 |
| Flyway | PostgreSQL database migration support |
| Spring Security | Application security |
| Docker | Containerized development environment |
| GitHub Actions | Automated CI |

The Maven Wrapper and npm lockfile are maintained in their
respective project directories.

These values describe the current implementation baseline.
They do not authorize changes to the approved SRS or SDD.
