package com.mockwallet.webhook.service;

import com.mockwallet.infrastructure.exception.BusinessException;
import com.mockwallet.infrastructure.exception.ErrorCode;

/** 400 WEBHOOK_URL_REJECTED. The detail says why, without echoing resolved IP addresses. */
public class WebhookUrlRejectedException extends BusinessException {

    public WebhookUrlRejectedException(String detail) {
        super(ErrorCode.WEBHOOK_URL_REJECTED, detail);
    }
}
