package com.voicefinance.ai;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.math.BigDecimal;
import java.time.Clock;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneId;
import java.util.Map;

import com.voicefinance.domain.TransactionType;
import com.voicefinance.service.TransactionService;
import com.voicefinance.service.TransactionSummary;
import com.voicefinance.service.TransactionView;

import org.junit.jupiter.api.Test;
import org.springframework.ai.chat.model.ToolContext;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.orm.jpa.DataJpaTest;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Import;

/**
 * Testa as tools exatamente como o Spring AI as invoca (métodos Java com argumentos já
 * convertidos), sem precisar de chave de API nem de chamada ao LLM.
 */
@DataJpaTest
@Import({TransactionService.class, FinanceTools.class, PendingDeletions.class,
        FinanceToolsTest.FixedClockConfig.class})
class FinanceToolsTest {

    @TestConfiguration
    static class FixedClockConfig {
        @Bean
        Clock clock() {
            return Clock.fixed(Instant.parse("2026-11-27T15:00:00Z"), ZoneId.of("America/Sao_Paulo"));
        }
    }

    @Autowired
    FinanceTools tools;

    @Autowired
    PendingDeletions pendingDeletions;

    private static final ToolContext CONVERSATION = new ToolContext(Map.of("conversationId", "c1"));

    @Test
    void createTransactionDefaultsToTodayWhenDateIsOmitted() {
        TransactionView view = tools.createTransaction(TransactionType.EXPENSE, new BigDecimal("45.90"),
                "Almoço", "alimentação", null);

        assertThat(view.id()).isNotNull();
        assertThat(view.date()).isEqualTo(LocalDate.of(2026, 11, 27));
        assertThat(view.amount()).isEqualByComparingTo("45.90");
    }

    @Test
    void createTransactionUsesProvidedDate() {
        TransactionView view = tools.createTransaction(TransactionType.INCOME, new BigDecimal("3000"),
                "Salário", "salário", "2026-11-05");

        assertThat(view.date()).isEqualTo(LocalDate.of(2026, 11, 5));
    }

    @Test
    void invalidDateProducesMessageTheModelCanUseToRetry() {
        assertThatThrownBy(() -> tools.createTransaction(TransactionType.EXPENSE, BigDecimal.TEN,
                "x", "outros", "ontem"))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("yyyy-MM-dd");
    }

    @Test
    void listTransactionsReturnsCountAndItems() {
        tools.createTransaction(TransactionType.EXPENSE, new BigDecimal("10"), "Café", "alimentação", "2026-11-26");
        tools.createTransaction(TransactionType.EXPENSE, new BigDecimal("20"), "Ônibus", "transporte", "2026-11-27");

        FinanceTools.TransactionList all = tools.listTransactions(null, null, null, null, null);
        assertThat(all.returned()).isEqualTo(2);
        assertThat(all.transactions().get(0).description()).isEqualTo("Ônibus");

        FinanceTools.TransactionList yesterday =
                tools.listTransactions(null, null, "2026-11-26", "2026-11-26", null);
        assertThat(yesterday.returned()).isEqualTo(1);
        assertThat(yesterday.transactions().get(0).description()).isEqualTo("Café");
    }

    @Test
    void summaryTool() {
        tools.createTransaction(TransactionType.INCOME, new BigDecimal("1000"), "Freela", "salário", null);
        tools.createTransaction(TransactionType.EXPENSE, new BigDecimal("250.50"), "Mercado", "alimentação", null);

        TransactionSummary summary = tools.getFinancialSummary("2026-11-01", "2026-11-30");

        assertThat(summary.totalIncome()).isEqualByComparingTo("1000");
        assertThat(summary.totalExpense()).isEqualByComparingTo("250.50");
        assertThat(summary.balance()).isEqualByComparingTo("749.50");
    }

