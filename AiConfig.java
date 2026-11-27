package com.voicefinance.config;

import org.springframework.ai.chat.memory.ChatMemory;
import org.springframework.ai.chat.memory.InMemoryChatMemoryRepository;
import org.springframework.ai.chat.memory.MessageWindowChatMemory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

@Configuration
public class AiConfig {

    /**
     * Memória de conversa em RAM, com janela deslizante das últimas mensagens. Permite follow-ups
     * ("e ontem?") e confirmações ("sim"). Reiniciar a aplicação zera as conversas; para
     * persistir, troque o repositório por JDBC (spring-ai-starter-model-chat-memory-repository-jdbc).
     */
    @Bean
    public ChatMemory chatMemory(@Value("${app.memory.max-messages:20}") int maxMessages) {
        return MessageWindowChatMemory.builder()
                .chatMemoryRepository(new InMemoryChatMemoryRepository())
                .maxMessages(maxMessages)
                .build();
    }
}
