package com.example.wallet;

import static org.assertj.core.api.Assertions.assertThat;

import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.Map;
import java.util.stream.Collectors;

import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.scheduling.config.CronTask;
import org.springframework.scheduling.config.ScheduledTask;
import org.springframework.scheduling.config.ScheduledTaskHolder;
import org.springframework.scheduling.support.SimpleTriggerContext;

/** The other tests call the jobs themselves, and would not notice that nothing else does. */
@IntegrationTest
class NightlyJobsTest {

	@Autowired
	ScheduledTaskHolder schedule;

	@Test
	void everyJobRunsAtNightInManila() {
		Clock morningInManila = Clock.fixed(Instant.parse("2026-01-01T00:00:00Z"), ZoneOffset.UTC);

		Map<String, String> nextRuns = this.schedule.getScheduledTasks()
			.stream()
			.map(ScheduledTask::getTask)
			.filter(CronTask.class::isInstance)
			.map(CronTask.class::cast)
			.collect(Collectors.toMap((job) -> job.toString().replaceFirst("com\\.example\\.wallet\\.", ""),
					(job) -> job.getTrigger()
						.nextExecution(new SimpleTriggerContext(morningInManila))
						.atOffset(ZoneOffset.ofHours(8))
						.toString()));

		assertThat(nextRuns).containsExactlyInAnyOrderEntriesOf(Map.of(
				"ledger.LedgerCheck.run", "2026-01-02T02:30+08:00",
				"user.SessionService.deleteExpired", "2026-01-02T03:00+08:00",
				"user.KnownDeviceService.forgetUnused", "2026-01-02T03:05+08:00",
				"user.LoginActivityService.deleteOld", "2026-01-02T03:10+08:00",
				"ratelimit.RateLimiter.deleteEnded", "2026-01-02T03:15+08:00",
				"cashout.CashOutService.deleteOldCodes", "2026-01-02T03:45+08:00"));
	}

}
