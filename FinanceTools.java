package com.voicefinance.ai;

import java.math.BigDecimal;
import java.time.Clock;
import java.time.LocalDate;
import java.time.format.DateTimeParseException;
import java.util.List;

import com.voicefinance.domain.FinancialTransaction;
import com.voicefinance.domain.TransactionType;
import com.voicefinance.service.TransactionService;
import com.voicefinance.service.TransactionSummary;
import com.voicefinance.service.TransactionView;

import org.springframework.ai.chat.model.ToolContext;
import org.springframework.ai.tool.annotation.Tool;
import org.springframework.ai.tool.annotation.ToolParam;
import org.springframework.stereotype.Component;

/**
 * Ferramentas (Tool Calling) expostas ao modelo. O LLM decide qual chamar e com quais
 * argumentos; o Spring AI executa o método e devolve o resultado ao modelo, que então redige a
 * resposta final.
 *
 * <p>Datas chegam como texto ISO (yyyy-MM-dd) e são validadas aqui: se o modelo errar o formato,
 * a mensagem de erro volta para ele e ele pode corrigir a chamada.
 */
@Component
public class FinanceTools {

    /** Chave do ToolContext que carrega o id da conversa até as tools. */
    static final String CONVERSATION_KEY = "conversationId";

    private final TransactionService service;
    private final Clock clock;
    private final PendingDeletions pendingDeletions;

    public FinanceTools(TransactionService service, Clock clock, PendingDeletions pendingDeletions) {
        this.service = service;
        this.clock = clock;
        this.pendingDeletions = pendingDeletions;
    }

    @Tool(description = """
            Registra uma nova transação financeira (receita ou despesa) do usuário.
            Use quando o usuário disser que gastou, pagou, comprou, recebeu, ganhou etc.""")
    public TransactionView createTransaction(
            @ToolParam(description = "INCOME para receitas (salário, venda, rendimento) ou EXPENSE para despesas (gastos, compras, contas)")
            TransactionType type,
            @ToolParam(description = "Valor em reais, número positivo. Ex.: 45.90")
            BigDecimal amount,
            @ToolParam(description = "Descrição curta do que foi. Ex.: 'Almoço', 'Uber', 'Salário de novembro'")
            String description,
            @ToolParam(description = "Categoria em minúsculas. Prefira: alimentação, transporte, moradia, lazer, saúde, educação, compras, salário, outros")
            String category,
            @ToolParam(description = "Data da transação no formato yyyy-MM-dd. Omita para usar a data de hoje.", required = false)
            String date) {

        LocalDate transactionDate = parseDate(date);
        if (transactionDate == null) {
            transactionDate = LocalDate.now(clock);
        }
        FinancialTransaction saved = service.create(type, amount, description, category, transactionDate);
        return TransactionView.from(saved);
    }

    @Tool(description = """
            Lista transações já registradas, da mais recente para a mais antiga, com filtros opcionais.
            Use para perguntas como 'o que eu gastei ontem?', 'quais foram minhas receitas este mês?'.""")
    public TransactionList listTransactions(
            @ToolParam(description = "Filtrar por tipo: INCOME ou EXPENSE. Omita para ambos.", required = false)
            TransactionType type,
            @ToolParam(description = "Filtrar por categoria (ex.: alimentação). Omita para todas.", required = false)
            String category,
            @ToolParam(description = "Data inicial inclusiva, yyyy-MM-dd. Omita para não limitar.", required = false)
            String startDate,
            @ToolParam(description = "Data final inclusiva, yyyy-MM-dd. Omita para não limitar.", required = false)
            String endDate,
            @ToolParam(description = "Máximo de itens a retornar (padrão 20, máximo 100).", required = false)
            Integer limit) {

        List<TransactionView> items = service
                .search(type, category, parseDate(startDate), parseDate(endDate), limit)
                .stream()
                .map(TransactionView::from)
                .toList();
        return new TransactionList(items.size(), items);
    }

