package com.mockwallet.webhook.dto;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;

public record CreateWebhookRequest(@NotBlank @Size(max = 2048) String url) {
}
