package vn.edu.ptit.weather.service;

import com.fasterxml.jackson.databind.*;
import com.fasterxml.jackson.databind.node.*;
import java.net.URI;
import java.net.http.*;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.*;
import java.util.concurrent.Semaphore;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;
import vn.edu.ptit.weather.exception.ApiException;

/**
 * Gemini REST client for text generation.
 */
@Component
public class GeminiClient {
  /** Hard cap on one answer to limit text retained by the application. */
  private static final int MAX_ANSWER_CHARS = 32_000;

  private static final Duration CONNECT_TIMEOUT = Duration.ofSeconds(5);
  private static final Duration GENERATION_TIMEOUT = Duration.ofSeconds(40);

  private final ObjectMapper json;
  private final String baseUrl;
  private final String apiKey;
  /** Primary model first, then fallbacks tried in order when one is retired or saturated. */
  private final List<String> models;

  private final HttpClient http =
      HttpClient.newBuilder().connectTimeout(CONNECT_TIMEOUT).build();
  private final Semaphore slots = new Semaphore(4);

  public GeminiClient(
      ObjectMapper json,
      @Value("${weather.gemini-base-url}") String baseUrl,
      @Value("${weather.gemini-api-key}") String apiKey,
      @Value("${weather.gemini-model}") String model,
      @Value("${weather.gemini-fallback-models}") String fallbackModels) {
    this.json = json;
    this.baseUrl = baseUrl.endsWith("/") ? baseUrl.substring(0, baseUrl.length() - 1) : baseUrl;
    this.apiKey = apiKey == null ? "" : apiKey.strip();
    List<String> candidates = new ArrayList<>();
    candidates.add(model.strip());
    for (String fallback : fallbackModels.split(","))
      if (!fallback.isBlank() && !candidates.contains(fallback.strip()))
        candidates.add(fallback.strip());
    this.models = List.copyOf(candidates);
    if (!configured())
      org.slf4j.LoggerFactory.getLogger(getClass())
          .warn(
              "GEMINI_API_KEY is empty, so chat and advisory stay disabled. .env is resolved"
                  + " against the working directory, which is {}",
              java.nio.file.Path.of("").toAbsolutePath());
  }

  public boolean configured() {
    return !apiKey.isBlank();
  }

  public void requireConfigured() {
    if (!configured())
      throw new ApiException(503, "Chatbot chưa được cấu hình: thiếu GEMINI_API_KEY trong .env.");
  }

  public String generateAnswer(ArrayNode contents, String systemInstruction) {
    requireConfigured();
    ApiException lastError = new ApiException(503, "Gemini chưa sẵn sàng.");

    for (String model : models) {
      try {
        return generateOnce(model, contents, systemInstruction);
      } catch (ApiException error) {
        int status = error.getStatus();
        boolean canTryNextModel = status == 404 || status == 429 || status == 503;
        if (!canTryNextModel || Thread.currentThread().isInterrupted()) {
          throw error;
        }
        lastError = error;
      }
    }

    throw lastError;
  }

  private String generateOnce(
      String model,
      ArrayNode contents,
      String systemInstruction) {
    ObjectNode body = json.createObjectNode();
    body.set("contents", contents);
    if (systemInstruction != null && !systemInstruction.isBlank())
      body.set(
          "systemInstruction",
          json.createObjectNode()
              .set(
                  "parts",
                  json.createArrayNode().add(json.createObjectNode().put("text", systemInstruction))));
    ObjectNode generation = json.createObjectNode();
    generation.put("temperature", 0.3);
    generation.put("maxOutputTokens", 2048);
    body.set("generationConfig", generation);

    StringBuilder answer = new StringBuilder();
    boolean acquired = false;
    try {
      acquired = slots.tryAcquire(5, java.util.concurrent.TimeUnit.SECONDS);
      if (!acquired) throw new ApiException(503, "Chatbot đang quá tải, thử lại sau.");
      HttpRequest request =
          HttpRequest.newBuilder(
                  URI.create(baseUrl + "/models/" + model + ":generateContent"))
              .timeout(GENERATION_TIMEOUT)
              // Key travels in a header, never in the URL, so it cannot leak through access logs.
              .header("x-goog-api-key", apiKey)
              .header("Content-Type", "application/json")
              .POST(
                  HttpRequest.BodyPublishers.ofString(
                      json.writeValueAsString(body), StandardCharsets.UTF_8))
              .build();
      HttpResponse<byte[]> response = http.send(request, HttpResponse.BodyHandlers.ofByteArray());
      if (response.statusCode() != 200) {
        org.slf4j.LoggerFactory.getLogger(getClass())
            .warn("Gemini model {} returned HTTP {}", model, response.statusCode());
        throw new ApiException(statusFor(response.statusCode()), messageFor(response.statusCode()));
      }

      JsonNode result = json.readTree(response.body());
      if (result == null || !result.isObject())
        throw new ApiException(502, "Gemini trả về dữ liệu không hợp lệ.");
      for (JsonNode part : result.path("candidates").path(0).path("content").path("parts")) {
        if (!part.path("thought").asBoolean()) {
          String text = part.path("text").asText("");
          int length = Math.min(text.length(), MAX_ANSWER_CHARS - answer.length());
          answer.append(text, 0, length);
        }
      }
      return answer.toString();
    } catch (InterruptedException e) {
      Thread.currentThread().interrupt();
      throw new ApiException(503, "Đã hủy yêu cầu tới Gemini.");
    } catch (java.io.IOException e) {
      throw new ApiException(503, "Không kết nối được Gemini.");
    } finally {
      if (acquired) slots.release();
    }
  }

  private int statusFor(int upstream) {
    return switch (upstream) {
      case 429 -> 429;
      case 404 -> 404;
      case 400 -> 400;
      default -> 503;
    };
  }

  private String messageFor(int upstream) {
    return switch (upstream) {
      case 400 -> "Yêu cầu gửi tới Gemini không hợp lệ.";
      case 401, 403 -> "GEMINI_API_KEY không hợp lệ hoặc bị từ chối.";
      case 404 -> "Model Gemini không còn khả dụng, hãy cập nhật GEMINI_MODEL.";
      case 429 -> "Đã vượt hạn mức Gemini, thử lại sau ít phút.";
      default -> "Gemini đang quá tải, vui lòng thử lại sau ít phút.";
    };
  }
}
