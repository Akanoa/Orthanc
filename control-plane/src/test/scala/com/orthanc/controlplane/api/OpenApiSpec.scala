package com.orthanc.controlplane.api

import com.orthanc.controlplane.auth.SessionManager
import com.orthanc.controlplane.model.HealthStatus
import io.circe.parser.parse as parseJson
import io.circe.syntax.*
import sttp.apispec.openapi.circe.*
import org.apache.pekko.http.scaladsl.model.StatusCodes
import org.apache.pekko.http.scaladsl.model.headers.{
  `Access-Control-Allow-Origin`,
  Origin
}
import org.apache.pekko.http.scaladsl.testkit.ScalatestRouteTest
import org.scalatest.matchers.should.Matchers
import org.scalatest.wordspec.AnyWordSpec

import java.util.concurrent.atomic.AtomicReference

class OpenApiSpec extends AnyWordSpec with Matchers with ScalatestRouteTest:

  private val sessionManager = SessionManager()

  private val healthEndpoint =
    HealthEndpoint(new AtomicReference(HealthStatus.Healthy))
  private val versionEndpoint = VersionEndpoint()

  private val coreEndpoints =
    List(healthEndpoint.endpoint, versionEndpoint.endpoint) ++
      SessionEndpoints(sessionManager).endpoints

  private val openApiEndpoints = OpenApiEndpoints(coreEndpoints)
  private val allEndpoints = coreEndpoints ++ openApiEndpoints.endpoints

  private val apiRoute =
    ApiRoutes.create(Nil, allEndpoints, openApiEndpoints.routes)

  "OpenAPI document generation" should {
    "produce valid JSON" in {
      Get("/openapi.json") ~> apiRoute ~> check {
        status shouldBe StatusCodes.OK
        val body = responseAs[String]
        val json = parseJson(body)
        json.isRight shouldBe true
      }
    }

    "contain openapi version field" in {
      Get("/openapi.json") ~> apiRoute ~> check {
        val json =
          parseJson(responseAs[String]).getOrElse(fail("Invalid JSON"))
        val obj = json.asObject.getOrElse(fail("Expected JSON object"))
        val openapi = obj("openapi").flatMap(_.asString)
        openapi shouldBe defined
        openapi.get should startWith("3.")
      }
    }

    "contain the API title" in {
      Get("/openapi.json") ~> apiRoute ~> check {
        val json =
          parseJson(responseAs[String]).getOrElse(fail("Invalid JSON"))
        val info =
          json.hcursor.downField("info").downField("title").as[String]
        info shouldBe Right("Orthanc Control-Plane API")
      }
    }

    "include paths for all core endpoints" in {
      Get("/openapi.json") ~> apiRoute ~> check {
        val json =
          parseJson(responseAs[String]).getOrElse(fail("Invalid JSON"))
        val paths = json.hcursor
          .downField("paths")
          .keys
          .getOrElse(fail("No paths found"))
        val pathSet = paths.toSet
        pathSet should contain("/health")
        pathSet should contain("/version")
        pathSet should contain("/session")
        pathSet should contain("/session/logout")
      }
    }

    "declare security scheme for authenticated endpoints" in {
      Get("/openapi.json") ~> apiRoute ~> check {
        val json =
          parseJson(responseAs[String]).getOrElse(fail("Invalid JSON"))
        val schemes = json.hcursor
          .downField("components")
          .downField("securitySchemes")
        schemes.keys shouldBe defined
      }
    }

    "mark authenticated endpoints with security requirements" in {
      Get("/openapi.json") ~> apiRoute ~> check {
        val json =
          parseJson(responseAs[String]).getOrElse(fail("Invalid JSON"))
        // GET /session is authenticated — should have security requirements
        val sessionSecurity = json.hcursor
          .downField("paths")
          .downField("/session")
          .downField("get")
          .downField("security")
        sessionSecurity.focus shouldBe defined
      }
    }

    "mark public endpoints without security requirements" in {
      Get("/openapi.json") ~> apiRoute ~> check {
        val json =
          parseJson(responseAs[String]).getOrElse(fail("Invalid JSON"))
        // GET /health is public — should NOT have security requirements
        val healthSecurity = json.hcursor
          .downField("paths")
          .downField("/health")
          .downField("get")
          .downField("security")
        healthSecurity.focus shouldBe None
      }
    }
  }

  "GET /openapi.yaml" should {
    "return valid YAML content" in {
      Get("/openapi.yaml") ~> apiRoute ~> check {
        status shouldBe StatusCodes.OK
        val body = responseAs[String]
        body should include("openapi:")
        body should include("Orthanc Control-Plane API")
      }
    }
  }

  "CORS on OpenAPI endpoints" should {
    "include Access-Control-Allow-Origin header on GET /openapi.json" in {
      val origin = org.apache.pekko.http.scaladsl.model.headers
        .HttpOrigin("http://example.com")
      Get("/openapi.json").withHeaders(Origin(origin)) ~>
        apiRoute ~> check {
          status shouldBe StatusCodes.OK
          header[`Access-Control-Allow-Origin`] shouldBe defined
        }
    }

    "include Access-Control-Allow-Origin header on GET /openapi.yaml" in {
      val origin = org.apache.pekko.http.scaladsl.model.headers
        .HttpOrigin("http://example.com")
      Get("/openapi.yaml").withHeaders(Origin(origin)) ~>
        apiRoute ~> check {
          status shouldBe StatusCodes.OK
          header[`Access-Control-Allow-Origin`] shouldBe defined
        }
    }
  }

  "Client generation readiness" should {
    "round-trip the OpenAPI JSON through the model" in {
      Get("/openapi.json") ~> apiRoute ~> check {
        val json =
          parseJson(responseAs[String]).getOrElse(fail("Invalid JSON"))
        // Decode the JSON into the OpenAPI model and re-encode it
        val decoded = json.as[sttp.apispec.openapi.OpenAPI]
        decoded.isRight shouldBe true
        val reEncoded =
          io.circe.Printer.spaces2.print(decoded.toOption.get.asJson)
        val reParsed = parseJson(reEncoded)
        reParsed.isRight shouldBe true
      }
    }

    "have unique operation IDs across all endpoints" in {
      Get("/openapi.json") ~> apiRoute ~> check {
        val json =
          parseJson(responseAs[String]).getOrElse(fail("Invalid JSON"))
        val paths = json.hcursor.downField("paths")
        val operationIds = paths.keys
          .getOrElse(Nil)
          .flatMap { path =>
            val pathObj = paths.downField(path)
            List("get", "post", "put", "delete", "patch").flatMap { method =>
              pathObj
                .downField(method)
                .downField("operationId")
                .as[String]
                .toOption
            }
          }
          .toList
        // All operation IDs should be unique
        operationIds.distinct.size shouldBe operationIds.size
      }
    }
  }
