package com.dps.teknokent.integration;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.when;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.authentication;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.time.Instant;
import java.util.List;
import java.util.UUID;

import org.jspecify.annotations.Nullable;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.http.MediaType;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.ResultActions;
import org.springframework.transaction.annotation.Transactional;

import com.dps.teknokent.domain.DocumentKind;
import com.dps.teknokent.domain.MeetingMode;
import com.dps.teknokent.domain.MentorshipRequestFormat;
import com.dps.teknokent.domain.MentorshipRequestStatus;
import com.dps.teknokent.domain.MentorshipRequestUrgency;
import com.dps.teknokent.domain.UserRole;
import com.dps.teknokent.entity.AppUser;
import com.dps.teknokent.entity.MentorshipRequest;
import com.dps.teknokent.entity.Organization;
import com.dps.teknokent.entity.StoredDocument;
import com.dps.teknokent.repository.AppUserRepository;
import com.dps.teknokent.repository.MentorshipRequestMessageRepository;
import com.dps.teknokent.repository.MentorshipRequestRepository;
import com.dps.teknokent.repository.OrganizationRepository;
import com.dps.teknokent.repository.StoredDocumentRepository;
import com.dps.teknokent.security.AppUserPrincipal;
import com.dps.teknokent.service.ObjectStorage;

import jakarta.persistence.EntityManager;

/**
 * A file sent in a mentorship request's chat opens for whoever can read that chat and for nobody else, and only its
 * uploader can put it there.
 */
@SpringBootTest
@AutoConfigureMockMvc
@Transactional
class ChatFileIntegrationTest {

	private static final String MENTEE_MESSAGES = "/api/mentorship-requests/{id}/messages";
	private static final String MENTOR_MESSAGES = "/api/mentorship-requests/{id}/mentor-messages";
	private static final String REQUEST = "/api/mentorship-requests/{id}";
	private static final String DOWNLOAD_URL = "/api/documents/{id}/download-url";
	private static final String SIGNED_LINK = "https://files.test/signed";

	@Autowired
	private MockMvc mockMvc;
	@Autowired
	private EntityManager entityManager;
	@Autowired
	private AppUserRepository userRepository;
	@Autowired
	private OrganizationRepository organizationRepository;
	@Autowired
	private MentorshipRequestRepository requestRepository;
	@Autowired
	private MentorshipRequestMessageRepository messageRepository;
	@Autowired
	private StoredDocumentRepository documentRepository;
	@MockitoBean
	private ObjectStorage objectStorage;

	private AppUser mentor;
	private AppUser founder;
	private AppUser teammate;
	private AppUser otherMentor;
	private AppUser otherFounder;
	private AppUser stranger;
	private MentorshipRequest request;

	@BeforeEach
	void setUp() {
		mentor = user("Deniz Yılmaz", UserRole.MENTOR);
		founder = founderOf("Team One");
		teammate = user("Can Demir", UserRole.MENTEE);
		teammate.setOrganization(founder.getOrganization());
		teammate = userRepository.saveAndFlush(teammate);
		otherMentor = user("Selin Aksoy", UserRole.MENTOR);
		otherFounder = founderOf("Team Two");
		stranger = user("Kaan Er", UserRole.MENTEE);
		request = request(mentor, founder);
		// The other mentor and the other team have a chat of their own, so only the chat itself tells them apart.
		request(otherMentor, otherFounder);
		when(objectStorage.presignInline(any(), any(), any())).thenReturn(SIGNED_LINK);
	}

	@Test
	void theMentorsFileOpensForBothSidesOfTheChat() throws Exception {
		StoredDocument file = file(mentor, DocumentKind.OTHER);

		send(mentor, MENTOR_MESSAGES, file.getId())
				.andExpect(status().isOk())
				.andExpect(jsonPath("$.messages[0].documentId").value(file.getId().toString()))
				.andExpect(jsonPath("$.messages[0].fileName").value("plan.pdf"));

		for (AppUser reader : List.of(mentor, founder)) {
			open(reader, file).andExpect(status().isOk())
					.andExpect(jsonPath("$.url").value(SIGNED_LINK))
					.andExpect(jsonPath("$.filename").value("plan.pdf"));
		}
	}

