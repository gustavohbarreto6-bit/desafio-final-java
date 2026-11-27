package com.voicefinance.web;

import java.io.IOException;
import java.net.URLEncoder;
import java.nio.charset.StandardCharsets;
import java.util.Locale;
import java.util.Set;
import java.util.TreeSet;
import java.util.regex.Pattern;

import com.voicefinance.ai.AssistantService;
import com.voicefinance.ai.SpeechService;
import com.voicefinance.ai.TranscriptionService;

import jakarta.validation.Valid;

import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.multipart.MultipartFile;

/**
 * Pipeline completo: áudio → texto → IA (tool calling) → resposta (texto ou áudio).
 *
 * <p>O endpoint de texto roda o mesmo pipeline sem a etapa de transcrição, útil para testar a
 * lógica da IA sem gravar áudio. Todos aceitam o header opcional {@code X-Conversation-Id}, que
 * seleciona a memória de conversa usada pela IA.
 */
@RestController
@RequestMapping("/api/commands")
public class CommandController {

    static final String CONVERSATION_HEADER = "X-Conversation-Id";

    /** Formatos aceitos pela API de transcrição da OpenAI. */
    static final Set<String> SUPPORTED_EXTENSIONS =
            Set.of("flac", "m4a", "mp3", "mp4", "mpeg", "mpga", "oga", "ogg", "wav", "webm");

    private static final Pattern CONVERSATION_ID = Pattern.compile("[A-Za-z0-9_-]{1,64}");

    private final TranscriptionService transcriptionService;
    private final AssistantService assistantService;
    private final SpeechService speechService;

    public CommandController(TranscriptionService transcriptionService, AssistantService assistantService,
                             SpeechService speechService) {
        this.transcriptionService = transcriptionService;
        this.assistantService = assistantService;
        this.speechService = speechService;
    }

    /** Áudio in, texto out. */
    @PostMapping(value = "/voice", consumes = MediaType.MULTIPART_FORM_DATA_VALUE)
    public CommandResponse voice(
            @RequestParam("audio") MultipartFile audio,
            @RequestHeader(name = CONVERSATION_HEADER, required = false) String conversationHeader)
            throws IOException {
        return runVoice(audio, resolveConversation(conversationHeader));
    }

    /**
     * Áudio in, áudio out (MP3). O texto reconhecido e a resposta seguem nos headers
     * {@code X-Transcription} e {@code X-Answer}, codificados como URL (UTF-8), pois headers HTTP
     * não carregam acentos de forma confiável.
     */
    @PostMapping(value = "/voice/audio", consumes = MediaType.MULTIPART_FORM_DATA_VALUE)
    public ResponseEntity<byte[]> voiceAudio(
            @RequestParam("audio") MultipartFile audio,
            @RequestHeader(name = CONVERSATION_HEADER, required = false) String conversationHeader)
            throws IOException {
        CommandResponse result = runVoice(audio, resolveConversation(conversationHeader));
        byte[] speech = speechService.speak(result.answer());

        return ResponseEntity.ok()
                .contentType(MediaType.parseMediaType("audio/mpeg"))
                .header(CONVERSATION_HEADER, result.conversationId())
                .header("X-Transcription", encode(result.transcription()))
                .header("X-Answer", encode(result.answer()))
                .body(speech);
    }

    /** Texto in, texto out. */
    @PostMapping(value = "/text", consumes = MediaType.APPLICATION_JSON_VALUE)
    public CommandResponse text(
            @Valid @RequestBody TextCommandRequest request,
            @RequestHeader(name = CONVERSATION_HEADER, required = false) String conversationHeader) {
        String conversationId = resolveConversation(conversationHeader);
        String text = request.text().trim();
        return new CommandResponse(conversationId, text, assistantService.process(text, conversationId));
    }

    /** Apaga a memória da conversa (e qualquer exclusão pendente de confirmação). */
    @DeleteMapping("/conversations/{conversationId}")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    public void resetConversation(@PathVariable String conversationId) {
        assistantService.resetConversation(resolveConversation(conversationId));
    }

    private CommandResponse runVoice(MultipartFile audio, String conversationId) throws IOException {
        if (audio.isEmpty()) {
            throw new ApiException(HttpStatus.BAD_REQUEST, "O arquivo de áudio está vazio.");
        }
        String filename = audio.getOriginalFilename();
        if (!hasSupportedExtension(filename)) {
            throw new ApiException(HttpStatus.UNSUPPORTED_MEDIA_TYPE,
                    "Formato de áudio não suportado. Use um destes: "
                            + String.join(", ", new TreeSet<>(SUPPORTED_EXTENSIONS)) + ".");
        }

        String transcription = transcriptionService.transcribe(audio.getBytes(), filename);
        String answer = assistantService.process(transcription, conversationId);
        return new CommandResponse(conversationId, transcription, answer);
    }

    private static String resolveConversation(String header) {
        if (header == null || header.isBlank()) {
            return AssistantService.DEFAULT_CONVERSATION;
        }
        String id = header.trim();
        if (!CONVERSATION_ID.matcher(id).matches()) {
            throw new ApiException(HttpStatus.BAD_REQUEST,
                    "Id de conversa inválido: use de 1 a 64 caracteres entre letras, números, '-' e '_'.");
        }
        return id;
    }

    private static String encode(String value) {
        return URLEncoder.encode(value, StandardCharsets.UTF_8);
    }

    private static boolean hasSupportedExtension(String filename) {
        if (filename == null) {
            return false;
        }
        int dot = filename.lastIndexOf('.');
        if (dot < 0 || dot == filename.length() - 1) {
            return false;
        }
        return SUPPORTED_EXTENSIONS.contains(filename.substring(dot + 1).toLowerCase(Locale.ROOT));
    }
}
