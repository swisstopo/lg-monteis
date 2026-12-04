package ch.swisstopo.monteis.core.infrastructure.security;

import ch.swisstopo.monteis.core.infrastructure.api.ApiPaths;
import java.util.Optional;
import java.util.function.Supplier;
import org.springframework.security.authorization.AuthorizationDecision;
import org.springframework.security.authorization.AuthorizationManager;
import org.springframework.security.authorization.AuthorizationResult;
import org.springframework.security.core.Authentication;
import org.springframework.security.web.access.intercept.RequestAuthorizationContext;

/**
 * Allows a request when the caller may write the experiment named by the {@link
 * ApiPaths#EXPERIMENT_ID} path variable. A path id that is not a UUID names no experiment and is
 * denied.
 */
class ExperimentWriteAuthorizationManager
    implements AuthorizationManager<RequestAuthorizationContext> {

  @Override
  public AuthorizationResult authorize(
      Supplier<? extends Authentication> authentication, RequestAuthorizationContext context) {
    boolean canWrite =
        authentication.get() instanceof MonteisAuthenticationToken token
            && Optional.ofNullable(context.getVariables().get(ApiPaths.EXPERIMENT_ID))
                .flatMap(Uuids::tryParse)
                .map(token::canWriteExperiment)
                .orElse(false);
    return new AuthorizationDecision(canWrite);
  }
}
