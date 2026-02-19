package com.orthanc.controlplane.service

import com.orthanc.controlplane.model.RegistrationStatus
import com.orthanc.controlplane.repository.{AuditRepository, NodeRegistrationRepository}
import com.orthanc.controlplane.test.{PostgresSpec, TestDataFactory}
import scalikejdbc.*

import java.util.UUID

class HeartbeatServiceSpec extends PostgresSpec:

  private val registrationRepository = NodeRegistrationRepository()
  private val auditRepository = AuditRepository()
  private val service = HeartbeatService(registrationRepository, auditRepository)

  "HeartbeatService.processHeartbeat" should {

    "acknowledge heartbeat for an active node" in {
      val (_, projectId, nodeId) = setupActiveNode()

      val result = service.processHeartbeat(nodeId, projectId)

      result.isRight shouldBe true
      val heartbeat = result.toOption.get
      heartbeat.acknowledged shouldBe true
      heartbeat.directives shouldBe empty
    }

    "update last_heartbeat_at timestamp" in {
      val (_, projectId, nodeId) = setupActiveNode()

      // Initially last_heartbeat_at is null
      val beforeHb = DB.readOnly { implicit session =>
        sql"SELECT last_heartbeat_at FROM node_registrations WHERE id = ${nodeId.toString}::uuid"
          .map(_.timestampOpt("last_heartbeat_at"))
          .single
          .apply()
          .flatten
      }
      beforeHb shouldBe None

      service.processHeartbeat(nodeId, projectId)

      val afterHb = DB.readOnly { implicit session =>
        sql"SELECT last_heartbeat_at FROM node_registrations WHERE id = ${nodeId.toString}::uuid"
          .map(_.timestampOpt("last_heartbeat_at"))
          .single
          .apply()
          .flatten
      }
      afterHb shouldBe defined
    }

    "return unenroll directive for a draining node" in {
      val (_, projectId, nodeId) = setupActiveNode()

      // Set node to DRAINING
      DB.autoCommit { implicit session =>
        registrationRepository.updateStatus(
          nodeId,
          RegistrationStatus.Draining.value
        )
      }

      val result = service.processHeartbeat(nodeId, projectId)

      result.isRight shouldBe true
      val heartbeat = result.toOption.get
      heartbeat.acknowledged shouldBe true
      heartbeat.directives should have size 1
      heartbeat.directives.head shouldBe a[HeartbeatDirective.UnenrollProject]
    }

    "still update heartbeat for draining nodes" in {
      val (_, projectId, nodeId) = setupActiveNode()

      DB.autoCommit { implicit session =>
        registrationRepository.updateStatus(
          nodeId,
          RegistrationStatus.Draining.value
        )
      }

      service.processHeartbeat(nodeId, projectId)

      val afterHb = DB.readOnly { implicit session =>
        sql"SELECT last_heartbeat_at FROM node_registrations WHERE id = ${nodeId.toString}::uuid"
          .map(_.timestampOpt("last_heartbeat_at"))
          .single
          .apply()
          .flatten
      }
      afterHb shouldBe defined
    }

    "recover a STALE node to ACTIVE on heartbeat" in {
      val (_, projectId, nodeId) = setupActiveNode()

      // Set node to STALE
      DB.autoCommit { implicit session =>
        registrationRepository.updateStatus(
          nodeId,
          RegistrationStatus.Stale.value
        )
      }

      val result = service.processHeartbeat(nodeId, projectId)

      result.isRight shouldBe true
      val heartbeat = result.toOption.get
      heartbeat.acknowledged shouldBe true
      heartbeat.directives shouldBe empty

      // Verify DB shows ACTIVE and last_heartbeat_at is set
      val (status, hbAt) = DB.readOnly { implicit session =>
        sql"SELECT status, last_heartbeat_at FROM node_registrations WHERE id = ${nodeId.toString}::uuid"
          .map(rs => (rs.string("status"), rs.timestampOpt("last_heartbeat_at")))
          .single
          .apply()
          .get
      }
      status shouldBe "ACTIVE"
      hbAt shouldBe defined
    }

    "return decommission-confirmed directive for a decommissioned node (idempotent)" in {
      val (_, projectId, nodeId) = setupActiveNode()

      DB.autoCommit { implicit session =>
        registrationRepository.updateStatus(
          nodeId,
          RegistrationStatus.Decommissioned.value
        )
      }

      val result = service.processHeartbeat(nodeId, projectId)

      result.isRight shouldBe true
      val heartbeat = result.toOption.get
      heartbeat.acknowledged shouldBe true
      heartbeat.directives should have size 1
      heartbeat.directives.head shouldBe a[HeartbeatDirective.DecommissionConfirmed]
    }

    "reject heartbeat for a non-existent node" in {
      val result =
        service.processHeartbeat(UUID.randomUUID(), UUID.randomUUID())
      result shouldBe Left("Node not found in project")
    }

    "reject heartbeat for a node in the wrong project" in {
      val (_, _, nodeId) = setupActiveNode()
      val wrongProjectId = UUID.randomUUID()

      val result = service.processHeartbeat(nodeId, wrongProjectId)
      result shouldBe Left("Node not found in project")
    }

    "transition DRAINING → DECOMMISSIONED when drain_complete is true" in {
      val (_, projectId, nodeId) = setupActiveNode()

      // Set node to DRAINING
      DB.autoCommit { implicit session =>
        registrationRepository.updateStatus(
          nodeId,
          RegistrationStatus.Draining.value
        )
      }

      val result = service.processHeartbeat(nodeId, projectId, drainComplete = true)

      result.isRight shouldBe true
      val heartbeat = result.toOption.get
      heartbeat.acknowledged shouldBe true
      heartbeat.directives should have size 1
      heartbeat.directives.head shouldBe a[HeartbeatDirective.DecommissionConfirmed]

      // Verify DB shows DECOMMISSIONED with decommissioned_at set
      val (status, decommAt) = DB.readOnly { implicit session =>
        sql"SELECT status, decommissioned_at FROM node_registrations WHERE id = ${nodeId.toString}::uuid"
          .map(rs => (rs.string("status"), rs.timestampOpt("decommissioned_at")))
          .single
          .apply()
          .get
      }
      status shouldBe "DECOMMISSIONED"
      decommAt shouldBe defined
    }

    "create audit entry when transitioning DRAINING → DECOMMISSIONED" in {
      val (_, projectId, nodeId) = setupActiveNode()

      DB.autoCommit { implicit session =>
        registrationRepository.updateStatus(
          nodeId,
          RegistrationStatus.Draining.value
        )
      }

      service.processHeartbeat(nodeId, projectId, drainComplete = true)

      // Verify audit entry was created
      val auditEntries = DB.readOnly { implicit session =>
        sql"SELECT action, resource_id FROM audit_entries WHERE resource_id = ${nodeId.toString}::uuid AND action = 'NODE_DECOMMISSIONED'"
          .map(rs => (rs.string("action"), rs.string("resource_id")))
          .list
          .apply()
      }
      auditEntries should have size 1
      auditEntries.head._1 shouldBe "NODE_DECOMMISSIONED"
    }

    "keep DRAINING status when drain_complete is false" in {
      val (_, projectId, nodeId) = setupActiveNode()

      DB.autoCommit { implicit session =>
        registrationRepository.updateStatus(
          nodeId,
          RegistrationStatus.Draining.value
        )
      }

      val result = service.processHeartbeat(nodeId, projectId, drainComplete = false)

      result.isRight shouldBe true
      val heartbeat = result.toOption.get
      heartbeat.directives should have size 1
      heartbeat.directives.head shouldBe a[HeartbeatDirective.UnenrollProject]

      // Verify DB still shows DRAINING
      val status = DB.readOnly { implicit session =>
        sql"SELECT status FROM node_registrations WHERE id = ${nodeId.toString}::uuid"
          .map(_.string("status"))
          .single
          .apply()
          .get
      }
      status shouldBe "DRAINING"
    }

    "ignore drain_complete for ACTIVE nodes" in {
      val (_, projectId, nodeId) = setupActiveNode()

      val result = service.processHeartbeat(nodeId, projectId, drainComplete = true)

      result.isRight shouldBe true
      val heartbeat = result.toOption.get
      heartbeat.acknowledged shouldBe true
      heartbeat.directives shouldBe empty

      // Verify DB still shows ACTIVE
      val status = DB.readOnly { implicit session =>
        sql"SELECT status FROM node_registrations WHERE id = ${nodeId.toString}::uuid"
          .map(_.string("status"))
          .single
          .apply()
          .get
      }
      status shouldBe "ACTIVE"
    }
  }

  // --- Helpers ---

  private def setupActiveNode(): (UUID, UUID, UUID) =
    val accountId = UUID.randomUUID()
    val nodeId = UUID.randomUUID()
    val (tenantId, projectId) = DB.autoCommit { implicit session =>
      TestDataFactory.createAccount(accountId)
      val (tenant, _) =
        TestDataFactory.createTenantWithOwner(accountId, "Heartbeat Org")
      val project =
        TestDataFactory.createProject(tenant.id, accountId, "Heartbeat Project")
      val token = TestDataFactory.createEnrollmentToken(
        project.id,
        accountId
      )
      TestDataFactory.createNodeRegistration(
        projectId = project.id,
        enrollmentTokenId = token.id,
        tenantId = Some(tenant.id),
        id = nodeId
      )
      (tenant.id, project.id)
    }
    (tenantId, projectId, nodeId)