    @Tool(description = """
            Calcula o resumo financeiro de um período: total de receitas, total de despesas, saldo
            e despesas por categoria (da maior para a menor).
            Use para 'qual meu saldo?', 'quanto gastei este mês?', 'em que mais gasto?'.""")
    public TransactionSummary getFinancialSummary(
            @ToolParam(description = "Data inicial inclusiva, yyyy-MM-dd. Omita para considerar desde o início.", required = false)
            String startDate,
            @ToolParam(description = "Data final inclusiva, yyyy-MM-dd. Omita para considerar até hoje e além.", required = false)
            String endDate) {

        return service.summary(parseDate(startDate), parseDate(endDate));
    }

    @Tool(description = """
            Altera uma transação existente. Descubra o id antes com listTransactions.
            Informe somente os campos que mudam; os omitidos permanecem como estão.""")
    public TransactionView updateTransaction(
            @ToolParam(description = "Id da transação a alterar (obtido em listTransactions)")
            Long id,
            @ToolParam(description = "Novo tipo: INCOME ou EXPENSE", required = false)
            TransactionType type,
            @ToolParam(description = "Novo valor em reais, positivo", required = false)
            BigDecimal amount,
            @ToolParam(description = "Nova descrição curta", required = false)
            String description,
            @ToolParam(description = "Nova categoria em minúsculas", required = false)
            String category,
            @ToolParam(description = "Nova data, yyyy-MM-dd", required = false)
            String date) {

        return TransactionView.from(
                service.update(id, type, amount, description, category, parseDate(date)));
    }

    @Tool(description = """
            Exclui uma transação. A exclusão é irreversível e exige confirmação do usuário em duas etapas:
            1) chame com confirmed=false; nada é apagado e você recebe os detalhes da transação;
            2) descreva a transação ao usuário e pergunte se deve apagar; encerre a resposta com essa pergunta;
            3) somente se o usuário responder que sim em uma NOVA mensagem, chame de novo com confirmed=true.
            Nunca use confirmed=true no mesmo turno em que fez a pergunta.""")
    public DeleteResult deleteTransaction(
            @ToolParam(description = "Id da transação a excluir (obtido em listTransactions)")
            Long id,
            @ToolParam(description = "false para solicitar a exclusão; true somente após o usuário confirmar")
            Boolean confirmed,
            ToolContext toolContext) {

        String conversationId = conversationId(toolContext);
        TransactionView view = TransactionView.from(service.findById(id));

        if (Boolean.TRUE.equals(confirmed) && pendingDeletions.consume(conversationId, id)) {
            service.delete(id);
            return new DeleteResult("DELETED", "Transação excluída com sucesso.", view);
        }

        pendingDeletions.register(conversationId, id);
        return new DeleteResult("CONFIRMATION_REQUIRED",
                "Nada foi excluído. Descreva esta transação ao usuário, pergunte se ele confirma a "
                        + "exclusão e encerre a resposta. Só chame novamente com confirmed=true depois "
                        + "que ele confirmar em uma nova mensagem.", view);
    }

    /** Resultado de listTransactions; o contador evita que o modelo tenha de contar itens. */
    public record TransactionList(int returned, List<TransactionView> transactions) {
    }

    /** Resultado de deleteTransaction: DELETED ou CONFIRMATION_REQUIRED. */
    public record DeleteResult(String status, String message, TransactionView transaction) {
    }

    static String conversationId(ToolContext toolContext) {
        if (toolContext != null && toolContext.getContext().get(CONVERSATION_KEY) instanceof String id) {
            return id;
        }
        return AssistantService.DEFAULT_CONVERSATION;
    }

    static LocalDate parseDate(String value) {
        if (value == null || value.isBlank()) {
            return null;
        }
        try {
            return LocalDate.parse(value.trim());
        } catch (DateTimeParseException e) {
            throw new IllegalArgumentException(
                    "Data inválida '" + value + "'. Use o formato yyyy-MM-dd, por exemplo 2026-11-27.");
        }
    }
}
