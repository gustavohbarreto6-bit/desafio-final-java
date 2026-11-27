package com.voicefinance.service;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.Map;

import com.fasterxml.jackson.annotation.JsonFormat;

/**
 * Resumo financeiro de um período. {@code from}/{@code to} são nulos quando o período não foi
 * limitado.
 */
public record TransactionSummary(
        @JsonFormat(shape = JsonFormat.Shape.STRING) LocalDate from,
        @JsonFormat(shape = JsonFormat.Shape.STRING) LocalDate to,
        BigDecimal totalIncome,
        BigDecimal totalExpense,
        BigDecimal balance,
        long transactionCount,
        Map<String, BigDecimal> expensesByCategory) {
}
