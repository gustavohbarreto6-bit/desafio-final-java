package com.voicefinance.service;

import java.math.BigDecimal;
import java.time.LocalDate;

import com.fasterxml.jackson.annotation.JsonFormat;
import com.voicefinance.domain.FinancialTransaction;
import com.voicefinance.domain.TransactionType;

/** Representação enxuta de uma transação, usada na API REST e devolvida ao modelo nas tools. */
public record TransactionView(
        Long id,
        TransactionType type,
        BigDecimal amount,
        String description,
        String category,
        @JsonFormat(shape = JsonFormat.Shape.STRING) LocalDate date) {

    public static TransactionView from(FinancialTransaction t) {
        return new TransactionView(t.getId(), t.getType(), t.getAmount(), t.getDescription(),
                t.getCategory(), t.getDate());
    }
}
