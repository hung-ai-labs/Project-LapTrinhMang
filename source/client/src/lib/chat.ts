import { bearerHeaders } from "./auth";

export type Conversation = {
  id: string; title: string; created_at: string; updated_at: string;
};
export type ChatMessage = {
  id: string; role: "user" | "model"; content: string;
  created_at: string;
};

type AskResponse = {
  conversation_id: string;
  title: string;
  message: ChatMessage;
};

async function authed<T>(token: string, path: string, init?: RequestInit): Promise<T> {
  const response = await fetch(`/api/v1/chat${path}`, {
    ...init,
    headers: { ...bearerHeaders(token), ...(init?.headers ?? {}) },
  });
  const body = await response.json().catch(() => null);
  if (!response.ok || body?.success !== true) {
    throw new Error(body?.error?.message || `Không gọi được trợ lý (${response.status}).`);
  }
  return body.data as T;
}

export const listConversations = (token: string) =>
  authed<Conversation[]>(token, "/conversations");

export const loadMessages = (token: string, id: string) =>
  authed<ChatMessage[]>(token, `/conversations/${id}/messages`);

export const removeConversation = (token: string, id: string) =>
  authed<null>(token, `/conversations/${id}`, { method: "DELETE" });

export function ask(
  token: string,
  message: string,
  conversationId: string | null,
  wardId: string | null,
  signal?: AbortSignal,
): Promise<AskResponse> {
  return authed<AskResponse>(token, "/ask", {
    method: "POST",
    headers: { "Content-Type": "application/json" },
    body: JSON.stringify({ message, conversation_id: conversationId, ward_id: wardId }),
    signal,
  });
}
