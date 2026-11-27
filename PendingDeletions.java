package com.voicefinance.ai;

import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;

import org.springframework.stereotype.Component;

/**
 * Guarda de segurança para exclusões: o modelo só consegue apagar uma transação depois que o
 * usuário teve a chance de confirmar.
 *
 * <p>Fluxo: (1) a tool registra a exclusão como pendente; (2) quando o turno atual termina e a
 * pergunta de confirmação foi entregue ao usuário, a exclusão é "armada"; (3) somente num turno
 * posterior a tool consegue consumir a exclusão armada. Assim, mesmo que o LLM chame a tool duas
 * vezes seguidas no mesmo turno com {@code confirmed=true}, nada é apagado sem o "sim" do usuário.
 */
@Component
public class PendingDeletions {

    private record Pending(long transactionId, boolean armed) {
    }

    private final Map<String, Pending> pending = new ConcurrentHashMap<>();

    /** Registra (ou substitui) a exclusão pendente da conversa, ainda não confirmável. */
    public void register(String conversationId, long transactionId) {
        pending.put(conversationId, new Pending(transactionId, false));
    }

    /** Chamado ao fim de cada turno: torna confirmável o que foi registrado nele. */
    public void armAll(String conversationId) {
        pending.computeIfPresent(conversationId, (k, p) -> new Pending(p.transactionId(), true));
    }

    /** @return true (e remove) apenas se havia exclusão armada para esse id nessa conversa. */
    public boolean consume(String conversationId, long transactionId) {
        Pending p = pending.get(conversationId);
        if (p != null && p.armed() && p.transactionId() == transactionId) {
            return pending.remove(conversationId, p);
        }
        return false;
    }

    public void clear(String conversationId) {
        pending.remove(conversationId);
    }
}
