package com.orthanc.controlplane.api

import com.orthanc.controlplane.auth.SessionManager
import org.scalatest.matchers.should.Matchers
import org.scalatest.wordspec.AnyWordSpec

import java.util.UUID

class AuthDirectivesSpec extends AnyWordSpec with Matchers:

  private val sessionManager = SessionManager()

  "AuthDirectives.authenticateSession" should {
    "return accountId for valid session cookie" in {
      val accountId = UUID.randomUUID()
      val token = sessionManager.create(accountId)

      val result =
        AuthDirectives.authenticateSession(sessionManager, Some(token))

      result shouldBe Right(accountId)
    }

    "return 401 ErrorResponse for missing cookie" in {
      val result = AuthDirectives.authenticateSession(sessionManager, None)

      result.isLeft shouldBe true
      result.left.get.status shouldBe 401
    }

    "return 401 ErrorResponse for invalid cookie" in {
      val result =
        AuthDirectives.authenticateSession(sessionManager, Some("bogus-token"))

      result.isLeft shouldBe true
      result.left.get.status shouldBe 401
    }
  }
