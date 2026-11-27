package com.voicefinance.web;

/**
 * Resposta dos endpoints de comando.
 *
 * @param conversationId id da conversa (memória); envie-o de volta no header
 *                       {@code X-Conversation-Id} para dar continuidade
 * @param transcription  texto reconhecido (no endpoint de texto, é o próprio comando enviado)
 * @param answer         resposta em linguagem natural gerada pela IA
 */
public record CommandResponse(String conversationId, String transcription, String answer) {
}
