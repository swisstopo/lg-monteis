package ch.swisstopo.monteis.core.modules.notification.web;

import static org.mockito.BDDMockito.given;
import static org.mockito.BDDMockito.then;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.authentication;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.csrf;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import ch.swisstopo.monteis.core.infrastructure.userdirectory.DirectoryUser;
import ch.swisstopo.monteis.core.infrastructure.userdirectory.DirectoryUserWebMapperImpl;
import ch.swisstopo.monteis.core.infrastructure.userdirectory.UserDirectory;
import ch.swisstopo.monteis.core.infrastructure.userdirectory.UserDirectoryUnavailableException;
import ch.swisstopo.monteis.core.itconfig.ControllerTest;
import ch.swisstopo.monteis.core.itconfig.PrivilegeLevel;
import ch.swisstopo.monteis.core.modules.notification.domain.CloselyMonitoredRecipientRepository;
import ch.swisstopo.monteis.core.modules.notification.service.CloselyMonitoredRecipientService;
import ch.swisstopo.monteis.core.modules.notification.service.RecipientService;
import java.util.Arrays;
import java.util.List;
import java.util.Set;
import java.util.UUID;
import java.util.stream.Collectors;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.context.annotation.Import;
import org.springframework.http.MediaType;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;

@ControllerTest(RecipientController.class)
@Import({
  CloselyMonitoredRecipientService.class,
  RecipientWebMapperImpl.class,
  DirectoryUserWebMapperImpl.class
})
class CloselyMonitoredRecipientControllerTest {

  private static final String RECIPIENTS = "/api/recipients/closely-monitored";

  private static final DirectoryUser ADMIN_ANNA =
      new DirectoryUser(UUID.randomUUID(), "Anna", "Amman", "anna@example.test");
  private static final DirectoryUser ADMIN_BEN =
      new DirectoryUser(UUID.randomUUID(), "Ben", "Brunner", "ben@example.test");
  private static final UUID FORMER_ADMIN_DORA = UUID.randomUUID();

  @Autowired private MockMvc mockMvc;

  @MockitoBean private CloselyMonitoredRecipientRepository recipientRepository;
  @MockitoBean private UserDirectory userDirectory;
  @MockitoBean private RecipientService experimentRecipientService;

  @Test
  void should_offer_the_monteis_admins_and_select_nobody_until_saved() throws Exception {
    // given
    givenMonteisAdmins();
    given(recipientRepository.findRecipientIds()).willReturn(Set.of());

    // when / then
    mockMvc
        .perform(getRecipientsAsAdmin())
        .andExpect(status().isOk())
        .andExpect(jsonPath("$.length()").value(2))
        .andExpect(jsonPath("$[0].user.id").value(ADMIN_ANNA.id().toString()))
        .andExpect(jsonPath("$[0].user.firstName").value("Anna"))
        .andExpect(jsonPath("$[0].user.lastName").value("Amman"))
        .andExpect(jsonPath("$[0].user.email").value("anna@example.test"))
        .andExpect(jsonPath("$[0].selected").value(false))
        .andExpect(jsonPath("$[1].user.id").value(ADMIN_BEN.id().toString()))
        .andExpect(jsonPath("$[1].selected").value(false));
    then(userDirectory).should().findMonteisAdmins();
  }

  @Test
  void should_select_the_stored_recipients_and_leave_out_those_who_lost_the_role()
      throws Exception {
    // given
    givenMonteisAdmins();
    given(recipientRepository.findRecipientIds())
        .willReturn(Set.of(ADMIN_BEN.id(), FORMER_ADMIN_DORA));

    // when / then
    mockMvc
        .perform(getRecipientsAsAdmin())
        .andExpect(status().isOk())
        .andExpect(jsonPath("$.length()").value(2))
        .andExpect(jsonPath("$[0].selected").value(false))
        .andExpect(jsonPath("$[1].user.id").value(ADMIN_BEN.id().toString()))
        .andExpect(jsonPath("$[1].selected").value(true));
  }

  @Test
  void should_replace_the_recipients_and_answer_like_the_get() throws Exception {
    // given
    givenMonteisAdmins();
    given(recipientRepository.findRecipientIds()).willReturn(Set.of(ADMIN_ANNA.id()));

    // when / then
    mockMvc
        .perform(replaceRecipientsAsAdmin(userIdsJson(ADMIN_BEN.id(), ADMIN_BEN.id())))
        .andExpect(status().isOk())
        .andExpect(jsonPath("$.length()").value(2))
        .andExpect(jsonPath("$[0].selected").value(false))
        .andExpect(jsonPath("$[1].user.email").value("ben@example.test"))
        .andExpect(jsonPath("$[1].selected").value(true));
    then(recipientRepository).should().replaceRecipients(Set.of(ADMIN_BEN.id()));
  }

