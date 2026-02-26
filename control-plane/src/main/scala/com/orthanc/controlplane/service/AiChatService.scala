package com.orthanc.controlplane.service

import com.typesafe.scalalogging.LazyLogging
import io.circe.parser.parse as parseJson
import java.io.BufferedReader
import java.io.InputStreamReader
import java.net.URI
import java.net.http.{HttpClient, HttpRequest, HttpResponse}
import java.time.Duration
import scala.util.control.NonFatal

final case class ChatMessage(role: String, content: String)

trait AiChatAdapter:
  def buildRequestBody(messages: List[ChatMessage], systemPrompt: String, model: String): String
  def buildUrl(endpointUrl: String, model: String): String
  def buildAuthHeaders(apiKey: Option[String]): List[(String, String)]
  def parseTokenFromLine(line: String): Option[String]
  def isDone(line: String): Boolean

object AnthropicAdapter extends AiChatAdapter:
  def buildRequestBody(messages: List[ChatMessage], systemPrompt: String, model: String): String =
    val messagesJson = messages.map(m =>
      s"""{"role":"${m.role}","content":"${escapeJson(m.content)}"}"""
    ).mkString("[", ",", "]")
    s"""{"model":"$model","max_tokens":4096,"system":"${escapeJson(systemPrompt)}","messages":$messagesJson,"stream":true}"""

  def buildUrl(endpointUrl: String, model: String): String =
    val base = endpointUrl.stripSuffix("/")
    s"$base/v1/messages"

  def buildAuthHeaders(apiKey: Option[String]): List[(String, String)] =
    apiKey.toList.flatMap(key => List(
      "x-api-key" -> key,
      "anthropic-version" -> "2023-06-01"
    ))

  def parseTokenFromLine(line: String): Option[String] =
    if !line.startsWith("data: ") then None
    else
      val data = line.stripPrefix("data: ")
      parseJson(data).toOption.flatMap { json =>
        json.hcursor.downField("delta").downField("text").as[String].toOption
      }

  def isDone(line: String): Boolean =
    line.startsWith("event: message_stop")

object OpenAiAdapter extends AiChatAdapter:
  def buildRequestBody(messages: List[ChatMessage], systemPrompt: String, model: String): String =
    val allMessages = ChatMessage("system", systemPrompt) :: messages
    val messagesJson = allMessages.map(m =>
      s"""{"role":"${m.role}","content":"${escapeJson(m.content)}"}"""
    ).mkString("[", ",", "]")
    s"""{"model":"$model","messages":$messagesJson,"stream":true}"""

  def buildUrl(endpointUrl: String, model: String): String =
    val base = endpointUrl.stripSuffix("/")
    s"$base/v1/chat/completions"

  def buildAuthHeaders(apiKey: Option[String]): List[(String, String)] =
    apiKey.toList.map(key => "Authorization" -> s"Bearer $key")

  def parseTokenFromLine(line: String): Option[String] =
    if !line.startsWith("data: ") || line.trim == "data: [DONE]" then None
    else
      val data = line.stripPrefix("data: ")
      parseJson(data).toOption.flatMap { json =>
        json.hcursor.downField("choices").downN(0).downField("delta").downField("content").as[String].toOption
      }

  def isDone(line: String): Boolean =
    line.trim == "data: [DONE]"

object GeminiAdapter extends AiChatAdapter:
  def buildRequestBody(messages: List[ChatMessage], systemPrompt: String, model: String): String =
    val contentsJson = messages.map { m =>
      val role = if m.role == "assistant" then "model" else m.role
      s"""{"role":"$role","parts":[{"text":"${escapeJson(m.content)}"}]}"""
    }.mkString("[", ",", "]")
    s"""{"contents":$contentsJson,"systemInstruction":{"parts":[{"text":"${escapeJson(systemPrompt)}"}]}}"""

  def buildUrl(endpointUrl: String, model: String): String =
    val base = endpointUrl.stripSuffix("/")
    s"$base/v1beta/models/$model:streamGenerateContent?alt=sse"

  def buildAuthHeaders(apiKey: Option[String]): List[(String, String)] =
    apiKey.toList.map(key => "x-goog-api-key" -> key)

  def parseTokenFromLine(line: String): Option[String] =
    if !line.startsWith("data: ") then None
    else
      val data = line.stripPrefix("data: ")
      parseJson(data).toOption.flatMap { json =>
        json.hcursor.downField("candidates").downN(0)
          .downField("content").downField("parts").downN(0)
          .downField("text").as[String].toOption
      }

  def isDone(line: String): Boolean =
    line.contains("\"finishReason\":\"STOP\"")

object OllamaAdapter extends AiChatAdapter:
  def buildRequestBody(messages: List[ChatMessage], systemPrompt: String, model: String): String =
    val allMessages = ChatMessage("system", systemPrompt) :: messages
    val messagesJson = allMessages.map(m =>
      s"""{"role":"${m.role}","content":"${escapeJson(m.content)}"}"""
    ).mkString("[", ",", "]")
    s"""{"model":"$model","messages":$messagesJson,"stream":true}"""

  def buildUrl(endpointUrl: String, model: String): String =
    val base = endpointUrl.stripSuffix("/")
    s"$base/api/chat"

  def buildAuthHeaders(apiKey: Option[String]): List[(String, String)] = List.empty

  def parseTokenFromLine(line: String): Option[String] =
    if line.trim.isEmpty then None
    else
      parseJson(line).toOption.flatMap { json =>
        json.hcursor.downField("message").downField("content").as[String].toOption
      }

  def isDone(line: String): Boolean =
    parseJson(line).toOption.exists { json =>
      json.hcursor.downField("done").as[Boolean].getOrElse(false)
    }