    @Test
    void updateTransactionChangesOnlyInformedFields() {
        TransactionView created = tools.createTransaction(TransactionType.EXPENSE, new BigDecimal("40"),
                "Mercado", "alimentação", "2026-11-20");

        TransactionView updated = tools.updateTransaction(created.id(), null, new BigDecimal("55.5"),
                null, null, null);

        assertThat(updated.amount()).isEqualByComparingTo("55.50");
        assertThat(updated.description()).isEqualTo("Mercado");
        assertThat(updated.category()).isEqualTo("alimentação");
        assertThat(updated.date()).isEqualTo(LocalDate.of(2026, 11, 20));
    }

    @Test
    void updateUnknownTransactionFailsWithClearMessage() {
        assertThatThrownBy(() -> tools.updateTransaction(999L, null, BigDecimal.ONE, null, null, null))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("999");
    }

    @Test
    void deleteWithoutPriorRequestDoesNotDeleteEvenIfConfirmedTrue() {
        TransactionView t = tools.createTransaction(TransactionType.EXPENSE, BigDecimal.TEN, "Café", "alimentação", null);

        FinanceTools.DeleteResult result = tools.deleteTransaction(t.id(), true, CONVERSATION);

        assertThat(result.status()).isEqualTo("CONFIRMATION_REQUIRED");
        assertThat(tools.listTransactions(null, null, null, null, null).returned()).isEqualTo(1);
    }

    @Test
    void deleteCannotBeConfirmedInTheSameTurnItWasRequested() {
        TransactionView t = tools.createTransaction(TransactionType.EXPENSE, BigDecimal.TEN, "Café", "alimentação", null);

        tools.deleteTransaction(t.id(), false, CONVERSATION);
        // O modelo tenta confirmar por conta própria, sem esperar o usuário (turno ainda não terminou):
        FinanceTools.DeleteResult result = tools.deleteTransaction(t.id(), true, CONVERSATION);

        assertThat(result.status()).isEqualTo("CONFIRMATION_REQUIRED");
        assertThat(tools.listTransactions(null, null, null, null, null).returned()).isEqualTo(1);
    }

    @Test
    void deleteSucceedsOnlyAfterUserConfirmsInALaterTurn() {
        TransactionView t = tools.createTransaction(TransactionType.EXPENSE, BigDecimal.TEN, "Café", "alimentação", null);

        tools.deleteTransaction(t.id(), false, CONVERSATION);
        pendingDeletions.armAll("c1"); // fim do turno em que a pergunta foi feita
        FinanceTools.DeleteResult result = tools.deleteTransaction(t.id(), true, CONVERSATION);

        assertThat(result.status()).isEqualTo("DELETED");
        assertThat(tools.listTransactions(null, null, null, null, null).returned()).isZero();
    }

    @Test
    void confirmationIsBoundToTheConversationAndTheTransaction() {
        TransactionView a = tools.createTransaction(TransactionType.EXPENSE, BigDecimal.TEN, "A", "outros", null);
        TransactionView b = tools.createTransaction(TransactionType.EXPENSE, BigDecimal.TEN, "B", "outros", null);

        tools.deleteTransaction(a.id(), false, CONVERSATION);
        pendingDeletions.armAll("c1");

        // outra conversa
        ToolContext other = new ToolContext(Map.of("conversationId", "c2"));
        assertThat(tools.deleteTransaction(a.id(), true, other).status()).isEqualTo("CONFIRMATION_REQUIRED");
        // outro id na mesma conversa
        assertThat(tools.deleteTransaction(b.id(), true, CONVERSATION).status()).isEqualTo("CONFIRMATION_REQUIRED");
        assertThat(tools.listTransactions(null, null, null, null, null).returned()).isEqualTo(2);
    }

    @Test
    void parseDateTreatsBlankAsNull() {
        assertThat(FinanceTools.parseDate(null)).isNull();
        assertThat(FinanceTools.parseDate("  ")).isNull();
        assertThat(FinanceTools.parseDate(" 2026-01-31 ")).isEqualTo(LocalDate.of(2026, 1, 31));
    }
}
