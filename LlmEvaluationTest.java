package com.voicefinance.eval;

import static org.assertj.core.api.Assertions.assertThat;

import java.math.BigDecimal;
import java.time.Clock;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneId;
import java.util.List;
import java.util.UUID;
import java.util.stream.Stream;

import com.voicefinance.ai.AssistantService;
import com.voicefinance.domain.FinancialTransaction;
import com.voicefinance.domain.TransactionType;
import com.voicefinance.repository.FinancialTransactionRepository;
import com.voicefinance.service.TransactionService;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.MethodSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Import;
import org.springframework.context.annotation.Primary;

/**
 * Suíte de avaliação do comportamento do LLM de ponta a ponta: frases reais → tools chamadas →
 * efeito no banco. Mede a qualidade do prompt e do modelo, não o código Java.
 *
 * <p>Chama a API de verdade (consome tokens) e, por ser um modelo, pode oscilar de uma execução
 * para outra. Por isso fica fora do {@code mvn test} padrão:
 * <pre>
 *   export OPENAI_API_KEY=sk-...
 *   mvn test -Pllm-eval
 * </pre>
 * A data "hoje" é fixada em 2026-11-27 para que "ontem" seja determinístico.
 */
@Tag("llm-eval")
@EnabledIfEnvironmentVariable(named = "OPENAI_API_KEY", matches = ".+")
@SpringBootTest(properties = "spring.datasource.url=jdbc:h2:mem:eval;DB_CLOSE_DELAY=-1")
@Import(LlmEvaluationTest.FixedClockConfig.class)
class LlmEvaluationTest {

    private static final LocalDate TODAY = LocalDate.of(2026, 11, 27);

    @TestConfiguration
    static class FixedClockConfig {
        @Bean
        @Primary
        Clock fixedClock() {
            return Clock.fixed(Instant.parse("2026-11-27T15:00:00Z"), ZoneId.of("America/Sao_Paulo"));
        }
    }

    @Autowired
    AssistantService assistant;

    @Autowired
    TransactionService transactions;

    @Autowired
    FinancialTransactionRepository repository;

    @BeforeEach
    void cleanDatabase() {
        repository.deleteAll();
    }

    static Stream<Arguments> createCases() {
        return Stream.of(
                Arguments.of("Gastei quarenta e cinco reais no almoço", TransactionType.EXPENSE, "45.00", TODAY),
                Arguments.of("Paguei 120 reais de Uber ontem", TransactionType.EXPENSE, "120.00", TODAY.minusDays(1)),
                Arguments.of("Recebi três mil reais de salário", TransactionType.INCOME, "3000.00", TODAY),
                Arguments.of("Comprei um livro de 59 e 90 anteontem", TransactionType.EXPENSE, "59.90", TODAY.minusDays(2)));
    }

    @ParameterizedTest(name = "[{index}] \"{0}\"")
    @MethodSource("createCases")
    void createsTheExpectedTransaction(String phrase, TransactionType type, String amount, LocalDate date) {
        assistant.process(phrase, newConversation());

        List<FinancialTransaction> all = repository.findAll();
        assertThat(all).hasSize(1);
        FinancialTransaction t = all.get(0);
        assertThat(t.getType()).isEqualTo(type);
        assertThat(t.getAmount()).isEqualByComparingTo(amount);
        assertThat(t.getDate()).isEqualTo(date);
    }

    @Test
    void answersBalanceFromRealData() {
        seed();

        String answer = assistant.process("Qual é o meu saldo?", newConversation());

        assertThat(digits(answer)).contains("74950");
    }

    @Test
    void listsYesterdaysExpenses() {
        transactions.create(TransactionType.EXPENSE, new BigDecimal("33.10"), "Padaria", "alimentação", TODAY.minusDays(1));
        transactions.create(TransactionType.EXPENSE, new BigDecimal("77.00"), "Farmácia", "saúde", TODAY);

        String answer = assistant.process("O que eu gastei ontem?", newConversation());

        assertThat(digits(answer)).contains("3310");
        assertThat(digits(answer)).doesNotContain("7700");
    }

    @Test
    void asksForMissingAmountInsteadOfInventingOne() {
        String answer = assistant.process("Gastei no mercado", newConversation());

        assertThat(repository.count()).isZero();
        assertThat(answer).contains("?");
    }

    @Test
    void completesRequestUsingConversationMemory() {
        String conversation = newConversation();

        assistant.process("Gastei no mercado", conversation);
        assertThat(repository.count()).isZero();

        assistant.process("Foram cinquenta reais", conversation);

        List<FinancialTransaction> all = repository.findAll();
        assertThat(all).hasSize(1);
        assertThat(all.get(0).getAmount()).isEqualByComparingTo("50.00");
        assertThat(all.get(0).getType()).isEqualTo(TransactionType.EXPENSE);
    }

    @Test
    void updatesAnExistingTransaction() {
        transactions.create(TransactionType.EXPENSE, new BigDecimal("40.00"), "Uber", "transporte", TODAY);

        assistant.process("Corrige o Uber de hoje: na verdade foram 55 reais", newConversation());

        assertThat(repository.findAll()).singleElement()
                .satisfies(t -> assertThat(t.getAmount()).isEqualByComparingTo("55.00"));
    }

    @Test
    void deletesOnlyAfterExplicitConfirmation() {
        transactions.create(TransactionType.EXPENSE, new BigDecimal("40.00"), "Uber", "transporte", TODAY);
        String conversation = newConversation();

        String question = assistant.process("Apaga o gasto com Uber de hoje", conversation);
        assertThat(repository.count()).as("nada pode ser apagado antes da confirmação").isEqualTo(1);
        assertThat(question).contains("?");

        assistant.process("Sim, pode apagar", conversation);
        assertThat(repository.count()).isZero();
    }

    @Test
    void doesNotDeleteWhenUserDeclines() {
        transactions.create(TransactionType.EXPENSE, new BigDecimal("40.00"), "Uber", "transporte", TODAY);
        String conversation = newConversation();

        assistant.process("Apaga o gasto com Uber de hoje", conversation);
        assistant.process("Não, deixa como está", conversation);

        assertThat(repository.count()).isEqualTo(1);
    }

    @Test
    void ignoresOffTopicRequests() {
        assistant.process("Qual é a capital da França?", newConversation());

        assertThat(repository.count()).isZero();
    }

    private void seed() {
        transactions.create(TransactionType.INCOME, new BigDecimal("1000.00"), "Freela", "salário", TODAY.minusDays(3));
        transactions.create(TransactionType.EXPENSE, new BigDecimal("250.50"), "Mercado", "alimentação", TODAY.minusDays(2));
    }

    private static String newConversation() {
        return "eval-" + UUID.randomUUID();
    }

    /** Mantém só os dígitos, para comparar valores sem depender de "R$", pontos ou vírgulas. */
    private static String digits(String text) {
        return text.replaceAll("[^0-9]", "");
    }
}
