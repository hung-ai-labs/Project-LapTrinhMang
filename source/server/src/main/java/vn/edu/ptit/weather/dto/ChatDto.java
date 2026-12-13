package vn.edu.ptit.weather.dto;

import jakarta.validation.constraints.*;
import java.time.Instant;
import vn.edu.ptit.weather.entity.ChatConversation;

public final class ChatDto {
  private ChatDto() {}

  /** A new message. Omit conversationId to start a new thread. */
  public record AskRequest(
      @Size(max = 36) String conversationId,
      @NotBlank @Size(max = 4000) String message,
      @Size(max = 32) String wardId) {
    public AskRequest {
      if (message != null) message = message.strip();
    }
  }

  public record ConversationResponse(String id, String title, Instant createdAt, Instant updatedAt) {
    public static ConversationResponse from(ChatConversation conversation) {
      return new ConversationResponse(
          conversation.getId(),
          conversation.getTitle(),
          conversation.getCreatedAt(),
          conversation.getUpdatedAt());
    }
  }

  public record MessageResponse(
      String id, String role, String content, Instant createdAt) {}

  public record RenameRequest(@NotBlank @Size(max = 200) String title) {
    public RenameRequest {
      if (title != null) title = title.strip();
    }
  }

  public record AskResponse(String conversationId, String title, MessageResponse message) {}
}
