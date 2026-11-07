package com.mockwallet.wallet.service;

import com.mockwallet.wallet.dto.WalletView;
import com.mockwallet.wallet.entity.Wallet;
import com.mockwallet.wallet.entity.WalletType;
import com.mockwallet.wallet.exception.WalletNotFoundException;
import com.mockwallet.wallet.repository.WalletRepository;
import jakarta.annotation.PostConstruct;
import jakarta.persistence.EntityManager;
import jakarta.persistence.LockModeType;
import jakarta.persistence.PersistenceContext;
import lombok.RequiredArgsConstructor;
import org.hibernate.engine.spi.SharedSessionContractImplementor;
import org.springframework.dao.DataAccessException;
import org.springframework.orm.jpa.EntityManagerFactoryUtils;
import org.hibernate.persister.entity.EntityPersister;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

import java.math.BigDecimal;
import java.util.*;

@Service
@RequiredArgsConstructor
@Transactional(propagation = Propagation.MANDATORY)
class WalletServiceImpl implements WalletService {

    /**
     * Global lock order. Comparing the string form matches PostgreSQL's uuid ordering
     * (byte order), unlike UUID.compareTo which compares signed longs. Using the same
     * order as "ORDER BY id" in SQL keeps any future SQL-side locking deadlock-free too.
     */
    static final Comparator<UUID> LOCK_ORDER = Comparator.comparing(UUID::toString);

    private final WalletRepository walletRepository;

    @PersistenceContext
    private EntityManager entityManager;

    /** SYSTEM wallet ids by code, loaded once at startup (ids never change; balances do). */
    private Map<String, UUID> systemWalletIds = Map.of();

    /** Fail fast: without the seeded system wallets no cash operation can be booked. */
    @PostConstruct
    void loadSystemWalletIds() {
        Map<String, UUID> ids = new HashMap<>();
        for (String code : List.of(SYSTEM_CASH, SYSTEM_FEE)) {
            ids.put(code, walletRepository.findIdBySystemCode(code)
                    .orElseThrow(() -> new IllegalStateException("System wallet missing: " + code)));
        }
        systemWalletIds = Map.copyOf(ids);
    }

    @Override
    public UUID getSystemWalletId(String systemCode) {
        UUID id = systemWalletIds.get(systemCode);
        if (id == null) {
            throw new WalletNotFoundException("Unknown system wallet: " + systemCode);
        }
        return id;
    }

    @Override
    public UUID createWallet(UUID userId, String currency) {
        return walletRepository.save(Wallet.builder()
                .userId(userId)
                .walletType(WalletType.USER)
                .currency(currency)
                .build()).getId();
    }

    /** Overrides the class-level MANDATORY: a read can start its own read-only transaction. */
    @Override
    @Transactional(readOnly = true)
    public WalletView getWalletView(UUID userId, String currency) {
        Wallet w = walletRepository.findByUserIdAndCurrency(userId, currency)
                .orElseThrow(() -> new WalletNotFoundException("No %s wallet for user %s".formatted(currency, userId)));
        return new WalletView(w.getId(), w.getCurrency(), w.getBalance(), w.getStatus().name(), w.getUpdatedAt());
    }

    @Override
    @Transactional(readOnly = true)
    public Optional<WalletView> findWalletView(UUID userId, String currency) {
        return walletRepository.findByUserIdAndCurrency(userId, currency)
                .map(w -> new WalletView(w.getId(), w.getCurrency(), w.getBalance(), w.getStatus().name(), w.getUpdatedAt()));
    }

    @Override
    public UUID getWalletId(UUID userId, String currency) {
        return walletRepository.findIdByUserIdAndCurrency(userId, currency)
                .orElseThrow(() -> new WalletNotFoundException(
                        "No %s wallet for user %s".formatted(currency, userId)));
    }

    @Override
    public Map<UUID, WalletSnapshot> lockInOrder(Collection<UUID> walletIds) {
        List<UUID> ordered = walletIds.stream().distinct().sorted(LOCK_ORDER).toList();
        Map<UUID, WalletSnapshot> result = new LinkedHashMap<>();
        for (UUID id : ordered) {
            Wallet w = lockFresh(id);
            result.put(id, new WalletSnapshot(w.getId(), w.getUserId(), w.getCurrency(),
                    w.getStatus(), w.getBalance()));
        }
        return result;
    }

    /**
     * Locks the row and returns its NEWEST state (Task 20, F5).
     * <ul>
     *   <li>Normal case (wallet not loaded yet in this transaction): one "SELECT ... FOR UPDATE".</li>
     *   <li>Wallet already loaded earlier, unlocked: a lock query would keep Hibernate's in-memory
     *       copy (or fail on the @Version check if the row changed meanwhile). refresh(PESSIMISTIC_WRITE)
     *       instead locks AND reloads in one statement. Pending changes on that copy would be
     *       discarded, which is fine: a wallet is never modified before it is locked (requireLocked).</li>
     * </ul>
     */
    private Wallet lockFresh(UUID id) {
        Object managed = managedWallet(id);
        if (managed == null) {
            return walletRepository.findByIdForUpdate(id)
                    .orElseThrow(() -> new WalletNotFoundException("Wallet not found: " + id));
        }
        try {
            entityManager.refresh(managed, LockModeType.PESSIMISTIC_WRITE);
        } catch (RuntimeException e) {
            // Same translation the repository gets: lock timeout -> PessimisticLockingFailureException (409).
            DataAccessException translated = EntityManagerFactoryUtils.convertJpaAccessExceptionIfPossible(e);
            throw translated != null ? translated : e;
        }
        return (Wallet) managed;
    }

    /** The Wallet instance already in the persistence context, or null. Hibernate SPI, no SQL. */
    private Object managedWallet(UUID walletId) {
        SharedSessionContractImplementor session = entityManager.unwrap(SharedSessionContractImplementor.class);
        EntityPersister persister = session.getFactory().getMappingMetamodel().getEntityDescriptor(Wallet.class);
        return session.getPersistenceContextInternal().getEntity(session.generateEntityKey(walletId, persister));
    }

    @Override
    public BigDecimal debit(UUID walletId, BigDecimal amount) {
        Wallet w = requireLocked(walletId);
        w.debit(amount);
        return w.getBalance();
    }

    @Override
    public BigDecimal credit(UUID walletId, BigDecimal amount) {
        Wallet w = requireLocked(walletId);
        w.credit(amount);
        return w.getBalance();
    }

    /**
     * Returns the managed Wallet from the persistence context and refuses to continue
     * unless it was loaded with PESSIMISTIC_WRITE in this transaction.
     */
    private Wallet requireLocked(UUID walletId) {
        Wallet w = entityManager.find(Wallet.class, walletId);
        if (w == null) {
            throw new WalletNotFoundException("Wallet not found: " + walletId);
        }
        if (entityManager.getLockMode(w) != LockModeType.PESSIMISTIC_WRITE) {
            throw new IllegalStateException("Wallet " + walletId + " must be locked with lockInOrder() first");
        }
        return w;
    }
}
