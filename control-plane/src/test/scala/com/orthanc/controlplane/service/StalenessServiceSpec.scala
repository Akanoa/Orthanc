package com.orthanc.controlplane.service

import com.orthanc.controlplane.model.RegistrationStatus
import com.orthanc.controlplane.repository.NodeRegistrationRepository
import com.orthanc.controlplane.test.{PostgresSpec, TestDataFactory}
import scalikejdbc.*

import java.time.Instant
import java.time.temporal.ChronoUnit
import java.util.UUID
import scala.concurrent.duration.*

class StalenessServiceSpec extends PostgresSpec:

  private val registrationRepository = NodeRegistrationRepository()
  private val service = StalenessService(registrationRepository)
  private val threshold = 5.minutes

  "StalenessService.sweepStaleNodes" should {

    "mark nodes with last_heartbeat_at older than threshold as STALE" in {
      val (_, projectId, nodeId) = setupActiveNode()

      // Set last_heartbeat_at to 10 minutes ago (beyond 5-min threshold)
      val oldHeartbeat = Instant.now().minus(10, ChronoUnit.MINUTES)
      DB.autoCommit { implicit session =>
        sql"UPDATE node_registrations SET last_heartbeat_at = $oldHeartbeat WHERE id = ${nodeId.toString}::uuid"
          .update.apply()
      }

      val count = service.sweepStaleNodes(threshold)
      count shouldBe 1

      val status = DB.readOnly { implicit session =>
        sql"SELECT status FROM node_registrations WHERE id = ${nodeId.toString}::uuid"
          .map(_.string("status")).single.apply()
      }
      status shouldBe Some("STALE")
    }

    "not mark nodes with last_heartbeat_at within threshold" in {
      val (_, projectId, nodeId) = setupActiveNode()

      // Set last_heartbeat_at to 2 minutes ago (within 5-min threshold)
      val recentHeartbeat = Instant.now().minus(2, ChronoUnit.MINUTES)
      DB.autoCommit { implicit session =>
        sql"UPDATE node_registrations SET last_heartbeat_at = $recentHeartbeat WHERE id = ${nodeId.toString}::uuid"
          .update.apply()
      }

      val count = service.sweepStaleNodes(threshold)
      count shouldBe 0

      val status = DB.readOnly { implicit session =>
        sql"SELECT status FROM node_registrations WHERE id = ${nodeId.toString}::uuid"
          .map(_.string("status")).single.apply()
      }
      status shouldBe Some("ACTIVE")
    }

    "not mark DRAINING nodes as STALE" in {
      val (_, projectId, nodeId) = setupActiveNode()

      val oldHeartbeat = Instant.now().minus(10, ChronoUnit.MINUTES)
      DB.autoCommit { implicit session =>
        sql"UPDATE node_registrations SET last_heartbeat_at = $oldHeartbeat, status = 'DRAINING' WHERE id = ${nodeId.toString}::uuid"
          .update.apply()
      }

      val count = service.sweepStaleNodes(threshold)
      count shouldBe 0

      val status = DB.readOnly { implicit session =>
        sql"SELECT status FROM node_registrations WHERE id = ${nodeId.toString}::uuid"
          .map(_.string("status")).single.apply()
      }
      status shouldBe Some("DRAINING")
    }

    "not mark DECOMMISSIONED nodes as STALE" in {
      val (_, projectId, nodeId) = setupActiveNode()

      val oldHeartbeat = Instant.now().minus(10, ChronoUnit.MINUTES)
      DB.autoCommit { implicit session =>
        sql"UPDATE node_registrations SET last_heartbeat_at = $oldHeartbeat, status = 'DECOMMISSIONED' WHERE id = ${nodeId.toString}::uuid"
          .update.apply()
      }

      val count = service.sweepStaleNodes(threshold)
      count shouldBe 0

      val status = DB.readOnly { implicit session =>
        sql"SELECT status FROM node_registrations WHERE id = ${nodeId.toString}::uuid"
          .map(_.string("status")).single.apply()
      }
      status shouldBe Some("DECOMMISSIONED")
    }

    "mark nodes with NULL last_heartbeat_at and enrolled_at older than threshold as STALE" in {
      val (_, projectId, nodeId) = setupActiveNode()

      // Set enrolled_at to 10 minutes ago, last_heartbeat_at stays NULL
      val oldEnrolledAt = Instant.now().minus(10, ChronoUnit.MINUTES)
      DB.autoCommit { implicit session =>
        sql"UPDATE node_registrations SET enrolled_at = $oldEnrolledAt, last_heartbeat_at = NULL WHERE id = ${nodeId.toString}::uuid"
          .update.apply()
      }

      val count = service.sweepStaleNodes(threshold)
      count shouldBe 1

      val status = DB.readOnly { implicit session =>
        sql"SELECT status FROM node_registrations WHERE id = ${nodeId.toString}::uuid"
          .map(_.string("status")).single.apply()
      }
      status shouldBe Some("STALE")
    }

    "not mark nodes with NULL last_heartbeat_at and enrolled_at within threshold" in {
      val (_, projectId, nodeId) = setupActiveNode()

      // enrolled_at is set to now() by createNodeRegistration, last_heartbeat_at is NULL
      // This node was just enrolled, should not be stale
      val count = service.sweepStaleNodes(threshold)
      count shouldBe 0

      val status = DB.readOnly { implicit session =>
        sql"SELECT status FROM node_registrations WHERE id = ${nodeId.toString}::uuid"
          .map(_.string("status")).single.apply()
      }
      status shouldBe Some("ACTIVE")
    }

    "return count and details of transitioned nodes" in {
      val (_, projectId1, nodeId1) = setupActiveNode()
      val (_, projectId2, nodeId2) = setupActiveNode()

      val oldHeartbeat = Instant.now().minus(10, ChronoUnit.MINUTES)
      DB.autoCommit { implicit session =>
        // Both nodes have old heartbeats
        sql"UPDATE node_registrations SET last_heartbeat_at = $oldHeartbeat WHERE id = ${nodeId1.toString}::uuid"
          .update.apply()
        sql"UPDATE node_registrations SET last_heartbeat_at = $oldHeartbeat WHERE id = ${nodeId2.toString}::uuid"
          .update.apply()
      }

      val count = service.sweepStaleNodes(threshold)
      count shouldBe 2

      // Verify both are STALE
      val statuses = DB.readOnly { implicit session =>
        sql"SELECT id, status FROM node_registrations WHERE id IN (${nodeId1.toString}::uuid, ${nodeId2.toString}::uuid)"
          .map(rs => rs.string("status")).list.apply()
      }
      statuses should contain only "STALE"
    }
  }

  // --- Helpers ---

  private def setupActiveNode(): (UUID, UUID, UUID) =
    val accountId = UUID.randomUUID()
    val nodeId = UUID.randomUUID()
    val suffix = UUID.randomUUID().toString.take(8)
    val (tenantId, projectId) = DB.autoCommit { implicit session =>
      TestDataFactory.createAccount(accountId)
      val (tenant, _) =
        TestDataFactory.createTenantWithOwner(accountId, s"Staleness Org $suffix")
      val project =
        TestDataFactory.createProject(tenant.id, accountId, s"Staleness Project $suffix")
      val tokenSecretHash = UUID.randomUUID().toString.getBytes.padTo(32, 0.toByte)
      val token = TestDataFactory.createEnrollmentToken(
        project.id,
        accountId,
        secretHash = tokenSecretHash
      )
      TestDataFactory.createNodeRegistration(
        projectId = project.id,
        enrollmentTokenId = token.id,
        id = nodeId
      )
      (tenant.id, project.id)
    }
    (tenantId, projectId, nodeId)
