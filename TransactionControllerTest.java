package com.voicefinance.web;

import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.math.BigDecimal;
import java.util.Map;

import com.voicefinance.service.TransactionService;
import com.voicefinance.service.TransactionSummary;

import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.WebMvcTest;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MockMvc;

@WebMvcTest(TransactionController.class)
class TransactionControllerTest {

    @Autowired
    MockMvc mvc;

    @MockitoBean
    TransactionService service;

    @Test
    void summaryEndpointReturnsJson() throws Exception {
        when(service.summary(any(), any())).thenReturn(new TransactionSummary(null, null,
                new BigDecimal("100.00"), new BigDecimal("40.00"), new BigDecimal("60.00"), 2,
                Map.of("alimentação", new BigDecimal("40.00"))));

        mvc.perform(get("/api/transactions/summary"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.balance").value(60.00))
                .andExpect(jsonPath("$.expensesByCategory['alimentação']").value(40.00));
    }

    @Test
    void invalidDateParameterIsBadRequest() throws Exception {
        mvc.perform(get("/api/transactions").param("from", "ontem"))
                .andExpect(status().isBadRequest());
    }

    @Test
    void invalidTypeParameterIsBadRequest() throws Exception {
        mvc.perform(get("/api/transactions").param("type", "INVALID"))
                .andExpect(status().isBadRequest());
    }

    @Test
    void businessRuleViolationIsBadRequest() throws Exception {
        when(service.search(any(), any(), any(), any(), any()))
                .thenThrow(new IllegalArgumentException("A data inicial não pode ser posterior à data final."));

        mvc.perform(get("/api/transactions").param("from", "2026-11-20").param("to", "2026-11-01"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.detail").value("A data inicial não pode ser posterior à data final."));
    }
}
