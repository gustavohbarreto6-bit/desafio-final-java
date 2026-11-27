package com.voicefinance.service;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;

import com.voicefinance.domain.FinancialTransaction;
import com.voicefinance.domain.TransactionType;
import com.voicefinance.repository.FinancialTransactionRepository;

import jakarta.persistence.criteria.Predicate;

import org.springframework.data.domain.PageRequest;
import org.springframework.data.domain.Sort;
import org.springframework.data.jpa.domain.Specification;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * Regras de negócio das transações. É a única camada que mexe no repositório: tanto a API REST
 * quanto as tools da IA passam por aqui, então as validações valem para os dois caminhos.
 */
@Service
public class TransactionService {

    static final String DEFAULT_CATEGORY = "outros";
    private static final int DEFAULT_LIMIT = 20;
    private static final int MAX_LIMIT = 100;

    private final FinancialTransactionRepository repository;

    public TransactionService(FinancialTransactionRepository repository) {
        this.repository = repository;
    }

    @Transactional
    public FinancialTransaction create(TransactionType type, BigDecimal amount, String description,
                                       String category, LocalDate date) {
        validate(type, amount, description, date);
        return repository.save(new FinancialTransaction(
                type,
                amount.setScale(2, RoundingMode.HALF_UP),
                cleanDescription(description),
                normalizeCategory(category),
                date));
    }

    /** Atualização parcial: campos nulos mantêm o valor atual. */
    @Transactional
    public FinancialTransaction update(Long id, TransactionType type, BigDecimal amount,
                                       String description, String category, LocalDate date) {
        FinancialTransaction existing = findById(id);

        TransactionType newType = type != null ? type : existing.getType();
        BigDecimal newAmount = amount != null ? amount : existing.getAmount();
        String newDescription = description != null && !description.isBlank()
                ? description : existing.getDescription();
        String newCategory = category != null && !category.isBlank() ? category : existing.getCategory();
        LocalDate newDate = date != null ? date : existing.getDate();

        validate(newType, newAmount, newDescription, newDate);
        existing.change(newType, newAmount.setScale(2, RoundingMode.HALF_UP),
                cleanDescription(newDescription), normalizeCategory(newCategory), newDate);
        return existing;
    }

    @Transactional(readOnly = true)
    public FinancialTransaction findById(Long id) {
        if (id == null) {
            throw new IllegalArgumentException("O id da transação é obrigatório.");
        }
        return repository.findById(id)
                .orElseThrow(() -> new IllegalArgumentException("Transação com id " + id + " não encontrada."));
    }

    @Transactional
    public void delete(Long id) {
        repository.delete(findById(id));
    }

    @Transactional(readOnly = true)
    public List<FinancialTransaction> search(TransactionType type, String category,
                                             LocalDate from, LocalDate to, Integer limit) {
        validatePeriod(from, to);
        int pageSize = limit == null ? DEFAULT_LIMIT : Math.max(1, Math.min(limit, MAX_LIMIT));
        Sort sort = Sort.by(Sort.Order.desc("date"), Sort.Order.desc("id"));
        return repository.findAll(filter(type, category, from, to), PageRequest.of(0, pageSize, sort))
                .getContent();
    }

    @Transactional(readOnly = true)
    public TransactionSummary summary(LocalDate from, LocalDate to) {
        validatePeriod(from, to);
        List<FinancialTransaction> all = repository.findAll(filter(null, null, from, to));

        BigDecimal income = BigDecimal.ZERO.setScale(2);
        BigDecimal expense = BigDecimal.ZERO.setScale(2);
        Map<String, BigDecimal> byCategory = new LinkedHashMap<>();

        for (FinancialTransaction t : all) {
            if (t.getType() == TransactionType.INCOME) {
                income = income.add(t.getAmount());
            } else {
                expense = expense.add(t.getAmount());
                byCategory.merge(t.getCategory(), t.getAmount(), BigDecimal::add);
            }
        }

        Map<String, BigDecimal> sorted = new LinkedHashMap<>();
        byCategory.entrySet().stream()
                .sorted(Map.Entry.<String, BigDecimal>comparingByValue().reversed())
                .forEach(e -> sorted.put(e.getKey(), e.getValue()));

        return new TransactionSummary(from, to, income, expense, income.subtract(expense),
                all.size(), sorted);
    }

    private static void validate(TransactionType type, BigDecimal amount, String description, LocalDate date) {
        if (type == null) {
            throw new IllegalArgumentException("O tipo da transação é obrigatório (INCOME ou EXPENSE).");
        }
        if (amount == null || amount.signum() <= 0) {
            throw new IllegalArgumentException("O valor deve ser maior que zero.");
        }
        if (description == null || description.isBlank()) {
            throw new IllegalArgumentException("A descrição é obrigatória.");
        }
        if (date == null) {
            throw new IllegalArgumentException("A data é obrigatória.");
        }
    }

    private static String cleanDescription(String description) {
        String trimmed = description.trim();
        return trimmed.length() > 200 ? trimmed.substring(0, 200) : trimmed;
    }

    private static Specification<FinancialTransaction> filter(TransactionType type, String category,
                                                              LocalDate from, LocalDate to) {
        return (root, query, cb) -> {
            List<Predicate> predicates = new ArrayList<>();
            if (type != null) {
                predicates.add(cb.equal(root.get("type"), type));
            }
            if (category != null && !category.isBlank()) {
                predicates.add(cb.equal(cb.lower(root.get("category")), normalizeCategory(category)));
            }
            if (from != null) {
                predicates.add(cb.greaterThanOrEqualTo(root.get("date"), from));
            }
            if (to != null) {
                predicates.add(cb.lessThanOrEqualTo(root.get("date"), to));
            }
            return cb.and(predicates.toArray(new Predicate[0]));
        };
    }

    private static void validatePeriod(LocalDate from, LocalDate to) {
        if (from != null && to != null && from.isAfter(to)) {
            throw new IllegalArgumentException("A data inicial não pode ser posterior à data final.");
        }
    }

    private static String normalizeCategory(String category) {
        if (category == null || category.isBlank()) {
            return DEFAULT_CATEGORY;
        }
        String normalized = category.trim().toLowerCase(Locale.ROOT);
        return normalized.length() > 50 ? normalized.substring(0, 50) : normalized;
    }
}
