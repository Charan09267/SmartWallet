<div align="center">

# PayFlow

**Smart Wallet & Scheduled Payment System**

A Spring Boot backend for managing wallet balances, processing atomic transfers, tracking financial transactions, and orchestrating one-time or recurring scheduled payments.

[![Java](https://img.shields.io/badge/Java-21%2B-orange?style=flat-square&logo=openjdk)](https://www.oracle.com/java/)
[![Spring Boot](https://img.shields.io/badge/Spring%20Boot-4.x-brightgreen?style=flat-square&logo=springboot)](https://spring.io/projects/spring-boot)
[![MySQL](https://img.shields.io/badge/Database-MySQL-4479A1?style=flat-square&logo=mysql&logoColor=white)](https://www.mysql.com/)
[![Maven](https://img.shields.io/badge/Build-Maven-C71A36?style=flat-square&logo=apachemaven)](https://maven.apache.org/)
[![Status](https://img.shields.io/badge/Status-In%20Progress-yellow?style=flat-square)]()

> *Note: Update the Java and Spring Boot badge versions above to match your `pom.xml`.*

</div>

---

## Table of Contents

- [Overview](#overview)
- [Core Features](#core-features)
- [Technology Stack](#technology-stack)
- [Architecture](#architecture)
- [Key Workflows](#key-workflows)
- [API Reference](#api-reference)
- [Getting Started](#getting-started)
- [Configuration](#configuration)
- [Testing Checklist](#testing-checklist)
- [Engineering Considerations](#engineering-considerations)
- [Limitations & Roadmap](#limitations--roadmap)
- [Contributing](#contributing)

---

## Overview

**PayFlow** exposes REST APIs for wallet operations and scheduled payments while exploring backend engineering challenges like secure authentication, idempotency, concurrency control, transaction consistency, asynchronous processing, and crash recovery.

Rather than tying background payments directly to HTTP requests, PayFlow separates **parent schedules** (the user's recurring or one-time instruction) from **execution records** (individual occurrences). Each occurrence tracks its own status, retry count, next-attempt timestamp, and processing lease in MySQL, allowing background workers to coordinate reliably using the database as the source of truth.

---

## Core Features

<table>
  <tr>
    <td width="50%" valign="top">

### Wallet & Transactions
- **Wallet Management** — Check balances and perform core wallet operations.
- **Add Money** — Initiate top-ups with tracked transaction statuses.
- **Transfers** — Move funds between wallets with paired sender/receiver records.
- **Transaction History** — Paginated queries with optional date filters.
- **Audit Trail** — Maintain status-transition history for traceability.

</td>
    <td width="50%" valign="top">

### Transaction Safety
- **Idempotency** — Prevent duplicate transfers via idempotency keys.
- **Concurrency Control** — Database and optimistic locking on concurrent state updates.
- **Deadlock Prevention** — Acquire wallet locks in a deterministic order.
- **Atomicity** — Group balance and ledger writes within single DB transactions.

</td>
  </tr>
  <tr>
    <td width="50%" valign="top">

### Scheduled Payments
- **Flexible Scheduling** — One-time, daily, weekly, monthly, and yearly payments.
- **Execution Generation** — Materialize individual pending records as schedules mature.
- **Lease-Based Claiming** — Claim due work with tokens and expiring leases.
- **Bounded Worker Pool** — Process claims via a bounded blocking queue and fixed threads.
- **Retries & Cancellation** — Backoff-based retries, expired-lease recovery, and safe cancellation.

</td>
    <td width="50%" valign="top">

### Security & Async Processing
- **JWT Auth** — Protect endpoints using Spring Security and JWT tokens.
- **OAuth2 Login** — Configured via Spring Security.
- **Domain Events** — Spring Application Events with `@Async` listeners for decoupled workflows.

</td>
  </tr>
</table>

---

## Technology Stack

| Category | Technologies |
| :--- | :--- |
| **Language** | Java |
| **Framework** | Spring Boot |
| **Security** | Spring Security, JWT, OAuth2 |
| **Database** | MySQL |
| **Persistence** | Spring Data JPA, Hibernate |
| **Scheduling & Async** | Spring Scheduling, Application Events, `@Async` |
| **Concurrency** | DB & optimistic locking, bounded blocking queue, worker threads |
| **Build & Testing** | Maven, Postman, Git / GitHub |

---

## Architecture

PayFlow uses a layered architecture that isolates HTTP handling, business logic, persistence, and background payment execution.

### High-Level System Architecture

```mermaid
flowchart TB
    Client[Client Application]
    Security[Spring Security / JWT / OAuth2]
    Controllers[REST Controllers]
    Services[Service Layer]
    Repositories[Spring Data JPA Repositories]
    Database[(MySQL)]
    Events[Spring Application Events]
    AsyncHandlers[Async Event Handlers]

    Client --> Security
    Security --> Controllers
    Controllers --> Services
    Services --> Repositories
    Repositories --> Database

    Services -. applicable workflows .-> Events
    Events -. asynchronous listeners .-> AsyncHandlers
    AsyncHandlers --> Services
```

### Scheduled-Payment Pipeline

The background pipeline runs completely independently of the client's original HTTP request.

```mermaid
flowchart TB
    DB[(MySQL)]
    Generator[Execution Generator]
    Scheduler[Execution Scheduler]
    ClaimService[Execution Claim Service]
    Queue[Bounded Blocking Queue]
    Workers[Fixed-Size Worker Pool]
    Processor[Payment Processor]

    DB --> Generator
    Generator --> DB

    Scheduler --> ClaimService
    ClaimService <--> DB
    ClaimService --> Queue
    Queue --> Workers
    Workers --> Processor
    Processor <--> DB
```

### Component Responsibilities

| Component | Responsibility |
| :--- | :--- |
| **REST Controllers** | Handle HTTP routing, request parsing, and API responses. |
| **Service Layer** | Enforce business rules and coordinate transactional workflows. |
| **Repositories** | Persist and query data via Spring Data JPA. |
| **Execution Generator** | Find due schedules, create execution records, and advance recurring dates. |
| **Execution Scheduler** | Monitor queue capacity and request eligible execution claims. |
| **Claim Service** | Transition due executions to `PROCESSING` with a claim token and lease expiry. |
| **Bounded Queue** | Buffer a limited number of lightweight claims in memory. |
| **Worker Pool** | Drain queued claims using a fixed set of worker threads. |
| **Payment Processor** | Execute the payment logic and record final or retryable outcomes. |

> *Exact method calls and transaction boundaries depend on the specific workflow implementation.*

---

## Key Workflows

### 1. Wallet Transfer

1. Identify the authenticated sender.
2. Fetch both sender and receiver wallets.
3. Validate the transfer request and verify available balance.
4. Acquire wallet locks in a **consistent order** to reduce deadlock risk.
5. Update both balances and insert transaction records within a single database transaction.
6. Check the **idempotency key** to handle repeated requests safely and reject key reuse for conflicting payloads.

### 2. Scheduled Payment Lifecycle

```mermaid
stateDiagram-v2
    [*] --> PENDING
    PENDING --> PROCESSING: Claimed (token + lease)
    PROCESSING --> COMPLETED: Payment succeeds
    PROCESSING --> PENDING: Retry allowed (backoff)
    PROCESSING --> FAILED: Retry limit exhausted
    PROCESSING --> PENDING: Lease expired (recovered)
    PENDING --> CANCELLED: User cancelled
```

*Note: This state diagram is conceptual. Verify each transition against your entity states and service logic.*

- **Schedule Creation:** User provides recipient, amount, message, execution time, and optional recurrence frequency.
- **Execution Generation:** Background generator finds due parent schedules, emits `PENDING` execution records, and advances recurring schedules.
- **Claiming & Queueing:** The scheduler checks available capacity; the claim service marks eligible records `PROCESSING` with a claim token and lease expiration before enqueuing them.
- **Processing & Completion:** Fixed-size worker threads consume claims and delegate execution to the payment processor.

### 3. Retry, Recovery & Cancellation

- **Retries:** On failure, the processor logs the error, checks retry limits, and either schedules a future `PENDING` attempt with backoff or marks the execution `FAILED`.
- **Lease Recovery:** If a worker or instance crashes mid-flight, its time-limited claim expires and becomes eligible for reclamation. MySQL remains the source of truth—the in-memory queue is for local coordination only, not durable messaging.
- **Cancellation:** Cancelling a schedule cancels eligible `PENDING` executions. It never reverses transfers that have already committed.

---

## API Reference

> *Document exact request/response DTOs, query params, and error schemas from your final controller implementations.*

### Public & Authentication

| Method | Endpoint | Description |
| :--- | :--- | :--- |
| `POST` | `/api/v1/public/register` | Register a new user and initialize their wallet |
| `POST` | `/api/v1/public/login` | Authenticate a user |
| `POST` | `/api/v1/public/logout` | Log out the current user |
| `GET` | `/api/v1/public/me` | Retrieve the authenticated user's profile |

### Wallet, Scheduled Payments & Transactions

| Method | Endpoint | Description |
| :--- | :--- | :--- |
| `GET` | `/api/v1/user/wallet/balance` | Retrieve current wallet balance |
| `POST` | `/api/v1/user/wallet/add-money` | Initiate a wallet top-up |
| `POST` | `/api/v1/user/wallet/transfer` | Transfer funds to another wallet |
| `POST` | `/api/v1/user/schedule-payment` | Create a one-time or recurring scheduled payment |
| `DELETE` | `/api/v1/user/schedule-payment/{id}` | Cancel an eligible scheduled payment |
| `GET` | `/api/v1/user/transactions` | Retrieve paginated transaction history (optional date filters) |
| `GET` | `/api/v1/user/transactions/{id}` | Retrieve a single transaction by ID |
| `GET` | `/api/v1/user/transactions/scheduled-payments` | Retrieve scheduled-payment history |

> **Security Note:** Always enforce ownership checks on ID-based endpoints (transaction retrieval, scheduled-payment retrieval, and cancellation) rather than relying on unguessable IDs.

---

## Getting Started

### Prerequisites

- **Java** (compatible with your Spring Boot version)
- **Maven** (or use the included Maven Wrapper)
- **MySQL**
- **Git**

### Setup & Run

**1. Clone the repository**
```bash
git clone https://github.com/Charan09267/SmartWallet
cd PayFlow
```

**2. Create the MySQL database**
```sql
CREATE DATABASE payflow;
```

**3. Configure environment variables**
Set your database credentials, JWT secret, and OAuth2 client details (see [Configuration](#configuration)):
```properties
SPRING_DATASOURCE_URL=jdbc:mysql://localhost:3306/payflow
SPRING_DATASOURCE_USERNAME=${DB_USERNAME}
SPRING_DATASOURCE_PASSWORD=${DB_PASSWORD}
```

**4. Build the project**
```bash
# macOS / Linux
./mvnw clean package

# Windows
mvnw.cmd clean package
```

**5. Start the application**
```bash
# macOS / Linux
./mvnw spring-boot:run

# Windows
mvnw.cmd spring-boot:run
```
*(Replace `./mvnw` with `mvn` if you are using a global Maven installation.)*

---

## Configuration

Never commit secrets or credentials to source control. Supply them via environment variables or a secure secret manager matching your `application.properties` / `application.yml`:

| Configuration Area | Purpose |
| :--- | :--- |
| **Database URL** | MySQL connection string |
| **Database Username & Password** | Credentials for the MySQL account |
| **JWT Signing Secret / Key** | Signing and validating JWT access tokens |
| **OAuth2 Client ID & Secret** | Identifying and authenticating the OAuth2 client |

---

## Testing Checklist

Use Postman or another HTTP client to validate these scenarios *(checklist for manual validation, not a claim of automated coverage)*:

<details>
<summary><b>Authentication & Wallet Operations</b></summary>

- [ ] Register a user and verify automatic wallet initialization
- [ ] Log in and access protected endpoints
- [ ] Verify unauthenticated requests are rejected
- [ ] Add money and inspect the resulting transaction status
- [ ] Transfer funds between two users
- [ ] Verify insufficient-balance handling
- [ ] Confirm users cannot read or cancel another user's records by swapping IDs

</details>

<details>
<summary><b>Idempotency & Concurrency</b></summary>

- [ ] Resubmit a transfer with the same idempotency key and confirm no duplicate debit
- [ ] Reuse an idempotency key with a different amount/recipient and verify rejection
- [ ] Fire simultaneous transfers in opposite directions (deadlock check)
- [ ] Trigger concurrent wallet updates and confirm consistent final balances

</details>

<details>
<summary><b>Scheduled Payments</b></summary>

- [ ] Create a one-time payment and verify execution generation
- [ ] Verify daily, weekly, monthly, and yearly next-run advancement
- [ ] Cancel a schedule before execution
- [ ] Test cancellation while an execution is queued or processing
- [ ] Verify successful execution, retryable failures, and retry exhaustion
- [ ] Test expired-claim recovery
- [ ] Confirm completed transfers are never reversed by subsequent cancellation

</details>

<details>
<summary><b>Transaction History</b></summary>

- [ ] Retrieve paginated transaction history
- [ ] Apply date filters and verify results
- [ ] Verify ownership checks on single-transaction lookups
- [ ] Confirm status-history records match state transitions

</details>

---

## Engineering Considerations

| Concern | Design Approach |
| :--- | :--- |
| **Duplicate Requests** | Idempotency keys backed by database uniqueness constraints |
| **Financial Consistency** | Transactional updates across wallets and transaction ledgers |
| **Concurrent Updates** | Database locking and optimistic concurrency controls |
| **Deadlock Reduction** | Deterministic wallet-lock acquisition order |
| **Scheduled Execution** | Decoupled parent schedules and individual execution records |
| **Worker Coordination** | Bounded in-memory blocking queue and fixed-size worker pool |
| **Failure Recovery** | Time-limited processing leases and expired-claim reclamation |
| **Retry Safety** | Retry limits, next-attempt backoff, and duplicate-effect guards |
| **Authorization** | Explicit resource ownership checks per authenticated user |
| **Auditability** | Status-history records aligned with committed state changes |

> *These reflect design intentions and mechanisms—production guarantees (like exactly-once financial effects) depend on exact transaction boundaries, DB constraints, and automated tests.*

---

## Limitations & Roadmap

PayFlow is an active backend engineering project. The in-memory queue is not durable, and production-level guarantees still need to be proven through automated tests.

- [ ] Add unit and integration tests (JUnit & Mockito)
- [ ] Add concurrency and failure-recovery tests for transfers and schedules
- [ ] Publish interactive API docs with OpenAPI / Swagger
- [ ] Add structured logging and health monitoring
- [ ] Introduce an outbox pattern for reliable event delivery
- [ ] Audit DB indexes and constraints for idempotency and claim queries
- [ ] Add Docker / Docker Compose support for local setup
- [ ] Evaluate a durable distributed queue for multi-instance scaling

---

## Contributing

1. Keep business logic inside the **service layer**, not controllers.
2. Preserve **transaction boundaries** on all financial state changes.
3. Account for **idempotency and concurrency** when modifying wallet flows.
4. Include failure-path considerations for scheduled execution changes.
5. Update this README whenever endpoints, configuration, or workflows evolve.

---

<div align="center">
  <b>PayFlow</b> — Exploring reliable wallet operations & scheduled payment processing with Spring Boot.
</div>
