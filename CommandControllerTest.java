package com.voicefinance.web;

import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.multipart;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.voicefinance.ai.AssistantService;
import com.voicefinance.ai.SpeechService;
import com.voicefinance.ai.TranscriptionService;

import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.WebMvcTest;
import org.springframework.http.MediaType;
import org.springframework.mock.web.MockMultipartFile;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MockMvc;

@WebMvcTest(CommandController.class)
class CommandControllerTest {

    @Autowired
    MockMvc mvc;

    @MockitoBean
    TranscriptionService transcriptionService;

    @MockitoBean
    AssistantService assistantService;

    @MockitoBean
    SpeechService speechService;

    @Test
    void voiceRunsFullPipeline() throws Exception {
        when(transcriptionService.transcribe(any(), eq("comando.mp3")))
                .thenReturn("gastei quarenta e cinco reais no almoço");
        when(assistantService.process("gastei quarenta e cinco reais no almoço", "default"))
                .thenReturn("Pronto! Registrei R$ 45,00 em alimentação.");

        mvc.perform(multipart("/api/commands/voice")
                        .file(new MockMultipartFile("audio", "comando.mp3", "audio/mpeg", new byte[]{1, 2, 3})))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.conversationId").value("default"))
                .andExpect(jsonPath("$.transcription").value("gastei quarenta e cinco reais no almoço"))
                .andExpect(jsonPath("$.answer").value("Pronto! Registrei R$ 45,00 em alimentação."));
    }

    @Test
    void voicePassesConversationHeaderToAssistant() throws Exception {
        when(transcriptionService.transcribe(any(), any())).thenReturn("cinquenta reais");
        when(assistantService.process("cinquenta reais", "sessao-42")).thenReturn("Registrado.");

        mvc.perform(multipart("/api/commands/voice")
                        .file(new MockMultipartFile("audio", "a.wav", "audio/wav", new byte[]{1}))
                        .header("X-Conversation-Id", "sessao-42"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.conversationId").value("sessao-42"))
                .andExpect(jsonPath("$.answer").value("Registrado."));
    }

    @Test
    void voiceAudioReturnsMp3WithUrlEncodedTextHeaders() throws Exception {
        byte[] mp3 = {9, 8, 7};
        when(transcriptionService.transcribe(any(), any())).thenReturn("qual meu saldo");
        when(assistantService.process("qual meu saldo", "default")).thenReturn("Seu saldo é R$ 10,00.");
        when(speechService.speak("Seu saldo é R$ 10,00.")).thenReturn(mp3);

        mvc.perform(multipart("/api/commands/voice/audio")
                        .file(new MockMultipartFile("audio", "a.mp3", "audio/mpeg", new byte[]{1})))
                .andExpect(status().isOk())
                .andExpect(content().contentType("audio/mpeg"))
                .andExpect(content().bytes(mp3))
                .andExpect(header().string("X-Conversation-Id", "default"))
                .andExpect(header().string("X-Transcription", "qual+meu+saldo"))
                .andExpect(header().string("X-Answer", "Seu+saldo+%C3%A9+R%24+10%2C00."));
    }

    @Test
    void voiceRejectsEmptyFile() throws Exception {
        mvc.perform(multipart("/api/commands/voice")
                        .file(new MockMultipartFile("audio", "comando.mp3", "audio/mpeg", new byte[0])))
                .andExpect(status().isBadRequest());

        verify(transcriptionService, never()).transcribe(any(), any());
    }

    @Test
    void voiceRejectsUnsupportedFormat() throws Exception {
        mvc.perform(multipart("/api/commands/voice")
                        .file(new MockMultipartFile("audio", "virus.exe", "application/octet-stream", new byte[]{1})))
                .andExpect(status().isUnsupportedMediaType());

        verify(transcriptionService, never()).transcribe(any(), any());
    }

    @Test
    void voiceRequiresAudioPart() throws Exception {
        mvc.perform(multipart("/api/commands/voice"))
                .andExpect(status().isBadRequest());
    }

    @Test
    void textRunsPipelineWithoutTranscription() throws Exception {
        when(assistantService.process("qual meu saldo?", "default")).thenReturn("Seu saldo é R$ 100,00.");

        mvc.perform(post("/api/commands/text")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"text\": \"  qual meu saldo?  \"}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.transcription").value("qual meu saldo?"))
                .andExpect(jsonPath("$.answer").value("Seu saldo é R$ 100,00."));

        verify(transcriptionService, never()).transcribe(any(), any());
    }

    @Test
    void textRejectsBlankCommand() throws Exception {
        mvc.perform(post("/api/commands/text")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"text\": \"   \"}"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.detail").value("text: o comando não pode ser vazio"));
    }

    @Test
    void invalidConversationIdIsRejected() throws Exception {
        mvc.perform(post("/api/commands/text")
                        .contentType(MediaType.APPLICATION_JSON)
                        .header("X-Conversation-Id", "../etc/passwd")
                        .content("{\"text\": \"oi\"}"))
                .andExpect(status().isBadRequest());

        verify(assistantService, never()).process(any(), any());
    }

    @Test
    void deleteConversationResetsMemory() throws Exception {
        mvc.perform(delete("/api/commands/conversations/sessao-42"))
                .andExpect(status().isNoContent());

        verify(assistantService).resetConversation("sessao-42");
    }

    @Test
    void aiFailureBecomesBadGateway() throws Exception {
        when(assistantService.process(any(), any())).thenThrow(new RuntimeException("401 invalid api key"));

        mvc.perform(post("/api/commands/text")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"text\": \"oi\"}"))
                .andExpect(status().isBadGateway());
    }
}
