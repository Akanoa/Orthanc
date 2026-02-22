package com.orthanc.controlplane.service

import com.typesafe.scalalogging.LazyLogging
import io.circe.Json
import io.circe.parser.parse as parseJson

import java.net.URI
import java.net.http.{HttpClient, HttpRequest, HttpResponse}
import java.time.Duration

class AiModelQuery(encryptionService: EncryptionService) extends LazyLogging:

  private val httpClient = HttpClient.newBuilder()
    .connectTimeout(Duration.ofSeconds(10))
    .build()

  /** Query a provider for available models, dispatching to provider-specific logic.
    * Returns (success, message, modelNames).
    */
  def queryProviderModels(
      endpointUrl: String,
      encryptedApiKey: Option[Array[Byte]],
      providerType: String
  ): (Boolean, String, List[String]) =
    try
      val baseUrl = endpointUrl.stripSuffix("/")
      val decryptedKey = encryptedApiKey.map(encryptionService.decryptString)

      // Provider-specific: model listing URL and auth headers
      val (modelsUrl, authHeaders) = providerType match
        case "anthropic" =>
          val url = s"$baseUrl/v1/models"
          val headers = decryptedKey.map(k => List("x-api-key" -> k, "anthropic-version" -> "2023-06-01"))
            .getOrElse(List("anthropic-version" -> "2023-06-01"))
          (url, headers)
        case "azure_openai" =>
          val url = s"$baseUrl/openai/models?api-version=2024-06-01"
          val headers = decryptedKey.map(k => List("api-key" -> k)).getOrElse(Nil)
          (url, headers)
        case "gemini" =>
          val url = s"$baseUrl/v1beta/models"
          val headers = decryptedKey.map(k => List("x-goog-api-key" -> k)).getOrElse(Nil)
          (url, headers)
        case "openai" | "ollama" | _ =>
          val url = s"$baseUrl/v1/models"
          val headers = decryptedKey.map(k => List("Authorization" -> s"Bearer $k")).getOrElse(Nil)
          (url, headers)

      val reqBuilder = HttpRequest.newBuilder()
        .uri(URI.create(modelsUrl))
        .timeout(Duration.ofSeconds(10))
        .GET()

      authHeaders.foreach { case (name, value) => reqBuilder.header(name, value) }

      val response = httpClient.send(reqBuilder.build(), HttpResponse.BodyHandlers.ofString())

      if response.statusCode() == 200 then
        val json = parseJson(response.body()).toOption
        val models = providerType match
          case "gemini" =>
            // Gemini returns { "models": [{ "name": "models/gemini-2.0-flash", ... }] }
            json.flatMap(_.hcursor.downField("models").as[List[Json]].toOption)
              .map(_.flatMap(_.hcursor.downField("name").as[String].toOption)
                .map(_.stripPrefix("models/")))
              .getOrElse(Nil)
          case _ =>
            // OpenAI-compatible: { "data": [{ "id": "model-name", ... }] }
            json.flatMap(_.hcursor.downField("data").as[List[Json]].toOption)
              .map(_.flatMap(_.hcursor.downField("id").as[String].toOption))
              .getOrElse(Nil)
        (true, s"Connected successfully. ${models.size} model(s) available.", models)
      else if response.statusCode() == 400 || response.statusCode() == 401 || response.statusCode() == 403 then
        (false, s"Authentication failed (HTTP ${response.statusCode()})", Nil)
      else
        (false, s"Unexpected response (HTTP ${response.statusCode()})", Nil)
    catch
      case e: java.net.ConnectException =>
        (false, s"Connection refused: $endpointUrl", Nil)
      case e: java.net.http.HttpTimeoutException =>
        (false, s"Connection timed out: $endpointUrl", Nil)
      case e: Exception =>
        logger.warn(s"AI provider connectivity test failed for $endpointUrl: ${e.getClass.getSimpleName}")
        (false, s"Connection failed: ${e.getMessage}", Nil)
