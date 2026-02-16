package com.orthanc.controlplane.test

import org.flywaydb.core.Flyway
import org.scalatest.{BeforeAndAfterAll, BeforeAndAfterEach}
import org.scalatest.matchers.should.Matchers
import org.scalatest.wordspec.AnyWordSpec
import scalikejdbc.{
  ConnectionPool,
  DB,
  GlobalSettings,
  LoggingSQLAndTimeSettings
}

/** Base trait for integration tests that need a real PostgreSQL database.
  *
  * Connects to an external PostgreSQL instance configured via environment
  * variables (with defaults for local development). In CI, a postgres:16-alpine
  * service container provides the database.
  *
  * Environment variables:
  *   - TEST_DB_HOST (default: localhost)
  *   - TEST_DB_PORT (default: 5432)
  *   - TEST_DB_NAME (default: orthanc_test)
  *   - TEST_DB_USER (default: orthanc)
  *   - TEST_DB_PASSWORD (default: orthanc)
  */
trait PostgresSpec
    extends AnyWordSpec
    with Matchers
    with BeforeAndAfterEach
    with BeforeAndAfterAll:

  private val dbHost =
    sys.env.getOrElse("TEST_DB_HOST", "localhost")
  private val dbPort =
    sys.env.getOrElse("TEST_DB_PORT", "5432")
  private val dbName =
    sys.env.getOrElse("TEST_DB_NAME", "orthanc_test")
  private val dbUser =
    sys.env.getOrElse("TEST_DB_USER", "orthanc")
  private val dbPassword =
    sys.env.getOrElse("TEST_DB_PASSWORD", "orthanc")

  private val jdbcUrl =
    s"jdbc:postgresql://$dbHost:$dbPort/$dbName"

  /** Whether to create ADR-0017 enrollment base tables before Flyway runs.
    * Override to true in specs that test enrollment features.
    */
  protected def createEnrollmentBaseTables: Boolean = false

  override def beforeAll(): Unit =
    super.beforeAll()

    // Suppress ScalikeJDBC SQL logging in tests
    GlobalSettings.loggingSQLAndTime = LoggingSQLAndTimeSettings(
      enabled = false
    )

    ConnectionPool.singleton(jdbcUrl, dbUser, dbPassword)

    val flyway = Flyway
      .configure()
      .dataSource(jdbcUrl, dbUser, dbPassword)
      .locations("classpath:db/migration")
      .cleanDisabled(false)
      .load()

    // Clean the database first to ensure a fresh state.
    // Multiple test suites share the same DB and run in unpredictable order,
    // so we must wipe everything (including stale flyway_schema_history) before migrating.
    flyway.clean()

    // Create ADR-0017 base tables if needed (before Flyway, so V007 can ALTER them)
    if createEnrollmentBaseTables then
      DB.autoCommit { implicit session =>
        scalikejdbc
          .SQL("""
          CREATE TABLE IF NOT EXISTS enrollment_tokens (
            id UUID PRIMARY KEY DEFAULT gen_random_uuid(),
            project_id UUID,
            label VARCHAR(200),
            created_by UUID,
            created_at TIMESTAMPTZ NOT NULL DEFAULT now()
          );
          CREATE TABLE IF NOT EXISTS node_registrations (
            id UUID PRIMARY KEY DEFAULT gen_random_uuid(),
            project_id UUID,
            status VARCHAR(20) NOT NULL DEFAULT 'ENROLLED',
            created_at TIMESTAMPTZ NOT NULL DEFAULT now()
          )
        """)
          .execute
          .apply()
      }

    flyway.migrate()

  override def beforeEach(): Unit =
    super.beforeEach()
    DB.autoCommit { implicit session =>
      // Truncate in FK-safe order
      scalikejdbc
        .SQL(
          """TRUNCATE audit_entries, invitations, projects,
             tenant_memberships, tenants, credentials, accounts
             CASCADE"""
        )
        .execute
        .apply()

      // Also truncate enrollment tables if they exist
      if createEnrollmentBaseTables then
        scalikejdbc
          .SQL("TRUNCATE enrollment_tokens, node_registrations CASCADE")
          .execute
          .apply()
    }

  override def afterAll(): Unit =
    ConnectionPool.closeAll()
    super.afterAll()
