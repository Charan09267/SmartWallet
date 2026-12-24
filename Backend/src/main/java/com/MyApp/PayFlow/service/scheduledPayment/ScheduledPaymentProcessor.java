
package com.MyApp.PayFlow.service.scheduledPayment;

import com.MyApp.PayFlow.entity.ScheduledPaymentEntity;
import com.MyApp.PayFlow.entity.ScheduledPaymentExecutionEntity;
import com.MyApp.PayFlow.entity.TransactionEntity;
import com.MyApp.PayFlow.entity.WalletEntity;
import com.MyApp.PayFlow.entity.enums.*;
import com.MyApp.PayFlow.events.ExecutionClaim;
import com.MyApp.PayFlow.repo.ScheduledPaymentExecutionRepository;
import com.MyApp.PayFlow.repo.ScheduledPaymentRepository;
import com.MyApp.PayFlow.repo.TransactionRepo;
import com.MyApp.PayFlow.repo.WalletRepo;
import com.MyApp.PayFlow.service.TransactionStatusHistoryService;
import jakarta.persistence.EntityNotFoundException;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.*;
import java.util.stream.Stream;

@Service
@RequiredArgsConstructor
@Slf4j
public class ScheduledPaymentProcessor {

    private final ScheduledPaymentExecutionRepository executionRepository;
    private final WalletRepo walletRepository;
    private final TransactionRepo transactionRepository;
    private final TransactionStatusHistoryService historyService;

    private static final int MAX_RETRIES = 3;


    @Transactional
    public void processClaim(ExecutionClaim claim) {

        // 1. Lock the execution record.
        ScheduledPaymentExecutionEntity execution =
                executionRepository.findByIdForUpdate(claim.executionId())
                        .orElse(null);

        if (execution == null) {
            return;
        }

        // 2. Validate ownership.
        if (execution.getStatus() != ExecutionStatus.PROCESSING
                || !Objects.equals(
                execution.getClaimToken(),
                claim.claimToken()
        )
                || execution.getLockedUntil() == null
                || !execution.getLockedUntil().isAfter(Instant.now())) {

            log.warn(
                    "Ignoring stale claim for execution {}",
                    claim.executionId()
            );
            return;
        }

        ScheduledPaymentEntity payment = execution.getScheduledPayment();

        if (payment.getStatus() != ScheduledPaymentStatus.ACTIVE) {
            execution.setStatus(ExecutionStatus.CANCELLED);
            execution.setClaimToken(null);
            execution.setLockedUntil(null);
            return;
        }

        // 3. Lock wallets in a consistent order.
        UUID senderWalletId = payment.getSenderWallet().getId();
        UUID receiverWalletId = payment.getReceiverWallet().getId();

        if (senderWalletId.equals(receiverWalletId)) {
            throw new IllegalStateException(
                    "Sender and receiver cannot use the same wallet"
            );
        }

        List<UUID> walletIds = Stream.of(
                        senderWalletId,
                        receiverWalletId
                )
                .sorted()
                .toList();

        Map<UUID, WalletEntity> lockedWallets = new HashMap<>();

        for (UUID walletId : walletIds) {
            WalletEntity wallet = walletRepository
                    .findByIdForUpdate(walletId)
                    .orElseThrow(() -> new IllegalStateException(
                            "Wallet not found: " + walletId
                    ));

            lockedWallets.put(walletId, wallet);
        }

        WalletEntity senderWallet = lockedWallets.get(senderWalletId);
        WalletEntity receiverWallet = lockedWallets.get(receiverWalletId);

        // 4. Validate balance.
        BigDecimal amount = payment.getAmount();

        if (senderWallet.getBalance().compareTo(amount) < 0) {

            execution.setStatus(ExecutionStatus.FAILED);
            execution.setLastError("Insufficient wallet balance");
            execution.setCompletedAt(Instant.now());
            execution.setClaimToken(null);
            execution.setLockedUntil(null);

            // A failed recurring occurrence must not disable its schedule.
            if (payment.getScheduleType() == ScheduleType.ONE_TIME) {
                payment.setStatus(ScheduledPaymentStatus.FAILED);
            }

            return;
        }

        // 5. Update wallet balances.
        senderWallet.setBalance(
                senderWallet.getBalance().subtract(amount)
        );

        receiverWallet.setBalance(
                receiverWallet.getBalance().add(amount)
        );

        // 6. Create financial transaction records.
        TransactionEntity debit = createTransaction(
                payment,
                senderWallet,
                TransactionType.DEBIT,
                amount,
                execution.getId()
        );

        TransactionEntity credit = createTransaction(
                payment,
                receiverWallet,
                TransactionType.CREDIT,
                amount,
                execution.getId()
        );

        transactionRepository.saveAll(List.of(debit, credit));

        historyService.recordStatusChange(
                debit,
                TransactionSource.SCHEDULED_PAYMENT,
                null,
                TransactionStatus.COMPLETED,
                TransactionStatusEventType.CREATED,
                "Scheduled payment debit transaction created"
        );

        historyService.recordStatusChange(
                credit,
                TransactionSource.SCHEDULED_PAYMENT,
                null,
                TransactionStatus.COMPLETED,
                TransactionStatusEventType.CREATED,
                "Scheduled payment credit transaction created"
        );

        // 7. Complete execution.
        Instant completedAt = Instant.now();

        execution.setStatus(ExecutionStatus.COMPLETED);
        execution.setCompletedAt(completedAt);
        execution.setLastError(null);
        execution.setClaimToken(null);
        execution.setLockedUntil(null);

        payment.setLastExecuted(completedAt);

        if (payment.getScheduleType() == ScheduleType.ONE_TIME) {
            payment.setStatus(ScheduledPaymentStatus.COMPLETED);
        }

        log.info(
                "Successfully processed scheduled payment execution {}",
                execution.getId()
        );
    }

