package com.voicefinance.ai;

import com.voicefinance.web.ApiException;

import org.springframework.ai.openai.OpenAiAudioSpeechModel;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;

/** Converte a resposta em texto para áudio (MP3) usando o modelo de text-to-speech do Spring AI. */
@Service
public class SpeechService {

    private final OpenAiAudioSpeechModel speechModel;

    public SpeechService(OpenAiAudioSpeechModel speechModel) {
        this.speechModel = speechModel;
    }

    /** Modelo e voz vêm de {@code spring.ai.openai.audio.speech.options.*}. */
    public byte[] speak(String text) {
        byte[] audio = speechModel.call(text);
        if (audio == null || audio.length == 0) {
            throw new ApiException(HttpStatus.BAD_GATEWAY, "Não foi possível gerar o áudio da resposta.");
        }
        return audio;
    }
}
