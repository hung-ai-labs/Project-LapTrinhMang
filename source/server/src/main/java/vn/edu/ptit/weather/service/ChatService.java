package vn.edu.ptit.weather.service;

import com.fasterxml.jackson.databind.*;
import com.fasterxml.jackson.databind.node.*;
import java.util.*;
import lombok.RequiredArgsConstructor;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.data.domain.PageRequest;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import vn.edu.ptit.weather.dto.ChatDto.*;
import vn.edu.ptit.weather.entity.*;
import vn.edu.ptit.weather.exception.ApiException;
import vn.edu.ptit.weather.repository.*;

@Service
@RequiredArgsConstructor
public class ChatService {
  private static final String SYSTEM_INSTRUCTION =
      """
      Bạn là trợ lý của Weather Stream, một ứng dụng thời tiết Việt Nam.
      Trả lời bằng tiếng Việt, ngắn gọn, thân thiện.

      Quy tắc bắt buộc:
      - Dùng dữ liệu Open-Meteo đính kèm với câu hỏi mới nhất làm căn cứ cho số liệu thời tiết.
        Nêu rõ xã/phường của số liệu khi trả lời. Nếu người dùng hỏi địa điểm khác với dữ liệu
        được cung cấp hoặc thiếu số liệu, hỏi lại địa điểm hoặc nói rõ phần còn thiếu.
      - Phân biệt thời tiết hiện tại và dự báo theo ngày; dự báo là dữ liệu mô hình.
      - Chỉ hỗ trợ hỏi đáp về thời tiết và dự báo.
      - Đơn vị: nhiệt độ °C, độ ẩm %, gió km/h, mưa mm/h. Giờ hiển thị theo giờ Việt Nam.
      """;

  private final ChatConversationRepository conversations;
  private final ChatMessageRepository messages;
  private final GeminiClient gemini;
  private final ChatRateLimiter rateLimiter;
  private final ObjectMapper json;
  private final GeminiToolService geminiTools;

  @Value("${weather.chat-history-turns}")
  private int historyTurns;

  public List<ConversationResponse> list(User user) {
    return conversations.findByUserIdOrderByUpdatedAtDescIdDesc(user.getId()).stream()
        .map(ConversationResponse::from)
        .toList();
  }

  public List<MessageResponse> history(User user, String conversationId) {
    ChatConversation conversation = require(user, conversationId);
    return messages.findByConversationIdOrderByCreatedAtAscIdAsc(conversation.getId()).stream()
        .map(
            message ->
                new MessageResponse(
                    message.getId(),
                    message.getRole(),
                    message.getContent(),
                    message.getCreatedAt()))
        .toList();
  }

  @Transactional
  public ConversationResponse rename(User user, String conversationId, String title) {
    ChatConversation conversation = require(user, conversationId);
    conversation.setTitle(title);
    return ConversationResponse.from(conversations.save(conversation));
  }

  @Transactional
  public void delete(User user, String conversationId) {
    ChatConversation conversation = require(user, conversationId);
    messages.deleteByConversationId(conversation.getId());
    conversations.delete(conversation);
  }

  private ChatConversation require(User user, String conversationId) {
    return conversations
        .findByIdAndUserId(conversationId, user.getId())
        .orElseThrow(() -> new ApiException(404, "Không tìm thấy đoạn chat."));
  }

  public AskResponse ask(User user, AskRequest request) {
    gemini.requireConfigured();
    rateLimiter.check(user.getId());
    String conversationId = request.conversationId();
    ChatConversation conversation;
    if (conversationId == null || conversationId.isBlank()) {
      conversation = create(user, request.message());
    } else {
      conversation = require(user, conversationId);
    }

    ArrayNode contents = json.createArrayNode();
    for (ChatMessage past : previousTurns(conversation.getId()))
      contents.add(content(past.getRole(), past.getContent()));
    String wardId = request.wardId();
    if (wardId == null || wardId.isBlank()) {
      wardId = user.getDefaultWardId();
    }
    save(conversation.getId(), ChatMessage.ROLE_USER, request.message());
    String answer = geminiTools.answerQuestion(request.message(), wardId, contents, SYSTEM_INSTRUCTION);
    if (answer.isBlank()) {
      answer = "Xin lỗi, tôi chưa tạo được câu trả lời cho câu hỏi này.";
    }
    ChatMessage saved = save(conversation.getId(), ChatMessage.ROLE_MODEL, answer);
    touch(conversation);
    return new AskResponse(
        conversation.getId(), conversation.getTitle(),
        new MessageResponse(saved.getId(), saved.getRole(), saved.getContent(), saved.getCreatedAt()));
  }

  private List<ChatMessage> previousTurns(String conversationId) {
    List<ChatMessage> recent =
        messages.findByConversationIdOrderByCreatedAtDescIdDesc(
            conversationId, PageRequest.of(0, Math.max(historyTurns, 1) * 2));
    List<ChatMessage> ordered = new ArrayList<>(recent);
    Collections.reverse(ordered);
    return ordered;
  }

  private ObjectNode content(String role, String text) {
    return json.createObjectNode()
        .put("role", role)
        .set("parts", json.createArrayNode().add(json.createObjectNode().put("text", text)));
  }

  @Transactional
  ChatConversation create(User user, String firstMessage) {
    ChatConversation conversation = new ChatConversation();
    conversation.setId(UUID.randomUUID().toString());
    conversation.setUserId(user.getId());
    conversation.setTitle(title(firstMessage));
    return conversations.save(conversation);
  }

  private static String title(String message) {
    String trimmed = message.strip().replaceAll("\\s+", " ");
    if (trimmed.length() <= 60) return trimmed.isEmpty() ? "Đoạn chat mới" : trimmed;
    return trimmed.substring(0, 57) + "...";
  }

  @Transactional
  ChatMessage save(String conversationId, String role, String content) {
    ChatMessage message = new ChatMessage();
    message.setId(UUID.randomUUID().toString());
    message.setConversationId(conversationId);
    message.setRole(role);
    message.setContent(content);
    return messages.save(message);
  }

  @Transactional
  void touch(ChatConversation conversation) {
    conversation.setUpdatedAt(java.time.Instant.now());
    conversations.save(conversation);
  }
}
