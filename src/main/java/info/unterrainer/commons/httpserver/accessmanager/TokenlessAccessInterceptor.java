package info.unterrainer.commons.httpserver.accessmanager;

import java.util.Set;

import io.javalin.core.security.Role;
import io.javalin.http.Context;

/**
 * An application-supplied fallback authentication for role-protected routes, for requests that carry no bearer
 * token at all.
 * <p>
 * The access manager calls it <b>only</b> when the route declares roles (anything other than open-only) and the
 * request has no {@code Authorization} header, or a blank one. A request that carries an {@code Authorization}
 * header is never handed to this interceptor, not even when its token is unreadable, invalid, expired or lacks
 * the role; it is checked exactly as without an interceptor.
 * <p>
 * Contract:
 * <ul>
 * <li>Return {@code true} to grant access. The role check is skipped, so the interceptor is fully responsible for
 * authorization: restrict yourself by path and credential, because a grant opens the route. Context attributes set
 * here are visible to the handler.</li>
 * <li>Return {@code false} to decline ("not mine"). The request is answered with the usual {@code 401} and the
 * token rejection reason is set.</li>
 * <li>Throw an {@link info.unterrainer.commons.httpserver.exceptions.HttpException} ("mine, but wrong"), for
 * example a {@code ForbiddenException}; it propagates unchanged and determines the status.</li>
 * </ul>
 */
@FunctionalInterface
public interface TokenlessAccessInterceptor {

	boolean grant(Context ctx, Set<Role> permittedRoles);
}
