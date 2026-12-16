
# BookTix API Communication Architecture

## 1. Introduction

BookTix uses REST APIs for communication between the React frontend and Spring Boot backend.

The API transfers data using HTTP and JSON.

## 2. Communication Flow

```mermaid
sequenceDiagram
    actor User
    participant UI as React Frontend
    participant API as Spring Boot REST API
    participant Service as Business Services
    participant DB as PostgreSQL

    User->>UI: Perform an action
    UI->>API: Send HTTP request
    API->>API: Authenticate and validate
    API->>Service: Execute business operation
    Service->>DB: Read or update data
    DB-->>Service: Return database result
    Service-->>API: Return operation result
    API-->>UI: JSON response
    UI-->>User: Display result
```

## 3. HTTP Methods

| Method | Purpose |
|---|---|
| GET | Retrieve information |
| POST | Create or perform an operation |
| PUT | Replace an existing resource |
| PATCH | Partially update a resource |
| DELETE | Delete an eligible resource |

## 4. API Response Format

Successful response:

```json
{
  "success": true,
  "message": "Operation completed successfully",
  "data": {}
}
```

Error response:

```json
{
  "success": false,
  "message": "Request could not be processed",
  "errors": []
}
```

These are proposed response examples; exact API contracts will be finalized during implementation.

## 5. HTTP Status Codes

| Code | Meaning |
|---|---|
| 200 | OK |
| 201 | Created |
| 400 | Bad Request |
| 401 | Unauthorized |
| 403 | Forbidden |
| 404 | Not Found |
| 409 | Conflict |
| 422 | Validation Error |
| 500 | Internal Server Error |

## 6. Authentication and Security

- Use server-managed sessions.
- Enforce authorization on the backend.
- Use secure, HTTP-only session cookies.
- Apply CSRF protection to state-changing browser requests.
- Use HTTPS in deployed environments.
- Never expose database credentials to the frontend.

## 7. Error Handling

The backend must return meaningful HTTP status codes and safe error messages.

Sensitive internal details must not be exposed to clients.

## 8. API Architecture Status

The communication approach is documented.

Endpoint definitions, request schemas and response contracts will be maintained in the API contract documentation.

## 9. Additional API Architecture Rules

1. Enforce role-based authorization.
2. Restrict Branch Admin to assigned branches.
3. Enforce transactional consistency.
4. Prevent conflicting seat reservations.
5. Prevent duplicate business operations.
6. Validate all backend inputs.
7. Protect internal error details.
8. Apply CSRF protection.

## 10. API Transaction Boundaries

Booking, cancellation, transfer and admission operations must preserve data integrity. Database transactions and appropriate locking must protect concurrent operations.
