package com.orthanc.controlplane.api

import org.apache.pekko.http.scaladsl.testkit.ScalatestRouteTest
import org.apache.pekko.http.scaladsl.model.StatusCodes
import org.scalatest.matchers.should.Matchers
import org.scalatest.wordspec.AnyWordSpec
import io.circe.parser.*

class VersionEndpointSpec extends AnyWordSpec with Matchers with ScalatestRouteTest:

  private val versionEndpoint = VersionEndpoint()

  "GET /version" should {
    "return 200 with build info JSON" in {
      Get("/version") ~> versionEndpoint.route ~> check {
        status shouldBe StatusCodes.OK
        val json = parse(responseAs[String]).getOrElse(fail("Invalid JSON"))
        val obj = json.asObject.getOrElse(fail("Expected JSON object"))

        obj("version").flatMap(_.asString) shouldBe defined
        obj("gitCommitHash").flatMap(_.asString) shouldBe defined
        obj("scalaVersion").flatMap(_.asString) shouldBe defined
        obj("sbtVersion").flatMap(_.asString) shouldBe defined
        obj("jvmVersion").flatMap(_.asString) shouldBe defined
      }
    }

    "include the correct version" in {
      Get("/version") ~> versionEndpoint.route ~> check {
        val json = parse(responseAs[String]).getOrElse(fail("Invalid JSON"))
        val obj = json.asObject.getOrElse(fail("Expected JSON object"))
        obj("version").flatMap(_.asString) shouldBe Some("0.1.0")
      }
    }

    "include a non-empty git commit hash" in {
      Get("/version") ~> versionEndpoint.route ~> check {
        val json = parse(responseAs[String]).getOrElse(fail("Invalid JSON"))
        val obj = json.asObject.getOrElse(fail("Expected JSON object"))
        val hash = obj("gitCommitHash").flatMap(_.asString)
        hash shouldBe defined
        hash.get should not be empty
      }
    }

    "include the JVM version" in {
      Get("/version") ~> versionEndpoint.route ~> check {
        val json = parse(responseAs[String]).getOrElse(fail("Invalid JSON"))
        val obj = json.asObject.getOrElse(fail("Expected JSON object"))
        val jvm = obj("jvmVersion").flatMap(_.asString)
        jvm shouldBe defined
        jvm.get should not be empty
      }
    }
  }
