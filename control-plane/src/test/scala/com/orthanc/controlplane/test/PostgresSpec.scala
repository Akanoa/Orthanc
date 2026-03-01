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

/** One-time database setup shared across all integration test suites.
  *
  * Runs Flyway clean + migrate exactly once per JVM. Subsequent suites reuse
  * the already-migrated schema, avoiding "non-empty schema" errors and
  * duplicate table creation races.
  */
object PostgresSetup:
  @volatile private var migrated = false

  private val dbHost = sys.env.getOrElse("TEST_DB_HOST", "localhost")
  private val dbPort = sys.env.getOrElse("TEST_DB_PORT", "5432")
  private val dbName = sys.env.getOrElse("TEST_DB_NAME", "orthanc_test")
  private val dbUser = sys.env.getOrElse("TEST_DB_USER", "orthanc")
  private val dbPassword = sys.env.getOrElse("TEST_DB_PASSWORD", "orthanc")
  val jdbcUrl: String = s"jdbc:postgresql://$dbHost:$dbPort/$dbName"
  val user: String = dbUser
  val password: String = dbPassword

  def ensureMigrated(): Unit = synchronized {
    if !migrated then
      ConnectionPool.singleton(jdbcUrl, dbUser, dbPassword)

      val flyway = Flyway
        .configure()
        .dataSource(jdbcUrl, dbUser, dbPassword)
        .locations("classpath:db/migration")
        .cleanDisabled(false)
        .load()

      flyway.clean()
      flyway.migrate()

      // V011 now creates enrollment_tokens, node_registrations, and
      // node_credentials tables via Flyway — no manual DDL needed here.
      migrated = true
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

  override def beforeAll(): Unit =
    super.beforeAll()

    GlobalSettings.loggingSQLAndTime = LoggingSQLAndTimeSettings(
      enabled = false
    )

    PostgresSetup.ensureMigrated()

  override def beforeEach(): Unit =
    super.beforeEach()
    DB.autoCommit { implicit session =>
      scalikejdbc
        .SQL(
          """TRUNCATE audit_entries, invitations, projects,
             tenant_memberships, tenants, credentials, accounts,
             node_credentials, node_registrations, enrollment_tokens,
             project_repositories, project_ai_providers, system_settings,
             conversation_messages, project_conversations,
             project_agents, project_agent_roles
             CASCADE"""
        )
        .execute
        .apply()
      // Re-insert the system account used as actor_id for automated audit entries
      // (originally created by V014 migration, but wiped by TRUNCATE above)
      scalikejdbc
        .SQL(
          """INSERT INTO accounts (id, user_handle, is_active)
             VALUES ('00000000-0000-0000-0000-000000000000'::uuid,
                     '\x00000000000000000000000000000000'::bytea, true)
             ON CONFLICT (id) DO NOTHING"""
        )
        .execute
        .apply()
    }
