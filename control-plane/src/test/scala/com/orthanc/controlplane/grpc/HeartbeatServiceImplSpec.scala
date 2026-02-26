package com.orthanc.controlplane.grpc

import com.orthanc.controlplane.repository.{AuditRepository, NodeRegistrationRepository}
import com.orthanc.controlplane.service.HeartbeatService
import com.orthanc.controlplane.test.{PostgresSpec, TestDataFactory}
import io.grpc.StatusRuntimeException
import org.apache.pekko.grpc.scaladsl.{Metadata, MetadataEntry}
import org.apache.pekko.util.ByteString
import orthanc.uruk.v1.HeartbeatRequest
import scalikejdbc.*

import java.util.UUID
import scala.concurrent.{Await, ExecutionContext}
import scala.concurrent.duration.*

class HeartbeatServiceImplSpec extends PostgresSpec:

  private implicit val ec: ExecutionContext = scala.concurrent.ExecutionContext.global

  private val registrationRepository = NodeRegistrationRepository()
  private val auditRepository = AuditRepository()
  private val heartbeatService = HeartbeatService(registrationRepository, auditRepository)
  private val impl = HeartbeatServiceImpl(heartbeatService)

  private val emptyMetadata: Metadata = new Metadata:
    override val raw: Option[io.grpc.Metadata] = Some(new io.grpc.Metadata())
    def getText(key: String): Option[String] = None
    def getBinary(key: String): Option[ByteString] = None
    def asMap: Map[String, List[MetadataEntry]] = Map.empty
    def asList: List[(String, MetadataEntry)] = List.empty

  private def metadataWithPeerIdentity(nodeId: UUID, projectId: UUID): Metadata =
    val headers = Map(
      "x-peer-node-id" -> nodeId.toString,
      "x-peer-project-id" -> projectId.toString
    )
    new Metadata:
      override val raw: Option[io.grpc.Metadata] = Some(new io.grpc.Metadata())
      def getText(key: String): Option[String] = headers.get(key)
      def getBinary(key: String): Option[ByteString] = None
      def asMap: Map[String, List[MetadataEntry]] = Map.empty
      def asList: List[(String, MetadataEntry)] = List.empty

  private def setupActiveNode(): (UUID, UUID) =
    val accountId = UUID.randomUUID()
    val suffix = UUID.randomUUID().toString.take(8)
    DB.autoCommit { implicit session =>
      TestDataFactory.createAccount(accountId)
      val (tenant, _) = TestDataFactory.createTenantWithOwner(accountId, s"HB Impl Org $suffix")
      val project = TestDataFactory.createProject(tenant.id, accountId, s"HB Impl Proj $suffix")
      val token = TestDataFactory.createEnrollmentToken(project.id, accountId)
      val node = TestDataFactory.createNodeRegistration(project.id, token.id)
      (project.id, node.id)
    }

  "HeartbeatServiceImpl" should {

    "accept heartbeat when cert identity matches claimed identity" in {
      val (projectId, nodeId) = setupActiveNode()
      val md = metadataWithPeerIdentity(nodeId, projectId)
      val request = HeartbeatRequest(nodeId = nodeId.toString, projectId = projectId.toString)

      val result = Await.result(impl.heartbeat(request, md), 5.seconds)
      result.acknowledged shouldBe true
    }

    "reject heartbeat when cert nodeId does not match claimed nodeId" in {
      val (projectId, nodeId) = setupActiveNode()
      val differentNodeId = UUID.randomUUID()
      val md = metadataWithPeerIdentity(differentNodeId, projectId)
      val request = HeartbeatRequest(nodeId = nodeId.toString, projectId = projectId.toString)

      val ex = intercept[StatusRuntimeException] {
        Await.result(impl.heartbeat(request, md), 5.seconds)
      }
      ex.getStatus.getCode.value() shouldBe io.grpc.Status.PERMISSION_DENIED.getCode.value()
      ex.getStatus.getDescription should include("Certificate identity")
    }

    "reject heartbeat when cert projectId does not match claimed projectId" in {
      val (projectId, nodeId) = setupActiveNode()
      val differentProjectId = UUID.randomUUID()
      val md = metadataWithPeerIdentity(nodeId, differentProjectId)
      val request = HeartbeatRequest(nodeId = nodeId.toString, projectId = projectId.toString)

      val ex = intercept[StatusRuntimeException] {
        Await.result(impl.heartbeat(request, md), 5.seconds)
      }
      ex.getStatus.getCode.value() shouldBe io.grpc.Status.PERMISSION_DENIED.getCode.value()
    }

    "accept heartbeat without cert headers (non-mTLS context)" in {
      val (projectId, nodeId) = setupActiveNode()
      val request = HeartbeatRequest(nodeId = nodeId.toString, projectId = projectId.toString)

      val result = Await.result(impl.heartbeat(request, emptyMetadata), 5.seconds)
      result.acknowledged shouldBe true
    }
  }
