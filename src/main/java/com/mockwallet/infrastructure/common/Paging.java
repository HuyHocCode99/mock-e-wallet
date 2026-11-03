package com.mockwallet.infrastructure.common;

import com.mockwallet.infrastructure.exception.BusinessException;
import com.mockwallet.infrastructure.exception.ErrorCode;
import org.springframework.data.domain.PageRequest;
import org.springframework.data.domain.Sort;

public final class Paging {

    public static final int MAX_SIZE = 100;

    private Paging() {
    }

    /** page >= 0, 1 <= size <= 100; newest first with id as tie-breaker (stable across pages). */
    public static PageRequest newestFirst(int page, int size, String timeField) {
        if (page < 0 || size < 1 || size > MAX_SIZE) {
            throw new BusinessException(ErrorCode.VALIDATION_ERROR, "page must be >= 0 and size between 1 and " + MAX_SIZE);
        }
        return PageRequest.of(page, size, Sort.by(Sort.Order.desc(timeField), Sort.Order.desc("id")));
    }

    /** Escapes LIKE wildcards so user input "%" or "_" is matched literally (escape char '\\'). */
    public static String likePrefix(String value) {
        return value.replace("\\", "\\\\").replace("%", "\\%").replace("_", "\\_") + "%";
    }
}
