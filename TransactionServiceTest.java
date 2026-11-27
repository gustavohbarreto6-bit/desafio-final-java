package com.voicefinance.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.List;

import com.voicefinance.domain.FinancialTransaction;
import com.voicefinance.domain.TransactionType;

import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.orm.jpa.DataJpaTest;
import org.springframework.context.annotation.Import;

@DataJpaTest
@Import(TransactionService.class)
class TransactionServiceTest {

    private static final LocalDate D1 = LocalDate.of(2026, 11, 1);
    private static final LocalDate D2 = LocalDate.of(2026, 11, 10);
    private static final LocalDate D3 = LocalDate.of(2026, 11, 20);

    @Autowired
    TransactionService service;

    @Test
    void createNormalizesCategoryAndScale() {
        FinancialTransaction t = service.create(TransactionType.EXPENSE, new BigDecimal("45.9"),
                "  Almoço  ", "  Alimentação ", D1);

        assertThat(t.getId()).isNotNull();
        assertThat(t.getAmount()).isEqualByComparingTo("45.90");
        assertThat(t.getAmount().scale()).isEqualTo(2);
        assertThat(t.getDescription()).isEqualTo("Almoço");
        assertThat(t.getCategory()).isEqualTo("alimentação");
        assertThat(t.getCreatedAt()).isNotNull();
    }

    @Test
    void createUsesDefaultCategoryWhenBlank() {
        FinancialTransaction t = service.create(TransactionType.EXPENSE, BigDecimal.TEN, "Algo", " ", D1);
        assertThat(t.getCategory()).isEqualTo("outros");
    }

    @Test
    void createRejectsInvalidInput() {
        assertThatThrownBy(() -> service.create(TransactionType.EXPENSE, BigDecimal.ZERO, "x", "y", D1))
                .isInstanceOf(IllegalArgumentException.class).hasMessageContaining("maior que zero");
        assertThatThrownBy(() -> service.create(TransactionType.EXPENSE, new BigDecimal("-5"), "x", "y", D1))
                .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> service.create(null, BigDecimal.ONE, "x", "y", D1))
                .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> service.create(TransactionType.INCOME, BigDecimal.ONE, " ", "y", D1))
                .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> service.create(TransactionType.INCOME, BigDecimal.ONE, "x", "y", null))
                .isInstanceOf(IllegalArgumentException.class);
    }

    @Test
    void searchFiltersAndOrdersByMostRecentFirst() {
        seed();

        List<FinancialTransaction> all = service.search(null, null, null, null, null);
        assertThat(all).extracting(FinancialTransaction::getDate).containsExactly(D3, D2, D2, D1);

        assertThat(service.search(TransactionType.INCOME, null, null, null, null)).hasSize(1);
        assertThat(service.search(null, "ALIMENTAÇÃO", null, null, null)).hasSize(2);
        assertThat(service.search(null, null, D2, D3, null)).hasSize(3);
        assertThat(service.search(null, null, null, D1, null)).hasSize(1);
        assertThat(service.search(null, null, null, null, 2)).hasSize(2);
    }

    @Test
    void searchRejectsInvertedPeriod() {
        assertThatThrownBy(() -> service.search(null, null, D3, D1, null))
                .isInstanceOf(IllegalArgumentException.class);
    }

    @Test
    void summaryComputesTotalsBalanceAndExpensesByCategory() {
        seed();

        TransactionSummary s = service.summary(null, null);

        assertThat(s.totalIncome()).isEqualByComparingTo("3000.00");
        assertThat(s.totalExpense()).isEqualByComparingTo("150.00");
        assertThat(s.balance()).isEqualByComparingTo("2850.00");
        assertThat(s.transactionCount()).isEqualTo(4);
        assertThat(s.expensesByCategory().keySet()).containsExactly("alimentação", "transporte");
        assertThat(s.expensesByCategory().get("alimentação")).isEqualByComparingTo("100.00");
    }

    @Test
    void summaryRespectsPeriod() {
        seed();

        TransactionSummary s = service.summary(D2, D2);

        assertThat(s.totalIncome()).isEqualByComparingTo("0");
        assertThat(s.totalExpense()).isEqualByComparingTo("90.00");
        assertThat(s.transactionCount()).isEqualTo(2);
    }

    @Test
    void summaryOfEmptyDatabaseIsZero() {
        TransactionSummary s = service.summary(null, null);
        assertThat(s.balance()).isEqualByComparingTo("0");
        assertThat(s.expensesByCategory()).isEmpty();
    }

    @Test
    void updateIsPartialAndRevalidates() {
        FinancialTransaction t = service.create(TransactionType.EXPENSE, new BigDecimal("40"),
                "Mercado", "alimentação", D1);

        FinancialTransaction updated = service.update(t.getId(), null, new BigDecimal("42.5"), null, "Compras", D2);

        assertThat(updated.getAmount()).isEqualByComparingTo("42.50");
        assertThat(updated.getDescription()).isEqualTo("Mercado");
        assertThat(updated.getCategory()).isEqualTo("compras");
        assertThat(updated.getDate()).isEqualTo(D2);
        assertThatThrownBy(() -> service.update(t.getId(), null, new BigDecimal("-1"), null, null, null))
                .isInstanceOf(IllegalArgumentException.class);
    }

    @Test
    void deleteRemovesAndUnknownIdFails() {
        FinancialTransaction t = service.create(TransactionType.EXPENSE, BigDecimal.TEN, "x", "y", D1);

        service.delete(t.getId());

        assertThat(service.search(null, null, null, null, null)).isEmpty();
        assertThatThrownBy(() -> service.delete(t.getId()))
                .isInstanceOf(IllegalArgumentException.class).hasMessageContaining("não encontrada");
        assertThatThrownBy(() -> service.findById(null)).isInstanceOf(IllegalArgumentException.class);
    }

    private void seed() {
        service.create(TransactionType.INCOME, new BigDecimal("3000"), "Salário", "salário", D1);
        service.create(TransactionType.EXPENSE, new BigDecimal("40"), "Mercado", "alimentação", D2);
        service.create(TransactionType.EXPENSE, new BigDecimal("50"), "Uber", "transporte", D2);
        service.create(TransactionType.EXPENSE, new BigDecimal("60"), "Jantar", "alimentação", D3);
    }
}
