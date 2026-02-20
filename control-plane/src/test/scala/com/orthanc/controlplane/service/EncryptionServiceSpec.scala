package com.orthanc.controlplane.service

import org.scalatest.matchers.should.Matchers
import org.scalatest.wordspec.AnyWordSpec

import java.util.Base64

class EncryptionServiceSpec extends AnyWordSpec with Matchers:

  // Generate a deterministic test key (32 bytes = 256 bits)
  private val testKeyBytes = Array.fill[Byte](32)(0x42)
  private val testKeyBase64 = Base64.getEncoder.encodeToString(testKeyBytes)
  private val service = EncryptionService(testKeyBase64)

  "EncryptionService.encrypt/decrypt" should {

    "round-trip plaintext correctly" in {
      val plaintext = "hello, world!".getBytes("UTF-8")
      val encrypted = service.encrypt(plaintext)
      val decrypted = service.decrypt(encrypted)
      decrypted shouldBe plaintext
    }

    "round-trip string correctly" in {
      val plaintext = "glpat-xxxxxxxxxxxxxxxxxxxx"
      val encrypted = service.encryptString(plaintext)
      val decrypted = service.decryptString(encrypted)
      decrypted shouldBe plaintext
    }

    "produce different ciphertexts for same plaintext (random IV)" in {
      val plaintext = "same input".getBytes("UTF-8")
      val encrypted1 = service.encrypt(plaintext)
      val encrypted2 = service.encrypt(plaintext)
      encrypted1 should not equal encrypted2
    }

    "fail decryption with wrong key" in {
      val plaintext = "secret data".getBytes("UTF-8")
      val encrypted = service.encrypt(plaintext)

      val wrongKeyBytes = Array.fill[Byte](32)(0x99.toByte)
      val wrongKeyBase64 = Base64.getEncoder.encodeToString(wrongKeyBytes)
      val wrongService = EncryptionService(wrongKeyBase64)

      an[javax.crypto.AEADBadTagException] should be thrownBy {
        wrongService.decrypt(encrypted)
      }
    }

    "fail decryption with tampered ciphertext (GCM auth)" in {
      val plaintext = "integrity check".getBytes("UTF-8")
      val encrypted = service.encrypt(plaintext)

      // Tamper with the ciphertext (not the IV)
      val tampered = encrypted.clone()
      tampered(15) = (tampered(15) ^ 0xff).toByte

      an[javax.crypto.AEADBadTagException] should be thrownBy {
        service.decrypt(tampered)
      }
    }

    "handle empty input" in {
      val plaintext = Array.emptyByteArray
      val encrypted = service.encrypt(plaintext)
      val decrypted = service.decrypt(encrypted)
      decrypted shouldBe plaintext
    }

    "handle large input" in {
      val plaintext = Array.fill[Byte](10000)(0x41)
      val encrypted = service.encrypt(plaintext)
      val decrypted = service.decrypt(encrypted)
      decrypted shouldBe plaintext
    }

    "reject ciphertext that is too short" in {
      val tooShort = new Array[Byte](12) // only IV, no ciphertext
      an[IllegalArgumentException] should be thrownBy {
        service.decrypt(tooShort)
      }
    }
  }

  "EncryptionService constructor" should {

    "reject key that is not 256 bits" in {
      val shortKey = Base64.getEncoder.encodeToString(Array.fill[Byte](16)(0x42))
      an[IllegalArgumentException] should be thrownBy {
        EncryptionService(shortKey)
      }
    }
  }

  "EncryptionService.keyFingerprint" should {

    "return a hex-encoded SHA-256 hash" in {
      val fingerprint = service.keyFingerprint
      fingerprint should have length 64
      fingerprint should fullyMatch regex "[0-9a-f]{64}"
    }

    "be deterministic" in {
      service.keyFingerprint shouldBe service.keyFingerprint
    }
  }
