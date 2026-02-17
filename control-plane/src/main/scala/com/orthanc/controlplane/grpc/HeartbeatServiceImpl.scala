package com.orthanc.controlplane.grpc

import com.orthanc.controlplane.service.{HeartbeatDirective, HeartbeatService}
import io.grpc.Status
import io.grpc.stub.StreamObserver
import orthanc.uruk.v1.uruk_observability.*

import java.util.UUID
import scala.concurrent.{ExecutionContext, Future}

/** gRPC implementation of ObservabilityService.
  *
  * Only the Heartbeat RPC is implemented; all others return UNIMPLEMENTED.
  */
class HeartbeatServiceImpl(
    heartbeatService: HeartbeatService
)(using ec: ExecutionContext)
    extends ObservabilityServiceGrpc.ObservabilityService:

  override def heartbeat(request: HeartbeatRequest): Future[HeartbeatResponse] =
    Future {
      val nodeId = UUID.fromString(request.nodeId)
      val projectId = UUID.fromString(request.projectId)

      heartbeatService.processHeartbeat(nodeId, projectId) match
        case Right(result) =>
          val directives = result.directives.map { d =>
            d match
              case HeartbeatDirective.UnenrollProject(pid) =>
                Directive(
                  `type` = DirectiveType.DIRECTIVE_UNENROLL_PROJECT,
                  reason = s"Node unenrolled from project $pid"
                )
          }
          HeartbeatResponse(
            acknowledged = result.acknowledged,
            directives = directives
          )
        case Left(error) =>
          throw Status.NOT_FOUND.withDescription(error).asRuntimeException()
    }

  override def reportEvent(request: UrukEvent): Future[EventAck] =
    Future.failed(
      Status.UNIMPLEMENTED
        .withDescription("ReportEvent not yet implemented")
        .asRuntimeException()
    )

  override def streamEvents(
      responseObserver: StreamObserver[EventStreamAck]
  ): StreamObserver[UrukEvent] =
    responseObserver.onError(
      Status.UNIMPLEMENTED
        .withDescription("StreamEvents not yet implemented")
        .asRuntimeException()
    )
    new StreamObserver[UrukEvent]:
      override def onNext(value: UrukEvent): Unit = ()
      override def onError(t: Throwable): Unit = ()
      override def onCompleted(): Unit = ()

  override def getNodeStatus(
      request: NodeStatusRequest
  ): Future[NodeStatusResponse] =
    Future.failed(
      Status.UNIMPLEMENTED
        .withDescription("GetNodeStatus not yet implemented")
        .asRuntimeException()
    )

  override def getFleetStatus(
      request: FleetStatusRequest
  ): Future[FleetStatusResponse] =
    Future.failed(
      Status.UNIMPLEMENTED
        .withDescription("GetFleetStatus not yet implemented")
        .asRuntimeException()
    )

  override def subscribeFleetStatus(
      request: FleetSubscribeRequest,
      responseObserver: StreamObserver[FleetStatusUpdate]
  ): Unit =
    responseObserver.onError(
      Status.UNIMPLEMENTED
        .withDescription("SubscribeFleetStatus not yet implemented")
        .asRuntimeException()
    )
