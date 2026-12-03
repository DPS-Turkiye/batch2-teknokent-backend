package com.dps.teknokent.repository;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.time.Duration;
import java.time.Instant;
import java.time.LocalDate;
import java.util.List;
import java.util.UUID;

import org.jspecify.annotations.Nullable;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.data.jpa.test.autoconfigure.DataJpaTest;
import org.springframework.dao.DataIntegrityViolationException;

import com.dps.teknokent.domain.ProgramMentorInvitedBy;
import com.dps.teknokent.domain.ProgramMentorStatus;
import com.dps.teknokent.domain.ProgramStatus;
import com.dps.teknokent.domain.ProgramType;
import com.dps.teknokent.domain.UserRole;
import com.dps.teknokent.entity.AppUser;
import com.dps.teknokent.entity.MentorAvailabilityException;
import com.dps.teknokent.entity.MentorAvailabilityWeek;
import com.dps.teknokent.entity.Program;
import com.dps.teknokent.entity.ProgramMentor;

import jakarta.persistence.EntityManager;

/** Which mentors the Monday availability check asks, read through the real queries. */
@DataJpaTest
class MentorAvailabilityWeekQueryTest {

	private static final Instant NOW = Instant.parse("2026-12-01T08:00:00Z");
	private static final LocalDate MONDAY = LocalDate.of(2026, 12, 7);
	private static final LocalDate SUNDAY = LocalDate.of(2026, 12, 13);

	@Autowired
	private ProgramMentorRepository programMentorRepository;
	@Autowired
	private MentorAvailabilityExceptionRepository exceptionRepository;
	@Autowired
	private MentorAvailabilityWeekRepository weekRepository;
	@Autowired
	private EntityManager entityManager;

	@Test
	void findsMentorsAcceptedIntoStartupProgramsRunningThatWeekOnce() {
		AppUser inTwo = mentor("in-two@tekno.test");
		AppUser pending = mentor("pending@tekno.test");
		AppUser inEnded = mentor("ended@tekno.test");
		AppUser inPeer = mentor("peer@tekno.test");
		AppUser inDraft = mentor("draft@tekno.test");
		AppUser inFuture = mentor("future@tekno.test");
		AppUser endsThatMonday = mentor("ends-monday@tekno.test");
		Program growth = program(ProgramStatus.ACTIVE, ProgramType.STARTUP_MENTORING, null, null);
		Program accelerator = program(ProgramStatus.ACTIVE, ProgramType.STARTUP_MENTORING,
				LocalDate.of(2026, 10, 1), LocalDate.of(2027, 1, 31));
		membership(growth, inTwo, ProgramMentorStatus.ACCEPTED);
		membership(accelerator, inTwo, ProgramMentorStatus.ACCEPTED);
		membership(growth, pending, ProgramMentorStatus.PENDING);
		membership(program(ProgramStatus.ACTIVE, ProgramType.STARTUP_MENTORING, null, MONDAY.minusDays(1)), inEnded,
				ProgramMentorStatus.ACCEPTED);
		membership(program(ProgramStatus.ACTIVE, ProgramType.PEER_MENTORING, null, null), inPeer,
				ProgramMentorStatus.ACCEPTED);
		membership(program(ProgramStatus.DRAFT, ProgramType.STARTUP_MENTORING, null, null), inDraft,
				ProgramMentorStatus.ACCEPTED);
		membership(program(ProgramStatus.ACTIVE, ProgramType.STARTUP_MENTORING, SUNDAY.plusDays(1), null), inFuture,
				ProgramMentorStatus.ACCEPTED);
		membership(program(ProgramStatus.ACTIVE, ProgramType.STARTUP_MENTORING, null, MONDAY), endsThatMonday,
				ProgramMentorStatus.ACCEPTED);
		entityManager.flush();
		entityManager.clear();

		assertThat(programMentorRepository.findMentorIdsInProgramsRunning(ProgramMentorStatus.ACCEPTED,
				ProgramStatus.ACTIVE, ProgramType.STARTUP_MENTORING, MONDAY, SUNDAY))
				.containsExactlyInAnyOrder(inTwo.getId(), endsThatMonday.getId());
		assertThat(isInRunningProgram(inTwo)).isTrue();
		assertThat(isInRunningProgram(endsThatMonday)).isTrue();
		assertThat(isInRunningProgram(pending)).isFalse();
		assertThat(isInRunningProgram(inEnded)).isFalse();
		assertThat(isInRunningProgram(inPeer)).isFalse();
		assertThat(isInRunningProgram(inDraft)).isFalse();
		assertThat(isInRunningProgram(inFuture)).isFalse();
	}

