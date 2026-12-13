import { useCallback, useEffect, useRef, useState } from "react";
import {
  ask, listConversations, loadMessages, removeConversation,
  type ChatMessage, type Conversation,
} from "../lib/chat";
import "./chat.css";

const time = (value: string) => new Date(value).toLocaleTimeString("vi-VN", {
  timeZone: "Asia/Ho_Chi_Minh", hour: "2-digit", minute: "2-digit",
});

export default function ChatPage({ token, wardId, wardName }: {
  token: string; wardId: string | null; wardName: string | null;
}) {
  const [conversations, setConversations] = useState<Conversation[]>([]);
  const [activeId, setActiveId] = useState<string | null>(null);
  const [messages, setMessages] = useState<ChatMessage[]>([]);
  const [draft, setDraft] = useState("");
  const [busy, setBusy] = useState(false);
  const [error, setError] = useState("");
  const bottom = useRef<HTMLDivElement>(null);
  const abort = useRef<AbortController | null>(null);

  const refreshList = useCallback(() => {
    listConversations(token).then(setConversations).catch(() => { /* Keep the current list. */ });
  }, [token]);

  useEffect(refreshList, [refreshList]);

  // Abort any in-flight answer when the page goes away, so no state lands on an unmounted tree.
  useEffect(() => () => abort.current?.abort(), []);

  useEffect(() => {
    bottom.current?.scrollIntoView({ behavior: "smooth", block: "end" });
  }, [messages, busy]);

  const open = async (id: string) => {
    if (busy) return;
    setActiveId(id);
    setError("");
    try {
      setMessages(await loadMessages(token, id));
    } catch (e) {
      setError(e instanceof Error ? e.message : "Không tải được đoạn chat.");
    }
  };

  const startNew = () => {
    if (busy) return;
    setActiveId(null);
    setMessages([]);
    setError("");
  };

  const discard = async (id: string) => {
    if (busy) return;
    try {
      await removeConversation(token, id);
      if (id === activeId) startNew();
      refreshList();
    } catch (e) {
      setError(e instanceof Error ? e.message : "Không xoá được đoạn chat.");
    }
  };

  const send = async () => {
    const text = draft.trim();
    if (!text || busy) return;
    setDraft("");
    setError("");
    setBusy(true);
    // Shown immediately; the server stores its own copy as part of the same request.
    setMessages(current => [...current, {
      id: `local-${Date.now()}`, role: "user", content: text,
      created_at: new Date().toISOString(),
    }]);

    const controller = new AbortController();
    abort.current = controller;
    try {
      const answer = await ask(token, text, activeId, wardId, controller.signal);
      if (controller.signal.aborted) return;
      setActiveId(answer.conversation_id);
      setMessages(current => [...current, answer.message]);
      refreshList();
    } catch (error) {
      if (!controller.signal.aborted) {
        setError(error instanceof Error ? error.message : "Không nhận được câu trả lời.");
      }
    } finally {
      if (abort.current === controller) abort.current = null;
      if (!controller.signal.aborted) setBusy(false);
    }
  };

  return <div className="chat-layout">
    <aside className="glass chat-threads">
      <button type="button" className="chat-new" onClick={startNew} disabled={busy}>
        + Đoạn chat mới
      </button>
      {!conversations.length && <p className="chat-empty">Chưa có đoạn chat nào.</p>}
      <ul>
        {conversations.map(item => <li key={item.id}>
          <button type="button" className={item.id === activeId ? "active" : ""}
            onClick={() => open(item.id)} disabled={busy}>
            <span>{item.title}</span>
            <small>{time(item.updated_at)}</small>
          </button>
          <button type="button" className="chat-delete" aria-label={`Xoá ${item.title}`}
            onClick={() => discard(item.id)} disabled={busy}>×</button>
        </li>)}
      </ul>
    </aside>

    <section className="glass chat-main" aria-live="polite">
      <div className="chat-log">
        {!messages.length && <div className="chat-intro">
          <h2>Trợ lý thời tiết</h2>
          <p>Hỏi về thời tiết hiện tại hoặc dự báo cho xã/phường đang chọn.</p>
          <ul>
            <li>Thời tiết hiện tại thế nào?</li>
            <li>Mai trời mưa không, tôi có cần mang ô?</li>
          </ul>
        </div>}

        {messages.map(message => <article key={message.id} className={`chat-bubble ${message.role}`}>
          <p>{message.content}</p>
        </article>)}

        {busy && <p className="chat-status" role="status">Đang suy nghĩ…</p>}
        {error && <p className="chat-error" role="alert">{error}</p>}
        <div ref={bottom} />
      </div>

      <form className="chat-input" onSubmit={event => { event.preventDefault(); send(); }}>
        <textarea value={draft} onChange={event => setDraft(event.target.value)} rows={2}
          placeholder="Hỏi về thời tiết tại địa phương đang chọn…" disabled={busy}
          onKeyDown={event => {
            // Enter sends, Shift+Enter keeps writing.
            if (event.key === "Enter" && !event.shiftKey) { event.preventDefault(); send(); }
          }} />
        <button type="submit" disabled={busy || !draft.trim()}>
          {busy ? "Đang trả lời…" : "Gửi"}
        </button>
      </form>
      <small className="chat-note">
        {wardName
          ? `Nêu địa điểm trong câu hỏi hoặc dùng xã/phường đang chọn (${wardName}).`
          : "Hãy nêu địa điểm trong câu hỏi hoặc chọn xã/phường ở trên."}
      </small>
    </section>
  </div>;
}
