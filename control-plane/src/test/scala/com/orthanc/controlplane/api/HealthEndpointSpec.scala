package com.orthanc.controlplane.api

import org.apache.pekko.http.scaladsl.testkit.ScalatestRouteTest
import org.apache.pekko.http.scaladsl.model.StatusCodes
import org.scalatest.matchers.should.Matchers
import org.scalatest.wordspec.AnyWordSpec
import io.circe.parser.*
import com.orthanc.controlplane.model.HealthStatus

import java.util.concurrent.atomic.AtomicReference

class HealthEndpointSpec extends AnyWordSpec with Matchers with ScalatestRouteTest:

  private def createEndpoint(status: HealthStatus = HealthStatus.Healthy): HealthEndpoint =
    HealthEndpoint(new AtomicReference(status))

  "GET /health" should {
    "return 200 with health status JSON when healthy" in {
      val healthEndpoint = createEndpoint()
      Get("/health") ~> healthEndpoint.route ~> check {
        status shouldBe StatusCodes.OK
        val json = parse(responseAs[String]).getOrElse(fail("Invalid JSON"))
        val obj = json.asObject.getOrElse(fail("Expected JSON object"))
        obj("status").flatMap(_.asString) shouldBe Some("healthy")
        obj("serviceName").flatMap(_.asString) shouldBe Some("orthanc-control-plane")
        obj("version").flatMap(_.asString) shouldBe defined
      }
    }

    "include the service name" in {
      val healthEndpoint = createEndpoint()
      Get("/health") ~> healthEndpoint.route ~> check {
        val json = parse(responseAs[String]).getOrElse(fail("Invalid JSON"))
        val obj = json.asObject.getOrElse(fail("Expected JSON object"))
        obj("serviceName").flatMap(_.asString) shouldBe Some("orthanc-control-plane")
      }
    }

    "include the version" in {
      val healthEndpoint = createEndpoint()
      Get("/health") ~> healthEndpoint.route ~> check {
        val json = parse(responseAs[String]).getOrElse(fail("Invalid JSON"))
        val obj = json.asObject.getOrElse(fail("Expected JSON object"))
        obj("version").flatMap(_.asString) shouldBe defined
      }
    }

    "return 503 with shutting_down status when shutting down" in {
      val healthEndpoint = createEndpoint(HealthStatus.ShuttingDown)
      Get("/health") ~> healthEndpoint.route ~> check {
        status shouldBe StatusCodes.ServiceUnavailable
        val json = parse(responseAs[String]).getOrElse(fail("Invalid JSON"))
        val obj = json.asObject.getOrElse(fail("Expected JSON object"))
        obj("status").flatMap(_.asString) shouldBe Some("shutting_down")
        obj("serviceName").flatMap(_.asString) shouldBe Some("orthanc-control-plane")
      }
    }

    "reflect dynamic health status changes" in {
      val ref = new AtomicReference(HealthStatus.Healthy)
      val healthEndpoint = HealthEndpoint(ref)

      Get("/health") ~> healthEndpoint.route ~> check {
        status shouldBe StatusCodes.OK
        val json = parse(responseAs[String]).getOrElse(fail("Invalid JSON"))
        json.asObject.flatMap(_("status")).flatMap(_.asString) shouldBe Some("healthy")
      }

      ref.set(HealthStatus.ShuttingDown)

      Get("/health") ~> healthEndpoint.route ~> check {
        status shouldBe StatusCodes.ServiceUnavailable
        val json = parse(responseAs[String]).getOrElse(fail("Invalid JSON"))
        json.asObject.flatMap(_("status")).flatMap(_.asString) shouldBe Some("shutting_down")
      }
    }
  }
