package com.voicefinance.ai;

import java.time.Clock;
import java.time.LocalDate;
import java.time.format.TextStyle;
import java.util.Locale;
import java.util.Map;

import org.springframework.ai.chat.client.ChatClient;
import org.springframework.ai.chat.client.advisor.MessageChatMemoryAdvisor;
import org.springframework.ai.chat.client.advisor.SimpleLoggerAdvisor;
import org.springframework.ai.chat.memory.ChatMemory;
import org.springframework.stereotype.Service;

/**
 * Interpreta o comando do usuário com um LLM via {@link ChatClient}. O modelo escolhe e chama as
 * tools de {@link FinanceTools} e, com o resultado em mãos, escreve a resposta final em linguagem
 * natural. A memória de conversa (por {@code conversationId}) permite follow-ups e confirmações.
 */
@Service
public class AssistantService {

    public static final String DEFAULT_CONVERSATION = "default";

    private static final String SYSTEM_PROMPT = """
            Você é um assistente financeiro pessoal controlado por voz. O usuário fala comandos curtos,
            transcritos automaticamente, então podem conter pequenos erros de reconhecimento.

            Regras:
            - Para registrar, consultar, alterar ou excluir dados financeiros, SEMPRE use as ferramentas
              disponíveis. Nunca invente valores, saldos, ids ou transações.
            - Valores são em reais (BRL). Interprete "quarenta e cinco e noventa" como 45.90.
              Se o valor falado for ambíguo (ex.: "dois e cinquenta" pode ser 2,50 ou 250), confirme
              com o usuário antes de registrar.
            - Resolva datas relativas ("hoje", "ontem", "semana passada", "este mês", "mês passado")
              a partir da data de hoje informada abaixo e envie datas ao formato yyyy-MM-dd.
            - Gastos, compras e pagamentos são EXPENSE. Salário, recebimentos e vendas são INCOME.
            - Se faltar uma informação indispensável (principalmente o valor), pergunte de forma breve
              em vez de assumir. Se o usuário não disser a data, use hoje. Quando o usuário responder
              à sua pergunta, use o histórico da conversa para completar o pedido original.
            - Para alterar ou excluir, primeiro localize a transação com listTransactions para obter o
              id. Se mais de uma transação servir, pergunte qual delas.
            - Exclusão exige confirmação explícita: descreva a transação, pergunte se deve apagar e
              espere a resposta do usuário na mensagem seguinte. Se ele recusar, não apague.
            - Se o pedido não tiver relação com finanças, diga gentilmente que só ajuda com transações.
            - Responda em português do Brasil, de forma curta e natural, pois a resposta pode ser
              lida em voz alta: sem markdown, sem listas longas, valores como "R$ 45,90".

            Hoje é %s, %s.
            """;

    private final ChatClient chatClient;
    private final ChatMemory chatMemory;
    private final PendingDeletions pendingDeletions;
    private final Clock clock;

    public AssistantService(ChatClient.Builder chatClientBuilder, FinanceTools financeTools,
                            ChatMemory chatMemory, PendingDeletions pendingDeletions, Clock clock) {
        this.chatClient = chatClientBuilder
                .defaultTools(financeTools)
                .defaultAdvisors(
                        MessageChatMemoryAdvisor.builder(chatMemory).build(),
                        new SimpleLoggerAdvisor())
                .build();
        this.chatMemory = chatMemory;
        this.pendingDeletions = pendingDeletions;
        this.clock = clock;
    }

    public String process(String userCommand, String conversationId) {
        LocalDate today = LocalDate.now(clock);
        String weekday = today.getDayOfWeek().getDisplayName(TextStyle.FULL, Locale.forLanguageTag("pt-BR"));

        String answer = chatClient.prompt()
                .system(SYSTEM_PROMPT.formatted(today, weekday))
                .user(userCommand)
                .advisors(a -> a.param(ChatMemory.CONVERSATION_ID, conversationId))
                .toolContext(Map.of(FinanceTools.CONVERSATION_KEY, conversationId))
                .call()
                .content();

        // O turno terminou: qualquer exclusão registrada nele agora aguarda a resposta do usuário.
        pendingDeletions.armAll(conversationId);

        return answer == null || answer.isBlank()
                ? "Desculpe, não consegui processar o seu pedido agora."
                : answer.trim();
    }

    /** Esquece o histórico e qualquer exclusão pendente da conversa. */
    public void resetConversation(String conversationId) {
        chatMemory.clear(conversationId);
        pendingDeletions.clear(conversationId);
    }
}
