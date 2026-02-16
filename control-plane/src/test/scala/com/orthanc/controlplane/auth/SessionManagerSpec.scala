package com.orthanc.controlplane.auth

import org.scalatest.matchers.should.Matchers
import org.scalatest.wordspec.AnyWordSpec

import java.util.UUID

class SessionManagerSpec extends AnyWordSpec with Matchers:

  "SessionManager" should {
    "create a session and validate it" in {
      val manager = SessionManager()
      val id = UUID.randomUUID()
      val token = manager.create(id, "Test User")

      token should not be empty

      val session = manager.validate(token)
      session shouldBe defined
      session.get.identityId shouldBe id
      session.get.displayName shouldBe "Test User"
    }

    "return None for unknown token" in {
      val manager = SessionManager()
      manager.validate("nonexistent-token") shouldBe None
    }

    "invalidate a session" in {
      val manager = SessionManager()
      val token = manager.create(UUID.randomUUID(), "Test User")

      manager.invalidate(token) shouldBe true
      manager.validate(token) shouldBe None
    }

    "return false when invalidating unknown token" in {
      val manager = SessionManager()
      manager.invalidate("nonexistent-token") shouldBe false
    }

    "cleanup expired sessions" in {
      val manager = SessionManager()
      // Create a session — it won't be expired (24h TTL), so cleanup should remove 0
      manager.create(UUID.randomUUID(), "Test User")
      manager.cleanupExpired() shouldBe 0
    }
  }
