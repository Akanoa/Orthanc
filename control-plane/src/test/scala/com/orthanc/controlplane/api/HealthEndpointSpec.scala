package com.orthanc.controlplane.api

import org.apache.pekko.http.scaladsl.testkit.ScalatestRouteTest
import org.apache.pekko.http.scaladsl.model.StatusCodes
import org.scalatest.matchers.should.Matchers
import org.scalatest.wordspec.AnyWordSpec
import io.circe.parser.*

class HealthEndpointSpec extends AnyWordSpec with Matchers with ScalatestRouteTest:

  private val healthEndpoint = HealthEndpoint()

  "GET /health" should {
    "return 200 with health status JSON" in {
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
      Get("/health") ~> healthEndpoint.route ~> check {
        val json = parse(responseAs[String]).getOrElse(fail("Invalid JSON"))
        val obj = json.asObject.getOrElse(fail("Expected JSON object"))
        obj("serviceName").flatMap(_.asString) shouldBe Some("orthanc-control-plane")
      }
    }

    "include the version" in {
      Get("/health") ~> healthEndpoint.route ~> check {
        val json = parse(responseAs[String]).getOrElse(fail("Invalid JSON"))
        val obj = json.asObject.getOrElse(fail("Expected JSON object"))
        val version = obj("version").flatMap(_.asString)
        version shouldBe defined
        version.get should not be empty
      }
    }
  }
