package com.orthanc.controlplane.grpc

import com.orthanc.controlplane.service.{HeartbeatDirective, HeartbeatService}
import com.typesafe.scalalogging.LazyLogging
import io.grpc.Status
import org.apache.pekko.NotUsed
import org.apache.pekko.grpc.scaladsl.Metadata
import org.apache.pekko.stream.scaladsl.Source
import orthanc.uruk.v1.*

import java.util.UUID
import scala.concurrent.{ExecutionContext, Future}

/** gRPC implementation of ObservabilityService (pekko-grpc Power API).
  *
  * Only the Heartbeat RPC is implemented; all others return UNIMPLEMENTED.
  * Streaming RPCs use Pekko Streams Source instead of grpc-java StreamObserver.
  */
class HeartbeatServiceImpl(
    heartbeatService: HeartbeatService
)(using ec: ExecutionContext)
    extends ObservabilityServicePowerApi
    with LazyLogging:

  override def heartbeat(
      request: HeartbeatRequest,
      metadata: Metadata
  ): Future[HeartbeatResponse] =
    // Validate claimed identity against peer certificate (FR-004)
    val certNodeId = metadata.getText("x-peer-node-id")
    val certProjectId = metadata.getText("x-peer-project-id")
    val identityValid = (certNodeId, certProjectId) match
      case (Some(cn), Some(cp)) =>
        cn == request.nodeId && cp == request.projectId
      case (None, None) =>
        // No cert headers = non-mTLS context. Allow.
        true
      case _ =>
        false

    if !identityValid then
      logger.warn(
        s"Heartbeat identity mismatch: claimed node=${request.nodeId} project=${request.projectId}, " +
          s"cert node=${certNodeId.getOrElse("?")} project=${certProjectId.getOrElse("?")}"
      )
      return Future.failed(
        Status.PERMISSION_DENIED
          .withDescription("Certificate identity does not match claimed identity")
          .asRuntimeException()
      )

    Future {
      val nodeId = UUID.fromString(request.nodeId)
      val projectId = UUID.fromString(request.projectId)

      heartbeatService.processHeartbeat(nodeId, projectId, request.drainComplete) match
        case Right(result) =>
          val directives = result.directives.map { d =>
            d match
              case HeartbeatDirective.UnenrollProject(pid) =>
                Directive(
                  `type` = DirectiveType.DIRECTIVE_UNENROLL_PROJECT,
                  reason = s"Node unenrolled from project $pid"
                )
              case HeartbeatDirective.DecommissionConfirmed(pid) =>
                Directive(
                  `type` = DirectiveType.DIRECTIVE_DECOMMISSION_CONFIRMED,
                  reason = s"Node decommissioned from project $pid"
                )
          }
          HeartbeatResponse(
            acknowledged = result.acknowledged,
            directives = directives
          )
        case Left(error) =>
          throw Status.NOT_FOUND.withDescription(error).asRuntimeException()
    }

  override def reportEvent(
      request: UrukEvent,
      metadata: Metadata
  ): Future[EventAck] =
    Future.failed(
      Status.UNIMPLEMENTED
        .withDescription("ReportEvent not yet implemented")
        .asRuntimeException()
    )

  override def streamEvents(
      in: Source[UrukEvent, NotUsed],
      metadata: Metadata
  ): Future[EventStreamAck] =
    Future.failed(
      Status.UNIMPLEMENTED
        .withDescription("StreamEvents not yet implemented")
        .asRuntimeException()
    )

  override def getNodeStatus(
      request: NodeStatusRequest,
      metadata: Metadata
  ): Future[NodeStatusResponse] =
    Future.failed(
      Status.UNIMPLEMENTED
        .withDescription("GetNodeStatus not yet implemented")
        .asRuntimeException()
    )

  override def getFleetStatus(
      request: FleetStatusRequest,
      metadata: Metadata
  ): Future[FleetStatusResponse] =
    Future.failed(
      Status.UNIMPLEMENTED
        .withDescription("GetFleetStatus not yet implemented")
        .asRuntimeException()
    )

  override def subscribeFleetStatus(
      request: FleetSubscribeRequest,
      metadata: Metadata
  ): Source[FleetStatusUpdate, NotUsed] =
    Source.failed(
      Status.UNIMPLEMENTED
        .withDescription("SubscribeFleetStatus not yet implemented")
        .asRuntimeException()
    )
