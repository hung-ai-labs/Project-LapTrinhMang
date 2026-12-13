package vn.edu.ptit.weather.controller;

import io.swagger.v3.oas.annotations.security.SecurityRequirement;
import jakarta.validation.Valid;
import java.util.List;
import lombok.RequiredArgsConstructor;
import org.springframework.web.bind.annotation.*;
import vn.edu.ptit.weather.dto.ApiResponse;
import vn.edu.ptit.weather.dto.ChatDto.*;
import vn.edu.ptit.weather.service.AuthService;
import vn.edu.ptit.weather.service.ChatService;

@SecurityRequirement(name = "bearerAuth")
@RestController
@RequestMapping("/api/v1/chat")
@RequiredArgsConstructor
public class ChatController {
  private final ChatService chat;
  private final AuthService auth;

  @GetMapping("/conversations")
  public ApiResponse<List<ConversationResponse>> conversations() {
    return ApiResponse.ok(chat.list(auth.currentUser()));
  }

  @GetMapping("/conversations/{id}/messages")
  public ApiResponse<List<MessageResponse>> messages(@PathVariable String id) {
    return ApiResponse.ok(chat.history(auth.currentUser(), id));
  }

  @PatchMapping("/conversations/{id}")
  public ApiResponse<ConversationResponse> rename(
      @PathVariable String id, @Valid @RequestBody RenameRequest request) {
    return ApiResponse.ok(chat.rename(auth.currentUser(), id, request.title()));
  }

  @DeleteMapping("/conversations/{id}")
  public ApiResponse<Void> delete(@PathVariable String id) {
    chat.delete(auth.currentUser(), id);
    return ApiResponse.ok(null);
  }

  @PostMapping("/ask")
  public ApiResponse<AskResponse> ask(@Valid @RequestBody AskRequest request) {
    return ApiResponse.ok(chat.ask(auth.currentUser(), request));
  }
}
