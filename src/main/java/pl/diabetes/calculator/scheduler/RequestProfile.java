package pl.diabetes.calculator.scheduler;

import lombok.extern.slf4j.Slf4j;
import org.springframework.aop.framework.Advised;
import pl.diabetes.calculator.cache.ProfileCache;

/**
 * {@link ProfileCache} is request-scoped: a timer thread has no request, so a listener takes the real instance (profile
 * already loaded) on the request thread and brings it to the timer.
 */
@Slf4j
final class RequestProfile {

    private RequestProfile() {
    }

    /** The request-scoped profile cache is a proxy; take the real instance, or the proxy when that is not possible. */
    static ProfileCache resolve(ProfileCache profileCache) {
        if (profileCache instanceof Advised advised) {
            try {
                if (advised.getTargetSource()
                           .getTarget() instanceof ProfileCache target) {
                    return target;
                }
            } catch (Exception e) {
                log.error("Brak profilu z bieżącego żądania", e);
            }
        }
        return profileCache;
    }
}
