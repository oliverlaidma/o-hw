# Homework - Notification Dispatch Service

Click **Use this template → Create a new repository**. Create a **private** repository under your own account and invite orion-homework-dev as a collaborator. Complete the assignment and send us your repository link. Please do not publish your solution or open a pull request against this template.

## Development

### Run locally

Install JDK 27. For terminal commands, set `JAVA_HOME` to the JDK installation directory. In IntelliJ IDEA, open the repository as a Gradle project, choose JDK 27 as the **Gradle JVM**, and reload the project.

- **IntelliJ IDEA** — In the Gradle tool window, run **Tasks → application → bootRun**. To add a green-arrow shortcut, create a **Gradle** run configuration for this project with `bootRun` in **Tasks and arguments**.
- **Windows** — Run `.\gradlew.bat bootRun` from the repository root.
- **macOS or Linux** — Run `sh ./gradlew bootRun` from the repository root.

Open [notification history](http://localhost:8080/api/legacy/notifications/history) to verify startup. A fresh instance returns `[]`. H2 starts automatically in memory, and notification history resets when the process restarts.

### Test and package

- Run `.\gradlew.bat test` on Windows or `sh ./gradlew test` on macOS or Linux.
- Run `bootJar` with the same wrapper to create `build/libs/homework-0.0.1-SNAPSHOT.jar`. Start that JAR with `java -jar build/libs/homework-0.0.1-SNAPSHOT.jar` using JDK 27.

### Decision log

This list records the project decisions and their rationale. Commit messages describe the changes made to implement them.

- **Upgrade the toolchain to Java 27 and Gradle 9.9.3.** This gives the refactor a current Java baseline and lets everyone build with the same Gradle version through the wrapper.
- **Run the service as a Spring Boot 4.2 application.** Embedded Tomcat lets developers start the service with a single Gradle task. Spring Boot takes over the setup previously defined in the WAR's XML files and manages compatible versions of Spring MVC, JDBC, Jackson, H2, and the test libraries.
- **Replace `jdbc.properties` with `application.properties`.** The old Spring XML loaded `jdbc.properties` explicitly. Spring Boot reads `application.properties` automatically and uses the standard `spring.datasource.*` settings to configure the database connection and `JdbcTemplate`. The same file configures Jackson to preserve the API's millisecond timestamps.
- **Use in-memory H2 for local development.** It starts with the app and runs the existing schema, so developers can exercise the service without setting up a separate database.
- **Use the existing integration tests as the refactoring baseline.** The tests now run with JUnit Jupiter and load the application's Spring Boot configuration. They cover successful dispatch, blocked recipients, unsupported types, and rejection after repeated failures.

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
