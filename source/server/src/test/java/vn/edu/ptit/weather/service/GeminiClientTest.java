package vn.edu.ptit.weather.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.sun.net.httpserver.HttpServer;
import java.io.IOException;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.concurrent.CopyOnWriteArrayList;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import vn.edu.ptit.weather.exception.ApiException;

class GeminiClientTest {
  private final ObjectMapper json = new ObjectMapper();
  private final List<String> requests = new CopyOnWriteArrayList<>();
  private HttpServer server;
  private GeminiClient client;

  @BeforeEach
  void startServer() throws IOException {
    server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
    server.start();
    client = new GeminiClient(
        json, "http://127.0.0.1:" + server.getAddress().getPort(), "test-key", "primary", "backup");
  }

  @AfterEach
  void stopServer() {
    if (server != null) server.stop(0);
  }

  @Test
  void usesBackupWhenPrimaryIsRateLimited() {
    serveModel("primary", 429, "{}");
    serveModel("backup", 200, """
        {"candidates":[{"content":{"parts":[{"text":"Câu trả lời"}]}}]}
        """);

    assertThat(client.generateAnswer(json.createArrayNode(), "")).isEqualTo("Câu trả lời");
    assertThat(requests).containsExactly("primary", "backup");
  }

  @Test
  void triesEachModelOnlyOnceWhenBothFail() {
    serveModel("primary", 404, "{}");
    serveModel("backup", 503, "{}");

    assertThatThrownBy(() -> client.generateAnswer(json.createArrayNode(), ""))
        .isInstanceOfSatisfying(ApiException.class, error -> assertThat(error.getStatus()).isEqualTo(503));
    assertThat(requests).containsExactly("primary", "backup");
  }

  private void serveModel(String model, int status, String response) {
    server.createContext("/models/" + model + ":generateContent", exchange -> {
      try (exchange) {
        exchange.getRequestBody().readAllBytes();
        requests.add(model);
        byte[] data = response.getBytes(StandardCharsets.UTF_8);
        exchange.sendResponseHeaders(status, data.length);
        exchange.getResponseBody().write(data);
      }
    });
  }
}