	@Test
	void findsOnlyTheDaysOffThatOverlapTheWeek() {
		AppUser mentor = mentor("days-off@tekno.test");
		AppUser other = mentor("other@tekno.test");
		daysOff(mentor, MONDAY.minusDays(10), MONDAY.minusDays(1));
		MentorAvailabilityException acrossMonday = daysOff(mentor, MONDAY.minusDays(2), MONDAY);
		MentorAvailabilityException onSunday = daysOff(mentor, SUNDAY, SUNDAY.plusDays(3));
		daysOff(mentor, SUNDAY.plusDays(4), SUNDAY.plusDays(5));
		daysOff(other, MONDAY, SUNDAY);
		entityManager.flush();
		entityManager.clear();

		assertThat(exceptionRepository.findByMentorIdInAndStartsOnLessThanEqualAndEndsOnGreaterThanEqual(
				List.of(mentor.getId()), SUNDAY, MONDAY))
				.extracting(MentorAvailabilityException::getId)
				.containsExactlyInAnyOrder(acrossMonday.getId(), onSunday.getId());
	}

	@Test
	void keepsOneRowPerMentorAndWeek() {
		AppUser mentor = mentor("one-row@tekno.test");
		MentorAvailabilityWeek week = MentorAvailabilityWeek.create(mentor.getId(), MONDAY);
		week.setFirstMailedAt(NOW);
		weekRepository.saveAndFlush(week);
		entityManager.clear();

		assertThat(weekRepository.findByMentorIdAndWeekStart(mentor.getId(), MONDAY))
				.hasValueSatisfying(saved -> assertThat(saved.getFirstMailedAt()).isEqualTo(NOW));
		assertThat(weekRepository.findByMentorIdAndWeekStart(mentor.getId(), MONDAY.plusWeeks(1))).isEmpty();
		MentorAvailabilityWeek twin = MentorAvailabilityWeek.create(mentor.getId(), MONDAY);
		assertThatThrownBy(() -> weekRepository.saveAndFlush(twin))
				.isInstanceOf(DataIntegrityViolationException.class);
	}

	@Test
	void marksTheFirstMailOnceAndNotAfterTheMentorUpdated() {
		UUID mailed = weekRow(mentor("first@tekno.test"));
		UUID updated = weekRow(mentor("updated@tekno.test"));
		weekRepository.markConfirmed(updated, MONDAY, NOW);

		assertThat(weekRepository.markFirstMailed(mailed, MONDAY, NOW)).isOne();
		assertThat(weekRepository.markFirstMailed(mailed, MONDAY, NOW.plusSeconds(300))).isZero();
		assertThat(weekRepository.markFirstMailed(updated, MONDAY, NOW)).isZero();
		assertThat(weekRepository.markFirstMailed(mailed, MONDAY.plusWeeks(1), NOW)).isZero();
		assertThat(stored(mailed).getFirstMailedAt()).isEqualTo(NOW);
		assertThat(stored(updated).getFirstMailedAt()).isNull();
	}

	@Test
	void marksTheSecondMailOnceTwoHoursAfterTheFirstUnlessTheMentorUpdated() {
		Instant ten = NOW;
		Instant noon = NOW.plus(Duration.ofHours(2));
		UUID neverMailed = weekRow(mentor("never@tekno.test"));
		UUID mailed = weekRow(mentor("second@tekno.test"));
		UUID updated = weekRow(mentor("between@tekno.test"));
		weekRepository.markFirstMailed(mailed, MONDAY, ten);
		weekRepository.markFirstMailed(updated, MONDAY, ten);
		weekRepository.markConfirmed(updated, MONDAY, ten.plusSeconds(600));

		assertThat(weekRepository.markSecondMailed(neverMailed, MONDAY, noon, ten)).isZero();
		assertThat(weekRepository.markSecondMailed(mailed, MONDAY, noon, ten.minusSeconds(1))).isZero();
		assertThat(weekRepository.markSecondMailed(updated, MONDAY, noon, ten)).isZero();
		assertThat(weekRepository.markSecondMailed(mailed, MONDAY, noon, ten)).isOne();
		assertThat(weekRepository.markSecondMailed(mailed, MONDAY, noon.plusSeconds(300), ten)).isZero();
		assertThat(stored(mailed).getSecondMailedAt()).isEqualTo(noon);
	}

