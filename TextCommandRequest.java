package com.voicefinance.web;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;

public record TextCommandRequest(
        @NotBlank(message = "o comando não pode ser vazio")
        @Size(max = 1000, message = "o comando deve ter no máximo 1000 caracteres")
        String text) {
}