    private TransactionEntity createTransaction(
            ScheduledPaymentEntity payment,
            WalletEntity wallet,
            TransactionType type,
            BigDecimal amount,
            UUID executionId
    ) {
        return TransactionEntity.builder()
                .user(wallet.getUser())
                .wallet(wallet)
                .type(type)
                .amount(amount)
                .status(TransactionStatus.COMPLETED)
                .referenceType("SCHEDULED_PAYMENT_EXECUTION")
                .referenceId(executionId)
                .build();
    }


    @Transactional(propagation = Propagation.REQUIRES_NEW)
    public void recordFailure(ExecutionClaim claim, Exception exception) {

        ScheduledPaymentExecutionEntity execution =
                executionRepository.findByIdForUpdate(claim.executionId())
                        .orElse(null);

        if (execution == null
                || execution.getStatus() != ExecutionStatus.PROCESSING
                || !Objects.equals(
                execution.getClaimToken(),
                claim.claimToken()
        )) {
            return;
        }

        int retries = execution.getRetryCount() + 1;
        execution.setRetryCount(retries);

        String error = exception.getMessage();

        if (error == null || error.isBlank()) {
            error = exception.getClass().getSimpleName();
        }

        execution.setLastError(
                error.substring(0, Math.min(error.length(), 1000))
        );

        execution.setClaimToken(null);
        execution.setLockedUntil(null);

        if (retries >= MAX_RETRIES) {

            execution.setStatus(ExecutionStatus.FAILED);
            execution.setCompletedAt(Instant.now());

            ScheduledPaymentEntity payment = execution.getScheduledPayment();

            if (payment.getScheduleType() == ScheduleType.ONE_TIME) {
                payment.setStatus(ScheduledPaymentStatus.FAILED);
            }

            log.error(
                    "Execution {} permanently failed after {} attempts",
                    execution.getId(),
                    retries
            );

        } else {

            execution.setStatus(ExecutionStatus.PENDING);

            long retryDelaySeconds = 30L * (1L << (retries - 1));

            execution.setNextAttemptAt(
                    Instant.now().plusSeconds(retryDelaySeconds)
            );

            log.warn(
                    "Execution {} failed. Retry {}/{} scheduled after {} seconds",
                    execution.getId(),
                    retries,
                    MAX_RETRIES,
                    retryDelaySeconds
            );
        }
    }


}
