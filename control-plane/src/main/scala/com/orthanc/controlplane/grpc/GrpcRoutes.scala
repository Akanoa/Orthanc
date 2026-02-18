package com.orthanc.controlplane.grpc

import org.apache.pekko.actor.typed.ActorSystem
import org.apache.pekko.grpc.scaladsl.ServiceHandler
import org.apache.pekko.http.scaladsl.model.{HttpRequest, HttpResponse}
import com.orthanc.enrollment.v1.node_enrollment.{
  NodeEnrollmentService,
  NodeEnrollmentServicePowerApiHandler
}
import orthanc.uruk.v1.uruk_observability.{
  ObservabilityService,
  ObservabilityServicePowerApiHandler
}
import org.apache.pekko.grpc.scaladsl.ServerReflection

import scala.concurrent.Future

/** Composes all gRPC service handlers into a single handler function suitable
  * for integration with Pekko HTTP.
  *
  * Uses `ServiceHandler.concatOrNotFound` to multiplex multiple gRPC services
  * on the same HTTP/2 endpoint. Includes gRPC server reflection for tooling
  * like `grpcurl`.
  */
object GrpcRoutes:

  def handler(
      enrollmentImpl: NodeEnrollmentServiceImpl,
      heartbeatImpl: HeartbeatServiceImpl
  )(using system: ActorSystem[?]): HttpRequest => Future[HttpResponse] =
    ServiceHandler.concatOrNotFound(
      NodeEnrollmentServicePowerApiHandler.partial(enrollmentImpl),
      ObservabilityServicePowerApiHandler.partial(heartbeatImpl),
      ServerReflection.partial(
        List(NodeEnrollmentService, ObservabilityService)
      )
    )
