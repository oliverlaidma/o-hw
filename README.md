# Homework - Notification Dispatch Service

Click **Use this template → Create a new repository**. Create a **private** repository under your own account and invite orion-homework-dev as a collaborator. Complete the assignment and send us your repository link. Please do not publish your solution or open a pull request against this template.

## Development

### Run locally

Install JDK 27. For terminal commands, set `JAVA_HOME` to the JDK installation directory. In IntelliJ IDEA, open the repository as a Gradle project, choose JDK 27 as the **Gradle JVM**, and reload the project.

- **IntelliJ IDEA** — In the Gradle tool window, run **Tasks → application → bootRun**. To add a green-arrow shortcut, create a **Gradle** run configuration for this project with `bootRun` in **Tasks and arguments**.
- **Windows** — Run `.\gradlew.bat bootRun` from the repository root.
- **macOS or Linux** — Run `sh ./gradlew bootRun` from the repository root.

Open [notification history](http://localhost:8080/api/notifications/history) to verify startup. A fresh instance returns `[]`. History and latest state retain the template's open access for this assignment. H2 starts automatically in memory, and notification history resets when the process restarts.

To send a notification, POST JSON to `/api/notifications/send` with `type`, `recipient`, and `payload`.

```json
{"type": "EMAIL", "recipient": "buyer@example.com", "payload": "hello"}
```

The `EMAIL`, `SMS`, and `PUSH` handlers simulate delivery. A `SENT` result means the simulation succeeded.

Each application instance runs at most one delivery per channel at a time so that channel's consecutive failure count follows delivery order. A short lock covers checking and reserving the shared quota. Delivery runs outside that lock, so a slow provider still leaves other channels available.

The blacklist starts empty. To load local entries at startup, add them to `src/main/resources/data.sql`. Add one row per recipient and channel using `EMAIL`, `SMS`, or `PUSH`. For `EMAIL` entries, write domains in lowercase and preserve the local part's case. For `SMS` and `PUSH`, use the exact case of the recipient value. For example, `INSERT INTO blocked_recipients (recipient, channel) VALUES ('listed@example.com', 'EMAIL');` blocks email to that recipient.

### Test and package

- Run `.\gradlew.bat test` on Windows or `sh ./gradlew test` on macOS or Linux.
- Run `bootJar` with the same wrapper to create `build/libs/homework-0.0.1-SNAPSHOT.jar`. Start that JAR with `java -jar build/libs/homework-0.0.1-SNAPSHOT.jar` using JDK 27.

### Decision log

The README records why we made each decision. Commit messages trace the changes that implement it.

- **Upgrade to Java 27 and Gradle 9.9.3.** For a full refactor, we chose the latest stable Java release available at the start of the work so newly written code would target a current Java version. Gradle 9.9.3 supports Java 27, and pinning it in the wrapper gives everyone the same build tool version.
- **Adopt Spring Boot 4.2.** The assignment requires Spring Boot, and the starter WAR needed a separate servlet container. Embedded Tomcat gives reviewers a one-command startup. Spring Boot's dependency management keeps Spring MVC, JDBC, Jackson, H2, and the test libraries on compatible versions.
- **Move application settings into `application.properties`.** The previous JDBC settings depended on XML to load them and assemble the datasource. Boot reads its standard datasource settings from this file automatically, so local database setup no longer needs custom wiring. The same file preserves the API's millisecond timestamp format so the framework upgrade does not change how clients read dates.
- **Keep the starter project's in-memory H2 database.** Changing database engines was outside the scope of the refactor. H2 already lets reviewers start the app and run integration tests without provisioning a database service.
- **Capture legacy behavior through HTTP integration tests before refactoring.** The order of the dispatch checks affects whether a failed request leaves a record, and small changes to the queries can alter history or rate limiting. Calling the endpoints with real H2 persistence gives us a baseline for both the responses and the stored outcomes as we reorganize the code.
- **Give the notification table and columns descriptive names.** Abbreviations hid what the queries counted and what a row represented. `notification_attempts` describes what each row represents, including successful sends and failed delivery attempts. Names such as `recipient`, `status_message`, and `created_at` make the dispatch and rate-limit queries readable where they are used.
- **Use Lombok for repetitive Java declarations.** The compiler generates the notification DTO accessors and constructors for dependency injection so the source focuses on the data and notification workflow. Gradle uses Lombok at compile time, so the executable app needs no Lombok dependency.
- **Use `recipient` in the notification API.** The name describes who or what receives the notification, whether the value is an email address, a phone number, or a push token. Using the same term in requests, responses, and the database makes the dispatch flow easier to follow.
- **Use `/api/notifications` as the API base path.** The app exposes a single notification API, so clients can find all three operations under one feature name. The routes are `POST /api/notifications/send`, `GET /api/notifications/history`, and `GET /api/notifications/latest`.
- **Keep notification attempts as dispatch history.** We skipped the optional update endpoint because each saved attempt records the request and outcome of a dispatch. To send corrected content, use `POST /api/notifications/send` again so each attempt retains its own payload and outcome.
- **Remove the `Legacy` prefix from notification classes and files.** Names such as `NotificationController`, `NotificationEngine`, `NotificationRequest`, and `NotificationResponse` describe each type's role in the current implementation. The integration test follows the same naming convention.
- **Extract a JDBC notification repository.** The dispatch flow is easier to read when the queries and row mapping live together in `NotificationRepository`. Spring injects the repository into the engine so the dependency is explicit. The repository counts recent attempts, and the engine applies the rejection threshold so the rule is visible alongside the other dispatch checks. Blocked and rate-limited recipients have distinct exceptions so callers can tell which rule rejected the request.
- **Use a database-backed blacklist scoped by channel.** Store recipient and channel pairs in `blocked_recipients` so a recipient can be blocked on one channel and still receive notifications on others. Keep the lookup in the `recipient` package because it only needs a recipient and a channel. The notification engine supplies those keys and decides when to enforce the policy during dispatch. Seed `EMAIL` entries with lowercase domains and preserve the case of their local parts. Dispatch lowercases domains only for `EMAIL`. `SMS` and `PUSH` keep the recipient's case because identifiers such as push tokens can be case-sensitive. The lookup matches the exact recipient and channel pair. Check the blacklist before recording an attempt so a blocked request stays out of notification history and the rate-limit count. Startup seed data is sufficient to configure the list for this assignment. We left out add/remove endpoints because changing who can receive notifications at runtime would require an operator authorization policy, and the bonus focuses on enforcement.
- **Return specific HTTP errors for recipient rejections.** A blocked recipient receives `403 Forbidden`, and a recipient over the rate limit receives `429 Too Many Requests`. The distinct responses let API clients identify a policy rejection and know when a later retry can help.
- **Remove the running dispatch count from attempt records.** `dispatchCount` exposed each saved attempt's position across all recipients and notification types. Dispatch, rate limiting, and the circuit breaker never used it, and concurrent inserts could assign the same position twice. Removing the column and API field drops an extra query per insert while preserving the required dispatch behavior. `COUNT(*)` can provide a current total if needed, which is a different value from the position saved on each attempt.
- **Map dispatch errors to specific HTTP responses.** A missing or blank `recipient` or `type`, or a recipient that exceeds 255 characters after normalization, returns `400`. A supplied but unsupported type returns `422`, so callers can tell a missing field from an unsupported value. An open circuit returns `503` before creating an attempt. The simulated SMTP timeout returns `504` after the email handler attempts dispatch. Unexpected storage errors still return `500`.
- **Validate requests before recording attempts.** Missing required fields, recipients over 255 characters after trimming and normalization, and unsupported types cannot reach a delivery handler. Reject them before recipient policy and circuit breaker checks to keep attempt history and rate-limit usage tied to valid requests. The circuit breaker count stays unchanged, and the `UNSUPPORTED_TYPE` attempt status is no longer needed.
- **Count only handler failures toward the circuit breaker.** Keep the success transaction and result lookup outside the handler catch so database errors cannot advance the failure count or mark a delivered attempt as failed.
- **Keep an attempt pending when its outcome cannot be saved.** If the outcome write fails, the transaction rolls back the counter change and the attempt stays `PENDING`. That status means the service has no saved outcome, even if delivery already finished. Automatic reconciliation is outside the scope of this assignment.
- **Keep recipient values and payloads out of dispatch logs.** Log the saved outcome, attempt ID, and channel through the application logger. These fields let us trace an attempt without copying contact details or message content into logs.
- **Normalize notification types with `Locale.ROOT`.** API type names have the same spelling on every machine. Locale-independent case conversion keeps lowercase `email` valid when the JVM uses a Turkish locale.
- **Represent delivery channels with `NotificationChannel`.** The engine parses the request type once and uses the enum to select a handler and identify the channel's blacklist and circuit breaker. The repositories use the channel name or the derived counter key for storage lookups.
- **Keep shared dispatch checks in the engine.** The channel determines which blacklist and circuit breaker apply. The engine applies the blacklist, rate limit, and circuit breaker in a consistent order before invoking a handler. This keeps enforcement in one place and lets each handler focus on delivery.
- **Declare handlers in an immutable registry.** The supported handlers are fixed, so declaring them together makes the supported types visible and removes the need to populate the map in a Spring startup hook.
- **Generate attempt IDs in the database.** Concurrent inserts could calculate the same ID from `MAX(id) + 1`. An identity column lets H2 assign each key during the insert, and the repository returns that key so dispatch can update the same attempt.
- **Use descriptive notification attempt statuses.** A `NotificationStatus` enum gives Java a defined set of outcomes, and storing and returning its names makes database rows and API responses readable without a lookup. Attempts use `PENDING`, `SENT`, or `FAILED`.
- **Remove the blocked flag from attempt records.** The engine rejects blocked recipients before inserting an attempt, so the flag was always `N` on records created through the API. Removing it from the table and response keeps attempt history focused on saved outcomes.
- **Read circuit breaker counts from their own table.** The `failure_counter` table stores live counts independently of attempt ID order. The shared `FailureCounterRepository` accepts a counter name so other features can use their own counters. The engine updates the counter and attempt outcome in the same transaction. Each attempt stores a `failure_count_snapshot` for its channel so history retains the count associated with that outcome.
- **Scope the circuit breaker to each delivery channel.** EMAIL, SMS, and PUSH use separate named counters because their delivery failures are independent. Each circuit opens after three consecutive delivery failures. An SMTP timeout advances only the EMAIL counter, so an open EMAIL circuit cannot block SMS or PUSH. A successful dispatch resets only its own channel's counter.
- **Serialize delivery within each channel.** One delivery at a time per channel keeps consecutive failures ordered. The shared lock covers the quota check and attempt insert, so a slow delivery leaves other channels available.
- **Keep one shared quota per recipient.** A recipient gets three delivery attempts in a rolling minute across all channels. The quota uses the normalized address for `EMAIL` and the trimmed, case-sensitive recipient value for `SMS` and `PUSH`. In-progress and failed deliveries count toward the quota. Reserve quota when creating the attempt so parallel requests on different channels cannot both take the last slot in one instance. If the quota query unexpectedly returns no count, fail the request so it cannot bypass the limit.
- **Reject open circuits before saving the payload.** An open channel returns `503` once earlier recipient checks pass. No handler runs, so there is no attempt row to store and no quota to reserve. The assignment requires rejection after repeated failures, so recovery stays manual. The circuit remains open until its counter is reset externally or the app restarts and recreates H2.

## Objective

Refactor the legacy code to a production ready solution for the notification dispatch service that is maintainable, readable, and scalable using modern practices.

This exercise is intended to be completed in approximately 4 hours.

The application sends `EMAIL`, `SMS`, and `PUSH` notifications, stores the outcome of those attempts, and enforces the operational safeguards already present in the system. 
The goal is to improve the design so the code is easier to understand, easier to extend, and more robust without changing the behavior that matters.

This is a design and refactoring exercise. The focus is on making a small system feel thoughtful, clean, and ready for change. 
It also acknowledges that existing API boundaries and persistence design may not be ideal and should be improved.

## System summary

The service is responsible for:

- sending notifications to different channels
- tracking the result of each attempt
- rejecting unsupported notification types
- rejecting blocked or rate-limited recipients
- recording failures and applying a simple rejection path after repeated problems

## Core expectations

The solution should be clear and defensible.

The project should demonstrate sound engineering judgment through:

- clear, readable code
- sensible use of current best practices
- no unnecessary complexity

## Behavior to preserve

The system must continue to support the existing notification types and operational safeguards:

- `EMAIL`
- `SMS`
- `PUSH`
- blocked or rate-limited recipients are rejected
- unsupported notification types fail clearly
- failures are tracked
- repeated failures eventually trigger a simple rejection path

## What matters most

We care about:

- correctness
- maintainability
- readability
- clear design decisions
- practical modernization
- scalability

## Development process

Please keep a record of the changes you make and why you make them. Preferably, use small, meaningful Git commits with messages that explain both the change and its rationale. Brief notes in the README can supplement the commit history, especially for trade-offs or alternatives you considered.

## Constraints

The solution must use Java and Spring Boot. You may upgrade the Java version and dependencies.

Everything else may be redesigned or rewritten, including the API, database schema, persistence approach, and project structure, provided the behavior described above is preserved.

Keep the solution proportional to the problem. The goal is to transform a small but messy system into something clean, understandable, and fit for future change.


## Bonus points

These are not required for the core task, but they can earn additional credit if included well:

- adding a update endpoint for notifications
- introducing a proper blacklist functionality to enforcement flow for blocked recipients
