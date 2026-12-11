package com.dps.teknokent.service;

import java.time.Clock;
import java.time.Instant;
import java.util.List;
import java.util.UUID;

import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

import com.dps.teknokent.entity.MentorAvailabilityRule;
import com.dps.teknokent.repository.MentorAvailabilityRuleRepository;
import com.dps.teknokent.repository.MentorAvailabilitySlotRepository;
import com.dps.teknokent.util.MeetingSlotTimes;

import lombok.extern.slf4j.Slf4j;

/**
 * Keeps every weekly rule's slots {@link AvailabilitySlotGenerator#HORIZON} ahead, so that a mentor's times do not
 * run out eight weeks after the last save.
 *
 * <p>
 * A rule only grows forward from where its slots already reach: from the end of the day of its latest slot, and
 * never before where the save that made it stopped. Slots the mentor deleted inside that range, days off and booked
 * slots therefore stay as they are. Each rule is extended in its own transaction under a lock on the rule, so two
 * instances running at once, or a mentor replacing the rule meanwhile, cannot add a slot twice or to a deleted rule;
 * the unique (mentor, start) key is the last guard.
 */
@Slf4j
@Service
public class MentorAvailabilityHorizonService {

	private final MentorAvailabilityRuleRepository ruleRepository;
	private final MentorAvailabilitySlotRepository slotRepository;
	private final AvailabilitySlotGenerator slotGenerator;
	private final TransactionTemplate writing;
	private final Clock clock;

	@Autowired
	public MentorAvailabilityHorizonService(MentorAvailabilityRuleRepository ruleRepository,
			MentorAvailabilitySlotRepository slotRepository, AvailabilitySlotGenerator slotGenerator,
			PlatformTransactionManager transactionManager) {
		this(ruleRepository, slotRepository, slotGenerator, transactionManager, Clock.systemUTC());
	}

	MentorAvailabilityHorizonService(MentorAvailabilityRuleRepository ruleRepository,
			MentorAvailabilitySlotRepository slotRepository, AvailabilitySlotGenerator slotGenerator,
			PlatformTransactionManager transactionManager, Clock clock) {
		this.ruleRepository = ruleRepository;
		this.slotRepository = slotRepository;
		this.slotGenerator = slotGenerator;
		// The scheduler calls this outside any transaction, so each rule gets its own.
		this.writing = new TransactionTemplate(transactionManager);
		this.clock = clock;
	}

	/** Extends every rule; one failing rule is logged and does not stop the others. */
	public int extendAll() {
		List<UUID> ruleIds = ruleRepository.findAllIds();
		int added = 0;
		for (UUID ruleId : ruleIds) {
			try {
				Integer count = writing.execute(status -> extend(ruleId));
				added += count == null ? 0 : count;
			} catch (DataIntegrityViolationException raced) {
				// A slot at the same time was added meanwhile (by hand, or by another instance); the next run retries.
				log.info("Availability horizon: rule {} raced with another write, retried next run", ruleId);
			} catch (RuntimeException failure) {
				log.warn("Availability horizon: rule {} could not be extended", ruleId, failure);
			}
		}
		if (added > 0) {
			log.info("Availability horizon: added {} slots across {} rules", added, ruleIds.size());
		}
		return added;
	}

	private int extend(UUID ruleId) {
		MentorAvailabilityRule rule = ruleRepository.findLockedById(ruleId).orElse(null);
		if (rule == null) {
			return 0;
		}
		Instant now = clock.instant();
		Instant from = rule.getCreatedAt().plus(AvailabilitySlotGenerator.HORIZON);
		Instant afterLatestDay = slotRepository.findLatestStartByRuleId(ruleId)
				.map(latest -> latest.atZone(MeetingSlotTimes.APP_ZONE).toLocalDate().plusDays(1)
						.atStartOfDay(MeetingSlotTimes.APP_ZONE).toInstant())
				.orElse(from);
		if (afterLatestDay.isAfter(from)) {
			from = afterLatestDay;
		}
		Instant until = now.plus(AvailabilitySlotGenerator.HORIZON);
		if (!from.isBefore(until)) {
			return 0;
		}
		return slotGenerator.materialise(rule.getMentor(), rule, from, until);
	}
}
