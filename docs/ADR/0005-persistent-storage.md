# 0005: Persistent Storage -- ScalikeJDBC + PostgreSQL + Flyway

**Status**: Accepted
**Date**: 2026-02-09

## Context

The control plane needs persistent storage for:
- User accounts and passkey credentials
- Project definitions and agent role assignments
- Agent task state (for crash recovery per Principle V)
- Pekko Persistence event journals (event-sourced actors)

Candidates evaluated:
- **ScalikeJDBC**: SQL-first, uses Scala Futures (matches Pekko)
- **Slick**: Type-safe but slower community, complex DSL
- **Doobie**: Excellent but requires Cats Effect (paradigm mismatch)
- **Quill**: ZIO-aligned, not a natural fit with Pekko

For the database engine, PostgreSQL is the standard choice for
applications requiring ACID transactions, JSON support, and mature
tooling.

## Decision

- **Database**: PostgreSQL 16+
- **Access layer**: ScalikeJDBC (SQL-first, Scala Futures)
- **Migrations**: Flyway (industry standard)

ScalikeJDBC's use of Scala Futures matches Pekko's concurrency model,
avoiding the need to bridge between effect systems. Its SQL-first
approach keeps queries transparent and debuggable.

## Consequences

**What becomes easier:**
- Direct SQL access -- no ORM abstraction to fight
- Scala Futures integrate naturally with Pekko actors
- Flyway migrations are well-understood and widely supported
- PostgreSQL supports Pekko Persistence JDBC journals
- JSON columns available for flexible schema evolution

**What becomes harder:**
- Less compile-time type safety than Slick or Quill
- Manual SQL may accumulate errors over time (mitigated by
  contract tests at data boundaries)
- No built-in connection pool -- must configure HikariCP separately

**Constitution compliance:**
- Principle V: PostgreSQL supports durable state persistence for
  agent task recovery. Pekko Persistence journals use JDBC.
