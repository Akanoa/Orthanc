package com.orthanc.controlplane.service

import org.scalatest.matchers.should.Matchers
import org.scalatest.wordspec.AnyWordSpec

class AiChatServiceSpec extends AnyWordSpec with Matchers:

  // --- AnthropicAdapter ---

  "AnthropicAdapter.buildUrl" should {
    "append /v1/messages to base URL" in {
      AnthropicAdapter.buildUrl("https://api.anthropic.com", "claude-3") shouldBe
        "https://api.anthropic.com/v1/messages"
    }

    "strip trailing slash from base URL" in {
      AnthropicAdapter.buildUrl("https://api.anthropic.com/", "claude-3") shouldBe
        "https://api.anthropic.com/v1/messages"
    }
  }

  "AnthropicAdapter.buildAuthHeaders" should {
    "include x-api-key and anthropic-version when key provided" in {
      val headers = AnthropicAdapter.buildAuthHeaders(Some("sk-test"))
      headers should contain(("x-api-key", "sk-test"))
      headers should contain(("anthropic-version", "2023-06-01"))
    }

    "return empty list when no key" in {
      AnthropicAdapter.buildAuthHeaders(None) shouldBe empty
    }
  }

  "AnthropicAdapter.buildRequestBody" should {
    "include model, system prompt, messages, and stream flag" in {
      val body = AnthropicAdapter.buildRequestBody(
        List(ChatMessage("user", "hello")),
        "You are helpful",
        "claude-3"
      )
      body should include("\"model\":\"claude-3\"")
      body should include("\"stream\":true")
      body should include("\"system\":\"You are helpful\"")
      body should include("\"role\":\"user\"")
      body should include("\"content\":\"hello\"")
    }
  }

  "AnthropicAdapter.parseTokenFromLine" should {
    "extract text from content_block_delta" in {
      val line = """data: {"type":"content_block_delta","delta":{"type":"text_delta","text":"Hello"}}"""
      AnthropicAdapter.parseTokenFromLine(line) shouldBe Some("Hello")
    }

    "return None for non-data lines" in {
      AnthropicAdapter.parseTokenFromLine("event: message_start") shouldBe None
    }
  }

  "AnthropicAdapter.isDone" should {
    "detect message_stop" in {
      AnthropicAdapter.isDone("event: message_stop") shouldBe true
    }

    "return false for other events" in {
      AnthropicAdapter.isDone("event: content_block_delta") shouldBe false
    }
  }

  // --- OpenAiAdapter ---

  "OpenAiAdapter.buildUrl" should {
    "append /v1/chat/completions to base URL" in {
      OpenAiAdapter.buildUrl("https://api.openai.com", "gpt-4") shouldBe
        "https://api.openai.com/v1/chat/completions"
    }
  }

  "OpenAiAdapter.buildAuthHeaders" should {
    "include Bearer token when key provided" in {
      val headers = OpenAiAdapter.buildAuthHeaders(Some("sk-test"))
      headers shouldBe List(("Authorization", "Bearer sk-test"))
    }
  }

  "OpenAiAdapter.buildRequestBody" should {
    "include system message as first message" in {
      val body = OpenAiAdapter.buildRequestBody(
        List(ChatMessage("user", "hi")),
        "Be helpful",
        "gpt-4"
      )
      body should include("\"role\":\"system\"")
      body should include("\"content\":\"Be helpful\"")
      body should include("\"stream\":true")
    }
  }

  "OpenAiAdapter.parseTokenFromLine" should {
    "extract content from choices delta" in {
      val line = """data: {"choices":[{"delta":{"content":"World"}}]}"""
      OpenAiAdapter.parseTokenFromLine(line) shouldBe Some("World")
    }

    "return None for [DONE]" in {
      OpenAiAdapter.parseTokenFromLine("data: [DONE]") shouldBe None
    }
  }

  "OpenAiAdapter.isDone" should {
    "detect [DONE] signal" in {
      OpenAiAdapter.isDone("data: [DONE]") shouldBe true
    }
  }

  // --- GeminiAdapter ---

  "GeminiAdapter.buildUrl" should {
    "include model name and alt=sse" in {
      GeminiAdapter.buildUrl("https://generativelanguage.googleapis.com", "gemini-pro") shouldBe
        "https://generativelanguage.googleapis.com/v1beta/models/gemini-pro:streamGenerateContent?alt=sse"
    }
  }

  "GeminiAdapter.buildAuthHeaders" should {
    "use x-goog-api-key" in {
      val headers = GeminiAdapter.buildAuthHeaders(Some("AIza-test"))
      headers shouldBe List(("x-goog-api-key", "AIza-test"))
    }
  }

  "GeminiAdapter.parseTokenFromLine" should {
    "extract text from candidates" in {
      val line = """data: {"candidates":[{"content":{"parts":[{"text":"Hi"}]}}]}"""
      GeminiAdapter.parseTokenFromLine(line) shouldBe Some("Hi")
    }
  }

  "GeminiAdapter.isDone" should {
    "detect STOP finishReason" in {
      GeminiAdapter.isDone("""{"candidates":[{"finishReason":"STOP"}]}""") shouldBe true
    }
  }

  // --- OllamaAdapter ---

  "OllamaAdapter.buildUrl" should {
    "append /api/chat" in {
      OllamaAdapter.buildUrl("http://localhost:11434", "llama2") shouldBe
        "http://localhost:11434/api/chat"
    }
  }

  "OllamaAdapter.buildAuthHeaders" should {
    "return empty list (no auth)" in {
      OllamaAdapter.buildAuthHeaders(Some("key")) shouldBe empty
      OllamaAdapter.buildAuthHeaders(None) shouldBe empty
    }
  }

  "OllamaAdapter.parseTokenFromLine" should {
    "extract content from message" in {
      val line = """{"message":{"content":"token"}}"""
      OllamaAdapter.parseTokenFromLine(line) shouldBe Some("token")
    }

    "return None for empty lines" in {
      OllamaAdapter.parseTokenFromLine("") shouldBe None
    }
  }

  "OllamaAdapter.isDone" should {
    "detect done:true" in {
      OllamaAdapter.isDone("""{"done":true}""") shouldBe true
    }

    "return false for done:false" in {
      OllamaAdapter.isDone("""{"done":false,"message":{"content":"x"}}""") shouldBe false
    }
  }

  // --- AzureOpenAiAdapter ---

  "AzureOpenAiAdapter.buildUrl" should {
    "include deployment name and api-version" in {
      AzureOpenAiAdapter.buildUrl("https://myresource.openai.azure.com", "gpt-4") shouldBe
        "https://myresource.openai.azure.com/openai/deployments/gpt-4/chat/completions?api-version=2024-06-01"
    }
  }

  "AzureOpenAiAdapter.buildAuthHeaders" should {
    "use api-key header" in {
      val headers = AzureOpenAiAdapter.buildAuthHeaders(Some("azure-key"))
      headers shouldBe List(("api-key", "azure-key"))
    }
  }

  "AzureOpenAiAdapter.parseTokenFromLine" should {
    "delegate to OpenAI adapter" in {
      val line = """data: {"choices":[{"delta":{"content":"test"}}]}"""
      AzureOpenAiAdapter.parseTokenFromLine(line) shouldBe Some("test")
    }
  }

  // --- OpenAiCompatibleAdapter ---

  "OpenAiCompatibleAdapter.buildUrl" should {
    "append /v1/chat/completions to custom endpoint" in {
      OpenAiCompatibleAdapter.buildUrl("https://oai.endpoints.kepler.ai.cloud.ovh.net", "Mistral-7B") shouldBe
        "https://oai.endpoints.kepler.ai.cloud.ovh.net/v1/chat/completions"
    }

    "strip trailing slash from custom endpoint" in {
      OpenAiCompatibleAdapter.buildUrl("https://api.together.xyz/", "mistral-7b") shouldBe
        "https://api.together.xyz/v1/chat/completions"
    }
  }

  "OpenAiCompatibleAdapter.buildAuthHeaders" should {
    "use Bearer token (same as OpenAI)" in {
      val headers = OpenAiCompatibleAdapter.buildAuthHeaders(Some("custom-key"))
      headers shouldBe List(("Authorization", "Bearer custom-key"))
    }

    "return empty list when no key" in {
      OpenAiCompatibleAdapter.buildAuthHeaders(None) shouldBe empty
    }
  }

  "OpenAiCompatibleAdapter.buildRequestBody" should {
    "produce same format as OpenAI adapter" in {
      val messages = List(ChatMessage("user", "test"))
      val compatible = OpenAiCompatibleAdapter.buildRequestBody(messages, "sys", "model-x")
      val openai = OpenAiAdapter.buildRequestBody(messages, "sys", "model-x")
      compatible shouldBe openai
    }
  }

  "OpenAiCompatibleAdapter.parseTokenFromLine" should {
    "delegate to OpenAI adapter" in {
      val line = """data: {"choices":[{"delta":{"content":"hello"}}]}"""
      OpenAiCompatibleAdapter.parseTokenFromLine(line) shouldBe Some("hello")
    }
  }

  "OpenAiCompatibleAdapter.isDone" should {
    "detect [DONE] signal (same as OpenAI)" in {
      OpenAiCompatibleAdapter.isDone("data: [DONE]") shouldBe true
    }
  }

  // --- AiChatService test mode ---

  "AiChatService in test mode" should {
    "emit canned tokens and call onDone" in {
      val encryptionKey = java.util.Base64.getEncoder.encodeToString(Array.fill[Byte](32)(0x42))
      val service = AiChatService(EncryptionService(encryptionKey), testMode = true)

      val tokens = new scala.collection.mutable.ListBuffer[String]()
      var doneResult: String = ""

      service.streamResponse(
        endpointUrl = "http://unused",
        encryptedApiKey = None,
        providerType = "openai",
        model = "test",
        messages = List(ChatMessage("user", "hello")),
        systemPrompt = "test",
        onToken = token => tokens += token,
        onDone = result => doneResult = result,
        onError = _ => fail("Should not error in test mode")
      )

      tokens.toList shouldBe List("This", " is", " a", " test", " response.")
      doneResult shouldBe "This is a test response."
    }
  }
