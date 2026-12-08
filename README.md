# Homework - Notification Dispatch Service

Click **Use this template → Create a new repository**. Create a **private** repository under your own account and invite orion-homework-dev as a collaborator. Complete the assignment and send us your repository link. Please do not publish your solution or open a pull request against this template.

## Development

### Run locally

Install JDK 27. For terminal commands, set `JAVA_HOME` to the JDK installation directory. In IntelliJ IDEA, open the repository as a Gradle project, choose JDK 27 as the **Gradle JVM**, and reload the project.

- **IntelliJ IDEA** — In the Gradle tool window, run **Tasks → application → bootRun**. To add a green-arrow shortcut, create a **Gradle** run configuration for this project with `bootRun` in **Tasks and arguments**.
- **Windows** — Run `.\gradlew.bat bootRun` from the repository root.
- **macOS or Linux** — Run `sh ./gradlew bootRun` from the repository root.

Open [notification history](http://localhost:8080/api/notifications/history) to verify startup. A fresh instance returns `[]`. H2 starts automatically in memory, and notification history resets when the process restarts.

To send a notification, POST JSON to `/api/notifications/send` with `type`, `recipient`, and `payload`.

```json
{"type": "EMAIL", "recipient": "buyer@example.com", "payload": "hello"}
```

The `EMAIL`, `SMS`, and `PUSH` handlers simulate delivery. A `SENT` result means the simulation succeeded.

Each application instance processes `/send` requests one at a time. The lock covers the rate-limit check and attempt insert so concurrent requests in that instance cannot both claim the same remaining quota.

The blacklist starts empty. To load local entries at startup, add them to `src/main/resources/data.sql`. Add one row per recipient and channel using `EMAIL`, `SMS`, or `PUSH`. For example, `INSERT INTO blocked_recipients (recipient, channel) VALUES ('listed@example.com', 'EMAIL');` blocks email to that recipient.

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
- **Give the notification table and columns descriptive names.** Abbreviations hid what the queries counted and what a row represented. `notification_attempts` describes what each row represents, including successful sends and attempts recorded as failed or skipped by the circuit breaker. Names such as `recipient`, `status_message`, and `created_at` make the dispatch and rate-limit queries readable where they are used.
- **Use Lombok for repetitive Java declarations.** The compiler generates the notification DTO accessors and constructors for dependency injection so the source focuses on the data and notification workflow. Gradle uses Lombok at compile time, so the executable app needs no Lombok dependency.
- **Use `recipient` in the notification API.** The name describes who or what receives the notification, whether the value is an email address, a phone number, or a push token. Using the same term in requests, responses, and the database makes the dispatch flow easier to follow.
- **Use `/api/notifications` as the API base path.** The app exposes a single notification API, so clients can find all three operations under one feature name. The routes are `POST /api/notifications/send`, `GET /api/notifications/history`, and `GET /api/notifications/latest`.
- **Keep notification attempts as dispatch history.** We skipped the optional update endpoint because each saved attempt records the request and outcome of a dispatch. To send corrected content, use `POST /api/notifications/send` again so each attempt retains its own payload and outcome.
- **Remove the `Legacy` prefix from notification classes and files.** Names such as `NotificationController`, `NotificationEngine`, `NotificationRequest`, and `NotificationResponse` describe each type's role in the current implementation. The integration test follows the same naming convention.
- **Extract a JDBC notification repository.** The dispatch flow is easier to read when the queries and row mapping live together in `NotificationRepository`. Spring injects the repository into the engine so the dependency is explicit. The repository counts recent attempts, and the engine applies the rejection threshold so the rule is visible alongside the other dispatch checks. Blocked and rate-limited recipients have distinct exceptions so callers can tell which rule rejected the request.
- **Use a database-backed blacklist scoped by channel.** Store recipient and channel pairs in `blocked_recipients` so a recipient can be blocked on one channel and still receive notifications on others. Keep the lookup in the `recipient` package because it only needs a recipient and a channel. The notification engine supplies those keys and decides when to enforce the policy during dispatch. The lookup matches the trimmed recipient exactly and preserves case, keeping similar addresses eligible for delivery. Check the blacklist before recording an attempt so a blocked request stays out of notification history and the rate-limit count. Startup seed data is sufficient to configure the list for this assignment. We left out add/remove endpoints because changing who can receive notifications at runtime would require an operator authorization policy, and the bonus focuses on enforcement.
- **Return specific HTTP errors for recipient rejections.** A blocked recipient receives `403 Forbidden`, and a recipient over the rate limit receives `429 Too Many Requests`. The distinct responses let API clients identify a policy rejection and know when a later retry can help.
- **Remove the running dispatch count from attempt records.** `dispatchCount` exposed each saved attempt's position across all recipients and notification types. Dispatch, rate limiting, and the circuit breaker never used it, and concurrent inserts could assign the same position twice. Removing the column and API field drops an extra query per insert while preserving the required dispatch behavior. `COUNT(*)` can provide a current total if needed, which is a different value from the position saved on each attempt.
- **Map dispatch errors to specific HTTP responses.** A missing or blank `recipient` or `type` returns `400`. A supplied but unsupported type returns `422`, so callers can tell a missing field from an unsupported value. An open circuit returns `503` because dispatch is skipped. The simulated SMTP timeout returns `504` after the email handler attempts dispatch. Unexpected storage errors still return `500`.
- **Validate requests before recording attempts.** Missing required fields and unsupported types cannot reach a delivery handler. Reject them before recipient policy and circuit breaker checks to keep attempt history and rate-limit usage tied to valid requests. The circuit breaker count stays unchanged, and the `UNSUPPORTED_TYPE` attempt status is no longer needed.
- **Count only handler failures toward the circuit breaker.** Keep the success transaction and result lookup outside the handler catch so database errors cannot advance the failure count or mark a delivered attempt as failed. If saving `SENT` fails, the transaction rolls back the counter reset and leaves the attempt `PENDING`.
- **Keep recipient values and payloads out of dispatch logs.** Log the saved outcome, attempt ID, and channel through the application logger. These fields let us trace an attempt without copying contact details or message content into logs.
- **Normalize notification types with `Locale.ROOT`.** API type names have the same spelling on every machine. Locale-independent case conversion keeps lowercase `email` valid when the JVM uses a Turkish locale.
- **Represent delivery channels with `NotificationChannel`.** Parse the request type once and use the channel for handler selection and policy decisions. Each channel declares its attempt limit, time window, and circuit breaker threshold. The repositories use the channel name or the derived counter key for storage lookups.
- **Keep shared dispatch checks in the engine.** Each channel supplies its policy settings. The engine applies the blacklist, rate limit, and circuit breaker in a consistent order before invoking a handler. This keeps enforcement in one place and lets each handler focus on delivery.
- **Declare handlers in an immutable registry.** The supported handlers are fixed, so declaring them together makes the supported types visible and removes the need to populate the map in a Spring startup hook.
- **Generate attempt IDs in the database.** Concurrent inserts could calculate the same ID from `MAX(id) + 1`. An identity column lets H2 assign each key during the insert, and the repository returns that key so dispatch can update the same attempt.
- **Use descriptive notification attempt statuses.** A `NotificationStatus` enum gives Java a defined set of outcomes, and storing and returning its names makes database rows and API responses readable without a lookup. The `status` field now uses `PENDING`, `SENT`, `FAILED`, and `SKIPPED`.
- **Remove the blocked flag from attempt records.** The engine rejects blocked recipients before inserting an attempt, so the flag was always `N` on records created through the API. Removing it from the table and response keeps attempt history focused on saved outcomes.
- **Read circuit breaker counts from their own table.** The `failure_counter` table stores live counts independently of attempt ID order. The shared `FailureCounterRepository` accepts a counter name so other features can use their own counters. The engine updates the counter and attempt outcome in the same transaction. Each attempt stores a `failure_count_snapshot` for its channel so history retains the count associated with that outcome.
- **Scope the circuit breaker to each delivery channel.** EMAIL, SMS, and PUSH use separate named counters because their delivery failures are independent. An SMTP timeout advances only the EMAIL counter, so an open EMAIL circuit cannot block SMS or PUSH. A successful dispatch resets only its own channel's counter.
- **Rate-limit each recipient and channel separately.** An email surge can use up the recipient's EMAIL quota while SMS and PUSH remain available. Each channel currently allows three attempts in one minute. Failed delivery attempts count toward that quota, and attempts skipped by an open circuit stay in history without consuming it.
- **Keep open circuits latched.** The assignment requires repeated failures to trigger rejection, so we kept the existing recovery behavior. Once a channel opens, it skips further dispatch attempts until its counter is reset externally or the app restarts and recreates the in-memory H2 database.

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
