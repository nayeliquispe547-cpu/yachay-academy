package com.yachay.chatbot;

/** Datos que entran y salen del chatbot. El usuario NUNCA viaja aquí: se toma del token en el backend. */
public final class ChatbotDtos {
    private ChatbotDtos() { }

    public record ChatRequest(String message, Long courseId, String sessionId) { }

    public record ChatResponse(String reply, String timestamp) { }
}
