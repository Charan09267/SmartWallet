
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
import com.MyApp.PayFlow.service.TransactionStatusService;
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
    private final TransactionStatusService transactionStatusService;
    private final ScheduledPaymentRepository paymentRepository;

    // Three total attempts: one initial attempt + two retries.
    private static final int MAX_ATTEMPTS = 3;


    @Transactional
    public void processClaim(ExecutionClaim claim) {

        // 1. Find the parent payment ID.
        UUID paymentId = executionRepository
                .findScheduledPaymentIdByExecutionId(claim.executionId())
                .orElse(null);

        if (paymentId == null) {
            return;
        }

        // 2. Lock the parent schedule first.
        ScheduledPaymentEntity payment = paymentRepository
                .findByIdForUpdate(paymentId)
                .orElse(null);

        if (payment == null) {
            return;
        }

        // 3. Lock the execution record second.
        ScheduledPaymentExecutionEntity execution =
                executionRepository.findByIdForUpdate(claim.executionId())
                        .orElse(null);

        if (execution == null) {
            return;
        }

        // 4. Validate claim ownership.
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

        // 5. Check whether the parent schedule is active.
        if (payment.getStatus() != ScheduledPaymentStatus.ACTIVE) {

            execution.setStatus(ExecutionStatus.CANCELLED);
            execution.setClaimToken(null);
            execution.setLockedUntil(null);
            execution.setCompletedAt(Instant.now());
            execution.setLastError("Parent scheduled payment is not active");

            return;
        }

        // 6. Validate payment amount.
        BigDecimal amount = payment.getAmount();

        if (amount == null || amount.compareTo(BigDecimal.ZERO) <= 0) {
            throw new IllegalStateException(
                    "Scheduled payment amount must be positive"
            );
        }

        // 7. Get wallet IDs.
        UUID senderWalletId = payment.getSenderWallet().getId();
        UUID receiverWalletId = payment.getReceiverWallet().getId();

        if (senderWalletId.equals(receiverWalletId)) {
            throw new IllegalStateException(
                    "Sender and receiver cannot use the same wallet"
            );
        }

        // 8. Lock wallets in consistent UUID order.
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

        // 9. Check sender balance.
        if (senderWallet.getBalance().compareTo(amount) < 0) {

            execution.setStatus(ExecutionStatus.FAILED);
            execution.setLastError("Insufficient wallet balance");
            execution.setCompletedAt(Instant.now());
            execution.setClaimToken(null);
            execution.setLockedUntil(null);

            if (payment.getScheduleType() == ScheduleType.ONE_TIME) {
                payment.setStatus(ScheduledPaymentStatus.FAILED);
            }

            log.warn(
                    "Execution {} failed due to insufficient balance",
                    execution.getId()
            );

            return;
        }

        // 10. Update wallet balances.
        senderWallet.setBalance(
                senderWallet.getBalance().subtract(amount)
        );

        receiverWallet.setBalance(
                receiverWallet.getBalance().add(amount)
        );

        // 11. Create debit and credit transactions.
        TransactionEntity debit = createTransaction(
                senderWallet,
                TransactionType.DEBIT,
                amount,
                execution.getId()
        );

        TransactionEntity credit = createTransaction(
                receiverWallet,
                TransactionType.CREDIT,
                amount,
                execution.getId()
        );

        List<TransactionEntity> savedTransactions =
                transactionRepository.saveAll(List.of(debit, credit));

        // 12. Record initial transaction history.
        transactionStatusService.recordCreation(
                savedTransactions.get(0),
                TransactionSource.SCHEDULED_PAYMENT,
                "Scheduled payment debit transaction created"
        );

        transactionStatusService.recordCreation(
                savedTransactions.get(1),
                TransactionSource.SCHEDULED_PAYMENT,
                "Scheduled payment credit transaction created"
        );

        // 13. Complete execution.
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
    public void recordFailure(
            ExecutionClaim claim,
            Exception exception
    ) {

        // 1. Find the parent payment ID.
        UUID paymentId = executionRepository
                .findScheduledPaymentIdByExecutionId(claim.executionId())
                .orElse(null);

        if (paymentId == null) {
            return;
        }

        // 2. Lock the parent schedule first.
        ScheduledPaymentEntity payment = paymentRepository
                .findByIdForUpdate(paymentId)
                .orElse(null);

        if (payment == null) {
            return;
        }

        // 3. Lock the execution second.
        ScheduledPaymentExecutionEntity execution =
                executionRepository.findByIdForUpdate(claim.executionId())
                        .orElse(null);

        if (execution == null) {
            return;
        }

        // 4. Validate claim ownership.
        if (execution.getStatus() != ExecutionStatus.PROCESSING
                || !Objects.equals(
                execution.getClaimToken(),
                claim.claimToken()
        )
                || execution.getLockedUntil() == null
                || !execution.getLockedUntil().isAfter(Instant.now())) {

            log.warn(
                    "Ignoring failure from stale claim for execution {}",
                    claim.executionId()
            );
            return;
        }

        // 5. Do not retry if the parent schedule was cancelled.
        if (payment.getStatus() != ScheduledPaymentStatus.ACTIVE) {

            execution.setStatus(ExecutionStatus.CANCELLED);
            execution.setClaimToken(null);
            execution.setLockedUntil(null);
            execution.setCompletedAt(Instant.now());
            execution.setLastError("Parent scheduled payment is not active");

            return;
        }

        // 6. Increment failed attempt count.
        int attempts = execution.getRetryCount() + 1;
        execution.setRetryCount(attempts);

        String error = exception.getMessage();

        if (error == null || error.isBlank()) {
            error = exception.getClass().getSimpleName();
        }

        execution.setLastError(
                error.substring(0, Math.min(error.length(), 1000))
        );

        // 7. Release the claim.
        execution.setClaimToken(null);
        execution.setLockedUntil(null);

        // 8. Permanently fail after maximum attempts.
        if (attempts >= MAX_ATTEMPTS) {

            execution.setStatus(ExecutionStatus.FAILED);
            execution.setCompletedAt(Instant.now());

            if (payment.getScheduleType() == ScheduleType.ONE_TIME) {
                payment.setStatus(ScheduledPaymentStatus.FAILED);
            }

            log.error(
                    "Execution {} permanently failed after {} attempts",
                    execution.getId(),
                    attempts
            );

        } else {

            // 9. Schedule retry using exponential backoff.
            execution.setStatus(ExecutionStatus.PENDING);

            long retryDelaySeconds = 30L * (1L << (attempts - 1));

            execution.setNextAttemptAt(
                    Instant.now().plusSeconds(retryDelaySeconds)
            );

            log.warn(
                    "Execution {} failed. Attempt {}/{}. Retry scheduled after {} seconds",
                    execution.getId(),
                    attempts,
                    MAX_ATTEMPTS,
                    retryDelaySeconds
            );
        }
    }

}

