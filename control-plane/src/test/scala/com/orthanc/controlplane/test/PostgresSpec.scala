package com.orthanc.controlplane.test

import com.dimafeng.testcontainers.PostgreSQLContainer
import com.dimafeng.testcontainers.scalatest.TestContainerForAll
import org.flywaydb.core.Flyway
import org.scalatest.{BeforeAndAfterAll, BeforeAndAfterEach}
import org.scalatest.matchers.should.Matchers
import org.scalatest.wordspec.AnyWordSpec
import org.testcontainers.utility.DockerImageName
import scalikejdbc.{
  ConnectionPool,
  DB,
  GlobalSettings,
  LoggingSQLAndTimeSettings
}

/** Base trait for integration tests that need a real PostgreSQL database.
  *
  * Spins up a PostgreSQL 16 container via Testcontainers, runs all Flyway
  * migrations, and truncates tables between tests for isolation.
  */
trait PostgresSpec
    extends AnyWordSpec
    with Matchers
    with TestContainerForAll
    with BeforeAndAfterEach
    with BeforeAndAfterAll:

  override val containerDef: PostgreSQLContainer.Def =
    PostgreSQLContainer.Def(
      dockerImageName = DockerImageName.parse("postgres:16-alpine"),
      databaseName = "orthanc_test",
      username = "test",
      password = "test"
    )

  /** Whether to create ADR-0017 enrollment base tables before Flyway runs.
    * Override to true in specs that test enrollment features.
    */
  protected def createEnrollmentBaseTables: Boolean = false

  override def afterContainersStart(container: PostgreSQLContainer): Unit =
    super.afterContainersStart(container)

    // Suppress ScalikeJDBC SQL logging in tests
    GlobalSettings.loggingSQLAndTime = LoggingSQLAndTimeSettings(
      enabled = false
    )

    ConnectionPool.singleton(
      container.jdbcUrl,
      container.username,
      container.password
    )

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

    val flyway = Flyway
      .configure()
      .dataSource(container.jdbcUrl, container.username, container.password)
      .locations("classpath:db/migration")
      .load()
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
