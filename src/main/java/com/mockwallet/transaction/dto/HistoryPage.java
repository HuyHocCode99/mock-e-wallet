package com.mockwallet.transaction.dto;

import java.util.List;

/** nextCursor is opaque: pass it back unchanged as ?cursor= to get the next (older) page. */
public record HistoryPage(List<HistoryItem> items, String nextCursor, boolean hasMore) {
}
