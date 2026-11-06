package com.mockwallet.infrastructure.idempotency;

import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import java.time.Duration;
import java.util.Optional;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.*;

@ExtendWith(MockitoExtension.class)
class IdempotencyServiceImplTest {

    @Mock IdempotencyKeyRepository repository;

    /**
     * Race with the cleanup job: our INSERT hit an expired key (0 rows), the job deleted it,
     * our SELECT finds nothing. One retry of the INSERT must claim the key instead of a 500.
     */
    @Test
    void keyDeletedByCleanupBetweenInsertAndSelectIsClaimedAsNew() {
        UUID user = UUID.randomUUID();
        String hash = "b".repeat(64);
        when(repository.insertIfAbsent(user, "k", hash, 86_400L)).thenReturn(0, 1);
        when(repository.findByUserIdAndIdempotencyKey(user, "k")).thenReturn(Optional.empty());

        Optional<StoredResponse> result = new IdempotencyServiceImpl(repository, new ObjectMapper(), Duration.ofHours(24)).claim(user, "k", hash);

        assertThat(result).isEmpty(); // proceed as a fresh request
        verify(repository, times(2)).insertIfAbsent(user, "k", hash, 86_400L);
    }
}
