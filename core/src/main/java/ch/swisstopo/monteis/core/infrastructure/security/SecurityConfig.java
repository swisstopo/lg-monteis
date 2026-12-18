package ch.swisstopo.monteis.core.infrastructure.security;

import static ch.swisstopo.monteis.core.infrastructure.security.MonteisJwtAuthenticationConverter.EXPERIMENT_WRITE;
import static ch.swisstopo.monteis.core.infrastructure.security.MonteisJwtAuthenticationConverter.EXPERIMENT_WRITE_ALL;

import ch.swisstopo.monteis.core.infrastructure.api.ApiPaths;
import jakarta.servlet.DispatcherType;
import java.util.Set;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.core.convert.converter.Converter;
import org.springframework.http.HttpMethod;
import org.springframework.security.authentication.AbstractAuthenticationToken;
import org.springframework.security.config.annotation.web.builders.HttpSecurity;
import org.springframework.security.config.annotation.web.configuration.EnableWebSecurity;
import org.springframework.security.config.observation.SecurityObservationSettings;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.security.web.SecurityFilterChain;
import org.springframework.security.web.util.matcher.RequestMatcher;
import tools.jackson.databind.ObjectMapper;

/**
 * Reads are only authenticated here, because row-level security filters the rows (ADR "Hybride
 * Durchsetzung").
 */
@Configuration
@EnableWebSecurity
public class SecurityConfig {

  static final String[] PUBLIC_ENDPOINTS = {
    "/actuator/**", "/actuator", "/swagger-ui/**", "/v3/api-docs/**"
  };

  // every method that changes state; all of them are admin-only unless an earlier rule matched
  private static final Set<String> WRITE_METHODS = Set.of("POST", "PUT", "PATCH", "DELETE");
  private static final RequestMatcher WRITE_REQUESTS =
      request -> WRITE_METHODS.contains(request.getMethod());

  @Bean
  public SecurityFilterChain filterChain(
      HttpSecurity http,
      Converter<Jwt, AbstractAuthenticationToken> jwtAuthenticationConverter,
      ObjectMapper objectMapper) {
    MonteisAccessDeniedHandler accessDeniedHandler = new MonteisAccessDeniedHandler(objectMapper);
    ExperimentWriteAuthorizationManager experimentWrite = new ExperimentWriteAuthorizationManager();
    http.authorizeHttpRequests(request ->
            request
                // error dispatch has no auth (bearer filter runs once) => would
                // turn 404/500 into 401
                .dispatcherTypeMatchers(DispatcherType.ERROR)
                .permitAll()
                .requestMatchers(PUBLIC_ENDPOINTS)
                .permitAll()
                .requestMatchers(ApiPaths.EXPERIMENT_OWNER_CANDIDATES)
                .hasAuthority(EXPERIMENT_WRITE_ALL)
                .requestMatchers(HttpMethod.PUT, ApiPaths.EXPERIMENT)
                .access(experimentWrite)
                .requestMatchers(HttpMethod.PUT, ApiPaths.EXPERIMENT_RECIPIENTS)
                .access(experimentWrite)
                // reads, but the notification setup is for writers only; all methods: Spring
                // answers HEAD via GET handler
                .requestMatchers(ApiPaths.EXPERIMENT_NOTIFYING_PARAMETERS)
                .access(experimentWrite)
                .requestMatchers(ApiPaths.EXPERIMENT_RECIPIENTS)
                .access(experimentWrite)
                // reads too, all methods like above
                .requestMatchers(
                    ApiPaths.CLOSELY_MONITORED_PARAMETERS, ApiPaths.CLOSELY_MONITORED_RECIPIENTS)
                .hasAuthority(EXPERIMENT_WRITE_ALL)
                .requestMatchers(HttpMethod.POST, ApiPaths.EXPERIMENT_DOCUMENTS)
                .access(experimentWrite)
                .requestMatchers(HttpMethod.DELETE, ApiPaths.EXPERIMENT_DOCUMENT)
                .access(experimentWrite)
                .requestMatchers(HttpMethod.POST, ApiPaths.SENSOR_DOCUMENTS)
                .hasAnyAuthority(EXPERIMENT_WRITE, EXPERIMENT_WRITE_ALL)
                .requestMatchers(HttpMethod.DELETE, ApiPaths.SENSOR_DOCUMENT)
                .hasAnyAuthority(EXPERIMENT_WRITE, EXPERIMENT_WRITE_ALL)
                .requestMatchers(HttpMethod.POST, ApiPaths.FULCRUM_SYNC)
                .authenticated()
                // a read, but Fulcrum records are for the admins setting up sensors only
                .requestMatchers(ApiPaths.FULCRUM_SENSOR)
                .hasAuthority(EXPERIMENT_WRITE_ALL)
                // grant only, before the write-all rule (MON-173, ADR "Hybride
                // Durchsetzung"): RLS limits the sensors, values come from Fulcrum only
                .requestMatchers(HttpMethod.POST, ApiPaths.SENSORS_FULCRUM_REFRESH)
                .hasAnyAuthority(EXPERIMENT_WRITE, EXPERIMENT_WRITE_ALL)
                .requestMatchers(WRITE_REQUESTS)
                .hasAuthority(EXPERIMENT_WRITE_ALL)
                .anyRequest()
                .authenticated())
        // also denials without bearer token (e.g. csrf), the resource server one covers bearer only
        .exceptionHandling(exceptions -> exceptions.accessDeniedHandler(accessDeniedHandler))
        .oauth2ResourceServer(oauth2 ->
            oauth2
                .jwt(jwt -> jwt.jwtAuthenticationConverter(jwtAuthenticationConverter))
                .accessDeniedHandler(accessDeniedHandler));

    return http.build();
  }

  @Bean
  public Converter<Jwt, AbstractAuthenticationToken> jwtAuthenticationConverter() {
    return new MonteisJwtAuthenticationConverter();
  }

  // nobody reads them, default wraps every security filter of every request
  @Bean
  public SecurityObservationSettings securityObservationSettings() {
    return SecurityObservationSettings.noObservations();
  }
}
