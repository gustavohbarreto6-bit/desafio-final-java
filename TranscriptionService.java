package com.voicefinance.ai;

import com.voicefinance.web.ApiException;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.ai.audio.transcription.AudioTranscriptionPrompt;
import org.springframework.ai.audio.transcription.AudioTranscriptionResponse;
import org.springframework.ai.openai.OpenAiAudioTranscriptionModel;
import org.springframework.ai.openai.OpenAiAudioTranscriptionOptions;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.core.io.ByteArrayResource;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;

/** Converte áudio em texto usando o modelo de transcrição (Whisper) do Spring AI. */
@Service
public class TranscriptionService {

    private static final Logger log = LoggerFactory.getLogger(TranscriptionService.class);

    private final OpenAiAudioTranscriptionModel transcriptionModel;
    private final String language;

    public TranscriptionService(OpenAiAudioTranscriptionModel transcriptionModel,
                                @Value("${app.transcription.language:pt}") String language) {
        this.transcriptionModel = transcriptionModel;
        this.language = language;
    }

    /**
     * @param audio    bytes do arquivo de áudio
     * @param filename nome com extensão (a API da OpenAI usa a extensão para identificar o formato)
     */
    public String transcribe(byte[] audio, String filename) {
        var resource = new ByteArrayResource(audio) {
            @Override
            public String getFilename() {
                return filename;
            }
        };

        var options = OpenAiAudioTranscriptionOptions.builder()
                .language(language)
                .build();

        AudioTranscriptionResponse response = transcriptionModel.call(
                new AudioTranscriptionPrompt(resource, options));

        String text = response.getResult() == null ? null : response.getResult().getOutput();
        if (text == null || text.isBlank()) {
            throw new ApiException(HttpStatus.UNPROCESSABLE_ENTITY,
                    "Não foi possível entender o áudio. Tente falar novamente com mais clareza.");
        }
        log.info("Áudio transcrito ({} bytes): \"{}\"", audio.length, text);
        return text.trim();
    }
}
