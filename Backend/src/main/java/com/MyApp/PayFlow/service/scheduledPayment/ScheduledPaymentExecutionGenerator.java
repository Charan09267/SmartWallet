package com.MyApp.PayFlow.service.scheduledPayment;

import com.MyApp.PayFlow.entity.ScheduledPaymentEntity;
import com.MyApp.PayFlow.entity.ScheduledPaymentExecutionEntity;
import com.MyApp.PayFlow.entity.enums.ExecutionStatus;
import com.MyApp.PayFlow.entity.enums.RecurrenceFrequency;
import com.MyApp.PayFlow.entity.enums.ScheduleType;
import com.MyApp.PayFlow.repo.ScheduledPaymentExecutionRepository;
import com.MyApp.PayFlow.repo.ScheduledPaymentRepository;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.*;
import java.time.temporal.ChronoUnit;
import java.util.List;

import static com.MyApp.PayFlow.entity.enums.RecurrenceFrequency.YEARLY;

@Service
@RequiredArgsConstructor
@Slf4j
public class ScheduledPaymentExecutionGenerator {

    private final ScheduledPaymentRepository paymentRepository;
    private final ScheduledPaymentExecutionRepository executionRepository;

    @Value("${wallet.scheduled-payment.generation-batch-size:100}")
    private int batchSize;

    @Scheduled(fixedDelayString =
            "${wallet.scheduled-payment.scheduler-interval:5000}")
    @Transactional
    public void generateExecutions() {

        Instant now = Instant.now();

        List<ScheduledPaymentEntity> payments =
                paymentRepository.findDueSchedules(now, batchSize);

        for (ScheduledPaymentEntity payment : payments) {

            Instant scheduledFor = payment.getNextExecution();

            ScheduledPaymentExecutionEntity execution =
                    ScheduledPaymentExecutionEntity.builder()
                            .scheduledPayment(payment)
                            .scheduledFor(scheduledFor)
                            .nextAttemptAt(scheduledFor)
                            .status(ExecutionStatus.PENDING)
                            .retryCount(0)
                            .build();

            executionRepository.save(execution);

            if (payment.getScheduleType() == ScheduleType.ONE_TIME) {

                // Prevent this one-time schedule from generating again.
                payment.setNextExecution(null);

            } else {

                payment.setNextExecution(
                        calculateNextExecution(payment, scheduledFor)
                );
            }

            log.info(
                    "Generated execution for scheduled payment {} at {}",
                    payment.getId(),
                    scheduledFor
            );
        }
    }

    private Instant calculateNextExecution(
            ScheduledPaymentEntity payment,
            Instant currentExecution
    ) {

        RecurrenceFrequency frequency = payment.getRecurrenceFrequency();

        if (frequency == null) {
            throw new IllegalStateException(
                    "Recurring payment must have a recurrence frequency"
            );
        }

        ZoneId zone = ZoneId.of(payment.getTimeZone());

        ZonedDateTime anchor =
                payment.getScheduledAt().atZone(zone);

        ZonedDateTime current =
                currentExecution.atZone(zone);

        return switch (frequency) {

            case DAILY -> current.plusDays(1).toInstant();

            case WEEKLY -> current.plusWeeks(1).toInstant();

            case MONTHLY -> {
                long monthsElapsed = ChronoUnit.MONTHS.between(
                        YearMonth.from(anchor),
                        YearMonth.from(current)
                );

                YearMonth nextMonth =
                        YearMonth.from(anchor).plusMonths(monthsElapsed + 1);

                int day = Math.min(
                        anchor.getDayOfMonth(),
                        nextMonth.lengthOfMonth()
                );

                yield nextMonth.atDay(day)
                        .atTime(anchor.toLocalTime())
                        .atZone(zone)
                        .toInstant();
            }

            case YEARLY -> {
                long yearsElapsed = ChronoUnit.YEARS.between(
                        anchor.toLocalDate(),
                        current.toLocalDate()
                );

                LocalDate nextDate = anchor.toLocalDate()
                        .plusYears(yearsElapsed + 1);

                yield nextDate.atTime(anchor.toLocalTime())
                        .atZone(zone)
                        .toInstant();
            }
        };
    }

}