	@Test
	void keepsTheFirstConfirmationAndDismissalOfTheWeek() {
		UUID mentorId = weekRow(mentor("keeps@tekno.test"));

		assertThat(weekRepository.markConfirmed(mentorId, MONDAY, NOW)).isOne();
		assertThat(weekRepository.markConfirmed(mentorId, MONDAY, NOW.plusSeconds(60))).isZero();
		assertThat(weekRepository.markDismissed(mentorId, MONDAY, NOW)).isOne();
		assertThat(weekRepository.markDismissed(mentorId, MONDAY, NOW.plusSeconds(60))).isZero();
		assertThat(stored(mentorId)).satisfies(week -> {
			assertThat(week.getConfirmedAt()).isEqualTo(NOW);
			assertThat(week.getDismissedAt()).isEqualTo(NOW);
			assertThat(week.getFirstMailedAt()).isNull();
		});
		assertThat(weekRepository.existsByMentorIdAndWeekStart(mentorId, MONDAY)).isTrue();
		assertThat(weekRepository.existsByMentorIdAndWeekStart(mentorId, MONDAY.plusWeeks(1))).isFalse();
	}

	private UUID weekRow(AppUser mentor) {
		weekRepository.saveAndFlush(MentorAvailabilityWeek.create(mentor.getId(), MONDAY));
		return mentor.getId();
	}

	private MentorAvailabilityWeek stored(UUID mentorId) {
		entityManager.clear();
		return weekRepository.findByMentorIdAndWeekStart(mentorId, MONDAY).orElseThrow();
	}

	private boolean isInRunningProgram(AppUser mentor) {
		return programMentorRepository.isMentorInProgramRunning(mentor.getId(), ProgramMentorStatus.ACCEPTED,
				ProgramStatus.ACTIVE, ProgramType.STARTUP_MENTORING, MONDAY, SUNDAY);
	}

	private AppUser mentor(String email) {
		AppUser user = new AppUser();
		user.setEmail(email);
		user.setFullName(email);
		user.setRole(UserRole.MENTOR);
		entityManager.persist(user);
		return user;
	}

	private Program program(ProgramStatus status, ProgramType type, @Nullable LocalDate startDate,
			@Nullable LocalDate endDate) {
		AppUser coordinator = new AppUser();
		coordinator.setEmail(UUID.randomUUID() + "@coordinator.test");
		coordinator.setFullName("Koordinatör");
		coordinator.setRole(UserRole.COORDINATOR);
		entityManager.persist(coordinator);
		Program program = new Program();
		program.setId(UUID.randomUUID());
		program.setName("Program " + UUID.randomUUID());
		program.setCreatedBy(coordinator.getId());
		program.setCreatedAt(NOW);
		program.setStatus(status);
		program.setProgramType(type);
		program.setStartDate(startDate);
		program.setEndDate(endDate);
		entityManager.persist(program);
		return program;
	}

	private void membership(Program program, AppUser mentor, ProgramMentorStatus status) {
		ProgramMentor membership = new ProgramMentor();
		membership.setId(UUID.randomUUID());
		membership.setProgramId(program.getId());
		membership.setMentorId(mentor.getId());
		membership.setStatus(status);
		membership.setInvitedBy(ProgramMentorInvitedBy.COORDINATOR);
		membership.setCreatedAt(NOW);
		entityManager.persist(membership);
	}

	private MentorAvailabilityException daysOff(AppUser mentor, LocalDate from, LocalDate to) {
		MentorAvailabilityException off = new MentorAvailabilityException();
		off.setMentor(mentor);
		off.setStartsOn(from);
		off.setEndsOn(to);
		entityManager.persist(off);
		return off;
	}
}