object OpenAiCompatibleAdapter extends AiChatAdapter:
  def buildRequestBody(messages: List[ChatMessage], systemPrompt: String, model: String): String =
    OpenAiAdapter.buildRequestBody(messages, systemPrompt, model)

  def buildUrl(endpointUrl: String, model: String): String =
    OpenAiAdapter.buildUrl(endpointUrl, model)

  def buildAuthHeaders(apiKey: Option[String]): List[(String, String)] =
    OpenAiAdapter.buildAuthHeaders(apiKey)

  def parseTokenFromLine(line: String): Option[String] =
    OpenAiAdapter.parseTokenFromLine(line)

  def isDone(line: String): Boolean =
    OpenAiAdapter.isDone(line)

object AzureOpenAiAdapter extends AiChatAdapter:
  def buildRequestBody(messages: List[ChatMessage], systemPrompt: String, model: String): String =
    // Same body format as OpenAI
    OpenAiAdapter.buildRequestBody(messages, systemPrompt, model)

  def buildUrl(endpointUrl: String, model: String): String =
    val base = endpointUrl.stripSuffix("/")
    s"$base/openai/deployments/$model/chat/completions?api-version=2024-06-01"

  def buildAuthHeaders(apiKey: Option[String]): List[(String, String)] =
    apiKey.toList.map(key => "api-key" -> key)

  def parseTokenFromLine(line: String): Option[String] =
    OpenAiAdapter.parseTokenFromLine(line)

  def isDone(line: String): Boolean =
    OpenAiAdapter.isDone(line)

private def escapeJson(s: String): String =
  s.replace("\\", "\\\\")
    .replace("\"", "\\\"")
    .replace("\n", "\\n")
    .replace("\r", "\\r")
    .replace("\t", "\\t")

class AiChatService(
    encryptionService: EncryptionService,
    testMode: Boolean = false
) extends LazyLogging:

  private val adapters: Map[String, AiChatAdapter] = Map(
    "anthropic" -> AnthropicAdapter,
    "openai" -> OpenAiAdapter,
    "gemini" -> GeminiAdapter,
    "ollama" -> OllamaAdapter,
    "azure_openai" -> AzureOpenAiAdapter,
    "openai_compatible" -> OpenAiCompatibleAdapter
  )

  private val httpClient: HttpClient = HttpClient.newBuilder()
    .connectTimeout(Duration.ofSeconds(10))
    .build()

  def streamResponse(
      endpointUrl: String,
      encryptedApiKey: Option[Array[Byte]],
      providerType: String,
      model: String,
      messages: List[ChatMessage],
      systemPrompt: String,
      onToken: String => Unit,
      onDone: String => Unit,
      onError: String => Unit
  ): Unit =
    if testMode then
      streamTestResponse(onToken, onDone)
    else
      adapters.get(providerType) match
        case None =>
          onError(s"Unsupported AI provider type: $providerType")
        case Some(adapter) =>
          val apiKey = encryptedApiKey.map(encryptionService.decryptString)
          val url = adapter.buildUrl(endpointUrl, model)
          val body = adapter.buildRequestBody(messages, systemPrompt, model)
          val authHeaders = adapter.buildAuthHeaders(apiKey)

          logger.info(s"AI request: $providerType POST $url (model=$model)")

          try
            val requestBuilder = HttpRequest.newBuilder()
              .uri(URI.create(url))
              .timeout(Duration.ofSeconds(30))
              .header("Content-Type", "application/json")
              .POST(HttpRequest.BodyPublishers.ofString(body))

            authHeaders.foreach { (name, value) =>
              requestBuilder.header(name, value)
            }

            val request = requestBuilder.build()
            val response = httpClient.send(request, HttpResponse.BodyHandlers.ofInputStream())
            val statusCode = response.statusCode()

            if statusCode >= 400 then
              val errorReader = new BufferedReader(new InputStreamReader(response.body()))
              val responseBody = try errorReader.lines().toArray.mkString("\n").take(500) finally errorReader.close()
              logger.warn(s"AI provider HTTP $statusCode from $url: $responseBody")
              val detail = statusCode match
                case 401 | 403 => "AI provider authentication failed — check your API key"
                case 429       => "AI provider rate limit exceeded — please wait and try again"
                case _         => s"AI provider returned an error (HTTP $statusCode)"
              onError(detail)
            else
              val reader = new BufferedReader(new InputStreamReader(response.body()))
              val accumulated = new StringBuilder()

              try
                var line = reader.readLine()
                while line != null do
                  if adapter.isDone(line) then
                    onDone(accumulated.toString())
                    line = null // exit loop
                  else
                    adapter.parseTokenFromLine(line) match
                      case Some(token) =>
                        accumulated.append(token)
                        onToken(token)
                      case None => // skip non-token lines (comments, empty, event type lines)
                    if line != null then line = reader.readLine()
              finally
                reader.close()
          catch
            case e: java.net.ConnectException =>
              onError(s"Cannot reach AI provider at $url")
            case e: java.net.http.HttpTimeoutException =>
              onError("AI provider timed out")
            case NonFatal(e) =>
              logger.error(s"AI provider stream error: ${e.getMessage}", e)
              onError("AI provider stream interrupted")

  private def streamTestResponse(onToken: String => Unit, onDone: String => Unit): Unit =
    val tokens = List("This", " is", " a", " test", " response.")
    val accumulated = new StringBuilder()
    tokens.foreach { token =>
      Thread.sleep(50)
      accumulated.append(token)
      onToken(token)
    }
    onDone(accumulated.toString())
