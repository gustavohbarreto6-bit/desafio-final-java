# 🎙️ Voice Finance API

[![CI](https://github.com/<seu-usuario>/voice-finance-api/actions/workflows/ci.yml/badge.svg)](https://github.com/<seu-usuario>/voice-finance-api/actions/workflows/ci.yml)

API inteligente de finanças pessoais controlada por **voz**. O usuário envia um áudio ("gastei 45 reais no almoço", "quanto gastei esta semana?", "apaga o Uber de hoje"), a API transcreve, a IA interpreta o comando, executa a ação no banco de dados e responde em texto **ou em áudio**.

Construída com **Java 21, Spring Boot 3, Spring AI, ChatClient e Tool Calling**.

---

## Como funciona

```
 Áudio (mp3, wav, m4a...)
        │
        ▼
┌──────────────────────┐   1. POST /api/commands/voice  (ou /voice/audio)
│  CommandController   │      Header opcional: X-Conversation-Id
└─────────┬────────────┘
          ▼
┌──────────────────────┐   2. Speech-to-text (Whisper) via Spring AI
│ TranscriptionService │      "gastei quarenta e cinco reais no almoço"
└─────────┬────────────┘
          ▼
┌──────────────────────┐   3. ChatClient + system prompt (data de hoje)
│   AssistantService   │      + memória de conversa (ChatMemory)
└─────────┬────────────┘      O LLM decide qual ferramenta chamar
          ▼  Tool Calling
┌──────────────────────┐   4. createTransaction · listTransactions ·
│    FinanceTools      │      getFinancialSummary · updateTransaction ·
│  + PendingDeletions  │      deleteTransaction (com confirmação)
└─────────┬────────────┘
          ▼
┌──────────────────────┐   Regras de negócio + persistência (JPA)
│ TransactionService   │──────────────▶  H2 (arquivo local)
└─────────┬────────────┘
          ▼  resultado da tool volta ao LLM
   5. Resposta final em português ──▶ texto (JSON)  ou  áudio MP3 (TTS)
```

**Pontos-chave do desenho**

- **Tool Calling de verdade:** o LLM não escreve SQL nem inventa números. Ele só escolhe uma das ferramentas e preenche os argumentos; o código Java valida e executa.
- **Uma única porta de entrada para os dados:** tanto as tools quanto a API REST passam por `TransactionService`, então as validações valem para os dois caminhos.
- **Memória de conversa:** cada conversa (`X-Conversation-Id`) mantém as últimas 20 mensagens. Dá para dizer "gastei no mercado" → *"Qual foi o valor?"* → "cinquenta reais".
- **Exclusão segura, garantida pelo código e não só pelo prompt:** apagar exige duas etapas. A tool primeiro só *registra* o pedido e devolve os detalhes; o modelo pergunta ao usuário; só num **turno posterior** a confirmação é aceita (`PendingDeletions`). Mesmo que o modelo tente confirmar sozinho no mesmo turno, nada é apagado.
- **Datas relativas resolvidas pelo modelo, validadas pelo código:** o system prompt informa a data de hoje (fuso `America/Sao_Paulo`); o modelo converte "ontem" em `2026-11-26`. Se mandar um formato inválido, a mensagem de erro volta para ele e ele corrige a chamada.
- **Resposta pensada para ser falada:** texto curto, sem markdown, pronto para o text-to-speech.

## Tecnologias

| Camada | Tecnologia |
|---|---|
| Linguagem / framework | Java 21, Spring Boot 3.5 |
| IA | Spring AI 1.0 (`ChatClient`, `@Tool`, `ToolContext`, `ChatMemory`, transcrição e TTS) |
| Modelos | `whisper-1` (transcrição), `gpt-4o-mini` (interpretação), `tts-1` (voz); todos configuráveis |
| Persistência | Spring Data JPA + H2 (arquivo local) |
| API | Spring Web, Bean Validation, erros em RFC 7807 (`ProblemDetail`) |
| Testes | JUnit 5, AssertJ, Mockito, `@DataJpaTest`, `@WebMvcTest` + suíte de avaliação do LLM |
| Entrega | Dockerfile multi-stage, docker-compose, GitHub Actions |

## Como executar

### Pré-requisitos

- Uma chave de API da OpenAI ([platform.openai.com/api-keys](https://platform.openai.com/api-keys))
- **Local:** JDK 21+ e Maven 3.9+ **ou** **Docker** (e Docker Compose)

### Opção A: Maven

```bash
git clone <url-do-seu-repositorio>
cd voice-finance-api

export OPENAI_API_KEY=sk-sua-chave-aqui     # Windows (PowerShell): $env:OPENAI_API_KEY="sk-..."
mvn spring-boot:run
```

### Opção B: Docker

```bash
export OPENAI_API_KEY=sk-sua-chave-aqui
docker compose up --build
```

A API sobe em `http://localhost:8080`. Os dados ficam em `./data/` (Maven) ou no volume `voicefinance-data` (Docker).
Console do banco (opcional, Maven): `http://localhost:8080/h2-console` — JDBC URL `jdbc:h2:file:./data/voicefinance`, usuário `sa`, senha vazia.

## Testes

```bash
mvn test                 # rápido, sem chave de API: unitários, JPA e controllers com a IA mockada
mvn test -Pllm-eval      # avaliação do LLM de verdade (exige OPENAI_API_KEY; consome tokens)
```

**Suíte padrão.** Serviços e tools contra H2 em memória, controllers com a IA mockada, e testes específicos da trava de exclusão (não dá para apagar sem confirmação em turno posterior, nem confirmar pela conversa ou id errados).

**Suíte `llm-eval`.** Frases reais passam pelo pipeline completo e o teste confere o **efeito no banco**: "Paguei 120 reais de Uber ontem" gera uma despesa de 120,00 com data de ontem; "Gastei no mercado" (sem valor) não grava nada e a IA pergunta; "Apaga o Uber" só apaga depois do "sim"; pedidos fora do tema não geram transação. É a forma de medir se uma mudança no prompt ou no modelo melhorou ou piorou o comportamento. Por ser um LLM, um caso pode oscilar entre execuções; rode de novo antes de concluir que algo quebrou.

## Usando a API

### 1. Comando de voz → texto

```bash
curl -X POST http://localhost:8080/api/commands/voice \
  -H "X-Conversation-Id: minha-sessao" \
  -F "audio=@comando.mp3"
```

Formatos aceitos: `flac, m4a, mp3, mp4, mpeg, mpga, oga, ogg, wav, webm` (até 10MB).

```json
{
  "conversationId": "minha-sessao",
  "transcription": "Gastei quarenta e cinco reais no almoço hoje.",
  "answer": "Pronto! Registrei uma despesa de R$ 45,00 em alimentação."
}
```

### 2. Comando de voz → resposta em áudio

```bash
curl -X POST http://localhost:8080/api/commands/voice/audio \
  -F "audio=@comando.mp3" -o resposta.mp3 -D -
```

O corpo é um MP3 com a resposta falada. O texto reconhecido e a resposta seguem nos headers `X-Transcription` e `X-Answer`, **codificados como URL (UTF-8)**, porque headers HTTP não carregam acentos de forma confiável.

### 3. Comando em texto (mesmo pipeline, sem áudio)

```bash
curl -X POST http://localhost:8080/api/commands/text \
  -H "Content-Type: application/json" \
  -H "X-Conversation-Id: minha-sessao" \
  -d '{"text": "Recebi 3000 reais de salário"}'
```

### 4. Conversas

Sem o header `X-Conversation-Id`, tudo cai na conversa `default`. Use ids diferentes por usuário/sessão (1 a 64 caracteres: letras, números, `-`, `_`). Para esquecer o histórico:

```bash
curl -X DELETE http://localhost:8080/api/commands/conversations/minha-sessao
```

### 5. Consulta direta ao banco (sem IA)

```bash
curl "http://localhost:8080/api/transactions?type=EXPENSE&from=2026-11-01&to=2026-11-30"
curl "http://localhost:8080/api/transactions/summary"
```

### Exemplos de comandos

| Você diz | O que acontece |
|---|---|
| "Gastei 45 reais no almoço" | `createTransaction(EXPENSE, 45.00, "Almoço", "alimentação", hoje)` |
| "Paguei 120 de Uber ontem" | `createTransaction(EXPENSE, 120, "Uber", "transporte", ontem)` |
| "Recebi 3 mil de salário" | `createTransaction(INCOME, 3000, "Salário", "salário", hoje)` |
| "O que eu gastei ontem?" | `listTransactions(EXPENSE, ontem, ontem)` |
| "Qual é o meu saldo?" | `getFinancialSummary()` |
| "Quanto gastei com transporte este mês?" | `getFinancialSummary(início do mês, hoje)` |
| "Corrige o Uber de hoje, foram 55" | `listTransactions` → `updateTransaction(id, amount=55)` |
| "Apaga o Uber de hoje" | `deleteTransaction(id, false)` → IA pergunta → "sim" → `deleteTransaction(id, true)` |
| "Gastei no mercado" (sem valor) | A IA **pergunta o valor**; a resposta seguinte completa o pedido |
| "Dois e cinquenta no café" | Valor ambíguo (2,50 ou 250?): a IA confirma antes de gravar |

### Erros

Todos os erros seguem o formato `application/problem+json`:

| Status | Quando |
|---|---|
| 400 | Áudio vazio, parte `audio` ausente, texto em branco, id de conversa inválido, parâmetros inválidos |
| 413 | Áudio acima de 10MB |
| 415 | Extensão de áudio não suportada |
| 422 | Áudio sem fala reconhecível |
| 502 | Falha no provedor de IA (chave inválida, indisponibilidade) |

## Estrutura do projeto

```
src/main/java/com/voicefinance
├── VoiceFinanceApplication.java
├── ai/
│   ├── AssistantService.java      # ChatClient + system prompt + memória + tools
│   ├── FinanceTools.java          # @Tool: criar, listar, resumir, alterar, excluir
│   ├── PendingDeletions.java      # trava de confirmação para exclusões
│   ├── TranscriptionService.java  # áudio → texto (Whisper)
│   └── SpeechService.java         # texto → áudio (TTS)
├── config/                        # Clock injetável, ChatMemory
├── domain/                        # FinancialTransaction, TransactionType
├── repository/                    # Spring Data JPA + Specifications
├── service/                       # TransactionService (regras de negócio), DTOs
└── web/                           # Controllers, DTOs, tratamento de erros
src/test/java/com/voicefinance
├── ai/ service/ web/              # testes rápidos, sem chave de API
└── eval/LlmEvaluationTest.java    # avaliação do LLM (perfil llm-eval)
Dockerfile · docker-compose.yml · .github/workflows/ci.yml
```

## Decisões e limitações conhecidas

- **Sem autenticação:** é um desafio técnico. O `X-Conversation-Id` separa a *memória* de conversas, mas **não** os dados: todas as transações pertencem a um único usuário lógico.
- **Memória em RAM:** reiniciar a aplicação zera as conversas (e as exclusões pendentes). Para persistir, troque o repositório do `ChatMemory` por JDBC.
- **Categorias livres:** o prompt sugere uma lista, mas o modelo pode criar outras. Tudo é normalizado em minúsculas.
- **Agregações em memória:** o resumo carrega as transações do período e soma em Java. Simples e correto para o escopo; para volumes grandes, trocar por `SUM ... GROUP BY`.
- **Dependência de provedor:** transcrição, chat e voz usam OpenAI. Como o código usa as abstrações do Spring AI, trocar o provedor de chat é principalmente uma mudança de starter e propriedades.
- **Chamadas à IA sem retry/timeout customizados:** falhas viram `502`.

## Melhorias futuras

- 🔐 Autenticação (JWT) e transações por usuário
- 🏷️ Categorias controladas (tabela) e orçamentos mensais com alertas ("você já gastou 80% do orçamento de lazer")
- 🔁 Transações recorrentes e parceladas; múltiplas contas e moedas
- 🔂 Idempotência (header) para não duplicar uma transação se o cliente reenviar o mesmo áudio
- 🐘 PostgreSQL + Flyway; agregações no banco; ChatMemory persistente
- 📊 Observabilidade: métricas de tokens/latência/custo por comando (Micrometer) e logs estruturados
- ♻️ Retry e timeout com Resilience4j; rate limiting no endpoint de áudio
- 🛡️ Validação do conteúdo real do arquivo de áudio (não só da extensão)
- 📤 Exportação CSV e relatórios mensais
- 🔌 Modelos locais (Ollama / Whisper local) para não enviar dados financeiros a terceiros

## Publicando no GitHub

```bash
git init
git add .
git commit -m "feat: API de finanças por voz com Spring AI"
git branch -M main
git remote add origin https://github.com/<seu-usuario>/voice-finance-api.git
git push -u origin main
```

Depois do primeiro push, troque `<seu-usuario>` no badge do topo deste README.

> ⚠️ Nunca faça commit da sua chave: o `.gitignore` já ignora `.env` e `data/`, e a chave é lida apenas da variável de ambiente `OPENAI_API_KEY`.