	@Test
	void theMenteesFileStaysOpenToTheMentorAfterTheRequestIsDeclinedButNotForReview() throws Exception {
		StoredDocument file = file(founder, DocumentKind.OTHER);
		send(founder, MENTEE_MESSAGES, file.getId()).andExpect(status().isOk());
		request.setStatus(MentorshipRequestStatus.DECLINED);
		requestRepository.saveAndFlush(request);

		open(mentor, file).andExpect(status().isOk());

		mockMvc.perform(post("/api/documents/{id}/review", file.getId()).with(authentication(signedIn(mentor)))
				.contentType(MediaType.APPLICATION_JSON).content("{}"))
				.andExpect(status().isBadRequest());
		assertThat(documentRepository.findById(file.getId()).orElseThrow().getReviewedAt()).isNull();
	}

	@Test
	void nobodyOutsideTheChatOpensItsFiles() throws Exception {
		StoredDocument mentorsFile = file(mentor, DocumentKind.OTHER);
		StoredDocument menteesFile = file(founder, DocumentKind.OTHER);
		send(mentor, MENTOR_MESSAGES, mentorsFile.getId()).andExpect(status().isOk());
		send(founder, MENTEE_MESSAGES, menteesFile.getId()).andExpect(status().isOk());

		for (AppUser outsider : List.of(otherMentor, otherFounder, stranger)) {
			open(outsider, mentorsFile).andExpect(status().isBadRequest());
			open(outsider, menteesFile).andExpect(status().isBadRequest());
		}
		open(teammate, mentorsFile).andExpect(status().isBadRequest());
	}

	@Test
	void aFileThatWasNeverSentStaysWithItsUploader() throws Exception {
		StoredDocument unsent = file(mentor, DocumentKind.OTHER);
		send(mentor, MENTOR_MESSAGES, null).andExpect(status().isOk())
				.andExpect(jsonPath("$.messages[0].documentId").isEmpty())
				.andExpect(jsonPath("$.messages[0].fileName").isEmpty());

		open(founder, unsent).andExpect(status().isBadRequest());
	}

	@Test
	void someoneElsesFileCannotBeAttached() throws Exception {
		StoredDocument othersFile = file(otherFounder, DocumentKind.OTHER);
		StoredDocument teammatesFile = file(teammate, DocumentKind.OTHER);

		send(mentor, MENTOR_MESSAGES, othersFile.getId()).andExpect(status().isNotFound());
		send(founder, MENTEE_MESSAGES, othersFile.getId()).andExpect(status().isNotFound());
		send(founder, MENTEE_MESSAGES, teammatesFile.getId()).andExpect(status().isNotFound());
		send(founder, MENTEE_MESSAGES, UUID.randomUUID()).andExpect(status().isNotFound());

		assertThat(messageRepository.findByRequestIdOrderByCreatedAtAsc(request.getId())).isEmpty();
		open(mentor, othersFile).andExpect(status().isBadRequest());
	}

	@ParameterizedTest
	@EnumSource(value = DocumentKind.class, names = "OTHER", mode = EnumSource.Mode.EXCLUDE)
	void onlyAFileUploadedForSharingCanBeAttached(DocumentKind kind) throws Exception {
		StoredDocument own = file(mentor, kind);

		send(mentor, MENTOR_MESSAGES, own.getId()).andExpect(status().isNotFound());

		assertThat(messageRepository.findByRequestIdOrderByCreatedAtAsc(request.getId())).isEmpty();
	}