  @Test
  void should_accept_an_empty_list() throws Exception {
    // given
    givenMonteisAdmins();
    given(recipientRepository.findRecipientIds()).willReturn(Set.of(ADMIN_ANNA.id()));

    // when / then
    mockMvc
        .perform(replaceRecipientsAsAdmin(userIdsJson()))
        .andExpect(status().isOk())
        .andExpect(jsonPath("$[0].selected").value(false))
        .andExpect(jsonPath("$[1].selected").value(false));
    then(recipientRepository).should().replaceRecipients(Set.of());
  }

  @Test
  void should_keep_a_stored_recipient_who_lost_the_role() throws Exception {
    // given
    givenMonteisAdmins();
    given(recipientRepository.findRecipientIds())
        .willReturn(Set.of(ADMIN_ANNA.id(), FORMER_ADMIN_DORA));

    // when / then
    mockMvc
        .perform(replaceRecipientsAsAdmin(userIdsJson(ADMIN_BEN.id())))
        .andExpect(status().isOk())
        .andExpect(jsonPath("$.length()").value(2));
    then(recipientRepository).should().replaceRecipients(Set.of(ADMIN_BEN.id(), FORMER_ADMIN_DORA));
  }

  @Test
  void should_reject_a_user_who_is_no_monteis_admin_with_422() throws Exception {
    // given
    givenMonteisAdmins();

    // when / then
    mockMvc
        .perform(replaceRecipientsAsAdmin(userIdsJson(ADMIN_ANNA.id(), FORMER_ADMIN_DORA)))
        .andExpect(status().isUnprocessableContent())
        .andExpect(jsonPath("$.field").value("userIds"))
        .andExpect(
            jsonPath("$.messageKey")
                .value(CloselyMonitoredRecipientService.RECIPIENT_NOT_ELIGIBLE_KEY));
    then(recipientRepository).shouldHaveNoInteractions();
  }

  @Test
  void should_answer_503_when_keycloak_is_unavailable() throws Exception {
    // given
    givenKeycloakUnavailable();

    // when / then
    mockMvc
        .perform(getRecipientsAsAdmin())
        .andExpect(status().isServiceUnavailable())
        .andExpect(jsonPath("$.messageKey").value(UserDirectoryUnavailableException.MESSAGE_KEY));
  }

  @Test
  void should_answer_503_and_store_nothing_when_keycloak_is_unavailable() throws Exception {
    // given
    givenKeycloakUnavailable();

    // when / then
    mockMvc
        .perform(replaceRecipientsAsAdmin(userIdsJson(ADMIN_ANNA.id())))
        .andExpect(status().isServiceUnavailable())
        .andExpect(jsonPath("$.messageKey").value(UserDirectoryUnavailableException.MESSAGE_KEY));
    then(recipientRepository).shouldHaveNoInteractions();
  }

  @ParameterizedTest
  @EnumSource(
      value = PrivilegeLevel.class,
      names = {"MONTEIS_ADMIN"},
      mode = EnumSource.Mode.EXCLUDE)
  void should_forbid_everyone_but_a_monteis_admin(PrivilegeLevel level) throws Exception {
    // when / then
    mockMvc
        .perform(get(RECIPIENTS).with(authentication(level.authentication())))
        .andExpect(status().isForbidden());
    mockMvc
        .perform(
            replaceRecipients(userIdsJson(ADMIN_ANNA.id()))
                .with(authentication(level.authentication())))
        .andExpect(status().isForbidden());

    then(userDirectory).shouldHaveNoInteractions();
    then(recipientRepository).shouldHaveNoInteractions();
  }

  private void givenMonteisAdmins() {
    given(userDirectory.findMonteisAdmins()).willReturn(List.of(ADMIN_ANNA, ADMIN_BEN));
  }

  private void givenKeycloakUnavailable() {
    given(userDirectory.findMonteisAdmins())
        .willThrow(new UserDirectoryUnavailableException("down"));
  }

  private static MockHttpServletRequestBuilder getRecipientsAsAdmin() {
    return get(RECIPIENTS).with(authentication(PrivilegeLevel.MONTEIS_ADMIN.authentication()));
  }

  private static MockHttpServletRequestBuilder replaceRecipientsAsAdmin(String body) {
    return replaceRecipients(body)
        .with(authentication(PrivilegeLevel.MONTEIS_ADMIN.authentication()));
  }

  private static MockHttpServletRequestBuilder replaceRecipients(String body) {
    return put(RECIPIENTS).with(csrf()).contentType(MediaType.APPLICATION_JSON).content(body);
  }

  private static String userIdsJson(UUID... userIds) {
    String ids =
        Arrays.stream(userIds).map(id -> "\"" + id + "\"").collect(Collectors.joining(","));
    return "{\"userIds\":[" + ids + "]}";
  }
}
