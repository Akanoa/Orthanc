package com.orthanc.controlplane.grpc

import org.apache.pekko.actor.typed.ActorSystem
import org.apache.pekko.grpc.scaladsl.WebHandler
import org.apache.pekko.http.scaladsl.model.{HttpRequest, HttpResponse}
import com.orthanc.enrollment.v1.{
  NodeEnrollmentService,
  NodeEnrollmentServicePowerApiHandler
}
import orthanc.uruk.v1.{
  ObservabilityService,
  ObservabilityServicePowerApiHandler
}
import org.apache.pekko.grpc.scaladsl.ServerReflection

import scala.concurrent.Future

/** Composes all gRPC service handlers into a single handler function suitable
  * for integration with Pekko HTTP.
  *
  * Uses `WebHandler.grpcWebHandler` to multiplex multiple gRPC services on the
  * same endpoint with gRPC-Web support (HTTP/1.1 compatible). This enables gRPC
  * calls through HTTP/1.1 reverse proxies while also accepting native gRPC
  * (HTTP/2). Includes CORS handling and gRPC server reflection.
  */
object GrpcRoutes:

  def handler(
      enrollmentImpl: NodeEnrollmentServiceImpl,
      heartbeatImpl: HeartbeatServiceImpl
  )(using system: ActorSystem[?]): HttpRequest => Future[HttpResponse] =
    WebHandler.grpcWebHandler(
      NodeEnrollmentServicePowerApiHandler.partial(enrollmentImpl),
      ObservabilityServicePowerApiHandler.partial(heartbeatImpl),
      ServerReflection.partial(
        List(NodeEnrollmentService, ObservabilityService)
      )
    )