	@Test
	void theMessageStaysWithoutAFileOnceTheFileIsDeleted() throws Exception {
		StoredDocument file = file(mentor, DocumentKind.OTHER);
		send(mentor, MENTOR_MESSAGES, file.getId()).andExpect(status().isOk());
		entityManager.flush();
		entityManager.clear();

		mockMvc.perform(delete("/api/documents/{id}", file.getId()).with(authentication(signedIn(mentor))))
				.andExpect(status().is2xxSuccessful());
		entityManager.flush();
		entityManager.clear();

		mockMvc.perform(get(REQUEST, request.getId()).with(authentication(signedIn(founder))))
				.andExpect(status().isOk())
				.andExpect(jsonPath("$.messages.length()").value(1))
				.andExpect(jsonPath("$.messages[0].body").value("Dosya paylaşıldı: plan.pdf"))
				.andExpect(jsonPath("$.messages[0].documentId").isEmpty());
		open(founder, file).andExpect(status().isNotFound());
	}

	private ResultActions send(AppUser author, String path, @Nullable UUID documentId) throws Exception {
		String body = """
				{"message": "Dosya paylaşıldı: plan.pdf", "documentId": %s}
				""".formatted(documentId == null ? null : "\"" + documentId + "\"");
		return mockMvc.perform(post(path, request.getId()).with(authentication(signedIn(author)))
				.contentType(MediaType.APPLICATION_JSON).content(body));
	}

	private ResultActions open(AppUser reader, StoredDocument file) throws Exception {
		return mockMvc.perform(get(DOWNLOAD_URL, file.getId()).with(authentication(signedIn(reader))));
	}

	/** Stored as an upload stores it: with the uploader's startup, which a mentor does not have. */
	private StoredDocument file(AppUser uploader, DocumentKind kind) {
		StoredDocument document = new StoredDocument();
		document.setId(UUID.randomUUID());
		document.setUserId(uploader.getId());
		document.setOrganizationId(uploader.getOrganization() == null ? null : uploader.getOrganization().getId());
		document.setKind(kind);
		document.setOriginalFilename("plan.pdf");
		document.setContentType("application/pdf");
		document.setSizeBytes(4);
		document.setS3Key("documents/" + document.getId());
		document.setCreatedAt(Instant.now());
		return documentRepository.saveAndFlush(document);
	}

	private MentorshipRequest request(AppUser requestMentor, AppUser requester) {
		MentorshipRequest created = new MentorshipRequest();
		created.setRequester(requester);
		created.setMentor(requestMentor);
		created.setOrganization(requester.getOrganization());
		created.setRequestedForName(requester.getOrganization().getName());
		created.setSupportArea("Pazar");
		created.setSummary("Pazar araştırması");
		created.setUrgency(MentorshipRequestUrgency.THIS_WEEK);
		created.setMentorshipFormat(MentorshipRequestFormat.SINGLE_MEETING);
		created.setMeetingMode(MeetingMode.ONLINE);
		created.setStatus(MentorshipRequestStatus.ACCEPTED);
		return requestRepository.saveAndFlush(created);
	}

	private AppUser founderOf(String teamName) {
		AppUser saved = user("Ece Kaya", UserRole.MENTEE);
		Organization team = new Organization();
		team.setName(teamName);
		team.setFounder(saved);
		saved.setOrganization(organizationRepository.saveAndFlush(team));
		return userRepository.saveAndFlush(saved);
	}

	private AppUser user(String name, UserRole role) {
		AppUser user = new AppUser();
		user.setFullName(name);
		user.setEmail(UUID.randomUUID() + "@chat-file.test");
		user.setRole(role);
		return userRepository.saveAndFlush(user);
	}

	private static UsernamePasswordAuthenticationToken signedIn(AppUser user) {
		return new UsernamePasswordAuthenticationToken(new AppUserPrincipal(
				user.getId(), user.getEmail(), user.getRole(), user.getStatus(), "chat-file-test-uid"), null,
				List.of());
	}
}
