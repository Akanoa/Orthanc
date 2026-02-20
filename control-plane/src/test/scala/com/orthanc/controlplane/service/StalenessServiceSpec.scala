package com.orthanc.controlplane.service

import com.orthanc.controlplane.model.RegistrationStatus
import com.orthanc.controlplane.repository.{AuditRepository, NodeRegistrationRepository, ProjectRepository}
import com.orthanc.controlplane.test.{PostgresSpec, TestDataFactory}
import scalikejdbc.*

import java.time.Instant
import java.time.temporal.ChronoUnit
import java.util.UUID
import scala.concurrent.duration.*

class StalenessServiceSpec extends PostgresSpec:

  private val registrationRepository = NodeRegistrationRepository()
  private val auditRepository = AuditRepository()
  private val projectRepository = ProjectRepository()
  private val service = StalenessService(registrationRepository, auditRepository, projectRepository)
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

  "StalenessService.sweepDrainingNodes" should {

    "decommission DRAINING nodes with last_heartbeat_at older than threshold" in {
      val (_, projectId, nodeId) = setupActiveNode()

      val oldHeartbeat = Instant.now().minus(10, ChronoUnit.MINUTES)
      DB.autoCommit { implicit session =>
        sql"UPDATE node_registrations SET last_heartbeat_at = $oldHeartbeat, status = 'DRAINING' WHERE id = ${nodeId.toString}::uuid"
          .update.apply()
      }

      val count = service.sweepDrainingNodes(threshold)
      count shouldBe 1

      val (status, decommAt) = DB.readOnly { implicit session =>
        sql"SELECT status, decommissioned_at FROM node_registrations WHERE id = ${nodeId.toString}::uuid"
          .map(rs => (rs.string("status"), rs.timestampOpt("decommissioned_at")))
          .single.apply().get
      }
      status shouldBe "DECOMMISSIONED"
      decommAt shouldBe defined
    }

    "not decommission DRAINING nodes with recent heartbeat" in {
      val (_, projectId, nodeId) = setupActiveNode()

      val recentHeartbeat = Instant.now().minus(2, ChronoUnit.MINUTES)
      DB.autoCommit { implicit session =>
        sql"UPDATE node_registrations SET last_heartbeat_at = $recentHeartbeat, status = 'DRAINING' WHERE id = ${nodeId.toString}::uuid"
          .update.apply()
      }

      val count = service.sweepDrainingNodes(threshold)
      count shouldBe 0

      val status = DB.readOnly { implicit session =>
        sql"SELECT status FROM node_registrations WHERE id = ${nodeId.toString}::uuid"
          .map(_.string("status")).single.apply()
      }
      status shouldBe Some("DRAINING")
    }

    "not decommission ACTIVE nodes" in {
      val (_, projectId, nodeId) = setupActiveNode()

      val oldHeartbeat = Instant.now().minus(10, ChronoUnit.MINUTES)
      DB.autoCommit { implicit session =>
        sql"UPDATE node_registrations SET last_heartbeat_at = $oldHeartbeat WHERE id = ${nodeId.toString}::uuid"
          .update.apply()
      }

      val count = service.sweepDrainingNodes(threshold)
      count shouldBe 0

      val status = DB.readOnly { implicit session =>
        sql"SELECT status FROM node_registrations WHERE id = ${nodeId.toString}::uuid"
          .map(_.string("status")).single.apply()
      }
      status shouldBe Some("ACTIVE")
    }

    "decommission DRAINING nodes with NULL last_heartbeat_at and old enrolled_at" in {
      val (_, projectId, nodeId) = setupActiveNode()

      val oldEnrolledAt = Instant.now().minus(10, ChronoUnit.MINUTES)
      DB.autoCommit { implicit session =>
        sql"UPDATE node_registrations SET enrolled_at = $oldEnrolledAt, last_heartbeat_at = NULL, status = 'DRAINING' WHERE id = ${nodeId.toString}::uuid"
          .update.apply()
      }

      val count = service.sweepDrainingNodes(threshold)
      count shouldBe 1

      val status = DB.readOnly { implicit session =>
        sql"SELECT status FROM node_registrations WHERE id = ${nodeId.toString}::uuid"
          .map(_.string("status")).single.apply()
      }
      status shouldBe Some("DECOMMISSIONED")
    }

    "not decommission DRAINING nodes with NULL last_heartbeat_at and recent enrolled_at" in {
      val (_, projectId, nodeId) = setupActiveNode()

      DB.autoCommit { implicit session =>
        sql"UPDATE node_registrations SET status = 'DRAINING' WHERE id = ${nodeId.toString}::uuid"
          .update.apply()
      }

      val count = service.sweepDrainingNodes(threshold)
      count shouldBe 0

      val status = DB.readOnly { implicit session =>
        sql"SELECT status FROM node_registrations WHERE id = ${nodeId.toString}::uuid"
          .map(_.string("status")).single.apply()
      }
      status shouldBe Some("DRAINING")
    }

    "create audit entry for each auto-decommissioned node" in {
      val (_, projectId, nodeId) = setupActiveNode()

      val oldHeartbeat = Instant.now().minus(10, ChronoUnit.MINUTES)
      DB.autoCommit { implicit session =>
        sql"UPDATE node_registrations SET last_heartbeat_at = $oldHeartbeat, status = 'DRAINING' WHERE id = ${nodeId.toString}::uuid"
          .update.apply()
      }

      service.sweepDrainingNodes(threshold)

      val auditEntries = DB.readOnly { implicit session =>
        sql"SELECT action, details FROM audit_entries WHERE resource_id = ${nodeId.toString}::uuid AND action = 'NODE_DECOMMISSIONED'"
          .map(rs => (rs.string("action"), rs.stringOpt("details")))
          .list.apply()
      }
      auditEntries should have size 1
      auditEntries.head._1 shouldBe "NODE_DECOMMISSIONED"
      auditEntries.head._2.get should include("auto_decommission_silent")
    }

    "handle multiple DRAINING nodes in one sweep" in {
      val (_, _, nodeId1) = setupActiveNode()
      val (_, _, nodeId2) = setupActiveNode()

      val oldHeartbeat = Instant.now().minus(10, ChronoUnit.MINUTES)
      DB.autoCommit { implicit session =>
        sql"UPDATE node_registrations SET last_heartbeat_at = $oldHeartbeat, status = 'DRAINING' WHERE id = ${nodeId1.toString}::uuid"
          .update.apply()
        sql"UPDATE node_registrations SET last_heartbeat_at = $oldHeartbeat, status = 'DRAINING' WHERE id = ${nodeId2.toString}::uuid"
          .update.apply()
      }

      val count = service.sweepDrainingNodes(threshold)
      count shouldBe 2

      val statuses = DB.readOnly { implicit session =>
        sql"SELECT status FROM node_registrations WHERE id IN (${nodeId1.toString}::uuid, ${nodeId2.toString}::uuid)"
          .map(_.string("status")).list.apply()
      }
      statuses should contain only "DECOMMISSIONED"
    }

    "not decommission already-DECOMMISSIONED nodes" in {
      val (_, projectId, nodeId) = setupActiveNode()

      val oldHeartbeat = Instant.now().minus(10, ChronoUnit.MINUTES)
      DB.autoCommit { implicit session =>
        sql"UPDATE node_registrations SET last_heartbeat_at = $oldHeartbeat, status = 'DECOMMISSIONED', decommissioned_at = now() WHERE id = ${nodeId.toString}::uuid"
          .update.apply()
      }

      val count = service.sweepDrainingNodes(threshold)
      count shouldBe 0
    }
  }

  "StalenessService.sweepPendingDeletionProjects" should {

    "soft-delete PENDING_DELETION project with all nodes DECOMMISSIONED" in {
      val (tenantId, projectId, nodeId) = setupActiveNode()

      // Transition project to PENDING_DELETION
      DB.autoCommit { implicit session =>
        sql"""UPDATE projects SET status = 'PENDING_DELETION', deletion_requested_at = now(),
              updated_at = now() WHERE id = ${projectId.toString}::uuid""".update.apply()
      }
      // Decommission the node
      DB.autoCommit { implicit session =>
        sql"""UPDATE node_registrations SET status = 'DECOMMISSIONED', decommissioned_at = now()
              WHERE id = ${nodeId.toString}::uuid""".update.apply()
      }

      val count = service.sweepPendingDeletionProjects()
      count shouldBe 1

      val status = DB.readOnly { implicit session =>
        sql"SELECT status FROM projects WHERE id = ${projectId.toString}::uuid"
          .map(_.string("status")).single.apply()
      }
      status shouldBe Some("DELETED")
    }

    "not finalize PENDING_DELETION project with DRAINING nodes" in {
      val (tenantId, projectId, nodeId) = setupActiveNode()

      DB.autoCommit { implicit session =>
        sql"""UPDATE projects SET status = 'PENDING_DELETION', deletion_requested_at = now(),
              updated_at = now() WHERE id = ${projectId.toString}::uuid""".update.apply()
        sql"""UPDATE node_registrations SET status = 'DRAINING'
              WHERE id = ${nodeId.toString}::uuid""".update.apply()
      }

      val count = service.sweepPendingDeletionProjects()
      count shouldBe 0

      val status = DB.readOnly { implicit session =>
        sql"SELECT status FROM projects WHERE id = ${projectId.toString}::uuid"
          .map(_.string("status")).single.apply()
      }
      status shouldBe Some("PENDING_DELETION")
    }

    "finalize multiple PENDING_DELETION projects in one sweep" in {
      val (_, projectId1, nodeId1) = setupActiveNode()
      val (_, projectId2, nodeId2) = setupActiveNode()

      DB.autoCommit { implicit session =>
        sql"""UPDATE projects SET status = 'PENDING_DELETION', deletion_requested_at = now(),
              updated_at = now() WHERE id IN (${projectId1.toString}::uuid, ${projectId2.toString}::uuid)""".update.apply()
        sql"""UPDATE node_registrations SET status = 'DECOMMISSIONED', decommissioned_at = now()
              WHERE id IN (${nodeId1.toString}::uuid, ${nodeId2.toString}::uuid)""".update.apply()
      }

      val count = service.sweepPendingDeletionProjects()
      count shouldBe 2
    }

    "create audit entry for each finalized project" in {
      val (tenantId, projectId, nodeId) = setupActiveNode()

      DB.autoCommit { implicit session =>
        sql"""UPDATE projects SET status = 'PENDING_DELETION', deletion_requested_at = now(),
              updated_at = now() WHERE id = ${projectId.toString}::uuid""".update.apply()
        sql"""UPDATE node_registrations SET status = 'DECOMMISSIONED', decommissioned_at = now()
              WHERE id = ${nodeId.toString}::uuid""".update.apply()
      }

      service.sweepPendingDeletionProjects()

      val auditEntries = DB.readOnly { implicit session =>
        sql"""SELECT action, details FROM audit_entries
              WHERE resource_id = ${projectId.toString}::uuid AND action = 'PROJECT_SOFT_DELETED'"""
          .map(rs => (rs.string("action"), rs.stringOpt("details")))
          .list.apply()
      }
      auditEntries should have size 1
      auditEntries.head._2.get should include("sweep_all_nodes_decommissioned")
    }

    "not touch ACTIVE projects" in {
      val (_, projectId, _) = setupActiveNode()

      val count = service.sweepPendingDeletionProjects()
      count shouldBe 0

      val status = DB.readOnly { implicit session =>
        sql"SELECT status FROM projects WHERE id = ${projectId.toString}::uuid"
          .map(_.string("status")).single.apply()
      }
      status shouldBe Some("ACTIVE")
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
