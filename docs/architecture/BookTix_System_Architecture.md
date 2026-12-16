
# BookTix System Architecture

## 1. Introduction

BookTix is a multi-branch cinema booking and ticket admission system.

It follows a Modular Monolith architecture in which the frontend,
backend and database have separate responsibilities.

## 2. Architecture Diagram

```mermaid
flowchart TB
    subgraph USERS["System Users"]
        C[Customer]
        BA[Branch Admin]
        SA[Super Admin]
    end

    subgraph FRONTEND["Presentation Layer"]
        REACT[React Frontend]
    end

    subgraph API["Communication Layer"]
        REST[REST API / HTTPS / JSON]
    end

    subgraph BACKEND["Application Layer - Spring Boot"]
        AUTH[Authentication and Authorization]
        BOOK[Booking Module]
        MOVIE[Movie and Screening Module]
        TICKET[Ticket and QR Module]
        ADMIN[Administration Module]
    end

    subgraph PERSISTENCE["Persistence Layer"]
        JPA[Spring Data JPA / Hibernate]
    end

    subgraph DATABASE["Database Layer"]
        DB[(PostgreSQL)]
    end

    C --> REACT
    BA --> REACT
    SA --> REACT

    REACT <--> REST
    REST <--> AUTH
    REST <--> BOOK
    REST <--> MOVIE
    REST <--> TICKET
    REST <--> ADMIN

    AUTH --> JPA
    BOOK --> JPA
    MOVIE --> JPA
    TICKET --> JPA
    ADMIN --> JPA

    JPA <--> DB
```

## 3. Architecture Components

| Component | Technology | Responsibility |
|---|---|---|
| Presentation Layer | React | Displays user interface |
| Communication Layer | REST API | Transfers requests and responses |
| Application Layer | Spring Boot | Handles business logic |
| Authentication | Spring Security | Controls user access |
| Persistence Layer | Spring Data JPA / Hibernate | Handles database operations |
| Database Layer | PostgreSQL | Stores application data |

## 4. User Roles

### Customer
- Register and log in.
- Browse movies and screenings.
- Select seats and make bookings.
- Access tickets and booking history.

### Branch Admin
- Manage assigned branch operations.
- Manage movies, screens and screenings.
- Handle branch-level administration.

### Super Admin
- Manage cities and branches.
- Manage administrators.
- Control platform-wide settings.
- Monitor system operations.

## 5. Request and Response Flow

1. User interacts with the React frontend.
2. Frontend sends an HTTP request to the REST API.
3. Spring Boot receives and validates the request.
4. Backend executes the relevant business logic.
5. Spring Data JPA communicates with PostgreSQL.
6. Backend returns a JSON response.
7. React displays the result to the user.

## 6. Architecture Principles

- Use Modular Monolith architecture.
- Maintain separation of concerns.
- Enforce business rules on the backend.
- Never expose database credentials to the frontend.
- Use server-side authentication and authorization.
- Maintain transactional consistency for bookings.
- Use HTTPS in deployed environments.

## 7. Technology Stack

- Frontend: React
- Backend: Spring Boot
- Language: Java 21
- Build Tool: Maven
- Runtime: Node.js 22
- ORM: Spring Data JPA / Hibernate
- Database: PostgreSQL
- API: REST / JSON

## 8. Architecture Status

Architecture direction confirmed by the project owner.

Implementation details and dependency versions will be
finalized during B05.

## 9. Business Module Responsibilities

| Module | Responsibility |
|---|---|
| Identity and Accounts | Registration and account lifecycle |
| Access Management | Roles and branch isolation |
| Scheduling | Screens and screening schedules |
| Movie Catalogue | Movie information |
| Seat Holds | Temporary seat reservations |
| Checkout | Payment simulation and booking |
| Admission | Tickets and QR verification |
| Cancellation | Cancellation and refunds |
| City Transfer | Branch-to-branch transfer |
| Support | Customer support and notifications |
| Reviews | Reviews and moderation |
| Operations | Reports, audit and maintenance |
| Recovery | Backup and restoration |

Modules communicate through defined application interfaces and must not directly modify another module's data.
