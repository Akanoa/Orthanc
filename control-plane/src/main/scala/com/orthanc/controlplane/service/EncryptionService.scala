package com.orthanc.controlplane.service

import java.security.SecureRandom
import java.util.Base64
import javax.crypto.Cipher
import javax.crypto.spec.{GCMParameterSpec, SecretKeySpec}

/** AES-256-GCM encryption service for credential storage.
  *
  * Encryption format: IV (12 bytes) || ciphertext || GCM auth tag (16 bytes).
  * The auth tag is appended automatically by the JDK GCM implementation.
  */
class EncryptionService(base64Key: String):

  private val GCM_IV_LENGTH = 12
  private val GCM_TAG_LENGTH_BITS = 128
  private val keyBytes: Array[Byte] = Base64.getDecoder.decode(base64Key)
  require(keyBytes.length == 32, s"Encryption key must be 256 bits (32 bytes), got ${keyBytes.length}")
  private val secretKey = new SecretKeySpec(keyBytes, "AES")
  private val random = new SecureRandom()

  def encrypt(plaintext: Array[Byte]): Array[Byte] =
    val iv = new Array[Byte](GCM_IV_LENGTH)
    random.nextBytes(iv)

    val cipher = Cipher.getInstance("AES/GCM/NoPadding")
    cipher.init(Cipher.ENCRYPT_MODE, secretKey, new GCMParameterSpec(GCM_TAG_LENGTH_BITS, iv))
    val ciphertext = cipher.doFinal(plaintext)

    // iv || ciphertext (includes GCM auth tag appended by the cipher)
    iv ++ ciphertext

  def decrypt(data: Array[Byte]): Array[Byte] =
    require(data.length > GCM_IV_LENGTH, "Ciphertext too short")
    val iv = data.take(GCM_IV_LENGTH)
    val ciphertext = data.drop(GCM_IV_LENGTH)

    val cipher = Cipher.getInstance("AES/GCM/NoPadding")
    cipher.init(Cipher.DECRYPT_MODE, secretKey, new GCMParameterSpec(GCM_TAG_LENGTH_BITS, iv))
    cipher.doFinal(ciphertext)

  /** Encrypt a string using UTF-8 encoding. */
  def encryptString(plaintext: String): Array[Byte] =
    encrypt(plaintext.getBytes("UTF-8"))

  /** Decrypt to a UTF-8 string. */
  def decryptString(data: Array[Byte]): String =
    new String(decrypt(data), "UTF-8")

  /** SHA-256 fingerprint of the encryption key (hex-encoded). */
  def keyFingerprint: String =
    val digest = java.security.MessageDigest.getInstance("SHA-256")
    val hash = digest.digest(keyBytes)
    hash.map(b => f"$b%02x").mkString
